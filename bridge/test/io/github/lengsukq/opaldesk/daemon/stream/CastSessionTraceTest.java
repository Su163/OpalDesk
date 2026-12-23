package io.github.lengsukq.opaldesk.daemon.stream;

import io.github.lengsukq.opaldesk.daemon.sink.DisplaySink;
import io.github.lengsukq.opaldesk.daemon.util.DaemonLogBuffer;
import io.github.lengsukq.opaldesk.daemon.compositor.DesktopHandoff;
import io.github.lengsukq.opaldesk.daemon.compositor.DesktopOwnership;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static io.github.lengsukq.opaldesk.daemon.stream.CastSessionTrace.Milestone.*;
import static io.github.lengsukq.opaldesk.daemon.stream.OpalCastProtocol.*;
import static org.junit.Assert.*;

public class CastSessionTraceTest {
    private static final int SID = 41;
    private static final String PRIVATE = "private-fixture-not-for-any-log";
    private final RemoteStreamServer server = new RemoteStreamServer(null, null, null, "fixture");
    private final HelloMsg hello = new HelloMsg(PROTOCOL_VERSION, PRIVATE, PRIVATE, "h264",
            1920, 1080, 240, 60, 12000, DISPLAY_MODE_DEX, false, "", "");
    private final AuthResultMsg success = new AuthResultMsg(true, PRIVATE, PRIVATE, PRIVATE, PRIVATE);

    private ClientSession session(OpalCastFrameTransport frames, Closeable transport) {
        return ClientSession.fromHello(SID, DisplaySink.SINK_REMOTE_WIFI, false, true, hello,
                PRIVATE, PRIVATE, transport, frames, null);
    }

    private String captureEnd(ClientSession current, OpalCastFrameTransport frames) {
        PrintStream saved = System.out;
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        DaemonLogBuffer.clear();
        try (PrintStream tee = DaemonLogBuffer.createTeePrintStream(new PrintStream(raw), false)) {
            System.setOut(tee);
            server.runAuthenticatedSession(current, hello, frames, admission ->
                    RemoteAuthHandshakeHandler.writeSuccessfulAuthResult(current, frames, success));
        } finally {
            System.setOut(saved);
        }
        assertFalse(raw.toString().contains(PRIVATE));
        String report = DaemonLogBuffer.snapshotTail(300);
        String marker = DaemonLogBuffer.CAST_END_MARKER;
        assertTrue(report, report.contains(marker));
        assertEquals(report, report.indexOf(marker), report.lastIndexOf(marker));
        return report;
    }

    @Test public void delayedDesktopCleanupIsInTheActualHostReport() {
        DesktopOwnership gate = new DesktopOwnership();
        gate.reserveRemote(SID - 1); gate.finishRemoteSetup(SID - 1); gate.reserveRemote(SID);
        gate.observeTransport(SID - 1, DesktopHandoff.Transport.CLOSED);
        gate.observeCleanup(SID - 1, DesktopHandoff.Cleanup.RESOURCES);
        InputStream input = new InputStream() {
            @Override public int read() {
                server.disconnectHandoff(SID, gate.awaitDesktopHandoff(SID, 0));
                return -1;
            }
        };
        OpalCastFrameTransport frames = OpalCastFrameTransport.raw(input, new ByteArrayOutputStream());
        ClientSession current = session(frames, () -> {});
        String report = captureEnd(current, frames);
        assertTrue(report, report.contains("firstEncodedFrame=false reason=desktop_handoff_timeout handoffWaitMs="));
        assertTrue(report, report.contains("blockingSid=40 blockingTransport=closed"));
        assertTrue(report, report.contains("blockingCleanup=resources"));
        assertEquals("desktop_handoff_timeout", current.trace.closeReason());
    }

    @Test public void supersededDoesNotClaimEightSecondTimeoutAndEarlierCloseStillWins() {
        DesktopOwnership gate = new DesktopOwnership();
        gate.reserveRemote(SID); gate.reserveRemote(SID + 1);
        DesktopHandoff result = gate.awaitDesktopHandoff(SID, 8000);
        CastSessionTrace trace = new CastSessionTrace(SID, DisplaySink.SINK_REMOTE_WIFI, "desktop");
        assertTrue(trace.claimHandoffClose(result).contains("reason=desktop_handoff_superseded"));
        assertNull(trace.claimHostClose("peer_closed"));
        CastSessionTrace peerClosedFirst = new CastSessionTrace(SID, DisplaySink.SINK_REMOTE_WIFI, "desktop");
        peerClosedFirst.claimHostClose("peer_closed");
        assertNull(peerClosedFirst.claimHandoffClose(result));
        assertEquals("peer_closed", peerClosedFirst.closeReason());
    }

    @Test public void successfulAuthTimestampMatchesWireAndFirstEncodedFrameDoesNotImplyDesktopReady() throws Exception {
        ByteArrayOutputStream wire = new ByteArrayOutputStream();
        InputStream input = new InputStream() {
            @Override public int read() {
                server.markCastMilestone(SID, ENCODER_STARTED);
                server.markCastMilestone(SID, FIRST_ENCODED_FRAME);
                server.markCastMilestone(SID, DISPLAY_ATTACHED);
                return -1;
            }
        };
        OpalCastFrameTransport frames = OpalCastFrameTransport.raw(input, wire);
        ClientSession current = session(frames, () -> {});
        String report = captureEnd(current, frames);
        Frame auth = OpalCastFrameTransport.raw(new ByteArrayInputStream(wire.toByteArray()), null).readFrame();
        assertEquals(TYPE_AUTH_RESULT, auth.type);
        assertArrayEquals(encodeAuthResult(success), auth.payload);
        assertTrue(report, report.contains("OPALDESK_CAST_AUTH_SENT sid=41 authFrameUs=" + auth.timestampUs));
        assertTrue(report, report.contains("sid=41 role=desktop sink=3 authFrameUs=" + auth.timestampUs
                + " encoderStarted=true displayAttached=true desktopReady=false firstEncodedFrame=true reason=peer_closed"));
        assertEquals("peer_closed", current.trace.closeReason());
    }

    @Test public void readTimeoutRetainsNoRemotePeerExceptionOrUserData() {
        InputStream input = new InputStream() {
            @Override public int read() throws IOException { throw new SocketTimeoutException(PRIVATE); }
        };
        OpalCastFrameTransport frames = OpalCastFrameTransport.raw(input, new ByteArrayOutputStream());
        String report = captureEnd(session(frames, () -> {}), frames);
        assertTrue(report, report.contains("encoderStarted=false displayAttached=false desktopReady=false "
                + "firstEncodedFrame=false reason=read_timeout"));
    }

    @Test public void writtenButUnflushedAuthResultIsNotReportedAsSuccessfullySent() {
        ByteArrayOutputStream failedFlush = new ByteArrayOutputStream() {
            @Override public void flush() throws IOException { throw new SocketException(PRIVATE); }
        };
        OpalCastFrameTransport frames = OpalCastFrameTransport.raw(new ByteArrayInputStream(new byte[0]), failedFlush);
        String report = captureEnd(session(frames, () -> {}), frames);
        assertTrue(report, report.contains("authFrameUs=-1"));
        assertTrue(report, report.contains("reason=auth_reply_socket_error"));
        assertFalse(report.contains("OPALDESK_CAST_AUTH_SENT"));
    }

    @Test public void senderFailureWinsBeforeReadErrorAndFinallyCleanup() {
        CountDownLatch closed = new CountDownLatch(1);
        final ClientSession[] current = new ClientSession[1];
        OpalCastFrameTransport frames = new OpalCastFrameTransport() {
            @Override public Frame readFrame() throws IOException {
                server.markCastMilestone(SID, DESKTOP_READY);
                current[0].enqueue(TYPE_PONG, 0, 0, EMPTY_BYTES);
                try {
                    if (!closed.await(3, TimeUnit.SECONDS)) throw new IOException("sender did not finish");
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IOException(interrupted);
                }
                throw new SocketTimeoutException(PRIVATE);
            }
            @Override public void writeFrame(int type, int flags, long ts, byte[] bytes, int off, int len) throws IOException {
                if (type != TYPE_AUTH_RESULT) throw new SocketException(PRIVATE);
            }
            @Override public void flush() {}
        };
        current[0] = session(frames, closed::countDown);
        String report = captureEnd(current[0], frames);
        assertTrue(report, report.contains("desktopReady=true firstEncodedFrame=false reason=send_socket_error"));
        assertEquals("send_socket_error", current[0].trace.closeReason());
    }

    @Test public void explicitStopWinsOverReaderAndOnlyKnownHostLabelsReachTheReport() {
        for (String reason : new String[]{"desktop_launch_failed", PRIVATE}) {
            InputStream input = new InputStream() {
                @Override public int read() throws IOException {
                    server.disconnectSession(SID, reason);
                    throw new SocketException(PRIVATE);
                }
            };
            OpalCastFrameTransport frames = OpalCastFrameTransport.raw(input, new ByteArrayOutputStream());
            ClientSession current = session(frames, () -> {});
            String report = captureEnd(current, frames);
            String expected = PRIVATE.equals(reason) ? "host_close_other" : reason;
            assertTrue(report, report.contains("reason=" + expected));
            assertEquals(expected, current.trace.closeReason());
            assertFalse(report.contains("read_socket_error"));
        }
    }
}
