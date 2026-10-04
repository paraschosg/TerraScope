package com.terrascope.demo;

import com.terrascope.core.EventBus;
import com.terrascope.core.Events.RecordKind;
import com.terrascope.core.Events.RecordsChanged;
import com.terrascope.model.inventory.Device;
import com.terrascope.model.inventory.DeviceSighting;
import com.terrascope.service.InventoryService;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Devices the signed-in sample account has seen. Everything is empty while nobody is signed in.
 * Thread-safe; nothing blocks.
 */
final class SampleInventory implements InventoryService {

    private final SampleAccounts accounts;
    private final EventBus events;
    private final SampleTime time;

    SampleInventory(SampleAccounts accounts, EventBus events, SampleTime time) {
        this.accounts = accounts;
        this.events = events;
        this.time = time;
    }

    @Override
    public List<Device> devices(String query) {
        String wanted = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        Instant now = time.now();
        return stored()
                .map(device -> device.toDevice(now))
                .filter(device -> wanted.isEmpty() || matches(device, wanted))
                .sorted(Comparator.comparing(Device::lastSeen).reversed().thenComparingLong(Device::id))
                .toList();
    }

    @Override
    public Optional<Device> device(long deviceId) {
        return accounts.currentRecords().flatMap(records -> records.device(deviceId)).map(d -> d.toDevice(time.now()));
    }

    @Override
    public Optional<Device> deviceByAddress(String address) {
        return accounts.currentRecords().flatMap(records -> records.byAddress(address)).map(d -> d.toDevice(time.now()));
    }

    @Override
    public Optional<Device> deviceOf(String address, String mac) {
        return accounts.currentRecords().flatMap(records -> records.find(address, mac)).map(d -> d.toDevice(time.now()));
    }

    @Override
    public Device describe(long deviceId, String label, String notes) {
        Device device = accounts.currentRecords().flatMap(records -> records.describe(deviceId, label, notes))
                .map(d -> d.toDevice(time.now()))
                .orElseThrow(() -> new NoSuchElementException("No device " + deviceId));
        events.publish(new RecordsChanged(RecordKind.DEVICES));
        return device;
    }

    @Override
    public Device markKnown(long deviceId) {
        Device device = accounts.currentRecords().flatMap(records -> records.markKnown(deviceId))
                .map(d -> d.toDevice(time.now()))
                .orElseThrow(() -> new NoSuchElementException("No device " + deviceId));
        events.publish(new RecordsChanged(RecordKind.DEVICES));
        return device;
    }

    @Override
    public List<DeviceSighting> sightings(long deviceId, int limit) {
        return accounts.currentRecords().flatMap(records -> records.device(deviceId))
                .map(device -> device.sightings().stream().limit(Math.max(0, limit)).toList())
                .orElse(List.of());
    }

    @Override
    public void forget(long deviceId) {
        if (accounts.currentRecords().map(records -> records.forget(deviceId)).orElse(false)) {
            events.publish(new RecordsChanged(RecordKind.DEVICES));
        }
    }

    @Override
    public long countDevices() {
        return stored().count();
    }

    private Stream<AccountRecords.StoredDevice> stored() {
        return accounts.currentRecords().map(AccountRecords::devices).orElse(List.of()).stream();
    }

    private static boolean matches(Device device, String wanted) {
        return Stream.of(device.address(), device.mac(), device.vendor(), device.hostname(), device.label(),
                        device.notes())
                .anyMatch(value -> value != null && value.toLowerCase(Locale.ROOT).contains(wanted));
    }
}
