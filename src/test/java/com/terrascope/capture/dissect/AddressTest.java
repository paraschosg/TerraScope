package com.terrascope.capture.dissect;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AddressTest {

    @ParameterizedTest
    @CsvSource({
            "0.0.0.0, 0",
            "127.0.0.1, 2130706433",
            "192.168.1.42, 3232235818",
            "255.255.255.255, 4294967295",
    })
    void parsesAndFormatsIpv4(String text, long value) {
        Address address = Address.parse(text).orElseThrow();
        assertEquals(AddressKind.IPV4, address.kind());
        assertEquals(value, address.low());
        assertEquals(text, address.text());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "1.2.3", "1.2.3.4.5", "256.1.1.1", "1.2.3.", ".1.2.3", "1..2.3", "a.b.c.d",
            "1.2.3.4 ", "0001.2.3.4", "192.168.1.0/24", "1,2,3,4"})
    void rejectsWhatIsNotIpv4(String text) {
        assertEquals(Optional.empty(), Address.parseIpv4(text));
    }

    @ParameterizedTest
    @CsvSource({
            "::, ::",
            "::1, ::1",
            "1::, 1::",
            "FE80::1, fe80::1",
            "fe80:0:0:0:0:0:0:1, fe80::1",
            "2001:0db8:0000:0000:0000:ff00:0042:8329, 2001:db8::ff00:42:8329",
            "2001:db8:0:1:1:1:1:1, 2001:db8:0:1:1:1:1:1",
            "2001:0:0:1:0:0:0:1, 2001:0:0:1::1",
            "2001:db8:0:0:1:0:0:1, 2001:db8::1:0:0:1",
            "::ffff:192.168.1.42, ::ffff:192.168.1.42",
            "::ffff:c0a8:12a, ::ffff:192.168.1.42",
            "64:ff9b::192.0.2.33, 64:ff9b::c000:221",
            "1:2:3:4:5:6:7:8, 1:2:3:4:5:6:7:8",
            "1:2:3:4:5:6:1.2.3.4, 1:2:3:4:5:6:102:304",
    })
    void parsesIpv6AndFormatsItCanonically(String text, String canonical) {
        Address address = Address.parse(text).orElseThrow();
        assertEquals(AddressKind.IPV6, address.kind());
        assertEquals(canonical, address.text());
        assertEquals(address, Address.parse(canonical).orElseThrow(), "the canonical text must parse to the same");
    }

    @ParameterizedTest
    @ValueSource(strings = {":", ":::", "1::2::3", "1:2:3:4:5:6:7", "1:2:3:4:5:6:7:8:9", "12345::1", "g::1",
            "1:2:3:4:5:6:7::8", "::1.2.3", "1.2.3.4::", ":1:2:3:4:5:6:7", "fe80::1%eth0"})
    void rejectsWhatIsNotIpv6(String text) {
        assertEquals(Optional.empty(), Address.parseIpv6(text));
    }

    @Test
    void parsesMacInEitherNotationAndFormatsItInUpperCase() {
        Address colons = Address.parse("00:1a:2b:3c:4d:5e").orElseThrow();
        Address dashes = Address.parse("00-1A-2B-3C-4D-5E").orElseThrow();
        assertEquals(AddressKind.MAC, colons.kind());
        assertEquals(colons, dashes);
        assertEquals(0x001a2b3c4d5eL, colons.low());
        assertEquals("00:1A:2B:3C:4D:5E", colons.text());
    }

    @ParameterizedTest
    @ValueSource(strings = {"00:1a:2b:3c:4d", "00:1a:2b:3c:4d:5e:6f", "00:1a:2b:3c:4d-5e", "001a.2b3c.4d5e",
            "0g:1a:2b:3c:4d:5e", "00:1a:2b:3c:4d:5"})
    void rejectsWhatIsNotMac(String text) {
        assertEquals(Optional.empty(), Address.parseMac(text));
    }

    @Test
    void rejectsNullAndNamesAsAddresses() {
        assertTrue(Address.parse(null).isEmpty());
        assertTrue(Address.parse("example.com").isEmpty());
        assertTrue(Address.parse("localhost").isEmpty());
    }

    @Test
    void knowsTheWidthOfEachKind() {
        assertEquals(32, Address.ipv4(1).bits());
        assertEquals(128, Address.ipv6(0, 1).bits());
        assertEquals(48, Address.mac(1).bits());
    }
}
