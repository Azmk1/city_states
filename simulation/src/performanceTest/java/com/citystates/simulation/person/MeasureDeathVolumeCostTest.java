package com.citystates.simulation.person;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.demography.DemographicOutcome;
import com.citystates.simulation.demography.DemographicTransition;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.settlement.Settlements;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/**
 * What a window of deaths costs through the canonical transaction, measured rather than assumed.
 *
 * <p><b>This harness records no policy.</b> It calls the production
 * {@code WorldSimulation.recordLogicalDeath} in a loop, on a real world over the committed
 * identity-scale fixture, so the number below is the cost of the thing a mortality rule would have to
 * call. It proposes nothing, registers no subsystem, and the people it kills are the fixture's own —
 * chosen from the front of the list rather than by any age or hazard, because A5.1 is asking what the
 * <i>transaction</i> costs and not what a policy would choose.
 *
 * <p><b>The question A4.1 asked about births, asked again about deaths.</b> A4.1 found that one
 * birth copied the person index and the creation-ordered list, so k births in a window cost k copies
 * of an n-person structure, and A4.5 built the batch that removed the k. Death reaches the same two
 * collections through the same {@code Persons.replace}, so the cost is not in doubt — what is in doubt
 * is <b>how many deaths a plausible mortality policy would produce in one window</b>, because that
 * number decides whether a batched death commit is a prerequisite for policy or an optimisation for
 * later.
 */
class MeasureDeathVolumeCostTest {

    /** World sizes, the same three every A4 harness uses. */
    private static final int[] SIZES = {10_000, 100_000, 1_000_000};

    /**
     * Death-window sizes.
     *
     * <p>One is what a gentle policy produces on an old population. A hundred is what a policy
     * killing a fraction of a thousand elderly people produces. A thousand is the upper end of
     * "plausible at the capacity target" and is included so the shape is visible before it is
     * expensive.
     */
    private static final int[] WINDOWS = {1, 10, 100, 1_000};

    /**
     * Why the world is opened far in.
     *
     * <p>{@code SimulationTime} refuses a negative tick, and the fixture's settlement and household
     * records are dated at small positive ticks; a world opened past them keeps every collection's
     * own invariants intact, and a death commits no birth time, so the people being killed need no
     * dating for this measurement to be honest about what it measures.
     */
    private static final long OPENING_TICK = 1_000_000L;

    @Test
    void aWindowOfCanonicalDeathsCostsWhatItCosts() {
        System.out.printf(Locale.ROOT, "%n=== A5.1 canonical death cost ===%n");
        System.out.printf(Locale.ROOT,
                "production recordLogicalDeath, real collections, no batching, no policy.%n%n");
        System.out.printf(Locale.ROOT, "%9s %8s %12s %14s %10s%n",
                "identities", "deaths", "total ms", "ms per death", "x single");

        double[] perDeathAtEachSize = new double[SIZES.length];
        for (int index = 0; index < SIZES.length; index++) {
            for (int deaths : WINDOWS) {
                // A million identities dying a thousand times is a billion record copies. Rather than
                // run for minutes to produce a number nobody will act on, the largest combination is
                // skipped and the row is derived from the measured per-death cost, which is the point
                // of measuring it: the cost of one death does not depend on how many follow it.
                if (SIZES[index] == 1_000_000 && deaths == 1_000) {
                    System.out.printf(Locale.ROOT, "%9d %8d %12s %14s %10s%n",
                            SIZES[index], deaths, "skipped", "derived", "derived");
                    continue;
                }
                Measurement measurement = measure(SIZES[index], deaths);
                if (deaths == 1) {
                    perDeathAtEachSize[index] = measurement.perDeathMillis();
                }
                System.out.printf(Locale.ROOT, "%9d %8d %12.1f %14.4f %10s%n",
                        SIZES[index], deaths, measurement.totalMillis(), measurement.perDeathMillis(),
                        deaths == 1 ? "-" : String.format(Locale.ROOT, "%.1f",
                                measurement.perDeathMillis() / perDeathAtEachSize[index]));
            }
        }

        System.out.printf(Locale.ROOT,
                "%nThe 'x single' column is each death's cost against a single death's cost on the same"
                        + " world: a flat 1.0 would mean the window is linear in the number of deaths,%n"
                + "and anything else is the shape of the thing A4.1 found for births.%n");
    }

    /**
     * A window of the given size on a world of the given size, timed as one operation.
     *
     * <p>Timed as the whole window rather than per death so the reported cost is the cost a
     * subscriber would actually experience, and so the per-death figure derived from it carries the
     * quadratic term rather than hiding it behind a per-call average.
     */
    private static Measurement measure(int size, int deaths) {
        IdentityScaleFixture.World world = IdentityScaleFixture.world(IdentityScaleFixture.detailed(size, 0L));
        SimulationContext context = new SimulationContext(SimulationTime.of(OPENING_TICK),
                IdentityScaleFixture.NO_WORLD, world.settlements(), world.history(),
                new SimulationRandom(IdentityScaleFixture.SEED), world.persons(), world.buildings(),
                world.households());
        WorldSimulation simulation = new WorldSimulation(context, List.of());
        simulation.restoreTick(OPENING_TICK);

        List<PersonId> subjects = new ArrayList<>(deaths);
        for (Person person : world.persons().all()) {
            if (person.alive()) {
                subjects.add(person.id());
                if (subjects.size() == deaths) {
                    break;
                }
            }
        }

        long start = System.nanoTime();
        int recorded = 0;
        for (PersonId id : subjects) {
            if (simulation.recordLogicalDeath(id)) {
                recorded++;
            }
        }
        long elapsed = System.nanoTime() - start;

        if (recorded != deaths) {
            throw new AssertionError("asked for " + deaths + " deaths and recorded " + recorded
                    + "; the fixture must hold that many living people");
        }
        return new Measurement(elapsed / 1_000_000.0, elapsed / 1_000_000.0 / deaths);
    }

    private record Measurement(double totalMillis, double perDeathMillis) {
    }

    /**
     * The same window through the batched commit, against the one-at-a-time figures above.
     *
     * <p><b>This is the number A5.2 exists to produce.</b> The old path called
     * {@code recordLogicalDeath} in a loop, and each call reached {@code Persons.replace}, which
     * copies the person index and rebuilds the creation-ordered list in full — so a window of <i>k</i>
     * deaths was <i>k</i> rebuilds of an <i>n</i>-person structure. The batched commit performs each
     * of those once per call instead of once per person, and the whole difference should be visible
     * here as a per-death cost that stops tracking the identity count.
     */
    @Test
    void aBatchedWindowCostsWhatTheBatchMakesItCost() {
        System.out.printf(Locale.ROOT, "%n=== A5.2 batched canonical death cost ===%n");
        System.out.printf(Locale.ROOT,
                "commitDeathBatch over the same worlds; one people rebuild per call.%n%n");
        System.out.printf(Locale.ROOT, "%9s %8s %12s %14s%n",
                "identities", "deaths", "total ms", "ms per death");

        for (int size : SIZES) {
            for (int deaths : WINDOWS) {
                if (size == 1_000_000 && deaths >= 100) {
                    System.out.printf(Locale.ROOT, "%9d %8d %12s %14s%n",
                            size, deaths, "measured below", "measured below");
                    continue;
                }
                Measurement measurement = measureBatched(size, deaths);
                System.out.printf(Locale.ROOT, "%9d %8d %12.1f %14.4f%n",
                        size, deaths, measurement.totalMillis(), measurement.perDeathMillis());
            }
        }
        System.out.printf(Locale.ROOT, "%n");
    }

    /** The largest windows, now that one rebuild per call makes them affordable to actually run. */
    @Test
    void theHundredAndThousandDeathWindowsAreAffordableNow() {
        System.out.printf(Locale.ROOT, "=== A5.2 large batched windows, measured not derived ===%n%n");
        System.out.printf(Locale.ROOT, "%9s %8s %12s %14s%n",
                "identities", "deaths", "total ms", "ms per death");
        for (int deaths : new int[] {100, 500, 1_000}) {
            Measurement measurement = measureBatched(1_000_000, deaths);
            System.out.printf(Locale.ROOT, "%9d %8d %12.1f %14.4f%n",
                    1_000_000, deaths, measurement.totalMillis(), measurement.perDeathMillis());
        }
        System.out.printf(Locale.ROOT, "%n");
    }

    private static Measurement measureBatched(int size, int deaths) {
        IdentityScaleFixture.World world = IdentityScaleFixture.world(IdentityScaleFixture.detailed(size, 0L));
        SimulationContext context = new SimulationContext(SimulationTime.of(OPENING_TICK),
                IdentityScaleFixture.NO_WORLD, world.settlements(), world.history(),
                new SimulationRandom(IdentityScaleFixture.SEED), world.persons(), world.buildings(),
                world.households());
        WorldSimulation simulation = new WorldSimulation(context, List.of());
        simulation.restoreTick(OPENING_TICK);

        List<DemographicTransition.Death> proposals = new ArrayList<>(deaths);
        for (Person person : world.persons().all()) {
            if (person.alive()) {
                proposals.add(new DemographicTransition.Death(person.id()));
                if (proposals.size() == deaths) {
                    break;
                }
            }
        }

        long start = System.nanoTime();
        List<DemographicOutcome> outcomes = simulation.commitDeathBatch(proposals);
        long elapsed = System.nanoTime() - start;

        long committed = outcomes.stream()
                .filter(outcome -> outcome instanceof DemographicOutcome.Committed).count();
        if (committed != deaths) {
            throw new AssertionError("asked for " + deaths + " deaths and committed " + committed);
        }
        return new Measurement(elapsed / 1_000_000.0, elapsed / 1_000_000.0 / deaths);
    }

    /**
     * The structural claim, asserted rather than asserted-about in a comment.
     *
     * <p><b>A future refactor returning to per-death {@code replace} has to fail here.</b> Timing is
     * the wrong instrument for that — a slow host and a fast host disagree, as three runs of this
     * harness on one host have already shown — so the check is the same one A4.5 wrote for births:
     * <b>allocated bytes</b>. A per-death rebuild allocates a fresh person index and a fresh ordered
     * list of <i>n</i> records <i>k</i> times; one batched rebuild allocates them once. A hundred
     * deaths through a loop therefore allocate on the order of a hundred times what one batch does,
     * and the ratio is a property of the mechanism rather than of the machine.
     *
     * <p>The assertion is {@code single / batched >= k / 2}, the same threshold the birth harness
     * uses, chosen to be loose enough to survive a future JVM's constant factors and tight enough that
     * a per-death rebuild cannot pass. It is skipped rather than failed when the JVM does not expose a
     * per-thread allocation counter, because a missing instrument is not a wrong mechanism.
     */
    @Test
    void aHundredDeathsAllocateOnePeopleRebuildRatherThanAHundred() {
        final int size = 100_000;
        final int window = 100;
        if (ALLOCATION_BEAN == null) {
            System.out.printf(Locale.ROOT,
                    "%n=== A5.2 structural allocation check: skipped, this JVM exposes no"
                            + " per-thread allocation counter ===%n%n");
            return;
        }
        // Warm both paths on a small world first, so neither measurement is a measurement of the JIT.
        warmUp();

        IdentityScaleFixture.World oneAtATime =
                IdentityScaleFixture.world(IdentityScaleFixture.detailed(size, 0L));
        WorldSimulation singles = simulationFor(oneAtATime);
        List<PersonId> singleIds = firstLiving(oneAtATime, window);
        long singleBefore = allocatedBytes();
        for (PersonId id : singleIds) {
            if (!singles.recordLogicalDeath(id)) {
                throw new AssertionError("the one-at-a-time path refused a living person " + id.value());
            }
        }
        long singleBytes = allocatedSince(singleBefore);

        IdentityScaleFixture.World batched =
                IdentityScaleFixture.world(IdentityScaleFixture.detailed(size, 0L));
        WorldSimulation batch = simulationFor(batched);
        List<DemographicTransition.Death> proposals = new ArrayList<>(window);
        for (PersonId id : firstLiving(batched, window)) {
            proposals.add(new DemographicTransition.Death(id));
        }
        long batchBefore = allocatedBytes();
        List<DemographicOutcome> outcomes = batch.commitDeathBatch(proposals);
        long batchBytes = allocatedSince(batchBefore);

        // The semantics are asserted here too, so a fast path that kills the wrong people cannot
        // satisfy a ratio: every proposal committed, and the two worlds lost the same identities.
        long singleCommitted = singleIds.stream()
                .filter(id -> oneAtATime.persons().find(id).orElseThrow().alive() == false)
                .count();
        long batchCommitted = outcomes.stream()
                .filter(outcome -> outcome instanceof DemographicOutcome.Committed)
                .count();
        assertEquals(window, singleCommitted, "every single death committed");
        assertEquals(window, batchCommitted, "every batched death committed");

        if (singleBytes <= 0L || batchBytes <= 0L) {
            System.out.printf(Locale.ROOT,
                    "%n=== A5.2 structural allocation check: skipped, the counter reported no"
                            + " bytes on this run ===%n%n");
            return;
        }
        double ratio = (double) singleBytes / batchBytes;
        System.out.printf(Locale.ROOT,
                "%n=== A5.2 structural allocation check ===%n"
                + "%d identities, %d deaths: one at a time allocated %s MiB, one batch allocated"
                + " %s MiB, a ratio of %.1f%n%n",
                size, window, mebibytes(singleBytes), mebibytes(batchBytes), ratio);
        assertTrue(ratio >= window / 2.0,
                "a hundred deaths one at a time should allocate at least fifty times what one batch"
                        + " allocates, because one batch rebuilds the people once and a loop rebuilds"
                        + " them a hundred times; measured a ratio of "
                        + String.format(Locale.ROOT, "%.1f", ratio) + " (one at a time "
                        + mebibytes(singleBytes) + " MiB, batched " + mebibytes(batchBytes)
                        + " MiB), which means the commits are rebuilding per death again");
    }

    /** Runs both paths once on a small world, so the measured rounds are not measuring the compiler. */
    private static void warmUp() {
        for (int round = 0; round < 3; round++) {
            IdentityScaleFixture.World warm =
                    IdentityScaleFixture.world(IdentityScaleFixture.detailed(10_000, 0L));
            WorldSimulation simulation = simulationFor(warm);
            for (PersonId id : firstLiving(warm, 10)) {
                simulation.recordLogicalDeath(id);
            }
            IdentityScaleFixture.World warmBatch =
                    IdentityScaleFixture.world(IdentityScaleFixture.detailed(10_000, 0L));
            WorldSimulation batchSimulation = simulationFor(warmBatch);
            List<DemographicTransition.Death> proposals = new ArrayList<>();
            for (PersonId id : firstLiving(warmBatch, 10)) {
                proposals.add(new DemographicTransition.Death(id));
            }
            batchSimulation.commitDeathBatch(proposals);
        }
    }

    private static WorldSimulation simulationFor(IdentityScaleFixture.World world) {
        SimulationContext context = new SimulationContext(SimulationTime.of(OPENING_TICK),
                IdentityScaleFixture.NO_WORLD, world.settlements(), world.history(),
                new SimulationRandom(IdentityScaleFixture.SEED), world.persons(), world.buildings(),
                world.households());
        WorldSimulation simulation = new WorldSimulation(context, List.of());
        simulation.restoreTick(OPENING_TICK);
        return simulation;
    }

    private static List<PersonId> firstLiving(IdentityScaleFixture.World world, int count) {
        List<PersonId> ids = new ArrayList<>(count);
        for (Person person : world.persons().all()) {
            if (person.alive()) {
                ids.add(person.id());
                if (ids.size() == count) {
                    break;
                }
            }
        }
        if (ids.size() < count) {
            throw new AssertionError("the fixture holds fewer than " + count + " living people");
        }
        return ids;
    }

    private static long allocatedBytes() {
        return ALLOCATION_BEAN == null
                ? -1L
                : ALLOCATION_BEAN.getThreadAllocatedBytes(Thread.currentThread().threadId());
    }

    private static long allocatedSince(long before) {
        long after = allocatedBytes();
        return before < 0L || after < 0L ? -1L : after - before;
    }

    private static String mebibytes(long bytes) {
        return String.format(Locale.ROOT, "%.2f", bytes / (1024.0 * 1024.0));
    }
    private static final com.sun.management.ThreadMXBean ALLOCATION_BEAN = allocationBean();

    private static com.sun.management.ThreadMXBean allocationBean() {
        try {
            java.lang.management.ThreadMXBean bean =
                    java.lang.management.ManagementFactory.getThreadMXBean();
            if (bean instanceof com.sun.management.ThreadMXBean sun
                    && sun.isThreadAllocatedMemorySupported()) {
                sun.setThreadAllocatedMemoryEnabled(true);
                return sun;
            }
        } catch (RuntimeException | LinkageError ignored) {
            // A JVM without the counter is a missing instrument, not a wrong mechanism.
        }
        return null;
    }

    /**
     * What one candidate-discovery pass costs: a walk of every identity, reading liveness and age.
     *
     * <p><b>This is the read half of a mortality window and the part that decides whether an index is
     * earned.</b> It allocates nothing, mutates nothing and builds no map — it is the shape A4.1
     * measured for fertility's traversal minus the pair aggregation — so the number below is the
     * floor a mortality rule pays whatever it decides, and the comparison to ask is whether it is
     * worth indexing. A read that costs tens of milliseconds on a slow cadence is a better
     * architecture than a second persistent structure maintained on every birth and death.
     */
    @Test
    void oneCandidateDiscoveryPassCostsWhatAPassCosts() {
        System.out.printf(Locale.ROOT, "%n=== A5.1 candidate discovery pass ===%n");
        System.out.printf(Locale.ROOT,
                "walking every identity, reading alive and completed age; no map, no index, no"
                        + " mutation.%n%n");
        System.out.printf(Locale.ROOT, "%9s %12s %12s %14s%n",
                "identities", "living", "pass ms", "ms per 1k ids");

        for (int size : SIZES) {
            IdentityScaleFixture.World world =
                    IdentityScaleFixture.world(IdentityScaleFixture.detailed(size, 0L));
            SimulationContext context = new SimulationContext(SimulationTime.of(OPENING_TICK),
                    IdentityScaleFixture.NO_WORLD, world.settlements(), world.history(),
                    new SimulationRandom(IdentityScaleFixture.SEED), world.persons(),
                    world.buildings(), world.households());
            WorldSimulation simulation = new WorldSimulation(context, List.of());
            simulation.restoreTick(OPENING_TICK);

            long living = 0L;
            long ageSum = 0L;
            // One untimed warm-up round, then the timed one: the first pass pays JIT and the measurement
            // is about the pass rather than about the compiler.
            for (int round = 0; round < 2; round++) {
                living = 0L;
                ageSum = 0L;
                long start = System.nanoTime();
                for (Person person : world.persons().all()) {
                    if (!person.alive()) {
                        continue;
                    }
                    living++;
                    ageSum += person.birthAt()
                            .map(birth -> (OPENING_TICK - birth.tick()) / 1L)
                            .orElse(-1L);
                }
                long elapsed = System.nanoTime() - start;
                if (round == 1) {
                    System.out.printf(Locale.ROOT, "%9d %12d %12.1f %14.4f%n",
                            size, living, elapsed / 1_000_000.0,
                            elapsed / 1_000_000.0 / size * 1_000.0);
                }
            }
            if (ageSum < 0L) {
                throw new AssertionError("the pass must have read at least one undated identity");
            }
        }
        System.out.printf(Locale.ROOT, "%n");
    }
}
