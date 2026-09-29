package com.terrascope.data;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.OptionalLong;

/**
 * Remembers which account the jobs, sessions, terminals or views of one kind belong to. An id
 * belongs to the account that was signed in when its first event arrived, or to nobody when
 * nobody was; later events do not change that, whoever is signed in by then.
 *
 * <p>Not thread-safe: used by the recorder on the bus dispatcher thread only. Holds the
 * {@value #CAPACITY} most recently used ids, so that ids which never see their last event cannot
 * pile up.
 */
final class Owners {

    static final int CAPACITY = 4096;

    private static final long NOBODY = 0;

    private final Map<String, Long> owners = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Long> eldest) {
            return size() > CAPACITY;
        }
    };

    /** The owner of {@code id}; when this is the first event for the id, binds it to {@code signedIn}. */
    OptionalLong of(String id, OptionalLong signedIn) {
        if (id == null) {
            return OptionalLong.empty();
        }
        long owner = owners.computeIfAbsent(id, unknown -> signedIn.orElse(NOBODY));
        return owner == NOBODY ? OptionalLong.empty() : OptionalLong.of(owner);
    }

    /** Like {@link #of}, and forgets the id: its next event is a first event again. */
    OptionalLong release(String id, OptionalLong signedIn) {
        OptionalLong owner = of(id, signedIn);
        owners.remove(id);
        return owner;
    }

    /** Binds {@code id} to {@code signedIn}, whatever it was bound to: the id is used anew. */
    void rebind(String id, OptionalLong signedIn) {
        if (id != null) {
            owners.put(id, signedIn.orElse(NOBODY));
        }
    }
}
