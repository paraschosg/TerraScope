package com.terrascope.scan.net;

import com.terrascope.model.net.Neighbor;

import java.util.List;

/**
 * What the engines need to know about the network this computer is on. Both reads are passive
 * and may block: the configuration for a few hundred milliseconds, the neighbour table for up to
 * a few seconds. Neither throws; what cannot be read is empty.
 */
public interface LocalNetwork {

    /** Adapters, default routes and DNS servers as they are now. */
    LocalNetworkReader.Snapshot configuration();

    /** The operating system's neighbour table as it is now. */
    List<Neighbor> neighbors();
}
