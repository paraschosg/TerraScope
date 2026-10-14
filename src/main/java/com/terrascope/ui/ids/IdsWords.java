package com.terrascope.ui.ids;

import com.terrascope.model.ids.IdsAlert;
import com.terrascope.ui.kit.Chip;

/** The words of the Intrusion detection screen. */
final class IdsWords {

    static final String ONLY_LISTENS = "TerraScope only listens: it never blocks or changes traffic. It sees this "
            + "computer's own traffic and what every device announces to the whole network (addresses, DHCP, name "
            + "lookups). To inspect other devices' traffic too, run it on a computer connected to a switch's mirror port.";
    static final String IMPORT_HELP = "TerraScope reads Suricata rules. The free Emerging Threats Open set works well: "
            + "download emerging-all.rules for Suricata from rules.emergingthreats.net (the \"open\" folder) and import it "
            + "here. Rules that need parts of Suricata TerraScope does not have are skipped and listed with the reason.";
    static final String EMPTY_TITLE = "Watch your network for intrusions";
    static final String EMPTY_BODY = "Start watching to inspect traffic as it passes, with TerraScope's rules, any "
            + "Suricata rules you import and five behavioural detectors. Or analyse a saved capture file.";
    static final String QUIET_TITLE = "No alerts yet";
    static final String QUIET_BODY = "TerraScope is inspecting every packet. Alerts appear here the moment a rule or a "
            + "detector matches.";

    private IdsWords() {
    }

    static Chip.Variant variant(IdsAlert.Severity severity) {
        return switch (severity) {
            case HIGH -> Chip.Variant.DANGER;
            case MEDIUM -> Chip.Variant.WARNING;
            case LOW -> Chip.Variant.INFO;
            case INFO -> Chip.Variant.NEUTRAL;
        };
    }

    /** "192.168.1.42:51000", "[fe80::1]:443", "192.168.1.42", or "" for none. */
    static String endpoint(String address, int port) {
        if (address == null || address.isEmpty()) {
            return port >= 0 ? "port " + port : "";
        }
        if (address.matches("(?i)([0-9a-f]{2}:){5}[0-9a-f]{2}")) {
            return address;
        }
        String a = address.indexOf(':') >= 0 && port >= 0 ? "[" + address + "]" : address;
        return port >= 0 ? a + ":" + port : a;
    }
}
