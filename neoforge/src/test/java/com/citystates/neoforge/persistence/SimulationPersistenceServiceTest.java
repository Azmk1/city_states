package com.citystates.neoforge.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.neoforge.persistence.SimulationPersistenceService.Commit;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.data.SimulationSnapshot;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The durability rules, exercised without a game, a codec or a race.
 *
 * <p><b>Why a fake preparer rather than the real one.</b> Every rule this class asserts is about
 * <i>when</i> something becomes durable, and a rule about ordering cannot be tested with a race: a test
 * that hopes the background encode finishes before the flush is a test that fails on a loaded machine.
 * So the whole expensive half is replaced by a marker file — one line naming the tick of the generation —
 * and the test decides whether a preparation succeeds, fails, or waits on a latch. What is left is the
 * service's own logic, which is the part that can be wrong in a way no amount of real encoding would
 * reveal.
 *
 * <p><b>The generation numbers are the tick, in these tests.</b> A dependency-free
 * {@link SavePreparer} receives a snapshot and a path and never learns the generation it is preparing,
 * so the fixture gives each generation a distinct tick and reads that back out of the committed file.
 * That is how "the file holds generation three" is asserted: the file says so.
 *
 * <p>The production preparation — real validation, real NBT, real gzip, the real byte compatibility with
 * what vanilla writes — is asserted by {@link CodecSavePreparerTest}, and the cost of all of it is
 * measured by {@code MeasurePreparedPersistenceCostTest}.
 */
class SimulationPersistenceServiceTest {

    @TempDir
    Path directory;

    /** A request is not a write: nothing is durable until a flush makes it so. */
    @Test
    void aRequestIsNotDurableUntilAFlushCommitsIt() {
        try (Harness harness = harness(new MarkerPreparer(0))) {
            assertEquals(Commit.NOTHING_REQUIRED, harness.service().commitForFlush(),
                    "a world nobody has asked to persist has nothing to make durable");
            assertFalse(Files.exists(file()));

            harness.service().request(snapshot(110L));

            assertFalse(Files.exists(file()),
                    "requesting a generation must not touch the file; durability is a flush");

            await("the worker must publish the prepared generation",
                    () -> harness.service().state().prepared() >= 1L);
            assertEquals(Commit.PROMOTED, harness.service().commitForFlush());
            assertEquals(110L, committedTick());
            assertEquals(1L, harness.service().state().promotions());
            assertEquals(0L, harness.service().state().fallbacks(),
                    "a prepared candidate must be promoted, not prepared a second time");
        }
    }

    /**
     * A flush with no candidate fresh enough prepares the required generation on its own thread.
     *
     * <p>This is the fallback, and the thing being asserted is that it happens rather than that it is
     * cheap: committing the older generation the worker is holding would be faster and would silently
     * make the file older than the world the flush was asked to persist.
     */
    @Test
    void aFlushWithNothingFreshPreparesSynchronouslyRatherThanCommittingAStaleWorld() {
        MarkerPreparer preparer = new MarkerPreparer(1);
        try (Harness harness = harness(preparer)) {
            harness.service().request(snapshot(210L));
            preparer.awaitStarted();

            assertEquals(Commit.SYNCHRONOUS, harness.service().commitForFlush());
            assertEquals(210L, committedTick());
            assertEquals(1L, harness.service().state().fallbacks());
            assertEquals(0L, harness.service().state().promotions());

            // The worker was holding generation one while the flush wrote it. Its candidate is a
            // different path from the fallback's, so the two writers never met, and a generation the
            // file already holds must not be left behind as a file anybody could promote.
            preparer.release();
            await("the worker must finish the generation it was holding",
                    () -> harness.service().state().preparing() == 0L);
            await("a candidate for a generation the file already holds must be reclaimed",
                    () -> !Files.exists(candidate(1L, "prepared")));
            assertEquals(210L, committedTick(), "the committed file must not have been disturbed");
        }
    }

    /**
     * N active, N+1, N+2: the middle one is coalesced away and never prepared, because it was never
     * promised durability and only the newest state is worth the work.
     */
    @Test
    void aThirdRequestCoalescesTheSecondAwayAndTheNewestIsWhatBecomesDurable() {
        MarkerPreparer preparer = new MarkerPreparer(1);
        try (Harness harness = harness(preparer)) {
            harness.service().request(snapshot(300L));
            preparer.awaitStarted();
            harness.service().request(snapshot(310L));
            harness.service().request(snapshot(320L));

            assertEquals(3L, harness.service().state().requested());
            preparer.release();
            await("the newest requested generation must be prepared",
                    () -> harness.service().state().prepared() >= 3L);

            assertEquals(List.of(300L, 320L), preparer.prepared(),
                    "the active generation and the newest request are prepared, and N+1 is dropped");
            assertEquals(Commit.PROMOTED, harness.service().commitForFlush());
            assertEquals(320L, committedTick());
        }
    }

    /**
     * The fence. A preparation that finishes after a newer generation has already been committed is
     * stale, and a stale candidate must be reclaimed rather than left where a later flush could promote
     * it over a newer world.
     */
    @Test
    void anOlderPreparationThatFinishesLateNeverReplacesANewerCommittedGeneration() {
        MarkerPreparer preparer = new MarkerPreparer(1);
        try (Harness harness = harness(preparer)) {
            harness.service().request(snapshot(400L));
            preparer.awaitStarted();
            assertEquals(Commit.SYNCHRONOUS, harness.service().commitForFlush(),
                    "the file now holds generation one, written by the flushing thread");
            harness.service().request(snapshot(410L));

            preparer.release();
            await("the late completion of the older generation must be reclaimed",
                    () -> !Files.exists(candidate(1L, "prepared")));
            await("the newer generation must be prepared",
                    () -> harness.service().state().prepared() >= 2L);

            assertEquals(Commit.PROMOTED, harness.service().commitForFlush());
            assertEquals(410L, committedTick(),
                    "a preparation that finished late must never become authoritative");
            assertEquals(1L, harness.service().state().promotions());
            assertEquals(1L, harness.service().state().fallbacks());
        }
    }

    /**
     * A failure is visible, leaves the file exactly as it was, and does not disable the future.
     *
     * <p>Both halves fail here — the background preparation and then the synchronous one — because they
     * are the two places a preparation can be attempted and a design that only survives one of them is
     * half a design. Then the failure is removed and the next flush must succeed, which is the part that
     * makes the earlier failures survivable.
     */
    @Test
    void aFailedPreparationLeavesThePreviousFileValidAndDoesNotDisableTheFallback() {
        MarkerPreparer preparer = new MarkerPreparer(0);
        List<String> reported = new CopyOnWriteArrayList<>();
        try (Harness harness = harness(preparer, reported)) {
            harness.service().request(snapshot(500L));
            await("the first generation must be prepared",
                    () -> harness.service().state().prepared() >= 1L);
            assertEquals(Commit.PROMOTED, harness.service().commitForFlush());
            assertEquals(500L, committedTick());

            preparer.failFromTick(510L);
            harness.service().request(snapshot(510L));
            assertEquals(Commit.FAILED, harness.service().commitForFlush());
            await("both the background preparation and the fallback must be counted",
                    () -> harness.service().state().failures() >= 2L);

            assertEquals(500L, committedTick(),
                    "a failed preparation must leave the authoritative file exactly as it was");
            assertEquals(1L, harness.service().state().committed(),
                    "and must not be recorded as having committed the generation it failed to prepare");
            assertTrue(reported.stream().anyMatch(message -> message.contains("generation 2")),
                    () -> "the failure must be reported, not swallowed: " + reported);

            preparer.failFromTick(Long.MAX_VALUE);
            long failuresBeforeHealing = harness.service().state().failures();
            assertEquals(Commit.SYNCHRONOUS, harness.service().commitForFlush(),
                    "one failure must not disable the synchronous fallback");
            assertEquals(510L, committedTick());
            assertEquals(failuresBeforeHealing, harness.service().state().failures(),
                    "the healed flush is not a failure");
        }
    }

    /**
     * A candidate that failed half-way through being written is never promoted.
     *
     * <p>The truncated file is deliberately left on disk by the fake preparer, because that is the case a
     * real out-of-space failure creates: something exists at the candidate path and is not a world. It
     * must not be mistaken for one, and it must not be able to become the authoritative file.
     */
    @Test
    void aCandidateThatWasOnlyPartlyWrittenIsNeverPromoted() {
        MarkerPreparer preparer = new MarkerPreparer(0);
        try (Harness harness = harness(preparer)) {
            harness.service().request(snapshot(600L));
            await("the first generation must be prepared",
                    () -> harness.service().state().prepared() >= 1L);
            assertEquals(Commit.PROMOTED, harness.service().commitForFlush());
            assertEquals(600L, committedTick());

            preparer.failFromTick(610L);
            preparer.failWithAPartialCandidate(true);
            harness.service().request(snapshot(610L));
            assertEquals(Commit.FAILED, harness.service().commitForFlush());

            assertEquals(600L, committedTick(), "half a world must never replace a whole one");
            assertTrue(Files.exists(candidate(2L, "fallback")),
                    "the partial candidate is on disk, which is what makes the assertion meaningful");
            await("the partial write must be counted as a failure, not as a preparation",
                    () -> harness.service().state().failures() >= 2L);

            // Closing reclaims it: nothing that failed may be left where a later session could find it.
            harness.service().close();
            assertFalse(Files.exists(candidate(2L, "fallback")));
            assertEquals(600L, committedTick());
        }
    }

    /**
     * Only {@code simulation.dat} is authority. A candidate left behind by a crashed session is not read,
     * not promoted and not believed, and the counters begin again at one.
     */
    @Test
    void anAbandonedCandidateFromAPreviousSessionIsNeverTreatedAsAuthority() {
        write(file(), marker(700L));
        write(candidate(1L, "prepared"), marker(999L));
        write(candidate(2L, "fallback"), "not a world at all");

        try (Harness harness = harness(new MarkerPreparer(0))) {
            assertFalse(Files.exists(candidate(1L, "prepared")),
                    "a candidate whose session is gone can never become authoritative and is reclaimed");
            assertFalse(Files.exists(candidate(2L, "fallback")));
            assertEquals(700L, committedTick(), "the authoritative file must be untouched");
            assertEquals(0L, harness.service().state().requested(),
                    "generation numbers are per session: nothing about them is read back from disk");
            assertEquals(0L, harness.service().state().committed());

            // And a request in this session still becomes durable over the file that was already there.
            harness.service().request(snapshot(710L));
            await("the new session must prepare its own first generation",
                    () -> harness.service().state().prepared() >= 1L);
            assertEquals(Commit.PROMOTED, harness.service().commitForFlush());
            assertEquals(710L, committedTick());
        }
    }

    /**
     * Shutdown must not lose the newest generation, and it must not rely on a sleeping process: the
     * worker finishes what it holds, is joined, and then the newest required generation is made durable —
     * by promotion or by the fallback, whichever the state on disk allows.
     */
    @Test
    void shutdownDrainsTheNewestRequiredGenerationAndStopsTheWorker() {
        MarkerPreparer preparer = new MarkerPreparer(1);
        Harness harness = harness(preparer);
        harness.service().request(snapshot(800L));
        preparer.awaitStarted();
        harness.service().request(snapshot(810L));
        preparer.release();

        harness.service().close();

        assertFalse(harness.service().state().workerAlive(),
                "the worker must be joined rather than left to the process");
        assertEquals(810L, committedTick(),
                "shutdown must commit the newest required generation, not the one it happened to hold");
        assertEquals(2L, harness.service().state().committed(),
                "both generations must have been prepared, and the newest is what the file holds");
        assertFalse(Files.exists(candidate(1L, "prepared")),
                "and must leave no candidate behind that a later session could mistake for authority");
        assertFalse(Files.exists(candidate(2L, "prepared")));
    }

    /**
     * A shutdown whose newest generation cannot be prepared says so, and writes nothing.
     *
     * <p>The alternative — committing the older generation the worker managed to prepare — is exactly the
     * silent stale commit the design forbids, and a shutdown is where it is most tempting because nobody
     * is watching. So the file must simply not change, and the failure must be on the record.
     */
    @Test
    void aShutdownThatCannotPrepareTheNewestGenerationWritesNothingAndSaysSo() {
        MarkerPreparer preparer = new MarkerPreparer(1);
        Harness harness = harness(preparer);
        harness.service().request(snapshot(900L));
        preparer.awaitStarted();
        harness.service().request(snapshot(910L));
        preparer.failFromTick(910L);
        preparer.release();

        harness.service().close();

        assertFalse(harness.service().state().workerAlive());
        assertFalse(Files.exists(file()), "a drain that could not prepare the newest world must not"
                + " fall back to committing an older one");
        assertTrue(harness.service().state().failures() >= 2L,
                "the worker's failure and the drain's must both be counted");
        assertFalse(harness.service().state().lastFailure().isEmpty());
    }

    /** A generation the file already holds is not written twice. */
    @Test
    void aFlushThatHasNothingNewToDoCommitsNothing() {
        try (Harness harness = harness(new MarkerPreparer(0))) {
            harness.service().request(snapshot(900L));
            await("the generation must be prepared",
                    () -> harness.service().state().prepared() >= 1L);
            assertEquals(Commit.PROMOTED, harness.service().commitForFlush());
            assertEquals(Commit.ALREADY_DURABLE, harness.service().commitForFlush(),
                    "flushing twice must not write the file twice");
            assertEquals(1L, harness.service().state().promotions());
            assertEquals(0L, harness.service().state().fallbacks());

            harness.service().request(snapshot(910L));
            await("the second generation must be prepared",
                    () -> harness.service().state().prepared() >= 2L);
            assertEquals(Commit.PROMOTED, harness.service().commitForFlush());
            assertEquals(910L, committedTick());
            assertEquals(2L, harness.service().state().promotions(),
                    "two requests, two writes: no duplicate persistence");
        }
    }

    /** A request that arrives after the shutdown drain is refused and counted, never honoured. */
    @Test
    void aRequestAfterCloseIsRefusedAndCounted() {
        Harness harness = harness(new MarkerPreparer(0));
        harness.service().close();

        harness.service().request(snapshot(1_000L));            assertEquals(1L, harness.service().state().ignoredRequests());
        assertTrue(harness.service().state().lastFailure().contains("after shutdown"),
                harness.service().state().lastFailure());
        assertFalse(Files.exists(file()),
                "nothing may be prepared for a request that arrived after the world was made durable");
    }

    /**
     * A world whose data directory does not exist yet must still be able to record itself.
     *
     * <p>The invariant is the one the whole durability story rests on and the one a brand-new world
     * depends on: the first flush writes the document that says this simulation has begun, into a
     * directory nothing else has created. The game creates a namespace's directory only when <i>its
     * own</i> saved-data storage writes there, and this design keeps that record clean and owns the
     * file itself — so on a freshly generated world the directory can be absent, and
     * {@code Files.createTempFile} refuses a parent that is not there before a byte is written.
     *
     * <p>It was found by the in-game test server rather than here, which is why this test now exists:
     * that is the only place a genuinely new world is booted for real, and every fresh world's first
     * flush was failing with {@code NoSuchFileException} while the world silently never recorded
     * itself. The test states the invariant directly rather than reproducing a server.
     */
    @Test
    void aWorldWhoseDataDirectoryDoesNotExistYetCanStillRecordItself() {
        Path nested = directory.resolve("world/data/citystates/simulation.dat");
        MarkerPreparer preparer = new MarkerPreparer(0);
        List<String> failures = new CopyOnWriteArrayList<>();

        assertFalse(Files.exists(nested.getParent()),
                "the directory must be absent beforehand, or this proves nothing");

        try (Harness harness = harness(preparer, nested, failures)) {
            harness.service().request(snapshot(900L));
            await("the first generation of a new world must be prepared",
                    () -> harness.service().state().prepared() >= 1L);
            assertEquals(Commit.PROMOTED, harness.service().commitForFlush());

            assertTrue(Files.exists(nested),
                    "a world that has begun must be able to record that it has begun");
            assertEquals(List.of(), failures,
                    "creating the directory it writes into is not a failure to report");
        }
    }

    // ------------------------------------------------------------------------------------------
    // The fixture: a directory, one file, and a preparer the test drives
    // ------------------------------------------------------------------------------------------

    /**
     * A preparation whose success, failure and slowness are all chosen by the test.
     *
     * <p>{@code prepared} records the ticks it actually wrote a candidate for, which is how "N+1 was
     * never prepared" is asserted: a coalesced request leaves no trace here, because the trace would be
     * work that should not have happened.
     */
    private static final class MarkerPreparer implements SavePreparer {

        private final List<Long> prepared = new CopyOnWriteArrayList<>();
        private final AtomicInteger blockCalls = new AtomicInteger();
        private final CountDownLatch started = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);
        private volatile long failFromTick = Long.MAX_VALUE;
        private volatile boolean partialOnFailure;

        MarkerPreparer(int blockFirstCalls) {
            blockCalls.set(blockFirstCalls);
        }

        void release() {
            release.countDown();
        }

        void awaitStarted() {
            await("the worker must have started the blocked preparation", () -> started.getCount() == 0L);
        }

        void failFromTick(long tick) {
            failFromTick = tick;
        }

        void failWithAPartialCandidate(boolean partial) {
            partialOnFailure = partial;
        }

        List<Long> prepared() {
            return List.copyOf(prepared);
        }

        @Override
        public void prepare(SimulationSnapshot snapshot, Path candidate) throws IOException {
            if (blockCalls.getAndUpdate(calls -> Math.max(0, calls - 1)) > 0) {
                started.countDown();
                try {
                    release.await();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IOException("interrupted while holding a preparation open", interrupted);
                }
            }
            if (snapshot.tick() >= failFromTick) {
                if (partialOnFailure) {
                    Files.writeString(candidate, "half a candidate");
                }
                throw new IOException("preparation refused at tick " + snapshot.tick());
            }
            write(candidate, marker(snapshot.tick()));
            prepared.add(snapshot.tick());
        }
    }

    private record Harness(SimulationPersistenceService service, MarkerPreparer preparer,
            List<String> reported) implements AutoCloseable {

        @Override
        public void close() {
            // Release first: a preparation the test chose to hold open must never turn a failed assertion
            // into a hung suite, because shutdown joins the worker.
            preparer.release();
            service.close();
        }
    }

    private Harness harness(MarkerPreparer preparer) {
        return harness(preparer, new CopyOnWriteArrayList<>());
    }

    private Harness harness(MarkerPreparer preparer, List<String> reported) {
        try {
            Files.createDirectories(directory);
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
        return harness(preparer, file(), reported);
    }

    /**
     * The same, against a stated file, and deliberately creating nothing: a test that wants to know
     * what happens before the world's own data directory exists must not create it for the service.
     */
    private Harness harness(MarkerPreparer preparer, Path file, List<String> reported) {
        return new Harness(new SimulationPersistenceService(file, preparer,
                (message, cause) -> reported.add(message + ": " + cause)), preparer, reported);
    }

    /** One generation, with its tick as its identity. */
    private static SimulationSnapshot snapshot(long tick) {
        SavePipelineFixture.World world = SavePipelineFixture.world(1);
        return new SimulationSnapshot(tick, SimulationData.DEFAULT_SEED, world.settlements(),
                world.people(), world.buildings(), world.households(), world.history());
    }

    private Path file() {
        return directory.resolve("simulation.dat");
    }

    /** Where the service stamps a candidate for one generation, mirroring its own naming rule. */
    private Path candidate(long generation, String kind) {
        return directory.resolve("simulation.dat." + generation + "." + kind);
    }

    /** The tick of the generation the authoritative file holds, read out of the file itself. */
    private long committedTick() {
        String contents = read(file());
        return Long.parseLong(contents.strip().substring("generation-tick=".length()));
    }

    private static String marker(long tick) {
        return "generation-tick=" + tick + "\n";
    }

    private static void write(Path path, String contents) {
        try {
            Files.writeString(path, contents);
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }

    private static String read(Path path) {
        try {
            return Files.readString(path);
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }

    /**
     * Waits for a condition by spinning, with a bound much longer than any of these preparations.
     *
     * <p>Every wait here is for work this test itself started and can also finish — a latch it holds — so
     * the condition always becomes true; the bound only turns a bug into a failure instead of a hung run.
     * A sleep would be worse than the spin: it would either slow every case or make one flaky.
     */
    private static void await(String message, BooleanSupplier condition) {
        long deadline = System.nanoTime() + 60_000_000_000L;
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("timed out waiting: " + message);
            }
            Thread.onSpinWait();
        }
    }
}
