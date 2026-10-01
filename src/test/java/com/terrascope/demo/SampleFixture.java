package com.terrascope.demo;

import com.terrascope.core.EventBus;
import com.terrascope.core.Events.AppEvent;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Sample services on a manual clock, with every event recorded. Close after use. */
final class SampleFixture implements AutoCloseable {

    final SampleTime time = SampleTime.manual(SampleTime.REFERENCE);
    final EventBus events = new EventBus();
    final List<AppEvent> published = Collections.synchronizedList(new ArrayList<>());
    final SampleServices services;

    SampleFixture(boolean signedIn) {
        events.subscribe(AppEvent.class, published::add);
        services = SampleServices.create(time, events);
        if (signedIn) {
            services.signInSampleUser();
        }
    }

    /** Moves sample time on in steps, like the wall clock would, and lets the bus deliver. */
    void run(Duration amount) {
        Duration step = Duration.ofMillis(50);
        for (Duration done = Duration.ZERO; done.compareTo(amount) < 0; done = done.plus(step)) {
            time.advance(step);
        }
        drain();
    }

    void drain() {
        events.drain(Duration.ofSeconds(5));
    }

    <T extends AppEvent> List<T> events(Class<T> type) {
        drain();
        synchronized (published) {
            return published.stream().filter(type::isInstance).map(type::cast).toList();
        }
    }

    @Override
    public void close() {
        services.close();
        events.close();
    }
}
