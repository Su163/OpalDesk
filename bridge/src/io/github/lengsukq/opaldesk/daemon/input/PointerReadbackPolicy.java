package io.github.lengsukq.opaldesk.daemon.input;

/**
 * Collapses the native associations observed on every EventHub node matching one route key.
 * No pointer qualification is performed here: only what Android actually reports matters.
 */
public final class PointerReadbackPolicy {
    private PointerReadbackPolicy() {}

    public static final class Accumulator {
        private boolean observed;
        private boolean usable = true;
        private Integer owner;

        public void observe(Integer association) {
            if (association == null) {
                usable = false;
                return;
            }
            observed = true;
            if (owner == null) owner = association;
            else if (!owner.equals(association)) usable = false;
        }

        /** {@code null} means unavailable or ambiguous; otherwise includes ADISPLAY_ID_NONE (-1). */
        public Integer result() {
            return usable && observed ? owner : null;
        }
    }
}
