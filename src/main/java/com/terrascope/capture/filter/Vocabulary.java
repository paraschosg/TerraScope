package com.terrascope.capture.filter;

import com.terrascope.capture.dissect.Address;
import com.terrascope.capture.dissect.AddressKind;
import com.terrascope.capture.dissect.FieldKey;
import com.terrascope.capture.dissect.Protocol;
import com.terrascope.model.capture.FilterField;
import com.terrascope.model.capture.PacketNote;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * The words of the display filter: fields, protocol names and "problem", and which fields are kept
 * in memory for every packet and which need the packet decoded.
 */
public final class Vocabulary {

    /** The word that selects packets with a problem note. */
    public static final String PROBLEM = "problem";

    private static final Map<String, Integer> PROTOCOLS = new LinkedHashMap<>();
    private static final List<FilterField> FIELDS;

    static {
        for (Protocol protocol : Protocol.values()) {
            if (protocol.filterName() != null) {
                PROTOCOLS.put(protocol.filterName(), protocol.bit());
            }
        }
        PROTOCOLS.put("dns", Protocol.DNS.bit() | Protocol.MDNS.bit() | Protocol.LLMNR.bit());
        List<FilterField> fields = new ArrayList<>();
        for (FieldKey key : FieldKey.values()) {
            fields.add(new FilterField(key.fieldName(), key.description(), key.example()));
        }
        for (Protocol protocol : Protocol.values()) {
            if (protocol.filterName() != null) {
                fields.add(new FilterField(protocol.filterName(), protocolDescription(protocol),
                        protocol.filterName()));
            }
        }
        fields.add(new FilterField(PROBLEM, "Packets marked with a problem: retransmissions, resets, errors, "
                + "malformed packets", PROBLEM));
        FIELDS = List.copyOf(fields);
    }

    private Vocabulary() {
    }

    private static String protocolDescription(Protocol protocol) {
        String description = "Packets that contain " + protocol.title();
        return protocol == Protocol.DNS ? description + ", mDNS or LLMNR" : description;
    }

    /** Every field, protocol name and "problem", for completion and help. */
    public static List<FilterField> fields() {
        return FIELDS;
    }

    /** The layer bits a protocol name selects. */
    static Optional<Integer> protocol(String word) {
        return Optional.ofNullable(PROTOCOLS.get(word.toLowerCase(Locale.ROOT)));
    }

    static int problemNotes() {
        int bits = 0;
        for (PacketNote note : PacketNote.values()) {
            if (note.problem()) {
                bits |= 1 << note.ordinal();
            }
        }
        return bits;
    }

    /**
     * The layers a packet must have for this field to need decoding; 0 for a field that is kept in
     * memory for every packet. A packet without any of these layers does not have the field.
     */
    public static int decodedLayers(FieldKey key) {
        return switch (key) {
            case ETH_TYPE -> Protocol.ETHERNET.bit();
            case ARP_OPCODE -> Protocol.ARP.bit();
            case IP_TTL, IP_PROTO -> Protocol.IPV4.bit();
            case ICMP_TYPE, ICMP_CODE -> Protocol.ICMP.bit();
            case ICMPV6_TYPE, ICMPV6_CODE -> Protocol.ICMPV6.bit();
            case DNS_QRY_NAME, DNS_FLAGS_RCODE, DNS_FLAGS_RESPONSE ->
                    Protocol.DNS.bit() | Protocol.MDNS.bit() | Protocol.LLMNR.bit();
            case HTTP_HOST, HTTP_REQUEST_METHOD, HTTP_REQUEST_URI, HTTP_RESPONSE_CODE ->
                    Protocol.HTTP.bit() | Protocol.SSDP.bit();
            case TLS_HANDSHAKE_TYPE, TLS_SERVER_NAME -> Protocol.TLS.bit();
            default -> 0;
        };
    }

    /**
     * The display filter for traffic from or to an address.
     *
     * @throws IllegalArgumentException when the text is not an IPv4, IPv6 or MAC address
     */
    public static String hostFilter(String address) {
        String text = address == null ? "" : address.trim();
        int zone = text.indexOf('%');
        if (zone > 0 && text.indexOf(':') >= 0) {
            text = text.substring(0, zone);
        }
        if (text.startsWith("[") && text.endsWith("]")) {
            text = text.substring(1, text.length() - 1);
        }
        Address parsed = Address.parse(text)
                .orElseThrow(() -> new IllegalArgumentException("Not an IPv4, IPv6 or MAC address: " + address));
        FieldKey key = switch (parsed.kind()) {
            case IPV4 -> FieldKey.IP_ADDR;
            case IPV6 -> FieldKey.IPV6_ADDR;
            case MAC -> FieldKey.ETH_ADDR;
            case NONE -> throw new IllegalArgumentException("Not an address: " + address);
        };
        return key.equalTo(parsed);
    }

    static AddressKind addressKind(FieldKey key) {
        return switch (key.type()) {
            case IPV4 -> AddressKind.IPV4;
            case IPV6 -> AddressKind.IPV6;
            case MAC -> AddressKind.MAC;
            default -> AddressKind.NONE;
        };
    }
}
