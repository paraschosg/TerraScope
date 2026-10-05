package com.terrascope.web;

import com.sun.net.httpserver.HttpServer;
import com.terrascope.core.EventBus;
import com.terrascope.model.account.PasswordStrength;
import com.terrascope.model.account.Session;
import com.terrascope.model.account.UserAccount;
import com.terrascope.model.web.ManualRequest;
import com.terrascope.model.web.ScanScope;
import com.terrascope.model.web.SpiderOptions;
import com.terrascope.service.AccountException;
import com.terrascope.service.AccountService;
import com.terrascope.service.SpiderJob;
import com.terrascope.service.WebReviewException;
import com.terrascope.service.WebReviewListener;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class WebReviewEngineTest {

    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private EventBus events;
    private WebReviewEngine engine;
    private HttpServer slowSite;

    private WebReviewEngine engine(boolean acknowledged) throws IOException {
        Path home = Files.createTempDirectory("tsengine");
        events = new EventBus();
        engine = new WebReviewEngine(home, events, new TestAccounts(acknowledged),
                Clock.fixed(Instant.now(), ZoneOffset.UTC), executor);
        return engine;
    }

    @AfterEach
    void tearDown() {
        if (engine != null) {
            engine.close();
        }
        if (events != null) {
            events.close();
        }
        if (slowSite != null) {
            slowSite.stop(0);
        }
        executor.shutdownNow();
    }

    @Test
    void refusesWhenNotAcknowledged() throws IOException {
        WebReviewEngine e = engine(false);
        WebReviewException ex = assertThrows(WebReviewException.class,
                () -> e.spider(ScanScope.ofOrigin("http://127.0.0.1:1"), SpiderOptions.defaults(), true,
                        new WebReviewListener() { }));
        assertEquals(WebReviewException.Kind.NOT_ACKNOWLEDGED, ex.kind());
        WebReviewException proxyEx = assertThrows(WebReviewException.class,
                () -> e.startProxy(ScanScope.ofOrigin("http://127.0.0.1:1"), new WebReviewListener() { }));
        assertEquals(WebReviewException.Kind.NOT_ACKNOWLEDGED, proxyEx.kind());
    }

    @Test
    void refusesNonLocalWithoutConfirmation() throws IOException {
        WebReviewEngine e = engine(true);
        WebReviewException ex = assertThrows(WebReviewException.class,
                () -> e.spider(ScanScope.ofOrigin("https://example.com"), SpiderOptions.defaults(), false,
                        new WebReviewListener() { }));
        assertEquals(WebReviewException.Kind.CONFIRM_NON_LOCAL, ex.kind());
    }

    @Test
    void refusesManualSendOutOfScope() throws IOException {
        WebReviewEngine e = engine(true);
        WebReviewException ex = assertThrows(WebReviewException.class,
                () -> e.send(ManualRequest.get("http://elsewhere.test/x"), ScanScope.ofOrigin("http://in.test")));
        assertEquals(WebReviewException.Kind.OUT_OF_SCOPE, ex.kind());
    }

    @Test
    void refusesASecondSpiderWhileOneRuns() throws Exception {
        slowSite = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        slowSite.createContext("/", ex -> {
            try {
                Thread.sleep(400);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            byte[] b = "<html><body><a href=\"/a\">a</a></body></html>".getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "text/html");
            ex.sendResponseHeaders(200, b.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(b);
            }
        });
        slowSite.start();
        String origin = "http://127.0.0.1:" + slowSite.getAddress().getPort();
        WebReviewEngine e = engine(true);
        SpiderJob first = e.spider(ScanScope.ofOrigin(origin), SpiderOptions.defaults(), true,
                new WebReviewListener() { });
        try {
            WebReviewException ex = assertThrows(WebReviewException.class,
                    () -> e.spider(ScanScope.ofOrigin(origin), SpiderOptions.defaults(), true,
                            new WebReviewListener() { }));
            assertEquals(WebReviewException.Kind.ALREADY_RUNNING, ex.kind());
        } finally {
            first.stop();
            first.result().get(10, TimeUnit.SECONDS);
        }
    }

    /** Minimal account service: only {@link #current()} is used by the engine. */
    private static final class TestAccounts implements AccountService {
        private final boolean acknowledged;

        TestAccounts(boolean acknowledged) {
            this.acknowledged = acknowledged;
        }

        @Override
        public Optional<Session> current() {
            return Optional.of(new Session(new UserAccount(1, "tester", "Tester", Instant.now(), Instant.now(),
                    acknowledged), Instant.now()));
        }

        @Override
        public boolean hasAnyAccount() {
            return true;
        }

        @Override
        public List<String> passwordProblems(char[] candidate) {
            return List.of();
        }

        @Override
        public PasswordStrength passwordStrength(char[] candidate) {
            throw new UnsupportedOperationException();
        }

        @Override
        public UserAccount register(String username, String displayName, char[] password) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Session signIn(String username, char[] password) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void signOut() {
        }

        @Override
        public UserAccount acknowledgeAuthorizedUse() {
            throw new UnsupportedOperationException();
        }

        @Override
        public UserAccount updateDisplayName(String displayName) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void changePassword(char[] currentPassword, char[] newPassword) {
        }

        @Override
        public Path exportData(Path directory) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void deleteRecordedData(char[] password) {
        }

        @Override
        public void deleteAccount(char[] password) {
        }
    }
}
