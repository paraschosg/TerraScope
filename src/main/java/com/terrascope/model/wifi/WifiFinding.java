package com.terrascope.model.wifi;

import com.terrascope.model.scan.Severity;

import java.util.ArrayList;
import java.util.List;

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
        return List.copyOf(findings);
    }
}
