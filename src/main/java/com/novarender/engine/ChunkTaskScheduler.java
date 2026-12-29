package com.novarender.engine;

import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Async chunk-section build scheduler for novarender.
 *
 * <p>Threading model (mirrors Sodium's async meshing):
 * <ul>
 *   <li><b>Caller / main thread</b> snapshots section data off the live world,
 *       then {@link #submit} a job that captures that immutable snapshot.
 *       Submission also publishes the section's generation: any older
 *       generation for the same key becomes stale.</li>
 *   <li><b>Worker threads</b> run {@code build} off-thread
 *       (Mesher Mika's meshing). Results that are still current are queued
 *       for apply; stale results are dropped, never applied.</li>
 *   <li><b>Main thread</b> calls {@link #drainApply(long)} once per frame.
 *       It is time-sliced: it stops when the millisecond budget is spent
 *       (always applying at least one ready result so progress is guaranteed)
 *       and invokes the GL upload consumer only on this thread.</li>
 * </ul>
 *
 * <p>Ordering: visible before hidden, near before far, FIFO within a tie.
 * Backpressure: at most {@code maxPending} builds may wait for a worker;
 * submissions beyond that are rejected (counted in {@link Stats}) so the
 * caller can re-offer them next frame at fresh priority instead of
 * growing memory without bound.
 *
 * <p>Pure Java, no Minecraft/GL types: headless-testable with fake jobs.
 * {@code workers == 0} selects manual mode: no threads are started and
 * builds run synchronously via {@link #runNextBuild()} (deterministic tests).
 */
public final class ChunkTaskScheduler<R> implements AutoCloseable {

    /** Off-thread work. Captures an immutable snapshot; must not touch live world state. */
    @FunctionalInterface
    public interface BuildJob<R> {
        R build() throws Exception;
    }

    public enum SubmitResult { ACCEPTED, REJECTED_BACKPRESSURE, REJECTED_STALE, CLOSED }

    /** @param workers       worker threads; 0 = manual mode. &lt;=0 other than 0 means cores-based default in {@link #createDefault()}
     *  @param maxPending    backpressure cap on builds waiting for a worker (&gt;=1)
     *  @param applyBudgetMs default per-frame apply budget used by {@link #drainApply()} */
    public record Config(int workers, int maxPending, long applyBudgetMs) {
        public Config {
            if (workers < 0) throw new IllegalArgumentException("workers < 0");
            if (maxPending < 1) throw new IllegalArgumentException("maxPending < 1");
            if (applyBudgetMs < 0) throw new IllegalArgumentException("applyBudgetMs < 0");
        }

        /** Worker pool sized to cores (leaving the main thread free to render). */
        public static Config createDefault(int maxPending, long applyBudgetMs) {
            int cores = Math.max(1, Runtime.getRuntime().availableProcessors());
            return new Config(Math.max(1, cores - 1), maxPending, applyBudgetMs);
        }
    }

    public record Stats(long submitted, long rejectedBackpressure, long rejectedStale,
                        long staleDropped, long built, long failed, long applied) {}

    private record Pending<R>(SectionKey key, long generation, SectionPriority priority, long seq,
                              BuildJob<R> job, Consumer<? super R> apply) {}

    private record Completed<R>(SectionKey key, long generation, SectionPriority priority, long seq,
                                R result, Consumer<? super R> apply) {}

    private static final Comparator<Pending<?>> PENDING_ORDER = (a, b) -> {
        int c = a.priority().compareTo(b.priority());
        return c != 0 ? c : Long.compare(a.seq(), b.seq());
    };
    private static final Comparator<Completed<?>> COMPLETED_ORDER = (a, b) -> {
        int c = a.priority().compareTo(b.priority());
        return c != 0 ? c : Long.compare(a.seq(), b.seq());
    };

    private final Config config;
    private final PriorityBlockingQueue<Pending<R>> pending;
    private final PriorityQueue<Completed<R>> completed = new PriorityQueue<>(COMPLETED_ORDER);
    private final Object completedLock = new Object();
    /** Latest generation seen per section; anything older is stale. */
    private final ConcurrentHashMap<SectionKey, Long> latestGeneration = new ConcurrentHashMap<>();
    /** Section -> worker thread currently building it (for interrupt-on-invalidate). */
    private final ConcurrentHashMap<SectionKey, Thread> running = new ConcurrentHashMap<>();
    private final AtomicLong seq = new AtomicLong();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final Thread[] workers;

    private final AtomicLong submitted = new AtomicLong();
    private final AtomicLong rejectedBackpressure = new AtomicLong();
    private final AtomicLong rejectedStale = new AtomicLong();
    private final AtomicLong staleDropped = new AtomicLong();
    private final AtomicLong built = new AtomicLong();
    private final AtomicLong failed = new AtomicLong();
    private final AtomicLong applied = new AtomicLong();

    private volatile Consumer<Throwable> errorHandler = t -> { };

    public ChunkTaskScheduler(Config config) {
        this.config = Objects.requireNonNull(config, "config");
        this.pending = new PriorityBlockingQueue<>(Math.max(16, config.maxPending() + 1), PENDING_ORDER);
        if (config.workers() == 0) {
            this.workers = new Thread[0]; // manual mode
        } else {
            this.workers = new Thread[config.workers()];
            for (int i = 0; i < workers.length; i++) {
                Thread t = new Thread(this::workerLoop, "novarender-mesh-" + i);
                t.setDaemon(true);
                workers[i] = t;
                t.start();
            }
        }
    }

    public void setErrorHandler(Consumer<Throwable> handler) {
        this.errorHandler = Objects.requireNonNull(handler, "handler");
    }

    /**
     * Offer a section build. {@code generation} must increase monotonically
     * per section (e.g. a per-section version bumped on every block change /
     * chunk unload). Submitting generation N supersedes any pending or
     * not-yet-applied generation &lt; N for the same key.
     */
    public SubmitResult submit(SectionKey key, long generation, SectionPriority priority,
                               BuildJob<R> job, Consumer<? super R> apply) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(priority, "priority");
        Objects.requireNonNull(job, "job");
        Objects.requireNonNull(apply, "apply");
        if (closed.get()) return SubmitResult.CLOSED;

        // Backpressure first: cheap reject before mutating generation state.
        if (pending.size() >= config.maxPending()) {
            rejectedBackpressure.incrementAndGet();
            return SubmitResult.REJECTED_BACKPRESSURE;
        }
        Long latest = latestGeneration.get(key);
        if (latest != null && generation < latest) {
            rejectedStale.incrementAndGet();
            return SubmitResult.REJECTED_STALE;
        }
        latestGeneration.put(key, generation);
        // Superseded pending builds for this key are skipped lazily by the
        // worker staleness check; interrupt one already running.
        interruptRunning(key);

        pending.offer(new Pending<>(key, generation, priority, seq.getAndIncrement(), job, apply));
        submitted.incrementAndGet();
        return SubmitResult.ACCEPTED;
    }

    /** Invalidate a section (block edit, chunk unload, camera teleport): drop pending + unapplied work, interrupt a running build. */
    public void invalidate(SectionKey key, long newGeneration) {
        Objects.requireNonNull(key, "key");
        latestGeneration.merge(key, newGeneration, Math::max);
        interruptRunning(key);
    }

    /** Invalidate everything (dimension change / disconnect). */
    public void invalidateAll(long newGeneration) {
        latestGeneration.replaceAll((k, v) -> Math.max(v, newGeneration));
        for (Thread t : running.values()) t.interrupt();
    }

    /**
     * Main-thread apply step. Applies ready results in priority order until
     * the budget (ms) is spent; always applies at least one current result
     * if any is ready, and stale results are dropped without consuming budget.
     *
     * @return number of results applied this call
     */
    public int drainApply(long budgetMs) {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Math.max(0, budgetMs));
        int count = 0;
        while (true) {
            Completed<R> next;
            synchronized (completedLock) {
                next = completed.peek();
            }
            if (next == null) break;
            if (isStale(next.key(), next.generation())) {
                synchronized (completedLock) { completed.poll(); }
                staleDropped.incrementAndGet();
                continue; // dropping stale work is ~free; does not eat the budget
            }
            if (count > 0 && System.nanoTime() >= deadline) break;
            synchronized (completedLock) { completed.poll(); }
            try {
                next.apply().accept(next.result());
                applied.incrementAndGet();
                count++;
            } catch (Throwable t) { // a bad upload must not stall the frame loop
                failed.incrementAndGet();
                reportError(t);
            }
            if (System.nanoTime() >= deadline) break;
        }
        return count;
    }

    /** Apply step using the configured default budget. */
    public int drainApply() {
        return drainApply(config.applyBudgetMs());
    }

    // ---- Manual mode (workers == 0): deterministic, synchronous builds ----

    /**
     * Run the single highest-priority pending build on the calling thread.
     * Stale entries are dropped (and counted) until a current one is found.
     *
     * @return true if a build ran (successfully or not)
     */
    public boolean runNextBuild() {
        Pending<R> p;
        while ((p = pending.poll()) != null) {
            if (isStale(p.key(), p.generation())) {
                staleDropped.incrementAndGet();
                continue;
            }
            execute(p);
            return true;
        }
        return false;
    }

    public int runAllBuilds() {
        int n = 0;
        while (runNextBuild()) n++;
        return n;
    }

    // ---- Queries ----

    public int pendingCount() { return pending.size(); }

    public int readyCount() {
        synchronized (completedLock) { return completed.size(); }
    }

    public boolean isClosed() { return closed.get(); }

    public Config config() { return config; }

    public Stats snapshotStats() {
        return new Stats(submitted.get(), rejectedBackpressure.get(), rejectedStale.get(),
                staleDropped.get(), built.get(), failed.get(), applied.get());
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        for (Thread t : workers) t.interrupt();
    }

    // ---- Internals ----

    private void workerLoop() {
        while (!closed.get()) {
            Pending<R> p;
            try {
                p = pending.poll(50, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                if (closed.get()) return;
                continue;
            }
            if (p == null) continue;
            if (isStale(p.key(), p.generation())) {
                staleDropped.incrementAndGet();
                continue;
            }
            execute(p);
        }
    }

    private void execute(Pending<R> p) {
        Thread self = Thread.currentThread();
        running.put(p.key(), self);
        try {
            if (Thread.interrupted()) { /* clear stale interrupt from an invalidated previous job */ }
            R result = p.job().build();
            if (isStale(p.key(), p.generation())) {
                staleDropped.incrementAndGet();
                return;
            }
            synchronized (completedLock) {
                completed.offer(new Completed<>(p.key(), p.generation(), p.priority(), p.seq(), result, p.apply()));
            }
            built.incrementAndGet();
        } catch (Throwable t) {
            if (isStale(p.key(), p.generation())) {
                staleDropped.incrementAndGet();
            } else {
                failed.incrementAndGet();
                reportError(t);
            }
        } finally {
            running.remove(p.key(), self);
        }
    }

    private boolean isStale(SectionKey key, long generation) {
        Long latest = latestGeneration.get(key);
        return latest != null && generation < latest;
    }

    private void interruptRunning(SectionKey key) {
        Thread t = running.get(key);
        if (t != null) t.interrupt();
    }

    private void reportError(Throwable t) {
        try { errorHandler.accept(t); } catch (Throwable ignored) { }
    }

    // Convenience for key bookkeeping by callers that only track SectionKey -> generation.
    public Map<SectionKey, Long> generationSnapshot() {
        return Map.copyOf(latestGeneration);
    }
}
