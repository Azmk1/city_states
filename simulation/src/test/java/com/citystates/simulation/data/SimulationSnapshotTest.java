package com.citystates.simulation.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.building.Building;
import com.citystates.simulation.building.BuildingId;
import com.citystates.simulation.building.BuildingProjection;
import com.citystates.simulation.building.BuildingType;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.building.Construction;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.person.Occupation;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.person.PersonLocation;
import com.citystates.simulation.person.Persons;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * A snapshot is a frozen generation, and turning one into a document is where the checking happens.
 *
 * <p>These are correctness tests, not measurements: they assert the two properties the persistence
 * architecture rests on — that a capture copies nothing and sees nothing that happens after it, and
 * that the validation a save performs is reached by {@link SimulationSnapshot#document()} rather than
 * by the capture. The cost of both is measured separately, in the performance set.
 */
class SimulationSnapshotTest {

    @Test
    void capturingCopiesNothingTheWorldIsHolding() {
        Fixture fixture = fixture();
        SimulationSnapshot snapshot = fixture.simulation.captureSnapshot();

        assertSame(fixture.world.settlements.all(), snapshot.settlements(),
                "a capture must hand over the settlement list the world holds, not a copy of it");
        assertSame(fixture.world.persons.all(), snapshot.people(),
                "a capture must hand over the people list the world holds");
        assertSame(fixture.world.buildings.all(), snapshot.buildings(),
                "a capture must hand over the building list the world holds");
        assertSame(fixture.world.households.all(), snapshot.households(),
                "a capture must hand over the household list the world holds");
        assertEquals(1, snapshot.settlements().size());
        assertEquals(2, snapshot.people().size());
        assertEquals(1, snapshot.buildings().size());
        assertEquals(1, snapshot.households().size());
        assertEquals(0, snapshot.history().size());
        assertEquals(5, snapshot.records(), "every family is counted, not only the people");
        assertEquals(fixture.simulation.tickCount(), snapshot.tick());
        assertEquals(fixture.simulation.randomSeed(), snapshot.seed());
        assertFalse(snapshot.isEmpty());
    }

    @Test
    void capturingIsBlindToEverythingThatHappensAfterwards() {
        Fixture fixture = fixture();
        SimulationSnapshot captured = fixture.simulation.captureSnapshot();
        long peopleBefore = captured.people().size();
        long historyBefore = captured.history().size();
        long settlementsBefore = captured.settlements().size();

        // A birth changes three collections at once: a person, a household's membership and history.
        fixture.simulation.birthPerson("Newborn", Optional.empty(),  fixture.first, fixture.second, fixture.household);
        fixture.simulation.creditResource(fixture.settlement, com.citystates.simulation.resource.ResourceKind.FOOD, 5L);

        SimulationSnapshot after = fixture.simulation.captureSnapshot();
        assertEquals(peopleBefore, captured.people().size(),
                "the person born after the capture must not appear in it");
        assertEquals(peopleBefore + 1L, after.people().size(),
                "and it must appear in a capture taken afterwards, or this test proves nothing");
        assertEquals(historyBefore, captured.history().size(),
                "a fact recorded after the capture must not appear in it");
        assertEquals(historyBefore + 1L, after.history().size());
        assertEquals(settlementsBefore, captured.settlements().size());
        assertFalse(captured.people().stream().anyMatch(person -> person.name().equals(Optional.of("Newborn"))),
                "the captured generation must not observe the newborn");
        assertTrue(after.people().stream().anyMatch(person -> person.name().equals(Optional.of("Newborn"))));
        assertNotEquals(captured.settlements().get(0), after.settlements().get(0),
                "the credited settlement must be a different value from the captured one");
        assertNotEquals(captured.households().get(0), after.households().get(0),
                "the household the newborn joined must be a different value");
    }

    @Test
    void theDocumentIsWhereTheCheckingHappens() {
        Fixture fixture = fixture();
        SimulationSnapshot snapshot = fixture.simulation.captureSnapshot();
        SimulationData document = snapshot.document();

        assertEquals(SimulationData.CURRENT_VERSION, document.dataVersion());
        assertEquals(snapshot.tick(), document.tick());
        assertEquals(snapshot.seed(), document.seed());
        assertEquals(snapshot.settlements(), document.settlements());
        assertEquals(snapshot.people(), document.people());
        assertEquals(snapshot.buildings(), document.buildings());
        assertEquals(snapshot.households(), document.households());
        assertEquals(snapshot.history(), document.history());
    }

    @Test
    void theDocumentRefusesAWorldTheSnapshotDidNotCheck() {
        Fixture fixture = fixture();
        // A person whose settlement is not in the same generation: exactly the kind of inconsistency a
        // capture cannot notice and a document must. Building a snapshot of it succeeds; turning that
        // snapshot into a document does not.
        Person orphan = new Person(PersonId.of(99L), "Orphan", SettlementId.of(42L), true, 0L, false,
                List.of(), Optional.empty(), Optional.empty(), PersonLocation.atSettlement(),
                Occupation.UNASSIGNED);
        List<Person> people = new ArrayList<>(fixture.world.persons.all());
        people.add(orphan);

        SimulationSnapshot inconsistent = new SimulationSnapshot(fixture.simulation.tickCount(),
                fixture.simulation.randomSeed(), fixture.world.settlements.all(), List.copyOf(people),
                fixture.world.buildings.all(), fixture.world.households.all(),
                fixture.world.history.all());

        assertThrows(IllegalArgumentException.class, inconsistent::document,
                "the document, not the capture, is where a broken generation is refused");
    }

    @Test
    void aSnapshotOfAnEmptyWorldIsEmptyAndValid() {
        SimulationSnapshot empty = new SimulationSnapshot(0L, SimulationData.DEFAULT_SEED, List.of(),
                List.of(), List.of(), List.of(), List.of());
        assertTrue(empty.isEmpty());
        assertEquals(0, empty.records());
        assertEquals(SimulationData.fresh(), empty.document());
    }

    @Test
    void aSnapshotMustBeAbleToDescribeAClock() {
        assertThrows(IllegalArgumentException.class, () -> new SimulationSnapshot(-1L,
                SimulationData.DEFAULT_SEED, List.of(), List.of(), List.of(), List.of(), List.of()));
    }

    private record Fixture(SimulationSnapshotTest.World world, WorldSimulation simulation,
            PersonId first, PersonId second, HouseholdId household, SettlementId settlement) {
    }

    private record World(Settlements settlements, Persons persons, Buildings buildings,
            Households households, WorldHistory history) {
    }

    /**
     * A world with one settlement, two living people, one household with no home and one historical
     * fact — small enough to reason about and complete enough that a birth, a credit and a household
     * change are all legal on it.
     */
    private static Fixture fixture() {
        Settlement settlement = new Settlement(SettlementId.of(1L), "Test", SimulationTime.of(10L),
                WorldPosition.overworld(0, 0), 2L, Settlement.MAX_CAPACITY,
                com.citystates.simulation.resource.ResourceLedger.of(
                        com.citystates.simulation.resource.ResourceKind.FOOD, 10L));
        Person first = person(1L, "First", true);
        Person second = person(2L, "Second", true);
        Household household = new Household(HouseholdId.of(1L), SettlementId.of(1L),
                List.of(first.id(), second.id()), Optional.empty());
        Building hall = new Building(BuildingId.of(1L), BuildingType.HALL, SettlementId.of(1L),
                WorldPosition.overworld(0, 0), 64,
                new Construction(Construction.DEFAULT_REQUIRED_WORK, Construction.DEFAULT_REQUIRED_WORK),
                BuildingProjection.notStarted());

        Settlements settlements = Settlements.restore(List.of(settlement));
        WorldSimulation simulation = new WorldSimulation(new SimulationContext(SimulationTime.of(100L),
                NO_WORLD, settlements, WorldHistory.empty(), new SimulationRandom(7L),
                Persons.restore(List.of(first, second)), Buildings.restore(List.of(hall)),
                Households.restore(List.of(household))), List.of());
        simulation.restoreTick(100L);
        World world = new World(settlements, simulation.persons(), simulation.buildings(),
                simulation.households(), simulation.history());
        return new Fixture(world, simulation, first.id(), second.id(), household.id(), settlement.id());
    }

    private static Person person(long id, String name, boolean alive) {
        return new Person(PersonId.of(id), name, SettlementId.of(1L), alive, 0L, false, List.of(),
                Optional.empty(), Optional.empty(), PersonLocation.atSettlement(),
                Occupation.UNASSIGNED);
    }

    /** The simulation must never read the Minecraft world, so any read here fails the test. */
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
