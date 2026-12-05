package io.github.watchlink.xposed;

import android.content.Context;
import androidx.annotation.RequiresApi;
import io.github.watchlink.alarm.probe.ProbeLog;
import io.github.watchlink.validation.ClockActionWire.Command;
import io.github.watchlink.validation.PhoneRingWire;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Wires the shared reminder delivery pipeline ({@link ClockDailyAlarms}) to the HyperOS clock
 * adapter. Kept separate from {@link HyperOsClockBridge} so the adapter stays a pure native
 * contract and the delivery ledger is identical on both ROMs.
 */
@RequiresApi(34)
final class HyperOsDeliveryPipeline implements HyperOsClockBridge.HyperOsDelivery {
    private final Context app;
    private final int ownerUid;
    private final HostSettings settings;
    private final AlarmObserverInstaller installer;
    private final ScheduledThreadPoolExecutor worker = new ScheduledThreadPoolExecutor(1, task -> {
        Thread thread = new Thread(task, "WatchLink-hyperos-clock");
        thread.setDaemon(true);
        return thread;
    });

    private volatile ClockDailyAlarms delivery;
    private volatile HyperOsClockBridge bridge;

    HyperOsDeliveryPipeline(Context app, int ownerUid, HostSettings settings,
                            HyperOsClockSymbols symbols, AlarmObserverInstaller installer) {
        this.app = app;
        this.ownerUid = ownerUid;
        this.settings = settings;
        this.installer = installer;
        worker.setKeepAliveTime(15, TimeUnit.SECONDS);
        worker.allowCoreThreadTimeOut(true);
    }

    void attach(HyperOsClockBridge bridge) { this.bridge = bridge; }

    /**
     * Builds the delivery ledger once the adapter has published its contract. Local clock control
     * is only claimed when the native dismiss path resolved, so a partially resolved Xiaomi build
     * still forwards rings to the watch but refuses to pretend it can stop them.
     */
    void register() {
        HyperOsClockBridge clock = bridge;
        if (clock == null || delivery != null) return;
        boolean localControl = clock.actionsResolved();
        ClockDailyAlarms next = new ClockDailyAlarms(app, ownerUid, settings, localControl,
                clock.symbolSource(), worker, clock);
        delivery = next;
        ProbeLog.info("HYPEROS_CLOCK_DELIVERY_READY local_control=" + localControl);
        // Replays a ring captured between hook installation and this point.
        clock.flushPending();
    }

    /**
     * Always hops to the single worker thread. The bridge calls this from inside the Clock's
     * {@code handleAlarm} on the main thread, and the delivery pipeline performs a provider query
     * to verify the row — doing that inline would block the alarm response. A single-threaded
     * executor also preserves ring-then-terminal ordering.
     */
    @Override public void occurrence(PhoneRingWire.Event event) {
        try {
            worker.execute(() -> {
                ClockDailyAlarms target = delivery;
                if (target != null) target.occurrence(event);
            });
        } catch (RejectedExecutionException rejected) {
            ProbeLog.failure("HYPEROS_CLOCK_QUEUE_FULL", rejected);
        }
    }

    @Override public void actionResult(Command command, String status) {
        ClockDailyAlarms target = delivery;
        if (target != null) target.actionResult(command, status);
    }

    @Override public boolean allows(Command command) {
        ClockDailyAlarms target = delivery;
        return target != null && target.allows(command);
    }

    void close() {
        ClockDailyAlarms target = delivery;
        delivery = null;
        if (target != null) {
            try { target.close(); } catch (RuntimeException ignored) { /* Closing. */ }
        }
    }

    /** Exposed so the installer can surface "an alarm is ringing" during hot-reload decisions. */
    boolean hasActiveRing() {
        ClockDailyAlarms target = delivery;
        return target != null && target.hasActiveRing();
    }
}
