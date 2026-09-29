package com.terrascope.data;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.TypeAdapter;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonWriter;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Optional;

/**
 * Turns model records into JSON and back, for stored results and for the data export. Instants
 * and durations are ISO-8601 text; absent values are left out. Thread-safe.
 */
public final class RecordJson {

    private static final System.Logger LOG = System.getLogger(RecordJson.class.getName());

    private final Gson gson = new GsonBuilder()
            .registerTypeAdapter(Instant.class, new InstantText().nullSafe())
            .registerTypeAdapter(Duration.class, new DurationText().nullSafe())
            .disableHtmlEscaping()
            .create();

    public String write(Object record) {
        return gson.toJson(record);
    }

    /** Writes {@code record} as the next value of {@code out}, in the writer's own formatting. */
    public void write(Object record, JsonWriter out) {
        gson.toJson(record, record.getClass(), out);
    }

    /**
     * Writes stored JSON as the next value of {@code out}, in the writer's own formatting; null
     * when the text is not JSON any more.
     */
    public void copy(String json, JsonWriter out) throws IOException {
        JsonElement stored;
        try {
            stored = JsonParser.parseString(json);
        } catch (JsonParseException damaged) {
            LOG.log(System.Logger.Level.WARNING, "Stored JSON cannot be read", damaged);
            stored = JsonNull.INSTANCE;
        }
        gson.toJson(stored, out);
    }

    /**
     * Reads what {@link #write(Object)} wrote. Empty, with a warning in the log, when the text
     * cannot be read as {@code type} any more, so that one damaged row does not take a whole
     * list with it.
     */
    public <T> Optional<T> read(String json, Class<T> type) {
        try {
            return Optional.ofNullable(gson.fromJson(json, type));
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "A stored " + type.getSimpleName() + " cannot be read", e);
            return Optional.empty();
        }
    }

    private static final class InstantText extends TypeAdapter<Instant> {
        @Override
        public void write(JsonWriter out, Instant value) throws IOException {
            out.value(value.toString());
        }

        @Override
        public Instant read(JsonReader in) throws IOException {
            String text = in.nextString();
            try {
                return Instant.parse(text);
            } catch (DateTimeParseException e) {
                throw new JsonParseException("Not an instant: " + text, e);
            }
        }
    }

    private static final class DurationText extends TypeAdapter<Duration> {
        @Override
        public void write(JsonWriter out, Duration value) throws IOException {
            out.value(value.toString());
        }

        @Override
        public Duration read(JsonReader in) throws IOException {
            String text = in.nextString();
            try {
                return Duration.parse(text);
            } catch (DateTimeParseException e) {
                throw new JsonParseException("Not a duration: " + text, e);
            }
        }
    }
}
