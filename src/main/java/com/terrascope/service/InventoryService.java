package com.terrascope.service;

import com.terrascope.model.inventory.Device;
import com.terrascope.model.inventory.DeviceSighting;

import java.util.List;
import java.util.Optional;

/**
 * Devices the current account has seen. Thread-safe. Methods read storage and belong off the
 * JavaFX thread. Everything is empty while nobody is signed in.
 */
public interface InventoryService {

    /**
     * Most recently seen first.
     *
     * @param query matches address, MAC, vendor, hostname, label and notes; blank = all
     */
    List<Device> devices(String query);

    Optional<Device> device(long deviceId);

    /** The device most recently seen at this address; older devices can still carry the same last known address. */
    Optional<Device> deviceByAddress(String address);

    /**
     * The device a host with this address and MAC is recorded as: the device with that MAC when
     * {@code mac} is not null, else the device most recently seen at the address. Empty when this
     * account has not seen it.
     */
    Optional<Device> deviceOf(String address, String mac);

    /** Sets the user's label and notes; publishes {@code RecordsChanged(DEVICES)}. */
    Device describe(long deviceId, String label, String notes);

    /** Clears the "new" state of the device; publishes {@code RecordsChanged(DEVICES)}. */
    Device markKnown(long deviceId);

    /** Newest first. */
    List<DeviceSighting> sightings(long deviceId, int limit);

    /** Removes the device and its sightings; publishes {@code RecordsChanged(DEVICES)}. */
    void forget(long deviceId);

    /**
     * How many devices the current account has seen, without loading them; 0 while nobody is
     * signed in. Reads storage: call off the JavaFX thread.
     */
    long countDevices();
}
