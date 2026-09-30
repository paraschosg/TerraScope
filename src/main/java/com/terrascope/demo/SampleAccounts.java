package com.terrascope.demo;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonPrimitive;
import com.google.gson.JsonSerializer;
import com.terrascope.core.EventBus;
import com.terrascope.core.Events.AccountUpdated;
import com.terrascope.core.Events.RecordKind;
import com.terrascope.core.Events.RecordsChanged;
import com.terrascope.core.Events.SettingsChanged;
import com.terrascope.core.Events.SignedIn;
import com.terrascope.core.Events.SignedOut;
import com.terrascope.model.account.PasswordStrength;
import com.terrascope.model.account.Session;
import com.terrascope.model.account.UserAccount;
import com.terrascope.model.account.UserSettings;
import com.terrascope.model.insights.ActivityKind;
import com.terrascope.service.AccountException;
import com.terrascope.service.AccountException.Kind;
import com.terrascope.service.AccountService;
import com.terrascope.service.SettingsService;

import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Accounts, sessions and per-account settings of the sample services, held in memory. Passwords
 * are kept as salted SHA-256 digests (good enough for sample data, never logged) and every
 * password array handed in is wiped before the method returns. Five wrong passwords within a
 * minute lock the user name for thirty seconds. Thread-safe.
 */
final class SampleAccounts implements AccountService {

    static final int LOCKOUT_FAILURES = 5;
    static final Duration FAILURE_WINDOW = Duration.ofMinutes(1);
    static final Duration LOCKOUT = Duration.ofSeconds(30);
    static final int MIN_LENGTH = 10;

    private static final Pattern USERNAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{2,31}");
    private static final Set<String> COMMON = Set.of("password", "password1", "password123", "passw0rd",
            "1234567890", "12345678910", "qwertyuiop", "qwerty1234", "iloveyou12", "letmein123", "welcome123",
            "abc1234567", "1q2w3e4r5t", "trustno1234", "sunshine12", "football12", "0987654321", "administrator",
            "terrascope", "changeme123");

    private static final class Stored {
        UserAccount account;
        byte[] salt;
        byte[] digest;
        UserSettings settings;
        final AccountRecords records;

        Stored(UserAccount account, byte[] salt, byte[] digest, UserSettings settings, AccountRecords records) {
            this.account = account;
            this.salt = salt;
            this.digest = digest;
            this.settings = settings;
            this.records = records;
        }
    }

    private final EventBus events;
    private final SampleTime time;
    private final Object lock = new Object();
    private final Map<String, Stored> byName = new LinkedHashMap<>();
    private final Map<String, Deque<Instant>> failures = new HashMap<>();
    private final Map<String, Instant> lockedUntil = new HashMap<>();
    private long nextId = 1;
    private long saltCounter;
    private volatile Session session;

    SampleAccounts(EventBus events, SampleTime time) {
        this.events = events;
        this.time = time;
    }

    /** Adds an account with recorded data, as if it had been created long ago. Does not publish. */
    UserAccount seed(String username, String displayName, char[] password, Instant createdAt, Instant lastSignInAt,
                     boolean acknowledged, AccountRecords records) {
        synchronized (lock) {
            UserAccount account = new UserAccount(nextId++, username, displayName, createdAt, lastSignInAt, acknowledged);
            byte[] salt = salt(username);
            byte[] digest = digest(salt, password);
            Arrays.fill(password, '\0');
            byName.put(key(username), new Stored(account, salt, digest, UserSettings.defaults(), records));
            return account;
        }
    }

    /** What is recorded for the account; empty when the account does not exist (any more). */
    Optional<AccountRecords> records(long userId) {
        synchronized (lock) {
            return byName.values().stream().filter(stored -> stored.account.id() == userId)
                    .map(stored -> stored.records).findFirst();
        }
    }

    /** Settings of an account, or the defaults when it does not exist. */
    UserSettings settingsOf(long userId) {
        synchronized (lock) {
            return byName.values().stream().filter(stored -> stored.account.id() == userId)
                    .map(stored -> stored.settings).findFirst().orElse(UserSettings.defaults());
        }
    }

    /** Records of the signed-in account; empty while nobody is signed in. */
    Optional<AccountRecords> currentRecords() {
        Session current = session;
        return current == null ? Optional.empty() : records(current.user().id());
    }

    // AccountService ---------------------------------------------------------------------------

    @Override
    public boolean hasAnyAccount() {
        synchronized (lock) {
            return !byName.isEmpty();
        }
    }

    @Override
    public List<String> passwordProblems(char[] candidate) {
        List<String> problems = new ArrayList<>();
        int length = candidate == null ? 0 : candidate.length;
        if (length < MIN_LENGTH) {
            problems.add("Use at least " + MIN_LENGTH + " characters" + (length == 0 ? "." : " (now " + length + ")."));
            return problems;
        }
        if (common(candidate)) {
            problems.add("This password is on lists of common passwords. Choose something only you would think of.");
        } else if (repetitive(candidate)) {
            problems.add("Avoid repeating the same character or a simple run like abcdef or 123456.");
        } else if (classes(candidate) < 2 && length < 16) {
            problems.add("Mix letters with numbers or symbols, or use a longer passphrase of four words.");
        }
        return problems;
    }

    @Override
    public PasswordStrength passwordStrength(char[] candidate) {
        int length = candidate == null ? 0 : candidate.length;
        if (length < MIN_LENGTH) {
            return PasswordStrength.TOO_SHORT;
        }
        if (!passwordProblems(candidate).isEmpty()) {
            return PasswordStrength.WEAK;
        }
        int classes = classes(candidate);
        return (length >= 14 && classes >= 3) || length >= 20 ? PasswordStrength.STRONG : PasswordStrength.FAIR;
    }

    @Override
    public UserAccount register(String username, String displayName, char[] password) throws AccountException {
        try {
            String name = username == null ? "" : username.trim();
            if (!USERNAME.matcher(name).matches()) {
                throw new AccountException(Kind.INVALID_USERNAME,
                        "A user name has 3 to 32 letters, digits, dots, hyphens or underscores.",
                        "Choose a name like alex or alex.morgan.");
            }
            List<String> problems = passwordProblems(password);
            if (!problems.isEmpty()) {
                throw new AccountException(Kind.WEAK_PASSWORD, problems.getFirst(), "Choose a longer or less common password.");
            }
            synchronized (lock) {
                if (byName.containsKey(key(name))) {
                    throw new AccountException(Kind.USERNAME_TAKEN, "The user name \"" + name + "\" is already taken.",
                            "Choose another name, or sign in if this is your account.");
                }
                String shown = displayName == null || displayName.isBlank() ? name : displayName.strip();
                UserAccount account = new UserAccount(nextId++, name, shown, time.now(), null, false);
                byte[] salt = salt(name);
                byName.put(key(name), new Stored(account, salt, digest(salt, password), UserSettings.defaults(),
                        new AccountRecords()));
                return account;
            }
        } finally {
            wipe(password);
        }
    }

    @Override
    public Session signIn(String username, char[] password) throws AccountException {
        try {
            String key = key(username == null ? "" : username.trim());
            Instant now = time.now();
            Session signedIn;
            Session previous;
            synchronized (lock) {
                Instant until = lockedUntil.get(key);
                if (until != null && now.isBefore(until)) {
                    Duration wait = Duration.between(now, until);
                    throw locked(wait);
                }
                Stored stored = byName.get(key);
                if (stored == null || !MessageDigest.isEqual(stored.digest, digest(stored.salt, password))) {
                    Deque<Instant> recent = failures.computeIfAbsent(key, ignored -> new ArrayDeque<>());
                    recent.addLast(now);
                    while (!recent.isEmpty() && recent.peekFirst().isBefore(now.minus(FAILURE_WINDOW))) {
                        recent.removeFirst();
                    }
                    if (recent.size() >= LOCKOUT_FAILURES) {
                        recent.clear();
                        lockedUntil.put(key, now.plus(LOCKOUT));
                        throw locked(LOCKOUT);
                    }
                    throw new AccountException(Kind.WRONG_CREDENTIALS, "The user name or the password is not right.",
                            "Check both and try again. After " + LOCKOUT_FAILURES
                                    + " wrong tries, sign-in pauses for a short while.");
                }
                failures.remove(key);
                lockedUntil.remove(key);
                stored.account = new UserAccount(stored.account.id(), stored.account.username(),
                        stored.account.displayName(), stored.account.createdAt(), now,
                        stored.account.authorizedUseAcknowledged());
                previous = session;
                signedIn = new Session(stored.account, now);
                session = signedIn;
            }
            if (previous != null) {
                events.publish(new SignedOut(previous.user()));
            }
            events.publish(new SignedIn(signedIn));
            return signedIn;
        } finally {
            wipe(password);
        }
    }

    @Override
    public void signOut() {
        Session ended;
        synchronized (lock) {
            ended = session;
            session = null;
        }
        if (ended != null) {
            events.publish(new SignedOut(currentAccountOf(ended)));
        }
    }

    @Override
    public Optional<Session> current() {
        return Optional.ofNullable(session);
    }

    @Override
    public UserAccount acknowledgeAuthorizedUse() throws AccountException {
        return change(stored -> new UserAccount(stored.account.id(), stored.account.username(),
                stored.account.displayName(), stored.account.createdAt(), stored.account.lastSignInAt(), true));
    }

    @Override
    public UserAccount updateDisplayName(String displayName) throws AccountException {
        String shown = displayName == null ? "" : displayName.strip();
        if (shown.length() > 64) {
            throw new AccountException(Kind.STORAGE, "A display name can have at most 64 characters.",
                    "Use a shorter name.");
        }
        return change(stored -> new UserAccount(stored.account.id(), stored.account.username(),
                shown.isEmpty() ? stored.account.username() : shown, stored.account.createdAt(),
                stored.account.lastSignInAt(), stored.account.authorizedUseAcknowledged()));
    }

    @Override
    public void changePassword(char[] currentPassword, char[] newPassword) throws AccountException {
        try {
            synchronized (lock) {
                Stored stored = signedInOrFail();
                if (!MessageDigest.isEqual(stored.digest, digest(stored.salt, currentPassword))) {
                    throw new AccountException(Kind.WRONG_CREDENTIALS, "The current password is not right.",
                            "Type the password you sign in with.");
                }
                List<String> problems = passwordProblems(newPassword);
                if (!problems.isEmpty()) {
                    throw new AccountException(Kind.WEAK_PASSWORD, problems.getFirst(),
                            "Choose a longer or less common password.");
                }
                stored.salt = salt(stored.account.username());
                stored.digest = digest(stored.salt, newPassword);
            }
        } finally {
            wipe(currentPassword);
            wipe(newPassword);
        }
    }

    @Override
    public Path exportData(Path directory) throws AccountException {
        Stored stored;
        UserSettings settings;
        synchronized (lock) {
            stored = signedInOrFail();
            settings = stored.settings;
        }
        Instant now = time.now();
        String stamp = DateTimeFormatter.ofPattern("uuuu-MM-dd-HHmm", Locale.ROOT)
                .withZone(ZoneId.systemDefault()).format(now);
        Path file = directory.resolve("terrascope-" + stored.account.username().toLowerCase(Locale.ROOT) + "-" + stamp
                + ".json");
        Map<String, Object> export = new LinkedHashMap<>();
        export.put("format", "TerraScope export 1");
        export.put("exportedAt", now);
        export.put("account", stored.account);
        export.put("settings", settings);
        AccountRecords records = stored.records;
        export.put("scans", records.scans().stream().map(scan -> Map.of("id", scan.id(), "result", scan.result())).toList());
        export.put("devices", records.devices().stream().map(device -> Map.of("device", device.toDevice(now),
                "sightings", device.sightings())).toList());
        export.put("captures", records.captures());
        export.put("activity", records.activity());
        export.put("toolUsage", records.visits());
        export.put("terminalSessions", records.terminals());
        try {
            Files.createDirectories(directory);
            try (Writer writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
                gson().toJson(export, writer);
            }
        } catch (IOException | RuntimeException e) {
            throw new AccountException(Kind.STORAGE, "The export could not be written to " + directory + ".",
                    "Choose a folder you can write to, for example Documents.", null, e);
        }
        records.log(now, ActivityKind.EXPORT, "Exported all recorded data", file.getFileName().toString(), null);
        events.publish(new RecordsChanged(RecordKind.ACTIVITY));
        return file;
    }

    @Override
    public void deleteRecordedData(char[] password) throws AccountException {
        try {
            synchronized (lock) {
                Stored stored = signedInOrFail();
                verify(stored, password);
                stored.records.clear();
            }
            events.publish(new RecordsChanged(RecordKind.ALL));
        } finally {
            wipe(password);
        }
    }

    @Override
    public void deleteAccount(char[] password) throws AccountException {
        Session ended;
        try {
            synchronized (lock) {
                Stored stored = signedInOrFail();
                verify(stored, password);
                stored.records.clear();
                byName.remove(key(stored.account.username()));
                ended = session;
                session = null;
            }
        } finally {
            wipe(password);
        }
        events.publish(new SignedOut(ended.user()));
    }

    // Settings ---------------------------------------------------------------------------------

    /** Settings of the signed-in account; the defaults while nobody is signed in. Never blocks. */
    UserSettings currentSettings() {
        Session current = session;
        return current == null ? UserSettings.defaults() : settingsOf(current.user().id());
    }

    void updateSettings(UserSettings settings) throws AccountException {
        synchronized (lock) {
            signedInOrFail().settings = settings;
        }
        events.publish(new SettingsChanged(settings));
    }

    /** The settings of the signed-in account as a service; publishes {@code SettingsChanged}. */
    SettingsService settingsService() {
        return new SettingsService() {
            @Override
            public UserSettings current() {
                return currentSettings();
            }

            @Override
            public void update(UserSettings settings) throws AccountException {
                updateSettings(settings);
            }
        };
    }

    // Internals --------------------------------------------------------------------------------

    private interface Change {
        UserAccount apply(Stored stored);
    }

    private UserAccount change(Change change) throws AccountException {
        UserAccount updated;
        synchronized (lock) {
            Stored stored = signedInOrFail();
            stored.account = change.apply(stored);
            updated = stored.account;
            session = new Session(updated, session.startedAt());
        }
        events.publish(new AccountUpdated(updated));
        return updated;
    }

    private Stored signedInOrFail() throws AccountException {
        Session current = session;
        Stored stored = current == null ? null : byName.get(key(current.user().username()));
        if (stored == null) {
            throw new AccountException(Kind.NOT_SIGNED_IN, "Nobody is signed in.", "Sign in first.");
        }
        return stored;
    }

    private UserAccount currentAccountOf(Session ended) {
        synchronized (lock) {
            Stored stored = byName.get(key(ended.user().username()));
            return stored == null ? ended.user() : stored.account;
        }
    }

    private static void verify(Stored stored, char[] password) throws AccountException {
        if (!MessageDigest.isEqual(stored.digest, digest(stored.salt, password))) {
            throw new AccountException(Kind.WRONG_CREDENTIALS, "The password is not right.",
                    "Type the password you sign in with to confirm.");
        }
    }

    private static AccountException locked(Duration wait) {
        long seconds = Math.max(1, (wait.toMillis() + 999) / 1000);
        return new AccountException(Kind.LOCKED_OUT, "Too many wrong passwords. Sign-in is paused for " + seconds
                + " seconds.", "Wait a moment, then try again carefully.", wait, null);
    }

    private byte[] salt(String username) {
        return (username.toLowerCase(Locale.ROOT) + "#" + (saltCounter++) + "#terrascope-sample")
                .getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] digest(byte[] salt, char[] password) {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            sha.update(salt);
            if (password != null) {
                byte[] bytes = new String(password).getBytes(StandardCharsets.UTF_8);
                sha.update(bytes);
                Arrays.fill(bytes, (byte) 0);
            }
            return sha.digest();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is part of every Java runtime", e);
        }
    }

    private static boolean common(char[] candidate) {
        return COMMON.contains(new String(candidate).toLowerCase(Locale.ROOT));
    }

    private static boolean repetitive(char[] candidate) {
        boolean same = true;
        boolean run = true;
        for (int i = 1; i < candidate.length; i++) {
            same &= candidate[i] == candidate[0];
            run &= candidate[i] - candidate[i - 1] == 1;
        }
        return same || run;
    }

    private static int classes(char[] candidate) {
        boolean lower = false;
        boolean upper = false;
        boolean digit = false;
        boolean other = false;
        for (char c : candidate) {
            if (Character.isLowerCase(c)) {
                lower = true;
            } else if (Character.isUpperCase(c)) {
                upper = true;
            } else if (Character.isDigit(c)) {
                digit = true;
            } else {
                other = true;
            }
        }
        return (lower ? 1 : 0) + (upper ? 1 : 0) + (digit ? 1 : 0) + (other ? 1 : 0);
    }

    private static String key(String username) {
        return username.toLowerCase(Locale.ROOT);
    }

    private static void wipe(char[] password) {
        if (password != null) {
            Arrays.fill(password, '\0');
        }
    }

    static Gson gson() {
        return new GsonBuilder()
                .setPrettyPrinting()
                .disableHtmlEscaping()
                .registerTypeAdapter(Instant.class,
                        (JsonSerializer<Instant>) (value, type, context) -> new JsonPrimitive(value.toString()))
                .registerTypeAdapter(Duration.class,
                        (JsonSerializer<Duration>) (value, type, context) -> new JsonPrimitive(value.toString()))
                .registerTypeHierarchyAdapter(Path.class,
                        (JsonSerializer<Path>) (value, type, context) -> new JsonPrimitive(value.toString()))
                .create();
    }
}
