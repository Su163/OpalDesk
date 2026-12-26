package io.github.lengsukq.opaldesk.daemon.stream;

import android.view.MotionEvent;
import io.github.lengsukq.opaldesk.daemon.contract.InputContract;

/** Losing the source window's focus is not permission to start new remote input. */
final class ScopedMouseContinuation {
    private ScopedMouseContinuation() {}

    static boolean permits(int action, boolean matchingContact, int heldButtons, int requestedButtons,
            boolean unlocked, boolean workspaceFocused) {
        if (!matchingContact) return false;
        if (action == MotionEvent.ACTION_CANCEL) return true;
        return unlocked && workspaceFocused && heldButtons != 0
                && heldButtons != InputContract.TRACKPAD_TOUCH_SWIPE
                && requestedButtons != InputContract.TRACKPAD_TOUCH_SWIPE
                && (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP);
    }
}
