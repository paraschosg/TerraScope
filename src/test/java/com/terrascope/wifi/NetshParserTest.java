package com.terrascope.wifi;

import com.terrascope.model.wifi.WifiAccessPoint;
import com.terrascope.model.wifi.WifiBand;
import com.terrascope.model.wifi.WifiSecurity;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The netsh fallback on recorded output: English from a real machine (anonymised), Greek constructed. */
class NetshParserTest {

    @Test
    void englishOutputGivesEveryRadioWithItsFields() throws IOException {
        List<Heard> heard = NetshParser.networks(read("netsh-networks-en.txt"));
        assertEquals(6, heard.size());
        assertEquals(5, heard.stream().map(Heard::ssid).distinct().count());
        WifiAccessPoint first = heard.getFirst().accessPoint();
        assertEquals("Neighbour-A", heard.getFirst().ssid());
        assertEquals("02:00:5e:00:00:01", first.bssid());
        assertEquals(100, first.signalPercent());
        assertEquals(-50, first.signalDbm());
        assertEquals(WifiBand.GHZ_5, first.band());
        assertEquals(100, first.channel(), "QoS lines with numbers after the channel are not the channel");
        assertEquals(5500, first.frequencyMhz());
        assertEquals("802.11ax", first.standard());
        assertEquals(1, first.stations());
        assertEquals(0, first.utilisationPercent());
        WifiAccessPoint second = heard.get(1).accessPoint();
        assertEquals(WifiBand.GHZ_2_4, second.band());
        assertEquals(8, second.channel());
        assertEquals(14, second.utilisationPercent());
        assertEquals(WifiSecurity.WPA2, second.security());
        Heard open = heard.stream().filter(h -> h.ssid().equals("Neighbour-E")).findFirst().orElseThrow();
        assertEquals(WifiSecurity.OPEN, open.accessPoint().security());
        Heard noLoad = heard.stream().filter(h -> h.ssid().equals("Neighbour-C")).findFirst().orElseThrow();
        assertFalse(noLoad.accessPoint().advertisesLoad());
    }

    @Test
    void greekOutputIsReadByShapeNotWords() throws IOException {
        List<Heard> heard = NetshParser.networks(read("netsh-networks-el.txt"));
        assertEquals(5, heard.size());
        Heard home5 = heard.getFirst();
        assertEquals("Σπίτι-5G", home5.ssid());
        assertEquals(WifiSecurity.WPA3, home5.accessPoint().security());
        assertEquals(36, home5.accessPoint().channel());
        assertEquals(84, home5.accessPoint().signalPercent());
        assertEquals(3, home5.accessPoint().stations());
        assertEquals(20, home5.accessPoint().utilisationPercent());
        Heard home24 = heard.get(1);
        assertEquals(WifiBand.GHZ_2_4, home24.accessPoint().band(), "\"2,4 GHz\" with a decimal comma");
        assertEquals(11, home24.accessPoint().channel());
        assertEquals(WifiSecurity.OPEN, heard.get(2).accessPoint().security(), "Ανοιχτό / Καμία");
        assertTrue(heard.get(3).hidden());
        assertEquals(WifiBand.GHZ_5, heard.get(3).accessPoint().band());
        assertEquals(149, heard.get(3).accessPoint().channel());
        assertEquals(WifiSecurity.WEP, heard.get(4).accessPoint().security());
    }

    @Test
    void interfacesGiveNameDescriptionAndTheConnectedRadio() throws IOException {
        NetshParser.InterfaceInfo greek = NetshParser.firstInterface(read("netsh-interfaces-el.txt"));
        assertEquals("Wi-Fi", greek.name());
        assertEquals("Sample 802.11ac Wireless Adapter", greek.description());
        assertEquals("0b8b4c0e-1111-4222-8333-944455556666", greek.guid());
        assertTrue(greek.connected());
        assertEquals("02:00:5e:10:00:01", greek.connectedBssid());
        assertEquals("Σπίτι-5G", greek.connectedSsid());

        NetshParser.InterfaceInfo english = NetshParser.firstInterface(read("netsh-interfaces-en.txt"));
        assertEquals("Wi-Fi", english.name());
        assertFalse(english.connected());
        assertEquals("", english.connectedSsid());
        assertEquals("", NetshParser.firstInterface("There is no wireless interface on the system.").name());
    }

    @Test
    void securityWordsInAnyLanguage() {
        assertEquals(WifiSecurity.WPA2_WPA3, NetshParser.security("WPA2-Personal WPA3-Personal", "CCMP"));
        assertEquals(WifiSecurity.ENTERPRISE, NetshParser.security("WPA2-Enterprise", "CCMP"));
        assertEquals(WifiSecurity.WPA, NetshParser.security("WPA-Personal", "TKIP"));
        assertEquals(WifiSecurity.WPA, NetshParser.security("WPA2-Personal", "TKIP"));
        assertEquals(WifiSecurity.WPA3, NetshParser.security("OWE", "CCMP"));
        assertEquals(WifiSecurity.WEP, NetshParser.security("Κοινόχρηστο", "WEP"));
        assertEquals(WifiSecurity.OPEN, NetshParser.security("Offen", "Keine"));
    }

    @Test
    void oddInputGivesNothingAndNeverThrows() {
        assertTrue(NetshParser.networks(null).isEmpty());
        assertTrue(NetshParser.networks("").isEmpty());
        assertTrue(NetshParser.networks("SSID 1 : x\n    BSSID 1 : zz\n").isEmpty());
        assertTrue(NetshParser.networks("SSID 1 : x\n    a : b\n    BSSID 1 : 02:00:00:00:00:01\n").isEmpty(),
                "a radio without a signal is left out");
    }

    static String read(String name) throws IOException {
        try (InputStream in = NetshParserTest.class.getResourceAsStream(name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
