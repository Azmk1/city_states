package com.citystates.neoforge.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.neoforge.persistence.SimulationPersistenceService.Commit;
import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.data.SimulationSnapshot;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.person.Persons;
import com.citystates.simulation.settlement.Settlements;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;

/**
 * What the complete server-thread persistence cost is under the production design, capture included.
 *
 * <p><b>Why this harness exists beside the Task 32 one.</b> {@code MeasurePreparedSaveCostTest}
 * measured a prototype: it timed the request primitive on a trivial encoder and a one-record fixture,
 * and the document beside it had already been built by the harness. The row it printed as "capture +
 * handoff" therefore measured the handoff and not the capture, which at a million identities is the
 * larger half by three orders of magnitude — see the accounting correction in
 * {@code docs/PERFORMANCE.md}. This harness measures the thing that actually runs: the production
 * {@link SimulationPersistenceService} over the production {@link CodecSavePreparer}, with a real
 * {@link WorldSimulation} whose capture is timed on the same fixture in the same run.
 *
 * <p><b>The four numbers, and what each one is.</b>
 *
 * <ul>
 *   <li><b>capture</b> — {@link WorldSimulation#captureSnapshot()} alone: the clock, the seed and the
 *       list instances, of which only history is copied. This is the part the Task 32 probe omitted.
 *   <li><b>request</b> — capture plus {@link SimulationPersistenceService#request}: everything the
 *       authoritative thread does to hand a generation over, and the number that belongs in the
 *       server's budget for a save it is not flushing.
 *   <li><b>promote</b> — {@link SimulationPersistenceService#commitForFlush} when a candidate is
 *       already prepared: one atomic rename, measured through the service rather than a stand-in.
 *   <li><b>fallback</b> — a flush that had to prepare the generation itself: the production preparer
 *       called on the calling thread, plus the same rename. It is measured as its two real steps, and
 *       then asserted to happen at least once through the service's own fallback branch with a
 *       preparer that keeps the worker out of the way.
 * </ul>
 *
 * <p><b>Scale is a command, and the default is small.</b> Ten thousand identities by default, so an
 * ordinary build pays about a second; the recorded runs at a hundred thousand and a million use
 * {@code -Dcitystates.saveScale=100000,1000000} with an explicit {@code -Xmx}, exactly as the other
 * persistence harnesses do. A scale that does not fit is printed as unavailable rather than worked
 * around: the ceiling is evidence.
 *
 * <p><b>What this harness does not claim.</b> Nothing here says the asynchronous design improves total
 * save throughput. The worker does the same encode, compression and durable write as before, and the
 * file is the same size; what moves is <i>which thread</i> pays. Write amplification — the fact that a
 * save rewrites a whole file to change a few records — is untouched and stays deferred to deterministic
 * sharding.
 */
class MeasurePreparedPersistenceCostTest {

    /** Which identity counts to measure, comma separated; see the class comment for the command. */
    private static final String SCALE_PROPERTY = "citystates.saveScale";

    private static final int[] DEFAULT_SCALES = {10_000};

    @Test
    void measureTheCompleteServerThreadCostOfTheProductionPersistencePath() {
        for (int scale : scales()) {
            try {
                measure(scale);
            } catch (OutOfMemoryError exhausted) {
                System.out.println("prepared-persistence scale=" + scale + " unavailable: " + exhausted);
            }
        }
    }

    private static void measure(int scale) {
        SavePipelineFixture.World world = SavePipelineFixture.world(scale);
        WorldSimulation simulation = simulation(world);
        SimulationSnapshot snapshot = simulation.captureSnapshot();
        int rounds = scale >= 1_000_000 ? 2 : 3;
        Path directory = probeDirectory("persistence-" + scale);
        Path file = directory.resolve("simulation.dat");
        Path candidate = directory.resolve("simulation.dat.probe.prepared");
        Path fallback = directory.resolve("simulation.dat.probe.fallback");
        CodecSavePreparer preparer = new CodecSavePreparer();

        long captureNanos = bestOf(rounds, simulation::captureSnapshot);
        long captureDocumentNanos = bestOf(rounds, () -> simulation.captureSnapshot().document());

        try (SimulationPersistenceService service = service(file, preparer)) {
            long requestNanos = bestOf(rounds, () -> service.request(simulation.captureSnapshot()));

            // A full preparation, on this thread, through the production path: what the worker does and
            // what the fallback does.
            long prepareNanos = bestOf(rounds, () -> prepare(preparer, snapshot, candidate));

            long promoteNanos = Long.MAX_VALUE;
            for (int round = 0; round < rounds; round++) {
                service.request(simulation.captureSnapshot());
                await("the worker must prepare the required generation",
                        () -> service.state().prepared() >= service.state().requested());
                long start = System.nanoTime();
                assertEquals(Commit.PROMOTED, service.commitForFlush(),
                        "a prepared generation must be promoted, or this row is not a promotion");
                promoteNanos = Math.min(promoteNanos, System.nanoTime() - start);
            }
            assertEquals(service.state().promotions(), rounds,
                    "every measured round must have been a promotion and not a fallback");

            // The fallback branch, through the service: the worker is held out of the way so the flush
            // has nothing fresh and has to do the work itself, with the real preparer.
            boolean fallbackMeasured = false;
            long fallbackNanos = 0L;
            if (scale <= 100_000) {
                CountDownLatch held = new CountDownLatch(1);
                try (SimulationPersistenceService gated = new SimulationPersistenceService(file,
                        (state, path) -> {
                            if (Thread.currentThread().getName().contains("citystates-persistence")) {
                                await("the test must release the held worker", () -> held.getCount() == 0L);
                            }
                            preparer.prepare(state, path);
                        }, (message, cause) -> {
                            throw new AssertionError("persistence reported a failure: " + message, cause);
                        })) {
                    gated.request(snapshot);
                    long start = System.nanoTime();
                    assertEquals(Commit.SYNCHRONOUS, gated.commitForFlush(),
                            "a flush with nothing fresh must prepare the required generation itself");
                    fallbackNanos = System.nanoTime() - start;
                    fallbackMeasured = true;
                    held.countDown();
                }
            }
            long fallbackStepsNanos = bestOf(rounds, () -> prepare(preparer, snapshot, fallback));
            long fallbackRenameNanos = Long.MAX_VALUE;
            boolean fallbackAtomic = false;
            for (int round = 0; round < rounds; round++) {
                prepare(preparer, snapshot, fallback);
                long start = System.nanoTime();
                fallbackAtomic = promote(fallback, file);
                fallbackRenameNanos = Math.min(fallbackRenameNanos, System.nanoTime() - start);
            }

            assertEquals(snapshot.document(), decode(file),
                    "the file the production path committed must decode to the world that prepared it");
            System.out.printf(Locale.ROOT,
                    "prepared-persistence scale=%d records=%d capture=%.1fus captureAndDocument=%.1fms "
                            + "request=%.1fus handoffOnly=%.2fus prepareFile=%.1fms promote=%.1fus "
                            + "fallbackPrepare=%.1fms fallbackRename=%.1fus fallbackAtomic=%s "
                            + "fallbackThroughService=%s fallbackService=%.1fms "
                            + "requests=%d promotions=%d fallbacks=%d%n",
                    scale, snapshot.records(), micros(captureNanos), millis(captureDocumentNanos),
                    micros(requestNanos), micros(requestNanos - captureNanos), millis(prepareNanos),
                    micros(promoteNanos), millis(fallbackStepsNanos), micros(fallbackRenameNanos),
                    fallbackAtomic, fallbackMeasured, millis(fallbackNanos),
                    service.state().requested(), service.state().promotions(),
                    service.state().fallbacks());
        }
    }

    /**
     * The frozen generation is the world's, and the service's promotion is what the format expects.
     *
     * <p>These assertions are not decoration: every number above would be a number for a save that does
     * not work if the capture were not the world's own state or the promoted file did not decode. They
     * are asserted once, at the smallest configured scale, rather than inside every timing loop.
     */
    @Test
    void theMeasuredPathIsTheProductionPath() {
        SavePipelineFixture.World world = SavePipelineFixture.world(200);
        WorldSimulation simulation = simulation(world);
        SimulationSnapshot snapshot = simulation.captureSnapshot();
        assertTrue(snapshot.records() > 0, "an empty generation would measure nothing");
        assertSame(simulation.persons().all(), snapshot.people(),
                "a capture must hand over the list the world holds, not a copy of it");
        assertEquals(simulation.tickCount(), snapshot.tick());

        Path directory = probeDirectory("persistence-fixture");
        Path file = directory.resolve("simulation.dat");
        try (SimulationPersistenceService service = service(file, new CodecSavePreparer())) {
            service.request(snapshot);
            await("the generation must be prepared", () -> service.state().prepared() >= 1L);
            assertEquals(Commit.PROMOTED, service.commitForFlush());
            assertEquals(snapshot.document(), decode(file));
            assertEquals(Commit.ALREADY_DURABLE, service.commitForFlush(),
                    "the measured path must not write the file a second time for one generation");
        }
    }

    private static WorldSimulation simulation(SavePipelineFixture.World world) {
        WorldSimulation simulation = new WorldSimulation(new SimulationContext(
                SimulationTime.of(SavePipelineFixture.TICK), NO_WORLD,
                Settlements.restore(world.settlements()), WorldHistory.restore(world.history()),
                new SimulationRandom(SimulationData.DEFAULT_SEED), Persons.restore(world.people()),
                Buildings.restore(world.buildings()), Households.restore(world.households())),
                List.of());
        simulation.restoreTick(SavePipelineFixture.TICK);
        return simulation;
    }

    private static SimulationPersistenceService service(Path file, SavePreparer preparer) {
        return new SimulationPersistenceService(file, preparer, (message, cause) -> {
            throw new AssertionError("persistence reported a failure: " + message, cause);
        });
    }

    private static SimulationData decode(Path file) {
        try {
            return SimulationDataCodec.CODEC.parse(net.minecraft.nbt.NbtOps.INSTANCE,
                    net.minecraft.nbt.NbtIo.readCompressed(file,
                            net.minecraft.nbt.NbtAccounter.unlimitedHeap()).getCompound("data")
                            .orElseThrow()).getOrThrow();
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }

    private static void prepare(SavePreparer preparer, SimulationSnapshot snapshot, Path candidate) {
        try {
            preparer.prepare(snapshot, candidate);
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }

    /** The rename a promotion performs, returning whether the filesystem supported an atomic move. */
    private static boolean promote(Path candidate, Path file) {
        try {
            Files.move(candidate, file, StandardCopyOption.ATOMIC_MOVE);
            return true;
        } catch (AtomicMoveNotSupportedException unsupported) {
            try {
                Files.move(candidate, file, StandardCopyOption.REPLACE_EXISTING);
                return false;
            } catch (IOException failed) {
                throw new UncheckedIOException(failed);
            }
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }

    private static Path probeDirectory(String name) {
        Path directory = Path.of("build", "tmp", "save-pipeline-probe", name);
        try {
            Files.createDirectories(directory);
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
        return directory;
    }

    private static long bestOf(int rounds, Runnable work) {
        long best = Long.MAX_VALUE;
        for (int round = 0; round < rounds; round++) {
            long start = System.nanoTime();
            work.run();
            best = Math.min(best, System.nanoTime() - start);
        }
        return best;
    }

    private static void await(String message, BooleanSupplier condition) {
        long deadline = System.nanoTime() + 300_000_000_000L;
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("timed out waiting: " + message);
            }
            Thread.onSpinWait();
        }
    }

    private static int[] scales() {
        String configured = System.getProperty(SCALE_PROPERTY);
        if (configured == null || configured.isBlank()) {
            return DEFAULT_SCALES;
        }
        String[] parts = configured.split(",");
        int[] scales = new int[parts.length];
        for (int index = 0; index < parts.length; index++) {
            scales[index] = Integer.parseInt(parts[index].strip());
        }
        return scales;
    }

    private static double millis(long nanos) {
        return nanos / 1_000_000.0;
    }

    private static double micros(long nanos) {
        return nanos / 1_000.0;
    }

    /** The simulation must never read the Minecraft world, so any read here fails the harness. */
    private static final WorldView NO_WORLD = new WorldView() {
        @Override
        public long worldGameTime() {
            throw new AssertionError("the simulation must not read the Minecraft clock");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("the simulation must not inspect or load chunks");
        }
    };
}
