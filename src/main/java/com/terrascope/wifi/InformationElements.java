package com.terrascope.wifi;

import com.terrascope.model.wifi.WifiSecurity;

import java.util.HashSet;
import java.util.Set;

/**
 * Reads the information elements of a beacon or probe response (IEEE 802.11-2020, 9.4.2): what
 * protection the network advertises (RSN and WPA elements), how loaded the radio says it is (BSS
 * Load), how wide its channel is (HT, VHT, HE and EHT operation) and which Wi-Fi generation it
 * speaks (HT, VHT, HE and EHT capabilities). Never throws on malformed input: what cannot be read
 * is left unknown. Stateless and thread-safe.
 */
final class InformationElements {

    static final int SSID = 0;
    static final int DS_PARAMETER = 3;
    static final int BSS_LOAD = 11;
    static final int HT_CAPABILITIES = 45;
    static final int RSN = 48;
    static final int HT_OPERATION = 61;
    static final int VHT_CAPABILITIES = 191;
    static final int VHT_OPERATION = 192;
    static final int VENDOR = 221;
    static final int EXTENSION = 255;
    static final int EXT_HE_CAPABILITIES = 35;
    static final int EXT_HE_OPERATION = 36;
    static final int EXT_EHT_OPERATION = 106;
    static final int EXT_EHT_CAPABILITIES = 108;

    /** The privacy bit of the capability information field: some encryption is required. */
    static final int CAPABILITY_PRIVACY = 0x0010;

    // Cipher suite types (OUI 00-0F-AC for RSN, 00-50-F2 for WPA)
    private static final int CIPHER_TKIP = 2;
    private static final int CIPHER_WEP40 = 1;
    private static final int CIPHER_WEP104 = 5;

    // AKM suite types of RSN
    private static final Set<Integer> AKM_ENTERPRISE = Set.of(1, 3, 5, 11, 12, 13, 14, 15, 16, 17, 22, 23);
    private static final Set<Integer> AKM_PSK = Set.of(2, 4, 6, 19, 20);
    private static final Set<Integer> AKM_SAE = Set.of(8, 9, 24, 25);
    private static final int AKM_OWE = 18;

    /**
     * What the elements say.
     *
     * @param security           from RSN, WPA and the privacy bit
     * @param tkip               the TKIP cipher is still offered
     * @param dsChannel          channel from the DS Parameter Set; 0 when absent
     * @param stations           from BSS Load; -1 when absent
     * @param utilisationPercent from BSS Load; -1 when absent
     * @param channelWidthMhz    widest channel the operation elements announce; 0 when none
     * @param generation         4 (HT) to 7 (EHT) from the capability elements; 0 when none
     * @param ssid               the SSID element's bytes; null when absent
     */
    record Parsed(WifiSecurity security, boolean tkip, int dsChannel, int stations, int utilisationPercent,
                  int channelWidthMhz, int generation, byte[] ssid) {
    }

    private InformationElements() {
    }

    /**
     * @param ies            the elements, back to back
     * @param capabilityInfo the capability information field of the beacon
     */
    static Parsed parse(byte[] ies, int capabilityInfo) {
        byte[] data = ies == null ? new byte[0] : ies;
        Rsn rsn = null;
        Rsn wpa = null;
        int dsChannel = 0;
        int stations = -1;
        int utilisation = -1;
        int width = 0;
        int generation = 0;
        byte[] ssid = null;
        int at = 0;
        while (at + 2 <= data.length) {
            int id = data[at] & 0xFF;
            int length = data[at + 1] & 0xFF;
            int start = at + 2;
            if (start + length > data.length) {
                break;
            }
            switch (id) {
                case SSID -> ssid = slice(data, start, length);
                case DS_PARAMETER -> {
                    if (length >= 1) {
                        dsChannel = data[start] & 0xFF;
                    }
                }
                case BSS_LOAD -> {
                    if (length >= 3) {
                        stations = u16(data, start);
                        utilisation = Math.round((data[start + 2] & 0xFF) * 100f / 255f);
                    }
                }
                case HT_CAPABILITIES -> generation = Math.max(generation, 4);
                case VHT_CAPABILITIES -> generation = Math.max(generation, 5);
                case RSN -> rsn = Rsn.read(data, start, length, false);
                case HT_OPERATION -> width = Math.max(width, htWidth(data, start, length));
                case VHT_OPERATION -> width = Math.max(width, vhtWidth(data, start, length));
                case VENDOR -> {
                    if (length >= 4 && (data[start] & 0xFF) == 0x00 && (data[start + 1] & 0xFF) == 0x50
                            && (data[start + 2] & 0xFF) == 0xF2 && data[start + 3] == 1) {
                        wpa = Rsn.read(data, start + 4, length - 4, true);
                    }
                }
                case EXTENSION -> {
                    if (length >= 1) {
                        int ext = data[start] & 0xFF;
                        switch (ext) {
                            case EXT_HE_CAPABILITIES -> generation = Math.max(generation, 6);
                            case EXT_EHT_CAPABILITIES -> generation = Math.max(generation, 7);
                            case EXT_HE_OPERATION -> width = Math.max(width, heWidth(data, start + 1, length - 1));
                            case EXT_EHT_OPERATION -> width = Math.max(width, ehtWidth(data, start + 1, length - 1));
                            default -> {
                            }
                        }
                    }
                }
                default -> {
                }
            }
            at = start + length;
        }
        boolean privacy = (capabilityInfo & CAPABILITY_PRIVACY) != 0;
        boolean tkip = (rsn != null && rsn.pairwise.contains(CIPHER_TKIP))
                || (wpa != null && (wpa.pairwise.contains(CIPHER_TKIP) || wpa.pairwise.isEmpty()));
        return new Parsed(security(rsn, wpa, privacy), tkip, dsChannel, stations, utilisation, width, generation,
                ssid);
    }

    /** The protection advertised by an RSN element, a WPA element and the privacy bit. */
    static WifiSecurity security(Rsn rsn, Rsn wpa, boolean privacy) {
        if (rsn != null) {
            Set<Integer> akms = rsn.akms;
            if (akms.stream().anyMatch(AKM_ENTERPRISE::contains)) {
                return WifiSecurity.ENTERPRISE;
            }
            boolean sae = akms.stream().anyMatch(AKM_SAE::contains);
            boolean psk = akms.stream().anyMatch(AKM_PSK::contains);
            if (sae && psk) {
                return WifiSecurity.WPA2_WPA3;
            }
            if (sae || akms.contains(AKM_OWE)) {
                return WifiSecurity.WPA3;
            }
            boolean strongCipher = rsn.pairwise.stream().anyMatch(c -> c != CIPHER_TKIP
                    && c != CIPHER_WEP40 && c != CIPHER_WEP104);
            if (!strongCipher && rsn.pairwise.contains(CIPHER_TKIP)) {
                return WifiSecurity.WPA;
            }
            if (psk || strongCipher) {
                return WifiSecurity.WPA2;
            }
            return WifiSecurity.UNKNOWN;
        }
        if (wpa != null) {
            return WifiSecurity.WPA;
        }
        return privacy ? WifiSecurity.WEP : WifiSecurity.OPEN;
    }

    /** The parts of an RSN (or WPA) element that decide the protection. */
    record Rsn(Set<Integer> pairwise, Set<Integer> akms) {

        /**
         * @param wpa true for the WPA vendor element (OUI 00-50-F2), whose suites use that OUI
         */
        static Rsn read(byte[] data, int start, int length, boolean wpa) {
            Set<Integer> pairwise = new HashSet<>();
            Set<Integer> akms = new HashSet<>();
            int end = start + length;
            int at = start + 2; // version
            at += 4; // group cipher
            if (at + 2 <= end) {
                int count = u16(data, at);
                at += 2;
                for (int i = 0; i < count && at + 4 <= end; i++, at += 4) {
                    pairwise.add(suiteType(data, at, wpa));
                }
            }
            if (at + 2 <= end) {
                int count = u16(data, at);
                at += 2;
                for (int i = 0; i < count && at + 4 <= end; i++, at += 4) {
                    akms.add(suiteType(data, at, wpa));
                }
            }
            if (!wpa && pairwise.isEmpty() && akms.isEmpty() && length < 8) {
                // RSN with defaults only: CCMP and 802.1X (9.4.2.24.1)
                pairwise.add(4);
                akms.add(1);
            }
            return new Rsn(Set.copyOf(pairwise), Set.copyOf(akms));
        }

        private static int suiteType(byte[] data, int at, boolean wpa) {
            int a = data[at] & 0xFF;
            int b = data[at + 1] & 0xFF;
            int c = data[at + 2] & 0xFF;
            boolean known = wpa ? (a == 0x00 && b == 0x50 && c == 0xF2) : (a == 0x00 && b == 0x0F && c == 0xAC);
            return known ? data[at + 3] & 0xFF : -1;
        }
    }

    /** HT Operation: 40 MHz when a secondary channel is set and any width is allowed. */
    static int htWidth(byte[] data, int start, int length) {
        if (length < 2) {
            return 0;
        }
        int info = data[start + 1] & 0xFF;
        int offset = info & 0x03;
        boolean anyWidth = (info & 0x04) != 0;
        return anyWidth && (offset == 1 || offset == 3) ? 40 : 20;
    }

    /** VHT Operation: 80 or 160 MHz (and 80+80 counted as 160); 0 = see HT. */
    static int vhtWidth(byte[] data, int start, int length) {
        if (length < 3) {
            return 0;
        }
        int width = data[start] & 0xFF;
        int ccfs0 = data[start + 1] & 0xFF;
        int ccfs1 = data[start + 2] & 0xFF;
        return switch (width) {
            case 1 -> ccfs1 == 0 ? 80 : (Math.abs(ccfs1 - ccfs0) == 8 ? 160 : 160);
            case 2, 3 -> 160;
            default -> 0;
        };
    }

    /** HE Operation: only its 6 GHz Operation Information carries a width. */
    static int heWidth(byte[] data, int start, int length) {
        if (length < 6) {
            return 0;
        }
        int params = (data[start] & 0xFF) | (data[start + 1] & 0xFF) << 8 | (data[start + 2] & 0xFF) << 16;
        int at = start + 6; // parameters (3), BSS colour (1), basic HE-MCS and NSS set (2)
        if ((params & (1 << 14)) != 0) {
            at += 3; // VHT Operation Information
        }
        if ((params & (1 << 15)) != 0) {
            at += 1; // co-hosted BSS
        }
        if ((params & (1 << 17)) == 0 || at + 5 > start + length) {
            return 0;
        }
        return switch (data[at + 1] & 0x03) {
            case 0 -> 20;
            case 1 -> 40;
            case 2 -> 80;
            default -> 160;
        };
    }

    /** EHT Operation: width from its EHT Operation Information, when present. */
    static int ehtWidth(byte[] data, int start, int length) {
        if (length < 1 || (data[start] & 0x01) == 0 || length < 1 + 4 + 3) {
            return 0;
        }
        return switch (data[start + 5] & 0x07) {
            case 0 -> 20;
            case 1 -> 40;
            case 2 -> 80;
            case 3 -> 160;
            case 4 -> 320;
            default -> 0;
        };
    }

    private static byte[] slice(byte[] data, int start, int length) {
        byte[] out = new byte[length];
        System.arraycopy(data, start, out, 0, length);
        return out;
    }

    private static int u16(byte[] data, int at) {
        return (data[at] & 0xFF) | (data[at + 1] & 0xFF) << 8;
    }
}
