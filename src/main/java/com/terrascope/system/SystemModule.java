package com.terrascope.system;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.terrascope.core.AppPaths;
import com.terrascope.model.system.SystemLoad;
import com.terrascope.model.system.SystemReport;
import com.terrascope.scan.net.CommandRunner;
import com.terrascope.service.SystemInfoException;
import com.terrascope.service.SystemInfoService;

import java.io.IOException;
import java.lang.System.Logger.Level;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * Facts about this computer: Windows Management Instrumentation and the registry through one
 * read-only PowerShell script ({@link CimScript}), and the Java runtime. Nothing is sent on the
 * network and nothing is stored.
 *
 * <p>{@link #systemInfo()} is thread-safe; reports are read one at a time.
 */
public final class SystemModule implements AutoCloseable {

    private static final System.Logger LOG = System.getLogger(SystemModule.class.getName());
    static final Duration SCRIPT_LIMIT = Duration.ofSeconds(30);

    /** Reads the script's JSON; returns null output on failure, with the reason. */
    interface CimSource {
        Result read() throws InterruptedException;

        /** @param json the printed object, or null; {@code problem} says why when null */
        record Result(String json, String problem) {
        }
    }

    private final Service service;

    private SystemModule(CimSource cim, Supplier<JvmFacts> jvm, Clock clock, ZoneId zone,
                         Supplier<Optional<Duration>> uptime) {
        this.service = new Service(cim, jvm, clock, zone, uptime);
    }

    /** The module on this computer. Never throws. */
    public static SystemModule create(AppPaths paths) {
        Path home = paths.home();
        return new SystemModule(SystemModule::runScript, () -> JvmFacts.read(home), Clock.systemUTC(),
                ZoneId.systemDefault(), Uptime::now);
    }

    /** With given sources; for tests. */
    static SystemModule of(CimSource cim, Supplier<JvmFacts> jvm, Clock clock, ZoneId zone,
                           Supplier<Optional<Duration>> uptime) {
        return new SystemModule(cim, jvm, clock, zone, uptime);
    }

    public SystemInfoService systemInfo() {
        return service;
    }

    @Override
    public void close() {
        // Every report starts and ends its own PowerShell; nothing stays open.
    }

    private static CimSource.Result runScript() throws InterruptedException {
        try {
            CommandRunner.Result result = CommandRunner.run(CimScript.command(), SCRIPT_LIMIT, StandardCharsets.UTF_8);
            if (Thread.currentThread().isInterrupted()) {
                throw new InterruptedException();
            }
            if (result.timedOut()) {
                return new CimSource.Result(null, "Windows Management Instrumentation did not answer within "
                        + SCRIPT_LIMIT.toSeconds() + " seconds");
            }
            String output = result.output().strip();
            if (output.isEmpty()) {
                String errors = result.errors().strip();
                return new CimSource.Result(null, errors.isEmpty() ? "PowerShell printed nothing" : firstLine(errors));
            }
            return new CimSource.Result(output, "");
        } catch (IOException e) {
            return new CimSource.Result(null, "Windows PowerShell could not be started (" + e.getMessage() + ")");
        }
    }

    private static String firstLine(String text) {
        int end = text.indexOf('\n');
        return (end < 0 ? text : text.substring(0, end)).strip();
    }

    private static final class Service implements SystemInfoService {
        private final CimSource cim;
        private final Supplier<JvmFacts> jvm;
        private final Clock clock;
        private final ZoneId zone;
        private final Supplier<Optional<Duration>> uptime;
        private final ReentrantLock reading = new ReentrantLock();

        Service(CimSource cim, Supplier<JvmFacts> jvm, Clock clock, ZoneId zone, Supplier<Optional<Duration>> uptime) {
            this.cim = Objects.requireNonNull(cim);
            this.jvm = Objects.requireNonNull(jvm);
            this.clock = Objects.requireNonNull(clock);
            this.zone = Objects.requireNonNull(zone);
            this.uptime = Objects.requireNonNull(uptime);
        }

        @Override
        public SystemReport report() throws SystemInfoException, InterruptedException {
            reading.lockInterruptibly();
            try {
                JvmFacts facts;
                try {
                    facts = jvm.get();
                } catch (RuntimeException e) {
                    throw new SystemInfoException("TerraScope could not read the facts about this computer.",
                            "Try again in a moment.", e);
                }
                CimSource.Result result = cim.read();
                JsonObject object = null;
                String limitation = "";
                if (result.json() != null) {
                    try {
                        JsonElement root = JsonParser.parseString(result.json());
                        if (root.isJsonObject()) {
                            object = root.getAsJsonObject();
                        } else {
                            limitation = limitation("Windows answered in an unexpected form");
                        }
                    } catch (JsonParseException e) {
                        LOG.log(Level.WARNING, "System information script printed unreadable JSON", e);
                        limitation = limitation("Windows answered in an unexpected form");
                    }
                } else {
                    LOG.log(Level.INFO, "System information script failed: " + result.problem());
                    limitation = limitation(result.problem());
                }
                return ReportAssembler.assemble(object, facts, clock.instant(), zone, uptime.get(), limitation);
            } finally {
                reading.unlock();
            }
        }

        private static String limitation(String problem) {
            String reason = problem == null || problem.isBlank() ? "Windows did not answer" : problem.strip();
            return reason.replaceAll("[.\\s]+$", "") + ", so hardware details are missing. "
                    + "What the Java runtime knows is shown instead.";
        }

        @Override
        public SystemLoad load() {
            var os = (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
            long total = os.getTotalMemorySize();
            return new SystemLoad(clock.instant(), os.getCpuLoad(), total - os.getFreeMemorySize(), total);
        }
    }
}
