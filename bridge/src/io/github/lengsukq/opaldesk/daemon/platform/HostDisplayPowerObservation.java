package io.github.lengsukq.opaldesk.daemon.platform;

import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/** Passive, bounded Display 0 diagnostics. Samples never dispatch power or determine off acceptance. */
final class HostDisplayPowerObservation {
    private static final long[] OFF_SAMPLE_MS = {250, 1000, 3000, 8000, 16000, 24000, 40000, 60000};
    private static final long[] ON_SAMPLE_MS = {250};

    interface Cancellation { void cancel(); }
    interface Scheduler { Cancellation schedule(Runnable task, long delayMs); }

    private final Scheduler scheduler;
    private final Consumer<String> log;
    private final LongSupplier clockMs;
    private long generation;
    private Cancellation pending;
    private String last;

    HostDisplayPowerObservation() {
        this(executorScheduler(), line -> System.out.println(line), () -> System.nanoTime() / 1_000_000L);
    }

    HostDisplayPowerObservation(Scheduler scheduler, Consumer<String> log, LongSupplier clockMs) {
        this.scheduler = scheduler;
        this.log = log;
        this.clockMs = clockMs;
    }

    private static Scheduler executorScheduler() {
        ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1, task -> {
            Thread thread = new Thread(task, "OpalHostDisplayState");
            thread.setDaemon(true);
            return thread;
        });
        executor.setRemoveOnCancelPolicy(true);
        return (task, delayMs) -> {
            java.util.concurrent.ScheduledFuture<?> future = executor.schedule(task, delayMs, TimeUnit.MILLISECONDS);
            return () -> future.cancel(false);
        };
    }

    synchronized void cancel() {
        generation++;
        if (pending != null) pending.cancel();
        pending = null;
        last = null;
    }

    synchronized void start(boolean restore, HostDisplayPowerDispatch.Route route, Supplier<String> probe) {
        cancel();
        long token = generation;
        long[] offsets = restore ? ON_SAMPLE_MS : OFF_SAMPLE_MS;
        long start = clockMs.getAsLong();
        schedule(token, restore, route, probe, offsets, 0, start);
    }

    private void schedule(long token, boolean restore, HostDisplayPowerDispatch.Route route,
            Supplier<String> probe, long[] offsets, int index, long start) {
        long delay = Math.max(0L, offsets[index] - (clockMs.getAsLong() - start));
        try {
            pending = scheduler.schedule(() -> sample(token, restore, route, probe, offsets, index, start), delay);
        } catch (RuntimeException unavailable) {
            log.accept("OPALDESK_HOST_DISPLAY_STATE observation_unavailable=true");
            pending = null;
        }
    }

    private void sample(long token, boolean restore, HostDisplayPowerDispatch.Route route,
            Supplier<String> probe, long[] offsets, int index, long start) {
        synchronized (this) { if (token != generation) return; }
        String snapshot;
        try { snapshot = probe.get(); } catch (RuntimeException unavailable) { snapshot = "unavailable"; }
        synchronized (this) {
            if (token != generation) return;
            boolean finalSample = index == offsets.length - 1;
            if (!java.util.Objects.equals(snapshot, last) || finalSample) {
                log.accept("OPALDESK_HOST_DISPLAY_STATE phase=" + (restore ? "after_restore" : "after_off")
                        + " route=" + route + " elapsedMs=" + (clockMs.getAsLong() - start)
                        + " " + snapshot + " final=" + finalSample);
            }
            last = snapshot;
            if (finalSample) pending = null;
            else schedule(token, restore, route, probe, offsets, index + 1, start);
        }
    }
}
