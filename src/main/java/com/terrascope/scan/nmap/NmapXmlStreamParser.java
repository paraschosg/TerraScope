package com.terrascope.scan.nmap;

import com.terrascope.model.scan.Host;
import com.terrascope.model.scan.OsGuess;
import com.terrascope.model.scan.PortGroup;
import com.terrascope.model.scan.PortResult;
import com.terrascope.model.scan.PortState;
import com.terrascope.model.scan.ServiceInfo;
import com.terrascope.model.scan.TransportProtocol;
import com.terrascope.scan.spec.Addresses;

import javax.xml.XMLConstants;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.io.InputStream;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Streaming reader of {@code nmap -oX -}. An event is delivered as soon as the closing tag of its
 * element has been read, that is while nmap is still running.
 *
 * <p>What is read (nmap.dtd, output version 1.05):
 * <pre>
 * nmaprun @scanner @args @start @version @xmloutputversion
 *   scaninfo @type @protocol @numservices @services
 *   taskbegin, taskend @task @time [@extrainfo]
 *   taskprogress @task @time @percent [@remaining]
 *   hosthint                                  status, address, hostnames
 *   host [@endtime]
 *     status @state @reason
 *     address @addr @addrtype(ipv4|ipv6|mac) [@vendor]
 *     hostnames / hostname @name
 *     ports
 *       extraports @state @count / extrareasons @reason @count [@proto]
 *       port @protocol @portid
 *         state @state @reason
 *         service @name [@product @version @extrainfo @ostype @devicetype @hostname @tunnel] @method @conf
 *           cpe
 *         script @id @output
 *     os / osmatch @name @accuracy / osclass @type @osfamily @osgen / cpe
 *     times @srtt                             microseconds
 *   runstats / finished @time @elapsed @summary @exit [@errormsg], hosts @up @down @total
 * </pre>
 * Raw fingerprints, sequence analysis, traces and host scripts are not read. The document type
 * declaration and external entities are never processed.
 */
public final class NmapXmlStreamParser {

    private static final int MAX_SCRIPT_OUTPUT_CHARS = 4_000;
    private static final int MAX_ATTRIBUTE_CHARS = 8_000;
    private static final int MAX_HOST_NAMES = 20;
    private static final int MAX_OS_GUESSES = 10;
    private static final int MAX_CPE_CHARS = 200;

    private final XMLInputFactory factory;
    private final Clock clock;

    /** @param clock gives the time a host was seen when nmap does not say when it finished with it */
    public NmapXmlStreamParser(Clock clock) {
        this.clock = clock;
        factory = XMLInputFactory.newDefaultFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        factory.setProperty(XMLInputFactory.IS_COALESCING, true);
        factory.setProperty(XMLInputFactory.IS_NAMESPACE_AWARE, false);
        factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setXMLResolver((publicId, systemId, baseUri, namespace) -> {
            throw new XMLStreamException("External entities are not read");
        });
    }

    /**
     * Reads until the stream ends. Never throws for malformed or cut-off input: that is reported
     * as a {@link NmapEvent.Truncated} event, because an nmap that was ended always leaves an
     * unfinished document behind.
     *
     * @return true when the document was complete
     */
    public boolean parse(InputStream in, Consumer<NmapEvent> sink) {
        boolean sawRunStart = false;
        boolean complete = false;
        XMLStreamReader reader = null;
        try {
            reader = factory.createXMLStreamReader(in);
            HostBuilder host = null;
            boolean hint = false;
            RunStatistics statistics = null;
            while (reader.hasNext()) {
                int event = reader.next();
                if (event == XMLStreamConstants.START_ELEMENT) {
                    String element = reader.getLocalName();
                    if (host != null) {
                        host.start(element, reader);
                        continue;
                    }
                    switch (element) {
                        case "nmaprun" -> {
                            sawRunStart = true;
                            sink.accept(new NmapEvent.RunStarted(text(reader, "scanner"), text(reader, "version"),
                                    text(reader, "xmloutputversion"), text(reader, "args"),
                                    epoch(text(reader, "start"))));
                        }
                        case "scaninfo" -> sink.accept(new NmapEvent.ScanInfo(text(reader, "type"),
                                text(reader, "protocol"), (int) number(text(reader, "numservices"), 0),
                                text(reader, "services")));
                        case "taskbegin" -> sink.accept(new NmapEvent.TaskBegin(text(reader, "task"),
                                epoch(text(reader, "time")), text(reader, "extrainfo")));
                        case "taskend" -> sink.accept(new NmapEvent.TaskEnd(text(reader, "task"),
                                epoch(text(reader, "time")), text(reader, "extrainfo")));
                        case "taskprogress" -> sink.accept(new NmapEvent.TaskProgress(text(reader, "task"),
                                epoch(text(reader, "time")), decimal(text(reader, "percent"), 0),
                                number(text(reader, "remaining"), -1)));
                        case "host" -> {
                            host = new HostBuilder(epoch(text(reader, "endtime")));
                            hint = false;
                        }
                        case "hosthint" -> {
                            host = new HostBuilder(null);
                            hint = true;
                        }
                        case "runstats" -> statistics = new RunStatistics();
                        case "finished" -> {
                            if (statistics != null) {
                                statistics.finished(reader);
                            }
                        }
                        case "hosts" -> {
                            if (statistics != null) {
                                statistics.hosts(reader);
                            }
                        }
                        default -> {
                        }
                    }
                } else if (event == XMLStreamConstants.CHARACTERS || event == XMLStreamConstants.CDATA) {
                    if (host != null) {
                        host.text(reader.getText());
                    }
                } else if (event == XMLStreamConstants.END_ELEMENT) {
                    String element = reader.getLocalName();
                    if (host != null && (element.equals("host") || element.equals("hosthint"))) {
                        Host built = host.build(clock);
                        if (built != null) {
                            sink.accept(hint ? new NmapEvent.HostHint(built) : new NmapEvent.HostResult(built));
                        }
                        host = null;
                    } else if (host != null) {
                        host.end(element);
                    } else if (element.equals("runstats") && statistics != null) {
                        sink.accept(statistics.toEvent());
                        statistics = null;
                    } else if (element.equals("nmaprun")) {
                        complete = true;
                    }
                }
            }
        } catch (XMLStreamException | RuntimeException e) {
            if (!complete) {
                sink.accept(new NmapEvent.Truncated(shortMessage(e), sawRunStart));
            }
            return complete;
        } finally {
            close(reader);
        }
        if (!complete) {
            sink.accept(new NmapEvent.Truncated("The output ended before nmap finished writing it", sawRunStart));
        }
        return complete;
    }

    private static void close(XMLStreamReader reader) {
        if (reader != null) {
            try {
                reader.close();
            } catch (XMLStreamException e) {
                // Nothing is held open by the reader itself; the stream belongs to the caller.
            }
        }
    }

    private static final class RunStatistics {
        private Instant time;
        private double elapsedSeconds;
        private String summary;
        private String exit;
        private String errorMessage;
        private int up;
        private int down;
        private int total;

        void finished(XMLStreamReader reader) {
            time = epoch(NmapXmlStreamParser.text(reader, "time"));
            elapsedSeconds = decimal(NmapXmlStreamParser.text(reader, "elapsed"), 0);
            summary = NmapXmlStreamParser.text(reader, "summary");
            exit = NmapXmlStreamParser.text(reader, "exit");
            errorMessage = NmapXmlStreamParser.text(reader, "errormsg");
        }

        void hosts(XMLStreamReader reader) {
            up = (int) number(NmapXmlStreamParser.text(reader, "up"), 0);
            down = (int) number(NmapXmlStreamParser.text(reader, "down"), 0);
            total = (int) number(NmapXmlStreamParser.text(reader, "total"), 0);
        }

        NmapEvent.RunFinished toEvent() {
            return new NmapEvent.RunFinished(time, elapsedSeconds, summary, exit, errorMessage, up, down, total);
        }
    }

    /** Collects one {@code <host>} or {@code <hosthint>} element. */
    private static final class HostBuilder {
        private final Instant ended;
        private String address;
        private String addressType;
        private String mac;
        private String vendor;
        private final List<String> hostNames = new ArrayList<>();
        private Host.Status status = Host.Status.UNKNOWN;
        private String statusReason = "";
        private long roundTripMicros = -1;
        private final List<PortResult> ports = new ArrayList<>();
        private final List<PortGroup> otherPorts = new ArrayList<>();
        private final List<OsGuess> osGuesses = new ArrayList<>();

        private PortBuilder port;
        private OsMatchBuilder osMatch;
        private ExtraPortsBuilder extraPorts;
        private StringBuilder cpe;

        HostBuilder(Instant ended) {
            this.ended = ended;
        }

        void start(String element, XMLStreamReader reader) {
            switch (element) {
                case "status" -> {
                    status = switch (String.valueOf(NmapXmlStreamParser.text(reader, "state"))) {
                        case "up" -> Host.Status.UP;
                        case "down" -> Host.Status.DOWN;
                        default -> Host.Status.UNKNOWN;
                    };
                    statusReason = orEmpty(NmapXmlStreamParser.text(reader, "reason"));
                }
                case "address" -> address(reader);
                case "hostname" -> {
                    String name = NmapXmlStreamParser.text(reader, "name");
                    boolean usable = name != null && !name.isBlank() && !hostNames.contains(name);
                    if (usable && hostNames.size() < MAX_HOST_NAMES) {
                        hostNames.add(name);
                    }
                }
                case "extraports" -> extraPorts = new ExtraPortsBuilder(
                        PortState.fromNmap(NmapXmlStreamParser.text(reader, "state")),
                        (int) number(NmapXmlStreamParser.text(reader, "count"), 0));
                case "extrareasons" -> {
                    if (extraPorts != null) {
                        extraPorts.reason(reader);
                    }
                }
                case "port" -> port = new PortBuilder(reader);
                case "state" -> {
                    if (port != null) {
                        port.state = PortState.fromNmap(NmapXmlStreamParser.text(reader, "state"));
                        port.reason = orEmpty(NmapXmlStreamParser.text(reader, "reason"));
                    }
                }
                case "service" -> {
                    if (port != null) {
                        port.service(reader);
                    }
                }
                case "script" -> {
                    if (port != null) {
                        port.script(reader);
                    }
                }
                case "cpe" -> cpe = new StringBuilder();
                case "osmatch" -> osMatch = new OsMatchBuilder(reader);
                case "osclass" -> {
                    if (osMatch != null) {
                        osMatch.osClass(reader);
                    }
                }
                case "times" -> roundTripMicros = number(NmapXmlStreamParser.text(reader, "srtt"), -1);
                default -> {
                }
            }
        }

        private void address(XMLStreamReader reader) {
            String type = NmapXmlStreamParser.text(reader, "addrtype");
            String value = NmapXmlStreamParser.text(reader, "addr");
            if (value == null) {
                return;
            }
            if ("mac".equals(type)) {
                mac = value.toUpperCase(Locale.ROOT).replace('-', ':');
                vendor = NmapXmlStreamParser.text(reader, "vendor");
            } else if (address == null && Addresses.parseLiteral(value).isPresent()) {
                address = Addresses.canonical(value);
                addressType = Addresses.typeOf(Addresses.parseLiteral(value).get());
            }
        }

        void text(String characters) {
            if (cpe != null && cpe.length() < MAX_CPE_CHARS) {
                cpe.append(characters);
            }
        }

        void end(String element) {
            switch (element) {
                case "cpe" -> {
                    String value = cpe == null ? "" : cpe.toString().trim();
                    if (!value.isEmpty() && port != null && port.inService) {
                        port.cpes.add(value);
                    } else if (!value.isEmpty() && osMatch != null) {
                        osMatch.cpes.add(value);
                    }
                    cpe = null;
                }
                case "service" -> {
                    if (port != null) {
                        port.inService = false;
                    }
                }
                case "extraports" -> {
                    if (extraPorts != null) {
                        otherPorts.addAll(extraPorts.groups());
                    }
                    extraPorts = null;
                }
                case "port" -> {
                    if (port != null && port.number >= 0) {
                        ports.add(port.build());
                    }
                    port = null;
                }
                case "osmatch" -> {
                    if (osMatch != null && osMatch.name != null && osGuesses.size() < MAX_OS_GUESSES) {
                        osGuesses.add(osMatch.build());
                    }
                    osMatch = null;
                }
                default -> {
                }
            }
        }

        /** Null when nmap named no usable address. */
        Host build(Clock clock) {
            if (address == null) {
                return null;
            }
            ports.sort(Comparator.comparingInt(PortResult::port).thenComparing(PortResult::protocol));
            return new Host(address, addressType, mac, vendor, hostNames, status, statusReason, roundTripMicros,
                    ports, otherPorts, osGuesses, false, "nmap", ended != null ? ended : clock.instant());
        }
    }

    private static final class ExtraPortsBuilder {
        private final PortState state;
        private final int count;
        private final List<PortGroup> byReason = new ArrayList<>();

        ExtraPortsBuilder(PortState state, int count) {
            this.state = state;
            this.count = count;
        }

        void reason(XMLStreamReader reader) {
            byReason.add(new PortGroup(protocol(NmapXmlStreamParser.text(reader, "proto")), state,
                    (int) number(NmapXmlStreamParser.text(reader, "count"), 0),
                    orEmpty(NmapXmlStreamParser.text(reader, "reason"))));
        }

        List<PortGroup> groups() {
            return byReason.isEmpty() ? List.of(new PortGroup(TransportProtocol.TCP, state, count, "")) : byReason;
        }
    }

    private static final class PortBuilder {
        private final int number;
        private final TransportProtocol protocol;
        private PortState state = PortState.UNKNOWN;
        private String reason = "";
        private boolean inService;
        private String name;
        private String product;
        private String version;
        private String extraInfo;
        private int confidence;
        private String method;
        private final Map<String, String> attributes = new LinkedHashMap<>();
        private final List<String> cpes = new ArrayList<>();

        PortBuilder(XMLStreamReader reader) {
            number = (int) number(NmapXmlStreamParser.text(reader, "portid"), -1);
            protocol = protocol(NmapXmlStreamParser.text(reader, "protocol"));
        }

        void service(XMLStreamReader reader) {
            inService = true;
            name = NmapXmlStreamParser.text(reader, "name");
            product = NmapXmlStreamParser.text(reader, "product");
            version = NmapXmlStreamParser.text(reader, "version");
            extraInfo = NmapXmlStreamParser.text(reader, "extrainfo");
            confidence = (int) Math.clamp(number(NmapXmlStreamParser.text(reader, "conf"), 0), 0, 10);
            method = NmapXmlStreamParser.text(reader, "method");
            put("ostype", NmapXmlStreamParser.text(reader, "ostype"));
            put("devicetype", NmapXmlStreamParser.text(reader, "devicetype"));
            put("tunnel", NmapXmlStreamParser.text(reader, "tunnel"));
            put("hostname", NmapXmlStreamParser.text(reader, "hostname"));
            if (reader.getAttributeValue(null, "servicefp") != null) {
                attributes.put("unrecognised", "true");
            }
        }

        void script(XMLStreamReader reader) {
            String id = NmapXmlStreamParser.text(reader, "id");
            String output = reader.getAttributeValue(null, "output");
            if (id != null && output != null) {
                attributes.put("script." + id, output.length() > MAX_SCRIPT_OUTPUT_CHARS
                        ? output.substring(0, MAX_SCRIPT_OUTPUT_CHARS) + "…" : output);
            }
        }

        private void put(String key, String value) {
            if (value != null && !value.isBlank()) {
                attributes.put(key, value.trim());
            }
        }

        PortResult build() {
            ServiceInfo service = null;
            if (name != null) {
                if (!cpes.isEmpty()) {
                    attributes.put("cpe", String.join(" ", cpes));
                }
                service = new ServiceInfo(name, product, version, extraInfo, null, confidence,
                        "probed".equals(method) ? "nmap-probed" : "nmap-table", null, attributes);
            }
            return new PortResult(number, protocol, state, reason, -1, service);
        }
    }

    private static final class OsMatchBuilder {
        private final String name;
        private final int accuracy;
        private String family;
        private String description;
        private final List<String> cpes = new ArrayList<>();

        OsMatchBuilder(XMLStreamReader reader) {
            name = NmapXmlStreamParser.text(reader, "name");
            accuracy = (int) Math.clamp(number(NmapXmlStreamParser.text(reader, "accuracy"), 0), 0, 100);
        }

        /** The first class of a match names its family. */
        void osClass(XMLStreamReader reader) {
            if (family != null) {
                return;
            }
            family = NmapXmlStreamParser.text(reader, "osfamily");
            String type = NmapXmlStreamParser.text(reader, "type");
            String generation = NmapXmlStreamParser.text(reader, "osgen");
            description = orEmpty(type) + (generation == null ? "" : ", generation " + generation);
        }

        OsGuess build() {
            List<String> evidence = new ArrayList<>();
            evidence.add("Nmap matched its fingerprint with " + accuracy + " % accuracy");
            if (description != null && !description.isBlank()) {
                evidence.add(description);
            }
            evidence.addAll(cpes);
            return new OsGuess(family == null ? "Unknown" : family, name, accuracy, "nmap", evidence);
        }
    }

    private static TransportProtocol protocol(String text) {
        try {
            return text == null ? TransportProtocol.TCP : TransportProtocol.parse(text);
        } catch (IllegalArgumentException e) {
            return TransportProtocol.TCP;
        }
    }

    private static String text(XMLStreamReader reader, String attribute) {
        String value = reader.getAttributeValue(null, attribute);
        return value != null && value.length() > MAX_ATTRIBUTE_CHARS ? value.substring(0, MAX_ATTRIBUTE_CHARS) : value;
    }

    private static String orEmpty(String text) {
        return text == null ? "" : text;
    }

    private static long number(String text, long fallback) {
        try {
            return text == null ? fallback : Long.parseLong(text.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static double decimal(String text, double fallback) {
        try {
            return text == null ? fallback : Double.parseDouble(text.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static Instant epoch(String text) {
        long seconds = number(text, -1);
        return seconds < 0 ? null : Instant.ofEpochSecond(seconds);
    }

    private static String shortMessage(Exception e) {
        String message = String.valueOf(e.getMessage()).replaceAll("\\s+", " ").trim();
        return message.length() > 200 ? message.substring(0, 200) : message;
    }
}
