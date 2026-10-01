package com.terrascope.capture;

import com.terrascope.model.account.PasswordStrength;
import com.terrascope.model.account.Session;
import com.terrascope.model.account.UserAccount;
import com.terrascope.model.account.UserSettings;
import com.terrascope.service.AccountService;
import com.terrascope.service.SettingsService;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** An account service with one settable session, and default settings; only what capture uses works. */
public final class TestAccounts implements AccountService {

    private volatile Session session;
    private volatile UserSettings settings = UserSettings.defaults();

    public static TestAccounts acknowledged() {
        TestAccounts accounts = new TestAccounts();
        accounts.signIn(true);
        return accounts;
    }

    public void signIn(boolean acknowledged) {
        session = new Session(new UserAccount(1, "tester", "Tester", Instant.EPOCH, Instant.EPOCH, acknowledged),
                Instant.EPOCH);
    }

    public void signOutQuietly() {
        session = null;
    }

    /** Settings of the account; {@link SettingsService#update} replaces them. */
    public SettingsService settings() {
        return new SettingsService() {
            @Override
            public UserSettings current() {
                return settings;
            }

            @Override
            public void update(UserSettings value) {
                settings = value;
            }
        };
    }

    @Override
    public boolean hasAnyAccount() {
        return true;
    }

    @Override
    public List<String> passwordProblems(char[] candidate) {
        throw new UnsupportedOperationException();
    }

    @Override
    public PasswordStrength passwordStrength(char[] candidate) {
        throw new UnsupportedOperationException();
    }

    @Override
    public UserAccount register(String username, String displayName, char[] password) {
        throw new UnsupportedOperationException();
    }

    @Override
    public Session signIn(String username, char[] password) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void signOut() {
        session = null;
    }

    @Override
    public Optional<Session> current() {
        return Optional.ofNullable(session);
    }

    @Override
    public UserAccount acknowledgeAuthorizedUse() {
        throw new UnsupportedOperationException();
    }

    @Override
    public UserAccount updateDisplayName(String displayName) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void changePassword(char[] currentPassword, char[] newPassword) {
        throw new UnsupportedOperationException();
    }

    @Override
    public Path exportData(Path directory) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void deleteRecordedData(char[] password) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void deleteAccount(char[] password) {
        throw new UnsupportedOperationException();
    }
}
