package io.github.lengsukq.opaldesk.input;

/** Window decoration metrics shared by the renderer and virtual-display input geometry. */
public final class WindowCaptionSizing {
    public static final int CLASSIC_MIN_DP = 28, CLASSIC_DEFAULT_DP = 36, CLASSIC_MAX_DP = 52;
    public static final int MINIMAL_MIN_DP = 14, MINIMAL_DEFAULT_DP = 20, MINIMAL_MAX_DP = 32;
    private static final int BASE_DPI = 160;

    private WindowCaptionSizing() {}

    /** Keep the legacy 10% allowance, but allow all supported heights on short, dense desktops.
     * Never grant new chrome requests more than a quarter of a short viewport. */
    public static int maxRequestPx(int canvasHeight, int canvasDpi) {
        int maxConfigured = Math.round(CLASSIC_MAX_DP * (canvasDpi / (float) BASE_DPI));
        return Math.max(canvasHeight / 10, Math.min(canvasHeight / 4, maxConfigured));
    }
}
