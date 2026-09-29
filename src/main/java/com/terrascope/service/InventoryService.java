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

    Optional<Device> deviceByAddress(String address);

    /** Sets the user's label and notes; publishes {@code RecordsChanged(DEVICES)}. */
    Device describe(long deviceId, String label, String notes);

    /** Newest first. */
    List<DeviceSighting> sightings(long deviceId, int limit);

    /** Removes the device and its sightings; publishes {@code RecordsChanged(DEVICES)}. */
    void forget(long deviceId);
}
