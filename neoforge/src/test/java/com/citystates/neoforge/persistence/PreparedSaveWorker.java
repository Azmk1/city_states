package com.citystates.neoforge.persistence;

import com.citystates.simulation.data.SimulationData;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.nbt.CompoundTag;

/**
 * A harness-only prototype of what a prepared-save worker would have to look like: one encoder, one
 * active generation, one pending generation, and a monotonic rule about what may become authoritative.
 *
 * <p><b>Why this is a prototype and not production code.</b> ADR-0032 asks a narrow question — can the
 * server thread stop encoding the whole document without changing the file format — and answering it
 * needs the memory, queue and fencing behaviour of a background encoder to be <i>measured</i> rather
 * than argued about. This class exists to be measured. Nothing in the running server uses it, it lives
 * in a test source set, and it deliberately does the least a correct worker could do so that the
 * measurements describe the smallest design rather than a favoured one.
 *
 * <p><b>The design it embodies, and why each part is there.</b>
 *
 * <ul>
 *   <li><b>One active request.</b> Encoding is serialised because two concurrent encodes of two
 *       generations would multiply the memory the process holds and could publish out of order. The
 *       ordering is the reason, not throughput.
 *   <li><b>One pending request, newest wins.</b> A generation requested while another is encoding
 *       <i>replaces</i> whatever was pending. There is no queue of every generation the server ever
 *       asked to save: an autosave that falls behind must not retain the history of its own lateness,
 *       and the newest generation is the only one whose durability anybody wants. This is the
 *       coalescing rule the task requires, and {@code pending} being one field rather than a collection
 *       is the whole of it.
 *   <li><b>A monotonic published generation.</b> A completion is only allowed to become authoritative
 *       if its generation is newer than what is already published. An encoder that finishes late must
 *       not overwrite a newer prepared state with an older one — the fence is three lines here, but a
 *       design that lacks it can commit a world that is older than one already on disk.
 *   <li><b>An explicit stop, not a daemon.</b> The worker stops accepting, finishes what it is holding,
 *       and is joined. A background thread that dies with the process is a thread whose work may be
 *       lost without anybody deciding to lose it.
 * </ul>
 *
 * <p><b>What it deliberately does not do.</b> It does not write files, own the format, know about
 * autosave, or touch the simulation. It takes a {@link SimulationData} that the server thread has
 * already frozen and turns it into a {@link CompoundTag}. Whether the tag becomes a file, and when, is
 * the candidate's business, not the worker's.
 */
final class PreparedSaveWorker implements AutoCloseable {

    /** The expensive half: document construction and NBT encoding, called only on the worker thread. */
    interface Encoder {

        CompoundTag encode(SimulationData data);
    }

    /** A whole generation: the immutable document and the generation number it was captured at. */
    record Generation(long number, SimulationData document) {
    }

    /** What was published, and whether a generation had to be encoded on the caller's own thread. */
    record Published(long generation, CompoundTag tag, boolean encodedSynchronously) {
    }

    private final Encoder encoder;
    private final Thread worker;
    private final AtomicLong encodes = new AtomicLong();
    private final AtomicLong coalesced = new AtomicLong();
    private final AtomicLong completed = new AtomicLong();

    private final Object lock = new Object();

    /**
     * The generation the encoder is working on right now.
     *
     * <p>A field rather than a local, and not an accident of style: {@link #retainedGenerations()} has
     * to count what the worker is holding, and a generation parked in a local variable is held just as
     * firmly as one in a field. The first version of this prototype kept it as a local, and the harness
     * that waits for the worker to be busy could not see it — which is exactly the kind of accounting
     * error a queue bound is supposed to prevent.
     */
    private Generation encoding;

    /** The newest request that has not started encoding; at most one, and the newest always wins. */
    private Generation pending;

    private Published published;
    private boolean stopped;

    /**
     * @param encoder the expensive half, called on the worker thread for every encode it performs
     * @param name the thread's name, so a thread dump says which prototype is running
     */
    PreparedSaveWorker(Encoder encoder, String name) {
        this.encoder = encoder;
        this.worker = new Thread(this::run, name);
        this.worker.setDaemon(false);
        this.worker.start();
    }

    /**
     * Hands a frozen generation to the worker and returns immediately.
     *
     * <p>The caller keeps no reference: this is the entire server-thread cost of requesting a save
     * under this design, plus whatever it takes to hand the eventual tag to whoever writes it.
     *
     * @return whether the request replaced a pending one, which is what coalescing looks like
     */
    boolean request(Generation generation) {
        synchronized (lock) {
            if (stopped) {
                throw new IllegalStateException("the worker has stopped accepting generations");
            }
            if (encoding == null && pending == null) {
                pending = generation;
                lock.notifyAll();
                return false;
            }
            boolean replaced = pending != null;
            pending = generation;
            if (replaced) {
                coalesced.incrementAndGet();
            }
            return replaced;
        }
    }

    /** The newest completed generation, or {@code null} if none has completed yet. */
    Published published() {
        synchronized (lock) {
            return published;
        }
    }

    /**
     * How many generations this worker is holding right now: the active one, the pending one, and the
     * published one. The bound is the point — a slow encoder must not make this grow with the number of
     * requests, and the harness asserts it rather than trusting the fields.
     */
    int retainedGenerations() {
        synchronized (lock) {
            return (encoding == null ? 0 : 1) + (pending == null ? 0 : 1)
                    + (published == null ? 0 : 1);
        }
    }

    long encodes() {
        return encodes.get();
    }

    long coalescedRequests() {
        return coalesced.get();
    }

    long completedGenerations() {
        return completed.get();
    }

    /**
     * Shuts the worker down the only way that cannot lose the newest world: stop accepting, let the
     * active encode finish, then — if the newest requested generation never got encoded — encode it on
     * the calling thread.
     *
     * <p>The fallback is a synchronous stall, and it is deliberately visible as one: returning the older
     * published generation instead would be cheaper and would silently commit a world older than the one
     * the server was asked to save. The caller gets to see which happened.
     *
     * @param newest the generation the caller must not lose, or {@code null} if none is outstanding
     */
    Published drain(Generation newest) {
        synchronized (lock) {
            stopped = true;
            lock.notifyAll();
        }
        join();
        Published current;
        synchronized (lock) {
            current = published;
        }
        if (newest == null || (current != null && current.generation() >= newest.number())) {
            return current;
        }
        // The newest state never reached the worker in time. Encoding it here is the durability
        // guarantee, and the stall is the price of it rather than a defect to hide.
        CompoundTag tag = encoder.encode(newest.document());
        encodes.incrementAndGet();
        Published fallback = new Published(newest.number(), tag, true);
        synchronized (lock) {
            publish(fallback);
            return published;
        }
    }

    @Override
    public void close() {
        synchronized (lock) {
            stopped = true;
            lock.notifyAll();
        }
        join();
    }

    private void join() {
        try {
            worker.join();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while stopping the prepared-save worker",
                    interrupted);
        }
    }

    private void run() {
        while (true) {
            synchronized (lock) {
                // A request that has already been made is honoured even after a stop: the stop prevents
                // new work, it does not throw away work the caller has already asked for.
                while (pending == null && !stopped) {
                    try {
                        lock.wait();
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
                if (pending == null) {
                    return;
                }
                encoding = pending;
                pending = null;
            }
            CompoundTag tag = encoder.encode(encoding.document());
            synchronized (lock) {
                // The generation number travels with the encode, so a completion that arrives after a
                // newer one cannot become authoritative over it.
                publish(new Published(encoding.number(), tag, false));
                encodes.incrementAndGet();
                completed.incrementAndGet();
                encoding = null;
            }
        }
    }

    /** Never allowed to move the published generation backwards, whatever order completions arrive in. */
    private void publish(Published candidate) {
        if (published == null || mayBecomeAuthoritative(candidate.generation(), published.generation())) {
            published = candidate;
        }
    }

    /**
     * The fencing rule, as one expression: a completion may only become authoritative over a strictly
     * older published generation.
     *
     * <p>Stated separately from {@link #publish} because it is the part of the design worth asserting.
     * With one encoder and coalescing, completions arrive in request order and the rule can never fire;
     * it exists for the design that has more than one encoder, and a rule nobody can test is a comment.
     */
    static boolean mayBecomeAuthoritative(long candidateGeneration, long publishedGeneration) {
        return candidateGeneration > publishedGeneration;
    }
}
