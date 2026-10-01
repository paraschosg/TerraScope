package com.terrascope.scan.net;

import com.google.gson.JsonObject;

import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The names Windows shows for network adapters ("Wi-Fi", "Ethernet 2"), by interface index. Java
 * only knows system names such as "wlan2", so the names are read once through PowerShell.
 */
public final class AdapterNames {

    private static final Logger LOG = System.getLogger(AdapterNames.class.getName());

    private static final String SCRIPT =
            "$ErrorActionPreference='Stop';[Console]::OutputEncoding=[Text.Encoding]::UTF8;"
                    + "@(Get-NetIPInterface -AddressFamily IPv4 | Select-Object ifIndex,InterfaceAlias)"
                    + " | ConvertTo-Json -Compress";

    private AdapterNames() {
    }

    /** Empty when the names cannot be read. */
    public static Map<Integer, String> read() {
        try {
            CommandRunner.Result result = CommandRunner.run(PowerShell.command(SCRIPT),
                    Duration.ofSeconds(10), StandardCharsets.UTF_8);
            if (result.succeeded()) {
                return parse(result.output());
            }
            LOG.log(Level.DEBUG, "Get-NetIPInterface ended with exit code {0}", result.exitCode());
        } catch (IOException | RuntimeException e) {
            LOG.log(Level.DEBUG, "Adapter names cannot be read", e);
        }
        return Map.of();
    }

    static Map<Integer, String> parse(String json) {
        Map<Integer, String> names = new LinkedHashMap<>();
        for (JsonObject row : PowerShell.rows(json)) {
            int index = PowerShell.number(row, "ifIndex", -1);
            String alias = PowerShell.text(row, "InterfaceAlias");
            if (index >= 0 && alias != null && !alias.isBlank()) {
                names.putIfAbsent(index, alias);
            }
        }
        return names;
    }
}
