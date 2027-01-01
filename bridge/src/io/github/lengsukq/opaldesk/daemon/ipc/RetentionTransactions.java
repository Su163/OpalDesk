package io.github.lengsukq.opaldesk.daemon.ipc;

import android.os.Parcel;

import io.github.lengsukq.opaldesk.daemon.compositor.WindowSession;

/**
 * Thin Binder adapter for the R2 retention commands. The desktop-render grant has already been
 * checked by {@link BridgeBinderService}; these methods only verify the concrete window binding.
 * All policy decisions live in {@code CompositorEngine}.
 */
final class RetentionTransactions {
    private RetentionTransactions() {}

    static boolean dispatch(BridgeBinderService service, int code, Parcel data, Parcel reply) {
        int windowId = data.readInt();
        long expectedGeneration = data.readLong();
        int command = data.readInt();
        WindowSession window = service.compositor.getWindowSnapshot(windowId);
        boolean ok = window != null && window.surfaceGeneration == expectedGeneration;
        if (ok) {
            switch (command) {
                case BridgeProtocol.RetentionCommand.SET_TEMPORARY:
                    ok = service.compositor.retention.setTemporaryProtection(windowId, true);
                    break;
                case BridgeProtocol.RetentionCommand.CLEAR_TEMPORARY:
                    ok = service.compositor.retention.setTemporaryProtection(windowId, false);
                    break;
                case BridgeProtocol.RetentionCommand.SET_LONG_TERM:
                    ok = service.compositor.retention.setAppLongTermProtection(window.pkg, window.userId, windowId);
                    break;
                case BridgeProtocol.RetentionCommand.CLEAR_LONG_TERM:
                    ok = service.compositor.retention.clearAppLongTermProtection(window.pkg, window.userId);
                    break;
                case BridgeProtocol.RetentionCommand.RELEASE_AFTER_CONSENT:
                    ok = code == BridgeProtocol.TX_RELEASE_LOCKED_WINDOW
                            && service.compositor.retention.releaseUserConfirmedYield(
                                    windowId, service.compositor.retention.getProtectionRevision());
                    break;
                default:
                    ok = false;
            }
        }
        if (reply != null) reply.writeInt(ok ? 1 : 0);
        return true;
    }
}
