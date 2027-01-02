package io.github.lengsukq.opaldesk.daemon.platform;

import android.os.SystemClock;
import android.view.Display;
import io.github.lengsukq.opaldesk.input.DisplayModeOutcome;

final class ExternalPhysicalModeRequest {
    private static final int TYPE_EXTERNAL = 2;
    private static final int POLL_MS = 100;

    // For an unidentified public secondary display, err on the side of verification.
    static boolean needsConfirmation(Display display) {
        if (display.getDisplayId() <= Display.DEFAULT_DISPLAY || (display.getFlags() & Display.FLAG_PRIVATE) != 0) return false;
        try {
            return Integer.valueOf(TYPE_EXTERNAL).equals(Display.class.getMethod("getType").invoke(display));
        } catch (ReflectiveOperationException | RuntimeException unavailable) {
            return true;
        }
    }

    static int apply(AndroidDisplayPowerHelper self, Display display, Display.Mode chosen, float requestedHz, String path, String expected) {
        int id = display.getDisplayId();
        String key = expected != null ? expected : self.modeSession.identity(id);
        PhysicalModeVerifier.Sample target = sample(id, key, chosen);
        PreviousModePreference previous = PreviousModePreference.capture(display, self.overrideJournal.hasPreferredModeOverride(id));
        PhysicalModeVerifier.Result result = PhysicalModeVerifier.apply(target, requestedHz, () -> {
            Display fresh = self.services.displayManager.getDisplay(id);
            if (fresh == null || !fresh.isValid() || !needsConfirmation(fresh)) return null;
            Display.Mode mode = fresh.getMode();
            if (mode == null) return null;
            String identity = self.modeSession.identity(id);
            if (ExternalDisplayModes.isSyntheticOrAnisotropyMode(mode)) {
                return new PhysicalModeVerifier.Sample(id, identity, 0, 0, 0);
            }
            return sample(id, identity, mode);
        }, () -> key != null && key.equals(self.modeSession.identity(id)) && self.applyUserPreferredDisplayMode(display, id, chosen), () -> SystemClock.sleep(POLL_MS));
        previous.reconcile(self, id, chosen, result.state);
        String rollback = "none";
        if (result.state == PhysicalModeVerifier.State.NOT_OBSERVED) {
            Display fresh = self.services.displayManager.getDisplay(id);
            if (fresh != null && fresh.isValid() && key != null && key.equals(self.modeSession.identity(id))) {
                rollback = previous.restoreIfOwned(self, fresh, chosen);
            }
        }
        System.out.println("OPALDESK_EXT_MODE_VERIFY id=" + id + " path=" + path + " requestHz=" + requestedHz + " selected=" + target.modeLabel()
                + " active=" + (result.observed == null ? "unknown" : result.observed.modeLabel()) + " outcome=" + result.state
                + " checks=" + result.checks + " longestMatch=" + result.longestMatch + " rollback=" + rollback);
        switch (result.state) {
            case CONFIRMED: return DisplayModeOutcome.PHYSICAL_CONFIRMED;
            case RATE_UNAVAILABLE:
            case REJECTED: return DisplayModeOutcome.REJECTED;
            default: return DisplayModeOutcome.UNCONFIRMED;
        }
    }

    private static PhysicalModeVerifier.Sample sample(int id, String key, Display.Mode mode) {
        return new PhysicalModeVerifier.Sample(id, key, mode.getPhysicalWidth(), mode.getPhysicalHeight(), mode.getRefreshRate());
    }

    private ExternalPhysicalModeRequest() {}
}
