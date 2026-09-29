package com.terrascope.auth;

import org.bouncycastle.crypto.generators.Argon2BytesGenerator;
import org.bouncycastle.crypto.params.Argon2Parameters;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.Optional;

/**
 * Hashes passwords with Argon2id and checks them. Thread-safe.
 *
 * <p>A hash is stored in PHC form, which carries its parameters and its salt:
 * {@code $argon2id$v=19$m=65536,t=4,p=1$<salt>$<hash>}. Every hash gets its own random salt of
 * 16 bytes and is 32 bytes long. Checking uses the parameters stored with the hash, so the cost
 * can be raised later without locking anybody out; {@link #outdated} finds the hashes to renew.
 *
 * <p>Passwords are never turned into strings. No method wipes the array it is given: that is the
 * caller's duty. The bytes derived from it are wiped here.
 */
public final class PasswordHasher {

    /**
     * How expensive a hash is.
     *
     * @param memoryKib   memory in kibibytes
     * @param iterations  passes over the memory
     * @param parallelism lanes; Bouncy Castle computes them on one thread
     */
    public record Cost(int memoryKib, int iterations, int parallelism) {

        private static final int MOST_MEMORY_KIB = 1 << 20;
        private static final int MOST_ITERATIONS = 64;
        private static final int MOST_PARALLELISM = 16;

        public Cost {
            if (parallelism < 1 || parallelism > MOST_PARALLELISM
                    || iterations < 1 || iterations > MOST_ITERATIONS
                    || memoryKib < 8 * parallelism || memoryKib > MOST_MEMORY_KIB) {
                throw new IllegalArgumentException("Unusable Argon2 cost: m=" + memoryKib + ", t=" + iterations
                        + ", p=" + parallelism);
            }
        }

        /**
         * 64 MiB, 4 passes, 1 lane: between 240 and 310 ms per hash with Bouncy Castle 1.86 on
         * the computer TerraScope was built on (JDK 25, measured 2026-09-29).
         */
        public static Cost standard() {
            return new Cost(65_536, 4, 1);
        }
    }

    private record Encoded(Cost cost, byte[] salt, byte[] hash) {
    }

    private static final String ALGORITHM = "argon2id";
    private static final int SALT_BYTES = 16;
    private static final int HASH_BYTES = 32;
    private static final Base64.Encoder BASE64 = Base64.getEncoder().withoutPadding();
    private static final Base64.Decoder BASE64_DECODER = Base64.getDecoder();

    private final Cost cost;
    private final SecureRandom random;
    private final byte[] decoySalt = new byte[SALT_BYTES];

    public PasswordHasher(Cost cost, SecureRandom random) {
        this.cost = cost;
        this.random = random;
        random.nextBytes(decoySalt);
    }

    public Cost cost() {
        return cost;
    }

    /** A new hash of the password, with a new salt, in PHC form. */
    public String hash(char[] password) {
        byte[] salt = new byte[SALT_BYTES];
        random.nextBytes(salt);
        byte[] hash = argon2id(password, salt, cost, HASH_BYTES);
        return "$" + ALGORITHM + "$v=" + Argon2Parameters.ARGON2_VERSION_13
                + "$m=" + cost.memoryKib() + ",t=" + cost.iterations() + ",p=" + cost.parallelism()
                + "$" + BASE64.encodeToString(salt) + "$" + BASE64.encodeToString(hash);
    }

    /**
     * True when the password is the one that was hashed. Compares in constant time. A stored
     * hash that cannot be read matches nothing, and costs as much as one that can.
     */
    public boolean matches(char[] password, String stored) {
        Optional<Encoded> encoded = decode(stored);
        if (encoded.isEmpty()) {
            decoy(password);
            return false;
        }
        byte[] expected = encoded.get().hash();
        byte[] actual = argon2id(password, encoded.get().salt(), encoded.get().cost(), expected.length);
        return MessageDigest.isEqual(expected, actual);
    }

    /**
     * Spends the time a check takes, for a user name that does not exist: a wrong user name must
     * not answer faster than a wrong password.
     */
    public void decoy(char[] password) {
        byte[] hash = argon2id(password, decoySalt, cost, HASH_BYTES);
        MessageDigest.isEqual(hash, decoySalt);
    }

    /** True when the stored hash was made with another cost than today's, or cannot be read. */
    public boolean outdated(String stored) {
        return decode(stored).map(encoded -> !encoded.cost().equals(cost)).orElse(true);
    }

    private static byte[] argon2id(char[] password, byte[] salt, Cost cost, int length) {
        Argon2Parameters parameters = new Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
                .withVersion(Argon2Parameters.ARGON2_VERSION_13)
                .withMemoryAsKB(cost.memoryKib())
                .withIterations(cost.iterations())
                .withParallelism(cost.parallelism())
                .withSalt(salt)
                .build();
        Argon2BytesGenerator generator = new Argon2BytesGenerator();
        generator.init(parameters);
        byte[] secret = utf8(password);
        try {
            byte[] hash = new byte[length];
            generator.generateBytes(secret, hash);
            return hash;
        } finally {
            Arrays.fill(secret, (byte) 0);
        }
    }

    private static byte[] utf8(char[] text) {
        ByteBuffer encoded = StandardCharsets.UTF_8.encode(CharBuffer.wrap(text));
        byte[] bytes = new byte[encoded.remaining()];
        encoded.get(bytes);
        if (encoded.hasArray()) {
            Arrays.fill(encoded.array(), (byte) 0);
        }
        return bytes;
    }

    private static Optional<Encoded> decode(String stored) {
        if (stored == null) {
            return Optional.empty();
        }
        String[] parts = stored.split("\\$", -1);
        if (parts.length != 6 || !parts[0].isEmpty() || !parts[1].equals(ALGORITHM)
                || !parts[2].equals("v=" + Argon2Parameters.ARGON2_VERSION_13)) {
            return Optional.empty();
        }
        try {
            String[] cost = parts[3].split(",", -1);
            if (cost.length != 3) {
                return Optional.empty();
            }
            Cost stated = new Cost(number(cost[0], "m="), number(cost[1], "t="), number(cost[2], "p="));
            byte[] salt = BASE64_DECODER.decode(parts[4]);
            byte[] hash = BASE64_DECODER.decode(parts[5]);
            if (salt.length < 8 || hash.length < 16) {
                return Optional.empty();
            }
            return Optional.of(new Encoded(stated, salt, hash));
        } catch (IllegalArgumentException unreadable) {
            return Optional.empty();
        }
    }

    private static int number(String text, String prefix) {
        if (!text.startsWith(prefix)) {
            throw new IllegalArgumentException("Expected " + prefix);
        }
        return Integer.parseInt(text.substring(prefix.length()));
    }
}
