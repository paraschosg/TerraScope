package com.terrascope.demo;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.random.RandomGenerator;

/**
 * Builds well-formed application payloads: DNS and mDNS messages, DHCP, NTP, SSDP, HTTP/1.1, TLS
 * handshake and application-data records, QUIC packets and SSH messages. Encrypted parts are
 * random bytes, as they look on the wire. Stateless.
 */
final class Payloads {

    static final int DNS_A = 1;
    static final int DNS_CNAME = 5;
    static final int DNS_SOA = 6;
    static final int DNS_PTR = 12;
    static final int DNS_TXT = 16;
    static final int DNS_AAAA = 28;
    static final int DNS_SRV = 33;
    static final int DNS_HTTPS = 65;

    static final int DHCP_DISCOVER = 1;
    static final int DHCP_OFFER = 2;
    static final int DHCP_REQUEST = 3;
    static final int DHCP_ACK = 5;

    /** The largest TLS record that still fits one TCP segment together with its header. */
    static final int TLS_RECORD_LIMIT = 1_400;

    /**
     * A DNS resource record.
     *
     * @param data the record data, names in it already encoded
     */
    record DnsRecord(String name, int type, int timeToLive, byte[] data) {
    }

    private Payloads() {
    }

    // DNS --------------------------------------------------------------------------------------

    static byte[] dnsQuery(int id, String name, int type) {
        return new ByteSink(32 + name.length()).u16(id).u16(0x0100).u16(1).u16(0).u16(0).u16(0)
                .bytes(dnsName(name)).u16(type).u16(1).toArray();
    }

    /**
     * @param responseCode 0 = no error, 3 = no such name
     * @param authority    records of the authority section, e.g. the SOA of a negative answer
     */
    static byte[] dnsResponse(int id, String name, int type, int responseCode, List<DnsRecord> answers,
                              List<DnsRecord> authority) {
        ByteSink message = new ByteSink(128).u16(id).u16(0x8180 | (responseCode & 0xF)).u16(1)
                .u16(answers.size()).u16(authority.size()).u16(0)
                .bytes(dnsName(name)).u16(type).u16(1);
        for (DnsRecord record : answers) {
            record(message, record, name, 1);
        }
        for (DnsRecord record : authority) {
            record(message, record, name, 1);
        }
        return message.toArray();
    }

    /** A multicast DNS question; {@code unicastResponse} sets the "QU" bit. */
    static byte[] mdnsQuery(List<String> names, int type, boolean unicastResponse) {
        ByteSink message = new ByteSink(64).u16(0).u16(0).u16(names.size()).u16(0).u16(0).u16(0);
        for (String name : names) {
            message.bytes(dnsName(name)).u16(type).u16(unicastResponse ? 0x8001 : 1);
        }
        return message.toArray();
    }

    /** A multicast DNS announcement: answers only, cache-flush bit set. */
    static byte[] mdnsResponse(List<DnsRecord> answers) {
        ByteSink message = new ByteSink(128).u16(0).u16(0x8400).u16(0).u16(answers.size()).u16(0).u16(0);
        for (DnsRecord record : answers) {
            record(message, record, null, 0x8001);
        }
        return message.toArray();
    }

    static byte[] dnsName(String name) {
        ByteSink encoded = new ByteSink(name.length() + 2);
        for (String label : name.split("\\.")) {
            if (!label.isEmpty()) {
                byte[] bytes = label.getBytes(StandardCharsets.UTF_8);
                encoded.u8(bytes.length).bytes(bytes);
            }
        }
        return encoded.u8(0).toArray();
    }

    static byte[] dnsText(String... entries) {
        ByteSink data = new ByteSink(64);
        for (String entry : entries) {
            byte[] bytes = entry.getBytes(StandardCharsets.UTF_8);
            data.u8(bytes.length).bytes(bytes);
        }
        return data.toArray();
    }

    static byte[] dnsService(int priority, int weight, int port, String target) {
        return new ByteSink(32).u16(priority).u16(weight).u16(port).bytes(dnsName(target)).toArray();
    }

    static byte[] dnsAuthority(String primary, String mailbox, long serial) {
        return new ByteSink(64).bytes(dnsName(primary)).bytes(dnsName(mailbox))
                .u32(serial).u32(3_600).u32(600).u32(86_400).u32(60).toArray();
    }

    private static void record(ByteSink message, DnsRecord record, String question, int recordClass) {
        if (record.name().equals(question)) {
            message.u16(0xC00C);
        } else {
            message.bytes(dnsName(record.name()));
        }
        message.u16(record.type()).u16(recordClass).u32(record.timeToLive())
                .u16(record.data().length).bytes(record.data());
    }

    // DHCP -------------------------------------------------------------------------------------

    /**
     * @param messageType  one of the DHCP_ constants
     * @param yourAddress  the address offered or assigned; null in messages from the client
     * @param hostName     sent by clients; null in messages from the server
     */
    static byte[] dhcp(int messageType, long transactionId, byte[] clientMac, byte[] yourAddress,
                       byte[] requestedAddress, byte[] server, String hostName) {
        boolean fromClient = messageType == DHCP_DISCOVER || messageType == DHCP_REQUEST;
        ByteSink message = new ByteSink(320)
                .u8(fromClient ? 1 : 2).u8(1).u8(6).u8(0)
                .u32(transactionId).u16(0).u16(fromClient ? 0x8000 : 0)
                .zeros(4)
                .bytes(yourAddress == null ? new byte[4] : yourAddress)
                .bytes(fromClient ? new byte[4] : server)
                .zeros(4)
                .bytes(clientMac).zeros(10)
                .zeros(64).zeros(128)
                .u32(0x63825363L)
                .u8(53).u8(1).u8(messageType);
        if (fromClient) {
            message.u8(61).u8(7).u8(1).bytes(clientMac);
            if (requestedAddress != null) {
                message.u8(50).u8(4).bytes(requestedAddress);
            }
            if (messageType == DHCP_REQUEST) {
                message.u8(54).u8(4).bytes(server);
            }
            if (hostName != null) {
                message.u8(12).u8(hostName.length()).ascii(hostName);
            }
            message.u8(60).u8(8).ascii("MSFT 5.0");
            message.u8(55).u8(8).u8(1).u8(3).u8(6).u8(15).u8(31).u8(33).u8(43).u8(119);
        } else {
            message.u8(54).u8(4).bytes(server);
            message.u8(51).u8(4).u32(864_000);
            message.u8(1).u8(4).u8(255).u8(255).u8(255).u8(0);
            message.u8(3).u8(4).bytes(server);
            message.u8(6).u8(4).bytes(server);
            message.u8(15).u8(SampleNetwork.DOMAIN.length()).ascii(SampleNetwork.DOMAIN);
        }
        message.u8(255);
        if (message.size() < 300) {
            message.zeros(300 - message.size());
        }
        return message.toArray();
    }

    // NTP --------------------------------------------------------------------------------------

    /**
     * @param server       false = a client request
     * @param epochSeconds the time the message carries
     */
    static byte[] ntp(boolean server, long epochSeconds, RandomGenerator random) {
        long ntpSeconds = epochSeconds + 2_208_988_800L;
        ByteSink message = new ByteSink(48);
        if (server) {
            message.u8(0x24).u8(2).u8(6).u8(0xE9)
                    .u32(0x0000_0A3CL).u32(0x0000_0523L)
                    .bytes(new byte[] {(byte) 131, (byte) 188, 3, (byte) 220})
                    .u32(ntpSeconds - 37).u32(random.nextInt())
                    .u32(ntpSeconds).u32(random.nextInt())
                    .u32(ntpSeconds).u32(random.nextInt())
                    .u32(ntpSeconds).u32(random.nextInt());
        } else {
            message.u8(0xDB).u8(0).u8(10).u8(0xE9)
                    .u32(0).u32(0x0001_0290L)
                    .zeros(4)
                    .zeros(8).zeros(8).zeros(8)
                    .u32(ntpSeconds).u32(random.nextInt());
        }
        return message.toArray();
    }

    // SSDP and HTTP ----------------------------------------------------------------------------

    static byte[] ssdpSearch(String target) {
        return text("M-SEARCH * HTTP/1.1\r\n"
                + "HOST: 239.255.255.250:1900\r\n"
                + "MAN: \"ssdp:discover\"\r\n"
                + "MX: 1\r\n"
                + "ST: " + target + "\r\n"
                + "USER-AGENT: Microsoft Edge/129.0 Windows\r\n\r\n");
    }

    static byte[] ssdpNotify(String location, String server, String type, String uniqueName) {
        return text("NOTIFY * HTTP/1.1\r\n"
                + "HOST: 239.255.255.250:1900\r\n"
                + "CACHE-CONTROL: max-age=1800\r\n"
                + "LOCATION: " + location + "\r\n"
                + "SERVER: " + server + "\r\n"
                + "NT: " + type + "\r\n"
                + "NTS: ssdp:alive\r\n"
                + "USN: " + uniqueName + "::" + type + "\r\n\r\n");
    }

    static byte[] httpRequest(String method, String path, String host, String userAgent, String accept) {
        return text(method + " " + path + " HTTP/1.1\r\n"
                + "Host: " + host + "\r\n"
                + "Connection: keep-alive\r\n"
                + "User-Agent: " + userAgent + "\r\n"
                + "Accept: " + accept + "\r\n"
                + "Accept-Encoding: gzip, deflate\r\n"
                + "Accept-Language: en-GB,en;q=0.9\r\n\r\n");
    }

    static byte[] httpResponse(int status, String reason, String server, String contentType, byte[] body) {
        byte[] head = text("HTTP/1.1 " + status + " " + reason + "\r\n"
                + "Server: " + server + "\r\n"
                + "Date: Tue, 29 Sep 2026 09:41:07 GMT\r\n"
                + "Content-Type: " + contentType + "\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Connection: keep-alive\r\n\r\n");
        return new ByteSink(head.length + body.length).bytes(head).bytes(body).toArray();
    }

    /** A page of readable text of roughly the wanted size. */
    static byte[] htmlPage(String title, int size) {
        StringBuilder page = new StringBuilder(size + 200);
        page.append("<!DOCTYPE html>\n<html lang=\"en\">\n<head>\n<meta charset=\"utf-8\">\n<title>").append(title)
                .append("</title>\n</head>\n<body>\n<h1>").append(title).append("</h1>\n");
        int row = 1;
        while (page.length() < size - 20) {
            page.append("<p class=\"row\">Status line ").append(row++)
                    .append(": everything is working as expected.</p>\n");
        }
        page.append("</body>\n</html>\n");
        return text(page.toString());
    }

    // TLS --------------------------------------------------------------------------------------

    /** A TLS 1.3 ClientHello the size browsers send, with server name, ALPN and a key share. */
    static byte[] tlsClientHello(String serverName, RandomGenerator random) {
        ByteSink extensions = new ByteSink(420);
        byte[] name = serverName.getBytes(StandardCharsets.US_ASCII);
        extensions.u16(0).u16(name.length + 5).u16(name.length + 3).u8(0).u16(name.length).bytes(name);
        extensions.u16(23).u16(0);
        extensions.u16(0xFF01).u16(1).u8(0);
        extensions.u16(10).u16(10).u16(8).u16(0x001D).u16(0x0017).u16(0x0018).u16(0x0019);
        extensions.u16(11).u16(2).u8(1).u8(0);
        extensions.u16(35).u16(0);
        extensions.u16(16).u16(14).u16(12).u8(2).ascii("h2").u8(8).ascii("http/1.1");
        extensions.u16(5).u16(5).u8(1).u16(0).u16(0);
        extensions.u16(13).u16(18).u16(16)
                .u16(0x0403).u16(0x0804).u16(0x0401).u16(0x0503).u16(0x0805).u16(0x0501).u16(0x0806).u16(0x0601);
        extensions.u16(18).u16(0);
        extensions.u16(51).u16(38).u16(36).u16(0x001D).u16(32).bytes(randomBytes(random, 32));
        extensions.u16(45).u16(2).u8(1).u8(1);
        extensions.u16(43).u16(5).u8(4).u16(0x0304).u16(0x0303);
        int bodyWithoutPadding = 2 + 32 + 1 + 32 + 2 + 32 + 2 + 2 + extensions.size();
        int padding = 508 - bodyWithoutPadding - 4;
        if (padding > 0) {
            extensions.u16(21).u16(padding).zeros(padding);
        }
        ByteSink body = new ByteSink(520)
                .u16(0x0303).bytes(randomBytes(random, 32))
                .u8(32).bytes(randomBytes(random, 32))
                .u16(32)
                .u16(0x1301).u16(0x1302).u16(0x1303).u16(0xC02B).u16(0xC02F).u16(0xC02C).u16(0xC030).u16(0xCCA9)
                .u16(0xCCA8).u16(0xC013).u16(0xC014).u16(0x009C).u16(0x009D).u16(0x002F).u16(0x0035).u16(0x00FF)
                .u8(1).u8(0)
                .u16(extensions.size()).bytes(extensions.toArray());
        return tlsRecord(22, 0x0301, handshake(1, body.toArray()));
    }

    /** A TLS 1.3 ServerHello followed by ChangeCipherSpec and the first encrypted records. */
    static byte[] tlsServerHello(RandomGenerator random, int encryptedLength) {
        ByteSink extensions = new ByteSink(64);
        extensions.u16(43).u16(2).u16(0x0304);
        extensions.u16(51).u16(36).u16(0x001D).u16(32).bytes(randomBytes(random, 32));
        ByteSink body = new ByteSink(128)
                .u16(0x0303).bytes(randomBytes(random, 32))
                .u8(32).bytes(randomBytes(random, 32))
                .u16(0x1302).u8(0)
                .u16(extensions.size()).bytes(extensions.toArray());
        return new ByteSink(256 + encryptedLength)
                .bytes(tlsRecord(22, 0x0303, handshake(2, body.toArray())))
                .bytes(tlsChangeCipherSpec())
                .bytes(tlsApplicationData(random, encryptedLength))
                .toArray();
    }

    static byte[] tlsChangeCipherSpec() {
        return tlsRecord(20, 0x0303, new byte[] {1});
    }

    /** One application-data record with {@code length} encrypted bytes. */
    static byte[] tlsApplicationData(RandomGenerator random, int length) {
        return tlsRecord(23, 0x0303, randomBytes(random, length));
    }

    /** An encrypted alert, as sent when a TLS 1.3 connection closes. */
    static byte[] tlsEncryptedAlert(RandomGenerator random) {
        return tlsRecord(23, 0x0303, randomBytes(random, 19));
    }

    private static byte[] handshake(int type, byte[] body) {
        return new ByteSink(4 + body.length).u8(type).u24(body.length).bytes(body).toArray();
    }

    private static byte[] tlsRecord(int contentType, int version, byte[] fragment) {
        return new ByteSink(5 + fragment.length).u8(contentType).u16(version).u16(fragment.length).bytes(fragment)
                .toArray();
    }

    // QUIC -------------------------------------------------------------------------------------

    /** A client Initial packet of QUIC version 1, padded to 1,250 bytes as browsers send it. */
    static byte[] quicClientInitial(byte[] destinationConnectionId, RandomGenerator random) {
        int total = 1_250;
        ByteSink packet = new ByteSink(total)
                .u8(0xC0 | random.nextInt(4)).u32(1)
                .u8(destinationConnectionId.length).bytes(destinationConnectionId)
                .u8(0)
                .u8(0);
        int remaining = total - packet.size() - 2;
        packet.u16(0x4000 | remaining).bytes(randomBytes(random, remaining));
        return packet.toArray();
    }

    /** A server Initial followed by a Handshake packet in the same datagram. */
    static byte[] quicServerInitial(byte[] sourceConnectionId, RandomGenerator random) {
        ByteSink packet = new ByteSink(1_250)
                .u8(0xC0 | random.nextInt(4)).u32(1)
                .u8(0)
                .u8(sourceConnectionId.length).bytes(sourceConnectionId)
                .u8(0)
                .u16(0x4000 | 149).bytes(randomBytes(random, 149));
        packet.bytes(quicHandshake(new byte[0], sourceConnectionId, 1_250 - packet.size(), random));
        return packet.toArray();
    }

    /** A Handshake packet that fills exactly {@code total} bytes. */
    static byte[] quicHandshake(byte[] destinationConnectionId, byte[] sourceConnectionId, int total,
                                RandomGenerator random) {
        ByteSink packet = new ByteSink(total)
                .u8(0xE0 | random.nextInt(4)).u32(1)
                .u8(destinationConnectionId.length).bytes(destinationConnectionId)
                .u8(sourceConnectionId.length).bytes(sourceConnectionId);
        int remaining = total - packet.size() - 2;
        packet.u16(0x4000 | remaining).bytes(randomBytes(random, remaining));
        return packet.toArray();
    }

    /** A short-header packet: everything after the connection id is protected. */
    static byte[] quicProtected(byte[] destinationConnectionId, int total, RandomGenerator random) {
        ByteSink packet = new ByteSink(total).u8(0x40 | random.nextInt(0x40)).bytes(destinationConnectionId);
        packet.bytes(randomBytes(random, Math.max(20, total - packet.size())));
        return packet.toArray();
    }

    // SSH --------------------------------------------------------------------------------------

    static byte[] sshBanner(String software) {
        return text("SSH-2.0-" + software + "\r\n");
    }

    /** A key exchange init message with the algorithm lists current OpenSSH versions offer. */
    static byte[] sshKeyExchangeInit(RandomGenerator random) {
        ByteSink payload = new ByteSink(900).u8(20).bytes(randomBytes(random, 16));
        String[] lists = {
                "sntrup761x25519-sha512@openssh.com,curve25519-sha256,curve25519-sha256@libssh.org,"
                        + "ecdh-sha2-nistp256,ecdh-sha2-nistp384,ecdh-sha2-nistp521,diffie-hellman-group16-sha512",
                "ssh-ed25519,ecdsa-sha2-nistp256,rsa-sha2-512,rsa-sha2-256",
                "chacha20-poly1305@openssh.com,aes128-ctr,aes192-ctr,aes256-ctr,aes128-gcm@openssh.com",
                "chacha20-poly1305@openssh.com,aes128-ctr,aes192-ctr,aes256-ctr,aes128-gcm@openssh.com",
                "umac-64-etm@openssh.com,umac-128-etm@openssh.com,hmac-sha2-256-etm@openssh.com,hmac-sha2-256",
                "umac-64-etm@openssh.com,umac-128-etm@openssh.com,hmac-sha2-256-etm@openssh.com,hmac-sha2-256",
                "none,zlib@openssh.com",
                "none,zlib@openssh.com",
                "",
                ""};
        for (String list : lists) {
            payload.u32(list.length()).ascii(list);
        }
        payload.u8(0).u32(0);
        int padding = 8 - ((payload.size() + 5) % 8);
        if (padding < 4) {
            padding += 8;
        }
        return new ByteSink(payload.size() + padding + 5)
                .u32(payload.size() + padding + 1L).u8(padding)
                .bytes(payload.toArray()).bytes(randomBytes(random, padding)).toArray();
    }

    static byte[] sshEncrypted(RandomGenerator random, int length) {
        return randomBytes(random, length);
    }

    // Shared -----------------------------------------------------------------------------------

    static byte[] randomBytes(RandomGenerator random, int length) {
        byte[] bytes = new byte[length];
        random.nextBytes(bytes);
        return bytes;
    }

    static byte[] text(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
