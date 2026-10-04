package com.terrascope.data;

import com.terrascope.core.EventBus;
import com.terrascope.core.Events.RecordKind;
import com.terrascope.core.Events.RecordsChanged;
import com.terrascope.model.inventory.Device;
import com.terrascope.model.inventory.DeviceSighting;
import com.terrascope.service.AccountService;
import com.terrascope.service.InventoryService;

import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * The devices of the signed-in account, read from the database.
 *
 * <p>{@link #describe} and {@link #markKnown} throw {@link NoSuchElementException} when the
 * signed-in account has no such device, which includes that nobody is signed in. Every method
 * throws {@link StorageException} when the database cannot be read or written.
 */
final class StoredInventoryService implements InventoryService {

    private final Database database;
    private final EventBus events;
    private final AccountService accounts;
    private final DeviceStore devices;

    StoredInventoryService(Database database, EventBus events, AccountService accounts, DeviceStore devices) {
        this.database = database;
        this.events = events;
        this.accounts = accounts;
        this.devices = devices;
    }

    @Override
    public List<Device> devices(String query) {
        OptionalLong user = SignedInAccount.id(accounts);
        if (user.isEmpty()) {
            return List.of();
        }
        return List.copyOf(database.read(connection -> devices.list(connection, user.getAsLong(), query)));
    }

    @Override
    public long countDevices() {
        OptionalLong user = SignedInAccount.id(accounts);
        if (user.isEmpty()) {
            return 0;
        }
        return database.read(connection -> devices.count(connection, user.getAsLong()));
    }

    @Override
    public Optional<Device> device(long deviceId) {
        OptionalLong user = SignedInAccount.id(accounts);
        if (user.isEmpty()) {
            return Optional.empty();
        }
        return database.read(connection -> devices.byId(connection, user.getAsLong(), deviceId));
    }

    @Override
    public Optional<Device> deviceByAddress(String address) {
        OptionalLong user = SignedInAccount.id(accounts);
        if (user.isEmpty()) {
            return Optional.empty();
        }
        return database.read(connection -> devices.mostRecentAt(connection, user.getAsLong(), address));
    }

    @Override
    public Optional<Device> deviceOf(String address, String mac) {
        OptionalLong user = SignedInAccount.id(accounts);
        if (user.isEmpty()) {
            return Optional.empty();
        }
        return database.read(connection -> devices.identify(connection, user.getAsLong(), address, mac));
    }

    @Override
    public Device describe(long deviceId, String label, String notes) {
        String name = label == null || label.isBlank() ? null : label.strip();
        String text = notes == null ? "" : notes.strip();
        long userId = ownerOf(deviceId);
        Device described = database.write(connection ->
                devices.describe(connection, userId, deviceId, name, text)
                        ? devices.byId(connection, userId, deviceId).orElse(null)
                        : null);
        return changed(deviceId, described);
    }

    @Override
    public Device markKnown(long deviceId) {
        long userId = ownerOf(deviceId);
        Device known = database.write(connection ->
                devices.markKnown(connection, userId, deviceId)
                        ? devices.byId(connection, userId, deviceId).orElse(null)
                        : null);
        return changed(deviceId, known);
    }

    @Override
    public List<DeviceSighting> sightings(long deviceId, int limit) {
        OptionalLong user = SignedInAccount.id(accounts);
        if (user.isEmpty()) {
            return List.of();
        }
        return List.copyOf(database.read(connection ->
                devices.sightings(connection, user.getAsLong(), deviceId, limit)));
    }

    @Override
    public void forget(long deviceId) {
        OptionalLong user = SignedInAccount.id(accounts);
        if (user.isEmpty()) {
            return;
        }
        if (database.write(connection -> devices.forget(connection, user.getAsLong(), deviceId))) {
            events.publish(new RecordsChanged(RecordKind.DEVICES));
        }
    }

    private long ownerOf(long deviceId) {
        return SignedInAccount.id(accounts).orElseThrow(() -> unknown(deviceId));
    }

    private Device changed(long deviceId, Device device) {
        if (device == null) {
            throw unknown(deviceId);
        }
        events.publish(new RecordsChanged(RecordKind.DEVICES));
        return device;
    }

    private static NoSuchElementException unknown(long deviceId) {
        return new NoSuchElementException("This account has no device " + deviceId);
    }
}
