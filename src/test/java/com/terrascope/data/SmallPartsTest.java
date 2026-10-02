package com.terrascope.data;

import com.terrascope.model.scan.ScanEngineKind;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The small parts of storage that need no database. */
class SmallPartsTest {

    @Nested
    class Instants {

        @ParameterizedTest
        @ValueSource(strings = {"2026-09-29T08:00:00Z", "2026-09-29T08:00:00.123456789Z", "1969-12-31T23:59:59.5Z",
                "1970-01-01T00:00:00Z", "1700-01-01T00:00:00.000000001Z", "2261-12-31T23:59:59.999999999Z"})
        void comeBackExactlyAsStored(String text) {
            Instant instant = Instant.parse(text);
            assertEquals(instant, EpochNanos.toInstant(EpochNanos.of(instant)));
        }

        @Test
        void keepTheirOrder() {
            Instant earlier = Instant.parse("2026-09-29T08:00:00Z");
            assertTrue(EpochNanos.of(earlier) < EpochNanos.of(earlier.plusNanos(1)));
            assertTrue(EpochNanos.of(Instant.EPOCH.minusNanos(1)) < EpochNanos.of(Instant.EPOCH));
        }

        @Test
        void outsideTheRangeBecomeItsEnds() {
            assertEquals(Long.MIN_VALUE, EpochNanos.of(Instant.MIN));
            assertEquals(Long.MAX_VALUE, EpochNanos.of(Instant.MAX));
            assertEquals(Long.MAX_VALUE, EpochNanos.of(Instant.parse("2300-01-01T00:00:00Z")));
            assertNull(EpochNanos.ofNullable(null));
        }
    }

    @Nested
    class Scripts {

        @Test
        void areSplitAtSemicolonsOutsideTextAndComments() {
            List<String> statements = SqlScript.statements("""
                    -- a comment; with a semicolon
                    CREATE TABLE a (x TEXT DEFAULT 'one; two', y TEXT DEFAULT 'it''s; fine');
                    /* a block; comment
                       over two lines */
                    CREATE INDEX "odd;name" ON a (x); -- trailing; comment

                    INSERT INTO a (x) VALUES ('--not a comment')
                    """);

            assertEquals(List.of(
                    "CREATE TABLE a (x TEXT DEFAULT 'one; two', y TEXT DEFAULT 'it''s; fine')",
                    "CREATE INDEX \"odd;name\" ON a (x)",
                    "INSERT INTO a (x) VALUES ('--not a comment')"), statements);
        }

        @Test
        void withoutStatementsAreEmpty() {
            assertEquals(List.of(), SqlScript.statements(" ;; -- nothing\n /* at all */ ; "));
        }
    }

    @Nested
    class Specifications {

        @ParameterizedTest
        @CsvSource(delimiter = '|', value = {
                "192.168.1.0/24, 10.0.0.5 | 10.0.0.5,192.168.1.0/24",
                "Printer.LAN ,  nas.lan   | nas.lan, printer.lan",
                "22,80,443                | 443, 80 ,22, 80",
                "top100                   | TOP100",
                "10.0.0.1,                | 10.0.0.1"})
        void areTheSameWhenTheirPartsFormTheSameSet(String one, String other) {
            assertEquals(SpecKey.of(one), SpecKey.of(other));
        }

        @ParameterizedTest
        @CsvSource(delimiter = '|', value = {
                "192.168.1.0/24 | 192.168.1.0/25",
                "22,80          | 22,80,443",
                "10.0.0.1-5     | 10.0.0.1,10.0.0.5",
                "a b            | a,b"})
        void differWhenTheirPartsDiffer(String one, String other) {
            assertNotEquals(SpecKey.of(one), SpecKey.of(other));
        }

        @Test
        void ofPortsAreIgnoredByARequestThatScansNoPorts() {
            assertEquals("", SpecKey.ofPorts(Samples.pingSweepOf("10.0.0.0/24")));
            assertEquals("22,80", SpecKey.ofPorts(Samples.scanOf("10.0.0.0/24", "80, 22", ScanEngineKind.NMAP)));
            assertEquals("", SpecKey.of(null));
        }
    }

    @Nested
    class MacAddresses {

        @ParameterizedTest
        @CsvSource({
                "00:1a:2b:3c:4d:5e, 00:1A:2B:3C:4D:5E",
                "00-1A-2B-3C-4D-5E, 00:1A:2B:3C:4D:5E",
                "001a.2b3c.4d5e, 00:1A:2B:3C:4D:5E",
                "' 00:1A:2B:3C:4D:5E ', 00:1A:2B:3C:4D:5E",
                "DA:A1:19:00:00:01, DA:A1:19:00:00:01"})
        void areStoredUpperCaseWithColons(String text, String stored) {
            assertEquals(stored, MacAddress.normalise(text));
        }

        @ParameterizedTest
        @ValueSource(strings = {"", "unknown", "00:1A:2B:3C:4D", "00:1A:2B:3C:4D:5E:6F", "00:1A:2B:3C:4D:5G",
                "00:00:00:00:00:00", "ff:ff:ff:ff:ff:ff"})
        void thatIdentifyNothingAreNone(String text) {
            assertNull(MacAddress.normalise(text));
        }

        @Test
        void missingStaysMissing() {
            assertNull(MacAddress.normalise(null));
        }
    }

    @Nested
    class AddressesInLists {

        @Test
        void areOrderedByValueNotByText() {
            List<String> addresses = new ArrayList<>(List.of("192.168.1.10", "fe80::1", "192.168.1.9", "10.0.0.200",
                    "::1", "192.168.1.100"));
            addresses.sort(Addresses.ORDER);

            assertEquals(List.of("10.0.0.200", "192.168.1.9", "192.168.1.10", "192.168.1.100", "::1", "fe80::1"),
                    addresses);
        }

        @ParameterizedTest
        @ValueSource(strings = {"", "1.2.3", "1.2.3.4.5", "1.2.3.256", "1..3.4", "1.2.3.", ".1.2.3", "a.b.c.d",
                "1.2.3.4/24", "::1"})
        void thatAreNotFourOctetsAreNotIpv4(String text) {
            assertEquals(Addresses.NOT_IPV4, Addresses.ipv4(text));
        }

        @Test
        void areComparedWithoutBracketsAndCase() {
            assertEquals("fe80::ab", Addresses.normalise(" [FE80::AB] "));
            assertEquals(0xC0A8010AL, Addresses.ipv4("192.168.1.10"));
        }
    }

    @Nested
    class Coverage {

        private TargetCoverage of(String targets, Samples.HostBuilder... hosts) {
            return TargetCoverage.of(Samples.completed("job", Samples.quickScanOf(targets),
                    Instant.parse("2026-09-29T08:00:00Z"), hosts));
        }

        @ParameterizedTest
        @CsvSource(delimiter = '|', value = {
                "192.168.1.7                | 192.168.1.7",
                "192.168.1.0/24             | 192.168.1.0",
                "192.168.1.0/24             | 192.168.1.255",
                "192.168.1.77/24            | 192.168.1.3",
                "10.0.0.0/8                 | 10.255.0.1",
                "192.168.1.10-50            | 192.168.1.10",
                "192.168.1.10-50            | 192.168.1.50",
                "192.168.1-3.10-20          | 192.168.2.15",
                "192.168.1.*                | 192.168.1.200",
                "192.168.1.250-192.168.2.5  | 192.168.2.1",
                "10.0.0.1, 192.168.1.0/24   | 192.168.1.9",
                "10.0.0.1;192.168.1.0/24    | 192.168.1.9",
                "10.0.0.1 192.168.1.0/24    | 10.0.0.1",
                "::1                        | ::1",
                "[fe80::1]                  | FE80::1",
                "fe80:0:0:0:0:0:0:1         | fe80::1"})
        void includesWhatTheTargetsName(String targets, String address) {
            assertTrue(of(targets).covers(address));
        }

        @ParameterizedTest
        @CsvSource(delimiter = '|', value = {
                "192.168.1.7                | 192.168.1.8",
                "192.168.1.0/24             | 192.168.2.1",
                "192.168.1.0/25             | 192.168.1.128",
                "192.168.1.10-50            | 192.168.1.51",
                "192.168.1.10-50            | 192.168.1.9",
                "192.168.1-3.10-20          | 192.168.4.15",
                "192.168.1.250-192.168.2.5  | 192.168.2.6",
                "192.168.1.0/24 !192.168.1.9 | 192.168.1.9",
                "192.168.1.0/24, !192.168.1.0/28 | 192.168.1.15",
                "printer.lan                | 192.168.1.9",
                "192.168.1.0/33             | 192.168.1.0",
                "192.168.1.300              | 192.168.1.44",
                "::1                        | ::2",
                "192.168.1.0/24             | ::1",
                "192.168.1.0/24             | ''",
                "''                         | 192.168.1.1"})
        void excludesEverythingElse(String targets, String address) {
            assertFalse(of(targets).covers(address));
        }

        @Test
        void includesTheHostsOfTheResultWhateverTheTargetsSay() {
            TargetCoverage coverage = of("printer.lan, nas.lan",
                    Samples.host("192.168.1.9"), Samples.host("192.168.1.20").down());

            assertTrue(coverage.covers("192.168.1.9"));
            assertTrue(coverage.covers("192.168.1.20"));
            assertFalse(coverage.covers("192.168.1.21"));
        }
    }

    @Nested
    class OwnersOfIds {

        private final Owners owners = new Owners();

        @Test
        void keepTheAccountOfTheFirstEvent() {
            assertEquals(OptionalLong.of(1), owners.of("job", OptionalLong.of(1)));
            assertEquals(OptionalLong.of(1), owners.of("job", OptionalLong.empty()));
            assertEquals(OptionalLong.of(1), owners.of("job", OptionalLong.of(2)));
        }

        @Test
        void keepNobodyWhenNobodyWasSignedIn() {
            assertEquals(OptionalLong.empty(), owners.of("job", OptionalLong.empty()));
            assertEquals(OptionalLong.empty(), owners.of("job", OptionalLong.of(2)));
        }

        @Test
        void startAnewAfterTheLastEvent() {
            owners.of("view", OptionalLong.of(1));
            assertEquals(OptionalLong.of(1), owners.release("view", OptionalLong.of(2)));
            assertEquals(OptionalLong.of(2), owners.of("view", OptionalLong.of(2)));
        }

        @Test
        void bindAnIdWithoutEarlierEventWhenItIsReleased() {
            assertEquals(OptionalLong.of(3), owners.release("job", OptionalLong.of(3)));
            assertEquals(OptionalLong.empty(), owners.release("other", OptionalLong.empty()));
        }

        @Test
        void canBeReboundForANewUse() {
            owners.of("view", OptionalLong.of(1));
            owners.rebind("view", OptionalLong.of(2));
            assertEquals(OptionalLong.of(2), owners.of("view", OptionalLong.of(1)));
        }

        @Test
        void ignoreEventsWithoutId() {
            assertEquals(OptionalLong.empty(), owners.of(null, OptionalLong.of(1)));
            assertEquals(OptionalLong.empty(), owners.release(null, OptionalLong.of(1)));
            owners.rebind(null, OptionalLong.of(1));
        }

        @Test
        void forgetTheLeastRecentlyUsedBeyondTheirCapacity() {
            owners.of("first", OptionalLong.of(1));
            owners.of("second", OptionalLong.of(1));
            for (int i = 0; i < Owners.CAPACITY - 1; i++) {
                owners.of("first", OptionalLong.of(9));
                owners.of("filler-" + i, OptionalLong.of(1));
            }

            assertEquals(OptionalLong.of(1), owners.of("first", OptionalLong.of(7)));
            assertEquals(OptionalLong.of(7), owners.of("second", OptionalLong.of(7)));
        }
    }

    @Nested
    class Wording {

        @Test
        void countsCarryTheirUnit() {
            assertEquals("1 device", ActivityText.counted(1, "device"));
            assertEquals("0 devices", ActivityText.counted(0, "device"));
            assertEquals("12,345 packets", ActivityText.counted(12_345, "packet"));
        }

        @ParameterizedTest
        @CsvSource(delimiter = '|', value = {
                "0 | 0 bytes", "1 | 1 byte", "999 | 999 bytes", "1000 | 1.0 kB", "1500 | 1.5 kB",
                "999949 | 999.9 kB", "999950 | 1.0 MB", "8100000 | 8.1 MB", "2500000000 | 2.5 GB",
                "7000000000000000 | 7000.0 TB"})
        void sizesUseDecimalUnits(long bytes, String text) {
            assertEquals(text, ActivityText.size(bytes));
        }

        @ParameterizedTest
        @CsvSource(delimiter = '|', value = {
                "PT0.4S | under a second", "PT42S | 42 s", "PT59.9S | 59 s", "PT1M | 1 min", "PT59M59S | 59 min",
                "PT1H | 1 h", "PT1H12M | 1 h 12 min", "PT-5S | under a second"})
        void durationsAreShort(String duration, String text) {
            assertEquals(text, ActivityText.lasting(Duration.parse(duration)));
        }

        @Test
        void longTextEndsInAnEllipsis() {
            String shortened = ActivityText.shortened("x".repeat(500));

            assertEquals(ActivityText.LONGEST, shortened.length());
            assertTrue(shortened.endsWith("…"));
            assertEquals("two lines", ActivityText.shortened("  two\r\n lines "));
        }

        @Test
        void aCommandIsNamedByItsFirstLine() {
            assertEquals("Get-NetAdapter", ActivityText.commandTitle("  Get-NetAdapter \n"));
            assertEquals("foreach ($a in 1..3) { …", ActivityText.commandTitle("foreach ($a in 1..3) {\n  $a\n}"));
        }
    }
}
