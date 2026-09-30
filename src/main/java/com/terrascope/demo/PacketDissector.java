package com.terrascope.demo;

import com.terrascope.model.capture.PacketField;
import com.terrascope.model.capture.PacketLayer;
import com.terrascope.model.capture.ProtocolFamily;
import com.terrascope.model.capture.ProtocolKind;
import com.terrascope.model.scan.TransportProtocol;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

/**
 * Decodes captured bytes: Ethernet II, ARP, IPv4, IPv6, ICMP, ICMPv6, IGMP, TCP, UDP, DNS, mDNS,
 * LLMNR, DHCP, NTP, SSDP, HTTP/1.1, TLS, QUIC and SSH. A quick pass gathers the facts that lists,
 * filters and statistics need; a detailed pass also builds every layer with the byte range of
 * every field. Layers follow each other without gaps and cover the whole packet; bytes nothing
 * claims become a "Data" or "Padding" layer. Stateless, thread-safe.
 */
final class PacketDissector {

    private static final HexFormat HEX = HexFormat.of();

    private final byte[] data;
    private final int end;
    private final boolean cut;
    private final StreamContext stream;
    private final boolean detail;
    private final Dissection d = new Dissection();
    /** End of the bytes that belong to the network packet; what follows is link-layer padding. */
    private int limit;
    private int networkOffset;
    private int networkHeaderLength;
    /** Length of the network payload as the header states it, even when the capture cut it short. */
    private int networkPayloadLength;

    private PacketDissector(byte[] data, int originalLength, StreamContext stream, boolean detail) {
        this.data = data;
        this.end = data.length;
        this.cut = originalLength > data.length;
        this.stream = stream;
        this.detail = detail;
        this.limit = data.length;
        d.capturedLength = data.length;
        d.originalLength = originalLength;
    }

    /**
     * @param stream what is known of the packet's conversation; may be null
     * @param detail true = also build the layers
     */
    static Dissection dissect(byte[] data, int originalLength, StreamContext stream, boolean detail) {
        PacketDissector run = new PacketDissector(data, originalLength, stream, detail);
        int next = run.ethernet();
        run.remainder(next);
        return run.d;
    }

    // Link -------------------------------------------------------------------------------------

    private int ethernet() {
        if (end < 14) {
            incomplete("Ethernet II", 0, end, ProtocolFamily.LINK);
            return end;
        }
        d.ethernetDestination = Mac.lower(data, 0);
        d.ethernetSource = Mac.lower(data, 6);
        d.etherType = u16(12);
        protocol("eth", "Ethernet");
        if (detail) {
            Fields fields = new Fields();
            fields.add("Destination", hardware(0), 0, 6, "eth.dst", d.ethernetDestination);
            fields.add("Source", hardware(6), 6, 6, "eth.src", d.ethernetSource);
            fields.add("Type", etherTypeName(d.etherType) + " (0x" + hex(d.etherType, 4) + ")", 12, 2, "eth.type",
                    "0x" + hex(d.etherType, 4));
            layer("Ethernet II", "Src: " + d.ethernetSource + ", Dst: " + d.ethernetDestination, 0, 14,
                    ProtocolFamily.LINK, false, fields);
        }
        return switch (d.etherType) {
            case Frames.ETHERTYPE_IPV4 -> ipv4(14);
            case Frames.ETHERTYPE_ARP -> arp(14);
            case Frames.ETHERTYPE_IPV6 -> ipv6(14);
            default -> 14;
        };
    }

    private int arp(int offset) {
        d.kind = ProtocolKind.ARP;
        protocol("arp", "Address Resolution Protocol");
        if (end - offset < 28) {
            incomplete("Address Resolution Protocol", offset, end - offset, ProtocolFamily.LINK);
            return end;
        }
        limit = offset + 28;
        d.arpOperation = u16(offset + 6);
        d.arpSenderMac = Mac.lower(data, offset + 8);
        d.arpSenderAddress = Ipv4.format(data, offset + 14);
        d.arpTargetAddress = Ipv4.format(data, offset + 24);
        if (detail) {
            Fields fields = new Fields();
            fields.add("Hardware type", "Ethernet (" + u16(offset) + ")", offset, 2);
            fields.add("Protocol type", "IPv4 (0x" + hex(u16(offset + 2), 4) + ")", offset + 2, 2);
            fields.add("Hardware size", Integer.toString(u8(offset + 4)), offset + 4, 1);
            fields.add("Protocol size", Integer.toString(u8(offset + 5)), offset + 5, 1);
            fields.add("Opcode", (d.arpOperation == 1 ? "request" : d.arpOperation == 2 ? "reply" : "unknown")
                    + " (" + d.arpOperation + ")", offset + 6, 2, "arp.opcode", Integer.toString(d.arpOperation));
            fields.add("Sender MAC address", hardware(offset + 8), offset + 8, 6, "arp.src.hw_mac", d.arpSenderMac);
            fields.add("Sender IP address", d.arpSenderAddress, offset + 14, 4, "arp.src.proto_ipv4",
                    d.arpSenderAddress);
            fields.add("Target MAC address", hardware(offset + 18), offset + 18, 6);
            fields.add("Target IP address", d.arpTargetAddress, offset + 24, 4, "arp.dst.proto_ipv4",
                    d.arpTargetAddress);
            layer("Address Resolution Protocol", arpInfo(), offset, 28, ProtocolFamily.LINK, false, fields);
        }
        return offset + 28;
    }

    // Network ----------------------------------------------------------------------------------

    private int ipv4(int offset) {
        d.kind = ProtocolKind.IPV4;
        protocol("ip", "Internet Protocol Version 4");
        if (end - offset < 20) {
            incomplete("Internet Protocol Version 4", offset, end - offset, ProtocolFamily.OTHER);
            return end;
        }
        int headerLength = (u8(offset) & 0x0F) * 4;
        int totalLength = u16(offset + 2);
        if ((u8(offset) >> 4) != 4 || headerLength < 20 || offset + headerLength > end || totalLength < headerLength) {
            incomplete("Internet Protocol Version 4", offset, end - offset, ProtocolFamily.OTHER);
            return end;
        }
        d.ipVersion = 4;
        d.ipIdentification = u16(offset + 4);
        d.timeToLive = u8(offset + 8);
        d.ipProtocol = u8(offset + 9);
        d.networkSource = Ipv4.format(data, offset + 12);
        d.networkDestination = Ipv4.format(data, offset + 16);
        networkOffset = offset;
        networkHeaderLength = headerLength;
        networkPayloadLength = totalLength - headerLength;
        limit = Math.min(end, offset + totalLength);
        int flags = u8(offset + 6) >> 5;
        int fragmentOffset = u16(offset + 6) & 0x1FFF;
        if (detail) {
            Fields fields = new Fields();
            fields.add("Version", "4", offset, 1);
            fields.add("Header length", headerLength + " bytes (" + (headerLength / 4) + ")", offset, 1);
            fields.add("Differentiated services", "0x" + hex(u8(offset + 1), 2), offset + 1, 1);
            fields.add("Total length", Integer.toString(totalLength), offset + 2, 2, "ip.len",
                    Integer.toString(totalLength));
            fields.add("Identification", "0x" + hex(d.ipIdentification, 4) + " (" + d.ipIdentification + ")",
                    offset + 4, 2, "ip.id", Integer.toString(d.ipIdentification));
            Fields flagFields = new Fields();
            flagFields.add("Reserved bit", (flags & 4) != 0 ? "Set" : "Not set", offset + 6, 1);
            flagFields.add("Don't fragment", (flags & 2) != 0 ? "Set" : "Not set", offset + 6, 1);
            flagFields.add("More fragments", (flags & 1) != 0 ? "Set" : "Not set", offset + 6, 1);
            fields.group("Flags", "0x" + hex(flags, 1) + ((flags & 2) != 0 ? ", Don't fragment" : "")
                    + ((flags & 1) != 0 ? ", More fragments" : ""), offset + 6, 1, flagFields);
            fields.add("Fragment offset", Integer.toString(fragmentOffset * 8), offset + 6, 2);
            fields.add("Time to live", Integer.toString(d.timeToLive), offset + 8, 1, "ip.ttl",
                    Integer.toString(d.timeToLive));
            fields.add("Protocol", ipProtocolName(d.ipProtocol) + " (" + d.ipProtocol + ")", offset + 9, 1,
                    "ip.proto", Integer.toString(d.ipProtocol));
            boolean correct = Frames.checksum(0, data, offset, headerLength) == 0;
            fields.add("Header checksum", "0x" + hex(u16(offset + 10), 4) + (correct ? " (correct)" : " (incorrect)"),
                    offset + 10, 2);
            fields.add("Source address", d.networkSource, offset + 12, 4, "ip.src", d.networkSource);
            fields.add("Destination address", d.networkDestination, offset + 16, 4, "ip.dst", d.networkDestination);
            if (headerLength > 20) {
                fields.add("Options", optionSummary(offset + 20, headerLength - 20), offset + 20, headerLength - 20);
            }
            layer("Internet Protocol Version 4", "Src: " + d.networkSource + ", Dst: " + d.networkDestination,
                    offset, headerLength, ProtocolFamily.OTHER, false, fields);
        }
        int next = offset + headerLength;
        if (fragmentOffset != 0) {
            return next;
        }
        return transport(d.ipProtocol, next);
    }

    private int ipv6(int offset) {
        d.kind = ProtocolKind.IPV6;
        protocol("ipv6", "Internet Protocol Version 6");
        if (end - offset < 40 || (u8(offset) >> 4) != 6) {
            incomplete("Internet Protocol Version 6", offset, end - offset, ProtocolFamily.OTHER);
            return end;
        }
        int payloadLength = u16(offset + 4);
        d.ipVersion = 6;
        d.ipProtocol = u8(offset + 6);
        d.timeToLive = u8(offset + 7);
        d.networkSource = Ipv6.format(data, offset + 8);
        d.networkDestination = Ipv6.format(data, offset + 24);
        networkOffset = offset;
        networkHeaderLength = 40;
        networkPayloadLength = payloadLength;
        limit = Math.min(end, offset + 40 + payloadLength);
        if (detail) {
            long first = u32(offset);
            Fields fields = new Fields();
            fields.add("Version", "6", offset, 1);
            fields.add("Traffic class", "0x" + hex((int) ((first >> 20) & 0xFF), 2), offset, 2);
            fields.add("Flow label", "0x" + hex((int) (first & 0xFFFFF), 5), offset + 1, 3);
            fields.add("Payload length", Integer.toString(payloadLength), offset + 4, 2, "ipv6.plen",
                    Integer.toString(payloadLength));
            fields.add("Next header", ipProtocolName(d.ipProtocol) + " (" + d.ipProtocol + ")", offset + 6, 1,
                    "ipv6.nxt", Integer.toString(d.ipProtocol));
            fields.add("Hop limit", Integer.toString(d.timeToLive), offset + 7, 1, "ipv6.hlim",
                    Integer.toString(d.timeToLive));
            fields.add("Source address", d.networkSource, offset + 8, 16, "ipv6.src", d.networkSource);
            fields.add("Destination address", d.networkDestination, offset + 24, 16, "ipv6.dst",
                    d.networkDestination);
            layer("Internet Protocol Version 6", "Src: " + d.networkSource + ", Dst: " + d.networkDestination,
                    offset, 40, ProtocolFamily.OTHER, false, fields);
        }
        return transport(d.ipProtocol, offset + 40);
    }

    private int transport(int protocol, int offset) {
        return switch (protocol) {
            case Frames.PROTOCOL_TCP -> tcp(offset);
            case Frames.PROTOCOL_UDP -> udp(offset);
            case Frames.PROTOCOL_ICMP -> icmp(offset);
            case Frames.PROTOCOL_ICMPV6 -> icmpv6(offset);
            case Frames.PROTOCOL_IGMP -> igmp(offset);
            default -> offset;
        };
    }

    // Control ----------------------------------------------------------------------------------

    private int icmp(int offset) {
        d.kind = ProtocolKind.ICMP;
        protocol("icmp", "Internet Control Message Protocol");
        if (limit - offset < 8) {
            incomplete("Internet Control Message Protocol", offset, limit - offset, ProtocolFamily.CONTROL);
            return limit;
        }
        d.icmpType = u8(offset);
        d.icmpCode = u8(offset + 1);
        boolean echo = d.icmpType == 8 || d.icmpType == 0;
        if (echo) {
            d.icmpIdentifier = u16(offset + 4);
            d.icmpSequence = u16(offset + 6);
        }
        boolean quotes = d.icmpType == 3 || d.icmpType == 11 || d.icmpType == 5;
        int length = quotes ? limit - offset : 8;
        Fields quoted = quotes ? quotedDatagram(offset + 8) : null;
        if (detail) {
            Fields fields = new Fields();
            fields.add("Type", d.icmpType + " (" + icmpTypeName(d.icmpType) + ")", offset, 1, "icmp.type",
                    Integer.toString(d.icmpType));
            fields.add("Code", d.icmpCode + (d.icmpType == 3 ? " (" + unreachableName(d.icmpCode) + ")" : ""),
                    offset + 1, 1, "icmp.code", Integer.toString(d.icmpCode));
            fields.add("Checksum", "0x" + hex(u16(offset + 2), 4) + checksumVerdict(0, offset), offset + 2, 2);
            if (echo) {
                fields.add("Identifier", d.icmpIdentifier + " (0x" + hex(d.icmpIdentifier, 4) + ")", offset + 4, 2,
                        "icmp.ident", Integer.toString(d.icmpIdentifier));
                fields.add("Sequence number", d.icmpSequence + " (0x" + hex(d.icmpSequence, 4) + ")", offset + 6, 2,
                        "icmp.seq", Integer.toString(d.icmpSequence));
            } else {
                fields.add("Unused", "0x" + hex(u32(offset + 4), 8), offset + 4, 4);
            }
            if (quoted != null && limit > offset + 8) {
                fields.group("Datagram that could not be delivered", (limit - offset - 8) + " bytes", offset + 8,
                        limit - offset - 8, quoted);
            }
            layer("Internet Control Message Protocol", icmpInfo(), offset, length, ProtocolFamily.CONTROL, false,
                    fields);
        }
        return offset + length;
    }

    /** Reads the start of the datagram an ICMP error carries and notes whom it was meant for. */
    private Fields quotedDatagram(int offset) {
        Fields fields = new Fields();
        if (limit - offset < 20 || (u8(offset) >> 4) != 4) {
            return fields;
        }
        int headerLength = (u8(offset) & 0x0F) * 4;
        String source = Ipv4.format(data, offset + 12);
        String destination = Ipv4.format(data, offset + 16);
        int protocol = u8(offset + 9);
        d.icmpTarget = destination;
        fields.add("Source address", source, offset + 12, 4);
        fields.add("Destination address", destination, offset + 16, 4);
        fields.add("Protocol", ipProtocolName(protocol) + " (" + protocol + ")", offset + 9, 1);
        int ports = offset + headerLength;
        if ((protocol == Frames.PROTOCOL_UDP || protocol == Frames.PROTOCOL_TCP) && limit - ports >= 4) {
            fields.add("Source port", Integer.toString(u16(ports)), ports, 2);
            fields.add("Destination port", Integer.toString(u16(ports + 2)), ports + 2, 2);
            d.icmpTarget = destination + ":" + u16(ports + 2);
        }
        return fields;
    }

    private int icmpv6(int offset) {
        d.kind = ProtocolKind.ICMPV6;
        protocol("icmpv6", "Internet Control Message Protocol v6");
        if (limit - offset < 4) {
            incomplete("Internet Control Message Protocol v6", offset, limit - offset, ProtocolFamily.CONTROL);
            return limit;
        }
        d.icmpType = u8(offset);
        d.icmpCode = u8(offset + 1);
        int length = limit - offset;
        boolean neighbour = (d.icmpType == 135 || d.icmpType == 136) && length >= 24;
        if (neighbour) {
            d.icmpTarget = Ipv6.format(data, offset + 8);
        }
        if ((d.icmpType == 128 || d.icmpType == 129) && length >= 8) {
            d.icmpIdentifier = u16(offset + 4);
            d.icmpSequence = u16(offset + 6);
        }
        if (detail) {
            Fields fields = new Fields();
            fields.add("Type", icmpv6TypeName(d.icmpType) + " (" + d.icmpType + ")", offset, 1, "icmpv6.type",
                    Integer.toString(d.icmpType));
            fields.add("Code", Integer.toString(d.icmpCode), offset + 1, 1, "icmpv6.code",
                    Integer.toString(d.icmpCode));
            fields.add("Checksum", "0x" + hex(u16(offset + 2), 4), offset + 2, 2);
            int options = offset + 4;
            if (d.icmpType == 134 && length >= 16) {
                fields.add("Current hop limit", Integer.toString(u8(offset + 4)), offset + 4, 1);
                fields.add("Flags", "0x" + hex(u8(offset + 5), 2), offset + 5, 1);
                fields.add("Router lifetime", u16(offset + 6) + " s", offset + 6, 2);
                fields.add("Reachable time", u32(offset + 8) + " ms", offset + 8, 4);
                fields.add("Retransmission timer", u32(offset + 12) + " ms", offset + 12, 4);
                options = offset + 16;
            } else if (neighbour) {
                fields.add("Flags", "0x" + hex(u32(offset + 4), 8), offset + 4, 4);
                fields.add("Target address", d.icmpTarget, offset + 8, 16, "icmpv6.nd.target_address", d.icmpTarget);
                options = offset + 24;
            } else if (d.icmpIdentifier >= 0) {
                fields.add("Identifier", "0x" + hex(d.icmpIdentifier, 4), offset + 4, 2);
                fields.add("Sequence number", Integer.toString(d.icmpSequence), offset + 6, 2);
                options = limit;
            } else {
                options = limit;
                if (length > 4) {
                    fields.add("Message body", (length - 4) + " bytes", offset + 4, length - 4);
                }
            }
            while (options + 2 <= limit && u8(options + 1) > 0 && options + u8(options + 1) * 8 <= limit) {
                int size = u8(options + 1) * 8;
                fields.add("Option", neighbourOption(options, size), options, size);
                options += size;
            }
            layer("Internet Control Message Protocol v6", icmpv6Info(), offset, length, ProtocolFamily.CONTROL, false,
                    fields);
        }
        return limit;
    }

    private String neighbourOption(int offset, int size) {
        int type = u8(offset);
        return switch (type) {
            case 1 -> size >= 8 ? "Source link-layer address: " + Mac.lower(data, offset + 2) : "Source link-layer address";
            case 2 -> size >= 8 ? "Target link-layer address: " + Mac.lower(data, offset + 2) : "Target link-layer address";
            case 3 -> size >= 32
                    ? "Prefix information: " + Ipv6.format(data, offset + 16) + "/" + u8(offset + 2)
                    : "Prefix information";
            case 5 -> size >= 8 ? "MTU: " + u32(offset + 4) : "MTU";
            default -> "Type " + type + " (" + size + " bytes)";
        };
    }

    private int igmp(int offset) {
        d.kind = ProtocolKind.IGMP;
        protocol("igmp", "Internet Group Management Protocol");
        if (limit - offset < 8) {
            incomplete("Internet Group Management Protocol", offset, limit - offset, ProtocolFamily.CONTROL);
            return limit;
        }
        d.icmpType = u8(offset);
        d.icmpTarget = Ipv4.format(data, offset + 4);
        if (detail) {
            Fields fields = new Fields();
            fields.add("Type", igmpTypeName(d.icmpType) + " (0x" + hex(d.icmpType, 2) + ")", offset, 1, "igmp.type",
                    "0x" + hex(d.icmpType, 2));
            fields.add("Maximum response time", (u8(offset + 1) / 10.0) + " s", offset + 1, 1);
            fields.add("Checksum", "0x" + hex(u16(offset + 2), 4), offset + 2, 2);
            fields.add("Multicast address", d.icmpTarget, offset + 4, 4, "igmp.maddr", d.icmpTarget);
            layer("Internet Group Management Protocol", igmpInfo(), offset, 8, ProtocolFamily.CONTROL, false, fields);
        }
        return offset + 8;
    }

    // Transport --------------------------------------------------------------------------------

    private int tcp(int offset) {
        d.kind = ProtocolKind.TCP;
        d.tcp = true;
        protocol("tcp", "Transmission Control Protocol");
        if (limit - offset < 20) {
            readPorts(offset);
            incomplete("Transmission Control Protocol", offset, limit - offset, ProtocolFamily.TCP);
            return limit;
        }
        int headerLength = (u8(offset + 12) >> 4) * 4;
        readPorts(offset);
        d.sequence = u32(offset + 4);
        d.acknowledgement = u32(offset + 8);
        d.tcpFlags = u16(offset + 12) & 0x01FF;
        d.window = u16(offset + 14);
        if (headerLength < 20 || offset + headerLength > limit) {
            d.transportLength = Math.max(0, networkPayloadLength - Math.max(20, headerLength));
            incomplete("Transmission Control Protocol", offset, limit - offset, ProtocolFamily.TCP);
            return limit;
        }
        d.transportLength = Math.max(0, networkPayloadLength - headerLength);
        d.payloadOffset = offset + headerLength;
        d.payloadCaptured = limit - d.payloadOffset;
        Fields options = tcpOptions(offset + 20, headerLength - 20);
        if (detail) {
            Fields fields = new Fields();
            fields.add("Source port", portName(d.sourcePort, TransportProtocol.TCP), offset, 2, "tcp.srcport",
                    Integer.toString(d.sourcePort));
            fields.add("Destination port", portName(d.destinationPort, TransportProtocol.TCP), offset + 2, 2,
                    "tcp.dstport", Integer.toString(d.destinationPort));
            if (stream != null) {
                fields.add("Stream index", Integer.toString(stream.streamId()), -1, 0, "tcp.stream",
                        Integer.toString(stream.streamId()));
            }
            fields.add("Segment length", Integer.toString(d.transportLength), -1, 0, "tcp.len",
                    Integer.toString(d.transportLength));
            boolean relative = stream != null && stream.sequenceBase() >= 0;
            fields.add("Sequence number", relativeSequence() + (relative ? " (relative)" : ""), offset + 4, 4,
                    "tcp.seq", Long.toString(relativeSequence()));
            fields.add("Sequence number (raw)", Long.toString(d.sequence), offset + 4, 4);
            if (d.transportLength > 0) {
                fields.add("Next sequence number", Long.toString(relativeSequence() + d.transportLength), -1, 0);
            }
            boolean relativeAck = stream != null && stream.acknowledgedBase() >= 0;
            fields.add("Acknowledgment number", relativeAcknowledgement() + (relativeAck ? " (relative)" : ""),
                    offset + 8, 4, "tcp.ack", Long.toString(relativeAcknowledgement()));
            fields.add("Acknowledgment number (raw)", Long.toString(d.acknowledgement), offset + 8, 4);
            fields.add("Header length", headerLength + " bytes (" + (headerLength / 4) + ")", offset + 12, 1);
            Fields flags = new Fields();
            flag(flags, "Urgent", 0x20, offset, "tcp.flags.urg");
            flag(flags, "Acknowledgment", Frames.ACK, offset, "tcp.flags.ack");
            flag(flags, "Push", Frames.PSH, offset, "tcp.flags.push");
            flag(flags, "Reset", Frames.RST, offset, "tcp.flags.reset");
            flag(flags, "Syn", Frames.SYN, offset, "tcp.flags.syn");
            flag(flags, "Fin", Frames.FIN, offset, "tcp.flags.fin");
            fields.group("Flags", "0x" + hex(d.tcpFlags, 3) + " (" + flagNames(d.tcpFlags) + ")", offset + 12, 2,
                    flags);
            fields.add("Window", Integer.toString(d.window), offset + 14, 2, "tcp.window_size_value",
                    Integer.toString(d.window));
            if (stream != null && stream.windowShift() >= 0 && !d.flag(Frames.SYN)) {
                fields.add("Calculated window size", Long.toString(stream.scaledWindow(d.window)), -1, 0);
            }
            fields.add("Checksum", "0x" + hex(u16(offset + 16), 4)
                    + checksumVerdict(pseudoHeader(Frames.PROTOCOL_TCP), offset), offset + 16, 2);
            fields.add("Urgent pointer", Integer.toString(u16(offset + 18)), offset + 18, 2);
            if (headerLength > 20) {
                fields.group("Options", (headerLength - 20) + " bytes", offset + 20, headerLength - 20, options);
            }
            layer("Transmission Control Protocol", "Src Port: " + d.sourcePort + ", Dst Port: " + d.destinationPort
                            + ", Seq: " + relativeSequence() + (d.flag(Frames.ACK) ? ", Ack: " + relativeAcknowledgement() : "")
                            + ", Len: " + d.transportLength,
                    offset, headerLength, ProtocolFamily.TCP, false, fields);
        }
        int payload = d.payloadOffset;
        if (d.payloadCaptured <= 0) {
            return payload;
        }
        if (looksLikeTls(payload)) {
            return tls(payload);
        }
        if (looksLikeHttp(payload)) {
            return http(payload, false);
        }
        if ((d.sourcePort == 22 || d.destinationPort == 22)) {
            return ssh(payload);
        }
        return payload;
    }

    private void readPorts(int offset) {
        if (limit - offset >= 4) {
            d.sourcePort = u16(offset);
            d.destinationPort = u16(offset + 2);
        }
    }

    private Fields tcpOptions(int offset, int length) {
        Fields fields = new Fields();
        int at = offset;
        int stop = offset + length;
        while (at < stop) {
            int option = u8(at);
            if (option == 0) {
                fields.add("End of option list", "", at, stop - at);
                break;
            }
            if (option == 1) {
                fields.add("No-Operation", "", at, 1);
                at++;
                continue;
            }
            if (at + 1 >= stop) {
                break;
            }
            int size = u8(at + 1);
            if (size < 2 || at + size > stop) {
                break;
            }
            switch (option) {
                case 2 -> {
                    if (size == 4) {
                        d.maximumSegmentSize = u16(at + 2);
                        fields.add("Maximum segment size", d.maximumSegmentSize + " bytes", at, size);
                    }
                }
                case 3 -> {
                    if (size == 3) {
                        d.windowScale = u8(at + 2);
                        fields.add("Window scale", d.windowScale + " (multiply by " + (1 << Math.min(14, d.windowScale))
                                + ")", at, size);
                    }
                }
                case 4 -> {
                    d.selectiveAcknowledgementPermitted = true;
                    fields.add("SACK permitted", "", at, size);
                }
                case 5 -> {
                    if (size >= 10) {
                        d.selectiveAcknowledgement = new long[] {u32(at + 2), u32(at + 6)};
                        long left = stream == null ? u32(at + 2) : stream.relativeAcknowledgement(u32(at + 2));
                        long right = stream == null ? u32(at + 6) : stream.relativeAcknowledgement(u32(at + 6));
                        fields.add("SACK", left + "-" + right, at, size);
                    }
                }
                case 8 -> fields.add("Timestamps", size >= 10 ? "TSval " + u32(at + 2) + ", TSecr " + u32(at + 6) : "",
                        at, size);
                default -> fields.add("Option " + option, size + " bytes", at, size);
            }
            at += size;
        }
        return fields;
    }

    private void flag(Fields fields, String name, int mask, int offset, String key) {
        boolean set = (d.tcpFlags & mask) != 0;
        fields.add(name, set ? "Set" : "Not set", offset + 13, 1, key, set ? "1" : "0");
    }

    private int udp(int offset) {
        d.kind = ProtocolKind.UDP;
        d.udp = true;
        protocol("udp", "User Datagram Protocol");
        if (limit - offset < 8) {
            readPorts(offset);
            incomplete("User Datagram Protocol", offset, limit - offset, ProtocolFamily.UDP);
            return limit;
        }
        readPorts(offset);
        int length = u16(offset + 4);
        d.transportLength = Math.max(0, length - 8);
        d.payloadOffset = offset + 8;
        d.payloadCaptured = limit - d.payloadOffset;
        if (detail) {
            Fields fields = new Fields();
            fields.add("Source port", portName(d.sourcePort, TransportProtocol.UDP), offset, 2, "udp.srcport",
                    Integer.toString(d.sourcePort));
            fields.add("Destination port", portName(d.destinationPort, TransportProtocol.UDP), offset + 2, 2,
                    "udp.dstport", Integer.toString(d.destinationPort));
            fields.add("Length", Integer.toString(length), offset + 4, 2, "udp.length", Integer.toString(length));
            fields.add("Checksum", "0x" + hex(u16(offset + 6), 4)
                    + checksumVerdict(pseudoHeader(Frames.PROTOCOL_UDP), offset), offset + 6, 2);
            if (stream != null) {
                fields.add("Stream index", Integer.toString(stream.streamId()), -1, 0, "udp.stream",
                        Integer.toString(stream.streamId()));
            }
            layer("User Datagram Protocol", "Src Port: " + d.sourcePort + ", Dst Port: " + d.destinationPort,
                    offset, 8, ProtocolFamily.UDP, false, fields);
        }
        int payload = d.payloadOffset;
        if (d.payloadCaptured <= 0) {
            return payload;
        }
        if (either(53)) {
            return dns(payload, ProtocolKind.DNS, "dns", "Domain Name System");
        }
        if (either(5_353)) {
            return dns(payload, ProtocolKind.MDNS, "mdns", "Multicast Domain Name System");
        }
        if (either(5_355)) {
            return dns(payload, ProtocolKind.LLMNR, "llmnr", "Link-local Multicast Name Resolution");
        }
        if (either(67) || either(68)) {
            return dhcp(payload);
        }
        if (either(123) && d.payloadCaptured >= 48) {
            return ntp(payload);
        }
        if (either(1_900) && looksLikeHttp(payload)) {
            return http(payload, true);
        }
        if (either(443) && (u8(payload) & 0x40) != 0) {
            return quic(payload);
        }
        return payload;
    }

    private boolean either(int port) {
        return d.sourcePort == port || d.destinationPort == port;
    }

    // Names ------------------------------------------------------------------------------------

    private int dns(int offset, ProtocolKind kind, String key, String title) {
        d.kind = kind;
        protocol(key, title);
        if (!key.equals("dns")) {
            d.protocols.add("dns");
        }
        if (limit - offset < 12) {
            incomplete(title, offset, limit - offset, ProtocolFamily.NAMES);
            return limit;
        }
        d.dnsId = u16(offset);
        int flags = u16(offset + 2);
        d.dnsResponse = (flags & 0x8000) != 0;
        d.dnsResponseCode = flags & 0x000F;
        int questions = u16(offset + 4);
        int answers = u16(offset + 6);
        int authorities = u16(offset + 8);
        int additional = u16(offset + 10);
        Fields fields = new Fields();
        fields.add("Transaction ID", "0x" + hex(d.dnsId, 4), offset, 2, "dns.id", "0x" + hex(d.dnsId, 4));
        Fields flagFields = new Fields();
        flagFields.add("Response", d.dnsResponse ? "Message is a response" : "Message is a query", offset + 2, 1,
                "dns.flags.response", d.dnsResponse ? "1" : "0");
        flagFields.add("Opcode", "Standard query (" + ((flags >> 11) & 0xF) + ")", offset + 2, 1);
        if (d.dnsResponse) {
            flagFields.add("Authoritative", (flags & 0x0400) != 0 ? "Set" : "Not set", offset + 2, 1);
        }
        flagFields.add("Truncated", (flags & 0x0200) != 0 ? "Set" : "Not set", offset + 2, 1);
        flagFields.add("Recursion desired", (flags & 0x0100) != 0 ? "Set" : "Not set", offset + 2, 1);
        if (d.dnsResponse) {
            flagFields.add("Recursion available", (flags & 0x0080) != 0 ? "Set" : "Not set", offset + 3, 1);
            flagFields.add("Reply code", responseCodeName(d.dnsResponseCode) + " (" + d.dnsResponseCode + ")",
                    offset + 3, 1, "dns.flags.rcode", Integer.toString(d.dnsResponseCode));
        }
        fields.group("Flags", "0x" + hex(flags, 4) + " Standard query" + (d.dnsResponse
                ? " response, " + responseCodeName(d.dnsResponseCode) : ""), offset + 2, 2, flagFields);
        fields.add("Questions", Integer.toString(questions), offset + 4, 2);
        fields.add("Answer RRs", Integer.toString(answers), offset + 6, 2);
        fields.add("Authority RRs", Integer.toString(authorities), offset + 8, 2);
        fields.add("Additional RRs", Integer.toString(additional), offset + 10, 2);

        int at = offset + 12;
        boolean broken = false;
        Fields questionFields = new Fields();
        for (int i = 0; i < questions && !broken; i++) {
            int nameEnd = skipName(at);
            if (nameEnd < 0 || nameEnd + 4 > limit) {
                broken = true;
                break;
            }
            String name = readName(at, offset);
            int type = u16(nameEnd);
            int recordClass = u16(nameEnd + 2);
            if (i == 0) {
                d.dnsQuestionName = name;
                d.dnsQuestionType = type;
            }
            boolean unicast = kind == ProtocolKind.MDNS && (recordClass & 0x8000) != 0;
            d.dnsQuestions.add(recordTypeName(type) + " " + name
                    + (kind == ProtocolKind.MDNS ? ", \"" + (unicast ? "QU" : "QM") + "\" question" : ""));
            Fields one = new Fields();
            one.add("Name", name, at, nameEnd - at, "dns.qry.name", quote(name));
            one.add("Type", recordTypeName(type) + " (" + type + ")", nameEnd, 2, "dns.qry.type",
                    Integer.toString(type));
            one.add("Class", "IN (0x" + hex(recordClass, 4) + ")", nameEnd + 2, 2);
            questionFields.group(name, "type " + recordTypeName(type) + ", class IN", at, nameEnd + 4 - at, one);
            at = nameEnd + 4;
        }
        if (questions > 0 && !questionFields.isEmpty()) {
            fields.group("Queries", "", offset + 12, at - offset - 12, questionFields);
        }
        String[] sections = {"Answers", "Authoritative nameservers", "Additional records"};
        int[] counts = {answers, authorities, additional};
        for (int section = 0; section < 3 && !broken; section++) {
            Fields records = new Fields();
            int sectionStart = at;
            for (int i = 0; i < counts[section]; i++) {
                int nameEnd = skipName(at);
                if (nameEnd < 0 || nameEnd + 10 > limit) {
                    broken = true;
                    break;
                }
                int type = u16(nameEnd);
                int dataLength = u16(nameEnd + 8);
                int dataStart = nameEnd + 10;
                if (dataStart + dataLength > limit) {
                    broken = true;
                    break;
                }
                String name = readName(at, offset);
                String value = recordValue(type, dataStart, dataLength, offset);
                if (section == 0 || (section == 1 && d.dnsAnswers.isEmpty())) {
                    d.dnsAnswers.add(recordTypeName(type) + (value.isEmpty() ? "" : " " + value));
                }
                Fields one = new Fields();
                one.add("Name", name, at, nameEnd - at, "dns.resp.name", quote(name));
                one.add("Type", recordTypeName(type) + " (" + type + ")", nameEnd, 2, "dns.resp.type",
                        Integer.toString(type));
                one.add("Class", "IN (0x" + hex(u16(nameEnd + 2), 4) + ")", nameEnd + 2, 2);
                one.add("Time to live", u32(nameEnd + 4) + " s", nameEnd + 4, 4);
                one.add("Data length", Integer.toString(dataLength), nameEnd + 8, 2);
                if (dataLength > 0) {
                    one.add(recordValueName(type), value, dataStart, dataLength);
                }
                records.group(name, "type " + recordTypeName(type) + (value.isEmpty() ? "" : ", " + value), at,
                        dataStart + dataLength - at, one);
                at = dataStart + dataLength;
            }
            if (!records.isEmpty()) {
                fields.group(sections[section], "", sectionStart, at - sectionStart, records);
            }
        }
        if (broken) {
            markBroken();
            if (at < limit) {
                fields.add("Rest of the message", "cannot be decoded (" + (limit - at) + " bytes)", at, limit - at);
            }
        }
        if (detail) {
            layer(title, dnsInfo(), offset, limit - offset, ProtocolFamily.NAMES, broken, fields);
        }
        return limit;
    }

    /** Position after the name that starts at {@code offset}, or -1 when it runs past the packet. */
    private int skipName(int offset) {
        int at = offset;
        while (at < limit) {
            int length = u8(at);
            if (length == 0) {
                return at + 1;
            }
            if ((length & 0xC0) == 0xC0) {
                return at + 2 <= limit ? at + 2 : -1;
            }
            at += 1 + length;
        }
        return -1;
    }

    private String readName(int offset, int message) {
        StringBuilder name = new StringBuilder();
        int at = offset;
        int jumps = 0;
        while (at < limit && jumps < 8) {
            int length = u8(at);
            if (length == 0) {
                break;
            }
            if ((length & 0xC0) == 0xC0) {
                if (at + 1 >= limit) {
                    break;
                }
                at = message + (((length & 0x3F) << 8) | u8(at + 1));
                jumps++;
                continue;
            }
            if (at + 1 + length > limit) {
                break;
            }
            if (!name.isEmpty()) {
                name.append('.');
            }
            name.append(new String(data, at + 1, length, StandardCharsets.UTF_8));
            at += 1 + length;
        }
        return name.isEmpty() ? "<Root>" : name.toString();
    }

    private String recordValue(int type, int offset, int length, int message) {
        return switch (type) {
            case Payloads.DNS_A -> length == 4 ? Ipv4.format(data, offset) : "";
            case Payloads.DNS_AAAA -> length == 16 ? Ipv6.format(data, offset) : "";
            case Payloads.DNS_CNAME, Payloads.DNS_PTR, 2 -> readName(offset, message);
            case Payloads.DNS_SOA -> readName(offset, message);
            case Payloads.DNS_SRV -> length > 6
                    ? u16(offset) + " " + u16(offset + 2) + " " + u16(offset + 4) + " " + readName(offset + 6, message)
                    : "";
            case Payloads.DNS_TXT -> text(offset, length);
            default -> "";
        };
    }

    private String text(int offset, int length) {
        StringBuilder text = new StringBuilder();
        int at = offset;
        while (at < offset + length) {
            int size = u8(at);
            if (at + 1 + size > offset + length) {
                break;
            }
            if (!text.isEmpty()) {
                text.append(", ");
            }
            text.append(printable(at + 1, size));
            at += 1 + size;
        }
        return text.toString();
    }

    // Configuration and time -------------------------------------------------------------------

    private int dhcp(int offset) {
        d.kind = ProtocolKind.DHCP;
        protocol("dhcp", "Dynamic Host Configuration Protocol");
        if (limit - offset < 240 || u32(offset + 236) != 0x63825363L) {
            incomplete("Dynamic Host Configuration Protocol", offset, limit - offset, ProtocolFamily.CONTROL);
            return limit;
        }
        d.dhcpTransaction = u32(offset + 4);
        Fields fields = new Fields();
        fields.add("Message type", u8(offset) == 1 ? "Boot Request (1)" : "Boot Reply (2)", offset, 1);
        fields.add("Hardware type", "Ethernet (0x" + hex(u8(offset + 1), 2) + ")", offset + 1, 1);
        fields.add("Hardware address length", Integer.toString(u8(offset + 2)), offset + 2, 1);
        fields.add("Hops", Integer.toString(u8(offset + 3)), offset + 3, 1);
        fields.add("Transaction ID", "0x" + hex(d.dhcpTransaction, 8), offset + 4, 4, "dhcp.id",
                "0x" + hex(d.dhcpTransaction, 8));
        fields.add("Seconds elapsed", Integer.toString(u16(offset + 8)), offset + 8, 2);
        fields.add("Bootp flags", "0x" + hex(u16(offset + 10), 4)
                + ((u16(offset + 10) & 0x8000) != 0 ? " (Broadcast)" : " (Unicast)"), offset + 10, 2);
        fields.add("Client IP address", Ipv4.format(data, offset + 12), offset + 12, 4);
        fields.add("Your (client) IP address", Ipv4.format(data, offset + 16), offset + 16, 4);
        fields.add("Next server IP address", Ipv4.format(data, offset + 20), offset + 20, 4);
        fields.add("Relay agent IP address", Ipv4.format(data, offset + 24), offset + 24, 4);
        fields.add("Client MAC address", hardware(offset + 28), offset + 28, 6, "dhcp.hw.mac_addr",
                Mac.lower(data, offset + 28));
        fields.add("Client hardware address padding", "10 bytes", offset + 34, 10);
        fields.add("Server host name", "not given", offset + 44, 64);
        fields.add("Boot file name", "not given", offset + 108, 128);
        fields.add("Magic cookie", "DHCP", offset + 236, 4);
        int at = offset + 240;
        boolean broken = false;
        while (at < limit) {
            int option = u8(at);
            if (option == 255) {
                fields.add("Option: (255) End", "", at, 1);
                at++;
                break;
            }
            if (option == 0) {
                at++;
                continue;
            }
            if (at + 2 > limit || at + 2 + u8(at + 1) > limit) {
                broken = true;
                break;
            }
            int size = u8(at + 1);
            if (option == 53 && size == 1) {
                d.dhcpMessageType = u8(at + 2);
                fields.add("Option: (53) DHCP Message Type", dhcpTypeName(d.dhcpMessageType) + " ("
                        + d.dhcpMessageType + ")", at, 3, "dhcp.option.dhcp", Integer.toString(d.dhcpMessageType));
            } else {
                fields.add("Option: (" + option + ") " + dhcpOptionName(option), dhcpOptionValue(option, at + 2, size),
                        at, size + 2);
            }
            at += size + 2;
        }
        if (at < limit && !broken) {
            fields.add("Padding", (limit - at) + " bytes", at, limit - at);
        }
        if (broken) {
            markBroken();
        }
        if (detail) {
            layer("Dynamic Host Configuration Protocol", dhcpInfo(), offset, limit - offset, ProtocolFamily.CONTROL,
                    broken, fields);
        }
        return limit;
    }

    private String dhcpOptionValue(int option, int offset, int size) {
        return switch (option) {
            case 1, 3, 6, 50, 54 -> size >= 4 ? Ipv4.format(data, offset) : "";
            case 12, 15, 60 -> printable(offset, size);
            case 51 -> size == 4 ? u32(offset) + " s" : "";
            case 61 -> size == 7 ? Mac.lower(data, offset + 1) : size + " bytes";
            case 55 -> size + " items";
            default -> size + " bytes";
        };
    }

    private int ntp(int offset) {
        d.kind = ProtocolKind.NTP;
        protocol("ntp", "Network Time Protocol");
        int first = u8(offset);
        d.ntpVersion = (first >> 3) & 7;
        d.ntpMode = first & 7;
        if (detail) {
            Fields flags = new Fields();
            flags.add("Leap indicator", leapName(first >> 6), offset, 1);
            flags.add("Version number", "NTP Version " + d.ntpVersion, offset, 1);
            flags.add("Mode", ntpModeName(d.ntpMode) + " (" + d.ntpMode + ")", offset, 1, "ntp.flags.mode",
                    Integer.toString(d.ntpMode));
            Fields fields = new Fields();
            fields.group("Flags", "0x" + hex(first, 2), offset, 1, flags);
            fields.add("Peer clock stratum", stratumName(u8(offset + 1)), offset + 1, 1, "ntp.stratum",
                    Integer.toString(u8(offset + 1)));
            fields.add("Peer polling interval", u8(offset + 2) + " (" + (1L << Math.min(17, u8(offset + 2)))
                    + " s)", offset + 2, 1);
            fields.add("Peer clock precision", Integer.toString((byte) u8(offset + 3)), offset + 3, 1);
            fields.add("Root delay", String.format(Locale.ROOT, "%.6f s", u32(offset + 4) / 65_536.0), offset + 4, 4);
            fields.add("Root dispersion", String.format(Locale.ROOT, "%.6f s", u32(offset + 8) / 65_536.0),
                    offset + 8, 4);
            fields.add("Reference ID", Ipv4.format(data, offset + 12), offset + 12, 4);
            fields.add("Reference timestamp", ntpTime(offset + 16), offset + 16, 8);
            fields.add("Origin timestamp", ntpTime(offset + 24), offset + 24, 8);
            fields.add("Receive timestamp", ntpTime(offset + 32), offset + 32, 8);
            fields.add("Transmit timestamp", ntpTime(offset + 40), offset + 40, 8);
            layer("Network Time Protocol", ntpInfo(), offset, 48, ProtocolFamily.UDP, false, fields);
        }
        return offset + 48;
    }

    private String ntpTime(int offset) {
        long seconds = u32(offset);
        if (seconds == 0) {
            return "not set";
        }
        return java.time.Instant.ofEpochSecond(seconds - 2_208_988_800L, (u32(offset + 4) * 1_000_000_000L) >>> 32)
                .toString();
    }

    // Web --------------------------------------------------------------------------------------

    private boolean looksLikeHttp(int offset) {
        int available = limit - offset;
        if (available < 8) {
            return false;
        }
        String start = new String(data, offset, Math.min(available, 10), StandardCharsets.ISO_8859_1);
        return start.startsWith("GET ") || start.startsWith("POST ") || start.startsWith("HEAD ")
                || start.startsWith("PUT ") || start.startsWith("DELETE ") || start.startsWith("OPTIONS ")
                || start.startsWith("PATCH ") || start.startsWith("HTTP/1.") || start.startsWith("M-SEARCH ")
                || start.startsWith("NOTIFY ");
    }

    private int http(int offset, boolean discovery) {
        String title = discovery ? "Simple Service Discovery Protocol" : "Hypertext Transfer Protocol";
        d.kind = discovery ? ProtocolKind.SSDP : ProtocolKind.HTTP;
        protocol(discovery ? "ssdp" : "http", title);
        if (discovery) {
            d.protocols.add("http");
        }
        int headerEnd = -1;
        for (int i = offset; i + 3 < limit; i++) {
            if (data[i] == '\r' && data[i + 1] == '\n' && data[i + 2] == '\r' && data[i + 3] == '\n') {
                headerEnd = i + 4;
                break;
            }
        }
        boolean whole = headerEnd >= 0;
        int stop = whole ? headerEnd : limit;
        Fields fields = new Fields();
        int lineStart = offset;
        boolean first = true;
        while (lineStart < stop) {
            int lineEnd = lineStart;
            while (lineEnd < stop && data[lineEnd] != '\r' && data[lineEnd] != '\n') {
                lineEnd++;
            }
            int next = lineEnd;
            while (next < stop && next < lineEnd + 2 && (data[next] == '\r' || data[next] == '\n')) {
                next++;
            }
            String line = printable(lineStart, lineEnd - lineStart);
            if (first) {
                startLine(line, lineStart, next - lineStart, fields);
                first = false;
            } else if (!line.isEmpty()) {
                header(line, lineStart, next - lineStart, fields);
            } else {
                fields.add("End of headers", "", lineStart, next - lineStart);
            }
            if (next == lineStart) {
                break;
            }
            lineStart = next;
        }
        if (!whole && !cut) {
            markBroken();
        }
        if (detail) {
            layer(title, httpInfo(), offset, stop - offset, ProtocolFamily.WEB, !whole, fields);
        }
        if (stop < limit) {
            int size = limit - stop;
            if (detail) {
                Fields body = new Fields();
                body.add("Content", preview(stop, size), stop, size);
                layer("Body", (d.httpContentType == null ? "data" : d.httpContentType) + ", " + size + " bytes", stop,
                        size, ProtocolFamily.WEB, false, body);
            }
            d.protocolTitles.add("Body");
        }
        return limit;
    }

    private void startLine(String line, int offset, int length, Fields fields) {
        String[] parts = line.split(" ", 3);
        Fields children = new Fields();
        if (line.startsWith("HTTP/") && parts.length >= 2) {
            d.httpVersion = parts[0];
            try {
                d.httpStatus = Integer.parseInt(parts[1]);
            } catch (NumberFormatException notANumber) {
                d.httpStatus = -1;
            }
            d.httpReason = parts.length > 2 ? parts[2] : "";
            children.add("Response version", parts[0], offset, parts[0].length());
            children.add("Status code", parts[1], offset + parts[0].length() + 1, parts[1].length(),
                    "http.response.code", parts[1]);
            if (parts.length > 2) {
                children.add("Response phrase", parts[2], offset + parts[0].length() + parts[1].length() + 2,
                        parts[2].length());
            }
        } else if (parts.length == 3) {
            d.httpMethod = parts[0];
            d.httpUri = parts[1];
            d.httpVersion = parts[2];
            children.add("Request method", parts[0], offset, parts[0].length(), "http.request.method",
                    quote(parts[0]));
            children.add("Request URI", parts[1], offset + parts[0].length() + 1, parts[1].length(),
                    "http.request.uri", quote(parts[1]));
            children.add("Request version", parts[2], offset + parts[0].length() + parts[1].length() + 2,
                    parts[2].length());
        }
        fields.group(line, "", offset, length, children);
    }

    private void header(String line, int offset, int length, Fields fields) {
        int colon = line.indexOf(':');
        if (colon <= 0) {
            fields.add(line, "", offset, length);
            return;
        }
        String name = line.substring(0, colon);
        String value = line.substring(colon + 1).trim();
        String key = null;
        switch (name.toLowerCase(Locale.ROOT)) {
            case "host" -> {
                d.httpHost = value;
                key = "http.host";
            }
            case "user-agent" -> {
                d.httpUserAgent = value;
                key = "http.user_agent";
            }
            case "server" -> {
                d.httpServer = value;
                key = "http.server";
            }
            case "content-type" -> {
                d.httpContentType = value;
                key = "http.content_type";
            }
            default -> {
            }
        }
        if (key == null) {
            fields.add(name, value, offset, length);
        } else {
            fields.add(name, value, offset, length, key, quote(value));
        }
    }

    // Secure -----------------------------------------------------------------------------------

    private boolean looksLikeTls(int offset) {
        if (limit - offset < 5) {
            return false;
        }
        int type = u8(offset);
        int length = u16(offset + 3);
        return type >= 20 && type <= 23 && u8(offset + 1) == 3 && u8(offset + 2) <= 4 && length > 0
                && length <= 16_640;
    }

    private int tls(int offset) {
        d.kind = ProtocolKind.TLS;
        protocol("tls", "Transport Layer Security");
        Fields fields = new Fields();
        int at = offset;
        boolean partial = false;
        while (at < limit) {
            if (!looksLikeTls(at)) {
                fields.add("Continuation data", (limit - at) + " bytes", at, limit - at);
                at = limit;
                break;
            }
            int type = u8(at);
            int version = u16(at + 1);
            int length = u16(at + 3);
            int recordEnd = at + 5 + length;
            boolean whole = recordEnd <= limit;
            int present = Math.min(recordEnd, limit);
            if (d.tlsContentType < 0) {
                d.tlsContentType = type;
            }
            Fields record = new Fields();
            record.add("Content type", tlsContentName(type) + " (" + type + ")", at, 1, "tls.record.content_type",
                    Integer.toString(type));
            record.add("Version", tlsVersionName(version) + " (0x" + hex(version, 4) + ")", at + 1, 2,
                    "tls.record.version", "0x" + hex(version, 4));
            record.add("Length", Integer.toString(length), at + 3, 2, "tls.record.length", Integer.toString(length));
            String name;
            if (type == 22 && whole && plainHandshake(at + 5, length)) {
                name = handshake(at + 5, length, record);
            } else if (type == 22) {
                name = "Encrypted Handshake Message";
                record.add("Encrypted handshake message", preview(at + 5, present - at - 5), at + 5, present - at - 5);
            } else if (type == 20) {
                name = "Change Cipher Spec";
                record.add("Change cipher spec message", "", at + 5, present - at - 5);
            } else if (type == 21) {
                name = length == 2 && whole ? "Alert (" + alertName(u8(at + 6)) + ")" : "Encrypted Alert";
                record.add("Alert message", preview(at + 5, present - at - 5), at + 5, present - at - 5);
            } else {
                name = "Application Data";
                record.add("Encrypted application data", preview(at + 5, present - at - 5), at + 5,
                        present - at - 5);
            }
            d.tlsRecords.add(name);
            fields.group("Record: " + name, whole ? "" : "continues in the next segment", at, present - at, record);
            if (!whole) {
                partial = true;
            }
            at = present;
        }
        if (d.tlsVersion == null) {
            d.tlsVersion = "TLS";
        }
        if (detail) {
            layer("Transport Layer Security", tlsInfo(), offset, limit - offset, ProtocolFamily.SECURE,
                    partial && cut, fields);
        }
        return limit;
    }

    private boolean plainHandshake(int offset, int length) {
        if (length < 4) {
            return false;
        }
        int type = u8(offset);
        int bodyLength = u24(offset + 1);
        boolean known = type == 1 || type == 2 || type == 4 || type == 11 || type == 12 || type == 13 || type == 14
                || type == 15 || type == 16 || type == 20;
        return known && bodyLength + 4 <= length;
    }

    private String handshake(int offset, int length, Fields record) {
        int type = u8(offset);
        int bodyLength = u24(offset + 1);
        if (d.tlsHandshakeType < 0) {
            d.tlsHandshakeType = type;
        }
        Fields fields = new Fields();
        fields.add("Handshake type", handshakeName(type) + " (" + type + ")", offset, 1, "tls.handshake.type",
                Integer.toString(type));
        fields.add("Length", Integer.toString(bodyLength), offset + 1, 3);
        int body = offset + 4;
        int stop = body + bodyLength;
        if ((type == 1 || type == 2) && bodyLength >= 38) {
            int version = u16(body);
            fields.add("Version", tlsVersionName(version) + " (0x" + hex(version, 4) + ")", body, 2);
            fields.add("Random", HEX.formatHex(data, body + 2, body + 34), body + 2, 32);
            int at = body + 34;
            int sessionLength = u8(at);
            fields.add("Session ID length", Integer.toString(sessionLength), at, 1);
            if (sessionLength > 0 && at + 1 + sessionLength <= stop) {
                fields.add("Session ID", HEX.formatHex(data, at + 1, at + 1 + sessionLength), at + 1, sessionLength);
            }
            at += 1 + sessionLength;
            if (type == 1 && at + 2 <= stop) {
                int suitesLength = u16(at);
                fields.add("Cipher suites length", Integer.toString(suitesLength), at, 2);
                if (at + 2 + suitesLength <= stop) {
                    Fields suites = new Fields();
                    for (int i = 0; i + 1 < suitesLength; i += 2) {
                        int suite = u16(at + 2 + i);
                        suites.add("Cipher suite", cipherSuiteName(suite) + " (0x" + hex(suite, 4) + ")", at + 2 + i,
                                2);
                    }
                    fields.group("Cipher suites", (suitesLength / 2) + " suites", at + 2, suitesLength, suites);
                }
                at += 2 + suitesLength;
                if (at < stop) {
                    int methods = u8(at);
                    fields.add("Compression methods", methods + " method" + (methods == 1 ? "" : "s"), at,
                            1 + methods);
                    at += 1 + methods;
                }
            } else if (type == 2 && at + 3 <= stop) {
                int suite = u16(at);
                fields.add("Cipher suite", cipherSuiteName(suite) + " (0x" + hex(suite, 4) + ")", at, 2,
                        "tls.handshake.ciphersuite", "0x" + hex(suite, 4));
                fields.add("Compression method", "null (" + u8(at + 2) + ")", at + 2, 1);
                at += 3;
            }
            if (at + 2 <= stop) {
                int extensionsLength = u16(at);
                fields.add("Extensions length", Integer.toString(extensionsLength), at, 2);
                extensions(at + 2, Math.min(stop, at + 2 + extensionsLength), fields, version);
            }
        } else if (bodyLength > 0) {
            fields.add("Handshake message", preview(body, Math.min(bodyLength, limit - body)), body,
                    Math.min(bodyLength, limit - body));
        }
        String name = handshakeName(type);
        record.group("Handshake protocol: " + name, "", offset, Math.min(length, limit - offset), fields);
        int rest = offset + 4 + bodyLength;
        if (rest < offset + length) {
            record.add("More handshake messages", (offset + length - rest) + " bytes", rest, offset + length - rest);
        }
        return name;
    }

    private void extensions(int offset, int stop, Fields fields, int helloVersion) {
        int at = offset;
        int version = helloVersion;
        while (at + 4 <= stop) {
            int type = u16(at);
            int length = u16(at + 2);
            if (at + 4 + length > stop) {
                break;
            }
            Fields extension = new Fields();
            extension.add("Type", extensionName(type) + " (" + type + ")", at, 2);
            extension.add("Length", Integer.toString(length), at + 2, 2);
            if (type == 0 && length >= 5) {
                int nameLength = u16(at + 7);
                if (at + 9 + nameLength <= stop) {
                    d.tlsServerName = printable(at + 9, nameLength);
                    extension.add("Server name", d.tlsServerName, at + 9, nameLength,
                            "tls.handshake.extensions_server_name", quote(d.tlsServerName));
                }
            } else if (type == 43 && length >= 2) {
                boolean server = length == 2;
                int first = server ? u16(at + 4) : u16(at + 5);
                for (int i = server ? 0 : 1; i + 1 < length; i += 2) {
                    int offered = u16(at + 4 + i);
                    if (offered == 0x0304) {
                        first = offered;
                    }
                    extension.add("Supported version", tlsVersionName(offered) + " (0x" + hex(offered, 4) + ")",
                            at + 4 + i, 2);
                }
                version = Math.max(version, first == 0x0304 ? 0x0304 : version);
            } else if (type == 16 && length > 3) {
                extension.add("Protocols", alpn(at + 6, at + 4 + length), at + 6, length - 2);
            } else if (length > 0) {
                extension.add("Data", length + " bytes", at + 4, length);
            }
            fields.group("Extension: " + extensionName(type), "len=" + length, at, 4 + length, extension);
            at += 4 + length;
        }
        d.tlsVersion = version == 0x0304 ? "TLSv1.3" : tlsVersionName(version).replace("TLS ", "TLSv");
    }

    private String alpn(int offset, int stop) {
        StringBuilder names = new StringBuilder();
        int at = offset;
        while (at < stop) {
            int size = u8(at);
            if (at + 1 + size > stop) {
                break;
            }
            if (!names.isEmpty()) {
                names.append(", ");
            }
            names.append(printable(at + 1, size));
            at += 1 + size;
        }
        return names.toString();
    }

    private int quic(int offset) {
        d.kind = ProtocolKind.QUIC;
        protocol("quic", "QUIC");
        Fields fields = new Fields();
        int at = offset;
        boolean broken = false;
        while (at < limit) {
            int first = u8(at);
            if ((first & 0x80) != 0) {
                if (limit - at < 7) {
                    broken = true;
                    break;
                }
                long version = u32(at + 1);
                int destinationLength = u8(at + 5);
                int sourceLengthAt = at + 6 + destinationLength;
                if (sourceLengthAt >= limit) {
                    broken = true;
                    break;
                }
                int sourceLength = u8(sourceLengthAt);
                int after = sourceLengthAt + 1 + sourceLength;
                int type = (first >> 4) & 3;
                if (after > limit) {
                    broken = true;
                    break;
                }
                String destination = HEX.formatHex(data, at + 6, at + 6 + destinationLength);
                String source = HEX.formatHex(data, sourceLengthAt + 1, after);
                if (!d.quicLongHeader) {
                    d.quicLongHeader = true;
                    d.quicDestinationId = destination;
                    d.quicSourceId = source;
                    d.quicSourceIdLength = sourceLength;
                }
                Fields packet = new Fields();
                packet.add("Header form", "Long header (1)", at, 1);
                packet.add("Packet type", quicTypeName(type) + " (" + type + ")", at, 1, "quic.long.packet_type",
                        Integer.toString(type));
                packet.add("Version", version + " (0x" + hex(version, 8) + ")", at + 1, 4, "quic.version",
                        "0x" + hex(version, 8));
                packet.add("Destination connection ID length", Integer.toString(destinationLength), at + 5, 1);
                if (destinationLength > 0) {
                    packet.add("Destination connection ID", destination, at + 6, destinationLength, "quic.dcid",
                            destination);
                }
                packet.add("Source connection ID length", Integer.toString(sourceLength), sourceLengthAt, 1);
                if (sourceLength > 0) {
                    packet.add("Source connection ID", source, sourceLengthAt + 1, sourceLength, "quic.scid", source);
                }
                int cursor = after;
                if (type == 0) {
                    long[] token = variable(cursor);
                    if (token == null) {
                        broken = true;
                        break;
                    }
                    packet.add("Token length", Long.toString(token[0]), cursor, (int) token[1]);
                    cursor += (int) (token[1] + token[0]);
                }
                long[] length = variable(cursor);
                if (length == null) {
                    broken = true;
                    break;
                }
                packet.add("Length", Long.toString(length[0]), cursor, (int) length[1]);
                cursor += (int) length[1];
                int packetEnd = (int) Math.min(limit, cursor + length[0]);
                if (packetEnd > cursor) {
                    packet.add("Protected payload", (packetEnd - cursor) + " bytes", cursor, packetEnd - cursor);
                }
                d.quicPackets.add(quicTypeName(type));
                fields.group(quicTypeName(type), "DCID=" + (destination.isEmpty() ? "none" : destination)
                        + (source.isEmpty() ? "" : ", SCID=" + source), at, packetEnd - at, packet);
                at = packetEnd;
            } else {
                int idLength = stream == null || stream.quicIdLength() < 0 ? 0 : stream.quicIdLength();
                idLength = Math.min(idLength, Math.max(0, limit - at - 1));
                Fields packet = new Fields();
                packet.add("Header form", "Short header (0)", at, 1);
                String destination = HEX.formatHex(data, at + 1, at + 1 + idLength);
                if (idLength > 0) {
                    packet.add("Destination connection ID", destination, at + 1, idLength, "quic.dcid", destination);
                    if (d.quicDestinationId == null) {
                        d.quicDestinationId = destination;
                    }
                }
                int payload = at + 1 + idLength;
                if (limit > payload) {
                    packet.add("Protected payload", (limit - payload) + " bytes", payload, limit - payload);
                }
                d.quicPackets.add("Protected Payload (KP0)");
                fields.group("Protected payload", idLength > 0 ? "DCID=" + destination : "", at, limit - at, packet);
                at = limit;
            }
        }
        if (broken) {
            if (!cut) {
                markBroken();
            }
            if (at < limit) {
                fields.add("Rest of the datagram", (limit - at) + " bytes", at, limit - at);
            }
        }
        if (detail) {
            layer("QUIC", quicInfo(), offset, limit - offset, ProtocolFamily.SECURE, broken, fields);
        }
        return limit;
    }

    /** A variable-length integer: {value, bytes used}, or null when it runs past the packet. */
    private long[] variable(int offset) {
        if (offset >= limit) {
            return null;
        }
        int size = 1 << (u8(offset) >> 6);
        if (offset + size > limit) {
            return null;
        }
        long value = u8(offset) & 0x3F;
        for (int i = 1; i < size; i++) {
            value = (value << 8) | u8(offset + i);
        }
        return new long[] {value, size};
    }

    private int ssh(int offset) {
        d.kind = ProtocolKind.SSH;
        protocol("ssh", "SSH Protocol");
        int length = limit - offset;
        boolean client = d.destinationPort == 22;
        String side = client ? "Client" : "Server";
        Fields fields = new Fields();
        if (length >= 4 && data[offset] == 'S' && data[offset + 1] == 'S' && data[offset + 2] == 'H'
                && data[offset + 3] == '-') {
            d.sshProtocol = printable(offset, length).trim();
            d.sshMessage = side + ": Protocol (" + d.sshProtocol + ")";
            fields.add("Protocol", d.sshProtocol, offset, length, "ssh.protocol", quote(d.sshProtocol));
        } else if (length >= 6 && u32(offset) + 4 == d.transportLength && u8(offset + 4) < u32(offset)
                && sshMessageName(u8(offset + 5)) != null) {
            int code = u8(offset + 5);
            d.sshMessage = side + ": " + sshMessageName(code);
            fields.add("Packet length", Long.toString(u32(offset)), offset, 4);
            fields.add("Padding length", Integer.toString(u8(offset + 4)), offset + 4, 1);
            fields.add("Message code", sshMessageName(code) + " (" + code + ")", offset + 5, 1, "ssh.message_code",
                    Integer.toString(code));
            int at = offset + 6;
            if (code == 20 && length > 22) {
                fields.add("Cookie", HEX.formatHex(data, at, at + 16), at, 16);
                at += 16;
                String[] names = {"Key exchange algorithms", "Server host key algorithms",
                        "Encryption algorithms, client to server", "Encryption algorithms, server to client",
                        "MAC algorithms, client to server", "MAC algorithms, server to client",
                        "Compression algorithms, client to server", "Compression algorithms, server to client",
                        "Languages, client to server", "Languages, server to client"};
                for (String name : names) {
                    if (at + 4 > limit || at + 4 + u32(at) > limit) {
                        break;
                    }
                    int size = (int) u32(at);
                    fields.add(name, size == 0 ? "none" : printable(at + 4, size), at, 4 + size);
                    at += 4 + size;
                }
            }
            if (at < limit) {
                fields.add("Payload and padding", (limit - at) + " bytes", at, limit - at);
            }
        } else {
            d.sshMessage = side + ": Encrypted packet (len=" + d.transportLength + ")";
            fields.add("Encrypted packet", preview(offset, length), offset, length);
        }
        if (detail) {
            layer("SSH Protocol", d.sshMessage, offset, length, ProtocolFamily.SECURE, false, fields);
        }
        return limit;
    }

    // What is left -----------------------------------------------------------------------------

    /** Bytes no decoder claimed become "Data"; bytes after the network packet become "Padding". */
    private void remainder(int next) {
        int at = Math.min(next, end);
        if (at < limit) {
            int size = limit - at;
            d.protocolTitles.add("Data");
            if (detail) {
                Fields fields = new Fields();
                fields.add("Data", preview(at, size), at, size);
                ProtocolFamily family = d.tcp ? ProtocolFamily.TCP : d.udp ? ProtocolFamily.UDP : ProtocolFamily.OTHER;
                layer("Data", size + " bytes", at, size, family, false, fields);
            }
            at = limit;
        }
        if (at < end) {
            if (detail) {
                Fields fields = new Fields();
                fields.add("Padding", preview(at, end - at), at, end - at);
                layer("Padding", (end - at) + " bytes", at, end - at, ProtocolFamily.LINK, false, fields);
            }
        }
    }

    private void incomplete(String name, int offset, int length, ProtocolFamily family) {
        markBroken();
        limit = end;
        if (detail && length > 0) {
            Fields fields = new Fields();
            fields.add(cut ? "Cut short by the capture length" : "Too short to decode", length + " bytes", offset,
                    length);
            layer(name, cut ? "cut short" : "malformed", offset, length, family, true, fields);
        }
    }

    private void markBroken() {
        if (!cut) {
            d.malformed = true;
        }
    }

    private void protocol(String key, String title) {
        d.protocols.add(key);
        d.protocolTitles.add(title);
    }

    private void layer(String name, String summary, int offset, int length, ProtocolFamily family, boolean malformed,
                       Fields fields) {
        d.layers.add(new PacketLayer(name, summary == null ? "" : summary, offset, length, family, malformed,
                fields.list));
    }

    // Packet list text -------------------------------------------------------------------------

    /**
     * The Info column: one line in the style packet analysers use. Says nothing about
     * retransmissions and other notes; the packet list adds those itself.
     */
    static String info(Dissection d, StreamContext stream) {
        return new Describer(d, stream).info();
    }

    private String arpInfo() {
        return new Describer(d, stream).arp();
    }

    private String icmpInfo() {
        return new Describer(d, stream).icmp();
    }

    private String icmpv6Info() {
        return new Describer(d, stream).icmpv6();
    }

    private String igmpInfo() {
        return new Describer(d, stream).igmp();
    }

    private String dnsInfo() {
        return new Describer(d, stream).dns();
    }

    private String dhcpInfo() {
        return new Describer(d, stream).dhcp();
    }

    private String ntpInfo() {
        return new Describer(d, stream).ntp();
    }

    private String httpInfo() {
        return new Describer(d, stream).http();
    }

    private String tlsInfo() {
        return new Describer(d, stream).tls();
    }

    private String quicInfo() {
        return new Describer(d, stream).quic();
    }

    private long relativeSequence() {
        return stream == null ? d.sequence : stream.relativeSequence(d.sequence);
    }

    private long relativeAcknowledgement() {
        return stream == null ? d.acknowledgement : stream.relativeAcknowledgement(d.acknowledgement);
    }

    /** Builds the one-line descriptions from the facts. */
    private record Describer(Dissection d, StreamContext stream) {

        String info() {
            return switch (d.kind) {
                case ARP -> arp();
                case ICMP -> icmp();
                case ICMPV6 -> icmpv6();
                case IGMP -> igmp();
                case DNS, MDNS, LLMNR -> d.dnsId < 0 ? transport() : dns();
                case DHCP -> d.dhcpMessageType < 0 && d.dhcpTransaction < 0 ? transport() : dhcp();
                case NTP -> ntp();
                case HTTP, SSDP -> http();
                case TLS -> tls();
                case QUIC -> quic();
                case SSH -> d.sshMessage == null ? transport() : d.sshMessage;
                case TCP, UDP -> transport();
                case IPV4, IPV6 -> d.ipProtocol < 0
                        ? "Incomplete packet"
                        : ipProtocolName(d.ipProtocol) + " (" + d.ipProtocol + ")";
                default -> d.etherType < 0
                        ? "Incomplete frame"
                        : "Ethernet II, type 0x" + hex(d.etherType, 4);
            };
        }

        String arp() {
            if (d.arpOperation == 1) {
                if (d.arpSenderAddress.equals(d.arpTargetAddress)) {
                    return "ARP Announcement for " + d.arpSenderAddress;
                }
                return "Who has " + d.arpTargetAddress + "? Tell " + d.arpSenderAddress;
            }
            if (d.arpOperation == 2) {
                return d.arpSenderAddress + " is at " + d.arpSenderMac;
            }
            return d.arpOperation < 0 ? "Incomplete ARP packet" : "ARP operation " + d.arpOperation;
        }

        String icmp() {
            if (d.icmpType < 0) {
                return "Incomplete ICMP message";
            }
            if (d.icmpType == 8 || d.icmpType == 0) {
                return String.format(Locale.ROOT, "Echo (ping) %-7s id=0x%04x, seq=%d/%d, ttl=%d",
                        d.icmpType == 8 ? "request" : "reply", d.icmpIdentifier, d.icmpSequence,
                        ((d.icmpSequence & 0xFF) << 8) | (d.icmpSequence >> 8), d.timeToLive);
            }
            if (d.icmpType == 3) {
                return "Destination unreachable (" + unreachableName(d.icmpCode) + ")";
            }
            return icmpTypeName(d.icmpType);
        }

        String icmpv6() {
            if (d.icmpType < 0) {
                return "Incomplete ICMPv6 message";
            }
            return switch (d.icmpType) {
                case 134 -> "Router Advertisement from " + d.ethernetSource;
                case 135 -> "Neighbor Solicitation for " + d.icmpTarget + " from " + d.ethernetSource;
                case 136 -> "Neighbor Advertisement " + d.icmpTarget + " is at " + d.ethernetSource;
                case 128, 129 -> "Echo (ping) " + (d.icmpType == 128 ? "request" : "reply") + " id=0x"
                        + hex(d.icmpIdentifier, 4) + ", seq=" + d.icmpSequence + ", hop limit=" + d.timeToLive;
                default -> icmpv6TypeName(d.icmpType);
            };
        }

        String igmp() {
            if (d.icmpType < 0) {
                return "Incomplete IGMP message";
            }
            return switch (d.icmpType) {
                case 0x16, 0x12 -> "Membership Report group " + d.icmpTarget;
                case 0x17 -> "Leave Group " + d.icmpTarget;
                case 0x11 -> "Membership Query" + ("0.0.0.0".equals(d.icmpTarget) ? ", general" : " for " + d.icmpTarget);
                default -> igmpTypeName(d.icmpType);
            };
        }

        String dns() {
            StringBuilder text = new StringBuilder("Standard query ");
            if (d.dnsResponse) {
                text.append("response ");
            }
            text.append("0x").append(hex(d.dnsId, 4));
            if (d.dnsResponse && d.dnsResponseCode > 0) {
                text.append(' ').append(responseCodeName(d.dnsResponseCode));
            }
            for (int i = 0; i < d.dnsQuestions.size(); i++) {
                text.append(i == 0 ? " " : " ").append(d.dnsQuestions.get(i));
            }
            if (d.dnsResponse) {
                int shown = 0;
                for (String answer : d.dnsAnswers) {
                    if (shown++ == 4) {
                        text.append(" …");
                        break;
                    }
                    text.append(shown == 1 && d.dnsQuestions.isEmpty() ? " " : " ").append(answer);
                }
            }
            if (d.malformed) {
                text.append(" [cannot be decoded completely]");
            }
            return text.toString();
        }

        String dhcp() {
            return "DHCP " + dhcpTypeName(d.dhcpMessageType) + " - Transaction ID 0x" + hex(d.dhcpTransaction, 8);
        }

        String ntp() {
            return "NTP Version " + d.ntpVersion + ", " + ntpModeName(d.ntpMode);
        }

        String http() {
            if (d.httpStatus >= 0) {
                String type = d.httpContentType == null ? "" : "  (" + d.httpContentType + ")";
                return d.httpVersion + " " + d.httpStatus + " " + d.httpReason + type;
            }
            if (d.httpMethod != null) {
                return d.httpMethod + " " + d.httpUri + " " + d.httpVersion;
            }
            return "Continuation";
        }

        String tls() {
            if (d.tlsRecords.isEmpty()) {
                return "Continuation Data";
            }
            StringBuilder text = new StringBuilder();
            for (int i = 0; i < d.tlsRecords.size(); i++) {
                if (i == 4) {
                    text.append(", …");
                    break;
                }
                if (i > 0) {
                    text.append(", ");
                }
                text.append(d.tlsRecords.get(i));
                if (i == 0 && d.tlsServerName != null) {
                    text.append(" (SNI=").append(d.tlsServerName).append(')');
                }
            }
            return text.toString();
        }

        String quic() {
            if (d.quicPackets.isEmpty()) {
                return transport();
            }
            StringBuilder text = new StringBuilder(String.join(", ", d.quicPackets));
            if (d.quicDestinationId != null && !d.quicDestinationId.isEmpty()) {
                text.append(", DCID=").append(d.quicDestinationId);
            }
            if (d.quicLongHeader && d.quicSourceId != null && !d.quicSourceId.isEmpty()) {
                text.append(", SCID=").append(d.quicSourceId);
            }
            return text.toString();
        }

        String transport() {
            if (d.sourcePort < 0) {
                return d.tcp ? "Incomplete TCP segment" : d.udp ? "Incomplete UDP datagram" : "";
            }
            String ports = d.sourcePort + " → " + d.destinationPort;
            if (d.udp) {
                return ports + " Len=" + d.transportLength;
            }
            long sequence = stream == null ? d.sequence : stream.relativeSequence(d.sequence);
            long acknowledgement = stream == null ? d.acknowledgement
                    : stream.relativeAcknowledgement(d.acknowledgement);
            boolean opening = (d.tcpFlags & Frames.SYN) != 0;
            long window = opening || stream == null ? d.window : stream.scaledWindow(d.window);
            StringBuilder text = new StringBuilder(ports)
                    .append(" [").append(flagNames(d.tcpFlags)).append("] Seq=").append(sequence);
            if ((d.tcpFlags & Frames.ACK) != 0) {
                text.append(" Ack=").append(acknowledgement);
            }
            text.append(" Win=").append(window).append(" Len=").append(d.transportLength);
            if (d.maximumSegmentSize >= 0) {
                text.append(" MSS=").append(d.maximumSegmentSize);
            }
            if (d.windowScale >= 0) {
                text.append(" WS=").append(1 << Math.min(14, d.windowScale));
            }
            if (d.selectiveAcknowledgementPermitted) {
                text.append(" SACK_PERM");
            }
            if (d.selectiveAcknowledgement != null) {
                long left = stream == null ? d.selectiveAcknowledgement[0]
                        : stream.relativeAcknowledgement(d.selectiveAcknowledgement[0]);
                long right = stream == null ? d.selectiveAcknowledgement[1]
                        : stream.relativeAcknowledgement(d.selectiveAcknowledgement[1]);
                text.append(" SLE=").append(left).append(" SRE=").append(right);
            }
            return text.toString();
        }
    }

    // Names of numbers -------------------------------------------------------------------------

    static String flagNames(int flags) {
        StringBuilder names = new StringBuilder();
        append(names, flags, Frames.FIN, "FIN");
        append(names, flags, Frames.SYN, "SYN");
        append(names, flags, Frames.RST, "RST");
        append(names, flags, Frames.PSH, "PSH");
        append(names, flags, Frames.ACK, "ACK");
        append(names, flags, 0x20, "URG");
        return names.isEmpty() ? "<None>" : names.toString();
    }

    private static void append(StringBuilder names, int flags, int mask, String name) {
        if ((flags & mask) != 0) {
            if (!names.isEmpty()) {
                names.append(", ");
            }
            names.append(name);
        }
    }

    private static String etherTypeName(int type) {
        return switch (type) {
            case Frames.ETHERTYPE_IPV4 -> "IPv4";
            case Frames.ETHERTYPE_ARP -> "ARP";
            case Frames.ETHERTYPE_IPV6 -> "IPv6";
            case 0x8100 -> "802.1Q VLAN";
            case 0x88CC -> "LLDP";
            default -> "Unknown";
        };
    }

    static String ipProtocolName(int protocol) {
        return switch (protocol) {
            case Frames.PROTOCOL_ICMP -> "ICMP";
            case Frames.PROTOCOL_IGMP -> "IGMP";
            case Frames.PROTOCOL_TCP -> "TCP";
            case Frames.PROTOCOL_UDP -> "UDP";
            case Frames.PROTOCOL_ICMPV6 -> "ICMPv6";
            case 41 -> "IPv6";
            case 47 -> "GRE";
            case 50 -> "ESP";
            default -> "Protocol";
        };
    }

    private static String icmpTypeName(int type) {
        return switch (type) {
            case 0 -> "Echo (ping) reply";
            case 3 -> "Destination unreachable";
            case 5 -> "Redirect";
            case 8 -> "Echo (ping) request";
            case 11 -> "Time-to-live exceeded";
            default -> "Type " + type;
        };
    }

    private static String unreachableName(int code) {
        return switch (code) {
            case 0 -> "Network unreachable";
            case 1 -> "Host unreachable";
            case 2 -> "Protocol unreachable";
            case 3 -> "Port unreachable";
            case 4 -> "Fragmentation needed";
            case 13 -> "Communication administratively filtered";
            default -> "Code " + code;
        };
    }

    private static String icmpv6TypeName(int type) {
        return switch (type) {
            case 1 -> "Destination Unreachable";
            case 128 -> "Echo (ping) request";
            case 129 -> "Echo (ping) reply";
            case 133 -> "Router Solicitation";
            case 134 -> "Router Advertisement";
            case 135 -> "Neighbor Solicitation";
            case 136 -> "Neighbor Advertisement";
            case 143 -> "Multicast Listener Report Message v2";
            default -> "Type " + type;
        };
    }

    private static String igmpTypeName(int type) {
        return switch (type) {
            case 0x11 -> "Membership Query";
            case 0x12 -> "Membership Report (version 1)";
            case 0x16 -> "Membership Report";
            case 0x17 -> "Leave Group";
            case 0x22 -> "Membership Report (version 3)";
            default -> "Type";
        };
    }

    static String recordTypeName(int type) {
        return switch (type) {
            case Payloads.DNS_A -> "A";
            case 2 -> "NS";
            case Payloads.DNS_CNAME -> "CNAME";
            case Payloads.DNS_SOA -> "SOA";
            case Payloads.DNS_PTR -> "PTR";
            case 15 -> "MX";
            case Payloads.DNS_TXT -> "TXT";
            case Payloads.DNS_AAAA -> "AAAA";
            case Payloads.DNS_SRV -> "SRV";
            case Payloads.DNS_HTTPS -> "HTTPS";
            case 255 -> "ANY";
            default -> "TYPE" + type;
        };
    }

    private static String recordValueName(int type) {
        return switch (type) {
            case Payloads.DNS_A, Payloads.DNS_AAAA -> "Address";
            case Payloads.DNS_CNAME -> "Canonical name";
            case Payloads.DNS_PTR -> "Domain name";
            case Payloads.DNS_SOA -> "Primary name server";
            case Payloads.DNS_SRV -> "Priority, weight, port, target";
            case Payloads.DNS_TXT -> "Text";
            default -> "Data";
        };
    }

    static String responseCodeName(int code) {
        return switch (code) {
            case 0 -> "No error";
            case 1 -> "Format error";
            case 2 -> "Server failure";
            case 3 -> "No such name";
            case 4 -> "Not implemented";
            case 5 -> "Refused";
            default -> "Error " + code;
        };
    }

    private static String dhcpTypeName(int type) {
        return switch (type) {
            case 1 -> "Discover";
            case 2 -> "Offer";
            case 3 -> "Request";
            case 4 -> "Decline";
            case 5 -> "ACK";
            case 6 -> "NAK";
            case 7 -> "Release";
            case 8 -> "Inform";
            default -> "Message";
        };
    }

    private static String dhcpOptionName(int option) {
        return switch (option) {
            case 1 -> "Subnet Mask";
            case 3 -> "Router";
            case 6 -> "Domain Name Server";
            case 12 -> "Host Name";
            case 15 -> "Domain Name";
            case 50 -> "Requested IP Address";
            case 51 -> "IP Address Lease Time";
            case 54 -> "DHCP Server Identifier";
            case 55 -> "Parameter Request List";
            case 60 -> "Vendor class identifier";
            case 61 -> "Client identifier";
            default -> "Option";
        };
    }

    private static String ntpModeName(int mode) {
        return switch (mode) {
            case 1 -> "symmetric active";
            case 2 -> "symmetric passive";
            case 3 -> "client";
            case 4 -> "server";
            case 5 -> "broadcast";
            default -> "reserved";
        };
    }

    private static String leapName(int leap) {
        return switch (leap) {
            case 0 -> "no warning";
            case 1 -> "last minute of the day has 61 seconds";
            case 2 -> "last minute of the day has 59 seconds";
            default -> "unknown (clock unsynchronized)";
        };
    }

    private static String stratumName(int stratum) {
        if (stratum == 0) {
            return "unspecified or invalid (0)";
        }
        return (stratum == 1 ? "primary reference" : "secondary reference") + " (" + stratum + ")";
    }

    private static String tlsContentName(int type) {
        return switch (type) {
            case 20 -> "Change Cipher Spec";
            case 21 -> "Alert";
            case 22 -> "Handshake";
            case 23 -> "Application Data";
            default -> "Unknown";
        };
    }

    private static String tlsVersionName(int version) {
        return switch (version) {
            case 0x0300 -> "SSL 3.0";
            case 0x0301 -> "TLS 1.0";
            case 0x0302 -> "TLS 1.1";
            case 0x0303 -> "TLS 1.2";
            case 0x0304 -> "TLS 1.3";
            default -> "Unknown";
        };
    }

    private static String handshakeName(int type) {
        return switch (type) {
            case 1 -> "Client Hello";
            case 2 -> "Server Hello";
            case 4 -> "New Session Ticket";
            case 11 -> "Certificate";
            case 12 -> "Server Key Exchange";
            case 13 -> "Certificate Request";
            case 14 -> "Server Hello Done";
            case 15 -> "Certificate Verify";
            case 16 -> "Client Key Exchange";
            case 20 -> "Finished";
            default -> "Handshake";
        };
    }

    private static String alertName(int description) {
        return switch (description) {
            case 0 -> "Close Notify";
            case 40 -> "Handshake Failure";
            case 42 -> "Bad Certificate";
            case 48 -> "Unknown CA";
            case 112 -> "Unrecognized Name";
            default -> "Description " + description;
        };
    }

    private static String extensionName(int type) {
        return switch (type) {
            case 0 -> "server_name";
            case 5 -> "status_request";
            case 10 -> "supported_groups";
            case 11 -> "ec_point_formats";
            case 13 -> "signature_algorithms";
            case 16 -> "application_layer_protocol_negotiation";
            case 18 -> "signed_certificate_timestamp";
            case 21 -> "padding";
            case 23 -> "extended_master_secret";
            case 35 -> "session_ticket";
            case 43 -> "supported_versions";
            case 45 -> "psk_key_exchange_modes";
            case 51 -> "key_share";
            case 0xFF01 -> "renegotiation_info";
            default -> "extension";
        };
    }

    private static String cipherSuiteName(int suite) {
        return switch (suite) {
            case 0x1301 -> "TLS_AES_128_GCM_SHA256";
            case 0x1302 -> "TLS_AES_256_GCM_SHA384";
            case 0x1303 -> "TLS_CHACHA20_POLY1305_SHA256";
            case 0xC02B -> "TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256";
            case 0xC02F -> "TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256";
            case 0xC02C -> "TLS_ECDHE_ECDSA_WITH_AES_256_GCM_SHA384";
            case 0xC030 -> "TLS_ECDHE_RSA_WITH_AES_256_GCM_SHA384";
            case 0xCCA9 -> "TLS_ECDHE_ECDSA_WITH_CHACHA20_POLY1305_SHA256";
            case 0xCCA8 -> "TLS_ECDHE_RSA_WITH_CHACHA20_POLY1305_SHA256";
            case 0xC013 -> "TLS_ECDHE_RSA_WITH_AES_128_CBC_SHA";
            case 0xC014 -> "TLS_ECDHE_RSA_WITH_AES_256_CBC_SHA";
            case 0x009C -> "TLS_RSA_WITH_AES_128_GCM_SHA256";
            case 0x009D -> "TLS_RSA_WITH_AES_256_GCM_SHA384";
            case 0x002F -> "TLS_RSA_WITH_AES_128_CBC_SHA";
            case 0x0035 -> "TLS_RSA_WITH_AES_256_CBC_SHA";
            case 0x00FF -> "TLS_EMPTY_RENEGOTIATION_INFO_SCSV";
            default -> "Unknown";
        };
    }

    private static String quicTypeName(int type) {
        return switch (type) {
            case 0 -> "Initial";
            case 1 -> "0-RTT";
            case 2 -> "Handshake";
            default -> "Retry";
        };
    }

    private static String sshMessageName(int code) {
        return switch (code) {
            case 1 -> "Disconnect";
            case 2 -> "Ignore";
            case 20 -> "Key Exchange Init";
            case 21 -> "New Keys";
            case 30 -> "Elliptic Curve Diffie-Hellman Key Exchange Init";
            case 31 -> "Elliptic Curve Diffie-Hellman Key Exchange Reply";
            default -> null;
        };
    }

    // Reading bytes ----------------------------------------------------------------------------

    private int u8(int offset) {
        return data[offset] & 0xFF;
    }

    private int u16(int offset) {
        return ((data[offset] & 0xFF) << 8) | (data[offset + 1] & 0xFF);
    }

    private int u24(int offset) {
        return ((data[offset] & 0xFF) << 16) | ((data[offset + 1] & 0xFF) << 8) | (data[offset + 2] & 0xFF);
    }

    private long u32(int offset) {
        return ((long) (data[offset] & 0xFF) << 24) | ((data[offset + 1] & 0xFF) << 16)
                | ((data[offset + 2] & 0xFF) << 8) | (data[offset + 3] & 0xFF);
    }

    private String hardware(int offset) {
        if (!detail) {
            return "";
        }
        if (Mac.broadcast(data, offset)) {
            return "ff:ff:ff:ff:ff:ff (Broadcast)";
        }
        String text = Mac.lower(data, offset);
        return VendorCatalog.vendorOf(text).map(vendor -> text + " (" + vendor + ")").orElse(text);
    }

    private String portName(int port, TransportProtocol protocol) {
        return ServiceCatalog.name(port, protocol).map(name -> port + " (" + name + ")")
                .orElse(Integer.toString(port));
    }

    private String optionSummary(int offset, int length) {
        if (length >= 4 && u8(offset) == 0x94) {
            return "Router Alert (" + length + " bytes)";
        }
        return length + " bytes";
    }

    private long pseudoHeader(int protocol) {
        int addressLength = d.ipVersion == 6 ? 16 : 4;
        int addresses = d.ipVersion == 6 ? networkOffset + 8 : networkOffset + 12;
        long sum = 0;
        for (int i = 0; i < addressLength * 2; i += 2) {
            sum += u16(addresses + i);
        }
        return sum + protocol + networkPayloadLength;
    }

    /** Verifies a transport checksum when the whole segment was captured. */
    private String checksumVerdict(long pseudoHeader, int offset) {
        if (cut || offset + networkPayloadLength > end || networkHeaderLength == 0) {
            return " (not verified)";
        }
        return Frames.checksum(pseudoHeader, data, offset, networkPayloadLength) == 0 ? " (correct)" : " (incorrect)";
    }

    private String printable(int offset, int length) {
        int size = Math.max(0, Math.min(length, limit - offset));
        StringBuilder text = new StringBuilder(size);
        for (int i = 0; i < size; i++) {
            int c = data[offset + i] & 0xFF;
            text.append(c >= 0x20 && c < 0x7F ? (char) c : '.');
        }
        return text.toString();
    }

    /** The first bytes as hex, or as text when they are text. */
    private String preview(int offset, int length) {
        if (!detail || length <= 0) {
            return "";
        }
        int shown = Math.min(length, 24);
        boolean readable = true;
        for (int i = 0; i < shown; i++) {
            int c = data[offset + i] & 0xFF;
            readable &= (c >= 0x20 && c < 0x7F) || c == '\r' || c == '\n' || c == '\t';
        }
        String start = readable
                ? printable(offset, Math.min(length, 60)).trim()
                : HEX.formatHex(data, offset, offset + shown);
        return start + (length > (readable ? 60 : shown) ? "…" : "") + " (" + length + " bytes)";
    }

    private static String quote(String text) {
        return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private static String hex(long value, int digits) {
        String text = Long.toHexString(value);
        return text.length() >= digits ? text : "0".repeat(digits - text.length()) + text;
    }

    // Fields -----------------------------------------------------------------------------------

    /** Collects the fields of a layer or of a group; does nothing in the quick pass. */
    private final class Fields {
        private final List<PacketField> list = detail ? new ArrayList<>() : List.of();

        boolean isEmpty() {
            return list.isEmpty();
        }

        void add(String name, String value, int offset, int length) {
            if (detail) {
                list.add(PacketField.of(name, value, clampOffset(offset, length), clampLength(offset, length)));
            }
        }

        void add(String name, String value, int offset, int length, String key, String filterValue) {
            if (detail) {
                list.add(PacketField.of(name, value, clampOffset(offset, length), clampLength(offset, length), key,
                        key + " == " + filterValue));
            }
        }

        void group(String name, String value, int offset, int length, Fields children) {
            if (detail) {
                list.add(new PacketField(name, value, clampOffset(offset, length), clampLength(offset, length), null,
                        null, children.list));
            }
        }

        private int clampOffset(int offset, int length) {
            return offset < 0 || length <= 0 || offset >= end ? -1 : offset;
        }

        private int clampLength(int offset, int length) {
            if (offset < 0 || length <= 0 || offset >= end) {
                return 0;
            }
            return Math.min(length, end - offset);
        }
    }
}
