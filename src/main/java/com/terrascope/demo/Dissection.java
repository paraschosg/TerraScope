package com.terrascope.demo;

import com.terrascope.model.capture.PacketLayer;
import com.terrascope.model.capture.ProtocolKind;

import java.util.ArrayList;
import java.util.List;

/**
 * What one packet says: the facts lists, filters and statistics need, and, when asked for, the
 * layers with every field. Filled by {@link PacketDissector}; read-only afterwards.
 */
final class Dissection {

    /** Filter names of the protocols found, outermost first: "eth", "ip", "tcp", "tls". */
    final List<String> protocols = new ArrayList<>(6);
    /** Display names of the same protocols, for the protocol hierarchy. */
    final List<String> protocolTitles = new ArrayList<>(6);
    /** Empty unless the dissection was asked for the details. */
    final List<PacketLayer> layers = new ArrayList<>(6);

    int capturedLength;
    int originalLength;
    ProtocolKind kind = ProtocolKind.OTHER;
    boolean malformed;

    // Link
    String ethernetSource;
    String ethernetDestination;
    int etherType = -1;

    // Address resolution
    int arpOperation = -1;
    String arpSenderAddress;
    String arpSenderMac;
    String arpTargetAddress;

    // Network
    int ipVersion;
    String networkSource;
    String networkDestination;
    int ipProtocol = -1;
    int timeToLive = -1;
    int ipIdentification = -1;

    // Control
    int icmpType = -1;
    int icmpCode = -1;
    int icmpIdentifier = -1;
    int icmpSequence = -1;
    String icmpTarget;

    // Transport
    int sourcePort = -1;
    int destinationPort = -1;
    boolean tcp;
    boolean udp;
    long sequence;
    long acknowledgement;
    int tcpFlags;
    int window;
    int maximumSegmentSize = -1;
    int windowScale = -1;
    boolean selectiveAcknowledgementPermitted;
    long[] selectiveAcknowledgement;
    /** Payload bytes of the segment or datagram as sent, even when the capture cut them short. */
    int transportLength;
    /** Where the payload starts in the captured bytes; -1 when there is none. */
    int payloadOffset = -1;
    /** Payload bytes present in the captured bytes. */
    int payloadCaptured;

    // Names
    int dnsId = -1;
    boolean dnsResponse;
    int dnsResponseCode = -1;
    int dnsQuestionType = -1;
    String dnsQuestionName;
    final List<String> dnsQuestions = new ArrayList<>(2);
    final List<String> dnsAnswers = new ArrayList<>(2);

    // Configuration and time
    int dhcpMessageType = -1;
    long dhcpTransaction = -1;
    int ntpMode = -1;
    int ntpVersion = -1;

    // Web
    String httpMethod;
    String httpUri;
    String httpHost;
    String httpVersion;
    int httpStatus = -1;
    String httpReason;
    String httpContentType;
    String httpServer;
    String httpUserAgent;

    // Secure
    final List<String> tlsRecords = new ArrayList<>(3);
    int tlsContentType = -1;
    int tlsHandshakeType = -1;
    String tlsServerName;
    String tlsVersion;
    final List<String> quicPackets = new ArrayList<>(2);
    String quicDestinationId;
    String quicSourceId;
    int quicSourceIdLength = -1;
    boolean quicLongHeader;
    String sshMessage;
    String sshProtocol;

    /** The address the packet list shows as source: the network address, else the hardware address. */
    String source() {
        if (networkSource != null) {
            return networkSource;
        }
        return ethernetSource == null ? "" : ethernetSource;
    }

    String destination() {
        if (networkDestination != null) {
            return networkDestination;
        }
        return ethernetDestination == null ? "" : ethernetDestination;
    }

    boolean has(String protocol) {
        return protocols.contains(protocol);
    }

    boolean flag(int mask) {
        return tcp && (tcpFlags & mask) != 0;
    }
}
