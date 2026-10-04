package com.terrascope.wifi;

import com.terrascope.model.wifi.WifiAdapter;
import com.terrascope.service.WirelessException;
import com.terrascope.service.WirelessException.Kind;

import java.io.IOException;
import java.io.InputStream;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.nio.charset.Charset;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static java.lang.foreign.ValueLayout.JAVA_INT;

/**
 * The fallback reader: runs {@code netsh wlan show interfaces} and {@code netsh wlan show
 * networks mode=bssid} (argument lists, never a shell) and reads their localised output with
 * {@link NetshParser}. Cannot ask the adapter to refresh; it reads the list Windows keeps.
 */
final class NetshWifiEngine implements WifiEngine {

    private static final long TIMEOUT_SECONDS = 15;

    @Override
    public List<WifiAdapter> adapters() throws WirelessException {
        NetshParser.InterfaceInfo info = NetshParser.firstInterface(run("wlan", "show", "interfaces"));
        if (info.name().isEmpty()) {
            return List.of();
        }
        return List.of(adapter(info));
    }

    @Override
    public Reading read(boolean refresh) throws WirelessException {
        String interfaces = run("wlan", "show", "interfaces");
        NetshParser.InterfaceInfo info = NetshParser.firstInterface(interfaces);
        if (info.name().isEmpty()) {
            if (interfaces.contains("ms-settings:privacy-location")) {
                throw WifiProblems.locationBlocked();
            }
            throw WifiProblems.noAdapter();
        }
        String networks = run("wlan", "show", "networks", "mode=bssid");
        if (networks.contains("ms-settings:privacy-location")) {
            throw WifiProblems.locationBlocked();
        }
        return new Reading(adapter(info), NetshParser.networks(networks), info.connectedBssid(), info.connectedSsid());
    }

    private static WifiAdapter adapter(NetshParser.InterfaceInfo info) {
        return new WifiAdapter(info.guid(), info.name(), info.description(), true, info.connected(),
                info.connectedSsid());
    }

    private static String run(String... arguments) throws WirelessException {
        String[] command = new String[arguments.length + 1];
        command[0] = "netsh.exe";
        System.arraycopy(arguments, 0, command, 1, arguments.length);
        try {
            Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
            process.getOutputStream().close();
            byte[] output;
            try (InputStream in = process.getInputStream()) {
                output = in.readAllBytes();
            }
            if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly();
            }
            return new String(output, consoleCharset());
        } catch (IOException e) {
            throw new WirelessException(Kind.FAILED, "netsh could not be started.",
                    "Check that Windows' netsh.exe is available.", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new WirelessException(Kind.FAILED, "Reading the networks was interrupted.", "Rescan.", e);
        }
    }

    /** netsh writes in the OEM code page when its output is a pipe (437, 737 for Greek, ...). */
    static Charset consoleCharset() {
        try {
            SymbolLookup kernel = SymbolLookup.libraryLookup("kernel32.dll", Arena.global());
            MethodHandle oemCp = Linker.nativeLinker().downcallHandle(
                    kernel.find("GetOEMCP").orElseThrow(), FunctionDescriptor.of(JAVA_INT));
            int page = (int) oemCp.invokeExact();
            return Charset.forName("Cp" + page);
        } catch (Throwable e) {
            String fallback = System.getProperty("native.encoding", "UTF-8");
            return Charset.isSupported(fallback) ? Charset.forName(fallback) : Charset.defaultCharset();
        }
    }
}
