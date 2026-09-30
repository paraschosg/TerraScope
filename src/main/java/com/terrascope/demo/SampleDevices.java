package com.terrascope.demo;

import com.terrascope.demo.SampleDevice.Away;
import com.terrascope.demo.SampleDevice.Role;
import com.terrascope.demo.SampleDevice.SamplePort;
import com.terrascope.model.scan.OsGuess;
import com.terrascope.model.scan.PortState;
import com.terrascope.model.scan.ServiceInfo;
import com.terrascope.model.scan.TlsInfo;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The 31 devices of the sample network. Everything else in the sample world (scans, inventory,
 * findings, dashboard numbers) is derived from this catalogue. Built once per world because
 * certificate dates are relative to the world's "now".
 */
final class SampleDevices {

    private static final double ALWAYS = 400;

    private final Instant now;
    private final List<SampleDevice> devices = new ArrayList<>();

    private SampleDevices(Instant now) {
        this.now = now;
    }

    /** The catalogue, ordered by address (IPv4 ascending, then IPv6). */
    static List<SampleDevice> create(Instant now) {
        SampleDevices catalogue = new SampleDevices(now);
        catalogue.infrastructure();
        catalogue.computers();
        catalogue.phonesAndTablets();
        catalogue.printers();
        catalogue.entertainment();
        catalogue.cameras();
        catalogue.smartHome();
        catalogue.newcomers();
        catalogue.departed();
        catalogue.devices.sort((a, b) -> {
            if (a.ipv6() != b.ipv6()) {
                return a.ipv6() ? 1 : -1;
            }
            return a.ipv6() ? a.address().compareTo(b.address())
                    : Long.compare(Ipv4.parse(a.address()), Ipv4.parse(b.address()));
        });
        return List.copyOf(catalogue.devices);
    }

    // The catalogue ----------------------------------------------------------------------------

    private void infrastructure() {
        TlsInfo routerCertificate = selfSigned("CN=fritz.box",
                List.of("fritz.box", "www.fritz.box", "myfritz.box", "fritz.nas", "192.168.1.1"),
                "TLSv1.3", "TLS_AES_256_GCM_SHA384", "RSA 2048 bit", "SHA256withRSA", 412, 3650);
        device("router", SampleNetwork.GATEWAY, SampleNetwork.GATEWAY_MAC, Role.GATEWAY)
                .name("fritz.box")
                .label("Router")
                .notes("FRITZ!Box 7590 in the hallway cupboard. The admin password is in the password manager.")
                .refusing().reason("neighbor-table").rtt(1_840)
                .open(53, table("domain"), nmap("domain", null, null, "generic dns response: NOTIMP"))
                .open(80, http("http", "AVM FRITZ!Box", "7.57", "web interface", 200, "FRITZ!Box", null)).until(12)
                .open(80, http("http", "AVM FRITZ!Box", "7.81", "web interface", 200, "FRITZ!Box", null)).since(12)
                .open(443, https("AVM FRITZ!Box", "7.57", "web interface", 200, "FRITZ!Box", null, routerCertificate))
                .until(12)
                .open(443, https("AVM FRITZ!Box", "7.81", "web interface", 200, "FRITZ!Box", null, routerCertificate))
                .since(12)
                .open(5060, table("sip"), nmap("sip", "AVM FRITZ!OS SIP", null, null))
                .open(49000, http("upnp", "AVM FRITZ!Box UPnP", "7.81", "UPnP/1.0", 404, null,
                        "FRITZ!Box 7590 UPnP/1.0 AVM FRITZ!Box 7590 154.07.81"))
                .os("Network device", "AVM FRITZ!OS 7", 60, "heuristic",
                        "The web page is titled \"FRITZ!Box\"", "The network card is made by AVM",
                        "It is this computer's default gateway")
                .add();

        device("ap", "192.168.1.2", "78:8A:20:5C:0D:E3", Role.ACCESS_POINT)
                .name("office-ap.lan")
                .refusing().reason("echo-reply").rtt(2_310)
                .open(22, banner("ssh", "Dropbear sshd", "2017.75", "protocol 2.0", "SSH-2.0-dropbear_2017.75"))
                .os("Linux/Unix", "Embedded Linux (Ubiquiti UniFi)", 45, "heuristic",
                        "The SSH server is Dropbear, common on embedded Linux", "The network card is made by Ubiquiti")
                .add();

        TlsInfo nasCertificate = issued("CN=nas.morgan-home.net", "C=US, O=Let's Encrypt, CN=R11",
                List.of("nas.morgan-home.net"), "TLSv1.3", "TLS_AES_256_GCM_SHA384", "EC 256 bit (secp256r1)",
                "SHA256withRSA", 31, 90, 3);
        device("nas", SampleNetwork.NAS, "00:11:32:C4:8A:2F", Role.STORAGE)
                .name("diskstation.lan")
                .label("NAS")
                .notes("DS220+ with two 8 TB disks, mirrored. Backups run on Sunday at 03:00.")
                .refusing().silent(3).reason("echo-reply").rtt(640)
                .open(21, banner("ftp", "Synology DiskStation ftpd", null, null, "220 DiskStation FTP server ready."))
                .until(20)
                .listed(23, PortState.CLOSED, "conn-refused")
                .open(22, banner("ssh", "OpenSSH", "8.2", "protocol 2.0", "SSH-2.0-OpenSSH_8.2"))
                .open(80, http("http", "nginx", null, null, 302, null, "nginx"))
                .open(139, table("netbios-ssn"), nmap("netbios-ssn", "Samba smbd", "4.6.2", null))
                .open(443, https("nginx", null, null, 200, "Synology DiskStation - diskstation", "nginx", nasCertificate))
                .open(445, table("microsoft-ds"), nmap("microsoft-ds", "Samba smbd", "4.6.2", null))
                .open(5000, http("http", "Synology DiskStation Manager", "7.1", "nginx", 200,
                        "Synology DiskStation - diskstation", "nginx")).until(7)
                .open(5000, http("http", "Synology DiskStation Manager", "7.2", "nginx", 200,
                        "Synology DiskStation - diskstation", "nginx")).since(7)
                .open(5001, https("Synology DiskStation Manager", "7.1", "nginx", 200,
                        "Synology DiskStation - diskstation", "nginx", nasCertificate)).until(7)
                .open(5001, https("Synology DiskStation Manager", "7.2", "nginx", 200,
                        "Synology DiskStation - diskstation", "nginx", nasCertificate)).since(7)
                .open(8096, http("http", "Jellyfin", "10.9.11", "media server", 200, "Jellyfin", "Kestrel")).since(4)
                .open(50001, http("http", "Synology media service", null, null, 200, null, "nginx"))
                .os("Linux/Unix", "Synology DSM 7", 55, "heuristic",
                        "The web page is titled \"Synology DiskStation\"", "The SSH banner says OpenSSH 8.2",
                        "The network card is made by Synology")
                .nmapOs("Linux/Unix", "Linux 4.15 - 5.19", 96, "nmap",
                        "TCP/IP fingerprint matches Linux 4.15 - 5.19", "Device type: general purpose")
                .nmapOs("Linux/Unix", "Linux 5.0 - 5.14 (Synology DiskStation Manager 7)", 91, "nmap",
                        "TCP/IP fingerprint matches Synology DiskStation Manager 7")
                .add();

        device("pi", SampleNetwork.PI, "DC:A6:32:1E:77:C8", Role.COMPUTER)
                .name("raspberrypi.lan")
                .label("Pi-hole")
                .notes("Blocks adverts for the whole network. The router hands out this address as DNS server.")
                .refusing().reason("echo-reply").rtt(910)
                .open(22, banner("ssh", "OpenSSH", "9.2p1", "Debian 2+deb12u2; protocol 2.0",
                        "SSH-2.0-OpenSSH_9.2p1 Debian-2+deb12u2")).until(14)
                .open(22, banner("ssh", "OpenSSH", "9.2p1", "Debian 2+deb12u3; protocol 2.0",
                        "SSH-2.0-OpenSSH_9.2p1 Debian-2+deb12u3")).since(14)
                .open(53, table("domain"), nmap("domain", "dnsmasq", "pi-hole-v2.90", null))
                .open(80, http("http", "lighttpd", "1.4.69", null, 200, "Pi-hole raspberrypi", "lighttpd/1.4.69"))
                .open(1883, banner("mqtt", "Mosquitto", "2.0.11", "MQTT 3.1.1", null)).since(8)
                .os("Linux/Unix", "Debian 12 (Raspberry Pi OS)", 60, "heuristic",
                        "The SSH banner says Debian 2+deb12u3", "The network card is made by Raspberry Pi")
                .add();
    }

    private void computers() {
        device("desk", SampleNetwork.THIS_COMPUTER, SampleNetwork.THIS_MAC, Role.THIS_COMPUTER)
                .name("desk-pc.lan")
                .filtering().reason("localhost-response").rtt(85)
                .open(22, banner("ssh", "OpenSSH", "for_Windows_9.5", "protocol 2.0",
                        "SSH-2.0-OpenSSH_for_Windows_9.5"))
                .open(135, table("msrpc"), nmap("msrpc", "Microsoft Windows RPC", null, null))
                .open(139, table("netbios-ssn"), nmap("netbios-ssn", "Microsoft Windows netbios-ssn", null, null))
                .open(445, table("microsoft-ds"))
                .open(3389, table("ms-wbt-server"), nmap("ms-wbt-server", "Microsoft Terminal Services", null, null))
                .since(2)
                .open(5357, http("http", "Microsoft HTTPAPI httpd", "2.0", "SSDP/UPnP", 503, "Service Unavailable",
                        "Microsoft-HTTPAPI/2.0"))
                .open(7680, table("pando-pub"))
                .os("Windows", "Windows 10 or 11", 55, "heuristic",
                        "Ports 135, 139 and 445 are open together", "The SSH banner says OpenSSH for Windows",
                        "Ping answers arrive with TTL 128")
                .add();

        device("macbook", "192.168.1.43", "F0:18:98:4D:A2:07", Role.COMPUTER)
                .name("Alexs-MacBook-Pro.lan")
                .filtering().reason("echo-reply").rtt(6_420)
                .away(24.6, 24.0)
                .open(5000, banner("rtsp", "AirTunes rtspd", "770.8.1", "AirPlay receiver", "RTSP/1.0 200 OK"))
                .open(7000, banner("rtsp", "AirTunes rtspd", "770.8.1", "AirPlay receiver", "RTSP/1.0 200 OK"))
                .os("Apple", "macOS", 50, "heuristic",
                        "An AirPlay receiver answers on ports 5000 and 7000", "The network card is made by Apple")
                .add();

        device("laptop", "192.168.1.44", "D4:BE:D9:88:13:F4", Role.COMPUTER)
                .name("LAPTOP-7QK2M9D4.lan")
                .filtering().reason("tcp-response:445").rtt(9_870)
                .away(16.6, 16.0)
                .open(135, table("msrpc"), nmap("msrpc", "Microsoft Windows RPC", null, null))
                .open(139, table("netbios-ssn"), nmap("netbios-ssn", "Microsoft Windows netbios-ssn", null, null))
                .open(445, table("microsoft-ds"))
                .listed(3389, PortState.FILTERED, "no-response")
                .open(5357, http("http", "Microsoft HTTPAPI httpd", "2.0", "SSDP/UPnP", 503, "Service Unavailable",
                        "Microsoft-HTTPAPI/2.0"))
                .os("Windows", "Windows 10 or 11", 50, "heuristic",
                        "Ports 135, 139 and 445 are open together", "The name follows the Windows default LAPTOP-…")
                .add();
    }

    private void phonesAndTablets() {
        device("iphone", "192.168.1.45", "DA:A1:19:3F:6C:02", Role.PHONE)
                .name("iPhone.lan")
                .label("Alex's iPhone")
                .refusing().reason("neighbor-table").rtt(48_300)
                .away(27.4, 27.0)
                .open(62078, table("iphone-sync"), nmap("tcpwrapped", null, null, null))
                .os("Apple", "iOS or iPadOS", 40, "heuristic",
                        "Port 62078 (device sync) is open", "The address is randomised, as phones do")
                .add();

        device("android", "192.168.1.46", "5E:8B:4C:D0:27:9A", Role.PHONE)
                .refusing().reason("neighbor-table").rtt(-1)
                .away(9.6, 9.0)
                .add();

        device("ipad", "192.168.1.47", "F2:6D:0B:A8:51:3E", Role.TABLET)
                .name("Sams-iPad.lan")
                .refusing().reason("neighbor-table").rtt(61_900)
                .joined(26)
                .open(62078, table("iphone-sync"), nmap("tcpwrapped", null, null, null))
                .os("Apple", "iOS or iPadOS", 40, "heuristic",
                        "Port 62078 (device sync) is open", "The address is randomised, as tablets do")
                .add();

        device("pixel", "192.168.1.48", "A6:3C:7F:12:E9:B4", Role.PHONE)
                .refusing().reason("neighbor-table").rtt(-1)
                .joined(18)
                .add();
    }

    private void printers() {
        TlsInfo printerCertificate = selfSigned("CN=BRW0080773A5F1C", List.of("BRW0080773A5F1C", "192.168.1.31"),
                "TLSv1.2", "TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256", "RSA 2048 bit", "SHA256withRSA", 655, 3650);
        device("printer", SampleNetwork.PRINTER, "00:80:77:3A:5F:1C", Role.PRINTER)
                .name("BRW0080773A5F1C.lan")
                .label("Printer")
                .notes("Brother HL-L2350DW in the office. Toner is TN-2420.")
                .refusing().reason("echo-reply").rtt(3_950)
                .open(80, http("http", "Debut embedded httpd", "1.30", "Brother printer", 200,
                        "Brother HL-L2350DW series", "debut/1.30"))
                .open(443, https("Debut embedded httpd", "1.30", "Brother printer", 200,
                        "Brother HL-L2350DW series", "debut/1.30", printerCertificate))
                .open(515, table("printer"))
                .open(631, http("ipp", "Brother HL-L2350DW series", null, "IPP 2.0", 200, null, "debut/1.30"))
                .open(9100, table("jetdirect"))
                .os("Network device", "Brother printer", 50, "heuristic",
                        "Printing ports 515, 631 and 9100 are open", "The web page is titled \"Brother HL-L2350DW series\"")
                .add();

        TlsInfo inkjetCertificate = selfSigned("CN=EPSON7E40B9", List.of("EPSON7E40B9"),
                "TLSv1.1", "TLS_RSA_WITH_AES_128_CBC_SHA", "RSA 1024 bit", "SHA1withRSA", 2_310, 3650);
        device("inkjet", "192.168.1.30", "AC:18:26:7E:40:B9", Role.PRINTER)
                .name("EPSON7E40B9.lan")
                .label("Old inkjet")
                .refusing().reason("echo-reply").rtt(12_400)
                .left(5.9)
                .open(80, http("http", "Epson printer httpd", null, null, 200, "XP-4100 Series", "EPSON_Linux UPnP/1.0"))
                .open(443, https("Epson printer httpd", null, null, 200, "XP-4100 Series", "EPSON_Linux UPnP/1.0",
                        inkjetCertificate))
                .open(515, table("printer"))
                .open(631, http("ipp", "Epson XP-4100 Series", null, "IPP 1.1", 200, null, "EPSON_Linux UPnP/1.0"))
                .open(9100, table("jetdirect"))
                .os("Network device", "Epson printer", 45, "heuristic",
                        "Printing ports 515, 631 and 9100 are open", "The network card is made by Seiko Epson")
                .add();
    }

    private void entertainment() {
        TlsInfo tvCertificate = issued("CN=SmartViewSDK, O=SmartViewSDK, C=KR",
                "CN=SmartViewSDK Root Certificate Authority, O=Samsung Electronics, C=KR", List.of(),
                "TLSv1.2", "TLS_ECDHE_RSA_WITH_AES_256_GCM_SHA384", "RSA 2048 bit", "SHA256withRSA", 1_480, 7_300, 2);
        device("tv", "192.168.1.20", "8C:79:F5:3B:66:1A", Role.TELEVISION)
                .name("Samsung-The-Frame-55-Living-Room.lan")
                .filtering().reason("echo-reply").rtt(4_730)
                .open(8001, http("http", "Samsung Smart TV", null, "remote control API", 200, null, null))
                .open(8002, https("Samsung Smart TV", null, "remote control API", 200, null, null, tvCertificate))
                .open(8080, http("http", "Samsung Smart TV", null, "media sharing", 404, null, null))
                .open(9197, http("upnp", "Samsung Smart TV UPnP", null, "UPnP/1.0", 200, null,
                        "SHP, UPnP/1.0, Samsung UPnP SDK/1.0"))
                .os("Linux/Unix", "Samsung Tizen", 40, "heuristic",
                        "A Samsung remote control API answers on port 8001", "The network card is made by Samsung")
                .add();

        device("console", "192.168.1.21", "BC:60:A7:91:0E:5D", Role.CONSOLE)
                .name("PS5-4F2.lan")
                .filtering().reason("neighbor-table").rtt(3_120)
                .away(29.6, 29.0).away(11.6, 11.0)
                .os("Network device", "Game console", 30, "heuristic",
                        "No port answers", "The network card is made by Sony Interactive Entertainment")
                .add();

        device("sonos", "192.168.1.81", "94:9F:3E:1B:22:C7", Role.SPEAKER)
                .refusing().reason("echo-reply").rtt(5_260)
                .joined(25.5)
                .open(1400, http("http", "Sonos upnpd", "79.1", "UPnP/1.0", 200, null,
                        "Linux UPnP/1.0 Sonos/79.1-52020 (ZPS12)"))
                .open(1410, table("hiq"))
                .open(1443, tls("https", selfSigned("CN=94-9F-3E-1B-22-C7, O=Sonos, Inc.", List.of(),
                        "TLSv1.2", "TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256", "RSA 2048 bit", "SHA256withRSA", 890, 7_300)))
                .os("Linux/Unix", "Sonos speaker", 50, "heuristic",
                        "The web server says Sonos/79.1", "The network card is made by Sonos")
                .add();

        device("echo", "192.168.1.82", "FC:65:DE:42:8A:13", Role.SPEAKER)
                .filtering().reason("neighbor-table").rtt(7_810)
                .open(4070, ServiceInfo.unknown())
                .open(55442, http("http", null, null, null, 404, null, null))
                .open(55443, tls("https", issued("CN=echo-device.amazon.com", "CN=Amazon Device CA, O=Amazon.com, Inc.",
                        List.of(), "TLSv1.2", "TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256", "RSA 2048 bit",
                        "SHA256withRSA", 610, 1_825, 2)))
                .os("Network device", "Amazon Echo", 30, "heuristic", "The network card is made by Amazon")
                .add();

        device("nest", "192.168.1.83", "F4:F5:D8:C1:05:7B", Role.SPEAKER)
                .name("Google-Nest-Mini.lan")
                .refusing().reason("echo-reply").rtt(6_050)
                .joined(17)
                .open(8008, http("http", "Google Cast", null, "setup API", 404, null, null))
                .open(8009, tls("castv2", selfSigned("CN=3f9a6c1d-7b2e-4a58-9c04-d1e5f6a7b8c9", List.of(),
                        "TLSv1.2", "TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256", "RSA 2048 bit", "SHA256withRSA", 1, 2)))
                .open(8443, tls("https", selfSigned("CN=3f9a6c1d-7b2e-4a58-9c04-d1e5f6a7b8c9", List.of(),
                        "TLSv1.2", "TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256", "RSA 2048 bit", "SHA256withRSA", 1, 2)))
                .open(9000, table("cslistener"))
                .open(10001, table("scp-config"))
                .os("Linux/Unix", "Google Cast device", 45, "heuristic",
                        "Google Cast answers on ports 8008 and 8009", "The network card is made by Google")
                .add();

        device("homepod", SampleNetwork.IPV6_ONLY, "F4:5C:89:4B:7D:10", Role.SPEAKER)
                .name("HomePod-Living-Room.local")
                .filtering().reason("neighbor-table").rtt(5_540)
                .open(5000, banner("rtsp", "AirTunes rtspd", "770.8.1", "AirPlay receiver", "RTSP/1.0 200 OK"))
                .open(7000, banner("rtsp", "AirTunes rtspd", "770.8.1", "AirPlay receiver", "RTSP/1.0 200 OK"))
                .os("Apple", "audioOS", 40, "heuristic",
                        "An AirPlay receiver answers on ports 5000 and 7000", "The network card is made by Apple")
                .add();
    }

    private void cameras() {
        device("frontdoor", "192.168.1.50", "44:19:B6:5A:C3:0F", Role.CAMERA)
                .label("Front door camera")
                .refusing().reason("echo-reply").rtt(2_870)
                .listed(22, PortState.CLOSED, "conn-refused")
                .open(23, banner("telnet", "BusyBox telnetd", null, null, "(none) login:")).since(5.5)
                .open(80, http("http", "Hikvision IP camera httpd", null, null, 200, "Login", "App-webs/"))
                .open(554, banner("rtsp", "Hikvision rtspd", null, null, "RTSP/1.0 200 OK"))
                .open(8000, table("http-alt"))
                .os("Linux/Unix", "Embedded Linux (IP camera)", 45, "heuristic",
                        "The web server says App-webs/", "A video stream answers on port 554",
                        "The network card is made by Hikvision")
                .add();

        TlsInfo cameraCertificate = issued("CN=garden-cam, O=Reolink", "CN=Reolink Device CA, O=Reolink Innovation Limited",
                List.of("garden-cam"), "TLSv1.2", "TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256", "RSA 2048 bit",
                "SHA256withRSA", 777, 730, 2);
        device("garden", "192.168.1.51", "EC:71:DB:3D:92:6E", Role.CAMERA)
                .name("garden-cam.lan")
                .refusing().reason("echo-reply").rtt(8_340)
                .open(80, http("http", "nginx", null, null, 301, null, "nginx"))
                .open(443, https("nginx", null, null, 200, "Reolink", "nginx", cameraCertificate))
                .open(554, banner("rtsp", "Reolink rtspd", null, null, "RTSP/1.0 200 OK"))
                .open(1935, table("rtmp"))
                .open(9000, table("cslistener"))
                .os("Linux/Unix", "Embedded Linux (IP camera)", 45, "heuristic",
                        "A video stream answers on port 554", "The network card is made by Reolink")
                .add();
    }

    private void smartHome() {
        device("plug", "192.168.1.60", "50:C7:BF:0A:D4:71", Role.PLUG)
                .refusing().reason("echo-reply").rtt(11_200)
                .open(9999, table("abyss"), nmap("tplink-smarthome", "TP-Link HS110 smart plug", null, null))
                .os("Network device", "TP-Link smart plug", 40, "heuristic",
                        "Only port 9999 is open, as on TP-Link smart plugs", "The network card is made by TP-Link")
                .add();

        device("shelly", "192.168.1.61", "84:F3:EB:7C:2A:41", Role.PLUG)
                .name("shellyplug-s-7C2A41.lan")
                .refusing().reason("echo-reply").rtt(14_700)
                .joined(23)
                .open(80, http("http", "Mongoose httpd", "6.18", null, 200, "Shelly Plug S", "Mongoose/6.18"))
                .os("Network device", "Shelly smart plug", 45, "heuristic",
                        "The web page is titled \"Shelly Plug S\"", "The network card is made by Espressif")
                .add();

        TlsInfo hueCertificate = issued("CN=001788fffe6b21d9, O=Philips Hue, C=NL", "CN=root-bridge, O=Philips Hue, C=NL",
                List.of(), "TLSv1.2", "TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256", "EC 256 bit (secp256r1)",
                "SHA256withECDSA", 1_960, 7_660, 2);
        device("hue", "192.168.1.80", "00:17:88:6B:21:D9", Role.HUB)
                .name("Philips-hue.lan")
                .refusing().reason("echo-reply").rtt(1_950)
                .open(80, http("http", "nginx", null, "Philips Hue bridge", 200, "hue personal wireless lighting",
                        "nginx"))
                .open(443, https("nginx", null, "Philips Hue bridge", 200, "hue personal wireless lighting", "nginx",
                        hueCertificate))
                .open(8080, http("http", "nginx", null, "Philips Hue bridge", 200, null, "nginx"))
                .os("Linux/Unix", "Philips Hue bridge", 50, "heuristic",
                        "The web page is titled \"hue personal wireless lighting\"",
                        "The network card is made by Philips Lighting")
                .add();

        device("vacuum", "192.168.1.84", "78:11:DC:2E:64:A0", Role.APPLIANCE)
                .refusing().reason("echo-reply").rtt(18_900)
                .joined(12)
                .os("Network device", null, 20, "heuristic", "The network card is made by Xiaomi")
                .add();
    }

    private void newcomers() {
        device("stranger", "192.168.1.77", "9A:4E:D1:07:B3:5C", Role.UNKNOWN)
                .filtering().reason("neighbor-table").rtt(-1)
                .joined(6.5)
                .add();

        device("esp", "192.168.1.78", "30:AE:A4:4F:2A:1C", Role.APPLIANCE)
                .name("ESP-4F2A1C.lan")
                .refusing().reason("echo-reply").rtt(21_600)
                .joined(1.0)
                .open(80, http("http", "ESP-IDF httpd", null, null, 200, "ESP32 Setup", null))
                .add();

        device("thinkpad", "192.168.1.79", "54:E1:AD:6C:F0:38", Role.COMPUTER)
                .name("ThinkPad-T14s-Gen4-jordan.lan")
                .refusing().reason("echo-reply").rtt(5_880)
                .joined(0.3)
                .open(22, banner("ssh", "OpenSSH", "9.6p1", "Ubuntu 3ubuntu13.5; protocol 2.0",
                        "SSH-2.0-OpenSSH_9.6p1 Ubuntu-3ubuntu13.5"))
                .open(631, http("ipp", "CUPS", "2.4", "IPP 2.1", 200, "Home - CUPS 2.4.7", "CUPS/2.4 IPP/2.1"))
                .add();
    }

    private void departed() {
        device("worklaptop", "192.168.1.90", "98:FA:9B:23:7D:55", Role.COMPUTER)
                .name("WKS-ALEX-MORGAN-LT02.emea.corp.example.com")
                .label("Work laptop")
                .filtering().reason("neighbor-table").rtt(7_250)
                .away(29.6, 27.5).away(22.5, 16.5).away(15.9, 9.5).left(5.0)
                .listed(135, PortState.FILTERED, "no-response")
                .listed(445, PortState.FILTERED, "no-response")
                .os("Windows", null, 25, "heuristic",
                        "The name follows a company naming scheme", "No port answers, as behind a company firewall")
                .add();

        device("switch", "192.168.1.91", "98:B6:E9:5D:1A:6F", Role.CONSOLE)
                .filtering().reason("neighbor-table").rtt(9_410)
                .joined(28).left(8.5)
                .os("Network device", "Game console", 30, "heuristic",
                        "No port answers", "The network card is made by Nintendo")
                .add();

        device("guest", "192.168.1.92", "6A:D7:33:B8:0C:91", Role.PHONE)
                .refusing().reason("neighbor-table").rtt(-1)
                .joined(16.5).left(15.5)
                .add();
    }

    // Services ---------------------------------------------------------------------------------

    private static ServiceInfo table(String name) {
        return ServiceInfo.fromTable(name);
    }

    private static ServiceInfo nmap(String name, String product, String version, String extraInfo) {
        boolean probed = product != null || extraInfo != null;
        return new ServiceInfo(name, product, version, extraInfo, null, probed ? 10 : 3,
                probed ? "nmap-probed" : "nmap-table", null, Map.of());
    }

    private static ServiceInfo banner(String name, String product, String version, String extraInfo, String banner) {
        return new ServiceInfo(name, product, version, extraInfo, banner, 10, "banner", null, Map.of());
    }

    private static ServiceInfo http(String name, String product, String version, String extraInfo, int status,
                                    String title, String server) {
        return new ServiceInfo(name, product, version, extraInfo, statusLine(status), 10, "http", null,
                httpAttributes(status, title, server));
    }

    private static ServiceInfo https(String product, String version, String extraInfo, int status, String title,
                                     String server, TlsInfo certificate) {
        return new ServiceInfo("https", product, version, extraInfo, statusLine(status), 10, "tls+http", certificate,
                httpAttributes(status, title, server));
    }

    private static ServiceInfo tls(String name, TlsInfo certificate) {
        return new ServiceInfo(name, null, null, null, null, 8, "tls", certificate, Map.of());
    }

    private static String statusLine(int status) {
        String reason = switch (status) {
            case 200 -> "OK";
            case 301 -> "Moved Permanently";
            case 302 -> "Found";
            case 401 -> "Unauthorized";
            case 404 -> "Not Found";
            case 503 -> "Service Unavailable";
            default -> "";
        };
        return ("HTTP/1.1 " + status + " " + reason).trim();
    }

    private static Map<String, String> httpAttributes(int status, String title, String server) {
        Map<String, String> attributes = new LinkedHashMap<>();
        attributes.put("http.status", Integer.toString(status));
        if (title != null) {
            attributes.put("http.title", title);
        }
        if (server != null) {
            attributes.put("http.server", server);
        }
        return attributes;
    }

    // Certificates -----------------------------------------------------------------------------

    private TlsInfo selfSigned(String subject, List<String> names, String protocol, String cipherSuite,
                               String publicKey, String signature, int issuedDaysAgo, int validDays) {
        return certificate(subject, subject, names, protocol, cipherSuite, publicKey, signature, issuedDaysAgo,
                validDays, 1);
    }

    private TlsInfo issued(String subject, String issuer, List<String> names, String protocol, String cipherSuite,
                           String publicKey, String signature, int issuedDaysAgo, int validDays, int chainLength) {
        return certificate(subject, issuer, names, protocol, cipherSuite, publicKey, signature, issuedDaysAgo,
                validDays, chainLength);
    }

    private TlsInfo certificate(String subject, String issuer, List<String> names, String protocol,
                                String cipherSuite, String publicKey, String signature, int issuedDaysAgo,
                                int validDays, int chainLength) {
        Instant notBefore = now.minus(Duration.ofDays(issuedDaysAgo)).minus(Duration.ofMinutes(subject.length() * 7L));
        Instant notAfter = notBefore.plus(Duration.ofDays(validDays));
        return new TlsInfo(protocol, cipherSuite, subject, issuer, names, notBefore, notAfter, subject.equals(issuer),
                notAfter.isBefore(now), publicKey, signature, fingerprint(subject + "|" + issuer + "|" + validDays),
                chainLength);
    }

    private static String fingerprint(String seed) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(seed.getBytes(StandardCharsets.UTF_8));
            return HexFormat.ofDelimiter(":").withUpperCase().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is part of every Java runtime", e);
        }
    }

    // Builder ----------------------------------------------------------------------------------

    private Builder device(String key, String address, String mac, Role role) {
        return new Builder(key, address, mac, role);
    }

    private final class Builder {
        private final String key;
        private final String address;
        private final String mac;
        private final Role role;
        private String hostname;
        private String label;
        private String notes;
        private boolean refuses = true;
        private int silentPorts;
        private String statusReason = "echo-reply";
        private long rttMicros = -1;
        private double joinedDaysAgo = ALWAYS;
        private double leftDaysAgo;
        private final List<Away> away = new ArrayList<>();
        private final List<SamplePort> ports = new ArrayList<>();
        private final List<OsGuess> osHeuristic = new ArrayList<>();
        private final List<OsGuess> osNmap = new ArrayList<>();

        private Builder(String key, String address, String mac, Role role) {
            this.key = key;
            this.address = address;
            this.mac = mac;
            this.role = role;
        }

        Builder name(String value) {
            this.hostname = value;
            return this;
        }

        Builder label(String value) {
            this.label = value;
            return this;
        }

        Builder notes(String value) {
            this.notes = value;
            return this;
        }

        Builder refusing() {
            this.refuses = true;
            return this;
        }

        Builder filtering() {
            this.refuses = false;
            return this;
        }

        Builder silent(int count) {
            this.silentPorts = count;
            return this;
        }

        Builder reason(String value) {
            this.statusReason = value;
            return this;
        }

        Builder rtt(long micros) {
            this.rttMicros = micros;
            return this;
        }

        Builder joined(double daysAgo) {
            this.joinedDaysAgo = daysAgo;
            return this;
        }

        Builder left(double daysAgo) {
            this.leftDaysAgo = daysAgo;
            return this;
        }

        Builder away(double fromDaysAgo, double toDaysAgo) {
            away.add(new Away(fromDaysAgo, toDaysAgo));
            return this;
        }

        Builder open(int port, ServiceInfo service) {
            return open(port, service, null);
        }

        Builder open(int port, ServiceInfo service, ServiceInfo nmapService) {
            ports.add(new SamplePort(port, PortState.OPEN, "syn-ack", service, nmapService, ALWAYS, 0));
            return this;
        }

        Builder listed(int port, PortState state, String reason) {
            ports.add(new SamplePort(port, state, reason, null, null, ALWAYS, 0));
            return this;
        }

        /** The port added last has looked like this since then. */
        Builder since(double daysAgo) {
            SamplePort last = ports.removeLast();
            ports.add(new SamplePort(last.port(), last.state(), last.reason(), last.service(), last.nmapService(),
                    daysAgo, last.untilDaysAgo()));
            return this;
        }

        /** The port added last looked like this until then. */
        Builder until(double daysAgo) {
            SamplePort last = ports.removeLast();
            ports.add(new SamplePort(last.port(), last.state(), last.reason(), last.service(), last.nmapService(),
                    last.sinceDaysAgo(), daysAgo));
            return this;
        }

        Builder os(String family, String detail, int confidence, String source, String... evidence) {
            osHeuristic.add(new OsGuess(family, detail, confidence, source, List.of(evidence)));
            return this;
        }

        Builder nmapOs(String family, String detail, int confidence, String source, String... evidence) {
            osNmap.add(new OsGuess(family, detail, confidence, source, List.of(evidence)));
            return this;
        }

        void add() {
            devices.add(new SampleDevice(key, address, mac, VendorCatalog.vendorOf(mac).orElse(null), hostname, label,
                    notes, role, refuses, silentPorts, statusReason, rttMicros, joinedDaysAgo, leftDaysAgo, away, ports,
                    osHeuristic, osNmap));
        }
    }
}
