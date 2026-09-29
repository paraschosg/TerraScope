package com.terrascope.scan.data;

import com.terrascope.scan.spec.TopPorts;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The table of well-known TCP ports that is used when nmap is not installed.
 *
 * <p>The order is the ranking behind "topN". It is a judgement of what is most likely to be open
 * on a home or small office network, not a measurement: about half of its first hundred ports
 * are also in nmap's first hundred. {@link #source()} says so.
 */
public final class BuiltinServices implements TopPorts {

    /** One port of the table. */
    public record Entry(int port, String name, String description) {
    }

    public static final List<Entry> TABLE = List.of(
            // on almost every network
            entry(80, "http", "Web server"),
            entry(443, "https", "Web server (TLS)"),
            entry(22, "ssh", "Secure Shell"),
            entry(445, "microsoft-ds", "Windows file sharing (SMB)"),
            entry(139, "netbios-ssn", "NetBIOS session service"),
            entry(135, "msrpc", "Windows RPC endpoint mapper"),
            entry(53, "domain", "DNS"),
            entry(8080, "http-alt", "Web server / proxy (alternate)"),
            entry(3389, "ms-wbt-server", "Remote Desktop (RDP)"),
            entry(21, "ftp", "File transfer"),
            entry(23, "telnet", "Telnet"),
            entry(8443, "https-alt", "Web server (TLS, alternate)"),
            entry(5357, "wsdapi", "Windows Web Services for Devices"),
            entry(62078, "iphone-sync", "Apple iOS lockdown service"),
            entry(7000, "airplay", "Apple AirPlay / AirTunes"),
            entry(5000, "upnp", "UPnP / AirPlay receiver / Synology DSM"),
            entry(8008, "http", "Chromecast and other embedded web servers"),
            entry(8009, "castv2", "Google Cast / Tomcat AJP"),
            entry(631, "ipp", "Internet Printing Protocol (CUPS)"),
            entry(9100, "jetdirect", "Raw printing (JetDirect)"),
            entry(515, "printer", "Line printer daemon (LPD)"),
            entry(554, "rtsp", "Camera / media streaming (RTSP)"),
            entry(548, "afp", "Apple Filing Protocol"),
            entry(5900, "vnc", "VNC remote desktop"),
            entry(49152, "upnp", "UPnP device description (first dynamic port)"),
            // mail
            entry(25, "smtp", "Mail transfer"),
            entry(110, "pop3", "Mail retrieval (POP3)"),
            entry(143, "imap", "Mail retrieval (IMAP)"),
            entry(465, "smtps", "Mail submission (implicit TLS)"),
            entry(587, "submission", "Mail submission"),
            entry(993, "imaps", "IMAP over TLS"),
            entry(995, "pop3s", "POP3 over TLS"),
            // routers, NAS, smart home
            entry(7547, "cwmp", "TR-069 router management"),
            entry(8291, "winbox", "MikroTik Winbox"),
            entry(8728, "routeros-api", "MikroTik API"),
            entry(10001, "ubnt-discover", "Ubiquiti device service"),
            entry(5001, "https-alt", "Synology DSM (TLS) / iperf"),
            entry(2049, "nfs", "Network File System"),
            entry(111, "rpcbind", "ONC RPC port mapper"),
            entry(873, "rsync", "rsync daemon"),
            entry(3689, "daap", "iTunes / music sharing"),
            entry(32400, "plex", "Plex Media Server"),
            entry(8096, "jellyfin", "Jellyfin / Emby media server"),
            entry(8200, "dlna", "DLNA media server"),
            entry(8123, "home-assistant", "Home Assistant"),
            entry(1883, "mqtt", "MQTT broker"),
            entry(8883, "secure-mqtt", "MQTT broker (TLS)"),
            entry(1880, "node-red", "Node-RED"),
            entry(9091, "transmission", "Transmission web interface"),
            entry(5555, "adb", "Android Debug Bridge over TCP"),
            entry(8081, "http-alt", "Web server (alternate)"),
            entry(8000, "http-alt", "Web server (alternate)"),
            entry(8888, "http-alt", "Web server (alternate)"),
            entry(81, "http-alt", "Web server (alternate), many IP cameras"),
            entry(9000, "http-alt", "Web server (alternate) / Portainer"),
            entry(9090, "http-alt", "Web admin consoles / Prometheus"),
            entry(9443, "https-alt", "Web admin consoles (TLS)"),
            entry(10000, "webmin", "Webmin"),
            entry(4443, "https-alt", "Web server (TLS, alternate)"),
            // Windows extras
            entry(5985, "winrm", "Windows Remote Management (HTTP)"),
            entry(5986, "winrms", "Windows Remote Management (HTTPS)"),
            entry(2869, "icslap", "Windows UPnP / SSDP event notification"),
            entry(10243, "wmp-sharing", "Windows Media Player network sharing"),
            entry(5040, "cdpsvc", "Windows Connected Devices Platform"),
            entry(1025, "msrpc-dyn", "Windows RPC (legacy dynamic port)"),
            entry(49664, "msrpc-dyn", "Windows RPC dynamic port"),
            entry(49665, "msrpc-dyn", "Windows RPC dynamic port"),
            entry(49666, "msrpc-dyn", "Windows RPC dynamic port"),
            entry(49667, "msrpc-dyn", "Windows RPC dynamic port"),
            entry(902, "vmware-auth", "VMware authentication daemon"),
            entry(912, "vmware-auth", "VMware authorization service"),
            // directory, VPN, voice
            entry(88, "kerberos", "Kerberos"),
            entry(389, "ldap", "LDAP"),
            entry(636, "ldaps", "LDAP over TLS"),
            entry(3268, "globalcat", "Active Directory global catalog"),
            entry(1723, "pptp", "PPTP VPN"),
            entry(1194, "openvpn", "OpenVPN (TCP mode)"),
            entry(5060, "sip", "SIP telephony"),
            entry(5061, "sips", "SIP over TLS"),
            entry(1720, "h323", "H.323 call signalling"),
            entry(2000, "sccp", "Cisco SCCP"),
            entry(179, "bgp", "Border Gateway Protocol"),
            // databases and servers
            entry(3306, "mysql", "MySQL / MariaDB"),
            entry(5432, "postgresql", "PostgreSQL"),
            entry(1433, "ms-sql-s", "Microsoft SQL Server"),
            entry(1521, "oracle", "Oracle database listener"),
            entry(6379, "redis", "Redis"),
            entry(27017, "mongodb", "MongoDB"),
            entry(9200, "elasticsearch", "Elasticsearch / OpenSearch HTTP"),
            entry(11211, "memcached", "memcached"),
            entry(5984, "couchdb", "CouchDB"),
            entry(5672, "amqp", "AMQP broker (RabbitMQ)"),
            entry(15672, "rabbitmq-mgmt", "RabbitMQ management"),
            entry(9092, "kafka", "Apache Kafka"),
            entry(2181, "zookeeper", "Apache ZooKeeper"),
            entry(2375, "docker", "Docker API (unencrypted)"),
            entry(2376, "docker-tls", "Docker API (TLS)"),
            entry(6443, "kubernetes", "Kubernetes API server"),
            // developer machines
            entry(3000, "http-dev", "Development web server (Node, Grafana)"),
            entry(5173, "http-dev", "Vite development server"),
            entry(4200, "http-dev", "Angular development server"),
            entry(8082, "http-alt", "Web server (alternate)"),
            entry(2222, "ssh-alt", "Secure Shell (alternate)"),
            entry(5901, "vnc-1", "VNC display 1"),
            entry(5800, "vnc-http", "VNC over HTTP"),
            entry(6000, "x11", "X Window System"),
            entry(3283, "apple-remote", "Apple Remote Desktop"),
            entry(4899, "radmin", "Radmin remote administration"),
            // proxies, games, peer to peer
            entry(1080, "socks", "SOCKS proxy"),
            entry(3128, "squid-http", "Squid proxy"),
            entry(8118, "privoxy", "Privoxy"),
            entry(9050, "tor-socks", "Tor SOCKS proxy"),
            entry(25565, "minecraft", "Minecraft server"),
            entry(27015, "steam", "Steam / Source engine"),
            entry(6881, "bittorrent", "BitTorrent"),
            entry(51413, "bittorrent", "BitTorrent (Transmission default)"),
            entry(5222, "xmpp-client", "XMPP client"),
            entry(3478, "stun", "STUN / TURN"),
            // classics
            entry(990, "ftps", "FTP over TLS"),
            entry(992, "telnets", "Telnet over TLS"),
            entry(119, "nntp", "Usenet news"),
            entry(113, "ident", "Ident"),
            entry(79, "finger", "Finger"),
            entry(37, "time", "Time protocol"),
            entry(513, "login", "rlogin"),
            entry(514, "shell", "rsh"),
            entry(427, "svrloc", "Service Location Protocol"),
            entry(8834, "nessus", "Nessus web interface"));

    private static final Map<Integer, Entry> BY_PORT = new HashMap<>();

    static {
        for (Entry entry : TABLE) {
            BY_PORT.putIfAbsent(entry.port(), entry);
        }
    }

    private static Entry entry(int port, String name, String description) {
        return new Entry(port, name, description);
    }

    /** The conventional service name of a TCP port, or null when the table does not list it. */
    public static String nameOf(int port) {
        Entry entry = BY_PORT.get(port);
        return entry == null ? null : entry.name();
    }

    /** The table row of a TCP port, or null. */
    public static Entry entry(int port) {
        return BY_PORT.get(port);
    }

    /**
     * The table in its ranking order. When more ports are asked for than the table lists, the
     * result is filled up with the remaining ports in ascending order.
     */
    @Override
    public int[] topTcp(int count) {
        if (count < 1) {
            throw new IllegalArgumentException("count must be positive");
        }
        Set<Integer> ports = new LinkedHashSet<>();
        for (Entry entry : TABLE) {
            if (ports.size() >= count) {
                break;
            }
            ports.add(entry.port());
        }
        for (int port = 1; port <= 65_535 && ports.size() < count; port++) {
            ports.add(port);
        }
        return ports.stream().mapToInt(Integer::intValue).toArray();
    }

    @Override
    public String source() {
        return "TerraScope's built-in table of " + BY_PORT.size() + " ports (ranked by judgement, not measured)";
    }
}
