package com.terrascope.wifi;

import com.terrascope.core.EventBus;
import com.terrascope.core.Events.WifiSurveyed;
import com.terrascope.model.Availability;
import com.terrascope.model.wifi.WifiAdapter;
import com.terrascope.model.wifi.WifiSurvey;
import com.terrascope.service.NetworkInfoService;
import com.terrascope.service.WirelessException;
import com.terrascope.service.WirelessService;

import java.lang.System.Logger.Level;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;

/**
 * The passive Wi-Fi survey: reads the networks this computer's adapter hears through the Native
 * Wifi API, or through {@code netsh} when the API cannot be loaded or fails unexpectedly. It never
 * connects to a network and never sends anything to one; it does not touch devices or ports.
 *
 * <p>{@link #wireless()} is thread-safe; surveys run one at a time.
 */
public final class WifiModule implements AutoCloseable {

    private static final System.Logger LOG = System.getLogger(WifiModule.class.getName());

    private final Service service;

    private WifiModule(EventBus events, Function<String, Optional<String>> vendors, Clock clock,
                       WifiEngine primary, WifiEngine fallback) {
        this.service = new Service(events, vendors, clock, primary, fallback);
    }

    /**
     * The module on this computer. Never throws: without the Native Wifi API it uses netsh, and
     * without Wi-Fi it reports itself unavailable.
     *
     * @param network for the vendor of a radio's MAC address
     */
    public static WifiModule create(EventBus events, NetworkInfoService network) {
        WifiEngine primary;
        try {
            primary = new NativeWifiEngine(WlanApi.load());
        } catch (UnsatisfiedLinkError | RuntimeException e) {
            LOG.log(Level.INFO, "Native Wifi API not available, using netsh: " + e.getMessage());
            primary = null;
        }
        return new WifiModule(events, network::vendorOf, Clock.systemUTC(), primary, new NetshWifiEngine());
    }

    /** With given engines; for tests. {@code primary} may be null. */
    static WifiModule of(EventBus events, Function<String, Optional<String>> vendors, Clock clock,
                         WifiEngine primary, WifiEngine fallback) {
        return new WifiModule(events, vendors, clock, primary, fallback);
    }

    public WirelessService wireless() {
        return service;
    }

    @Override
    public void close() {
        // Nothing stays open between surveys: every survey opens and closes its own handle.
    }

    private static final class Service implements WirelessService {
        private final EventBus events;
        private final Function<String, Optional<String>> vendors;
        private final Clock clock;
        private final WifiEngine primary;
        private final WifiEngine fallback;
        private final ReentrantLock surveying = new ReentrantLock();

        Service(EventBus events, Function<String, Optional<String>> vendors, Clock clock, WifiEngine primary,
                WifiEngine fallback) {
            this.events = Objects.requireNonNull(events);
            this.vendors = Objects.requireNonNull(vendors);
            this.clock = Objects.requireNonNull(clock);
            this.primary = primary;
            this.fallback = Objects.requireNonNull(fallback);
        }

        @Override
        public Availability availability() {
            try {
                List<WifiAdapter> adapters = adapters();
                if (adapters.isEmpty()) {
                    return missing(WifiProblems.noAdapter());
                }
                WifiAdapter adapter = adapters.stream().filter(WifiAdapter::radioOn).findFirst()
                        .orElse(adapters.getFirst());
                if (!adapter.radioOn()) {
                    return missing(WifiProblems.radioOff());
                }
                return Availability.ready(adapter.name() + " · " + adapter.stateText());
            } catch (WirelessException e) {
                return missing(e);
            }
        }

        @Override
        public List<WifiAdapter> adapters() throws WirelessException {
            if (primary != null) {
                try {
                    return primary.adapters();
                } catch (WirelessException e) {
                    if (e.kind() != WirelessException.Kind.FAILED) {
                        throw e;
                    }
                    LOG.log(Level.WARNING, "Native Wifi API failed, trying netsh: " + e.getMessage());
                } catch (RuntimeException e) {
                    LOG.log(Level.WARNING, "Native Wifi API failed, trying netsh", e);
                }
            }
            return fallback.adapters();
        }

        @Override
        public WifiSurvey survey() throws WirelessException, InterruptedException {
            surveying.lockInterruptibly();
            try {
                WifiEngine.Reading reading = read(true);
                WifiSurvey survey = SurveyAssembler.assemble(clock.instant(), reading.adapter().name(),
                        reading.heard(), reading.connectedBssid(), reading.connectedSsid(), vendors);
                events.publish(new WifiSurveyed(survey));
                return survey;
            } finally {
                surveying.unlock();
            }
        }

        @Override
        public OptionalInt connectedSignalDbm() {
            if (!surveying.tryLock()) {
                return OptionalInt.empty();
            }
            try {
                WifiEngine.Reading reading = read(false);
                String bssid = reading.connectedBssid();
                if (bssid.isBlank()) {
                    return OptionalInt.empty();
                }
                return reading.heard().stream()
                        .filter(h -> h.accessPoint().bssid().equalsIgnoreCase(bssid))
                        .mapToInt(h -> h.accessPoint().signalDbm())
                        .findFirst();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return OptionalInt.empty();
            } catch (WirelessException | RuntimeException e) {
                return OptionalInt.empty();
            } finally {
                surveying.unlock();
            }
        }

        private WifiEngine.Reading read(boolean refresh) throws WirelessException, InterruptedException {
            if (primary != null) {
                try {
                    return primary.read(refresh);
                } catch (WirelessException e) {
                    if (e.kind() != WirelessException.Kind.FAILED) {
                        throw e;
                    }
                    LOG.log(Level.WARNING, "Native Wifi API failed, trying netsh: " + e.getMessage());
                } catch (RuntimeException e) {
                    LOG.log(Level.WARNING, "Native Wifi API failed, trying netsh", e);
                }
            }
            return fallback.read(refresh);
        }

        private static Availability missing(WirelessException e) {
            String title = switch (e.kind()) {
                case NO_ADAPTER -> "No Wi-Fi adapter";
                case RADIO_OFF -> "Wi-Fi is off";
                case SERVICE_STOPPED -> "WLAN service stopped";
                case LOCATION_BLOCKED -> "Location access is off";
                case FAILED -> "Wi-Fi cannot be read";
            };
            return Availability.missing(title, e.getMessage(), e.advice());
        }
    }
}
