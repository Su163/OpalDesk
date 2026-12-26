package io.github.lengsukq.opaldesk.daemon.platform;

import java.util.List;
import java.util.function.Function;

/** Separate task identity from display occupancy. A secondary HOME can predate any app launch. */
final class TaskOnDisplaySelector {
    private static final int ACTIVITY_TYPE_STANDARD = 1;
    private TaskOnDisplaySelector() {}

    static int find(List<?> running, int displayId, String pkg, int userId, boolean visibleOnly,
                    Function<Object, String> rootPackage) {
        if (displayId <= 0 || running == null) return -1;
        for (Object task : running) {
            if (!onDisplay(task, displayId, userId)) continue;
            if (visibleOnly && !TaskApiAdapter.isTaskVisibleAndActive(task, false)) continue;
            // A nonempty package is a requirement, not a preference.
            if (pkg != null && !pkg.isEmpty() && !pkg.equals(rootPackage.apply(task))) continue;
            return TaskApiAdapter.extractTaskId(task);
        }
        return -1;
    }

    static int findLifecycleVisible(List<?> running, int displayId, String pkg, int userId,
                                    int ownedTaskId, Function<Object, String> rootPackage) {
        int exactVisible = find(running, displayId, pkg, userId, true, rootPackage);
        if (exactVisible > 0 || pkg == null || pkg.isEmpty() || ownedTaskId <= 0) return exactVisible;
        // Some apps open a foreground activity in a separate task on their private VD.
        // Keep the live root task only when it is still demonstrably on this display;
        // a system launcher, recents, or an unknown activity type cannot serve as proof.
        int root = -1;
        boolean standardForeground = false;
        if (running == null || displayId <= 0) return -1;
        for (Object task : running) {
            if (!onDisplay(task, displayId, userId)) continue;
            if (TaskApiAdapter.extractTaskId(task) == ownedTaskId && pkg.equals(rootPackage.apply(task))
                    && TaskApiAdapter.readBooleanField(task, "isRunning", false)
                    && TaskApiAdapter.readIntField(task, "numActivities", 0) > 0) {
                root = TaskApiAdapter.extractTaskId(task);
            }
            if (TaskApiAdapter.readIntField(task, "topActivityType", -1) == ACTIVITY_TYPE_STANDARD
                    && TaskApiAdapter.isTaskVisibleAndActive(task, false)) standardForeground = true;
        }
        return standardForeground ? root : -1;
    }

    static int inspectRunningAppDisplay(List<?> running, String pkg, int userId, int targetDisplay,
                                        Function<Object, String> rootPackage) {
        if (running == null || pkg == null || pkg.isEmpty()) return -1;
        int observed = -1;
        for (Object task : running) {
            if (task == null || TaskApiAdapter.extractTaskId(task) <= 0
                    || !pkg.equals(rootPackage.apply(task))
                    || TaskApiAdapter.readIntField(task, "userId", -1) != userId
                    || !TaskApiAdapter.readBooleanField(task, "isRunning", false)
                    || TaskApiAdapter.readIntField(task, "numActivities", 0) <= 0) continue;
            int display = TaskApiAdapter.readIntField(task, "displayId", -1);
            if (display == targetDisplay) return targetDisplay;
            if (display < 0 || (observed >= 0 && observed != display)) return -1;
            observed = display;
        }
        return observed;
    }

    static boolean canRemoveTask(List<?> running, int taskId, int displayId) {
        if (running == null || taskId <= 0 || displayId <= 0) return false;
        for (Object task : running) {
            if (TaskApiAdapter.extractTaskId(task) != taskId
                    || TaskApiAdapter.readIntField(task, "displayId", -1) != displayId) continue;
            int type = TaskApiAdapter.readIntField(task, "topActivityType", -1);
            // Android WindowConfiguration: HOME=2, RECENTS=3, ASSISTANT=4.
            return type != 2 && type != 3 && type != 4;
        }
        return false;
    }

    private static boolean onDisplay(Object task, int displayId, int userId) {
        return task != null && TaskApiAdapter.extractTaskId(task) > 0
                && TaskApiAdapter.readIntField(task, "displayId", -1) == displayId
                && (userId < 0 || TaskApiAdapter.readIntField(task, "userId", -1) == userId);
    }
}
