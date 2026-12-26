package io.github.lengsukq.opaldesk.daemon.platform;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;
import org.junit.Test;
import static org.junit.Assert.*;

public class TaskOnDisplaySelectorTest {
    private static final String APP = "test.app";
    private static final int VD = 31, USER = 0;
    private static final Function<Object, String> ROOT = task -> task instanceof Task ? ((Task) task).root : APP;
    private static class Task {
        final int taskId, displayId, userId, topActivityType;
        final String root, foregroundPackage;
        final boolean isVisible, isRunning;
        final int numActivities;
        final Object topActivity = new Object();

        Task(int taskId, int displayId, int userId, String root, String foregroundPackage,
                int type, boolean visible, boolean running, int count) {
            this.taskId = taskId; this.displayId = displayId; this.userId = userId;
            this.root = root; this.foregroundPackage = foregroundPackage;
            this.topActivityType = type; this.isVisible = visible;
            this.isRunning = running; this.numActivities = count;
        }
    }

    private static Task app(int id, int display, int user, boolean visible) {
        return new Task(id, display, user, APP, APP, 1, visible, true, 1);
    }
    private static Task home() {
        return new Task(175, VD, USER, "oem.launcher", "oem.launcher", 2, true, true, 1);
    }
    private static Task other() {
        return new Task(180, VD, USER, "another.package", "another.package", 1, true, true, 1);
    }
    private static int find(List<?> tasks, boolean visible) {
        return TaskOnDisplaySelector.find(tasks, VD, APP, USER, visible, ROOT);
    }

    @Test public void secondaryHomeIsNotTheRequestedApplication() {
        List<Task> tasks = Collections.singletonList(home());
        assertEquals(-1, find(tasks, false));
        assertEquals(-1, find(tasks, true));
        assertEquals(-1, TaskOnDisplaySelector.findLifecycleVisible(tasks, VD, APP, USER, 177, ROOT));
    }

    @Test public void explicitAnyPackageKeepsGenericTopSemantics() {
        assertEquals(175, TaskOnDisplaySelector.find(Collections.singletonList(home()), VD, null, USER,
                false, ROOT));
    }

    @Test public void confirmedTargetWinsOnlyOnRequestedDisplayAndProfile() {
        List<Task> tasks = Arrays.asList(home(), app(1, 0, USER, true), app(2, VD, 10, true),
                app(3, VD + 1, USER, true), app(177, VD, USER, true), app(4, VD, USER, true));
        assertEquals(177, find(tasks, false));
        assertEquals(177, find(tasks, true));
        assertEquals(2, TaskOnDisplaySelector.find(tasks, VD, APP, 10, true, ROOT));
    }

    @Test public void asynchronousLaunchCannotClaimAnotherDisplaysTaskOrHome() {
        assertEquals(-1, find(Arrays.asList(home(), app(100, 0, USER, true)), false));
        assertEquals(177, find(Arrays.asList(home(), app(100, 0, USER, true), app(177, VD, USER, true)), false));
    }

    @Test public void nestedCrossPackageActivityRetainsOriginalRootIdentity() {
        Task nestedActivityInSameTask = new Task(177, VD, USER, APP, "system.file.picker",
                1, true, true, 2);
        assertEquals(177, find(Arrays.asList(home(), nestedActivityInSameTask), true));
    }

    @Test public void separateNestedTaskKeepsLiveRootForLifecycleOnly() {
        List<Task> tasks = Arrays.asList(other(), app(177, VD, USER, false));
        assertEquals(177, find(tasks, false));
        assertEquals(-1, find(tasks, true));
        assertEquals(177, TaskOnDisplaySelector.findLifecycleVisible(tasks, VD, APP, USER, 177, ROOT));
        assertEquals(-1, TaskOnDisplaySelector.findLifecycleVisible(tasks, VD, APP, USER, 123, ROOT));
        assertEquals(-1, TaskOnDisplaySelector.findLifecycleVisible(Arrays.asList(home(), app(177, VD, USER, false)),
                VD, APP, USER, 177, ROOT));
        assertEquals(-1, TaskOnDisplaySelector.findLifecycleVisible(Arrays.asList(other(), app(177, 0, USER, false)),
                VD, APP, USER, 177, ROOT));
    }

    @Test public void unrelatedVisibleTaskDoesNotSustainDeadOrOtherProfileRoot() {
        Task finished = new Task(177, VD, USER, APP, APP, 1, false, false, 0);
        assertEquals(-1, TaskOnDisplaySelector.findLifecycleVisible(Arrays.asList(other(), finished), VD, APP, USER, 177, ROOT));
        assertEquals(-1, TaskOnDisplaySelector.findLifecycleVisible(Arrays.asList(other(), app(177, VD, 10, false)),
                VD, APP, USER, 177, ROOT));
    }

    @Test public void standaloneWaitCanDistinguishWrongDisplayFromUnavailableObservation() {
        assertEquals(0, TaskOnDisplaySelector.inspectRunningAppDisplay(Arrays.asList(home(), app(2, 0, USER, true)),
                APP, USER, VD, ROOT));
        assertEquals(VD, TaskOnDisplaySelector.inspectRunningAppDisplay(Arrays.asList(home(), app(2, 0, USER, true),
                app(177, VD, USER, true)), APP, USER, VD, ROOT));
        assertEquals(-1, TaskOnDisplaySelector.inspectRunningAppDisplay(Arrays.asList(home(), app(3, 0, 10, true)),
                APP, USER, VD, ROOT));
        assertEquals(-1, TaskOnDisplaySelector.inspectRunningAppDisplay(Arrays.asList(app(2, 0, USER, true),
                app(4, 12, USER, true)), APP, USER, VD, ROOT));
    }

    @Test public void cleanupProtectsSecondaryHomeAndWrongDisplay() {
        assertFalse(TaskOnDisplaySelector.canRemoveTask(Arrays.asList(home(), app(2, 0, USER, true)), 175, VD));
        assertFalse(TaskOnDisplaySelector.canRemoveTask(Arrays.asList(home(), app(2, 0, USER, true)), 2, VD));
        assertTrue(TaskOnDisplaySelector.canRemoveTask(Arrays.asList(home(), app(177, VD, USER, true)), 177, VD));
        assertFalse(TaskOnDisplaySelector.canRemoveTask(null, 177, VD));
    }

    private static final class MissingUser {
        final int taskId = 199, displayId = VD, numActivities = 1;
        final boolean isVisible = true, isRunning = true;
        final Object topActivity = new Object();
    }
    @Test public void missingUserCannotBeAssumedToBePrimary() {
        List<?> tasks = Collections.singletonList(new MissingUser());
        assertEquals(-1, find(tasks, false));
        assertEquals(-1, find(tasks, true));
        assertEquals(199, TaskOnDisplaySelector.find(tasks, VD, null, -1, true, ROOT));
        assertEquals(-1, TaskOnDisplaySelector.inspectRunningAppDisplay(tasks, APP, USER, VD, ROOT));
    }

    @Test public void unknownOrEmptyObservationDoesNotClaimATask() {
        assertEquals(-1, find(null, true));
        assertEquals(-1, find(Collections.emptyList(), false));
    }
}
