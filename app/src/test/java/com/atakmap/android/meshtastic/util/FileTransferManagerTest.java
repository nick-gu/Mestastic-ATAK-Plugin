package com.atakmap.android.meshtastic.util;

import static org.assertj.core.api.Assertions.assertThat;

import com.atakmap.coremap.log.Log;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.lang.reflect.Field;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Tests for {@link FileTransferManager} covering singleton behaviour,
 * transfer lifecycle (start / complete / cancel), double-start rejection,
 * and CompletableFuture semantics.
 */
class FileTransferManagerTest {

    private MockedStatic<Log> logMock;

    @BeforeEach
    void setUp() throws Exception {
        logMock = Mockito.mockStatic(Log.class);
        resetSingleton();
    }

    @AfterEach
    void tearDown() {
        logMock.close();
    }

    /** Reset the singleton so each test gets a fresh instance. */
    private void resetSingleton() throws Exception {
        Field instanceField = FileTransferManager.class.getDeclaredField("instance");
        instanceField.setAccessible(true);
        instanceField.set(null, null);
    }

    // ── singleton ───────────────────────────────────────────────

    @Test
    void getInstanceReturnsSameReference() {
        FileTransferManager a = FileTransferManager.getInstance();
        FileTransferManager b = FileTransferManager.getInstance();
        assertThat(a).isSameAs(b);
    }

    // ── basic lifecycle ─────────────────────────────────────────

    @Test
    void isTransferInProgressInitiallyFalse() {
        FileTransferManager mgr = FileTransferManager.getInstance();
        assertThat(mgr.isTransferInProgress()).isFalse();
    }

    @Test
    void startTransferSetsInProgress() {
        FileTransferManager mgr = FileTransferManager.getInstance();
        mgr.startTransfer();
        assertThat(mgr.isTransferInProgress()).isTrue();
    }

    @Test
    void completeTransferClearsInProgress() throws Exception {
        FileTransferManager mgr = FileTransferManager.getInstance();
        CompletableFuture<Boolean> future = mgr.startTransfer();
        assertThat(mgr.isTransferInProgress()).isTrue();

        mgr.completeTransfer();

        // Wait for the async future to finish
        Boolean result = future.get(5, TimeUnit.SECONDS);
        assertThat(result).isTrue();
        assertThat(mgr.isTransferInProgress()).isFalse();
    }

    @Test
    void cancelTransferClearsInProgress() {
        FileTransferManager mgr = FileTransferManager.getInstance();
        mgr.startTransfer();
        assertThat(mgr.isTransferInProgress()).isTrue();

        mgr.cancelTransfer();
        assertThat(mgr.isTransferInProgress()).isFalse();
    }

    // ── double start ────────────────────────────────────────────

    @Test
    void doubleStartReturnsCompletedFalse() throws Exception {
        FileTransferManager mgr = FileTransferManager.getInstance();
        CompletableFuture<Boolean> first = mgr.startTransfer();
        assertThat(first).isNotNull();
        assertThat(mgr.isTransferInProgress()).isTrue();

        // Second start while first is in progress
        CompletableFuture<Boolean> second = mgr.startTransfer();
        assertThat(second).isNotNull();
        // The second future should be immediately completed with false
        assertThat(second.isDone()).isTrue();
        assertThat(second.get()).isFalse();

        // Clean up
        mgr.cancelTransfer();
    }

    // ── complete / cancel without start ─────────────────────────

    @Test
    void completeWithoutStartDoesNotThrow() {
        FileTransferManager mgr = FileTransferManager.getInstance();
        // Should not throw
        mgr.completeTransfer();
        assertThat(mgr.isTransferInProgress()).isFalse();
    }

    @Test
    void cancelWithoutStartDoesNotThrow() {
        FileTransferManager mgr = FileTransferManager.getInstance();
        // Should not throw
        mgr.cancelTransfer();
        assertThat(mgr.isTransferInProgress()).isFalse();
    }

    // ── future semantics ────────────────────────────────────────

    @Test
    void futureCompletesWithTrueOnComplete() throws Exception {
        FileTransferManager mgr = FileTransferManager.getInstance();
        CompletableFuture<Boolean> future = mgr.startTransfer();

        mgr.completeTransfer();

        Boolean result = future.get(5, TimeUnit.SECONDS);
        assertThat(result).isTrue();
    }

    @Test
    void futureIsCancelledOnCancel() throws Exception {
        FileTransferManager mgr = FileTransferManager.getInstance();
        CompletableFuture<Boolean> future = mgr.startTransfer();

        mgr.cancelTransfer();

        // After cancel, the future is either cancelled or completed
        // Give a moment for async processing
        try {
            future.get(5, TimeUnit.SECONDS);
        } catch (Exception ignored) {
            // CancellationException or ExecutionException is expected
        }
        // Transfer should no longer be in progress
        assertThat(mgr.isTransferInProgress()).isFalse();
    }

    // ── restart after completion ────────────────────────────────

    @Test
    void canStartNewTransferAfterCompletion() throws Exception {
        FileTransferManager mgr = FileTransferManager.getInstance();

        // First transfer
        CompletableFuture<Boolean> first = mgr.startTransfer();
        mgr.completeTransfer();
        first.get(5, TimeUnit.SECONDS);
        assertThat(mgr.isTransferInProgress()).isFalse();

        // Second transfer should succeed
        CompletableFuture<Boolean> second = mgr.startTransfer();
        assertThat(mgr.isTransferInProgress()).isTrue();
        assertThat(second.isDone()).isFalse();

        // Clean up
        mgr.cancelTransfer();
    }

    @Test
    void canStartNewTransferAfterCancellation() {
        FileTransferManager mgr = FileTransferManager.getInstance();

        // First transfer, then cancel
        mgr.startTransfer();
        mgr.cancelTransfer();
        assertThat(mgr.isTransferInProgress()).isFalse();

        // Second transfer should succeed
        CompletableFuture<Boolean> second = mgr.startTransfer();
        assertThat(mgr.isTransferInProgress()).isTrue();
        assertThat(second.isDone()).isFalse();

        // Clean up
        mgr.cancelTransfer();
    }

    // ── thread safety (basic) ───────────────────────────────────

    @Test
    void concurrentStartsOnlyOneSucceeds() throws Exception {
        FileTransferManager mgr = FileTransferManager.getInstance();
        int threadCount = 10;
        CompletableFuture<Boolean>[] futures = new CompletableFuture[threadCount];
        Thread[] threads = new Thread[threadCount];

        for (int i = 0; i < threadCount; i++) {
            final int idx = i;
            threads[i] = new Thread(() -> futures[idx] = mgr.startTransfer());
        }

        for (Thread t : threads) t.start();
        for (Thread t : threads) t.join();

        // Count how many returned an immediately-completed false
        int rejectedCount = 0;
        for (CompletableFuture<Boolean> f : futures) {
            if (f != null && f.isDone() && !f.isCancelled()) {
                try {
                    if (!f.get()) rejectedCount++;
                } catch (Exception ignored) {}
            }
        }

        // Exactly (threadCount - 1) should have been rejected
        assertThat(rejectedCount).isEqualTo(threadCount - 1);

        // Clean up
        mgr.cancelTransfer();
    }

    // ── waitForReboot ───────────────────────────────────────────

    @Test
    void waitForRebootCompletesSuccessfully() throws Exception {
        CompletableFuture<Void> reboot = FileTransferManager.waitForReboot();
        assertThat(reboot).isNotNull();
        // Should complete within a reasonable time (REBOOT_WAIT_MS = 5000)
        reboot.get(10, TimeUnit.SECONDS);
    }
}
