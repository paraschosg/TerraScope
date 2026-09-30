package com.terrascope.demo;

import com.terrascope.model.scan.TransportProtocol;

import java.util.BitSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Conventional service names and the sample ranking of "most common" TCP ports. The ranking is
 * TerraScope's own judgement of what is likely to be open on a home or small-office network; it is
 * not measured. Immutable, thread-safe.
 */
final class ServiceCatalog {

    static final int MAX_PORT = 65_535;

    /** Most common first. "port:name"; the name "-" means the port has no conventional name. */
    private static final String TCP_RANKING = """
            80:http 443:https 22:ssh 445:microsoft-ds 139:netbios-ssn 135:msrpc 53:domain 8080:http-proxy
            3389:ms-wbt-server 21:ftp 23:telnet 8443:https-alt 5357:wsdapi 62078:iphone-sync
            7000:afs3-fileserver 5000:upnp 8008:http 8009:ajp13 631:ipp 9100:jetdirect 515:printer 554:rtsp
            548:afp 5900:vnc 49152:- 25:smtp 110:pop3 143:imap 465:smtps 587:submission 993:imaps 995:pop3s
            1900:upnp 5060:sip 8000:http-alt 8081:blackice-icecap 8888:sun-answerbook 81:hosts2-ns
            9000:cslistener 9999:abyss 10000:snet-sensor-mgmt 111:rpcbind 2049:nfs 873:rsync 3306:mysql
            5432:postgresql 1433:ms-sql-s 88:kerberos-sec 389:ldap 636:ldapssl 1723:pptp 179:bgp 113:ident
            119:nntp 199:smux 427:svrloc 444:snpp 513:login 514:shell 543:klogin 544:kshell 646:ldp 990:ftps
            1025:NFS-or-IIS 1026:LSA-or-nterm 1027:IIS 1028:- 1029:ms-lsa 1110:nfsd-status 1720:h323q931
            1755:wms 2000:cisco-sccp 2001:dc 2121:ccproxy-ftp 2717:pn-requester 3000:ppp 3128:squid-http
            3986:mapper-ws_ethd 4899:radmin 5009:airport-admin 5051:ida-agent 5101:admdog 5190:aol
            5631:pcanywheredata 5666:nrpe 5800:vnc-http 6000:X11 6001:X11:1 6646:- 7070:realserver
            32768:filenet-tms 49153:- 49154:- 49155:- 49156:- 49157:- 7:echo 9:discard 13:daytime 26:rsftp
            5001:commplex-link 8001:vcom-tunnel 8002:teradataordbms 1400:cadkey-tablet 1410:hiq 1443:ies-lm
            1883:mqtt 8883:secure-mqtt 8096:- 8123:polipo 7680:pando-pub 5040:- 10001:scp-config 4070:tripe
            1935:rtmp 8200:trivnet1 32400:plex 5985:wsman 5986:wsmans 2869:icslap 10243:- 902:iss-realsecure
            912:apex-mesh 3268:globalcatLDAP 1194:openvpn 5061:sip-tls 1521:oracle 6379:redis 27017:mongod
            9200:wap-wsp 11211:memcache 5984:couchdb 3689:rendezvous 9090:zeus-admin 9091:xmltec-xmlmail
            9443:tungsten-https 4443:pharos 7547:cwmp 8291:- 5555:freeciv 3260:iscsi 6690:- 8088:radan-http
            8181:intermapper 9001:tor-orport 9418:git 1080:socks 1434:ms-sql-m 1494:citrix-ica 1801:msmq
            1863:msnp 2222:EtherNetIP-1 2375:docker 2376:docker 3001:nessus 3283:netassistant 3478:stun
            4000:remoteanything 4444:krb524 4567:tram 5222:xmpp-client 5269:xmpp-server 5500:hotline
            5550:sdadmind 6881:bittorrent-tracker 8010:xmpp 8086:d-s-n 8089:- 8090:opsmessaging 8099:-
            8180:- 8500:fmtp 8800:sunwebadmin 9080:glrpc 9102:jetdirect 9103:jetdirect
            """;

    private static final String TCP_NAMES = """
            1:tcpmux 17:qotd 19:chargen 20:ftp-data 37:time 42:nameserver 43:whois 49:tacacs 70:gopher
            79:finger 82:xfer 106:pop3pw 109:pop2 144:news 161:snmp 264:bgmp 280:http-mgmt 311:asip-webadmin
            464:kpasswd5 512:exec 524:ncp 563:snews 593:http-rpc-epmap 625:apple-xsrvr-admin 666:doom
            749:kerberos-adm 808:ccproxy-http 901:samba-swat 992:telnets 49000:upnp 50001:- 55442:-
            55443:- 9197:- 7676:imqbrokerd
            """;

    private static final String UDP_NAMES = """
            53:domain 67:dhcps 68:dhcpc 69:tftp 123:ntp 137:netbios-ns 138:netbios-dgm 161:snmp
            162:snmptrap 443:https 500:isakmp 514:syslog 520:route 546:dhcpv6-client 547:dhcpv6-server
            1194:openvpn 1812:radius 1900:upnp 3478:stun 3702:ws-discovery 4500:nat-t-ike 5060:sip
            5353:zeroconf 5355:llmnr 51820:wireguard 54321:-
            """;

    private static final int[] RANKED = ranked();
    private static final Map<Integer, String> TCP = names(TCP_RANKING + TCP_NAMES);
    private static final Map<Integer, String> UDP = names(UDP_NAMES);

    private ServiceCatalog() {
    }

    /** Conventional name of a port, e.g. 443/tcp → "https". */
    static Optional<String> name(int port, TransportProtocol protocol) {
        return switch (protocol) {
            case TCP -> Optional.ofNullable(TCP.get(port));
            case UDP -> Optional.ofNullable(UDP.get(port));
            case SCTP -> Optional.empty();
        };
    }

    /** The name for a table lookup: the conventional name, else "unknown". */
    static String tcpNameOrUnknown(int port) {
        return TCP.getOrDefault(port, "unknown");
    }

    /**
     * The {@code count} most common TCP ports as a set. Beyond the ranked ports the set is filled
     * with the lowest port numbers not yet in it.
     */
    static BitSet top(int count) {
        int wanted = Math.clamp(count, 1, MAX_PORT);
        BitSet ports = new BitSet(MAX_PORT + 1);
        for (int i = 0; i < RANKED.length && ports.cardinality() < wanted; i++) {
            ports.set(RANKED[i]);
        }
        for (int port = 1; ports.cardinality() < wanted; port++) {
            ports.set(port);
        }
        return ports;
    }

    private static int[] ranked() {
        String[] entries = TCP_RANKING.trim().split("\\s+");
        int[] ports = new int[entries.length];
        BitSet seen = new BitSet();
        for (int i = 0; i < entries.length; i++) {
            ports[i] = Integer.parseInt(entries[i].substring(0, entries[i].indexOf(':')));
            if (seen.get(ports[i])) {
                throw new IllegalStateException("Port ranked twice: " + ports[i]);
            }
            seen.set(ports[i]);
        }
        return ports;
    }

    private static Map<Integer, String> names(String table) {
        Map<Integer, String> names = new HashMap<>();
        for (String entry : table.trim().split("\\s+")) {
            int colon = entry.indexOf(':');
            String name = entry.substring(colon + 1);
            if (!name.equals("-")) {
                names.put(Integer.parseInt(entry.substring(0, colon)), name);
            }
        }
        return Map.copyOf(names);
    }
}
