package io.github.lengsukq.opaldesk.daemon.stream;

import io.github.lengsukq.opaldesk.daemon.compositor.DesktopHandoff;
import io.github.lengsukq.opaldesk.daemon.compositor.DesktopOwnership;
import io.github.lengsukq.opaldesk.daemon.sink.DisplaySink;
import org.junit.Test;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import static org.junit.Assert.*;

public class DesktopDisconnectRecoveryTest {
    @Test public void peerDisconnectWithDelayedTransportCloseThenReconnect() throws Exception {
        final int oldId = 120041, nextId = 120042;
        DesktopOwnership gate = DesktopOwnership.INSTANCE;
        CountDownLatch inClose = new CountDownLatch(1), release = new CountDownLatch(1);
        assertTrue(gate.reserveRemote(oldId));
        gate.finishRemoteSetup(oldId);
        try (ServerSocket listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
             Socket peer = new Socket(listener.getInetAddress(), listener.getLocalPort());
             Socket accepted = listener.accept()) {
            accepted.setSoTimeout(3000);
            OpalCastFrameTransport frames = OpalCastFrameTransport.raw(accepted.getInputStream(), accepted.getOutputStream());
            OpalCastProtocol.HelloMsg hello = new OpalCastProtocol.HelloMsg(OpalCastProtocol.PROTOCOL_VERSION,
                    "peer", "fixture", "h264", 1280, 720, 180, 60, 6000, OpalCastProtocol.DISPLAY_MODE_DEX, false, "", "");
            ClientSession old = ClientSession.fromHello(oldId, DisplaySink.SINK_REMOTE_WIFI, false, true, hello,
                    "peer", "fixture", () -> {
                        inClose.countDown();
                        try {
                            if (!release.await(4, TimeUnit.SECONDS)) throw new IOException("test close timed out");
                        } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException(e); }
                        accepted.close();
                    }, frames, null);
            FutureTask<Boolean> reader = new FutureTask<>(() -> {
                assertNull(frames.readFrame());
                old.close("peer_closed");
                return true;
            });
            Thread thread = new Thread(reader); thread.start();
            try {
                peer.shutdownOutput();
                assertTrue(inClose.await(2, TimeUnit.SECONDS));
                assertTrue(gate.reserveRemote(nextId));
                DesktopHandoff blocked = gate.awaitDesktopHandoff(nextId, 20);
                assertEquals(DesktopHandoff.Outcome.TIMEOUT, blocked.outcome);
                assertEquals(oldId, blocked.blockerId);
                assertTrue(blocked.diagnosticFields().contains("blockingTransport=close_stream"));
                release.countDown(); assertTrue(reader.get(2, TimeUnit.SECONDS));
                assertTrue(gate.awaitDesktopHandoff(nextId, 0).diagnosticFields().contains("blockingTransport=closed"));
                gate.finishRemoteDisconnect(oldId);
                assertEquals(DesktopHandoff.Outcome.READY, gate.awaitDesktopHandoff(nextId, 200).outcome);
            } finally { release.countDown(); thread.join(3000); }
        } finally {
            gate.finishRemoteDisconnect(oldId);
            gate.finishRemoteDisconnect(nextId);
            gate.finishRemoteSetup(nextId);
        }
    }
}
