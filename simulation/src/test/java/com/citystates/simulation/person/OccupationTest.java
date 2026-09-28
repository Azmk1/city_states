package com.citystates.simulation.person;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.building.Building;
import com.citystates.simulation.building.BuildingId;
import com.citystates.simulation.building.BuildingProjection;
import com.citystates.simulation.building.BuildingType;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.building.Construction;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.data.SimulationDataMigrations;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * The V0 occupation slice: a person holds one persistent role, a settlement's labor is derived
 * from real people, and no entity is involved anywhere in it.
 *
 * <p>The fixture hands the world a {@link WorldView} whose every method throws, so any assertion
 * below that passed by consulting the game clock or a chunk would fail the run rather than quietly
 * succeed — which is how "no Minecraft entity is required" is checked rather than asserted in prose.
 */
class OccupationTest {

    private static final SettlementId AQUILEIA = SettlementId.of(1L);
    private static final SettlementId RAVENNA = SettlementId.of(2L);
    private static final long SEED = 0x51ECA710L;

    /** A pure-core fixture that fails if occupation logic asks the world anything at all. */
    private static final WorldView NO_WORLD = new WorldView() {
        @Override
        public long worldGameTime() {
            throw new AssertionError("an occupation must not read the Minecraft clock");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("an occupation must not inspect or load chunks");
        }
    };

    @Test
    void aLivingPersonMayTakeAJobWithAndWithoutAWorkplace() {
        WorldSimulation simulation = fixture().simulation();
        Person resident = simulation.persons().find(PersonId.of(1L)).orElseThrow();
        assertEquals(Occupation.unassigned(), resident.occupation(), "people start with no occupation");
        assertEquals(Occupation.unassigned(), simulation.occupationOf(resident.id()).orElseThrow());

        Person laborer = simulation.assignOccupation(resident.id(), Occupation.laborer());
        assertEquals(OccupationKind.LABORER, laborer.occupation().kind());
        assertTrue(laborer.occupation().workplace().isEmpty(), "a role needs no building");

        Person atWork = simulation.assignOccupation(resident.id(), Occupation.laborer(BuildingId.of(1L)));
        assertEquals(Occupation.laborer(BuildingId.of(1L)), atWork.occupation());
        assertTrue(atWork.occupation().assigned());
    }

    @Test
    void anUnassignedOccupationCannotHoldAWorkplace() {
        assertThrows(IllegalArgumentException.class,
                () -> new Occupation(OccupationKind.UNASSIGNED, Optional.of(BuildingId.of(1L))),
                "the value type refuses the combination rather than normalising it away");
        assertThrows(IllegalArgumentException.class,
                () -> Occupation.fromPersisted(OccupationKind.UNASSIGNED.persistedId(),
                        Optional.of(BuildingId.of(1L))),
                "a file that claims it is also refused at the boundary");
    }

    @Test
    void everyBuildingTypeStatesWhetherItMayBeWorkedIn() {
        // The one building type answers yes for V0, which is a documented limitation rather than a
        // claim about halls. What is pinned here is that the question is asked of the type at all,
        // so the first non-workplace structure has one obvious place to say no.
        for (BuildingType type : BuildingType.values()) {
            assertTrue(type.mayServeAsWorkplace(), type + " must answer the workplace question");
        }
    }

    @Test
    void aMissingOrForeignWorkplaceIsRefusedAndNothingChanges() {
        Fixture fixture = fixture();
        WorldSimulation simulation = fixture.simulation();
        Person resident = fixture.resident();
        Person before = simulation.persons().find(resident.id()).orElseThrow();

        assertThrows(IllegalArgumentException.class,
                () -> simulation.assignOccupation(resident.id(), Occupation.laborer(BuildingId.of(404L))),
                "a workplace must exist");

        assertThrows(IllegalArgumentException.class,
                () -> simulation.assignOccupation(resident.id(), Occupation.laborer(BuildingId.of(2L))),
                "a workplace must be in the person's own settlement");

        assertThrows(IllegalArgumentException.class,
                () -> simulation.assignOccupation(PersonId.of(404L), Occupation.laborer()),
                "the person must exist");

        assertEquals(before, simulation.persons().find(resident.id()).orElseThrow(),
                "a refused assignment leaves the record exactly as it was");
    }

    @Test
    void assignmentTouchesNothingButTheOccupation() {
        Fixture fixture = fixture();
        WorldSimulation simulation = fixture.simulation();
        Household householdBefore = simulation.households().find(fixture.household().id()).orElseThrow();
        Building buildingBefore = simulation.buildings().find(BuildingId.of(1L)).orElseThrow();
        Person residentBefore = simulation.persons().find(fixture.resident().id()).orElseThrow();
        simulation.placePersonAtHome(fixture.resident().id(), fixture.household().id());
        Person placed = simulation.persons().find(fixture.resident().id()).orElseThrow();
        simulation.assignParent(fixture.resident().id(), PersonId.of(3L));
        Person withParent = simulation.persons().find(fixture.resident().id()).orElseThrow();
        simulation.establishSpouse(PersonId.of(1L), PersonId.of(2L));

        Person employed = simulation.assignOccupation(fixture.resident().id(),
                Occupation.craftsman(BuildingId.of(1L)));

        assertEquals(Occupation.craftsman(BuildingId.of(1L)), employed.occupation());
        assertEquals(placed.location(), employed.location(), "a job is not a move");
        assertEquals(placed.settlementId(), employed.settlementId(), "a job does not move anybody");
        assertEquals(1L, employed.parents().size(), "kinship is untouched");
        assertEquals(householdBefore, simulation.households().find(fixture.household().id()).orElseThrow(),
                "household membership is untouched");
        assertEquals(buildingBefore, simulation.buildings().find(BuildingId.of(1L)).orElseThrow(),
                "the building's construction and projection are untouched");
        assertEquals(withParent.parents(), employed.parents());
        assertNotEquals(residentBefore, employed, "the record really did change");
    }

    @Test
    void occupationSurvivesTheProjectionLifecycleAndIsNotFencedByIt() {
        Fixture fixture = fixture();
        WorldSimulation simulation = fixture.simulation();
        simulation.assignOccupation(fixture.resident().id(), Occupation.laborer(BuildingId.of(1L)));

        // A job can be given while a projection is active, because an entity has no job to contradict.
        var projection = simulation.materializePerson(fixture.resident().id());
        assertTrue(projection.projectionActive());
        Person materialized = simulation.assignOccupation(fixture.resident().id(), Occupation.craftsman());
        assertEquals(Occupation.craftsman(), materialized.occupation());
        assertTrue(materialized.projectionActive(), "the projection is untouched by an occupation change");

        simulation.dematerializePerson(fixture.resident().id());
        assertEquals(Occupation.craftsman(),
                simulation.occupationOf(fixture.resident().id()).orElseThrow(),
                "dematerialization keeps the occupation");
        assertFalse(simulation.persons().find(fixture.resident().id()).orElseThrow().projectionActive());
        assertEquals(Occupation.craftsman(), reload(save(simulation)).occupationOf(fixture.resident().id())
                .orElseThrow(), "a full save and reload keeps it, with no entity anywhere in the path");
    }

    @Test
    void aDeadPersonCannotBeGivenOrHaveTheirOccupationReplaced() {
        Fixture fixture = fixture();
        WorldSimulation simulation = fixture.simulation();
        simulation.assignOccupation(fixture.resident().id(), Occupation.laborer(BuildingId.of(1L)));
        simulation.recordLogicalDeath(fixture.resident().id());
        Person corpse = simulation.persons().find(fixture.resident().id()).orElseThrow();

        assertThrows(IllegalStateException.class,
                () -> simulation.assignOccupation(fixture.resident().id(), Occupation.craftsman()),
                "a dead person cannot be given a job");
        assertThrows(IllegalStateException.class,
                () -> simulation.assignOccupation(fixture.resident().id(), Occupation.craftsman(BuildingId.of(1L))),
                "nor can the job they had be swapped for another one in their own settlement");
        assertThrows(IllegalStateException.class,
                () -> simulation.assignOccupation(fixture.resident().id(), Occupation.laborer()),
                "nor dropped to a role with no workplace, which is a different value and still a rewrite");
        assertEquals(corpse, simulation.persons().find(fixture.resident().id()).orElseThrow(),
                "all three refusals leave the record byte-identical, so the corpse is untouched");
    }

    @Test
    void aDeadPersonCannotClearAnOccupationEvenWhenTheyNeverHadOne() {
        // The dev-server run that found this: a dead person with no job answered `clear` with
        // "has no occupation", because the idempotence test ran before the liveness test. Whether a
        // corpse's record may be rewritten must not depend on the value being written.
        WorldSimulation simulation = fixture().simulation();
        PersonId id = PersonId.of(2L);
        simulation.recordLogicalDeath(id);
        assertEquals(Occupation.unassigned(), simulation.occupationOf(id).orElseThrow(),
                "a person who died without work is unassigned, not missing an occupation");
        Person corpse = simulation.persons().find(id).orElseThrow();

        assertThrows(IllegalStateException.class, () -> simulation.clearOccupation(id),
                "clearing a dead person is refused even though it would change nothing");

        assertEquals(corpse, simulation.persons().find(id).orElseThrow(),
                "and the refusal still leaves the record exactly as death left it");
    }

    @Test
    void deathPreservesTheOccupationAndItSurvivesSaveAndReload() {
        Fixture fixture = fixture();
        WorldSimulation simulation = fixture.simulation();
        simulation.assignOccupation(fixture.resident().id(), Occupation.laborer(BuildingId.of(1L)));

        simulation.recordLogicalDeath(fixture.resident().id());

        assertEquals(Occupation.laborer(BuildingId.of(1L)),
                simulation.occupationOf(fixture.resident().id()).orElseThrow(),
                "death preserves the last occupation as history rather than inventing unemployment");
        assertEquals(Occupation.laborer(BuildingId.of(1L)),
                reload(save(simulation)).occupationOf(fixture.resident().id()).orElseThrow(),
                "and a dead person's occupation survives the save with them");

        WorldSimulation reloaded = reload(save(simulation));
        assertThrows(IllegalStateException.class, () -> reloaded.clearOccupation(fixture.resident().id()),
                "the refusal is a property of the record, not of the session that read it");
    }

    @Test
    void aDeadWorkerIsExcludedFromEveryLaborQueryButKeepsTheirRecord() {
        WorldSimulation simulation = fixture().simulation();
        simulation.assignOccupation(PersonId.of(1L), Occupation.laborer(BuildingId.of(1L)));
        simulation.assignOccupation(PersonId.of(2L), Occupation.craftsman(BuildingId.of(1L)));
        simulation.recordLogicalDeath(PersonId.of(1L));
        PersonId dead = PersonId.of(1L);

        assertEquals(List.of(2L), idsOf(simulation.workersIn(AQUILEIA)));
        assertEquals(List.of(), idsOf(simulation.workersOfKind(AQUILEIA, OccupationKind.LABORER)));
        assertEquals(List.of(2L), idsOf(simulation.workersOfKind(AQUILEIA, OccupationKind.CRAFTSMAN)));
        assertEquals(List.of(2L), idsOf(simulation.workersAtWorkplace(BuildingId.of(1L))),
                "a dead person is not a worker at the building they died working at");
        assertEquals(Occupation.laborer(BuildingId.of(1L)), simulation.occupationOf(dead).orElseThrow(),
                "while the record itself keeps the role, so the past is still readable");
        assertEquals(Occupation.laborer(BuildingId.of(1L)), reload(save(simulation)).occupationOf(dead)
                .orElseThrow(), "including after a save and reload");
    }

    @Test
    void clearingAndReplacingAreIdempotentAndDeterministic() {
        WorldSimulation simulation = fixture().simulation();
        PersonId id = PersonId.of(1L);
        simulation.assignOccupation(id, Occupation.laborer(BuildingId.of(1L)));
        assertEquals(simulation.assignOccupation(id, Occupation.laborer(BuildingId.of(1L))),
                simulation.persons().find(id).orElseThrow(), "a repeated identical assignment is a no-op");

        simulation.clearOccupation(id);
        assertEquals(Occupation.unassigned(), simulation.occupationOf(id).orElseThrow());
        assertEquals(simulation.clearOccupation(id), simulation.persons().find(id).orElseThrow(),
                "clearing an unassigned person is a no-op, not an error");

        Person replaced = simulation.assignOccupation(id, Occupation.craftsman(BuildingId.of(1L)));
        assertEquals(Occupation.craftsman(BuildingId.of(1L)), replaced.occupation(),
                "replacing replaces rather than accumulating");
        assertEquals(1, simulation.workersAtWorkplace(BuildingId.of(1L)).size(),
                "a person holds at most one occupation, so one workplace, so they appear once");
    }

    @Test
    void laborIsDerivedFromLivingPeopleAndExcludesTheDead() {
        WorldSimulation simulation = fixture().simulation();
        simulation.assignOccupation(PersonId.of(1L), Occupation.laborer(BuildingId.of(1L)));
        simulation.assignOccupation(PersonId.of(1L), Occupation.laborer(BuildingId.of(1L)));
        simulation.assignOccupation(PersonId.of(2L), Occupation.craftsman(BuildingId.of(1L)));
        simulation.assignOccupation(PersonId.of(3L), Occupation.laborer());
        simulation.assignOccupation(PersonId.of(4L), Occupation.craftsman(BuildingId.of(2L)));

        assertEquals(List.of(1L, 2L, 3L), idsOf(simulation.workersIn(AQUILEIA)),
                "a settlement's labor is its own people, whoever else works next door");
        assertEquals(List.of(4L), idsOf(simulation.workersIn(RAVENNA)));
        assertEquals(List.of(1L, 3L), idsOf(simulation.workersOfKind(AQUILEIA, OccupationKind.LABORER)));
        assertEquals(List.of(2L), idsOf(simulation.workersOfKind(AQUILEIA, OccupationKind.CRAFTSMAN)));
        assertEquals(List.of(1L, 2L), idsOf(simulation.workersAtWorkplace(BuildingId.of(1L))));
        assertEquals(List.of(4L), idsOf(simulation.workersAtWorkplace(BuildingId.of(2L))));
        assertEquals(List.of(), idsOf(simulation.workersIn(SettlementId.of(404L))),
                "an unknown settlement answers empty rather than failing");
        assertEquals(List.of(), idsOf(simulation.workersOfKind(RAVENNA, OccupationKind.LABORER)));
        assertEquals(List.of(), idsOf(simulation.workersOfKind(AQUILEIA, OccupationKind.UNASSIGNED)),
                "having no job is the absence of labor, not a kind of it");

        // The kind partition and the whole list cannot disagree, which is the property that makes a
        // stored total unnecessary.
        int byKind = 0;
        for (OccupationKind kind : OccupationKind.values()) {
            byKind += simulation.workersOfKind(AQUILEIA, kind).size();
        }
        assertEquals(simulation.workersIn(AQUILEIA).size(), byKind, "kinds partition the workers");

        simulation.recordLogicalDeath(PersonId.of(1L));
        assertEquals(List.of(2L, 3L), idsOf(simulation.workersIn(AQUILEIA)),
                "a dead person is not available labor, though their record keeps the occupation");
        assertEquals(List.of(3L), idsOf(simulation.workersOfKind(AQUILEIA, OccupationKind.LABORER)));
        assertEquals(List.of(2L), idsOf(simulation.workersAtWorkplace(BuildingId.of(1L))));
    }

    @Test
    void aSavedDocumentRejectsAWorkplaceThatIsMissingOrInAnotherSettlement() {
        Fixture fixture = fixture();
        SimulationData data = save(fixture.simulation());
        Person worker = new Person(PersonId.of(1L), "Lucia", AQUILEIA, true, 0L, false,
                List.of(), Optional.empty(), Optional.empty(), PersonLocation.atSettlement(),
                Occupation.laborer(BuildingId.of(404L)));

        assertThrows(IllegalArgumentException.class,
                () -> new SimulationData(data.dataVersion(), data.tick(), data.seed(), data.settlements(),
                        List.of(worker), data.buildings(), data.households(), data.history()),
                "a workplace that does not exist is unreadable, not tolerated");

        assertThrows(IllegalArgumentException.class,
                () -> new SimulationData(data.dataVersion(), data.tick(), data.seed(), data.settlements(),
                        List.of(new Person(PersonId.of(1L), "Lucia", RAVENNA, true, 0L, false,
                                List.of(), Optional.empty(), Optional.empty(), PersonLocation.atSettlement(),
                                Occupation.laborer(BuildingId.of(1L)))),
                        data.buildings(), data.households(), data.history()),
                "so is a workplace in somebody else's settlement");
    }

    private static List<Long> idsOf(List<Person> people) {
        return people.stream().map(person -> person.id().value()).toList();
    }

    private static SimulationData save(WorldSimulation simulation) {
        return new SimulationData(SimulationData.CURRENT_VERSION, simulation.tickCount(), simulation.randomSeed(),
                simulation.settlements().all(), simulation.persons().all(), simulation.buildings().all(),
                simulation.households().all(), simulation.history().all());
    }

    private static WorldSimulation reload(SimulationData source) {
        SimulationData data = SimulationDataMigrations.migrate(source);
        return new WorldSimulation(new SimulationContext(SimulationTime.of(data.tick()), NO_WORLD,
                Settlements.restore(data.settlements()), WorldHistory.restore(data.history()),
                new SimulationRandom(data.seed()), Persons.restore(data.people()),
                Buildings.restore(data.buildings()), Households.restore(data.households())), List.of());
    }

    private static Fixture fixture() {
        WorldPosition aquileia = WorldPosition.overworld(16, 16);
        WorldPosition ravenna = WorldPosition.overworld(-40, 200);
        Settlements settlements = Settlements.restore(List.of(
                new Settlement(AQUILEIA, "Aquileia", SimulationTime.ZERO, aquileia),
                new Settlement(RAVENNA, "Ravenna", SimulationTime.ZERO, ravenna)));
        Building hall = new Building(BuildingId.of(1L), BuildingType.HALL, AQUILEIA,
                WorldPosition.overworld(100, 200), 70,
                new Construction(Construction.DEFAULT_REQUIRED_WORK, Construction.DEFAULT_REQUIRED_WORK),
                BuildingProjection.notStarted());
        Building otherSettlementHall = new Building(BuildingId.of(2L), BuildingType.HALL, RAVENNA,
                WorldPosition.overworld(-40, 200), 70,
                new Construction(Construction.DEFAULT_REQUIRED_WORK, Construction.DEFAULT_REQUIRED_WORK),
                BuildingProjection.notStarted());
        Household household = new Household(HouseholdId.of(1L), AQUILEIA, List.of(PersonId.of(1L)),
                Optional.of(hall.id()));
        WorldSimulation simulation = new WorldSimulation(new SimulationContext(SimulationTime.ZERO, NO_WORLD,
                settlements, WorldHistory.empty(), new SimulationRandom(SEED), Persons.empty(),
                Buildings.restore(List.of(hall, otherSettlementHall)), Households.restore(List.of(household))),
                List.of());
        Person resident = simulation.createPerson("Lucia", AQUILEIA, Optional.empty());
        simulation.createPerson("Marco", AQUILEIA, Optional.empty());
        simulation.createPerson("Giulia", AQUILEIA, Optional.empty());
        simulation.createPerson("Faraway", RAVENNA, Optional.empty());
        return new Fixture(simulation, resident, household);
    }

    private record Fixture(WorldSimulation simulation, Person resident, Household household) {
    }
}
