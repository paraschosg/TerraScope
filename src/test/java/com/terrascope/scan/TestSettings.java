package com.terrascope.scan;

import com.terrascope.model.account.UserSettings;
import com.terrascope.service.SettingsService;

import java.util.concurrent.atomic.AtomicReference;

/** Settings in memory; {@link #update} does not publish anything. */
public final class TestSettings implements SettingsService {

    private final AtomicReference<UserSettings> settings = new AtomicReference<>(UserSettings.defaults());

    @Override
    public UserSettings current() {
        return settings.get();
    }

    @Override
    public void update(UserSettings value) {
        settings.set(value);
    }
}
