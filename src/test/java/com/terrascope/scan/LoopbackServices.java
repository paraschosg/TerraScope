package com.terrascope.scan;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Throw-away services on 127.0.0.1 for the engine tests. Everything binds to loopback only and
 * ends when the test closes it. Connections are served on virtual threads with a time limit.
 */
public final class LoopbackServices implements AutoCloseable {

    public static final InetAddress LOOPBACK = InetAddress.ofLiteral("127.0.0.1");

    private static final int CONNECTION_LIMIT_MILLIS = 5_000;

    /** What a service does with one accepted connection. */
    @FunctionalInterface
    private interface Handler {

        void serve(Socket connection) throws IOException;
    }

    private final List<ServerSocket> servers = new ArrayList<>();

    /** Accepts and closes at once, before saying anything. */
    public int closing() throws IOException {
        return listen(new ServerSocket(0, 50, LOOPBACK), connection -> {
        });
    }

    /** Speaks first, then waits for the client to go. */
    public int banner(String greeting) throws IOException {
        return listen(new ServerSocket(0, 50, LOOPBACK), connection -> {
            connection.getOutputStream().write(greeting.getBytes(StandardCharsets.ISO_8859_1));
            connection.getOutputStream().flush();
            drain(connection.getInputStream());
        });
    }

    /** Answers any request with a small page. */
    public int http(String server, String title) throws IOException {
        return listen(new ServerSocket(0, 50, LOOPBACK), connection -> answerHttp(connection, server, title));
    }

    /** HTTP inside TLS, with the given certificate. */
    public int https(SSLContext context, String title) throws IOException {
        SSLServerSocket server = (SSLServerSocket) context.getServerSocketFactory().createServerSocket(0, 50, LOOPBACK);
        return listen(server, connection -> answerHttp(connection, "TestServer/1.0", title));
    }

    /** Accepts and never says anything; the connection ends when the client goes or the limit is reached. */
    public int silent() throws IOException {
        return listen(new ServerSocket(0, 50, LOOPBACK), connection -> drain(connection.getInputStream()));
    }

    /** Sends one byte of {@code text} after another, every {@code gapMillis}, for at most fifteen seconds. */
    public int trickle(String text, int gapMillis) throws IOException {
        return listen(new ServerSocket(0, 50, LOOPBACK), connection -> {
            long end = System.nanoTime() + 15_000_000_000L;
            byte[] bytes = text.getBytes(StandardCharsets.ISO_8859_1);
            for (int i = 0; System.nanoTime() < end; i++) {
                connection.getOutputStream().write(bytes[i % bytes.length]);
                connection.getOutputStream().flush();
                try {
                    Thread.sleep(gapMillis);
                } catch (InterruptedException e) {
                    return;
                }
            }
        });
    }

    /** A port nothing listens on, as far as this computer knows right now. */
    public static int closedPort() throws IOException {
        try (ServerSocket probe = new ServerSocket(0, 1, LOOPBACK)) {
            return probe.getLocalPort();
        }
    }

    /**
     * A TLS context with a fresh self-signed certificate made by the JDK's keytool.
     *
     * @param expired true for a certificate whose validity ended thirty days ago
     */
    public static SSLContext selfSigned(Path directory, boolean expired) throws Exception {
        byte[] secret = new byte[12];
        new SecureRandom().nextBytes(secret);
        char[] password = HexFormat.of().formatHex(secret).toCharArray();
        Path store = directory.resolve((expired ? "expired" : "valid") + ".p12");
        Path keytool = Path.of(System.getProperty("java.home"), "bin", "keytool.exe");
        List<String> command = new ArrayList<>(List.of(keytool.toString(), "-genkeypair", "-alias", "test",
                "-keyalg", "EC", "-groupname", "secp256r1", "-dname", "CN=terrascope-test", "-keystore",
                store.toString(), "-storetype", "PKCS12", "-storepass", new String(password), "-keypass",
                new String(password)));
        command.addAll(expired ? List.of("-startdate", "-60d", "-validity", "30") : List.of("-validity", "365"));
        Process process = new ProcessBuilder(command).redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        if (!process.waitFor(30, TimeUnit.SECONDS) || process.exitValue() != 0) {
            process.destroyForcibly();
            throw new IllegalStateException("keytool failed");
        }
        KeyStore keys = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(store)) {
            keys.load(in, password);
        }
        KeyManagerFactory managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        managers.init(keys, password);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(managers.getKeyManagers(), null, null);
        return context;
    }

    private int listen(ServerSocket server, Handler handler) {
        synchronized (servers) {
            servers.add(server);
        }
        Thread.ofVirtual().start(() -> {
            while (!server.isClosed()) {
                try {
                    Socket connection = server.accept();
                    Thread.ofVirtual().start(() -> serve(connection, handler));
                } catch (IOException e) {
                    return;
                }
            }
        });
        return server.getLocalPort();
    }

    private static void serve(Socket connection, Handler handler) {
        try (connection) {
            connection.setSoTimeout(CONNECTION_LIMIT_MILLIS);
            handler.serve(connection);
        } catch (IOException e) {
            // The client went away or the time was up; either way this connection is over.
        }
    }

    private static void answerHttp(Socket connection, String server, String title) throws IOException {
        InputStream in = connection.getInputStream();
        StringBuilder request = new StringBuilder();
        int c;
        while (request.indexOf("\r\n\r\n") < 0 && request.length() < 8192 && (c = in.read()) >= 0) {
            request.append((char) c);
        }
        String body = "<html><head><title>" + title + "</title></head><body>test</body></html>";
        String response = "HTTP/1.1 200 OK\r\nServer: " + server + "\r\nContent-Type: text/html\r\nContent-Length: "
                + body.length() + "\r\nConnection: close\r\n\r\n" + body;
        connection.getOutputStream().write(response.getBytes(StandardCharsets.ISO_8859_1));
        connection.getOutputStream().flush();
    }

    private static void drain(InputStream in) throws IOException {
        byte[] buffer = new byte[1024];
        while (in.read(buffer) >= 0) {
            // Whatever the client sends is ignored.
        }
    }

    @Override
    public void close() {
        synchronized (servers) {
            for (ServerSocket server : servers) {
                try {
                    server.close();
                } catch (IOException e) {
                    // Closing a listener of a finished test cannot go wrong in a way that matters.
                }
            }
            servers.clear();
        }
    }
}
