package com.citystates.neoforge.persistence;

import com.citystates.simulation.data.SimulationSnapshot;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Objects;

/**
 * Durability for the simulation's one file, with the expensive half off the server thread.
 *
 * <p><b>What this is.</b> The simulation's canonical file is written by preparing the next one ahead of
 * time and promoting it in one atomic rename. Validation, NBT encoding, gzip compression and the
 * fsync-and-write of the candidate all happen on one bounded worker thread; the server thread captures a
 * frozen generation, hands it over, and — at a durability flush — either renames a prepared candidate
 * into place or does the preparation itself. The file format, the schema, the cadence and the crash
 * semantics are unchanged, and that is the point: this removes a stall, not a format. See
 * {@code docs/adr/0032-save-stall.md} for the measurements that chose it and
 * {@code docs/adr/0033-prepared-monolithic-persistence.md} for the design.
 *
 * <p><b>Ownership.</b> Four things have to be true at once, and exactly one layer owns each.
 *
 * <ul>
 *   <li><b>Snapshot request — the server thread.</b> The server decides when its world is worth
 *       persisting and calls {@link #request}. Nothing else ever captures a generation, and no domain
 *       code knows this class exists.
 *   <li><b>Preparation — the worker.</b> One dedicated thread, never a pool, because ordering and
 *       coalescing matter and an unbounded queue is forbidden. It may read a frozen generation, validate
 *       it, encode it and write a candidate file. It may not touch the world, the clock, an index or a
 *       domain operation.
 *   <li><b>Durable commit — the server thread, at a flush.</b> {@link #commitForFlush} runs inside the
 *       game's own save, so a completed flush means the file really holds the required generation.
 *   <li><b>Dirty acknowledgement — nobody, because nothing is dirty.</b> This file is deliberately not
 *       marked dirty in the game's saved-data store, so vanilla never encodes or writes it; the previous
 *       write path is switched off rather than left running in parallel. That has a consequence, and it
 *       is stated in the design note: the game's flush <i>timing</i> still drives durability, through
 *       the {@code LevelEvent.Save} hook, but the bytes are ours.
 * </ul>
 *
 * <p><b>Generations.</b> Every request takes the next number, and four are tracked: what has been
 * <i>requested</i>, what is <i>preparing</i>, what is <i>prepared</i> (a candidate exists on disk for
 * it) and what is <i>committed</i> (it is the content of the authoritative file). The numbers are never
 * persisted, and that is correct rather than an omission: a candidate left behind by a crash is
 * reclaimed at startup, and only the authoritative file carries meaning across a restart, so the
 * counters may begin again at one every session. The invariant they exist to hold is that an older
 * preparation can never become authoritative over a newer committed generation.
 *
 * <p><b>Candidate files are stamped with their generation</b> — {@code simulation.dat.7.prepared} — and
 * that is load-bearing rather than cosmetic. A candidate path is written exactly once, by exactly one
 * writer, so promoting "the candidate for generation 7" can never race a worker overwriting the same
 * path with generation 8. The worker writes its own candidate; a flush that cannot wait writes a
 * fallback candidate of its own; neither ever touches the other's file.
 *
 * <p><b>Queue discipline.</b> At most one preparation runs, and at most one request waits behind it. A
 * third request replaces the waiting one: if N is being prepared and N+1, N+2 arrive, the worker holds N
 * and N+2 and N+1 is dropped, because N+1 was never promised durability and the newest state is the only
 * one anybody wants. The retained memory is therefore bounded by two snapshots — two sets of references
 * plus at most one extra copy of the history list, which is the only family a capture copies — and does
 * not grow with how far behind the worker is.
 *
 * <p><b>Failure.</b> A preparation that throws is counted, reported through {@link FailureReporter}, and
 * leaves the authoritative file exactly as it was; the candidate is either complete or absent, never
 * partial, because the write goes through a temporary file and a rename. A failed preparation also does
 * not disable the fallback: the next flush still prepares synchronously. Nothing about a failure reaches
 * simulation state, and nothing about it is silent.
 */
public final class SimulationPersistenceService implements AutoCloseable {

    /** What a flush did. Every value is reported and none of them is silent. */
    public enum Commit {

        /** No generation has ever been requested, so there is nothing to make durable. */
        NOTHING_REQUIRED,

        /** The authoritative file already holds the required generation or a newer one. */
        ALREADY_DURABLE,

        /** A candidate prepared ahead of time became the authoritative file, by one atomic rename. */
        PROMOTED,

        /**
         * Nothing fresh was prepared, so the caller's own thread prepared and committed the required
         * generation. This is the visible fallback: it costs what a save used to cost, and it happens
         * rather than committing a stale world.
         */
        SYNCHRONOUS,

        /** Preparation of the required generation failed. The authoritative file is untouched. */
        FAILED
    }

    /** How the service is doing, for diagnostics. Read-only and cheap. */
    public record State(long requested, long preparing, long prepared, long committed, boolean workerAlive,
            long promotions, long fallbacks, long failures, long ignoredRequests, String lastFailure) {
    }

    /** Where a failure goes. The production implementation logs it; a test collects it. */
    @FunctionalInterface
    public interface FailureReporter {

        void report(String message, Throwable cause);
    }

    private final Path file;
    private final String artifactPrefix;
    private final SavePreparer preparer;
    private final FailureReporter reporter;

    private final Object lock = new Object();
    private final Thread worker;

    /** The newest generation the server thread has asked to persist, and the state it describes. */
    private long requested;
    private SimulationSnapshot requiredSnapshot;

    /** The generation the worker is preparing right now, if any. */
    private long preparing;

    /** The newest request waiting for the worker; at most one, and a newer one replaces it. */
    private long pending;
    private SimulationSnapshot pendingSnapshot;

    /** The generation a candidate file exists for, and the generation the authoritative file holds. */
    private long prepared;
    private long committed;

    /**
     * The generation a flush is renaming into place right now, if any.
     *
     * <p>It exists for one collision and is not bookkeeping for its own sake. Promotion happens outside
     * the lock — it is a filesystem rename and the server thread must not hold this lock for one — while
     * the worker deletes a candidate it has superseded. Without this field the two can meet over the same
     * path and a flush would fail on a file the worker had just removed, so the worker asks and skips the
     * one generation the flush has claimed. Nothing else reads it.
     */
    private long promoting;

    private long promotions;
    private long fallbacks;
    private long failures;
    private long ignoredRequests;
    private String lastFailure = "";

    private boolean stopping;
    private boolean closed;

    /**
     * @param file the authoritative file, which is only ever replaced by a rename
     * @param preparer the expensive half, called on the worker thread and — when it must be — on the
     *     server thread as the fallback
     * @param reporter where preparation failures are surfaced
     */
    public SimulationPersistenceService(Path file, SavePreparer preparer, FailureReporter reporter) {
        this.file = Objects.requireNonNull(file, "file").toAbsolutePath();
        this.preparer = Objects.requireNonNull(preparer, "preparer");
        this.reporter = Objects.requireNonNull(reporter, "reporter");
        this.artifactPrefix = this.file.getFileName() + ".";
        ensureDirectory();
        reclaimAbandonedCandidates();
        this.worker = new Thread(this::run, "citystates-persistence");
        this.worker.setDaemon(false);
        this.worker.start();
    }

    /**
     * Asks for this generation to be persisted, returning immediately.
     *
     * <p>The server thread's whole cost under this design apart from a flush: the snapshot is already
     * frozen and this only records it. Called from the world's own save interval and from the deliberate
     * command paths that already asked for a save; never from a per-tick or per-mutation code path.
     *
     * <p>After {@link #close} a request is refused and counted rather than honoured, because a request
     * during a shutdown is a bug worth seeing and nothing may start preparing a world that has already
     * been made durable.
     */
    public void request(SimulationSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        synchronized (lock) {
            if (closed) {
                ignoredRequests++;
                lastFailure = "a persistence request after shutdown was ignored";
                return;
            }
            requested++;
            requiredSnapshot = snapshot;
            if (preparing == 0L && pending == 0L) {
                pending = requested;
                pendingSnapshot = snapshot;
                lock.notifyAll();
                return;
            }
            // Coalesce: the newest state is the only one worth preparing, and N+1 is discarded rather
            // than queued if N+2 arrives. Nothing was ever promised to N+1.
            pending = requested;
            pendingSnapshot = snapshot;
        }
    }

    /**
     * Makes the required generation durable, inside a flush the game is already performing.
     *
     * <p>Promotion if a candidate as fresh as the required generation exists, and preparation on this
     * thread if it does not — never a silent commit of an older world, and never a success reported for
     * work that is merely queued. Called from the {@code LevelEvent.Save} hook, which is inside the
     * game's own {@code saveAllChunks}, so autosave and {@code /save-all} both reach it before they
     * report success; and from {@link #close} as the last step of a shutdown.
     *
     * <p>This method never waits for the worker. Waiting would turn an unlucky flush into a stall the
     * length of a preparation, which is the very cost this design removes; preparing on the calling
     * thread instead costs what a save used to, and is bounded and predictable.
     */
    public Commit commitForFlush() {
        long required;
        SimulationSnapshot snapshot;
        boolean promotePrepared;
        synchronized (lock) {
            required = requested;
            snapshot = requiredSnapshot;
            if (required == 0L) {
                return Commit.NOTHING_REQUIRED;
            }
            if (committed >= required) {
                return Commit.ALREADY_DURABLE;
            }
            // A prepared candidate is never older than the required generation and can never be newer:
            // both come from the same monotonic request counter, so this is equality in every reachable
            // state, and the stamped path is therefore the one the worker wrote.
            promotePrepared = prepared >= required;
            if (promotePrepared) {
                promoting = required;
            }
        }
        if (promotePrepared) {
            Path candidate = candidatePath(required, "prepared");
            try {
                promote(candidate);
            } catch (IOException failure) {
                report("could not promote the prepared simulation file", failure);
                synchronized (lock) {
                    promoting = 0L;
                    failures++;
                }
                return Commit.FAILED;
            }
            synchronized (lock) {
                promoting = 0L;
                committed = Math.max(committed, required);
                prepared = 0L;
                promotions++;
            }
            return Commit.PROMOTED;
        }
        // No candidate fresh enough. Do the whole thing here, into this generation's own fallback path,
        // so a worker preparing a newer generation cannot be writing the file we are about to promote.
        try {
            ensureDirectory();
            preparer.prepare(snapshot, candidatePath(required, "fallback"));
            promote(candidatePath(required, "fallback"));
        } catch (IOException | RuntimeException failure) {
            report("could not prepare the simulation file on the flushing thread", failure);
            synchronized (lock) {
                failures++;
            }
            return Commit.FAILED;
        }
        synchronized (lock) {
            committed = Math.max(committed, required);
            prepared = 0L;
            fallbacks++;
        }
        return Commit.SYNCHRONOUS;
    }

    /** How the service is doing, for the status command and for tests. */
    public State state() {
        synchronized (lock) {
            return new State(requested, preparing, prepared, committed, worker.isAlive(), promotions,
                    fallbacks, failures, ignoredRequests, lastFailure);
        }
    }

    /**
     * Stops accepting requests, finishes what is being prepared, makes the newest required generation
     * durable, and terminates the worker.
     *
     * <p>Nothing here sleeps or polls: the worker is joined, and the commit step is the same
     * promote-or-fall-back decision a flush makes. Stopping prevents new work but does not throw away
     * work already asked for, so a generation the worker is holding is finished rather than abandoned.
     * Idempotent, because the game stops a server in more than one event and both want the same
     * guarantee.
     */
    @Override
    public void close() {
        synchronized (lock) {
            if (closed) {
                return;
            }
            closed = true;
            stopping = true;
            lock.notifyAll();
        }
        joinWorker();
        try {
            commitForFlush();
        } finally {
            // Anything still on disk as a candidate is now unreachable: either its generation is
            // committed already or a newer one is, and only the authoritative file may be believed.
            reclaimAbandonedCandidates();
        }
    }

    private void run() {
        while (true) {
            SimulationSnapshot snapshot;
            long generation;
            synchronized (lock) {
                while (pending == 0L && !stopping) {
                    try {
                        lock.wait();
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
                if (pending == 0L) {
                    return;
                }
                generation = pending;
                snapshot = pendingSnapshot;
                pending = 0L;
                pendingSnapshot = null;
                preparing = generation;
            }
            boolean preparedOk = false;
            try {
                ensureDirectory();
                preparer.prepare(snapshot, candidatePath(generation, "prepared"));
                preparedOk = true;
            } catch (IOException | RuntimeException failure) {
                report("could not prepare simulation generation " + generation, failure);
                synchronized (lock) {
                    failures++;
                }
            } finally {
                long orphan = 0L;
                synchronized (lock) {
                    preparing = 0L;
                    if (preparedOk) {
                        // Published only if it can still matter. A generation the file already holds or
                        // has moved past is stale — a flush may have prepared a newer one while this ran
                        // — and its candidate is deleted rather than kept as a file nobody may promote.
                        if (generation > committed) {
                            // A candidate that this one supersedes can no longer become authoritative, so
                            // it is cleaned up here rather than left until shutdown: a session whose worker
                            // keeps racing ahead of the flushes would otherwise leave a full copy of the
                            // world on disk per superseded generation. The one generation a flush is
                            // renaming right now is skipped, because that file is not ours to remove.
                            orphan = prepared != 0L && prepared < generation && prepared != promoting
                                    ? prepared
                                    : 0L;
                            prepared = generation;
                        } else {
                            orphan = generation;
                        }
                    }
                }
                if (orphan != 0L) {
                    deleteQuietly(candidatePath(orphan, "prepared"));
                }
            }
        }
    }

    /**
     * Replaces the authoritative file with a prepared candidate.
     *
     * <p>The same two steps the game's own atomic write takes: an atomic move where the filesystem
     * supports one, and a replacing move where it does not. That second step is documented rather than
     * claimed away: on a filesystem without atomic moves a crash inside the replacement can leave a
     * truncated file, exactly as it can today, and the limitation is inherited rather than introduced.
     */
    private void promote(Path candidate) throws IOException {
        try {
            Files.move(candidate, file, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException unsupported) {
            Files.move(candidate, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** Where the candidate for one generation lives, stamped so no path is ever written twice. */
    private Path candidatePath(long generation, String kind) {
        return file.resolveSibling(artifactPrefix + generation + "." + kind);
    }

    /**
     * Makes sure the directory the simulation file lives in exists, before anything writes into it.
     *
     * <p><b>A brand-new world needs this and nothing else provides it.</b> The file lives under the
     * world's own {@code data} directory, and the game creates a namespace's directory only when
     * <i>its own</i> saved-data storage writes there — which this design deliberately prevents, since
     * the saved-data record is kept clean and this service owns the file instead. On a world that has
     * never been simulated the directory may therefore not exist at all, and the atomic write fails
     * before it begins: {@code Files.createTempFile} refuses a parent that is not there, which is
     * exactly the write that matters most, because it is the one that records that a world has begun.
     *
     * <p>This was found by the in-game test server rather than by a unit test, because that is the only
     * place a genuinely new world is booted for real: the first flush of every fresh gametest world was
     * failing with {@code NoSuchFileException} and the world was silently never recorded. The previous
     * design had hidden it, because the game's own storage wrote the record and created the directory
     * on the way.
     *
     * <p>It is called before every write rather than once at construction, because a directory can
     * disappear underneath a running server (a gametest universe is torn down around its run) and
     * re-creating it costs one syscall. A world that cannot record itself because its own directory
     * went missing is a worse failure than a redundant {@code mkdir}.
     */
    private void ensureDirectory() {
        Path directory = file.getParent();
        if (directory == null) {
            return;
        }
        try {
            Files.createDirectories(directory);
        } catch (IOException failure) {
            report("could not create the simulation data directory " + directory, failure);
        }
    }

    /**
     * Deletes candidates left behind by a previous session, or by this one.
     *
     * <p>A candidate is only ever promoted by the process that wrote it, so one found at startup is the
     * remains of a crash and is never authority. Deleting it is the cheapest honest answer: the
     * authoritative file is what a restart reads, and a leftover candidate must not be able to become
     * that.
     */
    private void reclaimAbandonedCandidates() {
        Path directory = file.getParent();
        if (directory == null || !Files.isDirectory(directory)) {
            return;
        }
        try (DirectoryStream<Path> candidates =
                Files.newDirectoryStream(directory, this::isCandidateArtifact)) {
            for (Path candidate : candidates) {
                deleteQuietly(candidate);
            }
        } catch (IOException failure) {
            report("could not look for abandoned candidate files in " + directory, failure);
        }
    }

    private boolean isCandidateArtifact(Path path) {
        String name = path.getFileName().toString();
        return name.startsWith(artifactPrefix)
                && (name.endsWith(".prepared") || name.endsWith(".fallback"));
    }

    private void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException failure) {
            report("could not delete an abandoned candidate file " + path, failure);
        }
    }

    private void joinWorker() {
        try {
            worker.join();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            report("interrupted while stopping the simulation persistence worker", interrupted);
        }
    }

    private void report(String message, Throwable cause) {
        synchronized (lock) {
            lastFailure = message + ": " + cause;
        }
        try {
            reporter.report(message, cause);
        } catch (RuntimeException reporterFailure) {
            // A reporter that throws must not become a persistence failure, and must not swallow the
            // original failure so quietly that it disappears with it.
            synchronized (lock) {
                lastFailure = message + " (and the failure reporter threw " + reporterFailure + ")";
            }
        }
    }
}
