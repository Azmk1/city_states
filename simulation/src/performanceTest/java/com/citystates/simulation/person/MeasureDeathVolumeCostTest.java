package com.citystates.simulation.person;

import com.citystates.simulation.SimulationContext;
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
