package com.terrascope.scan.probe;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;

/**
 * Asks a TLS port whether it still accepts SSL 3.0, TLS 1.0 or TLS 1.1. Thread-safe.
 *
 * <p>The Java runtime refuses these versions, so {@link TlsInspector} cannot negotiate them. This
 * probe sends one hand-made ClientHello that offers nothing newer than the version in question
 * and reads only the version in the ServerHello that comes back. No key is exchanged, nothing is
 * encrypted and nothing else is sent; the connection is closed after the first answer. A server
 * is asked at most three times: once per outdated version it turns out to accept, plus one.
 */
public final class LegacyTlsProbe {

    private static final int SSL_3_0 = 0x0300;
    private static final int TLS_1_0 = 0x0301;
    private static final int TLS_1_1 = 0x0302;

    private static final int RECORD_HANDSHAKE = 22;
    private static final int HANDSHAKE_CLIENT_HELLO = 1;
    private static final int HANDSHAKE_SERVER_HELLO = 2;

    /** Suites that servers of the SSL 3.0 to TLS 1.1 era know, and the renegotiation marker. */
    private static final int[] CIPHER_SUITES = {
            0xC013, 0xC014, 0xC009, 0xC00A, 0x0033, 0x0039, 0x002F, 0x0035, 0x000A, 0x0005, 0x0004, 0x00FF};
    /** secp256r1, secp384r1, x25519. */
    private static final int[] GROUPS = {0x0017, 0x0018, 0x001D};

    private final int connectTimeoutMillis;
    private final int answerTimeoutMillis;
    private final SecureRandom random = new SecureRandom();

    public LegacyTlsProbe(int connectTimeoutMillis, int answerTimeoutMillis) {
        this.connectTimeoutMillis = connectTimeoutMillis;
        this.answerTimeoutMillis = answerTimeoutMillis;
    }

    /**
     * The outdated versions the server agreed to, newest first, named like Java names them
     * ("TLSv1.1", "TLSv1", "SSLv3"). Empty when it refused, did not answer or does not speak TLS.
     *
     * @param hostName name to ask for (SNI), or null
     */
    public List<String> acceptedVersions(InetAddress host, int port, String hostName) {
        List<String> accepted = new ArrayList<>();
        int offered = TLS_1_1;
        while (offered >= SSL_3_0 && !Thread.currentThread().isInterrupted()) {
            int answered = versionAnsweredTo(host, port, hostName, offered);
            if (answered < SSL_3_0 || answered > offered) {
                break;
            }
            accepted.add(nameOf(answered));
            offered = answered - 1;
        }
        return accepted;
    }

    /** The version of the ServerHello, or -1 when the answer was anything else. */
    private int versionAnsweredTo(InetAddress host, int port, String hostName, int offered) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), connectTimeoutMillis);
            socket.setSoTimeout(answerTimeoutMillis);
            socket.getOutputStream().write(clientHello(offered, hostName, randomBytes()));
            socket.getOutputStream().flush();
            return readServerHelloVersion(socket.getInputStream());
        } catch (IOException e) {
            return -1;
        }
    }

    private byte[] randomBytes() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return bytes;
    }

    static int readServerHelloVersion(InputStream in) throws IOException {
        byte[] start = in.readNBytes(11);
        boolean serverHello = start.length == 11
                && (start[0] & 0xFF) == RECORD_HANDSHAKE
                && (start[5] & 0xFF) == HANDSHAKE_SERVER_HELLO;
        return serverHello ? ((start[9] & 0xFF) << 8) | (start[10] & 0xFF) : -1;
    }

    /**
     * One TLS record with a ClientHello whose highest version is {@code version}. An SSL 3.0
     * hello carries no extensions, because servers of that time do not expect any.
     */
    static byte[] clientHello(int version, String hostName, byte[] random) {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        writeShort(body, version);
        body.writeBytes(random);
        body.write(0);
        writeShort(body, CIPHER_SUITES.length * 2);
        for (int suite : CIPHER_SUITES) {
            writeShort(body, suite);
        }
        body.write(1);
        body.write(0);
        if (version > SSL_3_0) {
            byte[] extensions = extensions(hostName);
            writeShort(body, extensions.length);
            body.writeBytes(extensions);
        }

        ByteArrayOutputStream handshake = new ByteArrayOutputStream();
        handshake.write(HANDSHAKE_CLIENT_HELLO);
        handshake.write(0);
        writeShort(handshake, body.size());
        handshake.writeBytes(body.toByteArray());

        ByteArrayOutputStream record = new ByteArrayOutputStream();
        record.write(RECORD_HANDSHAKE);
        writeShort(record, Math.min(version, TLS_1_0));
        writeShort(record, handshake.size());
        record.writeBytes(handshake.toByteArray());
        return record.toByteArray();
    }

    private static byte[] extensions(String hostName) {
        ByteArrayOutputStream extensions = new ByteArrayOutputStream();
        if (hostName != null && !hostName.isBlank() && hostName.length() <= 253) {
            byte[] name = hostName.getBytes(StandardCharsets.US_ASCII);
            writeShort(extensions, 0x0000);
            writeShort(extensions, name.length + 5);
            writeShort(extensions, name.length + 3);
            extensions.write(0);
            writeShort(extensions, name.length);
            extensions.writeBytes(name);
        }
        writeShort(extensions, 0x000A);
        writeShort(extensions, GROUPS.length * 2 + 2);
        writeShort(extensions, GROUPS.length * 2);
        for (int group : GROUPS) {
            writeShort(extensions, group);
        }
        writeShort(extensions, 0x000B);
        writeShort(extensions, 2);
        extensions.write(1);
        extensions.write(0);
        return extensions.toByteArray();
    }

    private static void writeShort(ByteArrayOutputStream out, int value) {
        out.write((value >> 8) & 0xFF);
        out.write(value & 0xFF);
    }

    private static String nameOf(int version) {
        return switch (version) {
            case TLS_1_1 -> "TLSv1.1";
            case TLS_1_0 -> "TLSv1";
            default -> "SSLv3";
        };
    }
}
