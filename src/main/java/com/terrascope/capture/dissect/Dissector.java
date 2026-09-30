package com.terrascope.capture.dissect;

import com.terrascope.model.capture.PacketLayer;

import java.util.ArrayList;
import java.util.List;

/**
 * Turns the bytes of a packet into what TerraScope shows of it.
 *
 * <p>A packet is scanned in two steps, because recognising QUIC needs the conversation, and the
 * conversation is only known once addresses and ports are: {@link #scanHeaders} reads link,
 * network and transport headers, {@link #scanPayload} recognises the application protocol and
 * completes the list of layers. Scanning allocates next to nothing and is what runs for every
 * captured packet. {@link #info} and {@link #layers} build text and run on demand, for the rows
 * on screen and the selected packet.
 *
 * <p>No method throws on any input: truncated and broken packets yield layers flagged as such.
 * The layers of a scanned frame follow each other without gaps and cover the captured bytes
 * exactly. All methods are stateless and thread-safe; the {@link Frame} they fill is not.
 */
public final class Dissector {

    /** Link type of Ethernet captures (DLT_EN10MB). */
    public static final int LINK_ETHERNET = 1;
    /** Link type of loopback captures (DLT_NULL). */
    public static final int LINK_LOOPBACK = 0;
    /** Characters of an info line at most; longer lines end in an ellipsis. */
    public static final int LONGEST_INFO = 240;

    private static final int DNS_PORT = 53;
    private static final int MDNS_PORT = 5353;
    private static final int LLMNR_PORT = 5355;
    private static final int NBNS_PORT = 137;

    private Dissector() {
    }

    /** True for the link types whose packets can be decoded. */
    public static boolean supports(int linkType) {
        return linkType == LINK_ETHERNET || linkType == LINK_LOOPBACK;
    }

    /** "Ethernet" or "Loopback"; for other link types their number. */
    public static String linkTypeName(int linkType) {
        return switch (linkType) {
            case LINK_ETHERNET -> "Ethernet";
            case LINK_LOOPBACK -> "Loopback";
            default -> "link type " + linkType;
        };
    }

    /**
     * Reads the link, network and transport headers into {@code frame}.
     *
     * @param data           the captured bytes; must not change until the frame is no longer used
     * @param capturedLength number of valid bytes in {@code data}
     * @param originalLength bytes the packet had on the wire
     * @param fields         receives the values of filter fields that are not kept per packet;
     *                       null when nobody asks for them
     */
    public static void scanHeaders(Frame frame, byte[] data, int capturedLength, int originalLength,
                                   int linkType, FieldValues fields) {
        frame.reset(data, capturedLength, originalLength, linkType, fields);
        if (linkType == LINK_ETHERNET) {
            Ethernet.scan(frame);
        } else if (linkType == LINK_LOOPBACK) {
            Loopback.scan(frame);
        }
    }

    /**
     * Recognises the application protocol and completes the layers of a frame whose headers were
     * scanned.
     *
     * @param quicConversation true when the packet belongs to a conversation known to be QUIC
     */
    public static void scanPayload(Frame frame, boolean quicConversation) {
        if (frame.payloadOffset >= 0 && frame.payloadCaptured > 0) {
            int offset = frame.payloadOffset;
            int end = offset + frame.payloadCaptured;
            if (frame.tcp()) {
                recogniseStream(frame, offset, end);
            } else {
                recogniseDatagram(frame, offset, end, quicConversation);
            }
        }
        coverRest(frame);
    }

    /** Both steps at once, for a packet looked at without its conversation. */
    public static void scan(Frame frame, byte[] data, int capturedLength, int originalLength, int linkType,
                            FieldValues fields) {
        scanHeaders(frame, data, capturedLength, originalLength, linkType, fields);
        scanPayload(frame, false);
    }

    private static void recogniseStream(Frame frame, int offset, int end) {
        boolean recognised = Ssh.scan(frame, offset, end)
                || Http.scan(frame, Protocol.HTTP, offset, end)
                || Tls.scan(frame, offset, end);
        if (!recognised && port(frame, DNS_PORT)) {
            Dns.scan(frame, Protocol.DNS, offset, end);
        }
    }

    private static void recogniseDatagram(Frame frame, int offset, int end, boolean quicConversation) {
        if (port(frame, DNS_PORT)) {
            Dns.scan(frame, Protocol.DNS, offset, end);
        } else if (port(frame, MDNS_PORT)) {
            Dns.scan(frame, Protocol.MDNS, offset, end);
        } else if (port(frame, LLMNR_PORT)) {
            Dns.scan(frame, Protocol.LLMNR, offset, end);
        } else if (port(frame, NBNS_PORT)) {
            Dns.scan(frame, Protocol.NBNS, offset, end);
        } else if (dhcpPort(frame.sourcePort) && dhcpPort(frame.destinationPort)) {
            Dhcp.scan(frame, offset, end);
        } else if (port(frame, Ntp.PORT)) {
            Ntp.scan(frame, offset, end);
        } else if (!port(frame, Http.SSDP_PORT) || !Http.scan(frame, Protocol.SSDP, offset, end)) {
            Quic.scan(frame, offset, end, quicConversation);
        }
    }

    private static boolean port(Frame frame, int port) {
        return frame.sourcePort == port || frame.destinationPort == port;
    }

    private static boolean dhcpPort(int port) {
        return port == Dhcp.SERVER_PORT || port == Dhcp.CLIENT_PORT;
    }

    /** Turns what no decoder claimed into a data layer, and what lies behind the packet into padding. */
    private static void coverRest(Frame frame) {
        int covered = 0;
        if (frame.layerCount > 0) {
            int last = frame.layerCount - 1;
            covered = frame.layerOffsets[last] + frame.layerLengths[last];
        }
        int packetEnd = Math.max(covered, Math.min(frame.trailerOffset, frame.capturedLength));
        frame.layer(Protocol.DATA, covered, packetEnd - covered, LayerState.COMPLETE);
        frame.layer(Protocol.PADDING, packetEnd, frame.capturedLength - packetEnd, LayerState.COMPLETE);
    }

    /** Index of the highest layer that is a protocol, not left-over data; -1 for an empty packet. */
    private static int topLayer(Frame frame) {
        for (int layer = frame.layerCount - 1; layer >= 0; layer--) {
            Protocol protocol = frame.layerProtocols[layer];
            if (protocol != Protocol.DATA && protocol != Protocol.PADDING) {
                return layer;
            }
        }
        return frame.layerCount - 1;
    }

    /**
     * The one-line description for the packet list, in the style Wireshark made familiar.
     *
     * @param stream what the packet's conversation adds; {@link StreamView#ALONE} when unknown
     */
    public static String info(Frame frame, StreamView stream) {
        int layer = topLayer(frame);
        if (layer < 0) {
            return "Empty frame";
        }
        String info = describeTop(frame, layer, stream);
        return info.length() <= LONGEST_INFO ? info : info.substring(0, LONGEST_INFO - 1) + "…";
    }

    private static String describeTop(Frame frame, int layer, StreamView stream) {
        return switch (frame.layerProtocols[layer]) {
            case ETHERNET, VLAN, LLC -> Ethernet.info(frame, layer);
            case LOOPBACK -> Loopback.info(frame);
            case ARP -> Arp.info(frame, layer);
            case IPV4 -> Ipv4.info(frame, layer);
            case IPV6, IPV6_EXTENSION -> Ipv6.info(frame);
            case ICMP -> Icmp.info(frame, layer);
            case ICMPV6 -> Icmpv6.info(frame, layer);
            case IGMP -> Igmp.info(frame, layer);
            case TCP -> Tcp.info(frame, layer, stream);
            case UDP -> Udp.info(frame, layer);
            case DNS, MDNS, LLMNR, NBNS -> Dns.info(frame, layer);
            case DHCP -> Dhcp.info(frame, layer);
            case NTP -> Ntp.info(frame, layer);
            case SSDP, HTTP -> Http.info(frame, layer);
            case TLS -> Tls.info(frame, layer);
            case QUIC -> Quic.info(frame, layer);
            case SSH -> Ssh.info(frame, layer);
            case DATA, PADDING -> Layers.bytes(frame.capturedLength) + " of "
                    + linkTypeName(frame.linkType) + " data";
        };
    }

    /** The layers of the packet for the detail tree, outermost first. */
    public static List<PacketLayer> layers(Frame frame, StreamView stream) {
        List<PacketLayer> layers = new ArrayList<>(frame.layerCount);
        for (int layer = 0; layer < frame.layerCount; layer++) {
            layers.add(switch (frame.layerProtocols[layer]) {
                case ETHERNET -> Ethernet.describe(frame, layer);
                case VLAN -> Ethernet.describeVlan(frame, layer);
                case LLC -> Ethernet.describeLlc(frame, layer);
                case LOOPBACK -> Loopback.describe(frame, layer);
                case ARP -> Arp.describe(frame, layer);
                case IPV4 -> Ipv4.describe(frame, layer);
                case IPV6 -> Ipv6.describe(frame, layer);
                case IPV6_EXTENSION -> Ipv6.describeExtension(frame, layer);
                case ICMP -> Icmp.describe(frame, layer);
                case ICMPV6 -> Icmpv6.describe(frame, layer);
                case IGMP -> Igmp.describe(frame, layer);
                case TCP -> Tcp.describe(frame, layer, stream);
                case UDP -> Udp.describe(frame, layer, stream);
                case DNS, MDNS, LLMNR, NBNS -> Dns.describe(frame, layer);
                case DHCP -> Dhcp.describe(frame, layer);
                case NTP -> Ntp.describe(frame, layer);
                case SSDP, HTTP -> Http.describe(frame, layer);
                case TLS -> Tls.describe(frame, layer);
                case QUIC -> Quic.describe(frame, layer);
                case SSH -> Ssh.describe(frame, layer);
                case DATA, PADDING -> Payload.describe(frame, layer);
            });
        }
        return layers;
    }
}
