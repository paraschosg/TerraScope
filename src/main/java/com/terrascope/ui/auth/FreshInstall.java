package com.terrascope.ui.auth;

import com.terrascope.core.AppContext;
import com.terrascope.model.account.PasswordStrength;
import com.terrascope.model.account.Session;
import com.terrascope.model.account.UserAccount;
import com.terrascope.service.AccountException;
import com.terrascope.service.AccountService;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * For snapshots and tests: the same context, but its account service says that no account exists
 * yet, as on a fresh installation. Everything else is passed through.
 */
final class FreshInstall implements AccountService {

    private final AccountService delegate;

    private FreshInstall(AccountService delegate) {
        this.delegate = delegate;
    }

    /** A context over the services of {@code app} whose accounts report a fresh installation. */
    static AppContext of(AppContext app) {
        return AppContext.builder(app.paths(), app.events())
                .demo(app.demo())
                .accounts(new FreshInstall(app.accounts()))
                .settings(app.settings())
                .scans(app.scans())
                .network(app.network())
                .captures(app.captures())
                .history(app.history())
                .inventory(app.inventory())
                .insights(app.insights())
                .terminals(app.terminals())
                .build();
    }

    @Override
    public boolean hasAnyAccount() {
        return false;
    }

    @Override
    public List<String> passwordProblems(char[] candidate) {
        return delegate.passwordProblems(candidate);
    }

    @Override
    public PasswordStrength passwordStrength(char[] candidate) {
        return delegate.passwordStrength(candidate);
    }

    @Override
    public UserAccount register(String username, String displayName, char[] password) throws AccountException {
        return delegate.register(username, displayName, password);
    }

    @Override
    public Session signIn(String username, char[] password) throws AccountException {
        return delegate.signIn(username, password);
    }

    @Override
    public void signOut() {
        delegate.signOut();
    }

    @Override
    public Optional<Session> current() {
        return delegate.current();
    }

    @Override
    public UserAccount acknowledgeAuthorizedUse() throws AccountException {
        return delegate.acknowledgeAuthorizedUse();
    }

    @Override
    public UserAccount updateDisplayName(String displayName) throws AccountException {
        return delegate.updateDisplayName(displayName);
    }

    @Override
    public void changePassword(char[] currentPassword, char[] newPassword) throws AccountException {
        delegate.changePassword(currentPassword, newPassword);
    }

    @Override
    public Path exportData(Path directory) throws AccountException {
        return delegate.exportData(directory);
    }

    @Override
    public void deleteRecordedData(char[] password) throws AccountException {
        delegate.deleteRecordedData(password);
    }

    @Override
    public void deleteAccount(char[] password) throws AccountException {
        delegate.deleteAccount(password);
    }
}
