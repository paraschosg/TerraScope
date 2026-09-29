package com.terrascope.scan.probe;

import com.terrascope.model.scan.TlsInfo;

import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509ExtendedTrustManager;
import java.io.IOException;
import java.net.Socket;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.cert.Certificate;
import java.security.cert.CertificateParsingException;
import java.security.cert.X509Certificate;
import java.security.interfaces.ECPublicKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HexFormat;
import java.util.List;

/**
 * Performs a TLS handshake to look at what the server presents. Thread-safe.
 *
 * <p>The trust manager accepts every certificate, because the point is to read certificates that
 * are self-signed, expired or issued for another name. For that reason the context never leaves
 * this class and is never installed as a default, the sockets it creates never carry credentials
 * or user data, and nothing in a {@link TlsInfo} is verified.
 */
public final class TlsInspector {

    private static final int MAX_ALTERNATIVE_NAMES = 50;

    /** The wrapped socket, for one follow-up request, and what the handshake revealed. */
    public record Handshake(SSLSocket socket, TlsInfo info) {
    }

    private static final class InspectOnlyTrustManager extends X509ExtendedTrustManager {

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType, Socket socket) {
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType, Socket socket) {
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType, SSLEngine engine) {
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType, SSLEngine engine) {
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType) {
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType) {
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return new X509Certificate[0];
        }
    }

    private final SSLContext inspectOnly;
    private final Clock clock;

    /** @param clock decides whether a certificate has expired */
    public TlsInspector(Clock clock) {
        this.clock = clock;
        try {
            inspectOnly = SSLContext.getInstance("TLS");
            inspectOnly.init(null, new TrustManager[] {new InspectOnlyTrustManager()}, null);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("This Java runtime has no TLS support", e);
        }
    }

    /**
     * @param connected     a connected socket; the returned socket owns it and closes it
     * @param address       textual address of the server
     * @param hostName      name to ask for (SNI), or null when the target was given as an address
     * @param timeoutMillis limit for every read of the handshake
     * @throws IOException when the handshake fails; the socket is closed then
     */
    public Handshake handshake(Socket connected, String address, int port, String hostName, int timeoutMillis)
            throws IOException {
        SSLSocket socket = (SSLSocket) inspectOnly.getSocketFactory().createSocket(connected, address, port, true);
        try {
            SSLParameters parameters = socket.getSSLParameters();
            parameters.setEndpointIdentificationAlgorithm(null);
            if (hostName != null && !hostName.isBlank()) {
                try {
                    parameters.setServerNames(List.of(new SNIHostName(hostName)));
                } catch (IllegalArgumentException e) {
                    // Not a name SNI can carry; the handshake goes without.
                }
            }
            socket.setSSLParameters(parameters);
            socket.setSoTimeout(timeoutMillis);
            socket.startHandshake();
            return new Handshake(socket, describe(socket.getSession(), clock.instant()));
        } catch (IOException | RuntimeException e) {
            try {
                socket.close();
            } catch (IOException closing) {
                e.addSuppressed(closing);
            }
            throw e;
        }
    }

    /** What a session shows, as presented by the server. */
    static TlsInfo describe(SSLSession session, Instant now) throws IOException {
        Certificate[] chain = session.getPeerCertificates();
        if (chain.length == 0 || !(chain[0] instanceof X509Certificate leaf)) {
            return new TlsInfo(session.getProtocol(), session.getCipherSuite(), null, null, List.of(), null, null,
                    false, false, null, null, null, chain.length);
        }
        return describe(session.getProtocol(), session.getCipherSuite(), leaf, chain.length, now);
    }

    static TlsInfo describe(String protocol, String cipherSuite, X509Certificate leaf, int chainLength, Instant now) {
        Instant notAfter = leaf.getNotAfter().toInstant();
        boolean selfSigned = leaf.getSubjectX500Principal().equals(leaf.getIssuerX500Principal());
        return new TlsInfo(protocol, cipherSuite,
                leaf.getSubjectX500Principal().getName(), leaf.getIssuerX500Principal().getName(),
                alternativeNames(leaf), leaf.getNotBefore().toInstant(), notAfter, selfSigned, now.isAfter(notAfter),
                describeKey(leaf.getPublicKey()), leaf.getSigAlgName(), fingerprint(leaf), chainLength);
    }

    private static List<String> alternativeNames(X509Certificate certificate) {
        List<String> names = new ArrayList<>();
        try {
            Collection<List<?>> entries = certificate.getSubjectAlternativeNames();
            if (entries == null) {
                return names;
            }
            for (List<?> entry : entries) {
                if (entry.size() < 2 || !(entry.get(0) instanceof Integer type) || names.size() >= MAX_ALTERNATIVE_NAMES) {
                    continue;
                }
                String prefix = switch (type) {
                    case 1 -> "email:";
                    case 2 -> "dns:";
                    case 6 -> "uri:";
                    case 7 -> "ip:";
                    default -> null;
                };
                if (prefix != null) {
                    names.add(prefix + entry.get(1));
                }
            }
        } catch (CertificateParsingException e) {
            // A malformed extension: the certificate is reported without alternative names.
        }
        return names;
    }

    private static String fingerprint(X509Certificate certificate) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(certificate.getEncoded());
            return HexFormat.of().withUpperCase().formatHex(digest);
        } catch (GeneralSecurityException e) {
            return null;
        }
    }

    private static String describeKey(PublicKey key) {
        if (key instanceof RSAPublicKey rsa) {
            return "RSA " + rsa.getModulus().bitLength();
        }
        if (key instanceof ECPublicKey ec) {
            return "EC " + ec.getParams().getOrder().bitLength();
        }
        return key.getAlgorithm();
    }
}
