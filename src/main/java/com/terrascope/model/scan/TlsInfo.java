package com.terrascope.model.scan;

import java.time.Instant;
import java.util.List;

/**
 * What a TLS handshake revealed. Read with a trust-all manager for inspection only, so nothing
 * here is verified.
 */
public record TlsInfo(
        String protocol,
        String cipherSuite,
        String subject,
        String issuer,
        List<String> subjectAltNames,
        Instant notBefore,
        Instant notAfter,
        boolean selfSigned,
        boolean expired,
        String publicKey,
        String signatureAlgorithm,
        String sha256Fingerprint,
        int chainLength) {

    public TlsInfo {
        subjectAltNames = List.copyOf(subjectAltNames);
    }
}
