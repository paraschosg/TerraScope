package com.terrascope.model.web;

import java.nio.file.Path;
import java.util.Optional;

/**
 * The state of the intercepting proxy.
 *
 * @param running     whether the proxy is listening
 * @param host        the loopback address it listens on, e.g. {@code 127.0.0.1}
 * @param port        the listen port, or 0 when not running
 * @param caSubject   the subject of the local interception CA, e.g. {@code TerraScope Local CA}
 * @param caPath      where the CA certificate (public part only) is written for the user to trust
 * @param caInstalled best-effort guess of whether that CA is already trusted by this machine
 */
public record ProxyStatus(
        boolean running,
        String host,
        int port,
        String caSubject,
        Path caPath,
        boolean caInstalled) {

    public static ProxyStatus stopped() {
        return new ProxyStatus(false, "127.0.0.1", 0, "", null, false);
    }

    public Optional<Path> caCertificate() {
        return Optional.ofNullable(caPath);
    }

    /** The {@code host:port} a browser points at, or empty when not running. */
    public String endpoint() {
        return running ? host + ":" + port : "";
    }
}
