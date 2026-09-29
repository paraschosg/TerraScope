package com.terrascope.model.account;

import java.time.Instant;

/** A signed-in user. There is at most one session per running app. */
public record Session(UserAccount user, Instant startedAt) {
}
