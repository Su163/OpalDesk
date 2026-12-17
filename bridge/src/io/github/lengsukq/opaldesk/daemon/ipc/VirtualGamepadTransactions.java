package io.github.lengsukq.opaldesk.daemon.ipc;

import android.os.Parcel;
import android.os.SystemClock;
import io.github.lengsukq.opaldesk.daemon.compositor.CompositorEngine;
import io.github.lengsukq.opaldesk.daemon.compositor.DesktopOwnership;
import io.github.lengsukq.opaldesk.daemon.compositor.WindowSession;
import io.github.lengsukq.opaldesk.daemon.gamepad.VirtualGamepadGateway;
import io.github.lengsukq.opaldesk.daemon.gamepad.VirtualGamepadReport;
import io.github.lengsukq.opaldesk.daemon.gamepad.VirtualGamepadSession;
import io.github.lengsukq.opaldesk.daemon.input.UhidVirtualGamepad;
import io.github.lengsukq.opaldesk.daemon.platform.AndroidServices;
import io.github.lengsukq.opaldesk.daemon.util.SimpleJson;
import io.github.lengsukq.opaldesk.daemon.contract.BridgeBuildConfig;
import io.github.lengsukq.opaldesk.daemon.plugin.InputLabPack;
import java.io.IOException;
import java.util.Objects;

/** Signed Helper + matching current desktop owner are verified before this entry point. */
final class VirtualGamepadTransactions {
    private static final int STATUS = 0, BEGIN = 1, JOIN_LOCAL = 2, REQUESTS = 3, APPROVE = 4, STATE = 5, LEAVE = 6, END = 7;
    private static final int AUTHORITY_TTL_MS = 2000;
    private volatile long authorityDeadline;
    private final CompositorEngine compositor;
    private final VirtualGamepadGateway gamepad = VirtualGamepadGateway.INSTANCE;

    VirtualGamepadTransactions(AndroidServices services, CompositorEngine compositor) {
        this.compositor = compositor;
        gamepad.install(new VirtualGamepadSession(new VirtualGamepadSession.Backend() {
            @Override public VirtualGamepadSession.Device open(VirtualGamepadSession.Target target, int player) throws IOException {
                return UhidVirtualGamepad.open(services.inputManager, services.iInputManager, target, player);
            }
            @Override public boolean targetStillCurrent(VirtualGamepadSession.Target target) {
                return isTargetCurrent(target);
            }
        }, SystemClock::elapsedRealtime), SystemClock::elapsedRealtime);
    }

    boolean dispatch(Parcel data, Parcel reply, long generation) {
        if (reply == null || data.dataAvail() < 12 || data.dataAvail() > 12 + 8 + InputLabPack.MAX_BYTES) return false;
        int op = data.readInt();
        long nonce = data.readLong();
        if (nonce <= 0) { reply.writeInt(0); return true; }
        if (op == BEGIN) {
            reply.writeInt(begin(data, generation, nonce) ? 1 : 0);
            return true;
        }
        if (op == APPROVE && data.dataAvail() == 4) {
            reply.writeInt(gamepad.approve(generation, nonce, data.readInt()));
            return true;
        }
        if (op == STATE && data.dataAvail() == 20) {
            if (data.readInt() != VirtualGamepadReport.SIZE) { reply.writeInt(0); return true; }
            data.setDataPosition(data.dataPosition() - 4);
            byte[] payload = new byte[VirtualGamepadReport.SIZE];
            data.readByteArray(payload);
            boolean accepted = gamepad.localReport(generation, nonce, payload);
            if (accepted) authorityDeadline = SystemClock.elapsedRealtime() + AUTHORITY_TTL_MS;
            reply.writeInt(accepted ? 1 : 0);
            return true;
        }
        if (data.dataAvail() != 0) { reply.writeInt(0); return true; }
        switch (op) {
            case STATUS: reply.writeInt(gamepad.owns(generation, nonce) ? 1 : 0); break;
            case JOIN_LOCAL: reply.writeInt(gamepad.joinLocal(generation, nonce)); break;
            case REQUESTS:
                SimpleJson.ArrayBuilder waiting = new SimpleJson.ArrayBuilder();
                java.util.List<VirtualGamepadGateway.Request> approvedRound = gamepad.requests(generation, nonce);
                if (approvedRound == null) { reply.writeInt(0); break; }
                for (VirtualGamepadGateway.Request req : approvedRound) {
                    waiting.addRaw(new SimpleJson.ObjectBuilder().put("sessionId", req.sessionId).put("name", req.name).build());
                }
                reply.writeInt(1); reply.writeString(waiting.build()); break;
            case LEAVE: reply.writeInt(gamepad.leaveLocal(generation, nonce) ? 1 : 0); break;
            case END: reply.writeInt(gamepad.end(generation, nonce) ? 1 : 0); break;
            default: reply.writeInt(0);
        }
        return true;
    }

    private synchronized boolean begin(Parcel data, long generation, long nonce) {
        if (data.dataAvail() < 8 || gamepad.available()) return false;
        int selected = data.readInt();
        int size = data.readInt();
        if (size <= 0 || size > InputLabPack.MAX_BYTES || data.dataAvail() != ((size + 3) & ~3)) return false;
        data.setDataPosition(data.dataPosition() - 4);
        byte[] bundle = new byte[size];
        data.readByteArray(bundle);
        if ((InputLabPack.verify(bundle, BridgeBuildConfig.OFFICIAL_PLUGIN_PUBLIC_KEY) & InputLabPack.VIRTUAL_GAMEPAD) == 0)
            return false;
        WindowSession window = compositor.getFocusedLiveWindow();
        if (window == null || window.windowId != selected || window.displayId <= 0 || window.taskId <= 0
                || window.vdUniqueId == null || window.vdUniqueId.isEmpty() || !UhidVirtualGamepad.canAttempt()) return false;
        authorityDeadline = SystemClock.elapsedRealtime() + AUTHORITY_TTL_MS;
        return gamepad.begin(new VirtualGamepadSession.Target(selected, window.displayId, window.taskId,
                window.vdUniqueId, generation), nonce);
    }

    private boolean isTargetCurrent(VirtualGamepadSession.Target target) {
        if (SystemClock.elapsedRealtime() >= authorityDeadline
                || !DesktopOwnership.INSTANCE.replayReady(target.desktopGeneration)) return false;
        WindowSession current = compositor.getFocusedLiveWindow();
        return current != null && current.isLive() && !current.isMinimized() && current.windowId == target.wid
                && current.displayId == target.display && current.taskId == target.task
                && current.taskConfirmedDisplayId == current.displayId
                && Objects.equals(current.vdUniqueId, target.displayUniqueId);
    }
}
