package com.terrascope.model.net;

/**
 * A private network above this computer's own: this computer's router is itself connected to it
 * (a mesh system or second router in router mode). Its devices can be reached from here through
 * the router, but their MAC addresses cannot be seen.
 *
 * @param router  the upstream router's address, as the route to the internet passes it
 * @param network the network it is assumed to serve, e.g. "192.168.1.0/24"
 */
public record UpstreamNetwork(String router, String network) {
}
