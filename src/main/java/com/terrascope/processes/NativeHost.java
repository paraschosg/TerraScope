package com.terrascope.processes;

import com.terrascope.model.process.NetConnection;
import com.terrascope.scan.net.CommandRunner;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** {@link Host} on Windows. */
final class NativeHost implements Host {

    static final Duration SIGNATURE_LIMIT = Duration.ofSeconds(30);

    private final WinApi api;
    private final Images images;
    private final int[] bufferSize = {1 << 20};

    NativeHost(WinApi api) {
        this.api = api;
        this.images = new Images(api);
    }

    @Override
    public synchronized List<RawProcess> processes() {
        return NativeProbe.list(api, bufferSize);
    }

    @Override
    public List<NetConnection> sockets() {
        return Sockets.read(api);
    }

    @Override
    public synchronized RawSample.Image image(long pid) {
        return images.of(pid);
    }

    @Override
    public boolean terminate(long pid) throws InterruptedException {
        Optional<ProcessHandle> handle = ProcessHandle.of(pid);
        if (handle.isEmpty()) {
            return false;
        }
        if (!handle.get().destroyForcibly()) {
            return false;
        }
        try {
            handle.get().onExit().get(3, TimeUnit.SECONDS);
        } catch (ExecutionException | TimeoutException e) {
            return !handle.get().isAlive();
        }
        return true;
    }

    @Override
    public void showInExplorer(String path) throws IOException {
        String windows = System.getenv().getOrDefault("SystemRoot", "C:\\Windows");
        new ProcessBuilder(windows + "\\explorer.exe", "/select," + path).start();
    }

    @Override
    public String signature(String path) throws IOException, InterruptedException {
        String script = """
                $ErrorActionPreference = 'Stop'
                [Console]::OutputEncoding = [Text.Encoding]::UTF8
                $s = Get-AuthenticodeSignature -LiteralPath '%s'
                $signer = ''
                if ($s.SignerCertificate) { $signer = $s.SignerCertificate.GetNameInfo('SimpleName', $false) }
                [ordered]@{ status = [string]$s.Status; signer = $signer } | ConvertTo-Json -Compress
                """.formatted(path.replace("'", "''"));
        String encoded = Base64.getEncoder().encodeToString(script.getBytes(StandardCharsets.UTF_16LE));
        List<String> command = List.of(CommandRunner.system32("WindowsPowerShell\\v1.0\\powershell.exe"),
                "-NoLogo", "-NoProfile", "-NonInteractive", "-EncodedCommand", encoded);
        CommandRunner.Result result = CommandRunner.run(command, SIGNATURE_LIMIT, StandardCharsets.UTF_8);
        if (Thread.currentThread().isInterrupted()) {
            throw new InterruptedException();
        }
        return result.succeeded() ? result.output().strip() : "";
    }
}
