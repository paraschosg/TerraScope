package com.terrascope.scan;

import com.terrascope.model.account.PasswordStrength;
import com.terrascope.model.account.Session;
import com.terrascope.model.account.UserAccount;
import com.terrascope.service.AccountService;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

/** The account side of the scan module's world, in memory. */
public final class TestAccounts implements AccountService {

    private final AtomicReference<Session> session = new AtomicReference<>();

    /** Signed in as a user who acknowledged the notice. */
    public static TestAccounts acknowledged() {
        TestAccounts accounts = new TestAccounts();
        accounts.signInAs(true);
        return accounts;
    }

    public void signInAs(boolean acknowledged) {
        UserAccount user = new UserAccount(1, "tester", "Tester", Instant.EPOCH, Instant.EPOCH, acknowledged);
        session.set(new Session(user, Instant.EPOCH));
    }

    public void signOutQuietly() {
        session.set(null);
    }

    @Override
    public Optional<Session> current() {
        return Optional.ofNullable(session.get());
    }

    // The rest of AccountService is not needed by the scan module.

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
        session.set(null);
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
