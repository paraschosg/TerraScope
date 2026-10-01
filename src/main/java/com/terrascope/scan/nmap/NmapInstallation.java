package com.terrascope.scan.nmap;

import java.nio.file.Path;

/**
 * An nmap that was found on this computer and answered with its version.
 *
 * @param executable absolute path of the real file
 * @param version    e.g. "7.99"
 */
public record NmapInstallation(Path executable, String version) {

    public NmapInstallation {
        if (!executable.isAbsolute()) {
            throw new IllegalArgumentException("nmap is only ever started by its absolute path");
        }
    }

    /** "Nmap 7.99" */
    public String label() {
        return "Nmap " + version;
    }

    public Path servicesFile() {
        return executable.resolveSibling("nmap-services");
    }

    public Path macPrefixesFile() {
        return executable.resolveSibling("nmap-mac-prefixes");
    }

    /** The index of the installed scripts and their categories. */
    public Path scriptDatabase() {
        return executable.resolveSibling("scripts").resolve("script.db");
    }
}
