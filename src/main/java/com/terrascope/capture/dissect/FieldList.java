package com.terrascope.capture.dissect;

import com.terrascope.model.capture.PacketField;

import java.util.ArrayList;
import java.util.List;

/**
 * Collects the fields of one layer. A field whose bytes were not captured is left out, so a
 * decoder can list the fields of a header in order without checking each one; together with the
 * total reads of {@link Octets} that makes a truncated header safe to describe.
 */
final class FieldList {

    private final Octets bytes;
    private final List<PacketField> fields = new ArrayList<>();

    FieldList(Octets bytes) {
        this.bytes = bytes;
    }

    Octets bytes() {
        return bytes;
    }

    /** A field that cannot be filtered on. */
    void add(String name, String value, int offset, int length) {
        if (length > 0 && bytes.has(offset, length)) {
            fields.add(PacketField.of(name, value, offset, length));
        }
    }

    /** A numeric or flag field; the filter expression selects {@code number}. */
    void number(String name, String value, int offset, int length, FieldKey key, long number) {
        if (length > 0 && bytes.has(offset, length)) {
            fields.add(PacketField.of(name, value, offset, length, key.fieldName(), key.equalTo(number)));
        }
    }

    void address(String name, Address value, int offset, int length, FieldKey key) {
        if (length > 0 && bytes.has(offset, length)) {
            fields.add(PacketField.of(name, value.text(), offset, length, key.fieldName(), key.equalTo(value)));
        }
    }

    /** A text field; {@code value} is shown and {@code text} is what the filter compares. */
    void text(String name, String value, int offset, int length, FieldKey key, String text) {
        if (length > 0 && bytes.has(offset, length)) {
            fields.add(PacketField.of(name, value, offset, length, key.fieldName(), key.equalTo(text)));
        }
    }

    /** A value worked out by the dissector that has no bytes of its own, shown in brackets. */
    void derived(String name, String value) {
        fields.add(PacketField.of("[" + name + "]", value, -1, 0));
    }

    /** A derived value that can be filtered on. */
    void derived(String name, String value, FieldKey key, long number) {
        fields.add(PacketField.of("[" + name + "]", value, -1, 0, key.fieldName(), key.equalTo(number)));
    }

    /** A field with parts; covers the bytes that were captured, left out when there are none. */
    void group(String name, String value, int offset, int length, FieldList children) {
        int present = bytes.available(offset, length);
        if (present > 0) {
            fields.add(new PacketField(name, value, offset, present, null, null, children.list()));
        }
    }

    boolean isEmpty() {
        return fields.isEmpty();
    }

    List<PacketField> list() {
        return List.copyOf(fields);
    }
}
