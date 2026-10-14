package com.terrascope.scan.net;

import com.terrascope.model.net.Neighbor;
import com.terrascope.model.net.NetworkContext;
import com.terrascope.model.net.UpstreamNetwork;
import com.terrascope.model.scan.TransportProtocol;
import com.terrascope.scan.data.ReferenceData;
import com.terrascope.scan.spec.Ipv4;
import com.terrascope.service.NetworkInfoService;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

/**
 * Network information read from Windows. Adapter names come from PowerShell, which is slow to
 * start: they are read once, in the background, when they are first needed, and
 * {@link #context()} waits for them for at most {@link #NAME_WAIT}. Until they are known,
 * adapters carry their system name.
 */
public final class SystemNetworkInfoService implements NetworkInfoService, LocalNetwork {

    static final Duration NAME_WAIT = Duration.ofSeconds(4);

    private final Supplier<LocalNetworkReader.Snapshot> configurationReader;
    private final Supplier<List<Neighbor>> neighborReader;
    private final Supplier<Map<Integer, String>> adapterNameReader;
    private final Supplier<ReferenceData> referenceData;
    private final Executor background;
    private CompletableFuture<Map<Integer, String>> adapterNames;

    /**
     * @param referenceData supplies the data to answer {@link #vendorOf} and {@link #serviceName}
     *                      from; must not block
     * @param background    runs the one read of the adapter names
     */
    public SystemNetworkInfoService(Supplier<LocalNetworkReader.Snapshot> configurationReader,
                                    Supplier<List<Neighbor>> neighborReader,
                                    Supplier<Map<Integer, String>> adapterNameReader,
                                    Supplier<ReferenceData> referenceData,
                                    Executor background) {
        this.configurationReader = configurationReader;
        this.neighborReader = neighborReader;
        this.adapterNameReader = adapterNameReader;
        this.referenceData = referenceData;
        this.background = background;
    }

    /** Reads from Windows. */
    public static SystemNetworkInfoService ofSystem(Supplier<ReferenceData> referenceData, Executor background) {
        return new SystemNetworkInfoService(LocalNetworkReader::read, NeighborTable::read, AdapterNames::read,
                referenceData, background);
    }

    @Override
    public NetworkContext context() {
        return configurationReader.get().toContext(knownAdapterNames());
    }

    @Override
    public LocalNetworkReader.Snapshot configuration() {
        return configurationReader.get();
    }

    @Override
    public List<UpstreamNetwork> upstreamNetworks() {
        NetworkContext context = context();
        return UpstreamNetworks.read(context.defaultGateway(), context.interfaces());
    }

    @Override
    public List<Neighbor> neighbors() {
        List<Neighbor> rows = neighborReader.get();
        boolean namedByAddress = rows.stream()
                .anyMatch(row -> row.interfaceName() != null && Ipv4.isValid(row.interfaceName()));
        return namedByAddress ? withAdapterNames(rows) : List.copyOf(rows);
    }

    @Override
    public Optional<String> vendorOf(String mac) {
        return referenceData.get().vendorOf(mac);
    }

    @Override
    public Optional<String> serviceName(int port, TransportProtocol protocol) {
        if (protocol == null || port < 0 || port > 65_535) {
            return Optional.empty();
        }
        return referenceData.get().serviceName(port, protocol);
    }

    /** {@code arp -a} names an adapter by its address; this puts the adapter's name in its place. */
    private List<Neighbor> withAdapterNames(List<Neighbor> rows) {
        Map<Integer, String> names = knownAdapterNames();
        List<LocalNetworkReader.Adapter> adapters = configurationReader.get().adapters();
        List<Neighbor> named = new ArrayList<>(rows.size());
        for (Neighbor row : rows) {
            String name = adapters.stream()
                    .filter(adapter -> row.interfaceName() != null && row.interfaceName().equals(adapter.ipv4()))
                    .map(adapter -> names.getOrDefault(adapter.index(), adapter.systemName()))
                    .findFirst().orElse(null);
            named.add(new Neighbor(row.address(), row.mac(), row.state(), name));
        }
        return named;
    }

    private Map<Integer, String> knownAdapterNames() {
        CompletableFuture<Map<Integer, String>> names;
        synchronized (this) {
            if (adapterNames == null) {
                adapterNames = CompletableFuture.supplyAsync(adapterNameReader, background)
                        .exceptionally(failure -> Map.of());
            }
            names = adapterNames;
        }
        try {
            return names.get(NAME_WAIT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Map.of();
        } catch (ExecutionException | TimeoutException e) {
            return Map.of();
        }
    }
}
