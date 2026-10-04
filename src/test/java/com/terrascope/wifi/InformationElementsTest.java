package com.terrascope.wifi;

import com.terrascope.model.wifi.WifiSecurity;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InformationElementsTest {

    private static final int PRIVACY = InformationElements.CAPABILITY_PRIVACY;

    @Test
    void rsnWithPskIsWpa2() {
        var parsed = InformationElements.parse(ies(rsn(new int[] {4}, new int[] {2})), PRIVACY);
        assertEquals(WifiSecurity.WPA2, parsed.security());
        assertFalse(parsed.tkip());
    }

    @Test
    void saeIsWpa3AndSaePlusPskIsTransitionMode() {
        assertEquals(WifiSecurity.WPA3, InformationElements.parse(ies(rsn(new int[] {4}, new int[] {8})), PRIVACY)
                .security());
        assertEquals(WifiSecurity.WPA2_WPA3,
                InformationElements.parse(ies(rsn(new int[] {4}, new int[] {2, 8})), PRIVACY).security());
        assertEquals(WifiSecurity.WPA3, InformationElements.parse(ies(rsn(new int[] {4}, new int[] {18})), PRIVACY)
                .security(), "Enhanced Open (OWE)");
    }

    @Test
    void eightOhTwoOneXIsEnterprise() {
        assertEquals(WifiSecurity.ENTERPRISE,
                InformationElements.parse(ies(rsn(new int[] {4}, new int[] {1})), PRIVACY).security());
        assertEquals(WifiSecurity.ENTERPRISE,
                InformationElements.parse(ies(rsn(new int[] {9}, new int[] {12})), PRIVACY).security());
    }

    @Test
    void tkipOnlyIsWpaAndMixedOffersTkip() {
        var tkipOnly = InformationElements.parse(ies(rsn(new int[] {2}, new int[] {2})), PRIVACY);
        assertEquals(WifiSecurity.WPA, tkipOnly.security());
        assertTrue(tkipOnly.tkip());
        var mixed = InformationElements.parse(ies(rsn(new int[] {2, 4}, new int[] {2})), PRIVACY);
        assertEquals(WifiSecurity.WPA2, mixed.security());
        assertTrue(mixed.tkip());
    }

    @Test
    void wpaVendorElementAloneIsWpa() {
        byte[] wpa = element(221, concat(bytes(0x00, 0x50, 0xF2, 0x01, 0x01, 0x00), bytes(0x00, 0x50, 0xF2, 0x02),
                bytes(0x01, 0x00), bytes(0x00, 0x50, 0xF2, 0x02), bytes(0x01, 0x00), bytes(0x00, 0x50, 0xF2, 0x02)));
        var parsed = InformationElements.parse(wpa, PRIVACY);
        assertEquals(WifiSecurity.WPA, parsed.security());
        assertTrue(parsed.tkip());
    }

    @Test
    void privacyWithoutRsnIsWepAndNothingIsOpen() {
        assertEquals(WifiSecurity.WEP, InformationElements.parse(new byte[0], PRIVACY).security());
        assertEquals(WifiSecurity.OPEN, InformationElements.parse(new byte[0], 0).security());
    }

    @Test
    void bssLoadGivesStationsAndUtilisation() {
        var parsed = InformationElements.parse(element(11, bytes(0x07, 0x00, 0xFF, 0x00, 0x00)), 0);
        assertEquals(7, parsed.stations());
        assertEquals(100, parsed.utilisationPercent());
        var half = InformationElements.parse(element(11, bytes(0x2C, 0x01, 0x80, 0x00, 0x00)), 0);
        assertEquals(300, half.stations());
        assertEquals(50, half.utilisationPercent());
        assertEquals(-1, InformationElements.parse(new byte[0], 0).stations());
    }

    @Test
    void widthsFromHtVhtHeAndEhtOperation() {
        assertEquals(20, InformationElements.parse(element(61, bytes(6, 0x00, 0, 0, 0)), 0).channelWidthMhz());
        assertEquals(40, InformationElements.parse(element(61, bytes(36, 0x05, 0, 0, 0)), 0).channelWidthMhz());
        assertEquals(80, InformationElements.parse(concat(element(61, bytes(36, 0x05)),
                element(192, bytes(1, 42, 0, 0, 0))), 0).channelWidthMhz());
        assertEquals(160, InformationElements.parse(element(192, bytes(1, 42, 50, 0, 0)), 0).channelWidthMhz());
        // HE operation with 6 GHz Operation Information (bit 17), width 3 = 160 MHz
        byte[] he = element(255, bytes(36, 0x00, 0x00, 0x02, 0x01, 0x00, 0x00, 37, 0x03, 47, 15, 6));
        assertEquals(160, InformationElements.parse(he, 0).channelWidthMhz());
        byte[] eht = element(255, bytes(106, 0x01, 0, 0, 0, 0, 0x04, 31, 63));
        assertEquals(320, InformationElements.parse(eht, 0).channelWidthMhz());
    }

    @Test
    void generationFromCapabilities() {
        assertEquals(4, InformationElements.parse(element(45, new byte[26]), 0).generation());
        assertEquals(5, InformationElements.parse(concat(element(45, new byte[26]), element(191, new byte[12])), 0)
                .generation());
        assertEquals(6, InformationElements.parse(element(255, bytes(35, 0, 0)), 0).generation());
        assertEquals(7, InformationElements.parse(element(255, bytes(108, 0, 0)), 0).generation());
    }

    @Test
    void ssidAndChannelElements() {
        var parsed = InformationElements.parse(concat(element(0, "Café".getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                element(3, bytes(11))), 0);
        assertArrayEquals("Café".getBytes(java.nio.charset.StandardCharsets.UTF_8), parsed.ssid());
        assertEquals(11, parsed.dsChannel());
    }

    @Test
    void malformedInputNeverThrows() {
        Random random = new Random(7);
        for (int i = 0; i < 5000; i++) {
            byte[] data = new byte[random.nextInt(80)];
            random.nextBytes(data);
            InformationElements.parse(data, random.nextInt(0x10000));
        }
        // a truncated RSN element
        InformationElements.parse(bytes(48, 6, 1, 0, 0, 0x0F, 0xAC, 4), PRIVACY);
        assertEquals(WifiSecurity.ENTERPRISE, InformationElements.parse(element(48, bytes(1, 0)), PRIVACY).security(),
                "an RSN element with only its version means CCMP and 802.1X");
    }

    // Builders -----------------------------------------------------------------------------------

    static byte[] rsn(int[] pairwise, int[] akms) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(bytes(1, 0));
        out.writeBytes(bytes(0x00, 0x0F, 0xAC, 4));
        out.writeBytes(bytes(pairwise.length, 0));
        for (int cipher : pairwise) {
            out.writeBytes(bytes(0x00, 0x0F, 0xAC, cipher));
        }
        out.writeBytes(bytes(akms.length, 0));
        for (int akm : akms) {
            out.writeBytes(bytes(0x00, 0x0F, 0xAC, akm));
        }
        out.writeBytes(bytes(0, 0));
        return element(48, out.toByteArray());
    }

    static byte[] ies(byte[]... elements) {
        return concat(elements);
    }

    static byte[] element(int id, byte[] body) {
        return concat(bytes(id, body.length), body);
    }

    static byte[] bytes(int... values) {
        byte[] out = new byte[values.length];
        for (int i = 0; i < values.length; i++) {
            out[i] = (byte) values[i];
        }
        return out;
    }

    static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            out.writeBytes(part);
        }
        return out.toByteArray();
    }
}
