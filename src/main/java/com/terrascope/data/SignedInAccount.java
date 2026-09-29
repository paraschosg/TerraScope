package com.terrascope.data;

import com.terrascope.service.AccountService;

import java.util.OptionalLong;

/** Whose records the reading services serve: those of the account that is signed in right now. */
public final class SignedInAccount {

    private SignedInAccount() {
    }

    /** The id of the signed-in account; empty while nobody is signed in. Never blocks. */
    public static OptionalLong id(AccountService accounts) {
        return accounts.current()
                .map(session -> OptionalLong.of(session.user().id()))
                .orElseGet(OptionalLong::empty);
    }
}
