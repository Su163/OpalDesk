package io.github.lengsukq.opaldesk.daemon.stream;

import android.view.KeyEvent;

import io.github.lengsukq.opaldesk.daemon.compositor.WindowSession;
import io.github.lengsukq.opaldesk.daemon.input.PerDisplayInputRouter;
import io.github.lengsukq.opaldesk.daemon.stream.ClipboardSyncService.TextCommitOutcome;
import io.github.lengsukq.opaldesk.input.DisplayGeometrySnapshot;

import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** Pins fallback paste to the window that was in focus before the clipboard wait. */
final class CastTextPasteTarget {
    private CastTextPasteTarget() {}

    /** A null result means the backend is scoped to a different Android user. */
    static Supplier<TextCommitOutcome> capture(ActiveRemoteSession session, Supplier<WindowSession> focusedWindow,
            BooleanSupplier hostTextFocused, PerDisplayInputRouter inputRouter) {
        var geometry = session.readInputGeometry();
        boolean hostFocused = hostTextFocused.getAsBoolean();
        WindowSession focused = textPasteWindow(session, hostFocused, focusedWindow);
        // The Android clipboard backend currently addresses only the primary profile.
        if ((session.standalone && session.appUserId != 0) || (focused != null && focused.userId != 0)) return null;
        int displayId = focused == null ? -1 : focused.displayId;
        int taskId = focused == null ? -1 : focused.taskId;
        String uniqueId = focused == null ? null : focused.vdUniqueId;
        return () -> {
            if (!session.isInputGeometryCurrent(geometry)
                    || hostFocused != hostTextFocused.getAsBoolean()
                    || focused != textPasteWindow(session, hostFocused, focusedWindow)
                    || (focused != null && (!focused.isLive() || focused.displayId != displayId || focused.taskId != taskId
                        || !Objects.equals(focused.vdUniqueId, uniqueId)))) {
                return TextCommitOutcome.TARGET_CHANGED;
            }
            return dispatchPaste(geometry, focused, inputRouter)
                    ? TextCommitOutcome.PASTE_DISPATCHED
                    : TextCommitOutcome.KEY_REJECTED;
        };
    }

    private static WindowSession textPasteWindow(ActiveRemoteSession session, boolean hostFocused,
            Supplier<WindowSession> focusedWindow) {
        return session.standalone || session.isMirror() || hostFocused ? null : focusedWindow.get();
    }

    private static boolean dispatchPaste(DisplayGeometrySnapshot geometry, WindowSession target, PerDisplayInputRouter inputRouter) {
        int ctrl = KeyEvent.META_CTRL_ON | KeyEvent.META_CTRL_LEFT_ON;
        if (target != null) {
            boolean down = inputRouter.injectWindowKey(target, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_V, ctrl);
            if (down) inputRouter.injectWindowKey(target, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_V, ctrl);
            return down;
        }
        boolean down = inputRouter.injectRawKeyToDisplay(geometry.displayId, geometry.uniqueId, geometry.targetWidth,
                geometry.targetHeight, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_V, ctrl);
        if (down) inputRouter.injectRawKeyToDisplay(geometry.displayId, geometry.uniqueId, geometry.targetWidth,
                geometry.targetHeight, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_V, ctrl);
        return down;
    }

}
