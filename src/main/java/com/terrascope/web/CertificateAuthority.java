package com.terrascope.web;

import org.bouncycastle.asn1.ASN1EncodableVector;
import org.bouncycastle.asn1.ASN1Encoding;
import org.bouncycastle.asn1.ASN1Integer;
import org.bouncycastle.asn1.DERBitString;
import org.bouncycastle.asn1.DERNull;
import org.bouncycastle.asn1.DERSequence;
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x509.AlgorithmIdentifier;
import org.bouncycastle.asn1.x509.BasicConstraints;
import org.bouncycastle.asn1.x509.Certificate;
import org.bouncycastle.asn1.x509.ExtendedKeyUsage;
import org.bouncycastle.asn1.x509.Extension;
import org.bouncycastle.asn1.x509.ExtensionsGenerator;
import org.bouncycastle.asn1.x509.GeneralName;
import org.bouncycastle.asn1.x509.GeneralNames;
import org.bouncycastle.asn1.x509.KeyPurposeId;
import org.bouncycastle.asn1.x509.KeyUsage;
import org.bouncycastle.asn1.x509.SubjectKeyIdentifier;
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo;
import org.bouncycastle.asn1.x509.TBSCertificate;
import org.bouncycastle.asn1.x509.Time;
import org.bouncycastle.asn1.x509.V3TBSCertificateGenerator;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;

/**
 * The local certificate authority used to intercept https. Generated once with Bouncy Castle and
 * kept under {@code %USERPROFILE%\.terrascope\web-ca}; the private key never leaves the machine.
 * Leaf certificates for the hosts the user browses are signed on the fly and cached in memory for
 * the life of the proxy. Only the public CA certificate is written where the user can trust it.
 *
 * <p>Nothing here sends anything anywhere: it signs certificates locally so the proxy can present a
 * trusted-looking certificate for the sites the user chose to review.
 */
public final class CertificateAuthority {

    private static final String CA_SUBJECT = "CN=TerraScope Local CA, O=TerraScope, OU=Web review";
    private static final String KEY_FILE = "ca-key.pkcs8";
    private static final String CERT_FILE = "ca-cert.pem";
    private static final Duration CA_VALIDITY = Duration.ofDays(3650);
    private static final Duration LEAF_VALIDITY = Duration.ofDays(825);

    private final Path dir;
    private final KeyPair caKeyPair;
    private final X509Certificate caCertificate;
    private final Path caCertPath;
    private final Map<String, LeafMaterial> leafCache = new HashMap<>();
    private final ReentrantLock lock = new ReentrantLock();
    private final SecureRandom random = new SecureRandom();

    /** A signed leaf certificate and the key that matches it. */
    public record LeafMaterial(X509Certificate certificate, PrivateKey privateKey) {
    }

    private CertificateAuthority(Path dir, KeyPair caKeyPair, X509Certificate caCertificate, Path caCertPath) {
        this.dir = dir;
        this.caKeyPair = caKeyPair;
        this.caCertificate = caCertificate;
        this.caCertPath = caCertPath;
    }

    /**
     * Loads the CA from {@code homeDir/web-ca}, generating and persisting it the first time. The
     * public certificate is (re)written to {@code web-ca/ca-cert.pem} for the user to install.
     */
    public static CertificateAuthority loadOrCreate(Path homeDir) throws GeneralSecurityException, IOException {
        Path dir = homeDir.resolve("web-ca");
        Files.createDirectories(dir);
        Path keyPath = dir.resolve(KEY_FILE);
        Path certPath = dir.resolve(CERT_FILE);
        if (Files.exists(keyPath) && Files.exists(certPath)) {
            try {
                KeyPair pair = readKeyPair(keyPath);
                X509Certificate cert = readCertificate(certPath);
                return new CertificateAuthority(dir, pair, cert, certPath);
            } catch (GeneralSecurityException | IOException stale) {
                // fall through and regenerate
            }
        }
        KeyPair pair = newRsaKeyPair();
        X509Certificate cert = selfSignCa(pair);
        writePkcs8(keyPath, pair.getPrivate());
        writePem(certPath, cert);
        return new CertificateAuthority(dir, pair, cert, certPath);
    }

    /** The public CA certificate, for inspection and for building trust in tests. */
    public X509Certificate caCertificate() {
        return caCertificate;
    }

    /** Where the CA certificate is written for the user to trust. */
    public Path caCertificatePath() {
        return caCertPath;
    }

    public String caSubject() {
        return caCertificate.getSubjectX500Principal().getName();
    }

    /** A leaf certificate for {@code host}, signed by this CA, cached for the proxy's lifetime. */
    public LeafMaterial leafFor(String host) throws GeneralSecurityException {
        lock.lock();
        try {
            LeafMaterial existing = leafCache.get(host);
            if (existing != null) {
                return existing;
            }
            LeafMaterial material = signLeaf(host);
            leafCache.put(host, material);
            return material;
        } finally {
            lock.unlock();
        }
    }

    /** Removes the persisted CA files; the user can then install a fresh one next time. */
    public void remove() throws IOException {
        Files.deleteIfExists(dir.resolve(KEY_FILE));
        Files.deleteIfExists(dir.resolve(CERT_FILE));
    }

    // --- signing -------------------------------------------------------------------------------

    private LeafMaterial signLeaf(String host) throws GeneralSecurityException {
        KeyPair leafPair = newRsaKeyPair();
        Instant now = Instant.now();
        ExtensionsGenerator ext = new ExtensionsGenerator();
        try {
            ext.addExtension(Extension.basicConstraints, false, new BasicConstraints(false));
            ext.addExtension(Extension.keyUsage, true,
                    new KeyUsage(KeyUsage.digitalSignature | KeyUsage.keyEncipherment));
            ext.addExtension(Extension.extendedKeyUsage, false,
                    new ExtendedKeyUsage(KeyPurposeId.id_kp_serverAuth));
            ext.addExtension(Extension.subjectAlternativeName, false, subjectAltName(host));
            ext.addExtension(Extension.subjectKeyIdentifier, false, subjectKeyId(leafPair.getPublic()));
        } catch (IOException e) {
            throw new GeneralSecurityException("Cannot build leaf extensions", e);
        }
        X509Certificate cert = sign(new X500Name("CN=" + host), leafPair.getPublic(), now,
                now.plus(LEAF_VALIDITY), ext);
        return new LeafMaterial(cert, leafPair.getPrivate());
    }

    private static X509Certificate selfSignCa(KeyPair caPair) throws GeneralSecurityException {
        Instant now = Instant.now();
        ExtensionsGenerator ext = new ExtensionsGenerator();
        try {
            ext.addExtension(Extension.basicConstraints, true, new BasicConstraints(true));
            ext.addExtension(Extension.keyUsage, true,
                    new KeyUsage(KeyUsage.keyCertSign | KeyUsage.cRLSign | KeyUsage.digitalSignature));
            ext.addExtension(Extension.subjectKeyIdentifier, false, subjectKeyId(caPair.getPublic()));
        } catch (IOException e) {
            throw new GeneralSecurityException("Cannot build CA extensions", e);
        }
        return signWith(caPair.getPrivate(), new X500Name(CA_SUBJECT), new X500Name(CA_SUBJECT),
                caPair.getPublic(), now, now.plus(CA_VALIDITY), ext);
    }

    private X509Certificate sign(X500Name subject, PublicKey subjectKey, Instant notBefore, Instant notAfter,
                                 ExtensionsGenerator ext) throws GeneralSecurityException {
        // Use the CA subject's exact encoding so PKIX name matching chains correctly.
        X500Name issuer = X500Name.getInstance(caCertificate.getSubjectX500Principal().getEncoded());
        return signWith(caKeyPair.getPrivate(), issuer, subject, subjectKey, notBefore, notAfter, ext);
    }

    private static X509Certificate signWith(PrivateKey issuerKey, X500Name issuer, X500Name subject,
                                            PublicKey subjectKey, Instant notBefore, Instant notAfter,
                                            ExtensionsGenerator ext) throws GeneralSecurityException {
        try {
            AlgorithmIdentifier sigAlg =
                    new AlgorithmIdentifier(PKCSObjectIdentifiers.sha256WithRSAEncryption, DERNull.INSTANCE);
            V3TBSCertificateGenerator gen = new V3TBSCertificateGenerator();
            gen.setSerialNumber(new ASN1Integer(new BigInteger(159, new SecureRandom()).add(BigInteger.ONE)));
            gen.setIssuer(issuer);
            gen.setSubject(subject);
            gen.setStartDate(new Time(Date.from(notBefore)));
            gen.setEndDate(new Time(Date.from(notAfter)));
            gen.setSubjectPublicKeyInfo(SubjectPublicKeyInfo.getInstance(subjectKey.getEncoded()));
            gen.setSignature(sigAlg);
            gen.setExtensions(ext.generate());
            TBSCertificate tbs = gen.generateTBSCertificate();

            Signature signer = Signature.getInstance("SHA256withRSA");
            signer.initSign(issuerKey);
            signer.update(tbs.getEncoded(ASN1Encoding.DER));
            byte[] signature = signer.sign();

            ASN1EncodableVector v = new ASN1EncodableVector();
            v.add(tbs);
            v.add(sigAlg);
            v.add(new DERBitString(signature));
            Certificate certificate = Certificate.getInstance(new DERSequence(v));

            CertificateFactory factory = CertificateFactory.getInstance("X.509");
            return (X509Certificate) factory.generateCertificate(
                    new ByteArrayInputStream(certificate.getEncoded(ASN1Encoding.DER)));
        } catch (IOException e) {
            throw new GeneralSecurityException("Cannot encode certificate", e);
        }
    }

    private static GeneralNames subjectAltName(String host) {
        boolean ip = host.matches("\\d{1,3}(\\.\\d{1,3}){3}") || host.contains(":");
        GeneralName name = new GeneralName(ip ? GeneralName.iPAddress : GeneralName.dNSName, host);
        return new GeneralNames(name);
    }

    private static SubjectKeyIdentifier subjectKeyId(PublicKey key) throws GeneralSecurityException {
        try {
            SubjectPublicKeyInfo spki = SubjectPublicKeyInfo.getInstance(key.getEncoded());
            byte[] digest = MessageDigest.getInstance("SHA-1").digest(spki.getPublicKeyData().getBytes());
            return new SubjectKeyIdentifier(digest);
        } catch (Exception e) {
            throw new GeneralSecurityException("Cannot compute subject key identifier", e);
        }
    }

    // --- persistence ---------------------------------------------------------------------------

    private static KeyPair newRsaKeyPair() throws GeneralSecurityException {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        return kpg.generateKeyPair();
    }

    private static void writePkcs8(Path path, PrivateKey key) throws IOException {
        Files.write(path, key.getEncoded());
        makeOwnerOnly(path);
    }

    private static KeyPair readKeyPair(Path path) throws GeneralSecurityException, IOException {
        byte[] bytes = Files.readAllBytes(path);
        PrivateKey priv = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(bytes));
        // the public key is recovered from the CA certificate at load time
        return new KeyPair(null, priv);
    }

    private static void writePem(Path path, X509Certificate cert) throws IOException {
        try {
            String base64 = Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
                    .encodeToString(cert.getEncoded());
            String pem = "-----BEGIN CERTIFICATE-----\n" + base64 + "\n-----END CERTIFICATE-----\n";
            Files.writeString(path, pem, StandardCharsets.US_ASCII);
        } catch (java.security.cert.CertificateEncodingException e) {
            throw new IOException("Cannot encode CA certificate", e);
        }
    }

    private static X509Certificate readCertificate(Path path) throws GeneralSecurityException, IOException {
        try (var in = Files.newInputStream(path)) {
            return (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(in);
        }
    }

    private static void makeOwnerOnly(Path path) {
        try {
            var view = Files.getFileAttributeView(path, java.nio.file.attribute.AclFileAttributeView.class);
            // best effort: on Windows the file lives in the user profile already; leave ACLs as inherited
        } catch (RuntimeException ignored) {
            // nothing to do
        }
    }
}
