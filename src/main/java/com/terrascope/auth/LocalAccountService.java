package com.terrascope.auth;

import com.terrascope.auth.PasswordPolicy.Judgement;
import com.terrascope.core.EventBus;
import com.terrascope.core.Events.RecordKind;
import com.terrascope.core.Events.RecordsChanged;
import com.terrascope.data.ActivityText;
import com.terrascope.data.DataExport;
import com.terrascope.data.Database;
import com.terrascope.data.Records;
import com.terrascope.data.SettingsStore;
import com.terrascope.data.StorageException;
import com.terrascope.data.UserStore;
import com.terrascope.data.UserStore.StoredUser;
import com.terrascope.model.account.PasswordStrength;
import com.terrascope.model.account.Session;
import com.terrascope.model.account.UserAccount;
import com.terrascope.model.account.UserSettings;
import com.terrascope.model.insights.ActivityKind;
import com.terrascope.service.AccountException;
import com.terrascope.service.AccountService;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Accounts that live in the local database.
 *
 * <p><b>User names</b> have {@value #SHORTEST_USERNAME} to {@value #LONGEST_USERNAME} characters
 * out of a to z, A to Z, digits, dot, dash and underscore, and are unique ignoring case. Spaces
 * typed around a user name are ignored; any other character outside those refuses it. A
 * display name is trimmed, cut at {@value #LONGEST_DISPLAY_NAME} characters, and falls back to
 * the user name when it is blank.
 *
 * <p><b>Passwords</b> are judged by {@link PasswordPolicy} and hashed by {@link PasswordHasher}.
 * {@link #passwordProblems} and {@link #passwordStrength} compare the candidate with the user
 * name of the signed-in account; while nobody is signed in they cannot know the user name, and
 * {@link #register} makes that check itself.
 *
 * <p><b>Lock-out.</b> Wrong passwords are counted per account, wherever the password is asked
 * for: sign-in, change of password, deleting data or the account. Reaching the limit of
 * {@link LockoutPolicy} locks the account and answers LOCKED_OUT, as does every attempt while
 * the lock lasts, right or wrong; such attempts count for nothing. The right password forgets
 * the count and the earlier lock-outs. The state is stored, so it survives a restart. An unknown
 * user name costs the time of a check and answers like a wrong password; it cannot be locked,
 * and whether a user name exists is no secret on this computer, because creating an account
 * tells.
 *
 * <p>Passwords are checked one at a time.
 */
public final class LocalAccountService implements AccountService {

    static final int SHORTEST_USERNAME = 3;
    static final int LONGEST_USERNAME = 32;
    static final int LONGEST_DISPLAY_NAME = 64;

    private static final Logger LOG = System.getLogger(LocalAccountService.class.getName());
    private static final Pattern USERNAME = Pattern.compile(
            "[A-Za-z0-9._-]{" + SHORTEST_USERNAME + "," + LONGEST_USERNAME + "}");

    /** What a wrong password led to. */
    private record Failure(Duration lockedFor) {
    }

    private final Database database;
    private final EventBus events;
    private final Clock clock;
    private final PasswordHasher hasher;
    private final PasswordPolicy policy = new PasswordPolicy();
    private final LockoutPolicy lockouts;
    private final CurrentAccount current;
    private final UserStore users;
    private final SettingsStore settings;
    private final Records records;
    private final DataExport export;
    private final Object passwordCheck = new Object();

    public LocalAccountService(Database database, EventBus events, Clock clock, PasswordHasher hasher,
                               LockoutPolicy lockouts, CurrentAccount current, UserStore users,
                               SettingsStore settings, Records records, DataExport export) {
        this.database = database;
        this.events = events;
        this.clock = clock;
        this.hasher = hasher;
        this.lockouts = lockouts;
        this.current = current;
        this.users = users;
        this.settings = settings;
        this.records = records;
        this.export = export;
    }

    @Override
    public boolean hasAnyAccount() {
        return database.read(users::any);
    }

    @Override
    public List<String> passwordProblems(char[] candidate) {
        return judge(candidate).problems();
    }

    @Override
    public PasswordStrength passwordStrength(char[] candidate) {
        return judge(candidate).strength();
    }

    @Override
    public UserAccount register(String username, String displayName, char[] password) throws AccountException {
        try {
            String name = typed(username);
            if (!USERNAME.matcher(name).matches()) {
                throw AccountErrors.invalidUsername();
            }
            Judgement judgement = policy.judge(orEmpty(password), name);
            if (!judgement.strength().accepted()) {
                throw AccountErrors.weakPassword(judgement);
            }
            if (database.read(connection -> users.byUsername(connection, name)).isPresent()) {
                throw AccountErrors.usernameTaken(name);
            }
            String shown = displayName(displayName, name);
            String hash = hasher.hash(password);
            Optional<UserAccount> created = database.write(connection -> {
                if (users.byUsername(connection, name).isPresent()) {
                    return Optional.empty();
                }
                UserAccount account = users.insert(connection, name, shown, hash, clock.instant());
                settings.save(connection, account.id(), UserSettings.defaults());
                return Optional.of(account);
            });
            return created.orElseThrow(() -> AccountErrors.usernameTaken(name));
        } catch (StorageException e) {
            throw AccountErrors.storage(e);
        } finally {
            wipe(password);
        }
    }

    @Override
    public Session signIn(String username, char[] password) throws AccountException {
        try {
            String name = typed(username);
            synchronized (passwordCheck) {
                StoredUser user = checked(database.read(connection -> users.byUsername(connection, name)),
                        password, AccountErrors.wrongCredentials());
                String renewedHash = hasher.outdated(user.passwordHash()) ? hasher.hash(orEmpty(password)) : null;
                Instant now = clock.instant();
                long userId = user.account().id();
                UserSettings stored = database.write(connection -> {
                    users.recordSignIn(connection, userId, now);
                    if (renewedHash != null) {
                        users.storePasswordHash(connection, userId, renewedHash);
                    }
                    return settings.load(connection, userId).orElseGet(UserSettings::defaults);
                });
                UserAccount account = user.account();
                Session session = new Session(new UserAccount(account.id(), account.username(),
                        account.displayName(), account.createdAt(), now, account.authorizedUseAcknowledged()), now);
                current.signIn(session, stored);
                return session;
            }
        } catch (StorageException e) {
            throw AccountErrors.storage(e);
        } finally {
            wipe(password);
        }
    }

    @Override
    public void signOut() {
        current.signOut();
    }

    @Override
    public Optional<Session> current() {
        return current.session();
    }

    @Override
    public UserAccount acknowledgeAuthorizedUse() throws AccountException {
        long userId = signedIn().id();
        return changed(userId, connection -> {
            users.acknowledgeAuthorizedUse(connection, userId);
            return users.byId(connection, userId);
        });
    }

    @Override
    public UserAccount updateDisplayName(String displayName) throws AccountException {
        UserAccount user = signedIn();
        String shown = displayName(displayName, user.username());
        return changed(user.id(), connection -> {
            users.rename(connection, user.id(), shown);
            return users.byId(connection, user.id());
        });
    }

    @Override
    public void changePassword(char[] currentPassword, char[] newPassword) throws AccountException {
        try {
            UserAccount user = signedIn();
            synchronized (passwordCheck) {
                checked(database.read(connection -> users.byId(connection, user.id())), currentPassword,
                        AccountErrors.wrongPassword());
                Judgement judgement = policy.judge(orEmpty(newPassword), user.username());
                if (!judgement.strength().accepted()) {
                    throw AccountErrors.weakPassword(judgement);
                }
                String hash = hasher.hash(newPassword);
                database.write(connection -> {
                    users.clearFailures(connection, user.id());
                    users.storePasswordHash(connection, user.id(), hash);
                    return null;
                });
            }
        } catch (StorageException e) {
            throw AccountErrors.storage(e);
        } finally {
            wipe(currentPassword);
            wipe(newPassword);
        }
    }

    @Override
    public Path exportData(Path directory) throws AccountException {
        Objects.requireNonNull(directory, "directory");
        UserAccount user = signedIn();
        Instant now = clock.instant();
        try {
            database.flush();
            Path file = database.read(connection -> {
                UserAccount account = users.byId(connection, user.id()).map(StoredUser::account).orElse(user);
                UserSettings stored = settings.load(connection, user.id()).orElseGet(UserSettings::defaults);
                try {
                    return export.write(connection, account, stored, directory, now, clock.getZone());
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
            noteExport(user.id(), now, file);
            return file;
        } catch (StorageException e) {
            throw AccountErrors.storage(e);
        } catch (UncheckedIOException e) {
            throw AccountErrors.exportFailed(e.getCause());
        }
    }

    @Override
    public void deleteRecordedData(char[] password) throws AccountException {
        try {
            UserAccount user = signedIn();
            synchronized (passwordCheck) {
                checked(database.read(connection -> users.byId(connection, user.id())), password,
                        AccountErrors.wrongPassword());
                database.write(connection -> {
                    users.clearFailures(connection, user.id());
                    records.deleteAll(connection, user.id());
                    return null;
                });
            }
            database.truncateLog();
            events.publish(new RecordsChanged(RecordKind.ALL));
        } catch (StorageException e) {
            throw AccountErrors.storage(e);
        } finally {
            wipe(password);
        }
    }

    @Override
    public void deleteAccount(char[] password) throws AccountException {
        try {
            UserAccount user = signedIn();
            synchronized (passwordCheck) {
                checked(database.read(connection -> users.byId(connection, user.id())), password,
                        AccountErrors.wrongPassword());
                database.write(connection -> users.delete(connection, user.id()));
            }
            current.signOut(user.id());
            database.truncateLog();
        } catch (StorageException e) {
            throw AccountErrors.storage(e);
        } finally {
            wipe(password);
        }
    }

    /**
     * The account, when the password is the right one and the account is not locked. Counts a
     * wrong password and locks the account when it was one too many. The caller holds
     * {@link #passwordCheck}.
     *
     * @param found   the account that was looked up; for none, the check costs its time and fails
     * @param whenWrong what to answer to a wrong password or an unknown account
     */
    private StoredUser checked(Optional<StoredUser> found, char[] password, AccountException whenWrong)
            throws AccountException {
        char[] given = orEmpty(password);
        if (found.isEmpty()) {
            hasher.decoy(given);
            throw whenWrong;
        }
        StoredUser user = found.get();
        Instant now = clock.instant();
        if (user.lockedUntil() != null && user.lockedUntil().isAfter(now)) {
            throw AccountErrors.lockedOut(Duration.between(now, user.lockedUntil()));
        }
        if (hasher.matches(given, user.passwordHash())) {
            return user;
        }
        Failure failure = database.write(connection -> {
            int failed = user.failedAttempts() + 1;
            if (failed < lockouts.failuresBeforeLockout()) {
                users.storeFailures(connection, user.account().id(), failed, user.lockouts(), user.lockedUntil());
                return new Failure(null);
            }
            int lockout = user.lockouts() + 1;
            Duration length = lockouts.lengthOf(lockout);
            users.storeFailures(connection, user.account().id(), 0, lockout, now.plus(length));
            return new Failure(length);
        });
        throw failure.lockedFor() == null ? whenWrong : AccountErrors.lockedOut(failure.lockedFor());
    }

    /** Stores a change of the signed-in account and makes {@link #current()} carry the result. */
    private UserAccount changed(long userId, Database.Work<Optional<StoredUser>> change) throws AccountException {
        try {
            UserAccount account = database.write(change).map(StoredUser::account)
                    .orElseThrow(AccountErrors::notSignedIn);
            current.update(account);
            return account;
        } catch (StorageException e) {
            throw AccountErrors.storage(e);
        }
    }

    /** Notes the export in the activity log when the account records its usage. The export stands either way. */
    private void noteExport(long userId, Instant at, Path file) {
        try {
            boolean noted = database.write(connection -> {
                if (!settings.load(connection, userId).map(UserSettings::recordUsage).orElse(false)) {
                    return false;
                }
                records.activity().append(connection, userId, at, ActivityKind.EXPORT,
                        "Exported the account data", ActivityText.shortened(file.getFileName().toString()), null);
                return true;
            });
            if (noted) {
                events.publish(new RecordsChanged(RecordKind.ACTIVITY));
            }
        } catch (StorageException e) {
            LOG.log(Level.WARNING, "The export could not be noted in the activity log", e);
        }
    }

    private Judgement judge(char[] candidate) {
        String username = current.session().map(session -> session.user().username()).orElse(null);
        return policy.judge(orEmpty(candidate), username);
    }

    private UserAccount signedIn() throws AccountException {
        return current.session().orElseThrow(AccountErrors::notSignedIn).user();
    }

    /**
     * The user name as typed, without the spaces around it. Other white space and control
     * characters stay, so that a name containing them is refused rather than quietly changed.
     */
    private static String typed(String username) {
        if (username == null) {
            return "";
        }
        int start = 0;
        int end = username.length();
        while (start < end && username.charAt(start) == ' ') {
            start++;
        }
        while (end > start && username.charAt(end - 1) == ' ') {
            end--;
        }
        return username.substring(start, end);
    }

    private static String displayName(String wanted, String username) {
        if (wanted == null || wanted.isBlank()) {
            return username;
        }
        String shown = wanted.strip().replaceAll("\\p{Cntrl}+", " ");
        if (shown.codePointCount(0, shown.length()) > LONGEST_DISPLAY_NAME) {
            shown = shown.substring(0, shown.offsetByCodePoints(0, LONGEST_DISPLAY_NAME)).strip();
        }
        return shown.isBlank() ? username : shown;
    }

    private static char[] orEmpty(char[] password) {
        return password == null ? new char[0] : password;
    }

    private static void wipe(char[] password) {
        if (password != null) {
            Arrays.fill(password, '\0');
        }
    }
}
