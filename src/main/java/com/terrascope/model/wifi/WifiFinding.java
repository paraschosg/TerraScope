package com.terrascope.model.wifi;

import com.terrascope.model.scan.Severity;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Plain advice about how a network protects itself, from what its beacons advertise. Worded
 * about the network, never about the people who use it, and never a suggestion to test it.
 *
 * @param severity how much the weakness matters
 * @param title    one line, e.g. "No password"
 * @param detail   what it means, one or two sentences
 * @param advice   what to do: for your own network how to fix it, for others how to stay safe
 */
public record WifiFinding(Severity severity, String title, String detail, String advice) {

    /** The findings of a network; empty for a network with current protection. */
    public static List<WifiFinding> of(WifiNetwork network) {
        List<WifiFinding> findings = new ArrayList<>();
        boolean yours = network.connected();
        switch (network.security()) {
            case OPEN -> findings.add(new WifiFinding(Severity.MEDIUM, "No password",
                    "Anyone in range can join this network, and what is sent over it without HTTPS or a VPN "
                            + "can be read by others nearby.",
                    yours ? "Set a WPA2 or WPA3 password in the router's settings."
                            : "If you use it, prefer HTTPS sites or a VPN."));
            case WEP -> findings.add(new WifiFinding(Severity.HIGH, "Outdated protection (WEP)",
                    "WEP has been broken for many years; its key can be recovered from the traffic within minutes.",
                    yours ? "Switch the router to WPA2 or WPA3. If it cannot, it is time to replace it."
                            : "Treat it like an open network."));
            case WPA -> findings.add(new WifiFinding(Severity.MEDIUM, "Outdated protection (WPA/TKIP)",
                    "The first version of WPA and its TKIP cipher are retired and weaker than WPA2.",
                    yours ? "Choose WPA2 (AES) or WPA3 in the router's settings."
                            : "Prefer a network with WPA2 or WPA3."));
            default -> {
                if (network.offersTkip()) {
                    findings.add(new WifiFinding(Severity.LOW, "Still offers TKIP",
                            "Besides current encryption, the network still allows the retired TKIP cipher "
                                    + "for older devices.",
                            yours ? "Set the router to AES (CCMP) only." : "Nothing to do on your side."));
                }
            }
        }
        findings.addAll(impersonationFindings(network));
        return List.copyOf(findings);
    }

    /**
     * An "evil twin" is a rogue radio that advertises a trusted network's name to lure devices onto
     * it. We cannot ask a radio who it is, but we can see when the radios heard under one name do
     * not agree: one offering open or weaker protection than the others under the same SSID is what
     * such a lure looks like (and also what a misconfigured extender looks like). Only for a named
     * network heard on more than one radio.
     */
    static List<WifiFinding> impersonationFindings(WifiNetwork network) {
        if (network.hidden() || network.accessPoints().size() < 2) {
            return List.of();
        }
        int weakest = Integer.MAX_VALUE;
        int strongest = Integer.MIN_VALUE;
        Set<String> makers = new LinkedHashSet<>();
        for (WifiAccessPoint ap : network.accessPoints()) {
            int tier = protectionTier(ap.security());
            if (tier < 0) {
                continue;
            }
            weakest = Math.min(weakest, tier);
            strongest = Math.max(strongest, tier);
            if (!ap.vendor().isBlank()) {
                makers.add(ap.vendor());
            }
        }
        if (weakest == Integer.MAX_VALUE || weakest >= strongest || strongest < 2) {
            return List.of();
        }
        boolean yours = network.connected();
        Severity severity = weakest == 0 ? Severity.HIGH : Severity.MEDIUM;
        String weakLabel = weakest == 0 ? "no password or broken (WEP)" : "older, weaker protection (WPA/TKIP)";
        String makerNote = makers.size() > 1
                ? " The radios are from different makers (" + String.join(", ", makers) + ")." : "";
        return List.of(new WifiFinding(severity, "Radios disagree on protection",
                "Under the name \"" + network.displayName() + "\" one radio offers " + weakLabel
                        + " while another is properly protected." + makerNote
                        + " A rogue access point set up to impersonate this network looks exactly like this; so does a"
                        + " misconfigured extender.",
                yours ? "Make sure every access point for your network uses the same WPA2 or WPA3 password, and that no"
                        + " spare or guest radio reuses the name. If you did not set up the weaker radio, treat it as"
                        + " untrusted and find where it is."
                        : "Do not trust the open or weaker version of this network. Join only the protected one, and if"
                        + " it is a network you rely on, confirm with its owner that both radios are theirs."));
    }

    /** -1 unknown, 0 open/WEP, 1 WPA, 2 WPA2 and newer. */
    private static int protectionTier(WifiSecurity security) {
        return switch (security) {
            case UNKNOWN -> -1;
            case OPEN, WEP -> 0;
            case WPA -> 1;
            case WPA2, WPA2_WPA3, WPA3, ENTERPRISE -> 2;
        };
    }
}
