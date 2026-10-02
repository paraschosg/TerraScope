package com.terrascope.terminal;

import com.terrascope.core.EventBus;
import com.terrascope.core.Events.SettingsChanged;
import com.terrascope.model.account.UserSettings;
import com.terrascope.service.SettingsService;

/** Settings held in memory; {@link #update} publishes {@code SettingsChanged} as the real service does. */
final class FixedSettings implements SettingsService {

    private final EventBus events;
    private volatile UserSettings current;

    FixedSettings(EventBus events, UserSettings initial) {
        this.events = events;
        this.current = initial;
    }

    @Override
    public UserSettings current() {
        return current;
    }

    @Override
    public void update(UserSettings settings) {
        current = settings;
        events.publish(new SettingsChanged(settings));
    }
}
