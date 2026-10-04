package com.terrascope.wifi;

import com.terrascope.model.wifi.WifiAccessPoint;
import com.terrascope.model.wifi.WifiAdapter;
import com.terrascope.model.wifi.WifiBand;
import com.terrascope.model.wifi.WifiSecurity;
import com.terrascope.service.WirelessException;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static java.lang.foreign.ValueLayout.JAVA_BYTE;
import static java.lang.foreign.ValueLayout.JAVA_INT;

/**
 * Reads the networks the adapter hears through the Native Wifi API: one handle per call, closed
 * again before returning. Not thread-safe on its own; {@link WifiModule} serialises surveys.
 */
final class NativeWifiEngine implements WifiEngine {

    /** The longest wait for the adapter to report that its refresh is done. */
    static final Duration SCAN_WAIT = Duration.ofSeconds(4);

    private final WlanApi api;

    NativeWifiEngine(WlanApi api) {
        this.api = api;
    }

    @Override
    public List<WifiAdapter> adapters() throws WirelessException {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment handle = open(arena);
            try {
                List<WifiAdapter> adapters = new ArrayList<>();
                for (Interface each : interfaces(arena, handle)) {
                    adapters.add(each.adapter);
                }
                return List.copyOf(adapters);
            } finally {
                api.close(handle);
            }
        }
    }

    @Override
    public Reading read(boolean refresh) throws WirelessException, InterruptedException {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment handle = open(arena);
            try {
                List<Interface> found = interfaces(arena, handle);
                if (found.isEmpty()) {
                    throw WifiProblems.noAdapter();
                }
                Interface chosen = found.stream().filter(i -> i.adapter.radioOn()).findFirst().orElse(found.getFirst());
                if (!chosen.adapter.radioOn()) {
                    throw WifiProblems.radioOff();
                }
                if (refresh) {
                    refresh(arena, handle, chosen);
                }
                List<Heard> heard = bssList(arena, handle, chosen);
                ConnectedTo connected = connection(arena, handle, chosen);
                return new Reading(chosen.adapter, heard, connected.bssid, connected.ssid);
            } finally {
                api.close(handle);
            }
        }
    }

    // Handle and interfaces ---------------------------------------------------------------------

    private MemorySegment open(Arena arena) throws WirelessException {
        MemorySegment[] out = new MemorySegment[1];
        int result = api.open(arena, out);
        if (result != WlanApi.ERROR_SUCCESS) {
            throw WifiProblems.of(result, "opening the WLAN service");
        }
        return out[0];
    }

    private record Interface(MemorySegment guid, WifiAdapter adapter) {
    }

    private List<Interface> interfaces(Arena arena, MemorySegment handle) throws WirelessException {
        MemorySegment[] out = new MemorySegment[1];
        int result = api.interfaces(arena, handle, out);
        if (result != WlanApi.ERROR_SUCCESS) {
            throw WifiProblems.of(result, "listing the Wi-Fi adapters");
        }
        MemorySegment list = out[0];
        try {
            int count = list.reinterpret(8).get(JAVA_INT, 0);
            MemorySegment all = list.reinterpret(8 + (long) count * WlanApi.INTERFACE_INFO_SIZE);
            List<Interface> found = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                long base = 8 + (long) i * WlanApi.INTERFACE_INFO_SIZE;
                MemorySegment guid = arena.allocate(16);
                guid.copyFrom(all.asSlice(base, 16));
                String description = WlanApi.wide(all, base + 16, 256);
                int state = all.get(JAVA_INT, base + 16 + 512);
                String alias = api.alias(arena, guid);
                boolean radioOn = radioOn(arena, handle, guid);
                String ssid = state == WlanApi.STATE_CONNECTED ? connection(arena, handle, guid).ssid : "";
                found.add(new Interface(guid, new WifiAdapter(WlanApi.guidText(guid),
                        alias.isEmpty() ? description : alias, description, radioOn,
                        state == WlanApi.STATE_CONNECTED, ssid)));
            }
            return found;
        } finally {
            api.free(list);
        }
    }

    private boolean radioOn(Arena arena, MemorySegment handle, MemorySegment guid) {
        MemorySegment[] out = new MemorySegment[1];
        int[] size = new int[1];
        if (api.query(arena, handle, guid, WlanApi.OPCODE_RADIO_STATE, out, size) != WlanApi.ERROR_SUCCESS) {
            return true;
        }
        try {
            MemorySegment data = out[0].reinterpret(Math.max(size[0], 4));
            int phys = Math.min(data.get(JAVA_INT, 0), (size[0] - 4) / 12);
            if (phys <= 0) {
                return true;
            }
            for (int i = 0; i < phys; i++) {
                int software = data.get(JAVA_INT, 4 + 12L * i + 4);
                int hardware = data.get(JAVA_INT, 4 + 12L * i + 8);
                if (software == 1 && hardware == 1) {
                    return true;
                }
            }
            return false;
        } finally {
            api.free(out[0]);
        }
    }

    private record ConnectedTo(String ssid, String bssid) {
    }

    private ConnectedTo connection(Arena arena, MemorySegment handle, Interface chosen) {
        return chosen.adapter.connected() ? connection(arena, handle, chosen.guid) : new ConnectedTo("", "");
    }

    private ConnectedTo connection(Arena arena, MemorySegment handle, MemorySegment guid) {
        MemorySegment[] out = new MemorySegment[1];
        int[] size = new int[1];
        if (api.query(arena, handle, guid, WlanApi.OPCODE_CURRENT_CONNECTION, out, size) != WlanApi.ERROR_SUCCESS) {
            return new ConnectedTo("", "");
        }
        try {
            if (size[0] < 566) {
                return new ConnectedTo("", "");
            }
            MemorySegment data = out[0].reinterpret(size[0]);
            int ssidLength = Math.min(32, data.get(JAVA_INT, 520));
            String ssid = ssid(data.asSlice(524, ssidLength).toArray(JAVA_BYTE));
            return new ConnectedTo(ssid, mac(data, 560));
        } finally {
            api.free(out[0]);
        }
    }

    // Scan --------------------------------------------------------------------------------------

    private void refresh(Arena arena, MemorySegment handle, Interface chosen) throws WirelessException,
            InterruptedException {
        String key = chosen.adapter.id();
        CountDownLatch done = new CountDownLatch(1);
        WlanApi.listen(key, code -> {
            if (code == WlanApi.ACM_SCAN_COMPLETE || code == WlanApi.ACM_SCAN_FAIL
                    || code == WlanApi.ACM_SCAN_LIST_REFRESH) {
                done.countDown();
            }
        });
        boolean registered = api.notifications(arena, handle, true) == WlanApi.ERROR_SUCCESS;
        try {
            int result = api.scan(handle, chosen.guid);
            if (result == WlanApi.ERROR_ACCESS_DENIED) {
                throw WifiProblems.of(result, "asking the adapter for networks");
            }
            if (result == WlanApi.ERROR_SUCCESS) {
                done.await(SCAN_WAIT.toMillis(), TimeUnit.MILLISECONDS);
            }
            // Busy or not supported: the list Windows keeps anyway is read as it is.
        } finally {
            if (registered) {
                api.notifications(arena, handle, false);
            }
            WlanApi.unlisten(key);
        }
    }

    private List<Heard> bssList(Arena arena, MemorySegment handle, Interface chosen) throws WirelessException {
        Map<String, Integer> fallbackAuth = availableSecurity(arena, handle, chosen.guid);
        MemorySegment[] out = new MemorySegment[1];
        int result = api.bssList(arena, handle, chosen.guid, out);
        if (result != WlanApi.ERROR_SUCCESS) {
            throw WifiProblems.of(result, "reading the networks the adapter heard");
        }
        MemorySegment list = out[0];
        try {
            MemorySegment header = list.reinterpret(8);
            long total = Integer.toUnsignedLong(header.get(JAVA_INT, 0));
            int count = header.get(JAVA_INT, 4);
            MemorySegment all = list.reinterpret(Math.max(total, 8 + (long) count * WlanApi.BSS_ENTRY_SIZE));
            List<Heard> heard = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                Heard one = entry(all, 8 + (long) i * WlanApi.BSS_ENTRY_SIZE, fallbackAuth);
                if (one != null) {
                    heard.add(one);
                }
            }
            return heard;
        } finally {
            api.free(list);
        }
    }

    /** One WLAN_BSS_ENTRY at {@code base}. */
    static Heard entry(MemorySegment all, long base, Map<String, Integer> fallbackAuth) {
        int ssidLength = Math.min(32, all.get(JAVA_INT, base));
        byte[] ssidBytes = all.asSlice(base + 4, ssidLength).toArray(JAVA_BYTE);
        String bssid = mac(all, base + 40);
        int phy = all.get(JAVA_INT, base + 52);
        int rssi = all.get(JAVA_INT, base + 56);
        int quality = all.get(JAVA_INT, base + 60);
        int capability = WlanApi.u16(all, base + 88);
        int frequencyKhz = all.get(JAVA_INT, base + 92);
        long ieOffset = Integer.toUnsignedLong(all.get(JAVA_INT, base + 352));
        long ieSize = Integer.toUnsignedLong(all.get(JAVA_INT, base + 356));
        byte[] ies = ieSize > 0 && base + ieOffset + ieSize <= all.byteSize()
                ? all.asSlice(base + ieOffset, ieSize).toArray(JAVA_BYTE) : new byte[0];
        int megahertz = frequencyKhz / 1000;
        WifiBand band = WifiBand.ofFrequency(megahertz).orElse(null);
        if (band == null) {
            return null;
        }
        InformationElements.Parsed parsed = InformationElements.parse(ies, capability);
        int channel = band.channelOf(megahertz);
        if (channel == 0 && band.hasChannel(parsed.dsChannel())) {
            channel = parsed.dsChannel();
        }
        boolean hidden = ssidLength == 0 || allZero(ssidBytes);
        String ssid = hidden ? "" : ssid(ssidBytes);
        WifiSecurity security = parsed.security();
        if (ies.length == 0 && !hidden && fallbackAuth.containsKey(ssid)) {
            security = securityOfAuth(fallbackAuth.get(ssid));
        }
        String standard = standardOf(phy, parsed.generation(), band);
        int dbm = rssi < 0 ? rssi : WifiAccessPoint.dbmOfPercent(quality);
        return new Heard(ssid, hidden, new WifiAccessPoint(bssid, "", quality, dbm, band, channel, megahertz,
                parsed.channelWidthMhz(), standard, security, parsed.tkip(), parsed.stations(),
                parsed.utilisationPercent(), false));
    }

    /** DOT11_PHY_TYPE to the standard's name, the elements' generation where the PHY says less. */
    static String standardOf(int phy, int generation, WifiBand band) {
        String byPhy = switch (phy) {
            case 4 -> "802.11a";
            case 5 -> "802.11b";
            case 6 -> "802.11g";
            case 7 -> "802.11n";
            case 8 -> "802.11ac";
            case 10 -> "802.11ax";
            case 11 -> "802.11be";
            default -> "";
        };
        String byElements = switch (generation) {
            case 4 -> "802.11n";
            case 5 -> "802.11ac";
            case 6 -> "802.11ax";
            case 7 -> "802.11be";
            default -> "";
        };
        if (byElements.isEmpty()) {
            return byPhy;
        }
        if (byPhy.isEmpty()) {
            return byElements;
        }
        return generationOf(byPhy) >= generation ? byPhy : byElements;
    }

    private static int generationOf(String standard) {
        return switch (standard) {
            case "802.11n" -> 4;
            case "802.11ac" -> 5;
            case "802.11ax" -> 6;
            case "802.11be" -> 7;
            default -> 0;
        };
    }

    /** SSID → DOT11_AUTH_ALGORITHM from the available-network list, for radios without elements. */
    private Map<String, Integer> availableSecurity(Arena arena, MemorySegment handle, MemorySegment guid) {
        MemorySegment[] out = new MemorySegment[1];
        Map<String, Integer> auth = new HashMap<>();
        if (api.availableList(arena, handle, guid, out) != WlanApi.ERROR_SUCCESS) {
            return auth;
        }
        try {
            int count = out[0].reinterpret(8).get(JAVA_INT, 0);
            MemorySegment all = out[0].reinterpret(8 + (long) count * WlanApi.AVAILABLE_NETWORK_SIZE);
            for (int i = 0; i < count; i++) {
                long base = 8 + (long) i * WlanApi.AVAILABLE_NETWORK_SIZE;
                int length = Math.min(32, all.get(JAVA_INT, base + 512));
                String ssid = ssid(all.asSlice(base + 516, length).toArray(JAVA_BYTE));
                boolean secured = all.get(JAVA_INT, base + 608) != 0;
                int algorithm = all.get(JAVA_INT, base + 612);
                auth.putIfAbsent(ssid, secured || algorithm != 1 ? algorithm : 1);
            }
        } finally {
            api.free(out[0]);
        }
        return auth;
    }

    /** DOT11_AUTH_ALGORITHM to a protection. */
    static WifiSecurity securityOfAuth(int algorithm) {
        return switch (algorithm) {
            case 1 -> WifiSecurity.OPEN;
            case 2 -> WifiSecurity.WEP;
            case 3, 4, 5 -> WifiSecurity.WPA;
            case 6, 11, 8 -> WifiSecurity.ENTERPRISE;
            case 7 -> WifiSecurity.WPA2;
            case 9, 10 -> WifiSecurity.WPA3;
            default -> WifiSecurity.UNKNOWN;
        };
    }

    /** The SSID's bytes as text: UTF-8 when they are valid UTF-8, else Latin-1. */
    static String ssid(byte[] bytes) {
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            return new String(bytes, StandardCharsets.ISO_8859_1);
        }
    }

    private static boolean allZero(byte[] bytes) {
        for (byte b : bytes) {
            if (b != 0) {
                return false;
            }
        }
        return true;
    }

    private static String mac(MemorySegment memory, long offset) {
        StringBuilder text = new StringBuilder(17);
        for (int i = 0; i < 6; i++) {
            if (i > 0) {
                text.append(':');
            }
            text.append(String.format(Locale.ROOT, "%02x", memory.get(JAVA_BYTE, offset + i) & 0xFF));
        }
        return text.toString();
    }
}
