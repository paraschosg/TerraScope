package com.terrascope.scan.data;

import com.terrascope.model.scan.TransportProtocol;
import com.terrascope.scan.spec.TopPorts;

import java.util.Optional;

/**
 * What the engines look up about ports and hardware: service names, the ranking of ports and MAC
 * vendors. Backed by nmap's data files when nmap is installed, else by the built-in table, which
 * knows TCP service names only and no vendors. Immutable; lookups never block.
 */
public final class ReferenceData {

    private static final BuiltinServices BUILT_IN_SERVICES = new BuiltinServices();
    private static final ReferenceData BUILT_IN = new ReferenceData(null, null);

    private final NmapServicesDb nmapServices;
    private final MacVendorDb macVendors;

    private ReferenceData(NmapServicesDb nmapServices, MacVendorDb macVendors) {
        this.nmapServices = nmapServices;
        this.macVendors = macVendors;
    }

    public static ReferenceData builtIn() {
        return BUILT_IN;
    }

    /** @param nmapServices null when the file could not be read; likewise {@code macVendors} */
    public static ReferenceData of(NmapServicesDb nmapServices, MacVendorDb macVendors) {
        return new ReferenceData(nmapServices, macVendors);
    }

    public Optional<String> serviceName(int port, TransportProtocol protocol) {
        if (nmapServices != null) {
            String name = nmapServices.nameOf(port, protocol);
            if (name != null) {
                return Optional.of(name);
            }
        }
        return protocol == TransportProtocol.TCP
                ? Optional.ofNullable(BuiltinServices.nameOf(port))
                : Optional.empty();
    }

    public Optional<String> vendorOf(String mac) {
        if (macVendors == null || MacVendorDb.isLocallyAdministered(mac)) {
            return Optional.empty();
        }
        return Optional.ofNullable(macVendors.lookup(mac));
    }

    public TopPorts topPorts() {
        return nmapServices != null ? nmapServices : BUILT_IN_SERVICES;
    }

    public boolean fromNmap() {
        return nmapServices != null;
    }
}
