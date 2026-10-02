package com.terrascope.auth;

import com.terrascope.auth.PasswordPolicy.Judgement;
import com.terrascope.service.AccountException;
import com.terrascope.service.AccountException.Kind;

import java.time.Duration;

/** The account errors in the words the user reads: what happened, and what to do about it. */
final class AccountErrors {

    private AccountErrors() {
    }

    static AccountException invalidUsername() {
        return new AccountException(Kind.INVALID_USERNAME,
                "That user name cannot be used.",
                "Use " + LocalAccountService.SHORTEST_USERNAME + " to " + LocalAccountService.LONGEST_USERNAME
                        + " letters (a to z), digits, dots, dashes or underscores.");
    }

    static AccountException usernameTaken(String username) {
        return new AccountException(Kind.USERNAME_TAKEN,
                "The user name \"" + username + "\" is already taken.",
                "Choose another user name, or sign in if the account is yours.");
    }

    static AccountException weakPassword(Judgement judgement) {
        return new AccountException(Kind.WEAK_PASSWORD,
                "That password is too easy to guess.",
                String.join(" ", judgement.problems()));
    }

    /** The same for an unknown user name and for a wrong password: it must not tell which one it was. */
    static AccountException wrongCredentials() {
        return new AccountException(Kind.WRONG_CREDENTIALS,
                "The user name or the password is not right.",
                "Check both and try again.");
    }

    static AccountException wrongPassword() {
        return new AccountException(Kind.WRONG_CREDENTIALS,
                "The password is not right.",
                "Type the password of this account and try again.");
    }

    static AccountException lockedOut(Duration retryAfter) {
        return new AccountException(Kind.LOCKED_OUT,
                "Too many wrong passwords. The account is locked for a while.",
                "Try again in " + waiting(retryAfter) + ".",
                retryAfter, null);
    }

    static AccountException notSignedIn() {
        return new AccountException(Kind.NOT_SIGNED_IN,
                "Nobody is signed in.",
                "Sign in and try again.");
    }

    static AccountException storage(Throwable cause) {
        return new AccountException(Kind.STORAGE,
                "TerraScope could not read or save the account data.",
                "Check that the disk is not full and that TerraScope may write to its folder, then try again.",
                null, cause);
    }

    static AccountException exportFailed(Throwable cause) {
        return new AccountException(Kind.STORAGE,
                "The export could not be written.",
                "Choose a folder you may write to, with enough free space, and try again.",
                null, cause);
    }

    /** "4 min 12 s", "12 s", "1 h 0 min". */
    private static String waiting(Duration duration) {
        long seconds = Math.max(1, duration.toSeconds() + (duration.getNano() > 0 ? 1 : 0));
        if (seconds < 60) {
            return seconds + " s";
        }
        if (seconds < 3600) {
            return seconds / 60 + " min " + seconds % 60 + " s";
        }
        return seconds / 3600 + " h " + seconds % 3600 / 60 + " min";
    }
}
