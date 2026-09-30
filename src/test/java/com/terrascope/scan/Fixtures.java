package com.terrascope.scan;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/** Recorded output of real programs and synthetic samples, under {@code src/test/resources/com/terrascope/scan}. */
public final class Fixtures {

    private Fixtures() {
    }

    /** @param path relative to the scan package, e.g. "fixtures/arp-a-en-US.txt" or "nmap/nmap-sn-localhost.xml" */
    public static InputStream stream(String path) {
        InputStream in = Fixtures.class.getResourceAsStream(path);
        if (in == null) {
            throw new IllegalArgumentException("No fixture " + path);
        }
        return in;
    }

    public static byte[] bytes(String path) {
        try (InputStream in = stream(path)) {
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static String text(String path, Charset charset) {
        return new String(bytes(path), charset);
    }

    public static String utf8(String path) {
        return text(path, StandardCharsets.UTF_8);
    }
}
