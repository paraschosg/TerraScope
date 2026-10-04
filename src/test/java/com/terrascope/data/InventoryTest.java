package com.terrascope.data;

import com.terrascope.core.Events.DeviceFirstSeen;
import com.terrascope.core.Events.RecordKind;
import com.terrascope.model.inventory.Device;
import com.terrascope.model.inventory.DeviceSighting;
import com.terrascope.model.scan.ScanRequest;
import com.terrascope.model.scan.ScanState;
import com.terrascope.service.InventoryService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.NoSuchElementException;

import static com.terrascope.data.Samples.HostBuilder;
import static com.terrascope.data.Samples.completed;
import static com.terrascope.data.Samples.host;
import static com.terrascope.data.Samples.pingSweepOf;
import static com.terrascope.data.Samples.quickScanOf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InventoryTest {

    private static final String HOME_NET = "192.168.1.0/24";

    @TempDir
    Path home;

    private TestModule data;
    private MutableClock clock;
    private InventoryService inventory;
    private int jobs;

    @BeforeEach
    void open() throws Exception {
        data = TestModule.open(home);
        clock = data.clock();
        inventory = data.inventory();
        data.registerAndSignIn("alex");
    }

    @AfterEach
    void close() {
        data.close();
    }

    /** Records a completed scan an hour after the previous one. */
    private void scan(ScanRequest request, HostBuilder... hosts) {
        scan(request, ScanState.COMPLETED, hosts);
    }

    private void scan(ScanRequest request, ScanState state, HostBuilder... hosts) {
        clock.advance(Duration.ofHours(1));
        jobs++;
        data.scanned(Samples.finished("job-" + jobs, request, state, clock.instant(), List.of(), hosts));
    }

    private Device only() {
        List<Device> devices = inventory.devices("");
        assertEquals(1, devices.size(), devices.toString());
        return devices.getFirst();
    }

    // Identity ---------------------------------------------------------------------------------

    @Test
    void theSameMacAtANewAddressIsTheSameDevice() {
        scan(quickScanOf(HOME_NET), host("192.168.1.10").mac("aa:bb:cc:dd:ee:01").open(22));
        scan(quickScanOf(HOME_NET), host("192.168.1.23").mac("AA-BB-CC-DD-EE-01").open(22, 80));

        Device device = only();
        assertEquals("192.168.1.23", device.address());
        assertEquals("AA:BB:CC:DD:EE:01", device.mac());
        assertEquals(2, device.timesSeen());
        assertEquals(List.of(22, 80), device.openPorts());
        assertEquals(List.of("192.168.1.23", "192.168.1.10"),
                inventory.sightings(device.id(), 10).stream().map(DeviceSighting::address).toList());
        assertEquals(device, inventory.deviceOf("192.168.1.10", "aa:bb:cc:dd:ee:01").orElseThrow());
        assertEquals(device, inventory.deviceByAddress("192.168.1.23").orElseThrow());
        assertTrue(inventory.deviceByAddress("192.168.1.10").isEmpty());
        assertEquals(1, data.seen(DeviceFirstSeen.class).size());
    }

    @Test
    void withoutMacTheAddressIdentifiesTheDevice() {
        scan(quickScanOf(HOME_NET), host("192.168.1.30").named("printer.lan").open(9100));
        scan(quickScanOf(HOME_NET), host("192.168.1.30").open(9100, 631));

        Device device = only();
        assertNull(device.mac());
        assertEquals(2, device.timesSeen());
        assertEquals("printer.lan", device.hostname());
        assertEquals(device, inventory.deviceOf("192.168.1.30", null).orElseThrow());
        assertTrue(inventory.deviceOf("192.168.1.31", null).isEmpty());
    }

    @Test
    void aLocallyAdministeredMacIdentifiesLikeAnyOther() {
        scan(quickScanOf(HOME_NET), host("192.168.1.40").mac("DA:A1:19:5E:00:01"));
        scan(quickScanOf(HOME_NET), host("192.168.1.41").mac("da:a1:19:5e:00:01"));
        scan(quickScanOf(HOME_NET), host("192.168.1.41").mac("DA:A1:19:5E:00:02"));

        List<Device> devices = inventory.devices("");
        assertEquals(2, devices.size());
        Device first = inventory.deviceOf("192.168.1.41", "DA:A1:19:5E:00:01").orElseThrow();
        Device second = inventory.deviceOf("192.168.1.41", "DA:A1:19:5E:00:02").orElseThrow();
        assertEquals(2, first.timesSeen());
        assertEquals(1, second.timesSeen());
        assertEquals(second, inventory.deviceByAddress("192.168.1.41").orElseThrow());
        assertTrue(inventory.deviceOf("192.168.1.41", "DA:A1:19:5E:00:03").isEmpty());
    }

    @Test
    void twoDevicesCanShareTheirLastKnownAddress() {
        scan(quickScanOf(HOME_NET), host("192.168.1.5").mac("00:11:22:33:44:01").named("old-laptop"));
        scan(quickScanOf(HOME_NET), host("192.168.1.5").mac("00:11:22:33:44:02").named("new-phone"));

        List<Device> devices = inventory.devices("");
        assertEquals(List.of("new-phone", "old-laptop"), devices.stream().map(Device::hostname).toList());
        assertTrue(devices.stream().allMatch(device -> device.address().equals("192.168.1.5")));
        assertEquals("new-phone", inventory.deviceByAddress("192.168.1.5").orElseThrow().hostname());
        assertEquals("old-laptop", inventory.deviceOf("192.168.1.5", "00:11:22:33:44:01").orElseThrow().hostname());

        scan(quickScanOf(HOME_NET), host("192.168.1.5"));

        assertEquals(2, inventory.deviceOf("192.168.1.5", "00:11:22:33:44:02").orElseThrow().timesSeen());
        assertEquals(1, inventory.deviceOf("192.168.1.5", "00:11:22:33:44:01").orElseThrow().timesSeen());
    }

    @Test
    void macAddressesThatIdentifyNothingCountAsNone() {
        scan(quickScanOf(HOME_NET), host("192.168.1.50").mac("00:00:00:00:00:00"),
                host("192.168.1.51").mac("not a mac"));

        List<Device> devices = inventory.devices("");
        assertEquals(2, devices.size());
        assertTrue(devices.stream().allMatch(device -> device.mac() == null));
    }

    @Test
    void twoHostsOfOneScanThatAreOneDeviceCountOnce() {
        scan(quickScanOf("192.168.1.0/24, 192.168.2.0/24"),
                host("192.168.1.60").mac("00:11:22:33:44:60"),
                host("192.168.2.60").mac("00:11:22:33:44:60"));

        Device device = only();
        assertEquals(1, device.timesSeen());
        assertEquals(1, inventory.sightings(device.id(), 10).size());
    }

    // What a device is now ---------------------------------------------------------------------

    @Test
    void aDeviceGoesOfflineWhenACompletedScanOfItsAddressMissesIt() {
        scan(quickScanOf(HOME_NET), host("192.168.1.10"), host("192.168.1.11"));
        scan(quickScanOf(HOME_NET), host("192.168.1.10"));

        assertTrue(inventory.deviceByAddress("192.168.1.10").orElseThrow().online());
        assertFalse(inventory.deviceByAddress("192.168.1.11").orElseThrow().online());

        scan(quickScanOf("192.168.1.11"), host("192.168.1.11"));
        assertTrue(inventory.deviceByAddress("192.168.1.11").orElseThrow().online());
    }

    @Test
    void aScanThatDidNotCoverTheAddressOrDidNotCompleteLeavesItOnline() {
        scan(quickScanOf(HOME_NET), host("192.168.1.10"));
        scan(quickScanOf("10.0.0.0/24"), host("10.0.0.1"));
        scan(quickScanOf("192.168.1.1-9, 192.168.1.11-254"));
        scan(quickScanOf("192.168.1.0/24, !192.168.1.10"));
        scan(quickScanOf(HOME_NET), ScanState.CANCELLED);
        scan(quickScanOf(HOME_NET), ScanState.FAILED);

        assertTrue(inventory.deviceByAddress("192.168.1.10").orElseThrow().online());

        scan(quickScanOf("192.168.1.5-15"));
        assertFalse(inventory.deviceByAddress("192.168.1.10").orElseThrow().online());
    }

    @Test
    void aDeviceIsNewForSevenDaysOrUntilMarkedAsKnown() {
        scan(quickScanOf(HOME_NET), host("192.168.1.10"), host("192.168.1.11"));
        Device first = inventory.deviceByAddress("192.168.1.10").orElseThrow();
        assertTrue(first.recent());
        data.forgetEvents();

        Device known = inventory.markKnown(first.id());

        assertFalse(known.recent());
        assertFalse(inventory.device(first.id()).orElseThrow().recent());
        assertTrue(inventory.deviceByAddress("192.168.1.11").orElseThrow().recent());
        data.settle();
        assertEquals(List.of(RecordKind.DEVICES), data.changedKinds());

        clock.advance(Duration.ofDays(7).plusMinutes(1));
        assertFalse(inventory.deviceByAddress("192.168.1.11").orElseThrow().recent());
    }

    @Test
    void aGatewayStaysAGateway() {
        scan(quickScanOf(HOME_NET), host("192.168.1.1").gateway());
        scan(quickScanOf(HOME_NET), host("192.168.1.1"));

        assertTrue(only().gateway());
    }

    @Test
    void openPortsComeFromTheLatestScanThatLookedAtPorts() {
        scan(quickScanOf(HOME_NET), host("192.168.1.10").open(22, 80));
        scan(pingSweepOf(HOME_NET), host("192.168.1.10"));

        Device device = only();
        assertEquals(List.of(22, 80), device.openPorts());
        assertEquals(List.of(List.of(), List.of(22, 80)), inventory.sightings(device.id(), 10).stream()
                .map(DeviceSighting::openPorts).toList());

        scan(quickScanOf(HOME_NET), host("192.168.1.10").open(443)
                .port(53, com.terrascope.model.scan.TransportProtocol.UDP, com.terrascope.model.scan.PortState.OPEN,
                        null));
        assertEquals(List.of(443), only().openPorts());
    }

    @Test
    void aLateScanDoesNotOverwriteWhatANewerOneSaw() {
        clock.advance(Duration.ofHours(5));
        data.scanned(completed("newer", quickScanOf(HOME_NET), clock.instant(),
                host("192.168.1.10").mac("00:11:22:33:44:55").named("new-name").open(443)));
        data.scanned(completed("older", quickScanOf(HOME_NET), clock.instant().minus(Duration.ofHours(3)),
                host("192.168.1.99").mac("00:11:22:33:44:55").named("old-name").open(22)));

        Device device = only();
        assertEquals("192.168.1.10", device.address());
        assertEquals("new-name", device.hostname());
        assertEquals(List.of(443), device.openPorts());
        assertEquals(clock.instant().minus(Duration.ofHours(3)).plus(Samples.SCAN_TIME), device.firstSeen());
        assertEquals(clock.instant().plus(Samples.SCAN_TIME), device.lastSeen());
        assertEquals(2, device.timesSeen());
    }

    // Sightings --------------------------------------------------------------------------------

    @Test
    void aSightingPointsToItsScanOnlyWhileTheScanIsKept() throws Exception {
        scan(quickScanOf(HOME_NET), host("192.168.1.10"));
        long scanId = data.history().scans("", 1, 0).getFirst().id();
        data.change(settings -> settings.recordScans(false));
        scan(quickScanOf(HOME_NET), host("192.168.1.10"));

        Device device = only();
        assertEquals(List.of(0L, scanId), inventory.sightings(device.id(), 10).stream()
                .map(DeviceSighting::scanId).toList());

        data.history().deleteScan(scanId);

        assertEquals(List.of(0L, 0L), inventory.sightings(device.id(), 10).stream()
                .map(DeviceSighting::scanId).toList());
        assertEquals(2, only().timesSeen());
        assertEquals(1, inventory.sightings(device.id(), 1).size());
    }

    // Changes by the user ----------------------------------------------------------------------

    @Test
    void describingSetsLabelAndNotesAndAnnouncesIt() {
        scan(quickScanOf(HOME_NET), host("192.168.1.10").vendor("Acme"));
        long deviceId = only().id();
        data.forgetEvents();

        Device described = inventory.describe(deviceId, "  Living room TV ", " bought 2024 ");

        assertEquals("Living room TV", described.label());
        assertEquals("bought 2024", described.notes());
        assertEquals("Living room TV", described.displayName());
        assertEquals(described, inventory.device(deviceId).orElseThrow());
        Device cleared = inventory.describe(deviceId, " ", null);
        assertNull(cleared.label());
        assertEquals("", cleared.notes());
        assertEquals("Acme 192.168.1.10", cleared.displayName());
        data.settle();
        assertEquals(List.of(RecordKind.DEVICES, RecordKind.DEVICES), data.changedKinds());
    }

    @Test
    void unknownDevicesCannotBeChanged() {
        assertThrows(NoSuchElementException.class, () -> inventory.describe(999, "x", ""));
        assertThrows(NoSuchElementException.class, () -> inventory.markKnown(999));
        inventory.forget(999);
        data.accounts().signOut();
        assertThrows(NoSuchElementException.class, () -> inventory.markKnown(1));
    }

    @Test
    void forgettingRemovesTheDeviceAndItsSightings() {
        scan(quickScanOf(HOME_NET), host("192.168.1.10"), host("192.168.1.11"));
        Device forgotten = inventory.deviceByAddress("192.168.1.10").orElseThrow();
        data.forgetEvents();

        inventory.forget(forgotten.id());

        assertEquals(List.of("192.168.1.11"), inventory.devices("").stream().map(Device::address).toList());
        assertEquals(List.of(), inventory.sightings(forgotten.id(), 10));
        assertEquals(0, data.number("SELECT COUNT(*) FROM device_sightings WHERE device_id = ?", forgotten.id()));
        data.settle();
        assertEquals(List.of(RecordKind.DEVICES), data.changedKinds());
    }

    @Test
    void devicesAreCountedPerAccount() throws Exception {
        assertEquals(0, inventory.countDevices());
        scan(quickScanOf(HOME_NET), host("192.168.1.10"), host("192.168.1.11"), host("192.168.1.12"));
        assertEquals(3, inventory.countDevices());

        inventory.forget(inventory.deviceByAddress("192.168.1.10").orElseThrow().id());
        assertEquals(2, inventory.countDevices());

        data.accounts().signOut();
        assertEquals(0, inventory.countDevices());
        data.registerAndSignIn("sam");
        assertEquals(0, inventory.countDevices());
    }

    @Test
    void searchLooksAtAddressMacVendorNameLabelAndNotes() {
        scan(quickScanOf(HOME_NET),
                host("192.168.1.10").mac("00:11:22:33:44:10").vendor("Raspberry Pi Trading"),
                host("192.168.1.11").named("printer.lan"),
                host("192.168.1.12"));
        Device third = inventory.deviceByAddress("192.168.1.12").orElseThrow();
        inventory.describe(third.id(), "Kitchen", "50% brighter_than before");

        assertEquals(List.of("192.168.1.10"), addressesMatching("raspberry"));
        assertEquals(List.of("192.168.1.10"), addressesMatching("33:44:10"));
        assertEquals(List.of("192.168.1.11"), addressesMatching("PRINTER"));
        assertEquals(List.of("192.168.1.12"), addressesMatching("kitchen"));
        assertEquals(List.of("192.168.1.12"), addressesMatching("50%"));
        assertEquals(List.of("192.168.1.12"), addressesMatching("brighter_than"));
        assertEquals(List.of(), addressesMatching("0%b"));
        assertEquals(List.of("192.168.1.11"), addressesMatching("1.11"));
        assertEquals(3, addressesMatching("  ").size());
    }

    private List<String> addressesMatching(String query) {
        return inventory.devices(query).stream().map(Device::address).sorted().toList();
    }

    @Test
    void nothingIsServedWhileNobodyIsSignedIn() {
        scan(quickScanOf(HOME_NET), host("192.168.1.10"));
        long deviceId = only().id();

        data.accounts().signOut();

        assertEquals(List.of(), inventory.devices(""));
        assertTrue(inventory.device(deviceId).isEmpty());
        assertTrue(inventory.deviceByAddress("192.168.1.10").isEmpty());
        assertTrue(inventory.deviceOf("192.168.1.10", null).isEmpty());
        assertEquals(List.of(), inventory.sightings(deviceId, 10));
        inventory.forget(deviceId);
        assertEquals(1, data.number("SELECT COUNT(*) FROM devices"));
    }
}
