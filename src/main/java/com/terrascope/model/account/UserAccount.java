package com.terrascope.model.account;

import java.time.Instant;

/**
 * @param id                          database id
 * @param username                    unique, case-insensitive, stored as typed
 * @param displayName                 what the UI shows; never blank (falls back to the username)
 * @param lastSignInAt                null before the first sign-in
 * @param authorizedUseAcknowledged   the user confirmed they only scan or capture on networks they
 *                                    own or are authorised to test
 */
public record UserAccount(
        long id,
        String username,
        String displayName,
        Instant createdAt,
        Instant lastSignInAt,
        boolean authorizedUseAcknowledged) {
}
