package com.citystates.simulation.person;

import static org.junit.jupiter.api.Assertions.assertEquals;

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
     * One birth, its parts, and the save/reload of the world it produced.
     *
     * <p>The parts are measured on freshly restored state, because the collections are
     * copy-on-write: measuring an operation on state that has already been mutated would charge it
     * for the previous mutation's copy. The whole transaction is measured on a fresh world, which is
     * what a running server does, and the save-side figure is the document shape a real save
     * validates.
     */
    @Test
    void measureOneBirthAtRepresentativeWorldSizes() {
        // Warm every path once on a tiny world so the figures below are compiled code.
        birthIn(freshWorld(100));

        for (int size : List.of(1_000, 10_000, 100_000)) {
            List<Person> population = population(size);
            List<Household> households = households(size);
            Settlement settlement = settlement();

            Persons creators = Persons.restore(population);
            long createStart = System.nanoTime();
            Person created = creators.create("New", AQUILEIA, SimulationTime.of(NOW));
            long createNanos = System.nanoTime() - createStart;

            Persons parents = Persons.restore(population);
            long parentStart = System.nanoTime();
            parents.assignParent(PersonId.of(1L), PersonId.of(2L));
            long parentNanos = System.nanoTime() - parentStart;

            Households joined = Households.restore(households);
            long memberStart = System.nanoTime();
            joined.addMember(HouseholdId.of(1L), PersonId.of(size));
            long memberNanos = System.nanoTime() - memberStart;

            WorldHistory history = WorldHistory.empty();
            history.record(new SettlementFounded(SimulationTime.ZERO, settlement));
            long factStart = System.nanoTime();
            history.record(birthFact(created));
            long factNanos = System.nanoTime() - factStart;

            WorldSimulation world = freshWorld(size);
            long birthStart = System.nanoTime();
            Person born = birthIn(world);
            long birthNanos = System.nanoTime() - birthStart;

            SimulationData data = savedData(world, settlement);
            long validateStart = System.nanoTime();
            new SimulationData(SimulationData.CURRENT_VERSION, NOW, SimulationData.DEFAULT_SEED,
                    data.settlements(), data.people(), data.buildings(), data.households(), data.history());
            long validateNanos = System.nanoTime() - validateStart;

            long reloadStart = System.nanoTime();
            Persons restoredPeople = Persons.restore(data.people());
            Households restoredHouseholds = Households.restore(data.households());
            WorldHistory restoredHistory = WorldHistory.restore(data.history());
            long reloadNanos = System.nanoTime() - reloadStart;

            // The identities are asserted, not assumed: a timing harness that silently measured a
            // refused transaction would be worse than no harness.
            assertEquals(size + 1, restoredPeople.size());
            assertEquals(born.id(), restoredPeople.find(born.id()).orElseThrow().id());
            assertEquals(Optional.of(SimulationTime.of(NOW)),
                    restoredPeople.find(born.id()).orElseThrow().birthAt());
            assertEquals(Optional.of(HouseholdId.of(1L)),
                    restoredHouseholds.householdOf(born.id()).map(Household::id));
            assertEquals(2, restoredHistory.size());
            assertEquals(PersonBorn.class, restoredHistory.all().get(1).getClass());

            System.out.printf("birth n=%d create=%.3fms assignParent=%.3fms addMember=%.3fms "
                            + "historyAppend=%.1fns birthTxn=%.3fms validate=%.3fms reload=%.3fms%n",
                    size, createNanos / 1_000_000.0, parentNanos / 1_000_000.0,
                    memberNanos / 1_000_000.0, factNanos / 1.0, birthNanos / 1_000_000.0,
                    validateNanos / 1_000_000.0, reloadNanos / 1_000_000.0);
        }
    }

    /** One real birth, with the world state that makes it possible. Never timed in isolation. */
    private static Person birthIn(WorldSimulation world) {
        return world.birthPerson("Giulia", PersonId.of(1L), PersonId.of(2L), HouseholdId.of(1L));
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
}
