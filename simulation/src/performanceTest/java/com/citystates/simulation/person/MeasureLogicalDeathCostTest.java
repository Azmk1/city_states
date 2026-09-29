package com.citystates.simulation.person;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.history.HistoricalFact;
import com.citystates.simulation.history.PersonDied;
import com.citystates.simulation.history.SettlementFounded;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** No threshold or benchmark dependency: prints observations for docs/PERFORMANCE.md. */
class MeasureLogicalDeathCostTest {

    private static final SettlementId AQUILEIA = SettlementId.of(1L);
    private static final long NOW = 2_000L;

    /** Best of this many warmed rounds: each round restores fresh state and runs the operation once. */
    private static final int ROUNDS = 5;

    /** History appends are constant-time, so one round measures many and divides. */
    private static final int APPENDS_PER_ROUND = 1_000;

    /** Null when this JVM cannot report per-thread allocation; the figures are then printed as n/a. */
    private static final com.sun.management.ThreadMXBean ALLOCATION_BEAN = allocationBean();

    private static final WorldView NO_WORLD = new WorldView() {
        @Override
        public long worldGameTime() {
            throw new AssertionError("a logical death must not read game time");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("a logical death must not inspect or load chunks");
        }
    };

    /**
     * One logical death, the person-side commit inside it, the refused repeat and the fact append.
     *
     * <p>Every figure is the best of {@value #ROUNDS} warmed rounds on freshly restored state,
     * because the collections are copy-on-write: a second mutation on the same collection would pay
     * for copying the first. The person commit ({@code Persons.markDead}) is measured beside the
     * whole operation ({@code WorldSimulation.recordLogicalDeath}) so the fact append, which the
     * birth measurement already showed to be constant-time noise, is visible as the difference. The
     * refused repeat is measured because it is the path an operator's second command takes, and the
     * harness asserts the identities it measured: one death, one fact, a refused repeat that appends
     * nothing.
     */
    @Test
    void measureOneLogicalDeathAtRepresentativeWorldSizes() {
        // Warm the path once on a tiny world so the first measured size is not the first run.
        recordIn(freshWorld(100), PersonId.of(100L));

        for (int size : List.of(1_000, 10_000, 100_000)) {
            List<Person> population = population(size);

            long personCommitNanos = Long.MAX_VALUE;
            long personCommitAlloc = -1L;
            for (int round = 0; round < ROUNDS; round++) {
                Persons people = Persons.restore(population);
                long before = allocatedBytes();
                long start = System.nanoTime();
                Person dead = people.markDead(PersonId.of(size), SimulationTime.of(0L))
                        .orElseThrow().dead().get(0);
                long nanos = System.nanoTime() - start;
                long alloc = allocatedSince(before);
                if (nanos < personCommitNanos) {
                    personCommitNanos = nanos;
                    personCommitAlloc = alloc;
                }
                assertFalse(dead.alive());
            }

            long deathNanos = Long.MAX_VALUE;
            long deathAlloc = -1L;
            WorldSimulation deadWorld = null;
            PersonId target = PersonId.of(size);
            for (int round = 0; round < ROUNDS; round++) {
                WorldSimulation world = freshWorld(size);
                long before = allocatedBytes();
                long start = System.nanoTime();
                boolean recorded = recordIn(world, target);
                long nanos = System.nanoTime() - start;
                long alloc = allocatedSince(before);
                if (nanos < deathNanos) {
                    deathNanos = nanos;
                    deathAlloc = alloc;
                    deadWorld = world;
                }
                assertTrue(recorded, "the harness must measure an accepted death");
            }

            long repeatRefusalNanos = Long.MAX_VALUE;
            for (int round = 0; round < ROUNDS; round++) {
                WorldSimulation world = freshWorld(size);
                recordIn(world, target);
                int factsAfterDeath = world.history().size();
                long start = System.nanoTime();
                boolean repeated = world.recordLogicalDeath(target);
                long nanos = System.nanoTime() - start;
                if (nanos < repeatRefusalNanos) {
                    repeatRefusalNanos = nanos;
                }
                assertFalse(repeated, "a repeated death must be refused");
                assertEquals(factsAfterDeath, world.history().size(),
                        "a repeated death must append no fact");
            }

            // A dead snapshot for the append loop: the record itself refuses a living person in a
            // death fact, which is one more identity this harness asserts rather than assumes.
            Person deadSnapshot = new Person(PersonId.of(size), "P" + size, AQUILEIA, false, 0L, false);
            assertFalse(deadSnapshot.alive());
            long historyAppendNanos = Long.MAX_VALUE;
            for (int round = 0; round < ROUNDS; round++) {
                WorldHistory history = WorldHistory.empty();
                history.record(new SettlementFounded(SimulationTime.ZERO, settlement()));
                long start = System.nanoTime();
                for (int i = 0; i < APPENDS_PER_ROUND; i++) {
                    history.record(new PersonDied(SimulationTime.of(NOW), deadSnapshot));
                }
                long perAppend = (System.nanoTime() - start) / APPENDS_PER_ROUND;
                if (perAppend < historyAppendNanos) {
                    historyAppendNanos = perAppend;
                }
            }

            // The identities are asserted, not assumed: a timing harness that silently measured a
            // refused or different operation would be worse than no harness.
            assertEquals(size, deadWorld.persons().size(), "death retains the identity");
            Person dead = deadWorld.persons().find(target).orElseThrow();
            assertFalse(dead.alive());
            assertFalse(dead.projectionActive());
            assertEquals(0L, dead.projectionEpoch(), "no projection was involved");
            assertEquals(2, deadWorld.history().size());
            HistoricalFact fact = deadWorld.history().all().get(1);
            assertEquals(PersonDied.class, fact.getClass());
            assertEquals(SimulationTime.of(NOW), fact.at());
            assertEquals(Optional.empty(), dead.birthAt(),
                    "the developer-created person had no birth and death did not invent one");
            assertTrue(ALLOCATION_BEAN == null || deathAlloc > 0L,
                    "an available allocation bean must report a positive death cost");

            System.out.printf("logicalDeath n=%d personCommit=%.3fms deathTxn=%.3fms repeatRefusal=%.2fus "
                            + "historyAppend=%.2fus personCommitAlloc=%s deathAlloc=%s%n",
                    size, personCommitNanos / 1_000_000.0, deathNanos / 1_000_000.0,
                    repeatRefusalNanos / 1_000.0, historyAppendNanos / 1_000.0,
                    mebibytes(personCommitAlloc), mebibytes(deathAlloc));
        }
    }

    /** One real logical death. Never timed in isolation except when the caller times the call. */
    private static boolean recordIn(WorldSimulation world, PersonId target) {
        return world.recordLogicalDeath(target);
    }

    private static WorldSimulation freshWorld(int size) {
        Settlement settlement = settlement();
        WorldHistory history = WorldHistory.empty();
        history.record(new SettlementFounded(SimulationTime.ZERO, settlement));
        return new WorldSimulation(
                new SimulationContext(SimulationTime.of(NOW), NO_WORLD,
                        Settlements.restore(List.of(settlement)), history,
                        new SimulationRandom(SimulationData.DEFAULT_SEED),
                        Persons.restore(population(size)), Buildings.empty(), Households.empty()),
                List.of());
    }

    private static List<Person> population(int size) {
        List<Person> people = new ArrayList<>(size);
        for (long id = 1L; id <= (long) size; id++) {
            people.add(new Person(PersonId.of(id), "P" + id, AQUILEIA, true, 0L, false));
        }
        return List.copyOf(people);
    }

    private static Settlement settlement() {
        return new Settlement(AQUILEIA, "A", SimulationTime.ZERO, WorldPosition.overworld(0, 0));
    }

    private static String mebibytes(long bytes) {
        return bytes < 0L ? "n/a" : String.format("%.2fMiB", bytes / (1024.0 * 1024.0));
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

    private static com.sun.management.ThreadMXBean allocationBean() {
        try {
            java.lang.management.ThreadMXBean bean = java.lang.management.ManagementFactory.getThreadMXBean();
            if (bean instanceof com.sun.management.ThreadMXBean allocated) {
                if (!allocated.isThreadAllocatedMemoryEnabled()) {
                    allocated.setThreadAllocatedMemoryEnabled(true);
                }
                return allocated.isThreadAllocatedMemoryEnabled() ? allocated : null;
            }
        } catch (UnsupportedOperationException | SecurityException unavailable) {
            return null;
        }
        return null;
    }
}
