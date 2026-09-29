package com.terrascope.core;

/** Handle returned by {@link EventBus#subscribe}; closing it stops delivery. Closing twice is harmless. */
@FunctionalInterface
public interface Subscription extends AutoCloseable {

    @Override
    void close();
}
