package com.terrascope.demo;

import com.terrascope.demo.Payloads.DnsRecord;

import java.util.ArrayList;
import java.util.List;
import java.util.PriorityQueue;
import java.util.SplittableRandom;

/**
 * An endless, deterministic stream of the traffic this computer would see on the sample network:
 * complete conversations built byte by byte, interleaved the way real traffic is, in bursts. The
 * same seed, start time and profile always give the same packets. Not thread-safe.
 */
final class SampleTraffic {

    /** One captured frame. {@code order} keeps frames with equal timestamps in a stable order. */
    record Frame(long timestampNanos, byte[] bytes, long order) implements Comparable<Frame> {
        @Override
        public int compareTo(Frame other) {
            int byTime = Long.compare(timestampNanos, other.timestampNanos);
            return byTime != 0 ? byTime : Long.compare(order, other.order);
        }
    }

    /** What the user of the computer is doing while the capture runs. */
    enum Profile {
        /** A bit of everything. */
        EVERYDAY(1_000, 500),
        /** Mostly web pages. */
        BROWSING(1_700, 800),
        /** A large copy to the storage device, little else. */
        BACKUP(2_000, 900),
        /** Video over QUIC. */
        STREAMING(2_100, 900),
        /** Nobody at the keyboard: only what devices say by themselves. */
        QUIET(30_000, 700),
        /** A virtual adapter: announcements of this computer only. */
        VIRTUAL(0, 4_000);

        private final int activityGapMillis;
        private final int chatterGapMillis;

        Profile(int activityGapMillis, int chatterGapMillis) {
            this.activityGapMillis = activityGapMillis;
            this.chatterGapMillis = chatterGapMillis;
        }
    }

    /**
     * Something with an address.
     *
     * @param mac  the hardware address frames from it carry here: its own on the local network,
     *             the router's for everything beyond
     * @param ttl  time to live of its packets when they arrive here
     */
    private static final class Station {
        final String name;
        final byte[] mac;
        final byte[] ip;
        final byte[] ip6;
        final int ttl;
        final long rttNanos;
        int identification;

        Station(String name, String mac, String ip, String ip6, int ttl, long rttMicros, int identification) {
            this.name = name;
            this.mac = Mac.bytes(mac);
            this.ip = Ipv4.bytes(ip);
            this.ip6 = ip6 == null ? null : Ipv6.bytes(ip6);
            this.ttl = ttl;
            this.rttNanos = rttMicros * 1_000;
            this.identification = identification;
        }
    }

    private record Site(String name, String address, int rttMillis) {
    }

    private static final List<Site> SITES = List.of(
            new Site("www.google.com", "142.250.74.36", 14),
            new Site("fonts.gstatic.com", "142.250.74.67", 14),
            new Site("www.youtube.com", "142.250.186.78", 15),
            new Site("i.ytimg.com", "142.250.185.118", 15),
            new Site("github.com", "140.82.121.4", 21),
            new Site("api.github.com", "140.82.121.6", 21),
            new Site("avatars.githubusercontent.com", "185.199.108.133", 12),
            new Site("outlook.office365.com", "52.97.183.162", 24),
            new Site("login.microsoftonline.com", "20.190.160.20", 26),
            new Site("teams.microsoft.com", "52.113.194.132", 23),
            new Site("www.bbc.co.uk", "151.101.0.81", 11),
            new Site("static.files.bbci.co.uk", "151.101.64.81", 11),
            new Site("en.wikipedia.org", "185.15.59.224", 18),
            new Site("upload.wikimedia.org", "185.15.59.240", 18),
            new Site("cdn.jsdelivr.net", "104.16.85.20", 9),
            new Site("edgeapi.slack.com", "18.158.120.9", 17),
            new Site("api.spotify.com", "35.186.224.24", 16),
            new Site("www.cloudflare.com", "104.16.123.96", 9));

    private static final List<Site> VIDEO_SITES = List.of(
            new Site("rr3---sn-4g5e6nsz.googlevideo.com", "172.217.133.72", 13),
            new Site("www.youtube.com", "142.250.186.78", 15),
            new Site("play.google.com", "142.250.185.206", 14));

    private static final byte[] BROADCAST_MAC = Mac.bytes(Mac.BROADCAST);
    private static final byte[] ZERO_MAC = new byte[6];
    private static final byte[] MDNS_MAC = Mac.bytes("01:00:5E:00:00:FB");
    private static final byte[] MDNS6_MAC = Mac.bytes("33:33:00:00:00:FB");
    private static final byte[] SSDP_MAC = Mac.bytes("01:00:5E:7F:FF:FA");
    private static final byte[] LLMNR_MAC = Mac.bytes("01:00:5E:00:00:FC");
    private static final byte[] IGMP_MAC = Mac.bytes("01:00:5E:00:00:16");
    private static final byte[] ALL_NODES_MAC = Mac.bytes("33:33:00:00:00:01");
    private static final byte[] MDNS_IP = Ipv4.bytes("224.0.0.251");
    private static final byte[] SSDP_IP = Ipv4.bytes("239.255.255.250");
    private static final byte[] LLMNR_IP = Ipv4.bytes("224.0.0.252");
    private static final byte[] BROADCAST_IP = Ipv4.bytes("255.255.255.255");
    private static final byte[] ANY_IP = Ipv4.bytes("0.0.0.0");
    private static final byte[] MDNS_IP6 = Ipv6.bytes("ff02::fb");
    private static final byte[] ALL_NODES_IP6 = Ipv6.bytes("ff02::1");
    private static final byte[] PING_DATA = Payloads.text("abcdefghijklmnopqrstuvwabcdefghi");

    private static final String BROWSER =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) "
                    + "Chrome/129.0.0.0 Safari/537.36 Edg/129.0.0.0";

    private static final int MSS = 1_460;
    private static final long MILLI = 1_000_000L;
    private static final long MICRO = 1_000L;

    private final SplittableRandom random;
    private final Profile profile;
    private final PriorityQueue<Frame> pending = new PriorityQueue<>();
    private final Station me;
    private final Station virtualMe;
    private final Station router;
    private final Station storage;
    private final Station printer;
    private final Station pi;
    private final Station television;
    private final Station macbook;
    private final Station phone;
    private final Station hue;
    private final Station nest;
    private final Station esp;
    private final Station camera;
    private final Station laptop;
    private long order;
    private long nextActivity;
    private long nextChatter;
    private long busyUntil;
    private int nextPort;
    private int pingSequence = 1;
    private int prelude;

    /**
     * @param startNanos timestamp of the first moment of the capture, nanoseconds since the epoch
     */
    SampleTraffic(long seed, long startNanos, Profile profile) {
        this.random = new SplittableRandom(seed);
        this.profile = profile;
        this.me = new Station("desk-pc", SampleNetwork.THIS_MAC, SampleNetwork.THIS_COMPUTER,
                SampleNetwork.THIS_LINK_LOCAL, 128, 40, 0x4A10 + random.nextInt(0x2000));
        this.virtualMe = new Station("desk-pc", SampleNetwork.VIRTUAL_MAC, SampleNetwork.VIRTUAL_ADDRESS,
                "fe80::215:5dff:fe3b:7a01", 128, 40, 0x1000 + random.nextInt(0x2000));
        this.router = lan("fritz.box", SampleNetwork.GATEWAY_MAC, SampleNetwork.GATEWAY,
                SampleNetwork.GATEWAY_LINK_LOCAL, 1_840);
        this.storage = lan("diskstation", "00:11:32:C4:8A:2F", SampleNetwork.NAS, null, 640);
        this.printer = lan("printer", "00:80:77:3A:5F:1C", SampleNetwork.PRINTER, null, 3_950);
        this.pi = lan("raspberrypi", "DC:A6:32:1E:77:C8", SampleNetwork.PI, null, 910);
        this.television = lan("tv", "8C:79:F5:3B:66:1A", "192.168.1.20", null, 4_730);
        this.macbook = lan("macbook", "F0:18:98:4D:A2:07", "192.168.1.43", "fe80::1c3a:7bff:fe4d:a207", 6_420);
        this.phone = lan("iphone", "DA:A1:19:3F:6C:02", "192.168.1.45", "fe80::d8a1:19ff:fe3f:6c02", 48_300);
        this.hue = lan("hue", "00:17:88:6B:21:D9", "192.168.1.80", null, 1_950);
        this.nest = lan("nest", "F4:F5:D8:C1:05:7B", "192.168.1.83", null, 6_050);
        this.esp = lan("esp", "30:AE:A4:4F:2A:1C", "192.168.1.78", null, 21_600);
        this.camera = lan("camera", "44:19:B6:5A:C3:0F", "192.168.1.50", null, 2_870);
        this.laptop = lan("laptop", "D4:BE:D9:88:13:F4", "192.168.1.44", null, 9_870);
        this.nextPort = 49_700 + random.nextInt(4_000);
        this.nextActivity = startNanos + 40 * MILLI;
        this.nextChatter = startNanos + 5 * MILLI;
    }

    /** The next frame in time order. Never runs out. */
    Frame next() {
        while (pending.isEmpty() || Math.min(nextActivity, nextChatter) <= pending.peek().timestampNanos()) {
            if (nextChatter <= nextActivity) {
                chatter(nextChatter);
                nextChatter += exponential(profile.chatterGapMillis) * MILLI + 1;
            } else {
                activity(nextActivity);
                nextActivity += activityGap();
            }
        }
        return pending.poll();
    }

    // What happens -----------------------------------------------------------------------------

    /**
     * The first seconds show one of everything, so that a capture is never dull at the start;
     * afterwards chance decides.
     */
    private void activity(long at) {
        if (profile == Profile.VIRTUAL) {
            return;
        }
        if (prelude < 12 && profile != Profile.QUIET) {
            switch (prelude++) {
                case 0 -> webPage(at, 2);
                case 1 -> plainWeb(at, true);
                case 2 -> ping(at, router, 4);
                case 3 -> quicStream(at, 40);
                case 4 -> refusedConnection(at);
                case 5 -> missingName(at);
                case 6 -> lossyDownload(at);
                case 7 -> plainWeb(at, false);
                case 8 -> secureShell(at);
                case 9 -> printerProbe(at);
                case 10 -> storageCopy(at, 180, true);
                default -> webPage(at, 3);
            }
            return;
        }
        int pick = random.nextInt(100);
        switch (profile) {
            case BROWSING -> {
                if (pick < 62) {
                    webPage(at, 2 + random.nextInt(4));
                } else if (pick < 80) {
                    quicStream(at, 20 + random.nextInt(60));
                } else if (pick < 90) {
                    plainWeb(at, random.nextInt(3) > 0);
                } else if (pick < 95) {
                    lossyDownload(at);
                } else {
                    missingName(at);
                }
            }
            case BACKUP -> {
                if (pick < 70) {
                    storageCopy(at, 250 + random.nextInt(500), random.nextInt(6) == 0);
                } else if (pick < 90) {
                    keepAlive(at);
                } else {
                    webPage(at, 1);
                }
            }
            case STREAMING -> {
                if (pick < 72) {
                    quicStream(at, 120 + random.nextInt(260));
                } else if (pick < 90) {
                    webPage(at, 1 + random.nextInt(2));
                } else {
                    keepAlive(at);
                }
            }
            case QUIET -> keepAlive(at);
            default -> {
                if (pick < 40) {
                    webPage(at, 1 + random.nextInt(4));
                } else if (pick < 54) {
                    quicStream(at, 20 + random.nextInt(90));
                } else if (pick < 66) {
                    keepAlive(at);
                } else if (pick < 74) {
                    plainWeb(at, random.nextInt(4) > 0);
                } else if (pick < 81) {
                    storageCopy(at, 60 + random.nextInt(240), random.nextInt(8) == 0);
                } else if (pick < 85) {
                    secureShell(at);
                } else if (pick < 89) {
                    ping(at, random.nextBoolean() ? router : storage, 4);
                } else if (pick < 92) {
                    refusedConnection(at);
                } else if (pick < 95) {
                    printerProbe(at);
                } else if (pick < 98) {
                    lossyDownload(at);
                } else {
                    missingName(at);
                }
            }
        }
    }

    /** Activity comes in busy stretches and lulls. */
    private long activityGap() {
        if (profile == Profile.VIRTUAL) {
            return 3_600_000 * MILLI;
        }
        if (prelude < 12 && profile != Profile.QUIET) {
            return (250 + random.nextInt(500)) * MILLI;
        }
        if (nextActivity > busyUntil && random.nextInt(4) == 0) {
            busyUntil = nextActivity + (2_000 + random.nextInt(5_000)) * MILLI;
        }
        boolean busy = nextActivity < busyUntil;
        int mean = busy ? profile.activityGapMillis / 3 : profile.activityGapMillis * 3 / 2;
        return exponential(Math.max(40, mean)) * MILLI + 1;
    }

    private void chatter(long at) {
        if (profile == Profile.VIRTUAL) {
            virtualChatter(at);
            return;
        }
        int pick = random.nextInt(100);
        if (pick < 20) {
            addressResolution(at);
        } else if (pick < 44) {
            multicastNames(at);
        } else if (pick < 62) {
            deviceAnnouncement(at);
        } else if (pick < 70) {
            serviceSearch(at);
        } else if (pick < 76) {
            routerAdvertisement(at);
        } else if (pick < 81) {
            timeSync(at);
        } else if (pick < 85) {
            groupReport(at);
        } else if (pick < 89) {
            localNameQuery(at);
        } else if (pick < 92) {
            addressLease(at);
        } else if (pick < 94) {
            brokenAnnouncement(at);
        } else {
            neighbourDiscovery(at);
        }
    }

    // Conversations over TCP -------------------------------------------------------------------

    private void webPage(long at, int connections) {
        long clock = at;
        for (int i = 0; i < connections; i++) {
            Site site = SITES.get(random.nextInt(SITES.size()));
            clock = lookup(clock, site.name(), Payloads.DNS_A, site.address());
            if (random.nextInt(3) == 0) {
                lookup(clock + 300 * MICRO, site.name(), Payloads.DNS_HTTPS, null);
            }
            secureSession(clock + (1 + random.nextInt(4)) * MILLI, remote(site), site.name(), 443,
                    1 + random.nextInt(3), 2 + random.nextInt(24), random.nextInt(10));
            clock += (15 + random.nextInt(160)) * MILLI;
        }
    }

    /** A connection that is already open elsewhere would not be seen from its start: keep it short. */
    private void keepAlive(long at) {
        Site site = SITES.get(random.nextInt(SITES.size()));
        secureSession(at, remote(site), site.name(), 443, 1, 1, 9);
    }

    /**
     * @param exchanges requests the client sends
     * @param records   application-data records of the largest answer
     * @param ending    0 = reset by the client, 1..4 = closed properly, else left open
     */
    private void secureSession(long at, Station server, String serverName, int port, int exchanges, int records,
                               int ending) {
        Dialogue dialogue = new Dialogue(at, me, server, port);
        dialogue.open();
        dialogue.client(Payloads.tlsClientHello(serverName, random));
        dialogue.serverAcknowledges();
        dialogue.server(Payloads.tlsServerHello(random, 1_000 + random.nextInt(320)));
        dialogue.server(Payloads.tlsApplicationData(random, TLS_FULL));
        dialogue.server(Payloads.tlsApplicationData(random, 280 + random.nextInt(700)));
        dialogue.clientAcknowledges();
        dialogue.client(concat(Payloads.tlsChangeCipherSpec(), Payloads.tlsApplicationData(random, 53)));
        for (int exchange = 0; exchange < exchanges; exchange++) {
            dialogue.client(Payloads.tlsApplicationData(random, 80 + random.nextInt(520)));
            dialogue.pause(dialogue.roundTrip() + (2 + random.nextInt(60)) * MILLI);
            int count = exchange == 0 ? records : 1 + random.nextInt(Math.max(1, records));
            for (int record = 0; record < count; record++) {
                boolean last = record == count - 1;
                dialogue.server(Payloads.tlsApplicationData(random, last ? 60 + random.nextInt(1_200) : TLS_FULL));
            }
            dialogue.clientAcknowledges();
            dialogue.pause((40 + random.nextInt(700)) * MILLI);
        }
        if (ending == 0) {
            dialogue.clientResets();
        } else if (ending <= 4) {
            dialogue.client(Payloads.tlsEncryptedAlert(random));
            dialogue.close();
        }
        dialogue.publish();
    }

    private static final int TLS_FULL = Payloads.TLS_RECORD_LIMIT;

    /** A download in which one segment arrives late: a duplicate acknowledgement, then the missing data. */
    private void lossyDownload(long at) {
        Site site = SITES.get(random.nextInt(SITES.size()));
        long clock = lookup(at, site.name(), Payloads.DNS_A, site.address());
        Dialogue dialogue = new Dialogue(clock + 2 * MILLI, me, remote(site), 443);
        dialogue.open();
        dialogue.client(Payloads.tlsClientHello(site.name(), random));
        dialogue.serverAcknowledges();
        dialogue.server(Payloads.tlsServerHello(random, 1_100));
        dialogue.server(Payloads.tlsApplicationData(random, 900));
        dialogue.clientAcknowledges();
        dialogue.client(concat(Payloads.tlsChangeCipherSpec(), Payloads.tlsApplicationData(random, 53)));
        dialogue.client(Payloads.tlsApplicationData(random, 310));
        dialogue.pause(dialogue.roundTrip() + 12 * MILLI);
        dialogue.server(Payloads.tlsApplicationData(random, TLS_FULL));
        dialogue.server(Payloads.tlsApplicationData(random, TLS_FULL));
        dialogue.clientAcknowledges();
        dialogue.serverWithLateSegment(Payloads.tlsApplicationData(random, TLS_FULL),
                Payloads.tlsApplicationData(random, TLS_FULL), Payloads.tlsApplicationData(random, 700));
        dialogue.pause(30 * MILLI);
        dialogue.clientRepeatsAfterSilence(Payloads.tlsApplicationData(random, 240));
        dialogue.server(Payloads.tlsApplicationData(random, 420));
        dialogue.clientAcknowledges();
        dialogue.client(Payloads.tlsEncryptedAlert(random));
        dialogue.close();
        dialogue.publish();
    }

    /** Plain HTTP: the pages of local devices and the connectivity checks of the operating system. */
    private void plainWeb(long at, boolean found) {
        int pick = random.nextInt(4);
        Station server;
        String host;
        String path;
        String type;
        byte[] body;
        String software;
        long clock = at;
        if (!found) {
            server = printer;
            host = SampleNetwork.PRINTER;
            path = random.nextBoolean() ? "/favicon.ico" : "/general/reports.html";
            type = "text/html";
            body = Payloads.htmlPage("404 Not Found", 320);
            software = "debut/1.30";
        } else if (pick == 0) {
            server = remote(new Site("www.msftconnecttest.com", "23.200.156.40", 19));
            host = "www.msftconnecttest.com";
            path = "/connecttest.txt";
            type = "text/plain";
            body = Payloads.text("Microsoft Connect Test");
            software = "Microsoft-IIS/10.0";
            clock = lookup(at, host, Payloads.DNS_A, "23.200.156.40");
        } else if (pick == 1) {
            server = printer;
            host = SampleNetwork.PRINTER;
            path = "/general/status.html";
            type = "text/html";
            body = Payloads.htmlPage("Brother HL-L2350DW series", 3_400 + random.nextInt(2_400));
            software = "debut/1.30";
        } else if (pick == 2) {
            server = pi;
            host = "raspberrypi.lan";
            path = "/admin/api.php?summaryRaw";
            type = "application/json";
            body = Payloads.text("{\"domains_being_blocked\":164293,\"dns_queries_today\":"
                    + (18_000 + random.nextInt(9_000)) + ",\"ads_blocked_today\":" + (2_100 + random.nextInt(900))
                    + ",\"ads_percentage_today\":11.8,\"unique_clients\":23,\"status\":\"enabled\"}");
            software = "lighttpd/1.4.69";
            clock = lookup(at, host, Payloads.DNS_A, SampleNetwork.PI);
        } else {
            server = storage;
            host = "diskstation.lan:5000";
            path = "/webapi/entry.cgi?api=SYNO.Core.System.Utilization&version=1&method=get";
            type = "application/json";
            body = Payloads.text("{\"data\":{\"cpu\":{\"user_load\":" + random.nextInt(30)
                    + ",\"system_load\":" + random.nextInt(9) + "},\"memory\":{\"real_usage\":"
                    + (20 + random.nextInt(40)) + "}},\"success\":true}");
            software = "nginx";
            clock = lookup(at, "diskstation.lan", Payloads.DNS_A, SampleNetwork.NAS);
        }
        int port = server == storage ? 5_000 : 80;
        Dialogue dialogue = new Dialogue(clock + MILLI, me, server, port);
        dialogue.open();
        dialogue.client(Payloads.httpRequest("GET", path, host, BROWSER,
                type.equals("application/json") ? "application/json, text/plain, */*" : "text/html,*/*;q=0.8"));
        dialogue.pause(dialogue.roundTrip() + (3 + random.nextInt(40)) * MILLI);
        dialogue.server(found
                ? Payloads.httpResponse(200, "OK", software, type, body)
                : Payloads.httpResponse(404, "Not Found", software, type, body));
        dialogue.clientAcknowledges();
        dialogue.pause((20 + random.nextInt(200)) * MILLI);
        dialogue.close();
        dialogue.publish();
    }

    /** A copy to or from the storage device over TLS; now and then the device asks for a pause. */
    private void storageCopy(long at, int segments, boolean pauses) {
        long clock = lookup(at, "diskstation.lan", Payloads.DNS_A, SampleNetwork.NAS);
        Dialogue dialogue = new Dialogue(clock + MILLI, me, storage, 5_001);
        dialogue.open();
        dialogue.client(Payloads.tlsClientHello("diskstation.lan", random));
        dialogue.serverAcknowledges();
        dialogue.server(Payloads.tlsServerHello(random, 1_180));
        dialogue.server(Payloads.tlsApplicationData(random, 1_340));
        dialogue.clientAcknowledges();
        dialogue.client(concat(Payloads.tlsChangeCipherSpec(), Payloads.tlsApplicationData(random, 53)));
        dialogue.client(Payloads.tlsApplicationData(random, 420));
        dialogue.pause(dialogue.roundTrip() + 4 * MILLI);
        dialogue.server(Payloads.tlsApplicationData(random, 310));
        dialogue.clientAcknowledges();
        boolean upload = random.nextInt(3) > 0;
        for (int sent = 0; sent < segments; sent += 8) {
            for (int i = 0; i < 8 && sent + i < segments; i++) {
                if (upload) {
                    dialogue.clientStreams(Payloads.tlsApplicationData(random, TLS_FULL));
                } else {
                    dialogue.server(Payloads.tlsApplicationData(random, TLS_FULL));
                }
            }
            if (upload) {
                dialogue.serverAcknowledges();
                if (pauses && sent == 64) {
                    dialogue.serverClosesWindow((300 + random.nextInt(500)) * MILLI);
                }
            } else {
                dialogue.clientAcknowledges();
            }
            dialogue.pause(random.nextInt(900) * MICRO);
        }
        dialogue.client(Payloads.tlsEncryptedAlert(random));
        dialogue.close();
        dialogue.publish();
    }

    private void secureShell(long at) {
        Dialogue dialogue = new Dialogue(at, me, pi, 22);
        dialogue.open();
        dialogue.pause(dialogue.roundTrip() + 9 * MILLI);
        dialogue.server(Payloads.sshBanner("OpenSSH_9.2p1 Debian-2+deb12u3"));
        dialogue.client(Payloads.sshBanner("OpenSSH_for_Windows_9.5"));
        dialogue.client(Payloads.sshKeyExchangeInit(random));
        dialogue.pause(dialogue.roundTrip());
        dialogue.server(Payloads.sshKeyExchangeInit(random));
        dialogue.client(Payloads.sshEncrypted(random, 48));
        dialogue.pause(dialogue.roundTrip() + 11 * MILLI);
        dialogue.server(Payloads.sshEncrypted(random, 1_100));
        dialogue.client(Payloads.sshEncrypted(random, 16));
        dialogue.client(Payloads.sshEncrypted(random, 44));
        dialogue.pause(dialogue.roundTrip());
        dialogue.server(Payloads.sshEncrypted(random, 44));
        int keystrokes = 6 + random.nextInt(30);
        for (int i = 0; i < keystrokes; i++) {
            dialogue.pause((70 + random.nextInt(320)) * MILLI);
            dialogue.client(Payloads.sshEncrypted(random, 36));
            dialogue.pause(dialogue.roundTrip());
            dialogue.server(Payloads.sshEncrypted(random, 36 + 8 * random.nextInt(random.nextInt(8) == 0 ? 60 : 3)));
            dialogue.clientAcknowledges();
        }
        dialogue.close();
        dialogue.publish();
    }

    /** A connection attempt to a port nothing listens on. */
    private void refusedConnection(long at) {
        Station target = random.nextBoolean() ? storage : camera;
        Dialogue dialogue = new Dialogue(at, me, target, target == storage ? 23 : 22);
        dialogue.refused();
        dialogue.publish();
    }

    // Conversations over UDP and below ---------------------------------------------------------

    /**
     * A name lookup at the router.
     *
     * @param address the answer; null = the name exists but has no record of this type
     * @return the moment the answer has arrived
     */
    private long lookup(long at, String name, int type, String address) {
        int id = random.nextInt(0x10000);
        int port = 50_000 + random.nextInt(14_000);
        udp(at, me, router, port, 53, Payloads.dnsQuery(id, name, type));
        long answered = at + router.rttNanos + (1 + random.nextInt(18)) * MILLI;
        List<DnsRecord> answers = address == null
                ? List.of()
                : List.of(new DnsRecord(name, Payloads.DNS_A, 60 + random.nextInt(240), Ipv4.bytes(address)));
        List<DnsRecord> authority = address == null
                ? List.of(new DnsRecord(parent(name), Payloads.DNS_SOA, 900,
                        Payloads.dnsAuthority("ns1." + parent(name), "hostmaster." + parent(name), 2_026_092_901L)))
                : List.of();
        udp(answered, router, me, 53, port, Payloads.dnsResponse(id, name, type, 0, answers, authority));
        return answered;
    }

    /** Windows looks for a proxy configuration under a name that does not exist. */
    private void missingName(long at) {
        String name = random.nextBoolean() ? "wpad.lan" : "isatap.lan";
        int id = random.nextInt(0x10000);
        int port = 50_000 + random.nextInt(14_000);
        udp(at, me, router, port, 53, Payloads.dnsQuery(id, name, Payloads.DNS_A));
        List<DnsRecord> authority = List.of(new DnsRecord("lan", Payloads.DNS_SOA, 10,
                Payloads.dnsAuthority("fritz.box", "admin.fritz.box", 1_727_000_000L)));
        udp(at + router.rttNanos + 2 * MILLI, router, me, 53, port,
                Payloads.dnsResponse(id, name, Payloads.DNS_A, 3, List.of(), authority));
    }

    private void quicStream(long at, int datagrams) {
        Site site = random.nextInt(3) == 0
                ? SITES.get(random.nextInt(4))
                : VIDEO_SITES.get(random.nextInt(VIDEO_SITES.size()));
        long clock = lookup(at, site.name(), Payloads.DNS_A, site.address());
        lookup(at + 200 * MICRO, site.name(), Payloads.DNS_HTTPS, null);
        Station server = remote(site);
        int port = 50_000 + random.nextInt(14_000);
        byte[] first = Payloads.randomBytes(random, 8);
        byte[] serverId = Payloads.randomBytes(random, 8);
        clock += 2 * MILLI;
        udp(clock, me, server, port, 443, Payloads.quicClientInitial(first, random));
        clock += server.rttNanos + 3 * MILLI;
        udp(clock, server, me, 443, port, Payloads.quicServerInitial(serverId, random));
        clock += 180 * MICRO;
        udp(clock, server, me, 443, port, Payloads.quicHandshake(new byte[0], serverId, 1_250, random));
        clock += 120 * MICRO;
        udp(clock, server, me, 443, port, Payloads.quicHandshake(new byte[0], serverId, 640, random));
        clock += 900 * MICRO;
        udp(clock, me, server, port, 443, Payloads.quicHandshake(serverId, new byte[0], 84, random));
        clock += 300 * MICRO;
        udp(clock, me, server, port, 443, Payloads.quicProtected(serverId, 120 + random.nextInt(500), random));
        clock += server.rttNanos + 8 * MILLI;
        for (int i = 0; i < datagrams; i++) {
            boolean last = i == datagrams - 1;
            udp(clock, server, me, 443, port,
                    Payloads.quicProtected(new byte[0], last ? 90 + random.nextInt(900) : 1_250, random));
            clock += (30 + random.nextInt(260)) * MICRO;
            if (i % 8 == 7 || last) {
                udp(clock, me, server, port, 443, Payloads.quicProtected(serverId, 33 + random.nextInt(12), random));
                clock += random.nextInt(14) * MILLI;
            }
        }
    }

    private void ping(long at, Station target, int count) {
        long clock = at;
        int identifier = 1;
        for (int i = 0; i < count; i++) {
            int sequence = pingSequence++;
            byte[] request = Frames.icmpEcho(8, identifier, sequence, PING_DATA);
            ip(clock, me, target, Frames.PROTOCOL_ICMP, request);
            byte[] reply = Frames.icmpEcho(0, identifier, sequence, PING_DATA);
            ip(clock + target.rttNanos + random.nextInt(400) * MICRO, target, me, Frames.PROTOCOL_ICMP, reply);
            clock += 1_000 * MILLI + random.nextInt(9) * MILLI;
        }
    }

    /** Windows asks the printer for its state over SNMP; this printer has SNMP switched off. */
    private void printerProbe(long at) {
        int port = 50_000 + random.nextInt(14_000);
        byte[] request = new ByteSink(48)
                .u8(0x30).u8(41).u8(2).u8(1).u8(0).u8(4).u8(6).ascii("public")
                .u8(0xA0).u8(28).u8(2).u8(2).u16(random.nextInt(0x7FFF)).u8(2).u8(1).u8(0).u8(2).u8(1).u8(0)
                .u8(0x30).u8(16).u8(0x30).u8(14).u8(6).u8(10)
                .bytes(new byte[] {0x2B, 6, 1, 2, 1, 25, 3, 5, 1, 1}).u8(5).u8(0)
                .toArray();
        byte[] datagram = Frames.udp(me.ip, printer.ip, port, 161, request);
        byte[] sent = Frames.ipv4(me.ip, printer.ip, Frames.PROTOCOL_UDP, me.ttl, me.identification++ & 0xFFFF, false,
                datagram);
        emit(at, Frames.ethernet(printer.mac, me.mac, Frames.ETHERTYPE_IPV4, sent));
        ip(at + printer.rttNanos, printer, me, Frames.PROTOCOL_ICMP, Frames.icmpUnreachable(3, sent));
    }

    private void addressResolution(long at) {
        int pick = random.nextInt(5);
        if (pick == 0) {
            Station target = random.nextBoolean() ? router : storage;
            emit(at, Frames.ethernet(BROADCAST_MAC, me.mac, Frames.ETHERTYPE_ARP,
                    Frames.arp(1, me.mac, me.ip, ZERO_MAC, target.ip)));
            emit(at + target.rttNanos / 2, Frames.padded(Frames.ethernet(me.mac, target.mac, Frames.ETHERTYPE_ARP,
                    Frames.arp(2, target.mac, target.ip, me.mac, me.ip))));
        } else if (pick == 1) {
            emit(at, Frames.padded(Frames.ethernet(me.mac, router.mac, Frames.ETHERTYPE_ARP,
                    Frames.arp(1, router.mac, router.ip, ZERO_MAC, me.ip))));
            emit(at + 60 * MICRO, Frames.ethernet(router.mac, me.mac, Frames.ETHERTYPE_ARP,
                    Frames.arp(2, me.mac, me.ip, router.mac, router.ip)));
        } else {
            Station asker = anyDevice();
            Station wanted = random.nextInt(3) == 0 ? anyDevice() : router;
            if (asker != wanted) {
                emit(at, Frames.padded(Frames.ethernet(BROADCAST_MAC, asker.mac, Frames.ETHERTYPE_ARP,
                        Frames.arp(1, asker.mac, asker.ip, ZERO_MAC, wanted.ip))));
            }
        }
    }

    private void multicastNames(long at) {
        int pick = random.nextInt(6);
        if (pick == 0) {
            mdns(at, macbook, Payloads.mdnsQuery(List.of("_airplay._tcp.local", "_raop._tcp.local"),
                    Payloads.DNS_PTR, true));
        } else if (pick == 1) {
            mdns(at, phone, Payloads.mdnsQuery(List.of("_companion-link._tcp.local"), Payloads.DNS_PTR, false));
            mdns6(at + 400 * MICRO, phone, Payloads.mdnsQuery(List.of("_companion-link._tcp.local"),
                    Payloads.DNS_PTR, false));
        } else if (pick == 2) {
            mdns(at, me, Payloads.mdnsQuery(List.of("_googlecast._tcp.local"), Payloads.DNS_PTR, false));
            mdns(at + nest.rttNanos + 3 * MILLI, nest, Payloads.mdnsResponse(List.of(
                    new DnsRecord("_googlecast._tcp.local", Payloads.DNS_PTR, 120,
                            Payloads.dnsName("Google-Nest-Mini-3f9a6c1d7b2e4a589c04d1e5f6a7b8c9._googlecast._tcp.local")),
                    new DnsRecord("Google-Nest-Mini-3f9a6c1d7b2e4a589c04d1e5f6a7b8c9._googlecast._tcp.local",
                            Payloads.DNS_TXT, 4_500,
                            Payloads.dnsText("id=3f9a6c1d7b2e4a589c04d1e5f6a7b8c9", "md=Google Nest Mini",
                                    "fn=Kitchen speaker", "rs=", "ca=199172", "st=0")),
                    new DnsRecord("Google-Nest-Mini-3f9a6c1d7b2e4a589c04d1e5f6a7b8c9._googlecast._tcp.local",
                            Payloads.DNS_SRV, 120,
                            Payloads.dnsService(0, 0, 8_009, "3f9a6c1d-7b2e-4a58-9c04-d1e5f6a7b8c9.local")),
                    new DnsRecord("3f9a6c1d-7b2e-4a58-9c04-d1e5f6a7b8c9.local", Payloads.DNS_A, 120, nest.ip))));
        } else if (pick == 3) {
            mdns(at, printer, Payloads.mdnsResponse(List.of(
                    new DnsRecord("_ipp._tcp.local", Payloads.DNS_PTR, 4_500,
                            Payloads.dnsName("Brother HL-L2350DW series._ipp._tcp.local")),
                    new DnsRecord("BRW0080773A5F1C.local", Payloads.DNS_A, 120, printer.ip))));
        } else if (pick == 4) {
            mdns(at, me, Payloads.mdnsQuery(List.of("_ipps._tcp.local", "_ipp._tcp.local"), Payloads.DNS_PTR, true));
            mdns6(at + 250 * MICRO, me, Payloads.mdnsQuery(List.of("_ipps._tcp.local", "_ipp._tcp.local"),
                    Payloads.DNS_PTR, true));
        } else {
            mdns(at, hue, Payloads.mdnsResponse(List.of(
                    new DnsRecord("_hue._tcp.local", Payloads.DNS_PTR, 4_500,
                            Payloads.dnsName("Philips Hue - 6B21D9._hue._tcp.local")),
                    new DnsRecord("Philips-hue.local", Payloads.DNS_A, 120, hue.ip))));
        }
    }

    /** A cheap device announces itself with a record that claims more data than the packet holds. */
    private void brokenAnnouncement(long at) {
        byte[] proper = Payloads.mdnsResponse(List.of(
                new DnsRecord("ESP-4F2A1C.local", Payloads.DNS_TXT, 120,
                        Payloads.dnsText("board=esp32", "version=1.0.3", "setup=pending"))));
        byte[] cut = new byte[proper.length - 17];
        System.arraycopy(proper, 0, cut, 0, cut.length);
        mdns(at, esp, cut);
    }

    private void deviceAnnouncement(long at) {
        int pick = random.nextInt(3);
        if (pick == 0) {
            ssdp(at, router, Payloads.ssdpNotify("http://192.168.1.1:49000/igddesc.xml",
                    "FRITZ!Box 7590 UPnP/1.0 AVM FRITZ!Box 7590 154.07.81",
                    "urn:schemas-upnp-org:device:InternetGatewayDevice:1",
                    "uuid:75802409-bccb-40e7-8e6c-dc396f2ab140"));
        } else if (pick == 1) {
            ssdp(at, television, Payloads.ssdpNotify("http://192.168.1.20:9197/dmr",
                    "SHP, UPnP/1.0, Samsung UPnP SDK/1.0",
                    "urn:schemas-upnp-org:device:MediaRenderer:1",
                    "uuid:0c4f2a81-00d2-1000-9f3a-8c79f53b661a"));
        } else {
            ssdp(at, hue, Payloads.ssdpNotify("http://192.168.1.80:80/description.xml",
                    "Hue/1.0 UPnP/1.0 IpBridge/1.65.0",
                    "upnp:rootdevice",
                    "uuid:2f402f80-da50-11e1-9b23-0017886b21d9"));
        }
    }

    private void serviceSearch(long at) {
        Station asker = random.nextInt(3) == 0 ? television : me;
        long clock = at;
        for (int i = 0; i < 3; i++) {
            ssdp(clock, asker, Payloads.ssdpSearch(i == 0 ? "ssdp:all" : "upnp:rootdevice"));
            clock += 1_000 * MILLI;
        }
    }

    private void timeSync(long at) {
        Station server = remote(new Site("time.windows.com", "20.101.57.9", 27));
        long seconds = at / 1_000_000_000L;
        udp(at, me, server, 123, 123, Payloads.ntp(false, seconds, random));
        udp(at + server.rttNanos, server, me, 123, 123, Payloads.ntp(true, seconds, random));
    }

    private void groupReport(long at) {
        byte[] group = random.nextBoolean() ? SSDP_IP : MDNS_IP;
        byte[] mac = group == SSDP_IP ? SSDP_MAC : MDNS_MAC;
        Station sender = random.nextBoolean() ? me : anyDevice();
        byte[] packet = Frames.ipv4WithRouterAlert(sender.ip, group, Frames.PROTOCOL_IGMP, 1,
                sender.identification++ & 0xFFFF, Frames.igmpReport(group));
        emit(at, sender == me
                ? Frames.ethernet(mac, sender.mac, Frames.ETHERTYPE_IPV4, packet)
                : Frames.padded(Frames.ethernet(mac, sender.mac, Frames.ETHERTYPE_IPV4, packet)));
    }

    private void localNameQuery(long at) {
        String name = random.nextBoolean() ? "wpad" : "diskstation";
        int port = 50_000 + random.nextInt(14_000);
        byte[] query = new ByteSink(40).u16(random.nextInt(0x10000)).u16(0).u16(1).u16(0).u16(0).u16(0)
                .bytes(Payloads.dnsName(name)).u16(Payloads.DNS_A).u16(1).toArray();
        Station asker = random.nextBoolean() ? me : laptop;
        byte[] datagram = Frames.udp(asker.ip, LLMNR_IP, port, 5_355, query);
        emit(at, Frames.ethernet(LLMNR_MAC, asker.mac, Frames.ETHERTYPE_IPV4,
                Frames.ipv4(asker.ip, LLMNR_IP, Frames.PROTOCOL_UDP, 1, asker.identification++ & 0xFFFF, false,
                        datagram)));
    }

    /** A phone comes home and asks for its address. */
    private void addressLease(long at) {
        long transaction = random.nextInt() & 0xFFFF_FFFFL;
        byte[] client = phone.mac;
        broadcast(at, ANY_IP, client, 68, 67,
                Payloads.dhcp(Payloads.DHCP_DISCOVER, transaction, client, null, phone.ip, router.ip, "iPhone"));
        broadcast(at + 12 * MILLI, router.ip, router.mac, 67, 68,
                Payloads.dhcp(Payloads.DHCP_OFFER, transaction, client, phone.ip, null, router.ip, null));
        broadcast(at + 15 * MILLI, ANY_IP, client, 68, 67,
                Payloads.dhcp(Payloads.DHCP_REQUEST, transaction, client, null, phone.ip, router.ip, "iPhone"));
        broadcast(at + 31 * MILLI, router.ip, router.mac, 67, 68,
                Payloads.dhcp(Payloads.DHCP_ACK, transaction, client, phone.ip, null, router.ip, null));
    }

    private void routerAdvertisement(long at) {
        byte[] body = new ByteSink(64)
                .u8(64).u8(0x40).u16(1_800).u32(0).u32(0)
                .u8(1).u8(1).bytes(router.mac)
                .u8(5).u8(1).u16(0).u32(1_492)
                .u8(3).u8(4).u8(64).u8(0xC0).u32(7_200).u32(3_600).u32(0)
                .bytes(Ipv6.bytes("fd3a:6c1f:9b2e::"))
                .toArray();
        byte[] packet = Frames.ipv6(router.ip6, ALL_NODES_IP6, Frames.PROTOCOL_ICMPV6, 255, 0,
                Frames.icmpv6(router.ip6, ALL_NODES_IP6, 134, 0, body));
        emit(at, Frames.ethernet(ALL_NODES_MAC, router.mac, Frames.ETHERTYPE_IPV6, packet));
    }

    private void neighbourDiscovery(long at) {
        byte[] solicited = Ipv6.bytes("ff02::1:ff2a:b140");
        byte[] solicitedMac = Mac.bytes("33:33:FF:2A:B1:40");
        byte[] question = new ByteSink(32).u32(0).bytes(router.ip6).u8(1).u8(1).bytes(me.mac).toArray();
        emit(at, Frames.ethernet(solicitedMac, me.mac, Frames.ETHERTYPE_IPV6,
                Frames.ipv6(me.ip6, solicited, Frames.PROTOCOL_ICMPV6, 255, 0,
                        Frames.icmpv6(me.ip6, solicited, 135, 0, question))));
        byte[] answer = new ByteSink(32).u32(0xE000_0000L).bytes(router.ip6).u8(2).u8(1).bytes(router.mac).toArray();
        emit(at + router.rttNanos / 2, Frames.ethernet(me.mac, router.mac, Frames.ETHERTYPE_IPV6,
                Frames.ipv6(router.ip6, me.ip6, Frames.PROTOCOL_ICMPV6, 255, 0,
                        Frames.icmpv6(router.ip6, me.ip6, 136, 0, answer))));
    }

    private void virtualChatter(long at) {
        int pick = random.nextInt(3);
        if (pick == 0) {
            mdns(at, virtualMe, Payloads.mdnsQuery(List.of("_ipps._tcp.local", "_ipp._tcp.local"),
                    Payloads.DNS_PTR, true));
        } else if (pick == 1) {
            ssdp(at, virtualMe, Payloads.ssdpSearch("upnp:rootdevice"));
        } else {
            byte[] packet = Frames.ipv4WithRouterAlert(virtualMe.ip, MDNS_IP, Frames.PROTOCOL_IGMP, 1,
                    virtualMe.identification++ & 0xFFFF, Frames.igmpReport(MDNS_IP));
            emit(at, Frames.ethernet(MDNS_MAC, virtualMe.mac, Frames.ETHERTYPE_IPV4, packet));
        }
    }

    // Sending ----------------------------------------------------------------------------------

    private void emit(long at, byte[] frame) {
        pending.add(new Frame(at, frame, order++));
    }

    private void ip(long at, Station from, Station to, int protocol, byte[] payload) {
        byte[] packet = Frames.ipv4(from.ip, to.ip, protocol, from.ttl, from.identification++ & 0xFFFF,
                protocol != Frames.PROTOCOL_ICMP, payload);
        emit(at, Frames.ethernet(to.mac, from.mac, Frames.ETHERTYPE_IPV4, packet));
    }

    private void udp(long at, Station from, Station to, int sourcePort, int destinationPort, byte[] payload) {
        ip(at, from, to, Frames.PROTOCOL_UDP, Frames.udp(from.ip, to.ip, sourcePort, destinationPort, payload));
    }

    private void broadcast(long at, byte[] sourceIp, byte[] sourceMac, int sourcePort, int destinationPort,
                           byte[] payload) {
        byte[] datagram = Frames.udp(sourceIp, BROADCAST_IP, sourcePort, destinationPort, payload);
        emit(at, Frames.ethernet(BROADCAST_MAC, sourceMac, Frames.ETHERTYPE_IPV4,
                Frames.ipv4(sourceIp, BROADCAST_IP, Frames.PROTOCOL_UDP, 64, random.nextInt(0x10000), false,
                        datagram)));
    }

    private void mdns(long at, Station from, byte[] message) {
        byte[] datagram = Frames.udp(from.ip, MDNS_IP, 5_353, 5_353, message);
        emit(at, Frames.ethernet(MDNS_MAC, from.mac, Frames.ETHERTYPE_IPV4,
                Frames.ipv4(from.ip, MDNS_IP, Frames.PROTOCOL_UDP, 255, from.identification++ & 0xFFFF, false,
                        datagram)));
    }

    private void mdns6(long at, Station from, byte[] message) {
        if (from.ip6 == null) {
            return;
        }
        byte[] datagram = Frames.udp(from.ip6, MDNS_IP6, 5_353, 5_353, message);
        emit(at, Frames.ethernet(MDNS6_MAC, from.mac, Frames.ETHERTYPE_IPV6,
                Frames.ipv6(from.ip6, MDNS_IP6, Frames.PROTOCOL_UDP, 255, random.nextInt(0x100000), datagram)));
    }

    private void ssdp(long at, Station from, byte[] message) {
        int port = from == me || from == virtualMe ? 50_000 + random.nextInt(14_000) : 1_900;
        byte[] datagram = Frames.udp(from.ip, SSDP_IP, port, 1_900, message);
        emit(at, Frames.ethernet(SSDP_MAC, from.mac, Frames.ETHERTYPE_IPV4,
                Frames.ipv4(from.ip, SSDP_IP, Frames.PROTOCOL_UDP, from == me || from == virtualMe ? 1 : 4,
                        from.identification++ & 0xFFFF, false, datagram)));
    }

    // Stations ---------------------------------------------------------------------------------

    private Station lan(String name, String mac, String ip, String ip6, long rttMicros) {
        return new Station(name, mac, ip, ip6, 64, rttMicros, random.nextInt(0x10000));
    }

    /** A server beyond the router: its frames carry the router's hardware address. */
    private Station remote(Site site) {
        return new Station(site.name(), SampleNetwork.GATEWAY_MAC, site.address(), null, 50 + random.nextInt(9),
                site.rttMillis() * 1_000L + random.nextInt(3_000), random.nextInt(0x10000));
    }

    private Station anyDevice() {
        return switch (random.nextInt(8)) {
            case 0 -> storage;
            case 1 -> printer;
            case 2 -> television;
            case 3 -> macbook;
            case 4 -> phone;
            case 5 -> hue;
            case 6 -> nest;
            default -> laptop;
        };
    }

    private int port() {
        nextPort++;
        if (nextPort > 65_000) {
            nextPort = 49_700;
        }
        return nextPort;
    }

    private long exponential(int meanMillis) {
        if (meanMillis <= 0) {
            return 0;
        }
        double uniform = Math.max(1e-9, random.nextDouble());
        return Math.min(meanMillis * 8L, Math.round(-Math.log(uniform) * meanMillis));
    }

    private static String parent(String name) {
        int dot = name.indexOf('.');
        return dot < 0 ? name : name.substring(dot + 1);
    }

    private static byte[] concat(byte[] first, byte[] second) {
        return new ByteSink(first.length + second.length).bytes(first).bytes(second).toArray();
    }

    // One TCP connection -----------------------------------------------------------------------

    /**
     * One TCP connection seen from this computer, with sequence numbers, acknowledgements and
     * windows that add up. Frames are collected and handed over with {@link #publish()}.
     */
    private final class Dialogue {
        private final Station client;
        private final Station server;
        private final int clientPort;
        private final int serverPort;
        private final List<Frame> frames = new ArrayList<>();
        private long clock;
        private long clientNext;
        private long serverNext;
        private long clientAcknowledged;
        private long serverAcknowledged;
        private int clientWindow = 1_026;
        private int serverWindow = 501;
        private int unacknowledgedByClient;
        private byte[] lastClientPayload;
        private long lastClientSequence;

        Dialogue(long at, Station client, Station server, int serverPort) {
            this.clock = at;
            this.client = client;
            this.server = server;
            this.clientPort = port();
            this.serverPort = serverPort;
            this.clientNext = random.nextInt() & 0xFFFF_FFFFL;
            this.serverNext = random.nextInt() & 0xFFFF_FFFFL;
        }

        long roundTrip() {
            return server.rttNanos + random.nextLong(Math.max(1, server.rttNanos / 8));
        }

        void pause(long nanos) {
            clock += Math.max(0, nanos);
        }

        void open() {
            fromClient(Frames.SYN, 64_240, Frames.synOptions(MSS, 8), new byte[0]);
            clientNext = next(clientNext, 1);
            clock += roundTrip();
            serverAcknowledged = clientNext;
            fromServer(Frames.SYN | Frames.ACK, 65_535, Frames.synOptions(server.rttNanos > 5_000_000 ? 1_412 : MSS, 7),
                    new byte[0]);
            serverNext = next(serverNext, 1);
            clock += local();
            clientAcknowledges();
        }

        /** The client asks, the server says no. */
        void refused() {
            fromClient(Frames.SYN, 64_240, Frames.synOptions(MSS, 8), new byte[0]);
            clientNext = next(clientNext, 1);
            clock += roundTrip();
            serverAcknowledged = clientNext;
            serverNext = 0;
            fromServer(Frames.RST | Frames.ACK, 0, new byte[0], new byte[0]);
        }

        /** The client sends data, cut into segments; the last one carries PSH. */
        void client(byte[] data) {
            acknowledgeInPassing();
            for (int offset = 0; offset < data.length; offset += MSS) {
                int length = Math.min(MSS, data.length - offset);
                byte[] payload = new byte[length];
                System.arraycopy(data, offset, payload, 0, length);
                boolean last = offset + length >= data.length;
                lastClientPayload = payload;
                lastClientSequence = clientNext;
                fromClient(Frames.ACK | (last ? Frames.PSH : 0), clientWindow, new byte[0], payload);
                clientNext = next(clientNext, length);
                clock += local();
            }
        }

        /** Like {@link #client} for bulk data: no PSH, tightly spaced. */
        void clientStreams(byte[] data) {
            acknowledgeInPassing();
            lastClientPayload = data;
            lastClientSequence = clientNext;
            fromClient(Frames.ACK, clientWindow, new byte[0], data);
            clientNext = next(clientNext, data.length);
            clock += 8 * MICRO + random.nextInt(40) * MICRO;
        }

        /** The server sends data; the client acknowledges every second segment. */
        void server(byte[] data) {
            for (int offset = 0; offset < data.length; offset += MSS) {
                int length = Math.min(MSS, data.length - offset);
                byte[] payload = new byte[length];
                System.arraycopy(data, offset, payload, 0, length);
                boolean last = offset + length >= data.length;
                serverAcknowledged = clientNext;
                fromServer(Frames.ACK | (last ? Frames.PSH : 0), serverWindow, new byte[0], payload);
                serverNext = next(serverNext, length);
                clock += 20 * MICRO + random.nextInt(180) * MICRO;
                if (++unacknowledgedByClient >= 2) {
                    clientAcknowledges();
                }
            }
        }

        /** Acknowledges what the server has sent so far, if anything is outstanding. */
        void clientAcknowledges() {
            if (clientAcknowledged == serverNext) {
                return;
            }
            clientAcknowledged = serverNext;
            unacknowledgedByClient = 0;
            fromClient(Frames.ACK, clientWindow, new byte[0], new byte[0]);
            clock += local();
        }

        void serverAcknowledges() {
            clock += roundTrip();
            serverAcknowledged = clientNext;
            fromServer(Frames.ACK, serverWindow, new byte[0], new byte[0]);
            clock += local();
        }

        /** The server cannot take more: window 0, a pause, then the window opens again. */
        void serverClosesWindow(long pause) {
            serverAcknowledged = clientNext;
            fromServer(Frames.ACK, 0, new byte[0], new byte[0]);
            clock += pause;
            fromServer(Frames.ACK, serverWindow, new byte[0], new byte[0]);
            clock += local();
        }

        /**
         * Three segments of which the second arrives last: the client repeats its acknowledgement
         * and names the block it already holds, then the missing segment comes.
         */
        void serverWithLateSegment(byte[] first, byte[] second, byte[] third) {
            clientAcknowledges();
            serverAcknowledged = clientNext;
            long afterFirst = next(serverNext, first.length);
            long afterSecond = next(afterFirst, second.length);
            long afterThird = next(afterSecond, third.length);
            fromServer(Frames.ACK, serverWindow, new byte[0], first);
            clock += local();
            clientAcknowledged = afterFirst;
            fromClient(Frames.ACK, clientWindow, new byte[0], new byte[0]);
            clock += 60 * MICRO;
            serverNext = afterSecond;
            fromServer(Frames.ACK | Frames.PSH, serverWindow, new byte[0], third);
            clock += local();
            fromClient(Frames.ACK, clientWindow, Frames.sackOption(afterSecond, afterThird), new byte[0]);
            clock += roundTrip() + 38 * MILLI;
            serverNext = afterFirst;
            fromServer(Frames.ACK, serverWindow, new byte[0], second);
            serverNext = afterThird;
            clock += local();
            clientAcknowledges();
        }

        /** The client's data goes unanswered; after the retransmission timeout it sends it again. */
        void clientRepeatsAfterSilence(byte[] data) {
            client(data);
            clock += 300 * MILLI + random.nextInt(40) * MILLI;
            long resumeAt = clientNext;
            clientNext = lastClientSequence;
            fromClient(Frames.ACK | Frames.PSH, clientWindow, new byte[0], lastClientPayload);
            clientNext = resumeAt;
            serverAcknowledges();
        }

        /** The client closes, the server agrees. */
        void close() {
            acknowledgeInPassing();
            fromClient(Frames.FIN | Frames.ACK, clientWindow, new byte[0], new byte[0]);
            clientNext = next(clientNext, 1);
            clock += roundTrip();
            serverAcknowledged = clientNext;
            fromServer(Frames.FIN | Frames.ACK, serverWindow, new byte[0], new byte[0]);
            serverNext = next(serverNext, 1);
            clock += local();
            clientAcknowledged = serverNext;
            fromClient(Frames.ACK, clientWindow, new byte[0], new byte[0]);
        }

        void clientResets() {
            acknowledgeInPassing();
            fromClient(Frames.RST | Frames.ACK, 0, new byte[0], new byte[0]);
        }

        void publish() {
            pending.addAll(frames);
        }

        private void fromClient(int flags, int window, byte[] options, byte[] payload) {
            long acknowledgement = (flags & Frames.ACK) != 0 ? clientAcknowledged : 0;
            byte[] segment = Frames.tcp(client.ip, server.ip, clientPort, serverPort, clientNext, acknowledgement,
                    flags, window, options, payload);
            byte[] packet = Frames.ipv4(client.ip, server.ip, Frames.PROTOCOL_TCP, client.ttl,
                    client.identification++ & 0xFFFF, true, segment);
            frames.add(new Frame(clock, Frames.ethernet(server.mac, client.mac, Frames.ETHERTYPE_IPV4, packet),
                    order++));
        }

        private void fromServer(int flags, int window, byte[] options, byte[] payload) {
            long acknowledgement = (flags & Frames.ACK) != 0 ? serverAcknowledged : 0;
            byte[] segment = Frames.tcp(server.ip, client.ip, serverPort, clientPort, serverNext, acknowledgement,
                    flags, window, options, payload);
            byte[] packet = Frames.ipv4(server.ip, client.ip, Frames.PROTOCOL_TCP, server.ttl,
                    server.identification++ & 0xFFFF, true, segment);
            frames.add(new Frame(clock, Frames.ethernet(client.mac, server.mac, Frames.ETHERTYPE_IPV4, packet),
                    order++));
        }

        /** Every segment the client sends acknowledges what has arrived so far. */
        private void acknowledgeInPassing() {
            clientAcknowledged = serverNext;
            unacknowledgedByClient = 0;
        }

        private long local() {
            return 25 * MICRO + random.nextInt(70) * MICRO;
        }

        private long next(long sequence, int length) {
            return (sequence + length) & 0xFFFF_FFFFL;
        }
    }
}
