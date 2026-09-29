package com.terrascope.service;

import com.terrascope.model.account.PasswordStrength;
import com.terrascope.model.account.Session;
import com.terrascope.model.account.UserAccount;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * Accounts and the current session. Thread-safe; every method may block (hashing, storage) and
 * must be called off the JavaFX thread, except {@link #current()}, {@link #passwordProblems} and
 * {@link #passwordStrength}, which never block.
 *
 * <p>Password arrays handed to blocking methods are wiped by the service before it returns; a
 * caller that needs the password twice (register, then sign in) clones it first. Publishes
 * {@code SignedIn}, {@code SignedOut} and {@code AccountUpdated}.
 */
public interface AccountService {

    /** False on a fresh installation: the sign-in screen then opens on "Create account". */
    boolean hasAnyAccount();

    /**
     * Problems with a candidate password, in words for the user; empty when it is acceptable.
     * Does not wipe the array.
     */
    List<String> passwordProblems(char[] candidate);

    /**
     * Strength for the meter, consistent with {@link #passwordProblems}: the list is empty exactly
     * when the strength is accepted. Does not wipe the array.
     */
    PasswordStrength passwordStrength(char[] candidate);

    /** Creates the account. Does not sign in. */
    UserAccount register(String username, String displayName, char[] password) throws AccountException;

    /** Signs in and makes the session current. Repeated failures lock the account for a while. */
    Session signIn(String username, char[] password) throws AccountException;

    /** Ends the current session, if any. */
    void signOut();

    /**
     * The signed-in session, if any. Always carries the latest account: after
     * {@link #acknowledgeAuthorizedUse()} or {@link #updateDisplayName} it returns a session with
     * the updated user.
     */
    Optional<Session> current();

    /**
     * Records that the current user acknowledged the authorised-use notice and returns the updated
     * account. From then on {@link #current()} carries it. Publishes {@code AccountUpdated}.
     */
    UserAccount acknowledgeAuthorizedUse() throws AccountException;

    /** Publishes {@code AccountUpdated}. */
    UserAccount updateDisplayName(String displayName) throws AccountException;

    void changePassword(char[] currentPassword, char[] newPassword) throws AccountException;

    /**
     * Writes everything recorded for the current account as one JSON file into {@code directory}.
     *
     * @return the file written
     */
    Path exportData(Path directory) throws AccountException;

    /**
     * Deletes scans, devices, capture summaries and activity of the current account; keeps the
     * account and its settings. Publishes {@code RecordsChanged(ALL)}.
     */
    void deleteRecordedData(char[] password) throws AccountException;

    /** Deletes the current account and everything recorded for it, then signs out. */
    void deleteAccount(char[] password) throws AccountException;
}
