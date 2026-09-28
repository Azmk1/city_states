package com.citystates.simulation.person;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
import com.citystates.simulation.history.PersonBorn;
import com.citystates.simulation.history.SettlementFounded;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** No threshold or benchmark dependency: prints observations for docs/PERFORMANCE.md. */
class MeasureBirthCostTest {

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
            throw new AssertionError("a birth must not read game time");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("a birth must not inspect or load chunks");
        }
    };

    /**
     * One birth, both person-side commit paths, its parts, its refusals, and the save/reload of the
     * world it produced.
     *
     * <p>Every mutation figure is the best of {@value #ROUNDS} warmed rounds on freshly restored
     * state, because the collections are copy-on-write: a second mutation on the same collection
     * would pay for copying the first. Measuring both the focused person commit
     * ({@code createBorn}) and the composition it replaced (create, then one assignment per parent)
     * in the same run is deliberate — the before figures stay re-derivable rather than only
     * remembered.
     */
    @Test
    void measureOneBirthAtRepresentativeWorldSizes() {
        // Warm the paths once on a tiny world so the first measured size is not the first run.
        birthIn(freshWorld(100));

        for (int size : List.of(1_000, 10_000, 100_000)) {
            List<Person> population = population(size);
            List<Household> households = households(size);

            long personCommitNanos = Long.MAX_VALUE;
            long personCommitAlloc = -1L;
            Person committed = null;
            long oldPersonPathNanos = Long.MAX_VALUE;
            long oldPersonPathAlloc = -1L;
            for (int round = 0; round < ROUNDS; round++) {
                Persons people = Persons.restore(population);
                long before = allocatedBytes();
                long start = System.nanoTime();
                Person created = people.createBorn(Optional.of("New"), AQUILEIA, SimulationTime.of(NOW),
                        List.of(PersonId.of(1L), PersonId.of(2L)), Optional.empty());
                long nanos = System.nanoTime() - start;
                long alloc = allocatedSince(before);
                if (nanos < personCommitNanos) {
                    personCommitNanos = nanos;
                    personCommitAlloc = alloc;
                    committed = created;
                }

                Persons composed = Persons.restore(population);
                long composedBefore = allocatedBytes();
                long composedStart = System.nanoTime();
                Person stepwise = composed.create("New", AQUILEIA, SimulationTime.of(NOW), Optional.empty());
                composed.assignParent(stepwise.id(), PersonId.of(1L));
                composed.assignParent(stepwise.id(), PersonId.of(2L));
                long composedNanos = System.nanoTime() - composedStart;
                long composedAlloc = allocatedSince(composedBefore);
                if (composedNanos < oldPersonPathNanos) {
                    oldPersonPathNanos = composedNanos;
                    oldPersonPathAlloc = composedAlloc;
                }
            }

            long householdCommitNanos = Long.MAX_VALUE;
            for (int round = 0; round < ROUNDS; round++) {
                Households joined = Households.restore(households);
                long start = System.nanoTime();
                joined.addMember(HouseholdId.of(1L), PersonId.of(size));
                long nanos = System.nanoTime() - start;
                if (nanos < householdCommitNanos) {
                    householdCommitNanos = nanos;
                }
            }

            long historyAppendNanos = Long.MAX_VALUE;
            for (int round = 0; round < ROUNDS; round++) {
                WorldHistory history = WorldHistory.empty();
                history.record(new SettlementFounded(SimulationTime.ZERO, settlement()));
                long start = System.nanoTime();
                for (int i = 0; i < APPENDS_PER_ROUND; i++) {
                    history.record(birthFact(committed));
                }
                long perAppend = (System.nanoTime() - start) / APPENDS_PER_ROUND;
                if (perAppend < historyAppendNanos) {
                    historyAppendNanos = perAppend;
                }
            }

            long birthNanos = Long.MAX_VALUE;
            long birthAlloc = -1L;
            Person born = null;
            WorldSimulation bornWorld = null;
            for (int round = 0; round < ROUNDS; round++) {
                WorldSimulation world = freshWorld(size);
                long before = allocatedBytes();
                long start = System.nanoTime();
                Person candidate = birthIn(world);
                long nanos = System.nanoTime() - start;
                long alloc = allocatedSince(before);
                if (nanos < birthNanos) {
                    birthNanos = nanos;
                    birthAlloc = alloc;
                    born = candidate;
                    bornWorld = world;
                }
            }

            long refusalNanos = Long.MAX_VALUE;
            for (int round = 0; round < ROUNDS; round++) {
                WorldSimulation world = freshWorld(size);
                long start = System.nanoTime();
                try {
                    world.birthPerson("Refused", Optional.empty(),  PersonId.of(1L), PersonId.of(1L), HouseholdId.of(1L));
                    throw new AssertionError("a birth naming one parent twice must be refused");
                } catch (IllegalArgumentException expected) {
                    // The refusal is the measurement.
                }
                long nanos = System.nanoTime() - start;
                if (nanos < refusalNanos) {
                    refusalNanos = nanos;
                }
                assertEquals(size, world.persons().size(), "a refused birth writes no person");
                assertEquals(1, world.history().size(), "a refused birth appends no fact");
            }

            SimulationData data = savedData(bornWorld, settlement());
            long validateNanos = Long.MAX_VALUE;
            long reloadNanos = Long.MAX_VALUE;
            for (int round = 0; round < ROUNDS; round++) {
                long validateStart = System.nanoTime();
                new SimulationData(SimulationData.CURRENT_VERSION, NOW, SimulationData.DEFAULT_SEED,
                        data.settlements(), data.people(), data.buildings(), data.households(),
                        data.history());
                validateNanos = Math.min(validateNanos, System.nanoTime() - validateStart);

                long reloadStart = System.nanoTime();
                Persons restoredPeople = Persons.restore(data.people());
                Households restoredHouseholds = Households.restore(data.households());
                WorldHistory restoredHistory = WorldHistory.restore(data.history());
                reloadNanos = Math.min(reloadNanos, System.nanoTime() - reloadStart);

                assertEquals(size + 1, restoredPeople.size());
                assertEquals(born, restoredPeople.find(born.id()).orElseThrow());
                assertEquals(Optional.of(SimulationTime.of(NOW)),
                        restoredPeople.find(born.id()).orElseThrow().birthAt());
                assertEquals(Optional.of(HouseholdId.of(1L)),
                        restoredHouseholds.householdOf(born.id()).map(Household::id));
                assertEquals(2, restoredHistory.size());
                assertEquals(PersonBorn.class, restoredHistory.all().get(1).getClass());
            }

            // The identities are asserted, not assumed: a timing harness that silently measured a
            // refused or different transaction would be worse than no harness.
            assertEquals(size + 1, bornWorld.persons().size());
            assertEquals(born, bornWorld.persons().find(born.id()).orElseThrow());
            assertEquals(Optional.of(SimulationTime.of(NOW)), born.birthAt());
            assertEquals(List.of(PersonId.of(1L), PersonId.of(2L)), born.parents(),
                    "both parent links are present in order on the committed record");
            assertEquals(Optional.of(HouseholdId.of(1L)),
                    bornWorld.householdOf(born.id()).map(Household::id));
            assertEquals(2, bornWorld.history().size());
            assertEquals(PersonBorn.class, bornWorld.history().all().get(1).getClass());
            assertTrue(ALLOCATION_BEAN == null || birthAlloc > 0L,
                    "an available allocation bean must report a positive birth cost");

            System.out.printf("birth n=%d personCommit=%.3fms oldPersonPath=%.3fms householdCommit=%.3fms "
                            + "historyAppend=%.2fus birthTxn=%.3fms refusal=%.2fus validate=%.3fms "
                            + "reload=%.3fms personCommitAlloc=%s oldPersonPathAlloc=%s birthAlloc=%s%n",
                    size, personCommitNanos / 1_000_000.0, oldPersonPathNanos / 1_000_000.0,
                    householdCommitNanos / 1_000_000.0, historyAppendNanos / 1_000.0,
                    birthNanos / 1_000_000.0, refusalNanos / 1_000.0, validateNanos / 1_000_000.0,
                    reloadNanos / 1_000_000.0, mebibytes(personCommitAlloc),
                    mebibytes(oldPersonPathAlloc), mebibytes(birthAlloc));
        }
    }

    /** One real birth, with the world state that makes it possible. Never timed in isolation. */
    private static Person birthIn(WorldSimulation world) {
        return world.birthPerson("Giulia", Optional.empty(),  PersonId.of(1L), PersonId.of(2L), HouseholdId.of(1L));
    }

    private static WorldSimulation freshWorld(int size) {
        Settlement settlement = settlement();
        WorldHistory history = WorldHistory.empty();
        history.record(new SettlementFounded(SimulationTime.ZERO, settlement));
        return new WorldSimulation(
                new SimulationContext(SimulationTime.of(NOW), NO_WORLD,
                        Settlements.restore(List.of(settlement)), history,
                        new SimulationRandom(SimulationData.DEFAULT_SEED),
                        Persons.restore(population(size)), Buildings.empty(),
                        Households.restore(households(size))),
                List.of());
    }

    private static SimulationData savedData(WorldSimulation world, Settlement settlement) {
        return new SimulationData(SimulationData.CURRENT_VERSION, world.tickCount(),
                world.randomSeed(), List.of(settlement), world.persons().all(), List.of(),
                world.households().all(), world.history().all());
    }

    /** A birth fact for a person whose stored birth time agrees with it, as the codec would see. */
    private static HistoricalFact birthFact(Person person) {
        return new PersonBorn(SimulationTime.of(NOW), person);
    }

    private static List<Person> population(int size) {
        List<Person> people = new ArrayList<>(size);
        for (long id = 1L; id <= (long) size; id++) {
            people.add(new Person(PersonId.of(id), "P" + id, AQUILEIA, true, 0L, false));
        }
        return List.copyOf(people);
    }

    /** Groups of ten, leaving the last ten people free so a membership can actually be added. */
    private static List<Household> households(int size) {
        List<Household> households = new ArrayList<>();
        for (long first = 1L; first <= size - 10L; first += 10L) {
            List<PersonId> members = new ArrayList<>(10);
            for (long id = first; id < first + 10L; id++) {
                members.add(PersonId.of(id));
            }
            households.add(new Household(HouseholdId.of(households.size() + 1L), AQUILEIA,
                    List.copyOf(members), Optional.empty()));
        }
        return List.copyOf(households);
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
