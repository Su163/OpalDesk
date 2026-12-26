package io.github.lengsukq.opaldesk.daemon.platform;

import android.view.Display;
import org.junit.Test;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public class HostDisplayPowerObservationTest {
    private static class ManualScheduler implements HostDisplayPowerObservation.Scheduler {
        private static class Task {
            final Runnable run;
            final long delay;
            boolean cancelled;
            Task(Runnable run, long delay) { this.run = run; this.delay = delay; }
        }
        long now;
        final List<Task> queue = new ArrayList<>();
        @Override public HostDisplayPowerObservation.Cancellation schedule(Runnable run, long delay) {
            Task task = new Task(run, delay);
            queue.add(task);
            return () -> task.cancelled = true;
        }
        void runNext() {
            Task task = queue.remove(0);
            now += task.delay;
            if (!task.cancelled) task.run.run();
        }
        void runAll() { while (!queue.isEmpty()) runNext(); }
    }

    @Test public void reportsOnlyInitialChangesAndFinalSampleWithinOneMinute() {
        ManualScheduler scheduler = new ManualScheduler();
        List<String> logs = new ArrayList<>();
        AtomicInteger reads = new AtomicInteger();
        HostDisplayPowerObservation monitor = new HostDisplayPowerObservation(scheduler, logs::add, () -> scheduler.now);
        monitor.start(false, HostDisplayPowerDispatch.Route.DISPLAY_MANAGER, () ->
                reads.incrementAndGet() <= 4 ? "state=1 committedState=1" : "state=2 committedState=2");
        scheduler.runAll();
        assertEquals(8, reads.get());
        assertEquals(60000L, scheduler.now);
        assertEquals(3, logs.size());
        assertTrue(logs.get(0).contains("state=1 committedState=1"));
        assertTrue(logs.get(1).contains("elapsedMs=16000 state=2 committedState=2"));
        assertTrue(logs.get(2).contains("final=true"));
    }

    @Test public void restorationReplacesOffSamplesAndOnlyReadsOnce() {
        ManualScheduler scheduler = new ManualScheduler();
        List<String> logs = new ArrayList<>();
        AtomicInteger reads = new AtomicInteger();
        HostDisplayPowerObservation monitor = new HostDisplayPowerObservation(scheduler, logs::add, () -> scheduler.now);
        monitor.start(false, HostDisplayPowerDispatch.Route.DISPLAY_MANAGER, () -> { reads.incrementAndGet(); return "off"; });
        scheduler.runNext();
        monitor.start(true, HostDisplayPowerDispatch.Route.DISPLAY_MANAGER, () -> { reads.incrementAndGet(); return "on"; });
        scheduler.runAll();
        assertEquals(2, reads.get());
        assertEquals(2, logs.size());
        assertTrue(logs.get(1).contains("phase=after_restore"));
    }

    @Test public void cancelledOrFailingProbeCannotResumeFormerObservation() {
        ManualScheduler scheduler = new ManualScheduler();
        List<String> logs = new ArrayList<>();
        HostDisplayPowerObservation monitor = new HostDisplayPowerObservation(scheduler, logs::add, () -> scheduler.now);
        monitor.start(false, HostDisplayPowerDispatch.Route.DISPLAY_MANAGER, () -> { monitor.cancel(); throw new SecurityException(); });
        scheduler.runAll();
        assertTrue(logs.isEmpty());
        monitor.start(true, HostDisplayPowerDispatch.Route.DISPLAY_MANAGER, () -> { throw new SecurityException(); });
        scheduler.runAll();
        assertTrue(logs.get(0).contains("unavailable"));
    }

    @Test public void passiveReadUsesOnlyVerifiedInternalDefaultDisplay() {
        HostPhysicalScreenOffTest.FakeDisplayManager manager = new HostPhysicalScreenOffTest.FakeDisplayManager();
        manager.info.state = Display.STATE_ON;
        manager.info.committedState = Display.STATE_OFF;
        assertEquals("state=" + Display.STATE_ON + " committedState=" + Display.STATE_OFF,
                LogicalHostDisplayPower.observe(manager));
        assertEquals(0, manager.requests);
        manager.info.type = ConnectedDisplayEnablerPolicy.TYPE_EXTERNAL;
        assertEquals("unavailable", LogicalHostDisplayPower.observe(manager));
        assertEquals(0, manager.requests);
    }
}
