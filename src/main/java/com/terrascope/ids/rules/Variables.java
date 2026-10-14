package com.terrascope.ids.rules;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The address and port variables rules use, as Suricata's default suricata.yaml defines them.
 * {@code HOME_NET} is this computer's own networks plus the private ranges; every server group is
 * {@code $HOME_NET}; {@code EXTERNAL_NET} is everything else.
 */
public final class Variables {

    private static final List<String> PRIVATE = List.of("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16",
            "169.254.0.0/16", "fc00::/7", "fe80::/10");

    private Variables() {
    }

    /** @param localNetworks CIDRs of this computer's interfaces, e.g. "192.168.1.0/24"; may be empty */
    public static Map<String, String> defaults(List<String> localNetworks) {
        Set<String> home = new LinkedHashSet<>(localNetworks);
        home.addAll(PRIVATE);
        Map<String, String> v = new HashMap<>();
        v.put("HOME_NET", "[" + String.join(",", home) + "]");
        v.put("EXTERNAL_NET", "!$HOME_NET");
        for (String server : List.of("HTTP_SERVERS", "SMTP_SERVERS", "SQL_SERVERS", "DNS_SERVERS", "TELNET_SERVERS",
                "AIM_SERVERS", "DC_SERVERS", "DNP3_SERVER", "DNP3_CLIENT", "MODBUS_CLIENT", "MODBUS_SERVER",
                "ENIP_CLIENT", "ENIP_SERVER")) {
            v.put(server, "$HOME_NET");
        }
        v.put("HTTP_PORTS", "[80,81,311,383,591,593,901,1220,1414,1741,1830,2301,2381,2809,3037,3128,3702,4343,4848,"
                + "5250,6988,7000,7001,7144,7145,7510,7777,7779,8000,8008,8014,8028,8080,8085,8088,8090,8118,8123,8180,"
                + "8181,8243,8280,8300,8800,8888,8899,9000,9060,9080,9090,9091,9443,9999,11371,34443,34444,41080,50002,55555]");
        v.put("SHELLCODE_PORTS", "!80");
        v.put("ORACLE_PORTS", "1521");
        v.put("SSH_PORTS", "22");
        v.put("DNP3_PORTS", "20000");
        v.put("MODBUS_PORTS", "502");
        v.put("FILE_DATA_PORTS", "[$HTTP_PORTS,110,143]");
        v.put("FTP_PORTS", "21");
        v.put("GENEVE_PORTS", "6081");
        v.put("VXLAN_PORTS", "4789");
        v.put("TEREDO_PORTS", "3544");
        return v;
    }
}
