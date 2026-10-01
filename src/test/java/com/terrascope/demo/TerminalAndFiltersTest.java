package com.terrascope.demo;

import com.terrascope.core.Events.TerminalClosed;
import com.terrascope.core.Events.TerminalCommand;
import com.terrascope.core.Events.TerminalOpened;
import com.terrascope.service.TerminalOptions;
import com.terrascope.service.TerminalSession;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TerminalAndFiltersTest {

    private static final TerminalScript SCRIPT;

    static {
        List<SampleDevice> devices = SampleDevices.create(SampleTime.REFERENCE);
        SCRIPT = new TerminalScript(devices, new SampleNetworkInfo(devices).neighbors());
    }

    @Test
    void cannedAnswersDescribeTheSampleNetwork() {
        assertTrue(SCRIPT.greeting().endsWith(TerminalScript.PROMPT));
        assertTrue(SCRIPT.answer("ipconfig").contains("IPv4 Address. . . . . . . . . . . : 192.168.1.42"));
        assertTrue(SCRIPT.answer("ipconfig /all").contains("DNS Servers"));
        assertTrue(SCRIPT.answer("Get-NetIPConfiguration").contains("IPv4DefaultGateway   : 192.168.1.1"));
        assertTrue(SCRIPT.answer("Test-NetConnection diskstation.lan -Port 445").contains("TcpTestSucceeded : True"));
        assertTrue(SCRIPT.answer("Test-NetConnection 192.168.1.10 -Port 3389").contains("TcpTestSucceeded : False"));
        assertTrue(SCRIPT.answer("arp -a").contains("192.168.1.1 "));
        assertTrue(SCRIPT.answer("ping 192.168.1.1").contains("Reply from 192.168.1.1"));
        assertTrue(SCRIPT.answer("ping 192.168.1.30").contains("Request timed out."), "the departed inkjet");
        assertTrue(SCRIPT.answer("ping nowhere.lan").contains("could not find host"));
        assertTrue(SCRIPT.answer("Get-Process").contains("sample terminal"));
        assertEquals("", SCRIPT.answer("   "));
        assertTrue(TerminalScript.exits("exit"));
    }

    @Test
    void aSampleTerminalPublishesItsLifecycle() throws Exception {
        try (SampleFixture fixture = new SampleFixture(true)) {
            TerminalSession session = fixture.services.terminals().open(TerminalOptions.defaults());
            assertEquals("Windows PowerShell", session.title());
            List<Integer> exits = new ArrayList<>();
            session.onExit(exits::add);
            session.sendText("ipconfig\r");
            session.sendText("arp -");
            session.sendText("a\r");
            session.sendText("exit\r");
            assertFalse(session.alive());
            assertEquals(List.of(0), exits);
            assertEquals(1, fixture.events(TerminalOpened.class).size());
            assertEquals(List.of("ipconfig", "arp -a", "exit"),
                    fixture.events(TerminalCommand.class).stream().map(TerminalCommand::commandLine).toList());
            assertEquals(3, fixture.events(TerminalClosed.class).getFirst().commandCount());
            session.dispose();
            assertEquals(1, fixture.events(TerminalClosed.class).size(), "dispose is idempotent");
        }
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "tcp port 443                       | true",
            "host 192.168.1.10                  | true",
            "src host 192.168.1.42 and tcp      | true",
            "net 192.168.1.0/24                 | true",
            "port 80 or 443                     | true",
            "not arp and (udp port 53 or icmp)  | true",
            "ether host dc:39:6f:2a:b1:40       | true",
            "portrange 8000-8100                | true",
            "host diskstation.lan               | true",
            "less 128 or greater 1400           | true",
            "port eighty                        | false",
            "host                               | false",
            "tcp port 443 and                   | false",
            "ip.addr == 1.2.3.4                 | false",
            "(tcp                               | false",
            "net 192.168.1.0/40                 | false",
            "arp port 53                        | false",
    })
    void captureFilterSyntax(String expression, boolean valid) {
        if (valid) {
            assertTrue(assertDoesNotThrowFilter(expression));
        } else {
            assertThrows(CaptureFilter.FilterException.class, () -> CaptureFilter.parse(expression));
        }
    }

    private static boolean assertDoesNotThrowFilter(String expression) {
        try {
            CaptureFilter.parse(expression);
            return true;
        } catch (CaptureFilter.FilterException e) {
            throw new AssertionError(expression + ": " + e.getMessage());
        }
    }

    @Test
    void captureFiltersMatchPackets() throws Exception {
        CaptureFilter https = CaptureFilter.parse("tcp port 443");
        CaptureFilter nas = CaptureFilter.parse("host 192.168.1.10");
        CaptureFilter notArp = CaptureFilter.parse("not arp");
        int httpsCount = 0;
        int nasCount = 0;
        for (PcapFiles.Packet packet : SampleCaptures.samplePackets(0)) {
            Dissection d = PacketDissector.dissect(packet.bytes(), packet.originalLength(), null, false);
            boolean isHttps = d.tcp && (d.sourcePort == 443 || d.destinationPort == 443);
            assertEquals(isHttps, https.matches(d));
            boolean involvesNas = SampleNetwork.NAS.equals(d.networkSource) || SampleNetwork.NAS.equals(d.networkDestination)
                    || SampleNetwork.NAS.equals(d.arpSenderAddress) || SampleNetwork.NAS.equals(d.arpTargetAddress);
            assertEquals(involvesNas, nas.matches(d));
            assertEquals(!d.has("arp"), notArp.matches(d));
            httpsCount += isHttps ? 1 : 0;
            nasCount += involvesNas ? 1 : 0;
        }
        assertTrue(httpsCount > 100 && nasCount > 10);
    }
}
