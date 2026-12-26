package io.github.lengsukq.opaldesk.daemon.platform;

import android.content.ComponentName;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import io.github.lengsukq.opaldesk.daemon.compositor.CompositorEngine;
import io.github.lengsukq.opaldesk.daemon.config.DaemonConfig.PackagePolicy;
import java.util.Map;

/** Launcher resolution and guarded workspace replay. */
final class DisplayAppLaunch {
    private DisplayAppLaunch() {}

    static int launchOrMoveFullscreenApp(AndroidDisplayDriver driver, String pkg, String cls,
            int safeUserId, int displayId, int existingTaskId) {
        AndroidServices services = driver.services;
        TaskApiAdapter taskApi = driver.taskApi;
        Bundle launchOpts = TaskApiAdapter.makeFullscreenLaunchOptions(displayId).toBundle();

        // Fast path: task is already alive on this VirtualDisplay (e.g. waking from minimize).
        // NEVER call startActivityFromRecents() here: on ColorOS / OEM ROMs it invokes
        // moveTaskToFront on Display 0 and hijacks the host phone screen over DesktopActivity!
        int existingOnTarget = taskApi.findTopTaskIdOnDisplay(displayId, pkg, safeUserId);
        if (existingOnTarget > 0) {
            if (taskApi.findTopVisibleTaskIdOnDisplay(displayId, pkg, safeUserId) == existingOnTarget) {
                services.focusDisplay(displayId);
                System.out.println("OPALDESK_LAUNCH_FOCUS_OK pkg=" + pkg + " user=" + safeUserId
                        + " displayId=" + displayId + " tid=" + existingOnTarget);
                System.out.println("OPALDESK_DISPLAY_DIAG stage=launch_route route=focus_existing"
                        + " display=" + displayId + " currentTid=" + existingOnTarget);
                driver.reconcileTaskLocalInset(displayId, existingOnTarget);
                return existingOnTarget;
            }
        }

        ResolvedLaunchIntent resolvedLaunch = resolveLaunchIntentInfo(services, pkg, cls, safeUserId);
        if (resolvedLaunch == null) {
            System.err.println("OPALDESK_LAUNCH_NO_INTENT pkg=" + pkg + " user=" + safeUserId
                    + " cls=" + cls + " displayId=" + displayId);
            return existingOnTarget > 0 ? existingOnTarget : CompositorEngine.LAUNCH_REJECTED;
        }
        Intent launchIntent = resolvedLaunch.intent;

        // When launching an explicit non-launcher sub-activity (e.g. Wi-Fi / Bluetooth settings),
        // avoid pulling an unrelated background task for the same package (which often has a
        // different taskAffinity, e.g. com.android.settings.root) onto this VirtualDisplay.
        if (existingTaskId > 0 && !taskApi.matchesTaskIdentity(existingTaskId, pkg, safeUserId)) {
            System.out.println("OPALDESK_DISPLAY_DIAG stage=launch_stale_task display=" + displayId
                    + " taskId=" + existingTaskId);
            existingTaskId = -1;
        }
        TaskApiAdapter.TaskCandidate candidate = (existingTaskId > 0 || resolvedLaunch.isExplicitSubActivity)
                ? null
                : taskApi.findTaskCandidateForPackage(pkg, safeUserId);
        int candidateTid = (existingTaskId > 0)
                ? existingTaskId
                : (candidate != null ? candidate.taskId : -1);
        int candidateDisplayId = (candidate != null) ? candidate.displayId : -1;
        taskApi.logTaskBeforeLaunch(candidateTid, pkg, safeUserId);
        String preCleanReason = (candidate != null) ? candidate.cleanLaunchReason : null;
        boolean cleanedBeforeLaunch = false;
        String launchRoute = "start";
        boolean reparentSubmitted = false;
        if (TaskLaunchPolicy.shouldCleanLaunchBeforeReparent(
                existingTaskId,
                resolvedLaunch.isExplicitSubActivity,
                candidateTid,
                existingOnTarget,
                candidateDisplayId,
                preCleanReason)
                && taskApi.matchesTaskIdentity(candidateTid, pkg, safeUserId)
                && driver.inspectTaskDisplayId(candidateTid) == 0) {
            // Tasks running in ActivityEmbedding or letterbox/size-compat mode on Display 0 can
            // retain Display-0 input-region / letterbox detector state if reparented directly onto
            // a VirtualDisplay, causing single taps outside the stale Display-0 strip to be
            // rewritten to ACTION_CANCEL. Remove the stale Display-0 task and cold-launch cleanly.
            System.out.println("OPALDESK_LAUNCH_CLEAN_EMBEDDED_TASK pkg=" + pkg + " user=" + safeUserId
                    + " oldTid=" + candidateTid + " srcDisplay=" + candidateDisplayId
                    + " dstDisplay=" + displayId + " reason=" + preCleanReason);
            taskApi.removeTask(candidateTid);
            SystemClock.sleep(80L);
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK);
            cleanedBeforeLaunch = true;
            launchRoute = "clean_before_reparent";
        } else if (candidateTid > 0 && candidateTid != existingOnTarget
                && taskApi.matchesTaskIdentity(candidateTid, pkg, safeUserId)) {
            launchRoute = "reparent_attempt";
            reparentSubmitted = taskApi.moveRootTaskToDisplay(candidateTid, displayId);
        }

        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
        if (!driver.startActivityWithAmFallback(launchIntent, launchOpts, displayId, cleanedBeforeLaunch, safeUserId)) {
            System.err.println("OPALDESK_LAUNCH_START_FAIL pkg=" + pkg + " user=" + safeUserId
                    + " displayId=" + displayId);
            int landed = taskApi.findTopTaskIdOnDisplay(displayId, pkg, safeUserId);
            return landed > 0 ? landed : CompositorEngine.LAUNCH_REJECTED;
        }
        services.focusDisplayTaskOnly(displayId);
        SystemClock.sleep(60L);
        int topTid = taskApi.findTopTaskIdOnDisplay(displayId, pkg, safeUserId);
        // A submitted move can be asynchronous (or falsely acknowledged by an OEM).
        // Wait for TaskInfo before considering the existing clean-launch fallback; do not
        // infer a missed move from another visible package or an unavailable task query.
        if (topTid <= 0 && candidateTid > 0 && candidateTid != existingOnTarget && !cleanedBeforeLaunch) {
            for (int i = 0; i < 5 && topTid <= 0; i++) {
                SystemClock.sleep(50L);
                topTid = taskApi.findTopTaskIdOnDisplay(displayId, pkg, safeUserId);
            }
        }
        if (topTid <= 0 && candidateTid > 0 && candidateTid != existingOnTarget && !cleanedBeforeLaunch
                && taskApi.matchesTaskIdentity(candidateTid, pkg, safeUserId)
                && driver.inspectTaskDisplayId(candidateTid) == 0) {
            launchRoute = "clean_after_missed_move";
            taskApi.removeTask(candidateTid);
            SystemClock.sleep(80L);
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK);
            driver.startActivityWithAmFallback(launchIntent, launchOpts, displayId, true, safeUserId);
            services.focusDisplayTaskOnly(displayId);
            SystemClock.sleep(80L);
            topTid = taskApi.findTopTaskIdOnDisplay(displayId, pkg, safeUserId);
        } else if (topTid > 0 && !cleanedBeforeLaunch && existingTaskId <= 0 && candidateTid > 0 && candidateDisplayId <= 0) {
            TaskApiAdapter.TaskCandidate landed = taskApi.inspectTaskById(topTid);
            String landedReason = (landed != null) ? landed.cleanLaunchReason : null;
            if (TaskLaunchPolicy.shouldCleanLaunchAfterRecycle(
                    cleanedBeforeLaunch, existingTaskId, candidateTid, candidateDisplayId, topTid, landedReason)) {
                launchRoute = "clean_recycled_task";
                System.out.println("OPALDESK_LAUNCH_CLEAN_RECYCLED_TASK pkg=" + pkg + " user=" + safeUserId
                        + " oldTid=" + topTid + " dstDisplay=" + displayId + " reason=" + landedReason);
                if (driver.inspectTaskDisplayId(topTid) != displayId
                        || !taskApi.matchesTaskIdentity(topTid, pkg, safeUserId)) return -1;
                taskApi.removeTask(topTid);
                SystemClock.sleep(80L);
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK);
                driver.startActivityWithAmFallback(launchIntent, launchOpts, displayId, true, safeUserId);
                services.focusDisplayTaskOnly(displayId);
                SystemClock.sleep(80L);
                topTid = taskApi.findTopTaskIdOnDisplay(displayId, pkg, safeUserId);
            }
        }
        int resolvedTid = topTid; // Successful dispatch may still be awaiting TaskInfo on this display.
        driver.focusConfirmedLaunchTarget(displayId, pkg, safeUserId, topTid);
        System.out.println("OPALDESK_LAUNCH_START_OK pkg=" + pkg + " user=" + safeUserId
                + " displayId=" + displayId + " tid=" + resolvedTid);
        System.out.println("OPALDESK_DISPLAY_DIAG stage=launch_route route=" + launchRoute
                + " display=" + displayId + " candidateTid=" + candidateTid + " candidateDisplay=" + candidateDisplayId
                + " reparentSubmitted=" + reparentSubmitted + " currentTid=" + topTid + " resolvedTid=" + resolvedTid);
        driver.reconcileTaskLocalInset(displayId, resolvedTid);
        return resolvedTid;
    }

    static boolean launchReplayApp(AndroidDisplayDriver driver, String pkg, String cls, int userId, int displayId, boolean independent,
            Map<Integer, Integer> ownedTasks, java.util.function.BooleanSupplier current) {
        AndroidServices services = driver.services;
        TaskApiAdapter taskApi = driver.taskApi;
        if (displayId <= 0 || services.context == null || PackagePolicy.isBlockedWindowPkg(pkg)
                || userId < 0 || !independent && !ownedTasks.isEmpty()) return false;
        ComponentName launcher = services.resolveLaunchComponentForUser(pkg, userId);
        if (launcher == null || !pkg.equals(launcher.getPackageName())
                || !cls.isEmpty() && !cls.equals(launcher.getClassName())) return false;
        Intent intent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg);
        android.content.pm.ActivityInfo matched = null;
        for (android.content.pm.ResolveInfo item : services.queryIntentActivitiesForUser(intent, userId)) {
            android.content.pm.ActivityInfo info = item == null ? null : item.activityInfo;
            if (info != null && pkg.equals(info.packageName) && launcher.getClassName().equals(info.name)) {
                matched = info;
                break;
            }
        }
        if (matched == null || !matched.exported || !matched.enabled || matched.applicationInfo == null
                || !matched.applicationInfo.enabled || matched.applicationInfo.uid < 0 ||
                (matched.applicationInfo.flags & android.content.pm.ApplicationInfo.FLAG_SUSPENDED) != 0) return false;
        android.os.UserHandle profile = android.os.UserHandle.getUserHandleForUid(matched.applicationInfo.uid);
        android.os.UserManager users = services.context.getSystemService(android.os.UserManager.class);
        if (matched.applicationInfo.uid / UserProfileAppPolicy.PER_USER_UID_RANGE != userId || users == null || !users.isUserUnlocked(profile)
                || userId > 0 && users.isQuietModeEnabled(profile)) return false;
        // A launch mode which forces reuse can silently move another task despite MULTIPLE_TASK.
        if (!DisplayResize.canCreateSeparateTask(matched)) return false;
        intent.setPackage(null).setComponent(launcher)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
        Bundle opts = TaskApiAdapter.makeFullscreenLaunchOptions(displayId).toBundle();
        if (!taskApi.replayConflictFree(pkg, userId, ownedTasks) || !current.getAsBoolean()) return false;
        if (!services.startActivityAsShellForUser(intent, opts, userId)) return false;
        int task = driver.findReplayVisibleTask(displayId, pkg, userId, -1);
        if (task > 0) driver.reconcileTaskLocalInset(displayId, task);
        return true;
    }

    static final class ResolvedLaunchIntent {
        final Intent intent;
        final boolean isExplicitSubActivity;

        ResolvedLaunchIntent(Intent intent, boolean isExplicitSubActivity) {
            this.intent = intent;
            this.isExplicitSubActivity = isExplicitSubActivity;
        }
    }

    static ResolvedLaunchIntent resolveLaunchIntentInfo(AndroidServices services, String pkg, String cls, int userId) {
        if (services.context == null || !PackagePolicy.isValidPackageName(pkg)) return null;
        int safeUserId = Math.max(0, userId);
        ComponentName launcherComp = services.resolveLaunchComponentForUser(pkg, safeUserId);
        Intent launcher = (launcherComp != null)
                ? new Intent(Intent.ACTION_MAIN)
                        .addCategory(Intent.CATEGORY_LAUNCHER)
                        .setComponent(launcherComp)
                : services.context.getPackageManager().getLaunchIntentForPackage(pkg);
        if (cls != null && PackagePolicy.isValidClassName(cls)) {
            boolean isMainLauncher = launcherComp != null && cls.equals(launcherComp.getClassName());
            Intent explicit = isMainLauncher
                    ? new Intent(Intent.ACTION_MAIN)
                            .addCategory(Intent.CATEGORY_LAUNCHER)
                            .setComponent(new ComponentName(pkg, cls))
                    : new Intent(Intent.ACTION_MAIN)
                            .setComponent(new ComponentName(pkg, cls));
            if (services.canResolveActivityForUser(explicit, safeUserId)) {
                return new ResolvedLaunchIntent(explicit, !isMainLauncher);
            }
            if (safeUserId > 0) {
                // Allow explicit component launch in secondary profile even if ROM hides queryIntentActivities.
                return new ResolvedLaunchIntent(
                        new Intent(Intent.ACTION_MAIN)
                                .addCategory(Intent.CATEGORY_LAUNCHER)
                                .setComponent(new ComponentName(pkg, cls)),
                        false);
            }
        }
        return (launcher != null) ? new ResolvedLaunchIntent(launcher, false) : null;
    }
}
