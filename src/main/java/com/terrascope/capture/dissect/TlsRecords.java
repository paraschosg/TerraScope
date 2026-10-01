package com.terrascope.capture.dissect;

import java.util.ArrayList;
import java.util.List;

/**
 * The TLS records that start in one TCP segment and the handshake messages that can be read in
 * them. Nothing is decrypted and nothing is reassembled across segments: a message that goes on
 * in a later segment is read as far as this segment has it.
 */
final class TlsRecords {

    static final int CHANGE_CIPHER_SPEC = 20;
    static final int ALERT = 21;
    static final int HANDSHAKE = 22;
    static final int APPLICATION_DATA = 23;
    static final int CLIENT_HELLO = 1;
    static final int SERVER_HELLO = 2;
    static final int RECORD_HEADER = 5;
    static final int HANDSHAKE_HEADER = 4;

    private static final int LARGEST_RECORD = 16384 + 2048;
    private static final int LARGEST_SPANNING_MESSAGE = 65536;
    private static final int EXTENSION_SERVER_NAME = 0;
    private static final int EXTENSION_PROTOCOLS = 16;
    private static final int EXTENSION_SUPPORTED_VERSIONS = 43;
    private static final int MAX_RECORDS = 64;
    private static final int MAX_EXTENSIONS = 64;
    private static final long RETRY_RANDOM_START = 0xcf21ad74e59a6111L;

    /**
     * One record.
     *
     * @param length   bytes of content the record header announces
     * @param present  bytes of content that are in this segment
     * @param messages the handshake messages read in it; empty for other content and when the
     *                 content is encrypted
     */
    record Record(int offset, int type, int version, int length, int present, List<Message> messages) {

        boolean whole() {
            return present == length;
        }

        int end() {
            return offset + RECORD_HEADER + present;
        }
    }

    /**
     * One handshake message.
     *
     * @param length  bytes of the body the message header announces
     * @param present bytes of the body that are in this segment
     * @param hello   what was read of a Client Hello or Server Hello; null for other messages
     */
    record Message(int offset, int type, int length, int present, Hello hello) {
    }

    /** An extension of a hello message. */
    record Extension(int offset, int length, int type) {
    }

    /**
     * The readable part of a Client Hello or Server Hello.
     *
     * @param version            the version field, which TLS 1.3 freezes at 1.2
     * @param sessionIdLength    -1 when the segment ends before it
     * @param cipherSuitesOffset start of the list of a Client Hello or of the chosen suite of a
     *                           Server Hello; -1 when the segment ends before it
     * @param cipherSuitesLength bytes of the list; 2 for a Server Hello
     * @param serverName         the name in the server name extension; null when there is none
     * @param serverNameOffset   first byte of that name; -1 when there is none
     * @param supportedVersions  versions offered by the client, or the one the server chose
     * @param protocols          application protocols offered or chosen (ALPN)
     * @param retry              a Server Hello that asks the client to try again
     */
    record Hello(int version, int sessionIdLength, int cipherSuitesOffset, int cipherSuitesLength,
                 List<Extension> extensions, String serverName, int serverNameOffset,
                 List<Integer> supportedVersions, List<String> protocols, boolean retry) {

        /** The highest version offered or the version chosen, taking the extension into account. */
        int effectiveVersion() {
            int best = version;
            for (int candidate : supportedVersions) {
                if (!grease(candidate) && candidate > best) {
                    best = candidate;
                }
            }
            return best;
        }
    }

    private final Octets bytes;
    private final List<Record> records = new ArrayList<>();
    private int end;

    private TlsRecords(Octets bytes) {
        this.bytes = bytes;
    }

    /** True when a TLS record header starts at {@code offset}. */
    static boolean startsAt(Octets bytes, int offset, int end) {
        if (end - offset < RECORD_HEADER) {
            return false;
        }
        int type = bytes.u8(offset);
        int length = bytes.u16(offset + 3);
        return type >= CHANGE_CIPHER_SPEC && type <= APPLICATION_DATA
                && bytes.u8(offset + 1) == 3 && bytes.u8(offset + 2) <= 4
                && length > 0 && length <= LARGEST_RECORD;
    }

    /** Reads the records that start in {@code [offset, end)}; none when the bytes are not TLS. */
    static TlsRecords parse(Octets bytes, int offset, int end) {
        TlsRecords result = new TlsRecords(bytes);
        result.read(offset, Math.min(end, bytes.limit()));
        return result;
    }

    private void read(int offset, int limit) {
        int cursor = offset;
        boolean encrypted = false;
        end = offset;
        while (records.size() < MAX_RECORDS && startsAt(bytes, cursor, limit)) {
            int type = bytes.u8(cursor);
            int length = bytes.u16(cursor + 3);
            int content = cursor + RECORD_HEADER;
            int present = Math.min(length, limit - content);
            List<Message> messages = type == HANDSHAKE && !encrypted
                    ? readMessages(content, length, present)
                    : List.of();
            records.add(new Record(cursor, type, bytes.u16(cursor + 1), length, present, messages));
            encrypted |= type == CHANGE_CIPHER_SPEC;
            cursor = content + present;
            end = cursor;
        }
    }

    private List<Message> readMessages(int content, int length, int present) {
        List<Message> messages = new ArrayList<>();
        int cursor = content;
        int contentEnd = content + present;
        while (contentEnd - cursor >= HANDSHAKE_HEADER) {
            int type = bytes.u8(cursor);
            int bodyLength = bytes.u24(cursor + 1);
            int body = cursor + HANDSHAKE_HEADER;
            boolean fits = bodyLength <= content + length - body;
            boolean spans = messages.isEmpty() && bodyLength <= LARGEST_SPANNING_MESSAGE
                    && (type == CLIENT_HELLO || type == SERVER_HELLO || type == 11);
            if (!knownMessage(type) || !fits && !spans) {
                return messages.isEmpty() ? List.of() : messages;
            }
            int bodyPresent = Math.min(bodyLength, contentEnd - body);
            Hello hello = type == CLIENT_HELLO || type == SERVER_HELLO
                    ? readHello(type, body, body + bodyPresent)
                    : null;
            messages.add(new Message(cursor, type, bodyLength, bodyPresent, hello));
            cursor = body + bodyPresent;
        }
        return messages;
    }

    private Hello readHello(int type, int body, int limit) {
        Octets view = bytes.upTo(limit);
        int version = view.u16(body);
        boolean retry = type == SERVER_HELLO && view.i64(body + 2) == RETRY_RANDOM_START;
        List<Extension> extensions = new ArrayList<>();
        List<Integer> versions = new ArrayList<>();
        List<String> protocols = new ArrayList<>();
        int sessionId = body + 34;
        if (!view.has(sessionId, 1)) {
            return new Hello(version, -1, -1, 0, extensions, null, -1, versions, protocols, retry);
        }
        int sessionIdLength = view.u8(sessionId);
        int suites = sessionId + 1 + sessionIdLength;
        int suitesLength;
        int extensionsStart;
        if (type == CLIENT_HELLO) {
            if (!view.has(suites, 2)) {
                return new Hello(version, sessionIdLength, -1, 0, extensions, null, -1, versions, protocols, retry);
            }
            suitesLength = view.u16(suites);
            suites += 2;
            int compressionMethods = suites + suitesLength;
            extensionsStart = compressionMethods + 1 + view.u8(compressionMethods);
        } else {
            suitesLength = 2;
            extensionsStart = suites + 3;
        }
        if (!view.has(suites, suitesLength)) {
            return new Hello(version, sessionIdLength, -1, 0, extensions, null, -1, versions, protocols, retry);
        }
        String serverName = null;
        int serverNameOffset = -1;
        if (view.has(extensionsStart, 2)) {
            int cursor = extensionsStart + 2;
            int extensionsEnd = Math.min(limit, cursor + view.u16(extensionsStart));
            while (extensionsEnd - cursor >= 4 && extensions.size() < MAX_EXTENSIONS) {
                int extensionType = view.u16(cursor);
                int extensionLength = view.u16(cursor + 2);
                int data = cursor + 4;
                int dataEnd = Math.min(extensionsEnd, data + extensionLength);
                extensions.add(new Extension(cursor, dataEnd - cursor, extensionType));
                if (extensionType == EXTENSION_SERVER_NAME && view.u8(data + 2) == 0) {
                    int nameLength = Math.min(view.u16(data + 3), dataEnd - data - 5);
                    if (nameLength > 0) {
                        serverName = view.ascii(data + 5, nameLength);
                        serverNameOffset = data + 5;
                    }
                } else if (extensionType == EXTENSION_SUPPORTED_VERSIONS) {
                    readVersions(view, type, data, dataEnd, versions);
                } else if (extensionType == EXTENSION_PROTOCOLS) {
                    readProtocols(view, data, dataEnd, protocols);
                }
                cursor = dataEnd;
            }
        }
        return new Hello(version, sessionIdLength, suites, suitesLength, extensions, serverName, serverNameOffset,
                versions, protocols, retry);
    }

    private static void readVersions(Octets view, int type, int data, int dataEnd, List<Integer> versions) {
        if (type == SERVER_HELLO) {
            if (dataEnd - data >= 2) {
                versions.add(view.u16(data));
            }
            return;
        }
        int listEnd = Math.min(dataEnd, data + 1 + view.u8(data));
        for (int cursor = data + 1; listEnd - cursor >= 2; cursor += 2) {
            versions.add(view.u16(cursor));
        }
    }

    private static void readProtocols(Octets view, int data, int dataEnd, List<String> protocols) {
        int cursor = data + 2;
        while (dataEnd - cursor >= 1) {
            int length = Math.min(view.u8(cursor), dataEnd - cursor - 1);
            if (length == 0) {
                return;
            }
            protocols.add(view.ascii(cursor + 1, length));
            cursor += 1 + length;
        }
    }

    private static boolean knownMessage(int type) {
        return switch (type) {
            case 0, CLIENT_HELLO, SERVER_HELLO, 4, 5, 8, 11, 12, 13, 14, 15, 16, 20, 22, 24 -> true;
            default -> false;
        };
    }

    List<Record> records() {
        return records;
    }

    /** Position behind the last record, or the start offset when there is none. */
    int end() {
        return end;
    }

    /** True when the last record goes on in a later segment. */
    boolean continues() {
        return !records.isEmpty() && !records.getLast().whole();
    }

    /** Values that clients sprinkle into lists to keep servers tolerant; they name nothing. */
    static boolean grease(int value) {
        return (value & 0x0f0f) == 0x0a0a && value >>> 8 == (value & 0xff);
    }

    static String versionName(int version) {
        if (grease(version)) {
            return "reserved (GREASE)";
        }
        return switch (version) {
            case 0x0300 -> "SSL 3.0";
            case 0x0301 -> "TLS 1.0";
            case 0x0302 -> "TLS 1.1";
            case 0x0303 -> "TLS 1.2";
            case 0x0304 -> "TLS 1.3";
            default -> Layers.hex16(version);
        };
    }

    static String contentName(int type) {
        return switch (type) {
            case CHANGE_CIPHER_SPEC -> "Change Cipher Spec";
            case ALERT -> "Alert";
            case HANDSHAKE -> "Handshake";
            default -> "Application Data";
        };
    }

    static String messageName(int type, boolean retry) {
        return switch (type) {
            case 0 -> "Hello Request";
            case CLIENT_HELLO -> "Client Hello";
            case SERVER_HELLO -> retry ? "Hello Retry Request" : "Server Hello";
            case 4 -> "New Session Ticket";
            case 5 -> "End of Early Data";
            case 8 -> "Encrypted Extensions";
            case 11 -> "Certificate";
            case 12 -> "Server Key Exchange";
            case 13 -> "Certificate Request";
            case 14 -> "Server Hello Done";
            case 15 -> "Certificate Verify";
            case 16 -> "Client Key Exchange";
            case 20 -> "Finished";
            case 22 -> "Certificate Status";
            default -> "Key Update";
        };
    }

    static String extensionName(int type) {
        if (grease(type)) {
            return "reserved (GREASE)";
        }
        return switch (type) {
            case EXTENSION_SERVER_NAME -> "server_name";
            case 5 -> "status_request";
            case 10 -> "supported_groups";
            case 11 -> "ec_point_formats";
            case 13 -> "signature_algorithms";
            case EXTENSION_PROTOCOLS -> "application_layer_protocol_negotiation";
            case 18 -> "signed_certificate_timestamp";
            case 21 -> "padding";
            case 23 -> "extended_master_secret";
            case 27 -> "compress_certificate";
            case 35 -> "session_ticket";
            case 41 -> "pre_shared_key";
            case 42 -> "early_data";
            case EXTENSION_SUPPORTED_VERSIONS -> "supported_versions";
            case 44 -> "cookie";
            case 45 -> "psk_key_exchange_modes";
            case 51 -> "key_share";
            case 17513 -> "application_settings";
            case 65037 -> "encrypted_client_hello";
            case 65281 -> "renegotiation_info";
            default -> "extension " + type;
        };
    }

    static String cipherSuiteName(int suite) {
        if (grease(suite)) {
            return "reserved (GREASE)";
        }
        return switch (suite) {
            case 0x1301 -> "TLS_AES_128_GCM_SHA256";
            case 0x1302 -> "TLS_AES_256_GCM_SHA384";
            case 0x1303 -> "TLS_CHACHA20_POLY1305_SHA256";
            case 0x002f -> "TLS_RSA_WITH_AES_128_CBC_SHA";
            case 0x0035 -> "TLS_RSA_WITH_AES_256_CBC_SHA";
            case 0x009c -> "TLS_RSA_WITH_AES_128_GCM_SHA256";
            case 0x009d -> "TLS_RSA_WITH_AES_256_GCM_SHA384";
            case 0x00ff -> "TLS_EMPTY_RENEGOTIATION_INFO_SCSV";
            case 0xc009 -> "TLS_ECDHE_ECDSA_WITH_AES_128_CBC_SHA";
            case 0xc00a -> "TLS_ECDHE_ECDSA_WITH_AES_256_CBC_SHA";
            case 0xc013 -> "TLS_ECDHE_RSA_WITH_AES_128_CBC_SHA";
            case 0xc014 -> "TLS_ECDHE_RSA_WITH_AES_256_CBC_SHA";
            case 0xc02b -> "TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256";
            case 0xc02c -> "TLS_ECDHE_ECDSA_WITH_AES_256_GCM_SHA384";
            case 0xc02f -> "TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256";
            case 0xc030 -> "TLS_ECDHE_RSA_WITH_AES_256_GCM_SHA384";
            case 0xcca8 -> "TLS_ECDHE_RSA_WITH_CHACHA20_POLY1305_SHA256";
            case 0xcca9 -> "TLS_ECDHE_ECDSA_WITH_CHACHA20_POLY1305_SHA256";
            default -> Layers.hex16(suite);
        };
    }

    static String alertName(int description) {
        return switch (description) {
            case 0 -> "Close Notify";
            case 10 -> "Unexpected Message";
            case 20 -> "Bad Record MAC";
            case 40 -> "Handshake Failure";
            case 42 -> "Bad Certificate";
            case 43 -> "Unsupported Certificate";
            case 44 -> "Certificate Revoked";
            case 45 -> "Certificate Expired";
            case 46 -> "Certificate Unknown";
            case 47 -> "Illegal Parameter";
            case 48 -> "Unknown CA";
            case 49 -> "Access Denied";
            case 50 -> "Decode Error";
            case 51 -> "Decrypt Error";
            case 70 -> "Protocol Version";
            case 71 -> "Insufficient Security";
            case 80 -> "Internal Error";
            case 86 -> "Inappropriate Fallback";
            case 90 -> "User Canceled";
            case 109 -> "Missing Extension";
            case 110 -> "Unsupported Extension";
            case 112 -> "Unrecognized Name";
            case 116 -> "Certificate Required";
            case 120 -> "No Application Protocol";
            default -> "Alert " + description;
        };
    }
}
