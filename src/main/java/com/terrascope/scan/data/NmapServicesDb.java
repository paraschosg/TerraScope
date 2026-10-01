package com.terrascope.scan.data;

import com.terrascope.model.scan.TransportProtocol;
import com.terrascope.scan.spec.TopPorts;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * nmap's {@code nmap-services}, read in place from the installed copy. The file is under nmap's
 * licence and is never copied into the application.
 *
 * <p>One service per line, tab separated, {@code #} starts a comment:
 * <pre>
 *   http   80/tcp   0.484143   # World Wide Web HTTP
 * </pre>
 * The third column is the fraction of hosts on which nmap's research found the port open; the
 * top N ports of a protocol are its N entries with the highest fraction.
 */
public final class NmapServicesDb implements TopPorts {

    /** One line of the file. */
    public record Service(String name, int port, TransportProtocol protocol, double frequency, String comment) {
    }

    private final Map<TransportProtocol, Map<Integer, Service>> byPort = new EnumMap<>(TransportProtocol.class);
    private final Map<TransportProtocol, List<Service>> ranked = new EnumMap<>(TransportProtocol.class);
    private final String origin;
    private final int skippedLines;

    private NmapServicesDb(List<Service> services, String origin, int skippedLines) {
        this.origin = origin;
        this.skippedLines = skippedLines;
        for (TransportProtocol protocol : TransportProtocol.values()) {
            byPort.put(protocol, new HashMap<>());
            ranked.put(protocol, new ArrayList<>());
        }
        for (Service service : services) {
            if (byPort.get(service.protocol()).putIfAbsent(service.port(), service) == null) {
                ranked.get(service.protocol()).add(service);
            }
        }
        for (List<Service> list : ranked.values()) {
            list.sort(Comparator.comparingDouble(Service::frequency).reversed());
        }
    }

    public static NmapServicesDb load(Path file) throws IOException {
        try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.ISO_8859_1)) {
            return parse(reader, file.toString());
        }
    }

    /** @param origin where the text comes from, for {@link #source()} */
    public static NmapServicesDb parse(Reader reader, String origin) throws IOException {
        List<Service> services = new ArrayList<>(30_000);
        int skipped = 0;
        BufferedReader lines = reader instanceof BufferedReader buffered ? buffered : new BufferedReader(reader);
        String line;
        while ((line = lines.readLine()) != null) {
            if (line.isEmpty() || line.charAt(0) == '#') {
                continue;
            }
            Service service = parseLine(line);
            if (service == null) {
                skipped++;
            } else {
                services.add(service);
            }
        }
        return new NmapServicesDb(services, origin, skipped);
    }

    /** Null for a line that does not follow the format. */
    static Service parseLine(String line) {
        String[] fields = line.split("\\s+", 4);
        if (fields.length < 3) {
            return null;
        }
        int slash = fields[1].indexOf('/');
        if (slash <= 0) {
            return null;
        }
        try {
            int port = Integer.parseInt(fields[1].substring(0, slash));
            TransportProtocol protocol = TransportProtocol.parse(fields[1].substring(slash + 1));
            double frequency = Double.parseDouble(fields[2]);
            if (port < 0 || port > 65_535 || Double.isNaN(frequency) || frequency < 0 || frequency > 1) {
                return null;
            }
            return new Service(fields[0], port, protocol, frequency, fields.length == 4 ? comment(fields[3]) : null);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String comment(String field) {
        String text = field.trim();
        if (text.startsWith("#")) {
            text = text.substring(1).trim();
        }
        return text.isEmpty() ? null : text;
    }

    /** The entry of a port, or null. */
    public Service lookup(int port, TransportProtocol protocol) {
        return byPort.get(protocol).get(port);
    }

    /** The service name of a port, or null. Entries the file itself calls "unknown" are null. */
    public String nameOf(int port, TransportProtocol protocol) {
        Service service = lookup(port, protocol);
        return service == null || service.name().equals("unknown") ? null : service.name();
    }

    public List<Service> top(int count, TransportProtocol protocol) {
        List<Service> list = ranked.get(protocol);
        return List.copyOf(list.subList(0, Math.min(count, list.size())));
    }

    @Override
    public int[] topTcp(int count) {
        return top(count, TransportProtocol.TCP).stream().mapToInt(Service::port).toArray();
    }

    public int size(TransportProtocol protocol) {
        return ranked.get(protocol).size();
    }

    /** Lines that were neither comments nor valid entries. */
    public int skippedLines() {
        return skippedLines;
    }

    @Override
    public String source() {
        return "nmap's measured ranking (" + origin + ")";
    }
}
