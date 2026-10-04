package com.terrascope.wifi;

import com.terrascope.model.wifi.WifiAccessPoint;
import com.terrascope.model.wifi.WifiBand;
import com.terrascope.model.wifi.WifiSecurity;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the output of {@code netsh wlan show networks mode=bssid} and {@code netsh wlan show
 * interfaces} by its structure, not its words: Windows translates every label ("Signal",
 * "Σήμα"), so fields are recognised by indentation, by their order and by the shape of their
 * values (a MAC address, a percentage, "5 GHz", "802.11ax", a plain number). Only the fallback
 * when the Native Wifi API cannot be used. Stateless and thread-safe; never throws on odd input.
 */
final class NetshParser {

    private static final Pattern MAC = Pattern.compile("(?i)^([0-9a-f]{2}[:-]){5}[0-9a-f]{2}$");
    private static final Pattern PERCENT = Pattern.compile("^(\\d{1,3})\\s*%$");
    private static final Pattern BAND = Pattern.compile("(?i)^(\\d+(?:[.,]\\d+)?)\\s*GHz$");
    private static final Pattern STANDARD = Pattern.compile("(?i)^802\\.11[a-z]{1,2}$");
    private static final Pattern INTEGER = Pattern.compile("^\\d{1,5}$");
    private static final Pattern NUMBERED = Pattern.compile("^\\S+(\\s\\S+)*\\s\\d+$");
    private static final Pattern IN_PARENS_PERCENT = Pattern.compile("\\((\\d{1,3})\\s*%\\)");
    private static final Pattern GUID = Pattern.compile("(?i)^[0-9a-f]{8}-([0-9a-f]{4}-){3}[0-9a-f]{12}$");

    /** One line: indentation, the label left of the colon and the value right of it. */
    record Line(int indent, String label, String value, boolean hasColon) {

        static Line of(String raw) {
            int indent = 0;
            while (indent < raw.length() && (raw.charAt(indent) == ' ' || raw.charAt(indent) == '\t')) {
                indent++;
            }
            String text = raw.strip();
            int split = text.indexOf(" : ");
            int skip = 3;
            if (split < 0) {
                split = text.indexOf(':');
                skip = 1;
                // "aa:bb:..." alone is not a label
                if (split >= 0 && MAC.matcher(text).matches()) {
                    split = -1;
                }
            }
            if (split < 0) {
                return new Line(indent, text, "", false);
            }
            return new Line(indent, text.substring(0, split).strip(), text.substring(split + skip).strip(), true);
        }
    }

    /** What {@code netsh wlan show interfaces} says about the first Wi-Fi adapter. */
    record InterfaceInfo(String name, String description, String guid, String connectedSsid, String connectedBssid) {

        boolean connected() {
            return !connectedBssid.isEmpty();
        }
    }

    private NetshParser() {
    }

    /** The radios in {@code netsh wlan show networks mode=bssid}. */
    static List<Heard> networks(String output) {
        List<Heard> heard = new ArrayList<>();
        List<Line> lines = output == null ? List.of() : output.lines().filter(l -> !l.isBlank()).map(Line::of).toList();
        String ssid = null;
        List<String> networkValues = new ArrayList<>();
        Ap ap = null;
        for (Line line : lines) {
            if (line.indent() == 0) {
                flush(ap, ssid, networkValues, heard);
                ap = null;
                if (line.hasColon() && NUMBERED.matcher(line.label()).matches()) {
                    ssid = line.value();
                    networkValues = new ArrayList<>();
                } else {
                    ssid = null;
                }
                continue;
            }
            if (ssid == null) {
                continue;
            }
            if (line.hasColon() && MAC.matcher(line.value()).matches()) {
                flush(ap, ssid, networkValues, heard);
                ap = new Ap(line.indent(), line.value());
                continue;
            }
            if (ap == null) {
                if (line.hasColon()) {
                    networkValues.add(line.value());
                }
                continue;
            }
            ap.read(line);
        }
        flush(ap, ssid, networkValues, heard);
        return List.copyOf(heard);
    }

    /** The first adapter in {@code netsh wlan show interfaces}; empty name when there is none. */
    static InterfaceInfo firstInterface(String output) {
        List<Line> lines = output == null ? List.of() : output.lines().filter(l -> !l.isBlank()).map(Line::of).toList();
        List<Line> block = new ArrayList<>();
        int indent = -1;
        for (Line line : lines) {
            if (!line.hasColon() || line.indent() == 0) {
                if (!block.isEmpty() && line.indent() == 0) {
                    break;
                }
                continue;
            }
            if (indent < 0) {
                indent = line.indent();
            }
            if (line.indent() == indent) {
                block.add(line);
            }
        }
        if (block.isEmpty()) {
            return new InterfaceInfo("", "", "", "", "");
        }
        String name = block.getFirst().value();
        String description = block.size() > 1 ? block.get(1).value() : "";
        String guid = block.stream().map(Line::value).filter(v -> GUID.matcher(v).matches()).findFirst().orElse("");
        int macs = 0;
        String bssid = "";
        String ssid = "";
        for (int i = 0; i < block.size(); i++) {
            if (MAC.matcher(block.get(i).value()).matches()) {
                macs++;
                if (macs == 2) {
                    bssid = normalMac(block.get(i).value());
                    ssid = i > 0 ? block.get(i - 1).value() : "";
                    break;
                }
            }
        }
        return new InterfaceInfo(name, description, guid, ssid, bssid);
    }

    /**
     * The protection named by the authentication and encryption values, whatever their language:
     * only the technical words (WPA3, WPA2, WEP, CCMP) are relied on.
     */
    static WifiSecurity security(String authentication, String encryption) {
        String auth = authentication == null ? "" : authentication.toUpperCase(Locale.ROOT);
        String cipher = encryption == null ? "" : encryption.toUpperCase(Locale.ROOT);
        boolean enterprise = auth.contains("ENTERPRISE") || auth.contains("802.1X") || auth.contains("192");
        if (auth.contains("WPA3") && auth.contains("WPA2")) {
            return WifiSecurity.WPA2_WPA3;
        }
        if (auth.contains("WPA") && enterprise) {
            return WifiSecurity.ENTERPRISE;
        }
        if (auth.contains("WPA3") || auth.contains("OWE")) {
            return WifiSecurity.WPA3;
        }
        if (auth.contains("WPA2")) {
            return cipher.contains("TKIP") && !cipher.contains("CCMP") && !cipher.contains("GCMP")
                    ? WifiSecurity.WPA : WifiSecurity.WPA2;
        }
        if (auth.contains("WPA")) {
            return WifiSecurity.WPA;
        }
        if (cipher.contains("WEP")) {
            return WifiSecurity.WEP;
        }
        if (cipher.contains("CCMP") || cipher.contains("GCMP") || cipher.contains("TKIP")) {
            return WifiSecurity.UNKNOWN;
        }
        return WifiSecurity.OPEN;
    }

    private static void flush(Ap ap, String ssid, List<String> networkValues, List<Heard> heard) {
        if (ap == null || ssid == null) {
            return;
        }
        // network lines in order: network type, authentication, encryption
        String auth = networkValues.size() > 1 ? networkValues.get(1) : "";
        String cipher = networkValues.size() > 2 ? networkValues.get(2) : "";
        WifiSecurity security = security(auth, cipher);
        boolean tkip = cipher.toUpperCase(Locale.ROOT).contains("TKIP");
        WifiAccessPoint built = ap.build(security, tkip);
        if (built != null) {
            heard.add(new Heard(ssid, ssid.isEmpty(), built));
        }
    }

    private static String normalMac(String mac) {
        return mac.replace('-', ':').toLowerCase(Locale.ROOT);
    }

    /** The fields of one radio, as its lines arrive. */
    private static final class Ap {
        final int indent;
        final String bssid;
        int fieldIndent = -1;
        int signal = -1;
        String standard = "";
        WifiBand band;
        int channel;
        int stations = -1;
        int utilisation = -1;
        int loadLines;

        Ap(int indent, String mac) {
            this.indent = indent;
            this.bssid = normalMac(mac);
        }

        void read(Line line) {
            if (line.indent() <= indent) {
                return;
            }
            if (fieldIndent < 0) {
                fieldIndent = line.indent();
            }
            String value = line.value();
            if (line.indent() > fieldIndent) {
                // a sub-block such as BSS Load: stations, then utilisation "31 (12 %)"
                loadLines++;
                if (loadLines == 1 && INTEGER.matcher(value).matches()) {
                    stations = Integer.parseInt(value);
                } else if (loadLines == 2) {
                    Matcher percent = IN_PARENS_PERCENT.matcher(value);
                    if (percent.find()) {
                        utilisation = Integer.parseInt(percent.group(1));
                    }
                }
                return;
            }
            Matcher m;
            if (signal < 0 && (m = PERCENT.matcher(value)).matches()) {
                signal = Integer.parseInt(m.group(1));
            } else if (standard.isEmpty() && STANDARD.matcher(value).matches()) {
                standard = value.toLowerCase(Locale.ROOT);
            } else if (band == null && (m = BAND.matcher(value)).matches()) {
                String number = m.group(1).replace(',', '.');
                band = number.startsWith("2") ? WifiBand.GHZ_2_4 : number.startsWith("6") ? WifiBand.GHZ_6
                        : WifiBand.GHZ_5;
            } else if (channel == 0 && signal >= 0 && INTEGER.matcher(value).matches()) {
                channel = Integer.parseInt(value);
            }
        }

        WifiAccessPoint build(WifiSecurity security, boolean tkip) {
            if (signal < 0) {
                return null;
            }
            WifiBand shown = band != null ? band : (channel > 0 && channel <= 14 ? WifiBand.GHZ_2_4 : WifiBand.GHZ_5);
            int ch = shown.hasChannel(channel) ? channel : 0;
            return new WifiAccessPoint(bssid, "", signal, WifiAccessPoint.dbmOfPercent(signal), shown, ch,
                    shown.frequencyOf(ch), 0, standard, security, tkip, stations, utilisation, false);
        }
    }
}
