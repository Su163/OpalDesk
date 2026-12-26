package io.github.lengsukq.opaldesk.input;

/** Shared geometry for the three window-size shortcuts. Never changes display or app density. */
public final class WindowPresetSizing {
    public static final int PORTRAIT = 0, TABLET = 1, DESKTOP = 2;
    public static final int MIN_EDGE_PX = 260;

    private WindowPresetSizing() {}

    public static int normalize(int preset) {
        return preset >= PORTRAIT && preset <= DESKTOP ? preset : PORTRAIT;
    }

    private static float contentAspect(int preset) {
        switch (preset) {
            case TABLET: return 4f / 3f;
            case DESKTOP: return 16f / 10f;
            default: return 9f / 16f;
        }
    }

    /** Outer width/height, preserving the preset aspect of the content below the actual caption. */
    public static int[] outerSize(int preset, int workW, int workH, int headerPx, float density) {
        boolean portraitCanvas = workH > workW;
        int maxW = Math.max(MIN_EDGE_PX, workW - Math.round((portraitCanvas ? 12 : 36) * density));
        int maxH = Math.max(MIN_EDGE_PX, workH - Math.round((portraitCanvas ? 20 : 28) * density));
        float aspect = contentAspect(preset);
        int targetH = Math.min(maxH, Math.max(MIN_EDGE_PX, Math.round(workH * (portraitCanvas ? .70f : .88f))));
        int widthBudget = preset == DESKTOP && !portraitCanvas
                ? Math.min(maxW, Math.max(MIN_EDGE_PX, Math.round(workW * .78f))) : maxW;
        int targetW = Math.min(widthBudget, Math.max(MIN_EDGE_PX, Math.round((targetH - headerPx) * aspect)));
        targetH = Math.min(maxH, Math.max(MIN_EDGE_PX, Math.round(targetW / aspect) + headerPx));
        return new int[] {alignEven(targetW, workW), alignEven(targetH, workH)};
    }

    /**
     * Prefer the same outer size as a fresh window. On a cramped workspace, relax launch
     * margins before distorting the content. Null means even the minimum frame cannot fit.
     */
    public static int[] manualSize(int preset, int workW, int workH, int headerPx, float density) {
        if (workW < MIN_EDGE_PX || workH < MIN_EDGE_PX || headerPx < 0 || headerPx >= workH) return null;
        int[] size = outerSize(preset, workW, workH, headerPx, density);
        float aspect = contentAspect(preset);
        int contentH = size[1] - headerPx;
        // Both edges are rounded and aligned to even pixels.
        if (contentH > 0 && Math.abs(size[0] - contentH * aspect) <= 1.5f * (1f + aspect)) return size;
        int minH = Math.max(MIN_EDGE_PX - headerPx, (int) Math.ceil(MIN_EDGE_PX / (double) aspect));
        int maxH = Math.min(workH - headerPx, (int) Math.floor(workW / (double) aspect));
        if (minH > maxH) return null;
        int height = Math.max(minH, Math.min(maxH, contentH));
        return new int[] {alignEven(Math.round(height * aspect), workW), alignEven(height + headerPx, workH)};
    }

    private static int alignEven(int size, int available) {
        return Math.max(MIN_EDGE_PX, Math.min(available, size)) & ~1;
    }
}
