package io.github.lengsukq.opaldesk.daemon.platform;

import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** Selects a single physical route; a rejected command isn't a reason to issue another one. */
final class HostDisplayPowerDispatch {
    private HostDisplayPowerDispatch() {}

    static boolean submit(boolean restore, boolean resetLogical, Supplier<BooleanSupplier> prepareSurface,
            Supplier<LogicalHostDisplayPower.Outcome> logical, BooleanSupplier isolated) {
        if (restore && resetLogical) {
            LogicalHostDisplayPower.Outcome outcome = logical.get();
            return outcome == LogicalHostDisplayPower.Outcome.REQUESTED
                    || outcome == LogicalHostDisplayPower.Outcome.ALREADY_ON;
        }
        BooleanSupplier surface = prepareSurface.get();
        if (surface != null) return surface.getAsBoolean();
        if (!restore) {
            LogicalHostDisplayPower.Outcome outcome = logical.get();
            if (outcome != LogicalHostDisplayPower.Outcome.UNAVAILABLE) {
                return outcome == LogicalHostDisplayPower.Outcome.REQUESTED;
            }
        }
        return isolated.getAsBoolean();
    }
}
