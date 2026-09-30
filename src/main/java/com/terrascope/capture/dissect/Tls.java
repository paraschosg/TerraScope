package com.terrascope.capture.dissect;

import com.terrascope.capture.dissect.TlsRecords.Extension;
import com.terrascope.capture.dissect.TlsRecords.Hello;
import com.terrascope.capture.dissect.TlsRecords.Message;
import com.terrascope.capture.dissect.TlsRecords.Record;
import com.terrascope.model.capture.PacketLayer;

import java.util.ArrayList;
import java.util.List;
import java.util.StringJoiner;

/**
 * Transport Layer Security: the record layer and the unencrypted handshake messages, with the
 * server name, the versions and the cipher suites of the hello messages.
 */
final class Tls {

    private static final int ITEMS_IN_INFO = 6;
    private static final int SUITES_LISTED = 64;

    private Tls() {
    }

    /**
     * Records the TLS records that start at {@code offset}.
     *
     * @return false when the payload does not start with a TLS record
     */
    static boolean scan(Frame frame, int offset, int end) {
        if (!TlsRecords.startsAt(frame.bytes, offset, end)) {
            return false;
        }
        TlsRecords records = TlsRecords.parse(frame.bytes, offset, end);
        frame.layer(Protocol.TLS, offset, records.end() - offset,
                records.continues() ? LayerState.CONTINUES : LayerState.COMPLETE);
        if (frame.fields != null) {
            for (Record record : records.records()) {
                for (Message message : record.messages()) {
                    frame.fields.number(FieldKey.TLS_HANDSHAKE_TYPE, message.type());
                    if (message.hello() != null && message.hello().serverName() != null) {
                        frame.fields.text(FieldKey.TLS_SERVER_NAME, message.hello().serverName());
                    }
                }
            }
        }
        return true;
    }

    private static TlsRecords records(Frame frame, int layer) {
        int offset = frame.layerOffset(layer);
        return TlsRecords.parse(frame.bytes, offset, offset + frame.layerLength(layer));
    }

    static PacketLayer describe(Frame frame, int layer) {
        Octets bytes = frame.bytes;
        FieldList fields = new FieldList(bytes);
        TlsRecords records = records(frame, layer);
        for (Record record : records.records()) {
            FieldList parts = new FieldList(bytes);
            int offset = record.offset();
            int content = offset + TlsRecords.RECORD_HEADER;
            parts.add("Content type", TlsRecords.contentName(record.type()) + " (" + record.type() + ")", offset, 1);
            parts.add("Version", TlsRecords.versionName(record.version()), offset + 1, 2);
            parts.add("Length", Integer.toString(record.length()), offset + 3, 2);
            if (!record.messages().isEmpty()) {
                for (Message message : record.messages()) {
                    describeMessage(parts, message);
                }
            } else if (record.type() == TlsRecords.ALERT && record.length() == 2 && record.whole()) {
                parts.add("Level", bytes.u8(content) == 2 ? "Fatal (2)" : "Warning (" + bytes.u8(content) + ")",
                        content, 1);
                parts.add("Description", TlsRecords.alertName(bytes.u8(content + 1)) + " ("
                        + bytes.u8(content + 1) + ")", content + 1, 1);
            } else if (record.type() == TlsRecords.CHANGE_CIPHER_SPEC) {
                parts.add("Change cipher spec message", "", content, record.present());
            } else {
                parts.add(encryptedName(record), Layers.bytes(record.present()), content, record.present());
            }
            if (!record.whole()) {
                parts.derived("Continues", (record.length() - record.present()) + " more bytes in later segments");
            }
            fields.group("Record", String.join(", ", names(bytes, record)), offset,
                    TlsRecords.RECORD_HEADER + record.present(), parts);
        }
        return Layers.of(frame, layer, info(bytes, records), fields);
    }

    private static String encryptedName(Record record) {
        return switch (record.type()) {
            case TlsRecords.HANDSHAKE -> "Encrypted handshake message";
            case TlsRecords.ALERT -> "Encrypted alert";
            default -> "Encrypted application data";
        };
    }

    private static void describeMessage(FieldList fields, Message message) {
        int offset = message.offset();
        int body = offset + TlsRecords.HANDSHAKE_HEADER;
        FieldList parts = new FieldList(fields.bytes().upTo(body + message.present()));
        Hello hello = message.hello();
        String name = TlsRecords.messageName(message.type(), hello != null && hello.retry());
        parts.number("Handshake type", name + " (" + message.type() + ")", offset, 1, FieldKey.TLS_HANDSHAKE_TYPE,
                message.type());
        parts.add("Length", Integer.toString(message.length()), offset + 1, 3);
        if (hello == null) {
            parts.add("Content", Layers.bytes(message.present()), body, message.present());
        } else {
            describeHello(parts, message, hello);
        }
        fields.group("Handshake message", name, offset, TlsRecords.HANDSHAKE_HEADER + message.present(), parts);
    }

    /** Adds the fields of a hello message; {@code fields} reads no further than the message is present. */
    private static void describeHello(FieldList fields, Message message, Hello hello) {
        Octets bytes = fields.bytes();
        int body = message.offset() + TlsRecords.HANDSHAKE_HEADER;
        fields.add("Version", TlsRecords.versionName(hello.version()), body, 2);
        fields.add("Random", bytes.hex(body + 2, 32), body + 2, 32);
        if (hello.sessionIdLength() >= 0) {
            fields.add("Session ID length", Integer.toString(hello.sessionIdLength()), body + 34, 1);
            fields.add("Session ID", bytes.hex(body + 35, hello.sessionIdLength()), body + 35,
                    hello.sessionIdLength());
        }
        if (hello.cipherSuitesOffset() >= 0) {
            describeSuites(fields, message, hello);
        }
        for (Extension extension : hello.extensions()) {
            describeExtension(fields, extension, hello);
        }
        if (!hello.supportedVersions().isEmpty()) {
            fields.derived(message.type() == TlsRecords.CLIENT_HELLO ? "Highest version offered" : "Version chosen",
                    TlsRecords.versionName(hello.effectiveVersion()));
        }
    }

    private static void describeSuites(FieldList fields, Message message, Hello hello) {
        Octets bytes = fields.bytes();
        int offset = hello.cipherSuitesOffset();
        if (message.type() == TlsRecords.SERVER_HELLO) {
            fields.add("Cipher suite", TlsRecords.cipherSuiteName(bytes.u16(offset)), offset, 2);
            fields.add("Compression method", Integer.toString(bytes.u8(offset + 2)), offset + 2, 1);
            return;
        }
        FieldList suites = new FieldList(bytes);
        int count = hello.cipherSuitesLength() / 2;
        for (int i = 0; i < Math.min(count, SUITES_LISTED); i++) {
            suites.add("Cipher suite", TlsRecords.cipherSuiteName(bytes.u16(offset + 2 * i)), offset + 2 * i, 2);
        }
        fields.group("Cipher suites", count + (count == 1 ? " suite" : " suites"), offset,
                hello.cipherSuitesLength(), suites);
    }

    private static void describeExtension(FieldList fields, Extension extension, Hello hello) {
        String name = TlsRecords.extensionName(extension.type());
        String title = "Extension: " + name;
        if (extension.type() == 0 && hello.serverName() != null
                && hello.serverNameOffset() > extension.offset()
                && hello.serverNameOffset() < extension.offset() + extension.length()) {
            FieldList parts = new FieldList(fields.bytes());
            parts.text("Server name", hello.serverName(), hello.serverNameOffset(), hello.serverName().length(),
                    FieldKey.TLS_SERVER_NAME, hello.serverName());
            fields.group(title, hello.serverName(), extension.offset(), extension.length(), parts);
        } else if (extension.type() == 43) {
            StringJoiner versions = new StringJoiner(", ");
            hello.supportedVersions().forEach(version -> versions.add(TlsRecords.versionName(version)));
            fields.add(title, versions.toString(), extension.offset(), extension.length());
        } else if (extension.type() == 16) {
            fields.add(title, String.join(", ", hello.protocols()), extension.offset(), extension.length());
        } else {
            fields.add(title, Layers.bytes(Math.max(0, extension.length() - 4)), extension.offset(),
                    extension.length());
        }
    }

    /** What the record carries, in the words of the packet list. */
    private static List<String> names(Octets bytes, Record record) {
        List<String> names = new ArrayList<>();
        int content = record.offset() + TlsRecords.RECORD_HEADER;
        switch (record.type()) {
            case TlsRecords.CHANGE_CIPHER_SPEC -> names.add("Change Cipher Spec");
            case TlsRecords.ALERT -> names.add(record.length() == 2 && record.whole()
                    ? "Alert (Level: " + (bytes.u8(content) == 2 ? "Fatal" : "Warning") + ", Description: "
                            + TlsRecords.alertName(bytes.u8(content + 1)) + ")"
                    : "Encrypted Alert");
            case TlsRecords.HANDSHAKE -> {
                if (record.messages().isEmpty()) {
                    names.add("Encrypted Handshake Message");
                }
                for (Message message : record.messages()) {
                    Hello hello = message.hello();
                    String name = TlsRecords.messageName(message.type(), hello != null && hello.retry());
                    if (hello != null && hello.serverName() != null) {
                        name += " (SNI=" + hello.serverName() + ")";
                    }
                    names.add(name);
                }
            }
            default -> names.add("Application Data");
        }
        return names;
    }

    private static String info(Octets bytes, TlsRecords records) {
        StringJoiner text = new StringJoiner(", ");
        int items = 0;
        for (Record record : records.records()) {
            for (String name : names(bytes, record)) {
                if (items++ == ITEMS_IN_INFO) {
                    return text.add("…").toString();
                }
                text.add(name);
            }
        }
        return text.toString();
    }

    static String info(Frame frame, int layer) {
        return info(frame.bytes, records(frame, layer));
    }
}
