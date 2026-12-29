package com.novarender.engine;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Headless proof for ChunkTaskScheduler (manual mode = deterministic).
 * Run: java -cp out com.novarender.engine.ChunkTaskSchedulerTest
 * Exits non-zero on the first failed assertion.
 */
public final class ChunkTaskSchedulerTest {

    private static void check(boolean cond, String what) {
        if (!cond) throw new AssertionError("FAIL: " + what);
        System.out.println("PASS: " + what);
    }

    public static void main(String[] args) throws Exception {
        priorityOrder();
        stalePendingDropped();
        staleCompletedDroppedAtApply();
        staleSubmitRejected();
        backpressureCap();
        budgetRespected();
        asyncSmoke();
        failureIsolation();
        System.out.println("\nALL TESTS PASSED");
    }

    /** Visible-near first, then visible-far, then hidden — regardless of submit order. */
    private static void priorityOrder() {
        ChunkTaskScheduler<String> s = new ChunkTaskScheduler<>(new ChunkTaskScheduler.Config(0, 100, 5));
        List<String> buildOrder = new CopyOnWriteArrayList<>();
        List<String> applyOrder = new CopyOnWriteArrayList<>();
        // submit in scrambled order
        s.submit(SectionKey.of(9, 0, 9), 1, SectionPriority.hidden(10), () -> { buildOrder.add("hidden-near"); return "hidden-near"; }, applyOrder::add);
        s.submit(SectionKey.of(8, 0, 8), 1, SectionPriority.visible(5000), () -> { buildOrder.add("visible-far"); return "visible-far"; }, applyOrder::add);
        s.submit(SectionKey.of(1, 0, 1), 1, SectionPriority.visible(10), () -> { buildOrder.add("visible-near"); return "visible-near"; }, applyOrder::add);
        s.submit(SectionKey.of(2, 0, 2), 1, SectionPriority.visible(100), () -> { buildOrder.add("visible-mid"); return "visible-mid"; }, applyOrder::add);

        s.runAllBuilds();
        check(buildOrder.equals(List.of("visible-near", "visible-mid", "visible-far", "hidden-near")),
                "priority build order near+visible first, got " + buildOrder);

        int applied = s.drainApply(1000);
        check(applied == 4 && applyOrder.equals(buildOrder),
                "apply order matches priority, applied=" + applied + " " + applyOrder);
        s.close();
    }

    /** Gen 1 superseded by gen 2 before building: gen 1 must never build/apply. */
    private static void stalePendingDropped() {
        ChunkTaskScheduler<String> s = new ChunkTaskScheduler<>(new ChunkTaskScheduler.Config(0, 100, 5));
        List<String> built = new ArrayList<>();
        List<String> applied = new ArrayList<>();
        var k = SectionKey.of(0, 0, 0);
        s.submit(k, 1, SectionPriority.visible(1), () -> { built.add("gen1"); return "gen1"; }, applied::add);
        s.submit(k, 2, SectionPriority.visible(1), () -> { built.add("gen2"); return "gen2"; }, applied::add);

        s.runAllBuilds();
        s.drainApply(1000);
        check(built.equals(List.of("gen2")), "stale pending build dropped, built=" + built);
        check(applied.equals(List.of("gen2")), "only current generation applied, applied=" + applied);
        check(s.snapshotStats().staleDropped() == 1, "staleDropped counted = " + s.snapshotStats());
        s.close();
    }

    /** Built, then invalidated before apply: dropped at apply time, consumer never called. */
    private static void staleCompletedDroppedAtApply() {
        ChunkTaskScheduler<String> s = new ChunkTaskScheduler<>(new ChunkTaskScheduler.Config(0, 100, 5));
        List<String> applied = new ArrayList<>();
        var k = SectionKey.of(3, 0, 3);
        s.submit(k, 1, SectionPriority.visible(1), () -> "v1", applied::add);
        s.runAllBuilds();
        check(s.readyCount() == 1, "result ready before invalidate");
        s.invalidate(k, 2); // block changed after build, before apply
        int n = s.drainApply(1000);
        check(n == 0 && applied.isEmpty(), "stale completed result dropped at apply, n=" + n + " applied=" + applied);
        check(s.snapshotStats().staleDropped() == 1, "staleDropped counted at apply");
        s.close();
    }

    /** Submitting an older generation than the latest known is rejected outright. */
    private static void staleSubmitRejected() {
        ChunkTaskScheduler<String> s = new ChunkTaskScheduler<>(new ChunkTaskScheduler.Config(0, 100, 5));
        var k = SectionKey.of(4, 0, 4);
        var r1 = s.submit(k, 5, SectionPriority.visible(1), () -> "new", r -> { });
        var r2 = s.submit(k, 3, SectionPriority.visible(1), () -> "old", r -> { });
        check(r1 == ChunkTaskScheduler.SubmitResult.ACCEPTED, "gen5 accepted");
        check(r2 == ChunkTaskScheduler.SubmitResult.REJECTED_STALE, "gen3 rejected stale, got " + r2);
        s.close();
    }

    /** Pending queue is capped; overflow is rejected, not queued. */
    private static void backpressureCap() {
        ChunkTaskScheduler<String> s = new ChunkTaskScheduler<>(new ChunkTaskScheduler.Config(0, 2, 5));
        var a = s.submit(SectionKey.of(0, 0, 0), 1, SectionPriority.visible(1), () -> "a", r -> { });
        var b = s.submit(SectionKey.of(1, 0, 0), 1, SectionPriority.visible(1), () -> "b", r -> { });
        var c = s.submit(SectionKey.of(2, 0, 0), 1, SectionPriority.visible(1), () -> "c", r -> { });
        check(a == ChunkTaskScheduler.SubmitResult.ACCEPTED && b == ChunkTaskScheduler.SubmitResult.ACCEPTED,
                "first two accepted under cap");
        check(c == ChunkTaskScheduler.SubmitResult.REJECTED_BACKPRESSURE, "third rejected by backpressure, got " + c);
        check(s.pendingCount() == 2, "pending capped at 2, got " + s.pendingCount());
        s.runAllBuilds();
        var d = s.submit(SectionKey.of(2, 0, 0), 1, SectionPriority.visible(1), () -> "c", r -> { });
        check(d == ChunkTaskScheduler.SubmitResult.ACCEPTED, "accepted again after drain frees capacity");
        s.close();
    }

    /** drainApply stops near the budget instead of applying everything. */
    private static void budgetRespected() throws Exception {
        ChunkTaskScheduler<String> s = new ChunkTaskScheduler<>(new ChunkTaskScheduler.Config(0, 100, 40));
        AtomicInteger appliedCount = new AtomicInteger();
        for (int i = 0; i < 10; i++) {
            s.submit(SectionKey.of(i, 0, 0), 1, SectionPriority.visible(i),
                    () -> "m" , r -> { try { TimeUnit.MILLISECONDS.sleep(15); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } appliedCount.incrementAndGet(); });
        }
        s.runAllBuilds();
        long start = System.nanoTime();
        int n = s.drainApply(40); // ~2 x 15ms fit in 40ms; third would end at ~45ms
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        check(n == appliedCount.get(), "drainApply return matches consumer calls");
        check(n >= 2 && n <= 3, "budget 40ms applied ~2-3 of 10, got " + n);
        check(elapsedMs < 40 + 15 + 25, "elapsed " + elapsedMs + "ms within budget+1 task+slack");
        check(s.readyCount() == 10 - n, "remainder stays queued for next frame, ready=" + s.readyCount());
        int rest = s.drainApply(5000);
        check(rest == 10 - n, "next frame drains the rest, got " + rest);
        s.close();
    }

    /** Real worker threads: jobs complete off-thread and apply on the caller thread. */
    private static void asyncSmoke() throws Exception {
        ChunkTaskScheduler<Integer> s = new ChunkTaskScheduler<>(
                ChunkTaskScheduler.Config.createDefault(256, 8));
        AtomicInteger appliedCount = new AtomicInteger();
        String caller = Thread.currentThread().getName();
        List<String> applyThreads = new CopyOnWriteArrayList<>();
        int total = 50;
        for (int i = 0; i < total; i++) {
            final int idx = i;
            var r = s.submit(SectionKey.of(i % 10, i / 10, 0), 1, SectionPriority.visible(i * 10.0),
                    () -> idx, v -> { applyThreads.add(Thread.currentThread().getName()); appliedCount.incrementAndGet(); });
            if (r != ChunkTaskScheduler.SubmitResult.ACCEPTED) throw new AssertionError("async submit rejected: " + r);
        }
        long deadline = System.currentTimeMillis() + 5000;
        while (appliedCount.get() < total && System.currentTimeMillis() < deadline) {
            s.drainApply(8);
            if (appliedCount.get() < total) Thread.sleep(2);
        }
        check(appliedCount.get() == total, "async pool built+applied all " + total + ", got " + appliedCount.get()
                + " stats=" + s.snapshotStats());
        check(applyThreads.stream().allMatch(caller::equals), "apply ran only on main/caller thread");
        s.close();
    }

    /** A throwing build is isolated: counted, reported, other results still apply. */
    private static void failureIsolation() {
        ChunkTaskScheduler<String> s = new ChunkTaskScheduler<>(new ChunkTaskScheduler.Config(0, 100, 5));
        List<Throwable> errors = new CopyOnWriteArrayList<>();
        s.setErrorHandler(errors::add);
        List<String> applied = new ArrayList<>();
        s.submit(SectionKey.of(0, 0, 0), 1, SectionPriority.visible(1),
                () -> { throw new IllegalStateException("boom"); }, applied::add);
        s.submit(SectionKey.of(1, 0, 0), 1, SectionPriority.visible(2), () -> "ok", applied::add);
        s.runAllBuilds();
        int n = s.drainApply(1000);
        check(n == 1 && applied.equals(List.of("ok")), "good result still applies after failure, applied=" + applied);
        check(errors.size() == 1 && s.snapshotStats().failed() == 1, "failure counted + reported, errors=" + errors);
        s.close();
    }
}
