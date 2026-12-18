package io.github.lengsukq.opaldesk.daemon.stream;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class ClipboardSyncServiceTest {

    @Test public void imageDimensionsAreBoundedBeforeDecode() {
        byte[] png = new byte[33];
        System.arraycopy(OpalCastProtocol.PNG_MAGIC, 0, png, 0, 8);
        java.nio.ByteBuffer h = java.nio.ByteBuffer.wrap(png);
        h.putInt(8, 13); h.putInt(12, 0x49484452);
        h.putInt(16, 1920); h.putInt(20, 1080);
        assertTrue(ClipboardSyncService.boundedPng(png));
        h.putInt(16, Integer.MAX_VALUE);
        org.junit.Assert.assertFalse(ClipboardSyncService.boundedPng(png));
    }

    @Test
    public void sharedBaselineSuppressesRemoteEchoAndChecksOwnerBeforeDelivery() {
        final ClipboardSyncService.ClipboardSnapshot[] snapshot = {
                new ClipboardSyncService.ClipboardSnapshot(null, "initial", null, false, 1L)};
        final long[] version = {1};
        ClipboardSyncService.ClipboardBackend backend = new ClipboardSyncService.ClipboardBackend() {
            public ClipboardSyncService.ClipboardSnapshot capturePrimaryClip() { return snapshot[0]; }
            public boolean setPlainText(String label, String text) {
                snapshot[0] = new ClipboardSyncService.ClipboardSnapshot(null, text, null,
                        ClipboardSyncService.TEMP_PASTE_LABEL.equals(label), ++version[0]);
                return true;
            }
            public void restorePrimaryClip(ClipboardSyncService.ClipboardSnapshot value) { snapshot[0] = value; }
            public void sleepMs(long millis) {}
        };
        List<String> received = new ArrayList<>();
        ClipboardSyncService.ClipboardHost host = new ClipboardSyncService.ClipboardHost() {
            public void sendClipboardPush(long seq, String text) { received.add(text); }
            public void sendClipboardImagePush(long seq, byte[] pngData) { throw new AssertionError(); }
        };
        ClipboardSyncService service = new ClipboardSyncService(null, backend);
        Object delivery = new Object();
        service.primeClipboard();
        service.writeText("remote");
        org.junit.Assert.assertFalse(service.pollAndroidClipboardOnce(host, () -> true, delivery));
        backend.setPlainText("UserCopy", "remote");
        org.junit.Assert.assertFalse(service.pollAndroidClipboardOnce(host, () -> false, delivery));
        assertTrue(service.pollAndroidClipboardOnce(host, () -> true, delivery));
        assertEquals(java.util.Collections.singletonList("remote"), received);
    }

    @Test
    public void explicitSnapshotDoesNotLeakTemporaryPasteOrOversizedText() {
        List<String> received = new ArrayList<>();
        final ClipboardSyncService.ClipboardSnapshot[] snapshot = {null};
        ClipboardSyncService.ClipboardHost host = new ClipboardSyncService.ClipboardHost() {
            @Override public void sendClipboardPush(long seq, String text) { received.add(text); }
            @Override public void sendClipboardImagePush(long seq, byte[] pngData) { throw new AssertionError(); }
        };
        ClipboardSyncService service = new ClipboardSyncService(null, new ClipboardSyncService.ClipboardBackend() {
            @Override public ClipboardSyncService.ClipboardSnapshot capturePrimaryClip() { return snapshot[0]; }
            @Override public boolean setPlainText(String label, String text) { throw new AssertionError(); }
            @Override public void restorePrimaryClip(ClipboardSyncService.ClipboardSnapshot value) { throw new AssertionError(); }
            @Override public void sleepMs(long millis) { throw new AssertionError(); }
        });
        snapshot[0] = new ClipboardSyncService.ClipboardSnapshot(null, "existing text", null, false);
        service.pushCurrentClipboard(host, () -> true, host);
        snapshot[0] = new ClipboardSyncService.ClipboardSnapshot(null, "temporary", null, true);
        service.pushCurrentClipboard(host, () -> true, host);
        snapshot[0] = new ClipboardSyncService.ClipboardSnapshot(null, "中".repeat(100000), null, false);
        service.pushCurrentClipboard(host, () -> true, host);
        snapshot[0] = null;
        service.pushCurrentClipboard(host, () -> true, host);
        assertEquals(java.util.Arrays.asList("existing text", "", ""), received);
    }

    @Test
    public void pasteFallbackPreservesAndRestoresPriorClipboardSnapshot() {
        List<String> events = new ArrayList<>();
        final String[] currentClipText = new String[]{"user-secret-note"};
        final String[] currentClipLabel = new String[]{"UserCopy"};

        ClipboardSyncService.ClipboardBackend backend = new ClipboardSyncService.ClipboardBackend() {
            @Override
            public ClipboardSyncService.ClipboardSnapshot capturePrimaryClip() {
                boolean isTemp = ClipboardSyncService.TEMP_PASTE_LABEL.equals(currentClipLabel[0]);
                return new ClipboardSyncService.ClipboardSnapshot(
                        currentClipText[0], currentClipText[0], null, isTemp);
            }

            @Override
            public boolean setPlainText(String label, String text) {
                events.add("SET:" + label + "=" + text);
                currentClipLabel[0] = label;
                currentClipText[0] = text;
                return true;
            }

            @Override
            public void restorePrimaryClip(ClipboardSyncService.ClipboardSnapshot snapshot) {
                events.add("RESTORE:" + snapshot.plainText);
                currentClipLabel[0] = "Restored";
                currentClipText[0] = snapshot.plainText;
            }

            @Override
            public void sleepMs(long millis) {
                events.add("SLEEP:" + millis);
            }
        };

        ClipboardSyncService svc = new ClipboardSyncService(null, backend);
        assertEquals(ClipboardSyncService.TextCommitOutcome.PASTE_DISPATCHED,
                svc.pasteText("你好世界", () -> {
                    events.add("PASTE_KEY:" + currentClipText[0]);
                    return ClipboardSyncService.TextCommitOutcome.PASTE_DISPATCHED;
                }, () -> true, svc));

        assertEquals("user-secret-note", currentClipText[0]);
        assertTrue(events.contains("SET:" + ClipboardSyncService.TEMP_PASTE_LABEL + "=你好世界"));
        assertTrue(events.contains("PASTE_KEY:你好世界"));
        assertTrue(events.contains("RESTORE:user-secret-note"));
        assertTrue("Paste key must run BEFORE clipboard restore",
                events.indexOf("PASTE_KEY:你好世界") < events.indexOf("RESTORE:user-secret-note"));
    }

    @Test public void failedOrSilentlyIgnoredWriteCannotPasteOldClipboard() {
        PasteBackend backend = new PasteBackend();
        ClipboardSyncService service = new ClipboardSyncService(null, backend);
        backend.writeAccepted = false;
        assertEquals(ClipboardSyncService.TextCommitOutcome.WRITE_FAILED,
                service.pasteText("你好", ClipboardSyncServiceTest::unexpectedPaste, () -> true, service));
        backend.writeAccepted = true;
        backend.writeVisible = false;
        assertEquals(ClipboardSyncService.TextCommitOutcome.CLIP_NOT_VERIFIED,
                service.pasteText("你好", ClipboardSyncServiceTest::unexpectedPaste, () -> true, service));
        assertEquals("old", backend.clip.plainText);
    }

    @Test public void changedClipboardIsNeitherPastedNorRestored() {
        PasteBackend backend = new PasteBackend();
        ClipboardSyncService service = new ClipboardSyncService(null, backend);
        backend.onSleep = () -> backend.clip = PasteBackend.snapshot("new copy", false);
        assertEquals(ClipboardSyncService.TextCommitOutcome.CLIP_NOT_VERIFIED,
                service.pasteText("你好", ClipboardSyncServiceTest::unexpectedPaste, () -> true, service));
        assertEquals("new copy", backend.clip.plainText);
    }

    @Test public void lostSessionOrTargetPreventsPasteAndRestoresOldClip() {
        PasteBackend backend = new PasteBackend();
        ClipboardSyncService service = new ClipboardSyncService(null, backend);
        java.util.concurrent.atomic.AtomicBoolean authorized = new java.util.concurrent.atomic.AtomicBoolean(true);
        backend.onSleep = () -> authorized.set(false);
        assertEquals(ClipboardSyncService.TextCommitOutcome.SESSION_CHANGED,
                service.pasteText("你好", ClipboardSyncServiceTest::unexpectedPaste, authorized::get, service));
        assertEquals("old", backend.clip.plainText);
        boolean[] sameFocus = {true};
        backend.onSleep = () -> sameFocus[0] = false;
        assertEquals(ClipboardSyncService.TextCommitOutcome.TARGET_CHANGED,
                service.pasteText("你好",
                    () -> sameFocus[0] ? unexpectedPaste() : ClipboardSyncService.TextCommitOutcome.TARGET_CHANGED,
                    () -> true, service));
        assertEquals("old", backend.clip.plainText);
    }

    private static ClipboardSyncService.TextCommitOutcome unexpectedPaste() { throw new AssertionError("No Ctrl+V expected"); }

    private static final class PasteBackend implements ClipboardSyncService.ClipboardBackend {
        private ClipboardSyncService.ClipboardSnapshot clip = snapshot("old", false);
        private boolean writeAccepted = true;
        private boolean writeVisible = true;
        private Runnable onSleep = () -> {};

        private static ClipboardSyncService.ClipboardSnapshot snapshot(String text, boolean temporary) {
            return new ClipboardSyncService.ClipboardSnapshot(null, text, null, temporary);
        }

        @Override public ClipboardSyncService.ClipboardSnapshot capturePrimaryClip() { return clip; }
        @Override public boolean setPlainText(String label, String text) {
            if (writeAccepted && writeVisible) clip = snapshot(text, ClipboardSyncService.TEMP_PASTE_LABEL.equals(label));
            return writeAccepted;
        }
        @Override public void restorePrimaryClip(ClipboardSyncService.ClipboardSnapshot prior) { clip = prior; }
        @Override public void sleepMs(long millis) { onSleep.run(); }
    }

    @Test
    public void wifiPostAuthSoTimeoutIsBoundedForCastAndCatalogSessions() throws Exception {
        OpalCastProtocol.HelloMsg desktopHello = OpalCastProtocol.decodeHello(
                "{\"protocolVersion\":1,\"clientName\":\"Tab\",\"clientId\":\"cid\",\"sessionRole\":\"desktop\"}"
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        OpalCastProtocol.HelloMsg catalogHello = OpalCastProtocol.decodeHello(
                "{\"protocolVersion\":1,\"clientName\":\"Tab\",\"clientId\":\"cid\",\"sessionRole\":\"app_catalog\"}"
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8));

        assertEquals(RemoteAuthHandshakeHandler.WIFI_SESSION_READ_TIMEOUT_MS,
                RemoteAuthHandshakeHandler.resolvePostAuthWifiSoTimeoutMs(desktopHello));
        assertEquals(RemoteAuthHandshakeHandler.WIFI_CATALOG_READ_TIMEOUT_MS,
                RemoteAuthHandshakeHandler.resolvePostAuthWifiSoTimeoutMs(catalogHello));
    }
}
