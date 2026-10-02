package com.terrascope.auth;

import com.terrascope.core.EventBus;
import com.terrascope.core.Events.AccountUpdated;
import com.terrascope.core.Events.SettingsChanged;
import com.terrascope.core.Events.SignedIn;
import com.terrascope.core.Events.SignedOut;
import com.terrascope.model.account.Session;
import com.terrascope.model.account.UserAccount;
import com.terrascope.model.account.UserSettings;

import java.util.Optional;

/**
 * Who is signed in, with their settings. Thread-safe.
 *
 * <p>Reading never blocks. Every change replaces the whole state and announces itself on the bus
 * before the next change can happen, so the events arrive in the order of the changes. A change
 * meant for an account that is not signed in (any more) does not happen.
 */
public final class CurrentAccount {

    private record State(Session session, UserSettings settings) {
    }

    private final EventBus events;
    private volatile State state;

    public CurrentAccount(EventBus events) {
        this.events = events;
    }

    public Optional<Session> session() {
        State current = state;
        return current == null ? Optional.empty() : Optional.of(current.session());
    }

    /** The settings of the signed-in account; the defaults while nobody is signed in. */
    public UserSettings settings() {
        State current = state;
        return current == null ? UserSettings.defaults() : current.settings();
    }

    /** Starts a session, ending the one that is running. Publishes {@code SignedIn}. */
    synchronized void signIn(Session session, UserSettings settings) {
        signOut();
        state = new State(session, settings);
        events.publish(new SignedIn(session));
    }

    /** Ends the session, if any. Publishes {@code SignedOut}. */
    synchronized void signOut() {
        State ended = state;
        if (ended != null) {
            state = null;
            events.publish(new SignedOut(ended.session().user()));
        }
    }

    /** Ends the session if it is the one of {@code userId}. */
    synchronized void signOut(long userId) {
        if (isSignedIn(userId)) {
            signOut();
        }
    }

    /**
     * The signed-in account changed. Publishes {@code AccountUpdated}.
     *
     * @return false, and nothing happened, when {@code user} is not signed in
     */
    synchronized boolean update(UserAccount user) {
        if (!isSignedIn(user.id())) {
            return false;
        }
        state = new State(new Session(user, state.session().startedAt()), state.settings());
        events.publish(new AccountUpdated(user));
        return true;
    }

    /**
     * The settings of the signed-in account changed. Publishes {@code SettingsChanged}.
     *
     * @return false, and nothing happened, when {@code userId} is not signed in
     */
    synchronized boolean update(long userId, UserSettings settings) {
        if (!isSignedIn(userId)) {
            return false;
        }
        state = new State(state.session(), settings);
        events.publish(new SettingsChanged(settings));
        return true;
    }

    private boolean isSignedIn(long userId) {
        State current = state;
        return current != null && current.session().user().id() == userId;
    }
}
