package com.terrascope.scan.nmap;

import com.terrascope.scan.net.CommandRunner;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds the nmap installed on this computer: the path from the settings first, then the
 * Program Files folders, then the absolute entries of {@code PATH}. Only absolute paths of real
 * files named {@code nmap.exe} that answer {@code --version} like nmap are accepted, so a file
 * dropped into the working directory is never picked up.
 */
public final class NmapLocator {

    private static final String EXECUTABLE = "nmap.exe";
    private static final Pattern VERSION = Pattern.compile("Nmap version (\\S+)");

    /** Asks a candidate for its version. */
    @FunctionalInterface
    public interface VersionReader {

        /** What the executable printed for {@code --version}; empty when it could not be run. */
        Optional<String> versionOutput(Path executable);
    }

    /**
     * @param installation       what was found, if anything
     * @param configuredUnusable true when the settings name a path and that path is no usable nmap
     */
    public record Located(Optional<NmapInstallation> installation, boolean configuredUnusable) {
    }

    private final Function<String, String> environment;
    private final VersionReader versionReader;

    /** Looks in the real environment and runs the candidates. */
    public static NmapLocator ofSystem() {
        return new NmapLocator(System::getenv, NmapLocator::runForVersion);
    }

    /** @param environment value of an environment variable, or null */
    public NmapLocator(Function<String, String> environment, VersionReader versionReader) {
        this.environment = environment;
        this.versionReader = versionReader;
    }

    /** @param configuredPath the path from the settings; blank to search only */
    public Located locate(String configuredPath) {
        boolean configured = configuredPath != null && !configuredPath.isBlank();
        if (configured) {
            Optional<NmapInstallation> atConfiguredPath = toPath(configuredPath.trim()).flatMap(this::inspect);
            if (atConfiguredPath.isPresent()) {
                return new Located(atConfiguredPath, false);
            }
        }
        for (Path candidate : usualPlaces()) {
            Optional<NmapInstallation> installation = inspect(candidate);
            if (installation.isPresent()) {
                return new Located(installation, configured);
            }
        }
        return new Located(Optional.empty(), configured);
    }

    private List<Path> usualPlaces() {
        List<Path> candidates = new ArrayList<>();
        for (String variable : List.of("ProgramFiles(x86)", "ProgramFiles", "ProgramW6432")) {
            String folder = environment.apply(variable);
            if (folder != null && !folder.isBlank()) {
                toPath(folder).ifPresent(path -> candidates.add(path.resolve("Nmap").resolve(EXECUTABLE)));
            }
        }
        String searchPath = environment.apply("PATH");
        if (searchPath != null) {
            for (String folder : searchPath.split(File.pathSeparator)) {
                if (!folder.isBlank()) {
                    toPath(folder.trim()).ifPresent(path -> candidates.add(path.resolve(EXECUTABLE)));
                }
            }
        }
        return candidates;
    }

    private static Optional<Path> toPath(String text) {
        try {
            return Optional.of(Path.of(text));
        } catch (InvalidPathException e) {
            return Optional.empty();
        }
    }

    private Optional<NmapInstallation> inspect(Path candidate) {
        boolean plausible = candidate.isAbsolute() && candidate.getFileName() != null
                && candidate.getFileName().toString().equalsIgnoreCase(EXECUTABLE) && Files.isRegularFile(candidate);
        if (!plausible) {
            return Optional.empty();
        }
        Path real;
        try {
            real = candidate.toRealPath();
        } catch (IOException e) {
            return Optional.empty();
        }
        return versionReader.versionOutput(real)
                .map(VERSION::matcher)
                .filter(Matcher::find)
                .map(version -> new NmapInstallation(real, version.group(1)));
    }

    private static Optional<String> runForVersion(Path executable) {
        try {
            CommandRunner.Result result = CommandRunner.run(List.of(executable.toString(), "--version"),
                    Duration.ofSeconds(10), StandardCharsets.UTF_8);
            return result.succeeded() ? Optional.of(result.output()) : Optional.empty();
        } catch (IOException e) {
            return Optional.empty();
        }
    }
}
