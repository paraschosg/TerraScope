package com.terrascope.data;

import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteConfig.JournalMode;
import org.sqlite.SQLiteConfig.Pragma;
import org.sqlite.SQLiteConfig.SynchronousMode;
import org.sqlite.SQLiteConfig.TransactionMode;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The SQLite database of TerraScope. Thread-safe.
 *
 * <p>All writing happens on one writer thread that owns the only writing connection; each piece
 * of work is one transaction and the pieces run in the order they were handed in. Reading opens
 * a short-lived read-only connection on the caller's thread and sees one consistent snapshot.
 * The journal is a write-ahead log, so readers and the writer never wait for each other.
 *
 * <p>The write lock on the file is taken when a piece of work starts ({@code BEGIN IMMEDIATE})
 * and given up when it ends, so that another copy of TerraScope, or another program, can use
 * the same file between two pieces of work. Whoever finds the file locked waits up to
 * {@value #BUSY_TIMEOUT_MILLIS} ms, then fails with a {@link StorageException} that says so.
 *
 * <p>Commits are synchronised to disk at checkpoints ({@code synchronous = NORMAL}): the
 * database survives a crash of the app intact; a power failure can cost the last few
 * transactions, never the consistency. Deleted rows are overwritten ({@code secure_delete}).
 */
public final class Database implements AutoCloseable {

    /** Work on a connection. Statements are prepared statements; the transaction is the caller's. */
    @FunctionalInterface
    public interface Work<T> {
        T run(Connection connection) throws SQLException;
    }

    private static final Logger LOG = System.getLogger(Database.class.getName());
    private static final int BUSY_TIMEOUT_MILLIS = 5_000;
    private static final Duration CLOSE_TIMEOUT = Duration.ofSeconds(15);

    private final String url;
    private final Connection writerConnection;
    private final ExecutorService writer;
    private final AtomicBoolean closed = new AtomicBoolean();
    private volatile Thread writerThread;

    private Database(String url, Connection writerConnection) {
        this.url = url;
        this.writerConnection = writerConnection;
        this.writer = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "terrascope-db-writer");
            thread.setDaemon(true);
            writerThread = thread;
            return thread;
        });
    }

    /**
     * Opens the file, creating it when it does not exist, and brings its schema up to date.
     *
     * @throws StorageException when the file cannot be opened or migrated
     */
    public static Database open(Path file, Clock clock) {
        String url = "jdbc:sqlite:" + file.toAbsolutePath().toString().replace('\\', '/');
        Connection connection = null;
        try {
            connection = writerConfig().createConnection(url);
            connection.setAutoCommit(false);
            Migrations.apply(connection, clock);
            connection.setAutoCommit(true);
            return new Database(url, connection);
        } catch (SQLException e) {
            closeQuietly(connection);
            throw new StorageException("Cannot open the database " + file + ": " + e.getMessage(), e);
        }
    }

    /**
     * Runs {@code work} on a connection of its own, in one read transaction. The connection is
     * read-only and closed when the work returns.
     *
     * @throws StorageException when reading fails or the database is closed
     */
    public <T> T read(Work<T> work) {
        requireOpen();
        try (Connection connection = readerConfig().createConnection(url)) {
            connection.setAutoCommit(false);
            try {
                return work.run(connection);
            } finally {
                connection.rollback();
            }
        } catch (SQLException e) {
            throw new StorageException("Cannot read the database: " + e.getMessage(), e);
        }
    }

    /**
     * Runs {@code work} as one transaction on the writer thread and waits for it. When the work
     * throws, the transaction is rolled back.
     *
     * @throws StorageException when writing fails or the database is closed
     */
    public <T> T write(Work<T> work) {
        if (Thread.currentThread() == writerThread) {
            throw new IllegalStateException("write() must not be called from work that runs on the writer thread");
        }
        try {
            return writeLater(work).get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new StorageException("Interrupted while waiting for the database", e);
        } catch (ExecutionException e) {
            switch (e.getCause()) {
                case StorageException storage -> throw storage;
                case SQLException sql -> throw new StorageException(
                        "Cannot write to the database: " + sql.getMessage(), sql);
                case RuntimeException runtime -> throw runtime;
                case Error error -> throw error;
                default -> throw new StorageException("Cannot write to the database", e.getCause());
            }
        }
    }

    /**
     * Queues {@code work} as one transaction on the writer thread and returns at once. The future
     * completes on the writer thread after the commit, or exceptionally with what the work threw
     * (a {@link StorageException} when the database is closed).
     */
    public <T> CompletableFuture<T> writeLater(Work<T> work) {
        CompletableFuture<T> result = new CompletableFuture<>();
        try {
            writer.execute(() -> {
                try {
                    result.complete(inTransaction(work));
                } catch (SQLException | RuntimeException | Error e) {
                    result.completeExceptionally(e);
                }
            });
        } catch (RejectedExecutionException e) {
            result.completeExceptionally(new StorageException("The database is closed"));
        }
        return result;
    }

    /** Waits until everything queued before this call has been written. */
    public void flush() {
        write(connection -> null);
    }

    /**
     * Moves what the write-ahead log holds into the database file and empties the log, so that
     * deleted rows do not linger there. Does nothing while a reader is busy.
     */
    public void truncateLog() {
        CompletableFuture<Void> done = new CompletableFuture<>();
        try {
            writer.execute(() -> {
                try (Statement statement = writerConnection.createStatement()) {
                    statement.execute("PRAGMA wal_checkpoint(TRUNCATE)");
                } catch (SQLException e) {
                    LOG.log(Level.WARNING, "Could not empty the write-ahead log", e);
                } finally {
                    done.complete(null);
                }
            });
        } catch (RejectedExecutionException e) {
            return;
        }
        done.join();
    }

    /** Writes what is queued, then closes the connection. Idempotent. */
    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        writer.execute(() -> closeQuietly(writerConnection));
        writer.shutdown();
        try {
            if (!writer.awaitTermination(CLOSE_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)) {
                LOG.log(Level.WARNING, "The database writer did not finish within {0}", CLOSE_TIMEOUT);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Runs the work between {@code BEGIN IMMEDIATE} and {@code COMMIT}, or {@code ROLLBACK} when
     * it throws. The connection stays in auto-commit mode, so that the driver never begins a
     * transaction of its own that would keep the file locked between two pieces of work.
     */
    private <T> T inTransaction(Work<T> work) throws SQLException {
        execute("BEGIN IMMEDIATE");
        try {
            T result = work.run(writerConnection);
            execute("COMMIT");
            return result;
        } catch (SQLException | RuntimeException | Error e) {
            try {
                execute("ROLLBACK");
            } catch (SQLException rollback) {
                e.addSuppressed(rollback);
            }
            throw e;
        }
    }

    private void execute(String sql) throws SQLException {
        try (Statement statement = writerConnection.createStatement()) {
            statement.execute(sql);
        }
    }

    private void requireOpen() {
        if (closed.get()) {
            throw new StorageException("The database is closed");
        }
    }

    private static SQLiteConfig writerConfig() {
        SQLiteConfig config = new SQLiteConfig();
        config.setJournalMode(JournalMode.WAL);
        config.setSynchronous(SynchronousMode.NORMAL);
        config.enforceForeignKeys(true);
        config.setBusyTimeout(BUSY_TIMEOUT_MILLIS);
        config.setTransactionMode(TransactionMode.IMMEDIATE);
        config.setPragma(Pragma.SECURE_DELETE, "true");
        return config;
    }

    private static SQLiteConfig readerConfig() {
        SQLiteConfig config = new SQLiteConfig();
        config.setReadOnly(true);
        config.setBusyTimeout(BUSY_TIMEOUT_MILLIS);
        return config;
    }

    private static void closeQuietly(Connection connection) {
        if (connection == null) {
            return;
        }
        try {
            connection.close();
        } catch (SQLException e) {
            LOG.log(Level.WARNING, "Closing the database failed", e);
        }
    }
}
