package io.github.lengsukq.opaldesk.daemon.stream;

/** Global Android focus on this projected workspace is not loss of the phone page. */
final class PhoneOutputFocusPolicy {
    private PhoneOutputFocusPolicy() {}

    static boolean belongsToOutput(int focused, int id, boolean workspace, int[] windowDisplays) {
        if (focused <= 0 || id <= 0) return false;
        if (focused == id) return true;
        if (workspace) {
            for (int windowDisplay : windowDisplays) if (focused == windowDisplay) return true;
        }
        return false;
    }
}
