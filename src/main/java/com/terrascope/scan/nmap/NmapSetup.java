package com.terrascope.scan.nmap;

import com.terrascope.model.Availability;

import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * What one detection found out about the nmap on this computer: where it is, and the allow-list
 * for user options that goes with its installed scripts.
 *
 * @param configuredPath the path from the settings the detection started from; blank when none
 * @param located        what the locator found
 * @param policy         the allow-list; without nmap it accepts no script
 */
public record NmapSetup(String configuredPath, NmapLocator.Located located, NmapArgPolicy policy) {

    private static final Logger LOG = System.getLogger(NmapSetup.class.getName());

    /** Finds nmap and reads the categories of its installed scripts in place. */
    public static NmapSetup detect(NmapLocator locator, String configuredPath) {
        String path = configuredPath == null ? "" : configuredPath.trim();
        NmapLocator.Located located = locator.locate(path);
        Map<String, Set<String>> scripts = located.installation().map(NmapSetup::readScripts).orElse(Map.of());
        return new NmapSetup(path, located, new NmapArgPolicy(scripts));
    }

    /** No nmap, as when it is not installed. */
    public static NmapSetup notFound() {
        return new NmapSetup("", new NmapLocator.Located(Optional.empty(), false), new NmapArgPolicy(Map.of()));
    }

    private static Map<String, Set<String>> readScripts(NmapInstallation installation) {
        try {
            return NmapArgPolicy.parseScriptDatabase(
                    Files.readString(installation.scriptDatabase(), StandardCharsets.ISO_8859_1));
        } catch (IOException e) {
            LOG.log(Level.DEBUG, "nmap's script index cannot be read; no script can be named", e);
            return Map.of();
        }
    }

    public Optional<NmapInstallation> installation() {
        return located.installation();
    }

    /** Whether the installation that was found is still where it was found. */
    public boolean stillInstalled() {
        return installation().map(found -> Files.isRegularFile(found.executable())).orElse(false);
    }

    public Availability availability() {
        Optional<NmapInstallation> found = installation();
        if (found.isPresent()) {
            return Availability.ready(found.get().label());
        }
        if (located.configuredUnusable()) {
            return Availability.missing("Nmap was not found",
                    "The path in Settings does not lead to nmap.exe, and no other Nmap is installed.",
                    "Correct the Nmap path in Settings, or install Nmap from nmap.org.");
        }
        return Availability.missing("Nmap is not installed",
                "TerraScope looked for nmap.exe in Program Files and on the PATH and did not find it.",
                "Install Nmap from nmap.org, or enter the path of nmap.exe in Settings.");
    }
}
