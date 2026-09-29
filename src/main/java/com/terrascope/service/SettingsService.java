package com.terrascope.service;

import com.terrascope.model.account.UserSettings;

/** Preferences of the current account. Thread-safe. */
public interface SettingsService {

    /** Never blocks: served from memory. {@link UserSettings#defaults()} while nobody is signed in. */
    UserSettings current();

    /** Stores the settings of the current account and publishes {@code SettingsChanged}. May block. */
    void update(UserSettings settings) throws AccountException;
}
