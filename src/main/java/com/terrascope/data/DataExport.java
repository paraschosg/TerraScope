package com.terrascope.data;

import com.google.gson.stream.JsonWriter;
import com.terrascope.model.account.UserAccount;
import com.terrascope.model.account.UserSettings;
import com.terrascope.model.capture.CaptureRecord;
import com.terrascope.model.insights.ActivityEntry;
import com.terrascope.model.inventory.Device;
import com.terrascope.model.inventory.DeviceSighting;

import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * Writes everything that is recorded for one account, and its settings, as one JSON file for a
 * person to read: indented, instants as ISO-8601 text. The password hash and the lock-out state
 * are not part of it.
 *
 * <p>The file is named {@code terrascope-<user name>-<date>-<time>.json}; when that name is
 * taken, a number is added. It appears under its name only when it is complete.
 */
public final class DataExport {

    static final String FORMAT = "TerraScope account export";
    static final int FORMAT_VERSION = 1;

    private static final DateTimeFormatter FILE_TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT);
    private static final int MOST_NAMES_TRIED = 1000;

    private final RecordJson json;
    private final Records records;

    public DataExport(RecordJson json, Records records) {
        this.json = json;
        this.records = records;
    }

    /**
     * @param connection reads one snapshot of the database
     * @param directory  where the file goes; created when it does not exist
     * @param zone       the time zone of the time in the file name
     * @return the file written
     * @throws IOException when the directory or the file cannot be written
     */
    public Path write(Connection connection, UserAccount account, UserSettings settings, Path directory,
                      Instant now, ZoneId zone) throws SQLException, IOException {
        Files.createDirectories(directory);
        String name = "terrascope-" + account.username() + "-" + FILE_TIME.format(now.atZone(zone));
        Path unfinished = Files.createTempFile(directory, name + "-", ".part");
        try {
            try (Writer file = Files.newBufferedWriter(unfinished, StandardCharsets.UTF_8,
                    StandardOpenOption.TRUNCATE_EXISTING);
                 JsonWriter out = new JsonWriter(file)) {
                out.setIndent("  ");
                write(connection, account, settings, now, out);
            }
            return publish(unfinished, directory, name);
        } finally {
            Files.deleteIfExists(unfinished);
        }
    }

    private void write(Connection connection, UserAccount account, UserSettings settings, Instant now,
                       JsonWriter out) throws SQLException, IOException {
        long userId = account.id();
        out.beginObject();
        out.name("format").value(FORMAT);
        out.name("version").value(FORMAT_VERSION);
        out.name("exportedAt").value(now.toString());
        out.name("account");
        json.write(account, out);
        out.name("settings");
        json.write(settings, out);

        out.name("scans").beginArray();
        records.scans().readAll(connection, userId, (scanId, resultJson) -> {
            out.beginObject();
            out.name("id").value(scanId);
            out.name("result");
            json.copy(resultJson, out);
            out.endObject();
        });
        out.endArray();

        out.name("devices").beginArray();
        for (Device device : records.devices().list(connection, userId, "")) {
            out.beginObject();
            out.name("device");
            json.write(device, out);
            out.name("sightings").beginArray();
            for (DeviceSighting sighting
                    : records.devices().sightings(connection, userId, device.id(), Integer.MAX_VALUE)) {
                json.write(sighting, out);
            }
            out.endArray();
            out.endObject();
        }
        out.endArray();

        out.name("captures").beginArray();
        for (CaptureRecord capture : records.captures().list(connection, userId, Integer.MAX_VALUE, 0)) {
            json.write(capture, out);
        }
        out.endArray();

        out.name("wifiSurveys").beginArray();
        for (WifiStore.Stored survey : records.wifi().all(connection, userId)) {
            out.beginObject();
            out.name("takenAt").value(survey.takenAt().toString());
            out.name("adapter").value(survey.adapter());
            out.name("networks").value(survey.networks());
            out.name("radios").beginArray();
            for (WifiStore.Sighting radio : survey.sightings()) {
                out.beginObject();
                out.name("ssid").value(radio.ssid());
                out.name("bssid").value(radio.bssid());
                out.name("signalDbm").value(radio.signalDbm());
                out.name("band").value(radio.band());
                out.name("channel").value(radio.channel());
                out.name("security").value(radio.security());
                out.endObject();
            }
            out.endArray();
            out.endObject();
        }
        out.endArray();

        out.name("webReviews").beginArray();
        for (WebReviewStore.Stored review : records.webReviews().all(connection, userId)) {
            out.beginObject();
            out.name("startedAt").value(review.startedAt().toString());
            out.name("finishedAt").value(review.finishedAt().toString());
            out.name("origins").value(review.origins());
            out.name("mode").value(review.spider() ? "spider" : "proxy");
            out.name("exchanges").value(review.exchanges());
            out.name("findings").beginArray();
            for (WebReviewStore.StoredFinding finding : review.findingList()) {
                out.beginObject();
                out.name("severity").value(finding.severity());
                out.name("confidence").value(finding.confidence());
                out.name("code").value(finding.code());
                out.name("name").value(finding.name());
                out.name("cwe").value(finding.cweId());
                out.name("url").value(finding.url());
                out.name("evidence").value(finding.evidence());
                out.endObject();
            }
            out.endArray();
            out.endObject();
        }
        out.endArray();

        out.name("activity").beginArray();
        for (ActivityEntry entry : records.activity().recent(connection, userId, Integer.MAX_VALUE)) {
            json.write(entry, out);
        }
        out.endArray();

        out.name("toolUsage").beginArray();
        for (UsageStore.Shown shown : records.usage().all(connection, userId)) {
            json.write(shown, out);
        }
        out.endArray();

        out.name("terminalSessions").beginArray();
        for (TerminalStore.Session session : records.terminals().openedSince(connection, userId, Instant.MIN)) {
            json.write(session, out);
        }
        out.endArray();

        out.name("terminalCommands").beginArray();
        for (TerminalStore.Command command : records.terminals().commands(connection, userId)) {
            json.write(command, out);
        }
        out.endArray();
        out.endObject();
    }

    /** Gives the finished file its name, or the first numbered name that is free. */
    private static Path publish(Path finished, Path directory, String name) throws IOException {
        for (int attempt = 1; attempt <= MOST_NAMES_TRIED; attempt++) {
            Path target = directory.resolve(attempt == 1 ? name + ".json" : name + "-" + attempt + ".json");
            try {
                return Files.move(finished, target);
            } catch (FileAlreadyExistsException taken) {
                continue;
            }
        }
        throw new IOException("No free file name for the export in " + directory);
    }
}
