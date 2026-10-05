package com.terrascope.web;

import com.terrascope.model.web.HttpExchange;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import java.net.InetSocketAddress;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.util.Optional;

/**
 * Reads a server's TLS details for inspection only, exactly like the scanner: it opens one TLS
 * connection with a trust-all manager, records the negotiated protocol and the leaf certificate,
 * then closes. It sends no application data. The {@code trusted} flag is computed separately with
 * the default trust manager so a self-signed or expired certificate is reported, not hidden.
 */
final class TlsInspector {

    private TlsInspector() {
    }

    /** Inspects {@code host:port}; empty when the handshake cannot be completed. */
    static Optional<HttpExchange.TlsDetails> inspect(String host, int port) {
        try {
            SSLContext context = SSLContext.getInstance("TLS");
            RecordingTrustManager recorder = new RecordingTrustManager();
            context.init(null, new TrustManager[]{recorder}, null);
            try (SSLSocket socket = (SSLSocket) context.getSocketFactory().createSocket()) {
                socket.connect(new InetSocketAddress(host, port), 4000);
                socket.setSoTimeout(4000);
                try {
                    SSLSocket named = socket;
                    var params = named.getSSLParameters();
                    params.setServerNames(java.util.List.of(new javax.net.ssl.SNIHostName(host)));
                    named.setSSLParameters(params);
                } catch (RuntimeException ignoreSni) {
                    // some hosts are plain IPs; SNI is best effort
                }
                socket.startHandshake();
                var session = socket.getSession();
                X509Certificate[] chain = recorder.chain;
                if (chain == null || chain.length == 0) {
                    return Optional.empty();
                }
                X509Certificate leaf = chain[0];
                boolean selfSigned = leaf.getSubjectX500Principal().equals(leaf.getIssuerX500Principal());
                boolean expired = Instant.now().isBefore(leaf.getNotBefore().toInstant())
                        || Instant.now().isAfter(leaf.getNotAfter().toInstant());
                boolean trusted = defaultTrusts(chain);
                return Optional.of(new HttpExchange.TlsDetails(
                        session.getProtocol(), session.getCipherSuite(),
                        leaf.getSubjectX500Principal().getName(), leaf.getIssuerX500Principal().getName(),
                        leaf.getNotAfter().toInstant(), selfSigned, expired, trusted));
            }
        } catch (Exception unreachable) {
            return Optional.empty();
        }
    }

    private static boolean defaultTrusts(X509Certificate[] chain) {
        try {
            javax.net.ssl.TrustManagerFactory tmf = javax.net.ssl.TrustManagerFactory.getInstance(
                    javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm());
            tmf.init((java.security.KeyStore) null);
            for (TrustManager tm : tmf.getTrustManagers()) {
                if (tm instanceof X509TrustManager x509) {
                    x509.checkServerTrusted(chain, "RSA");
                    return true;
                }
            }
        } catch (Exception notTrusted) {
            return false;
        }
        return false;
    }

    private static final class RecordingTrustManager implements X509TrustManager {
        private volatile X509Certificate[] chain;

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType) {
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            this.chain = chain;
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return new X509Certificate[0];
        }
    }
}
