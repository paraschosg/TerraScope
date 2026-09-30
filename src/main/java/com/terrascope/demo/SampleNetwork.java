package com.terrascope.demo;

/** Fixed facts of the sample network: a home office on 192.168.1.0/24 behind one router. */
final class SampleNetwork {

    static final String SUBNET = "192.168.1.0/24";
    static final int PREFIX_LENGTH = 24;
    static final String DOMAIN = "lan";

    static final String GATEWAY = "192.168.1.1";
    static final String GATEWAY_MAC = "DC:39:6F:2A:B1:40";
    static final String GATEWAY_LINK_LOCAL = "fe80::de39:6fff:fe2a:b140";

    static final String THIS_COMPUTER = "192.168.1.42";
    static final String THIS_MAC = "A4:34:D9:1F:6B:22";
    static final String THIS_LINK_LOCAL = "fe80::a634:d9ff:fe1f:6b22";
    static final String THIS_UNIQUE_LOCAL = "fd3a:6c1f:9b2e:0:a634:d9ff:fe1f:6b22";
    static final String THIS_HOSTNAME = "desk-pc";

    static final String NAS = "192.168.1.10";
    static final String PRINTER = "192.168.1.31";
    static final String PI = "192.168.1.70";

    /** The one device that is only reachable over IPv6. */
    static final String IPV6_ONLY = "fd3a:6c1f:9b2e:0:f65c:89ff:fe4b:7d10";

    static final String WIFI_ID = "\\Device\\NPF_{4C1D6F0A-93B2-4E7A-8F15-2B6D0C9A7E31}";
    static final String WIFI_NAME = "Wi-Fi";
    static final String WIFI_DESCRIPTION = "Intel(R) Wi-Fi 6 AX201 160MHz";

    static final String ETHERNET_ID = "\\Device\\NPF_{A07E3C52-1B9D-4F68-B3C4-7D5E9F2A6B10}";
    static final String ETHERNET_NAME = "Ethernet";
    static final String ETHERNET_DESCRIPTION = "Realtek PCIe GbE Family Controller";
    static final String ETHERNET_MAC = "00:E0:4C:68:1A:F3";

    static final String VIRTUAL_ID = "\\Device\\NPF_{E2B84D17-6A3F-4C09-9D71-58C0A4F3B6D2}";
    static final String VIRTUAL_NAME = "vEthernet (WSL (Hyper-V firewall))";
    static final String VIRTUAL_DESCRIPTION = "Hyper-V Virtual Ethernet Adapter";
    static final String VIRTUAL_MAC = "00:15:5D:3B:7A:01";
    static final String VIRTUAL_ADDRESS = "172.27.96.1";
    static final int VIRTUAL_PREFIX_LENGTH = 20;

    static final String LOOPBACK_ID = "\\Device\\NPF_Loopback";
    static final String LOOPBACK_NAME = "Loopback Pseudo-Interface 1";
    static final String LOOPBACK_DESCRIPTION = "Adapter for loopback traffic capture";

    static final String BUILT_IN_VERSION = "TerraScope 0.1.0";
    static final String NMAP_VERSION = "Nmap 7.98";
    static final String NMAP_PATH = "C:\\Program Files (x86)\\Nmap\\nmap.exe";
    static final String CAPTURE_DRIVER = "Npcap 1.88";

    private SampleNetwork() {
    }
}
