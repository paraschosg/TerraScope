package com.terrascope.capture.dissect;

import com.terrascope.capture.dissect.HttpHead.Header;
import com.terrascope.model.capture.PacketLayer;
import com.terrascope.model.capture.PacketNote;

import java.util.Optional;

/**
 * HTTP/1.x requests and responses, recognised by their start line on any TCP port, and SSDP,
 * which sends the same text over UDP port 1900. The layer covers the head and the part of the
 * body that travels in the same packet.
 */
final class Http {

    static final int SSDP_PORT = 1900;
    private static final int FIRST_ERROR_STATUS = 400;

    private Http() {
    }

    /**
     * Records the payload as a message of {@code protocol} (HTTP or SSDP).
     *
     * @return false when the payload does not start with a request or status line
     */
    static boolean scan(Frame frame, Protocol protocol, int offset, int end) {
        Optional<HttpHead> parsed = HttpHead.parse(frame.bytes, offset, end);
        if (parsed.isEmpty()) {
            return false;
        }
        HttpHead head = parsed.get();
        LayerState state = LayerState.COMPLETE;
        if (!head.complete()) {
            if (frame.tcp()) {
                state = LayerState.CONTINUES;
            } else if (frame.truncated()) {
                state = LayerState.CUT;
            }
        }
        frame.layer(protocol, offset, end - offset, state);
        if (head.status() >= FIRST_ERROR_STATUS) {
            frame.note(PacketNote.HTTP_ERROR);
        }
        if (frame.fields != null) {
            if (head.request()) {
                frame.fields.text(FieldKey.HTTP_REQUEST_METHOD, head.method());
                frame.fields.text(FieldKey.HTTP_REQUEST_URI, head.target());
                head.header("Host").ifPresent(host -> frame.fields.text(FieldKey.HTTP_HOST, host));
            } else {
                frame.fields.number(FieldKey.HTTP_RESPONSE_CODE, head.status());
            }
        }
        return true;
    }

    static PacketLayer describe(Frame frame, int layer) {
        Octets bytes = frame.bytes;
        int offset = frame.layerOffset(layer);
        int end = offset + frame.layerLength(layer);
        FieldList fields = new FieldList(bytes);
        Optional<HttpHead> parsed = HttpHead.parse(bytes, offset, end);
        if (parsed.isEmpty()) {
            fields.add("Data", Layers.bytes(end - offset), offset, end - offset);
            return Layers.of(frame, layer, "", fields);
        }
        HttpHead head = parsed.get();
        fields.group(head.request() ? "Request line" : "Status line", head.startLine(), offset,
                head.startLineLength(), startLineFields(bytes, head));
        for (Header header : head.headers()) {
            if (head.request() && header.name().equalsIgnoreCase("Host")) {
                fields.text(header.name(), header.value(), header.offset(), header.length(), FieldKey.HTTP_HOST,
                        header.value());
            } else {
                fields.add(header.name(), header.value(), header.offset(), header.length());
            }
        }
        if (head.complete()) {
            fields.add("End of headers", "", head.bodyOffset() - emptyLineLength(bytes, head.bodyOffset()),
                    emptyLineLength(bytes, head.bodyOffset()));
            fields.add("Body", Layers.bytes(end - head.bodyOffset()), head.bodyOffset(), end - head.bodyOffset());
        } else {
            fields.add("Partial header line", Layers.bytes(end - head.parsedEnd()), head.parsedEnd(),
                    end - head.parsedEnd());
        }
        return Layers.of(frame, layer, head.startLine(), fields);
    }

    private static int emptyLineLength(Octets bytes, int bodyOffset) {
        return bytes.u8(bodyOffset - 2) == '\r' ? 2 : 1;
    }

    private static FieldList startLineFields(Octets bytes, HttpHead head) {
        FieldList fields = new FieldList(bytes);
        int offset = head.offset();
        if (head.request()) {
            int target = offset + head.method().length() + 1;
            fields.text("Method", head.method(), offset, head.method().length(), FieldKey.HTTP_REQUEST_METHOD,
                    head.method());
            fields.text("Target", head.target(), target, head.target().length(), FieldKey.HTTP_REQUEST_URI,
                    head.target());
            fields.add("Version", head.version(), target + head.target().length() + 1, head.version().length());
        } else {
            fields.add("Version", head.version(), offset, head.version().length());
            fields.number("Status code", Integer.toString(head.status()), offset + 9, 3,
                    FieldKey.HTTP_RESPONSE_CODE, head.status());
            fields.add("Reason", head.reason(), offset + 13, head.reason().length());
        }
        return fields;
    }

    static String info(Frame frame, int layer) {
        int offset = frame.layerOffset(layer);
        Optional<HttpHead> parsed = HttpHead.parse(frame.bytes, offset, offset + frame.layerLength(layer));
        if (parsed.isEmpty()) {
            return frame.layerProtocol(layer).shortName();
        }
        HttpHead head = parsed.get();
        String mediaType = head.mediaType();
        return mediaType.isEmpty() ? head.startLine() : head.startLine() + " (" + mediaType + ")";
    }
}
