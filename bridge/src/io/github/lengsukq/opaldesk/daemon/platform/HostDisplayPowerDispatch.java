package io.github.lengsukq.opaldesk.daemon.platform;

import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** Selects a single physical route; a rejected command isn't a reason to issue another one. */
final class HostDisplayPowerDispatch {
    enum Route { SURFACE_CONTROL, DISPLAY_MANAGER, ISOLATED_SURFACE_CONTROL }

    static final class Result {
        final Route route;
        final LogicalHostDisplayPower.Outcome logicalOutcome;
        final boolean accepted;

        Result(Route route, LogicalHostDisplayPower.Outcome logicalOutcome, boolean accepted) {
            this.route = route;
            this.logicalOutcome = logicalOutcome;
            this.accepted = accepted;
        }
    }

    private HostDisplayPowerDispatch() {}

    static boolean submit(boolean restore, boolean resetLogical, Supplier<BooleanSupplier> prepareSurface,
            Supplier<LogicalHostDisplayPower.Outcome> logical, BooleanSupplier isolated) {
        return dispatch(restore, resetLogical, prepareSurface, logical, isolated).accepted;
    }

    static Result dispatch(boolean restore, boolean resetLogical, Supplier<BooleanSupplier> prepareSurface,
            Supplier<LogicalHostDisplayPower.Outcome> logical, BooleanSupplier isolated) {
        if (restore && resetLogical) {
            LogicalHostDisplayPower.Outcome outcome = logical.get();
            return new Result(Route.DISPLAY_MANAGER, outcome, outcome == LogicalHostDisplayPower.Outcome.REQUESTED
                    || outcome == LogicalHostDisplayPower.Outcome.ALREADY_ON);
        }
        BooleanSupplier surface = prepareSurface.get();
        if (surface != null) return new Result(Route.SURFACE_CONTROL, null, surface.getAsBoolean());
        if (!restore) {
            LogicalHostDisplayPower.Outcome outcome = logical.get();
            if (outcome != LogicalHostDisplayPower.Outcome.UNAVAILABLE) {
                return new Result(Route.DISPLAY_MANAGER, outcome, outcome == LogicalHostDisplayPower.Outcome.REQUESTED);
            }
            return new Result(Route.ISOLATED_SURFACE_CONTROL, outcome, isolated.getAsBoolean());
        }
        return new Result(Route.ISOLATED_SURFACE_CONTROL, null, isolated.getAsBoolean());
    }
}
