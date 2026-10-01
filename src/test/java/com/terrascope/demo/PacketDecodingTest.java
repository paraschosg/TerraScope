package com.terrascope.demo;

import com.terrascope.model.capture.PacketDetail;
import com.terrascope.model.capture.PacketField;
import com.terrascope.model.capture.PacketLayer;
import com.terrascope.model.capture.ProtocolKind;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class PacketDecodingTest {

    /** The sample file plus a minute of every traffic profile. */
    private static SamplePacketStore store() {
        SamplePacketStore store = new SamplePacketStore(SampleTime.manual(SampleTime.REFERENCE));
        store.append(SampleCaptures.samplePackets(0));
        long start = 3_600_000_000_000L;
        for (SampleTraffic.Profile profile : SampleTraffic.Profile.values()) {
            SampleTraffic traffic = new SampleTraffic(profile.ordinal() + 11, start, profile);
            List<PcapFiles.Packet> packets = new ArrayList<>();
            SampleTraffic.Frame frame;
            while ((frame = traffic.next()).timestampNanos() < start + 20_000_000_000L && packets.size() < 3_000) {
                packets.add(new PcapFiles.Packet(frame.timestampNanos(), frame.bytes(), frame.bytes().length));
            }
            store.append(packets);
            start += 3_600_000_000_000L;
        }
        return store;
    }

    @Test
    void everyPacketDecodesIntoLayersThatTileIt() {
        SamplePacketStore store = store();
        Set<ProtocolKind> kinds = EnumSet.noneOf(ProtocolKind.class);
        for (int index = 0; index < store.size(); index++) {
            PacketDetail detail = store.detail(index);
            int length = detail.summary().capturedLength();
            kinds.add(detail.summary().protocol());
            List<PacketLayer> layers = detail.layers();
            assertFalse(layers.isEmpty(), "packet " + (index + 1));
            int expected = 0;
            for (PacketLayer layer : layers) {
                assertEquals(expected, layer.offset(), "gap or overlap before " + layer.name() + " in packet " + (index + 1));
                assertTrue(layer.length() >= 0 && layer.offset() + layer.length() <= length,
                        layer.name() + " runs past packet " + (index + 1));
                expected = layer.offset() + layer.length();
                checkFields(layer.fields(), length, index);
            }
            assertEquals(length, expected, "layers do not cover packet " + (index + 1));
        }
        assertTrue(kinds.containsAll(EnumSet.of(ProtocolKind.ARP, ProtocolKind.ICMP, ProtocolKind.ICMPV6,
                ProtocolKind.IGMP, ProtocolKind.DHCP, ProtocolKind.TCP, ProtocolKind.NTP, ProtocolKind.DNS,
                ProtocolKind.MDNS, ProtocolKind.LLMNR, ProtocolKind.HTTP, ProtocolKind.SSDP, ProtocolKind.TLS,
                ProtocolKind.QUIC, ProtocolKind.SSH)), kinds.toString());
    }

    private static void checkFields(List<PacketField> fields, int length, int index) {
        for (PacketField field : fields) {
            if (field.offset() >= 0) {
                assertTrue(field.offset() + field.length() <= length, field.name() + " runs past packet " + (index + 1));
            } else {
                assertEquals(0, field.length());
            }
            checkFields(field.children(), length, index);
        }
    }

    @Test
    void everyFilterExpressionSelectsItsOwnPacket() throws Exception {
        SamplePacketStore store = new SamplePacketStore(SampleTime.manual(SampleTime.REFERENCE));
        store.append(SampleCaptures.samplePackets(0).subList(0, 1_500));
        int checked = 0;
        for (int index = 0; index < store.size(); index += 7) {
            SamplePacketStore.Packet packet = store.packet(index);
            for (PacketLayer layer : packet.layers()) {
                checked += checkExpressions(layer.fields(), store, index);
            }
        }
        assertTrue(checked > 1_000, "expressions checked: " + checked);
    }

    private static int checkExpressions(List<PacketField> fields, SamplePacketStore store, int index) throws Exception {
        int checked = 0;
        for (PacketField field : fields) {
            if (field.filterExpression() != null) {
                DisplayFilter filter;
                try {
                    filter = DisplayFilter.parse(field.filterExpression());
                } catch (DisplayFilter.FilterException e) {
                    fail("\"" + field.filterExpression() + "\" does not parse: " + e.getMessage());
                    return checked;
                }
                assertTrue(filter.matches(store.packet(index)),
                        "\"" + field.filterExpression() + "\" does not select packet " + (index + 1));
                checked++;
            }
            checked += checkExpressions(field.children(), store, index);
        }
        return checked;
    }

    @Test
    void tcpConversationsCarryTheirAnalysis() {
        SamplePacketStore store = store();
        boolean retransmission = false;
        boolean duplicateAck = false;
        boolean zeroWindow = false;
        boolean relative = false;
        for (int index = 0; index < store.size(); index++) {
            var summary = store.summary(index);
            retransmission |= summary.notes().contains(com.terrascope.model.capture.PacketNote.TCP_RETRANSMISSION);
            duplicateAck |= summary.notes().contains(com.terrascope.model.capture.PacketNote.TCP_DUPLICATE_ACK);
            zeroWindow |= summary.notes().contains(com.terrascope.model.capture.PacketNote.TCP_ZERO_WINDOW);
            relative |= summary.info().contains("[SYN] Seq=0 ");
        }
        assertTrue(retransmission && duplicateAck && zeroWindow && relative);
    }
}
