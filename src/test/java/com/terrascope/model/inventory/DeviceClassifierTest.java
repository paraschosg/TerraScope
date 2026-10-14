package com.terrascope.model.inventory;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DeviceClassifierTest {

    private static DeviceType of(String vendor, String hostname, String os, List<Integer> ports, boolean gateway) {
        return DeviceClassifier.classify(vendor, hostname, os, ports, gateway);
    }

    @Test
    void theGatewayIsAlwaysARouter() {
        assertEquals(DeviceType.ROUTER, of("Intel Corporate", "jlaptop.home", "Windows", List.of(135, 445), true),
                "being this computer's gateway beats a laptop-looking name");
        assertEquals(DeviceType.ROUTER, of(null, "speedport.ip", null, List.of(), false));
    }

    @Test
    void nameWinsOverPortsAndVendor() {
        assertEquals(DeviceType.CAMERA, of("Raspberry Pi", "front-doorbell", "Linux", List.of(80), false));
        assertEquals(DeviceType.PRINTER, of(null, "HP-OfficeJet-Pro", null, List.of(80), false));
        assertEquals(DeviceType.SPEAKER, of("Apple, Inc.", "HomePod-Living-Room", null, List.of(7000), false));
        assertEquals(DeviceType.GAME_CONSOLE, of(null, "PlayStation-5", null, List.of(), false));
    }

    @Test
    void fallsBackToVendorThenPortsThenOs() {
        assertEquals(DeviceType.CAMERA, of("Hangzhou Hikvision", null, null, List.of(80, 554), false));
        assertEquals(DeviceType.PRINTER, of(null, null, null, List.of(9100), false), "raw-print port");
        assertEquals(DeviceType.NAS, of(null, null, null, List.of(445, 5000), false));
        assertEquals(DeviceType.COMPUTER, of(null, null, "Windows 11", List.of(), false));
        assertEquals(DeviceType.PHONE, of(null, null, "Android", List.of(), false));
    }

    @Test
    void staysUnknownWhenNothingIsTelling() {
        assertEquals(DeviceType.UNKNOWN, of(null, null, null, List.of(), false));
        assertEquals(DeviceType.UNKNOWN, of("Some Unknown OEM", "device-1234", null, List.of(80), false),
                "a web port alone is not enough to tell what it is");
    }
}
