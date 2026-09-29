package com.terrascope.service;

import com.terrascope.model.account.Session;
import com.terrascope.model.account.UserAccount;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * Accounts and the current session. Thread-safe; every method may block (hashing, storage) and
 * must be called off the JavaFX thread, except {@link #current()} which never blocks.
 *
 * <p>Password arrays are wiped by the service before it returns. Publishes {@code SignedIn} and
 * {@code SignedOut}.
 */
public interface AccountService {

    /** False on a fresh installation: the sign-in screen then opens on "Create account". */
    boolean hasAnyAccount();

    /**
     * Problems with a candidate password, in words for the user; empty when it is acceptable.
     * Does not wipe the array and does not block.
     */
    List<String> passwordProblems(char[] candidate);

    /** Creates the account. Does not sign in. */
    UserAccount register(String username, String displayName, char[] password) throws AccountException;

    /** Signs in and makes the session current. Repeated failures lock the account for a while. */
    Session signIn(String username, char[] password) throws AccountException;

    /** Ends the current session, if any. */
    void signOut();

    Optional<Session> current();

    /** Records that the current user acknowledged the authorised-use notice. Returns the updated account. */
    UserAccount acknowledgeAuthorizedUse() throws AccountException;

    UserAccount updateDisplayName(String displayName) throws AccountException;

    void changePassword(char[] currentPassword, char[] newPassword) throws AccountException;

    /**
     * Writes everything recorded for the current account as one JSON file into {@code directory}.
     *
     * @return the file written
     */
    Path exportData(Path directory) throws AccountException;

    /** Deletes scans, devices, capture summaries and activity of the current account; keeps the account. */
    void deleteRecordedData(char[] password) throws AccountException;

    /** Deletes the current account and everything recorded for it, then signs out. */
    void deleteAccount(char[] password) throws AccountException;
}
