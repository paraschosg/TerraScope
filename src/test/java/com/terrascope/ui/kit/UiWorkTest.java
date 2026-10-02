package com.terrascope.ui.kit;

import com.terrascope.dev.FxToolkit;
import com.terrascope.service.ScanException;
import com.terrascope.service.TerraScopeException;
import javafx.application.Platform;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UiWorkTest {

    @BeforeAll
    static void toolkit() {
        FxToolkit.start();
    }

    @Test
    void resultArrivesOnTheFxThread() throws Exception {
        CompletableFuture<Boolean> onFx = new CompletableFuture<>();
        AtomicBoolean workOnFx = new AtomicBoolean(true);
        UiWork.run(() -> {
            workOnFx.set(Platform.isFxApplicationThread());
            return 42;
        }, value -> onFx.complete(Platform.isFxApplicationThread() && value == 42), problem -> onFx.complete(false));
        assertTrue(onFx.get(5, TimeUnit.SECONDS));
        assertFalse(workOnFx.get(), "work must run off the JavaFX thread");
    }

    @Test
    void serviceExceptionsKeepTheirWords() throws Exception {
        CompletableFuture<Problem> failure = new CompletableFuture<>();
        UiWork.run(() -> {
            throw new TerraScopeException("The scan could not start.", "Close other scans first.");
        }, value -> { }, failure::complete);
        Problem problem = failure.get(5, TimeUnit.SECONDS);
        assertEquals("The scan could not start.", problem.message());
        assertEquals("Close other scans first.", problem.advice());
        assertFalse(problem.unexpected());
    }

    @Test
    void bugsBecomeTheUnexpectedProblem() throws Exception {
        CompletableFuture<Problem> failure = new CompletableFuture<>();
        UiWork.run(() -> {
            throw new IllegalStateException("store closed");
        }, value -> { }, failure::complete);
        Problem problem = failure.get(5, TimeUnit.SECONDS);
        assertEquals(Problem.UNEXPECTED_MESSAGE, problem.message());
        assertTrue(problem.unexpected());
        assertTrue(problem.detail().contains("IllegalStateException: store closed"));
    }

    @Test
    void aClosedScopeRunsNoCallback() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean called = new AtomicBoolean();
        UiWork.Scope scope = new UiWork.Scope(new NoToasts());
        UiWork.Handle handle = scope.run(() -> {
            started.countDown();
            release.await(5, TimeUnit.SECONDS);
            return "late";
        }, value -> called.set(true));
        assertTrue(started.await(5, TimeUnit.SECONDS));
        scope.close();
        release.countDown();
        Thread.sleep(100);
        FxToolkit.flush();
        assertFalse(called.get());
        assertTrue(handle.done());
        UiWork.Handle afterClose = scope.run(() -> "x", value -> called.set(true));
        assertTrue(afterClose.done());
    }

    @Test
    void problemUnwrapsExecutorWrappers() {
        var wrapped = new java.util.concurrent.ExecutionException(
                new ScanException(ScanException.Kind.ALREADY_RUNNING, "A scan is already running.", "Wait for it to finish."));
        assertEquals("A scan is already running.", Problem.of(wrapped).message());
    }

    private static final class NoToasts implements com.terrascope.ui.shell.Toasts {
        @Override
        public void info(String message) {
        }

        @Override
        public void success(String message) {
        }

        @Override
        public void warning(String message) {
        }

        @Override
        public void error(String message, String advice) {
        }
    }
}
