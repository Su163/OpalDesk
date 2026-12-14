package io.github.lengsukq.opaldesk.daemon.platform;

import java.util.List;

/** A hidden Stage display need not have a visible activity. Only trust complete running-task snapshots. */
public enum ParkedTaskState {
    KEEP, ON_HOST, EMPTY;

    static ParkedTaskState inspect(List<?> running, int taskId, int displayId) {
        if (taskId <= 0 || displayId <= 0 || running == null || running.isEmpty()) return KEEP;
        // getTasks is capped. A missing entry in a full page is not evidence of exit.
        boolean complete = running.size() < TaskApiAdapter.DEFAULT_MAX_TASKS;
        for (Object task : running) {
            int id = TaskApiAdapter.extractTaskId(task);
            int display = TaskApiAdapter.readIntField(task, "displayId", -1);
            if (id == taskId && display == 0) return ON_HOST;
            if (id <= 0 || display < 0 || (id == taskId && display != displayId)) complete = false;
        }
        // A replacement/nested activity can outlive the original task on the same VD.
        return complete && !TaskApiAdapter.hasRunningActivitiesOnDisplay(running, taskId, displayId)
                ? EMPTY : KEEP;
    }
}
