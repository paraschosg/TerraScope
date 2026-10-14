package com.terrascope.ui.capture;

import com.terrascope.model.capture.ConversationStat;
import com.terrascope.model.capture.ProtocolKind;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FlowModelTest {

    private static ConversationStat conv(String a, int pa, String b, int pb, ProtocolKind kind, long bytes) {
        return new ConversationStat(a, pa, b, pb, kind, 1, 1, bytes / 2, bytes - bytes / 2, 0, 1);
    }

    private static FlowModel.Flows build(List<ConversationStat> conversations) {
        return FlowModel.build(conversations, List.of("192.168.1.42"), Map.of("142.250.180.4", "rr3.sn-ab.googlevideo.com"),
                Map.of("192.168.1.42", "desk-pc", "192.168.1.10", "NAS"),
                (port, tcp) -> port == 8443 ? "https-alt" : null);
    }

    @Test
    void devicesServicesAndNamedDestinations() {
        FlowModel.Flows f = build(List.of(
                conv("192.168.1.42", 51000, "142.250.180.4", 443, ProtocolKind.TLS, 1_000),
                conv("142.250.180.4", 443, "192.168.1.42", 51001, ProtocolKind.QUIC, 500),
                conv("192.168.1.42", 51002, "192.168.1.10", 445, ProtocolKind.TCP, 300),
                conv("192.168.1.42", 51003, "203.0.113.9", 8443, ProtocolKind.TCP, 100)));
        assertEquals(1_900, f.bytes());
        assertEquals(List.of("desk-pc"), f.sources().stream().map(FlowModel.Node::name).toList(),
                "this computer is the source whichever end spoke first");
        assertEquals(List.of("TLS", "QUIC", "TCP 445", "https-alt"), f.services().stream().map(FlowModel.Node::name).toList());
        assertEquals(List.of("googlevideo.com", "NAS", "203.0.113.9"),
                f.destinations().stream().map(FlowModel.Node::name).toList(), "DNS names grouped by domain, devices by name");
        assertEquals(1_500, f.destinations().getFirst().bytes());
        long leftBands = f.links().stream().filter(l -> l.from() == FlowModel.Column.SOURCE).mapToLong(FlowModel.Link::bytes).sum();
        assertEquals(f.bytes(), leftBands, "every byte flows through both sides");
    }

    @Test
    void broadcastsAndLinkLayerTrafficAreNotDevices() {
        FlowModel.Flows f = build(List.of(
                conv("0.0.0.0", 68, "255.255.255.255", 67, ProtocolKind.DHCP, 600),
                conv("DC:39:6F:2A:B1:40", -1, "A4:34:D9:1F:6B:22", -1, ProtocolKind.ARP, 60),
                conv("192.168.1.20", 5353, "224.0.0.251", 5353, ProtocolKind.MDNS, 90)));
        assertEquals(List.of("192.168.1.20"), f.sources().stream().map(FlowModel.Node::name).toList());
        assertEquals(90, f.bytes());
    }

    @Test
    void smallNodesFoldIntoOther() {
        List<ConversationStat> many = new ArrayList<>();
        for (int i = 1; i <= 15; i++) {
            many.add(conv("192.168.1.42", 50000 + i, "198.51.100." + i, 443, ProtocolKind.TLS, 1_000L * i));
        }
        FlowModel.Flows f = build(many);
        assertEquals(FlowModel.TOP + 1, f.destinations().size());
        assertEquals(FlowModel.OTHER, f.destinations().getLast().name(), "Other is always last");
        assertTrue(f.destinations().getFirst().bytes() >= f.destinations().get(1).bytes());
        assertEquals("bbc.co.uk", FlowModel.registered("www.bbc.co.uk"));
    }
}
