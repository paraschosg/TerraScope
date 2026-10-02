package com.terrascope.auth;

import com.terrascope.core.EventBus;
import com.terrascope.core.Events.RecordKind;
import com.terrascope.core.Events.RecordsChanged;
import com.terrascope.data.ActivityStore;
import com.terrascope.data.ActivityText;
import com.terrascope.data.Database;
import com.terrascope.data.SettingsStore;
import com.terrascope.data.StorageException;
import com.terrascope.model.account.UserSettings;
import com.terrascope.model.insights.ActivityKind;
import com.terrascope.service.AccountException;
import com.terrascope.service.SettingsService;

import java.time.Clock;
import java.util.Objects;
import java.util.Optional;

/**
 * The settings of the signed-in account, kept in the database and served from memory.
 *
 * <p>A change is noted in the activity log of the account, in words, when the account records
 * its usage after the change.
 */
public final class LocalSettingsService implements SettingsService {

    private final Database database;
    private final EventBus events;
    private final Clock clock;
    private final CurrentAccount current;
    private final SettingsStore settings;
    private final ActivityStore activity;

    public LocalSettingsService(Database database, EventBus events, Clock clock, CurrentAccount current,
                                SettingsStore settings, ActivityStore activity) {
        this.database = database;
        this.events = events;
        this.clock = clock;
        this.current = current;
        this.settings = settings;
        this.activity = activity;
    }

    @Override
    public UserSettings current() {
        return current.settings();
    }

    @Override
    public void update(UserSettings changed) throws AccountException {
        Objects.requireNonNull(changed, "settings");
        long userId = current.session().orElseThrow(AccountErrors::notSignedIn).user().id();
        boolean noted;
        try {
            noted = database.write(connection -> {
                Optional<UserSettings> before = settings.load(connection, userId);
                settings.save(connection, userId, changed);
                String changes = before.map(stored -> SettingsChange.describe(stored, changed)).orElse("");
                if (changes.isEmpty() || !changed.recordUsage()) {
                    return false;
                }
                activity.append(connection, userId, clock.instant(), ActivityKind.SETTINGS, "Changed settings",
                        ActivityText.shortened(changes), null);
                return true;
            });
        } catch (StorageException e) {
            throw AccountErrors.storage(e);
        }
        current.update(userId, changed);
        if (noted) {
            events.publish(new RecordsChanged(RecordKind.ACTIVITY));
        }
    }
}
