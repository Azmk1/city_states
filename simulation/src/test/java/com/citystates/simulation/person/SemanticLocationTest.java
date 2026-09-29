package com.citystates.simulation.person;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldDimension;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.building.Building;
import com.citystates.simulation.building.BuildingId;
import com.citystates.simulation.building.BuildingProjection;
import com.citystates.simulation.building.BuildingType;
import com.citystates.simulation.building.Construction;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.data.SimulationDataMigrations;
import com.citystates.simulation.history.PersonDied;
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

class SemanticLocationTest {

    private static final SettlementId AQUILEIA = SettlementId.of(1L);
    private static final SettlementId RAVENNA = SettlementId.of(2L);
    private static final long SEED = 0x51ECA710L;

    /** A pure-core fixture that fails if location logic asks whether any chunk is loaded. */
    private static final WorldView NO_WORLD = new WorldView() {
        @Override
        public long worldGameTime() {
            throw new AssertionError("semantic location must not read the Minecraft clock");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("semantic location must not inspect or load chunks");
        }
    };

    @Test
    void settlementAndHomeLocationsSurviveAbstractionAndSaveReloadWithoutInferringResidence() {
        Fixture fixture = fixture();
        WorldSimulation simulation = fixture.simulation();
        Person atHome = simulation.placePersonAtHome(fixture.resident().id(), fixture.household().id());
        Person atSettlement = simulation.persons().find(fixture.roommate().id()).orElseThrow();

        assertEquals(PersonLocation.atHome(fixture.household().id()), atHome.location());
        assertEquals(fixture.home().anchor(), simulation.locationAnchor(atHome.id()).orElseThrow());
        assertEquals(fixture.settlement().location(), simulation.locationAnchor(atSettlement.id()).orElseThrow());
        assertEquals(fixture.home().anchor(), simulation.materializationAnchor(atHome.id()).orElseThrow(),
                "a complete but physically unprojected home supplies its logical anchor");
        assertEquals(BuildingProjection.Status.NOT_STARTED, fixture.home().projection().status());
        assertTrue(fixture.home().construction().isComplete());
        assertFalse(atHome.projectionActive(), "semantic residence exists while the person is abstract");

        SimulationData saved = save(simulation);
        WorldSimulation reloaded = reload(saved);

        assertEquals(PersonLocation.atHome(fixture.household().id()),
                reloaded.persons().find(atHome.id()).orElseThrow().location());
        assertEquals(PersonLocation.atSettlement(),
                reloaded.persons().find(atSettlement.id()).orElseThrow().location(),
                "a household home does not upgrade every member into a resident");
        assertEquals(fixture.home().anchor(), reloaded.locationAnchor(atHome.id()).orElseThrow());
        assertEquals(fixture.settlement().location(), reloaded.locationAnchor(atSettlement.id()).orElseThrow());
        assertEquals(List.of(fixture.resident().id(), fixture.roommate().id()),
                reloaded.households().find(fixture.household().id()).orElseThrow().members());
        assertEquals(Optional.of(fixture.home().id()),
                reloaded.households().find(fixture.household().id()).orElseThrow().home());
        assertEquals(fixture.home(), reloaded.buildings().find(fixture.home().id()).orElseThrow());
    }

    @Test
    void materializationAndDematerializationDoNotChangeSemanticLocation() {
        Fixture fixture = fixture();
        WorldSimulation simulation = fixture.simulation();
        simulation.placePersonAtHome(fixture.resident().id(), fixture.household().id());
        PersonLocation before = simulation.locationOf(fixture.resident().id()).orElseThrow();

        Person projected = simulation.materializePerson(fixture.resident().id());
        assertEquals(before, projected.location());
        assertEquals(before, simulation.dematerializePerson(fixture.resident().id()).location());
        assertEquals(before, simulation.locationOf(fixture.resident().id()).orElseThrow());

        // The logical home survives independently of the world port and its permanently abstract chunks.
        assertEquals(fixture.home().anchor(), simulation.locationAnchor(fixture.resident().id()).orElseThrow());
    }

    @Test
    void constructionAndPhysicalProjectionCanDeferPlacementWithoutMovingThePerson() {
        Fixture fixture = fixture(false);
        WorldSimulation simulation = fixture.simulation();
        Person resident = simulation.placePersonAtHome(fixture.resident().id(), fixture.household().id());

        assertEquals(fixture.home().anchor(), simulation.locationAnchor(resident.id()).orElseThrow(),
                "an unfinished logical home is still a valid semantic location");
        assertTrue(simulation.materializationAnchor(resident.id()).isEmpty(),
                "automatic placement waits for logical construction");
        assertEquals(PersonLocation.atHome(fixture.household().id()),
                simulation.locationOf(resident.id()).orElseThrow());

        simulation.buildings().advanceConstruction(Construction.DEFAULT_REQUIRED_WORK);
        assertEquals(fixture.home().anchor(), simulation.materializationAnchor(resident.id()).orElseThrow(),
                "a finished, unprojected home can use its logical anchor without requiring blocks");
        simulation.requestBuildingProjection(fixture.home().id());
        assertTrue(simulation.materializationAnchor(resident.id()).isEmpty(),
                "a partial physical projection defers safe person placement");
        assertEquals(PersonLocation.atHome(fixture.household().id()),
                simulation.locationOf(resident.id()).orElseThrow(),
                "physical readiness never rewrites logical location");
    }

    @Test
    void deathRetainsLastLocationAndItsSnapshotThroughSaveReload() {
        Fixture fixture = fixture();
        WorldSimulation simulation = fixture.simulation();
        simulation.placePersonAtHome(fixture.resident().id(), fixture.household().id());
        simulation.restoreTick(80L);

        assertTrue(simulation.recordLogicalDeath(fixture.resident().id()));
        assertFalse(simulation.recordLogicalDeath(fixture.resident().id()));
        Person dead = simulation.persons().find(fixture.resident().id()).orElseThrow();
        PersonDied fact = (PersonDied) simulation.history().all().stream()
                .filter(PersonDied.class::isInstance).findFirst().orElseThrow();

        assertFalse(dead.alive());
        assertEquals(PersonLocation.atHome(fixture.household().id()), dead.location());
        assertEquals(dead, fact.person());
        assertEquals(dead.location(), fact.person().location());

        WorldSimulation reloaded = reload(save(simulation));
        assertFalse(reloaded.persons().find(dead.id()).orElseThrow().alive());
        assertEquals(dead.location(), reloaded.persons().find(dead.id()).orElseThrow().location());
        assertEquals(dead, ((PersonDied) reloaded.history().all().stream()
                .filter(PersonDied.class::isInstance).findFirst().orElseThrow()).person());
        assertThrows(IllegalStateException.class,
                () -> reloaded.placePersonAtHome(dead.id(), fixture.household().id()),
                "the frozen location survives the save and is still refused after it");
    }

    @Test
    void aDeadPersonIsRefusedEveryPlacementRequestIncludingANoOp() {
        // The idempotence test used to run before the liveness test, so these two requests were
        // accepted: the value being written is the one the corpse already has. Found on a dev
        // server through the occupation path, which had the same defect in the same shape.
        Fixture fixture = fixture();
        WorldSimulation simulation = fixture.simulation();
        Person resident = fixture.resident();

        assertTrue(simulation.recordLogicalDeath(resident.id()));
        Person corpse = simulation.persons().find(resident.id()).orElseThrow();
        assertEquals(PersonLocation.atSettlement(), corpse.location(), "the fixture starts at their settlement");

        assertThrows(IllegalStateException.class, () -> simulation.placePersonAtSettlement(resident.id()),
                "a dead AT_SETTLEMENT person cannot be placed at their settlement again");
        assertEquals(corpse, simulation.persons().find(resident.id()).orElseThrow(),
                "and the no-op request left the record byte-identical");
    }

    @Test
    void aDeadPersonIsRefusedTheSameHomeAndAnyVariantChange() {
        Fixture fixture = fixture();
        WorldSimulation simulation = fixture.simulation();
        simulation.placePersonAtHome(fixture.resident().id(), fixture.household().id());
        simulation.placePersonAtHome(fixture.roommate().id(), fixture.household().id());
        assertTrue(simulation.recordLogicalDeath(fixture.resident().id()));
        assertTrue(simulation.recordLogicalDeath(fixture.roommate().id()));
        Person corpse = simulation.persons().find(fixture.resident().id()).orElseThrow();
        assertEquals(PersonLocation.atHome(fixture.household().id()), corpse.location());

        assertThrows(IllegalStateException.class,
                () -> simulation.placePersonAtHome(fixture.resident().id(), fixture.household().id()),
                "a dead AT_HOME person cannot be placed at the same home again");
        assertThrows(IllegalStateException.class, () -> simulation.placePersonAtSettlement(fixture.resident().id()),
                "nor moved from AT_HOME to AT_SETTLEMENT");
        assertThrows(IllegalStateException.class, () -> simulation.placePersonAtHome(fixture.roommate().id(),
                fixture.household().id()), "nor a second dead member of the same household placed again");
        assertEquals(PersonLocation.atHome(fixture.household().id()),
                simulation.persons().find(fixture.roommate().id()).orElseThrow().location(),
                "a refused request never becomes a location change");
    }

    @Test
    void aLivingPersonStillRepeatsTheSameLocationWithoutError() {
        Fixture fixture = fixture();
        WorldSimulation simulation = fixture.simulation();
        Person resident = fixture.resident();

        Person atHome = simulation.placePersonAtHome(resident.id(), fixture.household().id());
        assertEquals(atHome, simulation.placePersonAtHome(resident.id(), fixture.household().id()),
                "repeating a living person's current location is the no-op it always was");
        assertEquals(resident.projectionEpoch(), atHome.projectionEpoch(),
                "and a placement is not a projection, so no new generation is minted by repeating it");

        Person atSettlement = simulation.placePersonAtSettlement(resident.id());
        assertEquals(PersonLocation.atSettlement(), atSettlement.location());
        assertEquals(atSettlement, simulation.placePersonAtSettlement(resident.id()),
                "the same is true of the settlement placement: idempotent, not an error");
    }

    @Test
    void homeRequiresMembershipAndAnExistingSameSettlementHome() {
        Fixture fixture = fixture();
        WorldSimulation simulation = fixture.simulation();
        Household homeless = simulation.createHousehold(AQUILEIA);
        simulation.addHouseholdMember(homeless.id(), fixture.outsider().id());

        assertThrows(IllegalArgumentException.class,
                () -> simulation.placePersonAtHome(fixture.outsider().id(), homeless.id()),
                "a member of a household with no home cannot claim AT_HOME");
        assertThrows(IllegalArgumentException.class,
                () -> simulation.placePersonAtHome(fixture.outsider().id(), fixture.household().id()),
                "a person cannot claim another household's home without membership");

        Building remoteHome = simulation.createBuilding(BuildingType.HALL, RAVENNA,
                WorldPosition.of(WorldDimension.of("minecraft:the_nether"), 400, 500), 64);
        assertThrows(IllegalArgumentException.class,
                () -> simulation.assignHouseholdHome(fixture.household().id(), remoteHome.id()),
                "a home building in another settlement is refused");
        assertEquals(PersonLocation.atSettlement(),
                simulation.locationOf(fixture.outsider().id()).orElseThrow());
    }

    @Test
    void activeProjectionCannotBeMovedAndAnOccupiedSemanticHomeCannotBeClearedOrReplaced() {
        Fixture fixture = fixture();
        WorldSimulation simulation = fixture.simulation();
        simulation.placePersonAtHome(fixture.resident().id(), fixture.household().id());
        simulation.materializePerson(fixture.resident().id());
        Building replacement = simulation.createBuilding(BuildingType.HALL, AQUILEIA,
                WorldPosition.overworld(160, 176), 64);

        assertThrows(IllegalStateException.class,
                () -> simulation.placePersonAtSettlement(fixture.resident().id()),
                "changing logical location cannot leave an active projection at the old place");
        assertThrows(IllegalArgumentException.class,
                () -> simulation.clearHouseholdHome(fixture.household().id()),
                "a household cannot invalidate a member's current AT_HOME reference");
        assertThrows(IllegalArgumentException.class,
                () -> simulation.assignHouseholdHome(fixture.household().id(), replacement.id()),
                "a household cannot redirect a member's current AT_HOME reference");
        assertEquals(Optional.of(fixture.home().id()),
                simulation.households().find(fixture.household().id()).orElseThrow().home());
        assertEquals(PersonLocation.atHome(fixture.household().id()),
                simulation.locationOf(fixture.resident().id()).orElseThrow());
    }

    @Test
    void persistenceRejectsAnAtHomeLocationForANonMember() {
        Fixture fixture = fixture();
        WorldSimulation simulation = fixture.simulation();
        simulation.placePersonAtHome(fixture.resident().id(), fixture.household().id());
        SimulationData valid = save(simulation);
        List<Person> nonMemberAtHome = replacePerson(valid.people(),
                personAtLocation(fixture.outsider(), PersonLocation.atHome(fixture.household().id())));

        assertThrows(IllegalArgumentException.class,
                () -> copyData(valid, nonMemberAtHome, valid.households()),
                "a location reference cannot substitute for household membership");
    }

    @Test
    void corruptHomeReferencesAndLegacyMigrationAreRejectedOrHonest() {
        Fixture fixture = fixture();
        WorldSimulation simulation = fixture.simulation();
        simulation.placePersonAtHome(fixture.resident().id(), fixture.household().id());
        SimulationData valid = save(simulation);

        List<Person> missingHousehold = replacePerson(valid.people(),
                personAtLocation(fixture.resident(), PersonLocation.atHome(HouseholdId.of(999L))));
        assertThrows(IllegalArgumentException.class,
                () -> copyData(valid, missingHousehold, valid.households()),
                "a dangling household id cannot be persisted");

        Household homeless = new Household(HouseholdId.of(99L), AQUILEIA,
                List.of(fixture.outsider().id()), Optional.empty());
        List<Household> withHomeless = new ArrayList<>(valid.households());
        withHomeless.add(homeless);
        List<Person> atHomeless = replacePerson(valid.people(),
                personAtLocation(fixture.outsider(), PersonLocation.atHome(homeless.id())));
        assertThrows(IllegalArgumentException.class,
                () -> copyData(valid, atHomeless, withHomeless),
                "AT_HOME cannot resolve through a household without a home");

        // An old document had settlement affiliation but no semantic location. Even though its
        // household already had a home, upgrading does not invent the stronger claim of residence.
        Person legacy = personAtLocation(fixture.resident(), PersonLocation.atSettlement());
        SimulationData versionFourteen = new SimulationData(14, valid.tick(), valid.seed(),
                valid.settlements(), replacePerson(valid.people(), legacy), valid.buildings(),
                valid.households(), valid.history());
        SimulationData migrated = SimulationDataMigrations.migrate(versionFourteen);
        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertEquals(PersonLocation.atSettlement(), migrated.people().stream()
                .filter(person -> person.id().equals(legacy.id())).findFirst().orElseThrow().location());
        assertEquals(valid.households(), migrated.households());
        assertEquals(valid.buildings(), migrated.buildings());
    }

    private static Fixture fixture() {
        return fixture(true);
    }

    private static Fixture fixture(boolean completeHome) {
        WorldSimulation simulation = world();
        Settlement settlement = simulation.foundSettlement("Aquileia", WorldPosition.overworld(16, 16));
        simulation.foundSettlement("Ravenna",
                WorldPosition.of(WorldDimension.of("minecraft:the_nether"), -40, 200));
        Person resident = simulation.createPerson("Lucia", settlement.id(), Optional.empty());
        Person roommate = simulation.createPerson("Marco", settlement.id(), Optional.empty());
        Person outsider = simulation.createPerson("Nia", settlement.id(), Optional.empty());
        Household household = simulation.createHousehold(settlement.id());
        simulation.addHouseholdMember(household.id(), resident.id());
        simulation.addHouseholdMember(household.id(), roommate.id());
        Building home = simulation.createBuilding(BuildingType.HALL, settlement.id(),
                WorldPosition.overworld(96, 112), 64);
        simulation.assignHouseholdHome(household.id(), home.id());
        if (completeHome) {
            simulation.buildings().advanceConstruction(Construction.DEFAULT_REQUIRED_WORK);
            home = simulation.buildings().find(home.id()).orElseThrow();
        }
        return new Fixture(simulation, settlement, resident, roommate, outsider, household, home);
    }

    private static WorldSimulation world() {
        return new WorldSimulation(new SimulationContext(SimulationTime.ZERO, NO_WORLD,
                Settlements.empty(), WorldHistory.empty(), new SimulationRandom(SEED),
                Persons.empty(), Buildings.empty(), Households.empty()), List.of());
    }

    private static SimulationData save(WorldSimulation simulation) {
        // The production source of a document rather than a hand-built one, so a collection added to
        // the model reaches this mirror without an argument being remembered here.
        return simulation.captureSnapshot().document();
    }

    private static WorldSimulation reload(SimulationData source) {
        SimulationData data = SimulationDataMigrations.migrate(source);
        return new WorldSimulation(new SimulationContext(SimulationTime.of(data.tick()), NO_WORLD,
                Settlements.restore(data.settlements()), WorldHistory.restore(data.history()),
                new SimulationRandom(data.seed()), Persons.restore(data.people()),
                Buildings.restore(data.buildings()), Households.restore(data.households()),
                EndedPairs.restore(data.endedPairs())), List.of());
    }

    private static SimulationData copyData(SimulationData source, List<Person> people,
            List<Household> households) {
        return new SimulationData(source.dataVersion(), source.tick(), source.seed(), source.settlements(),
                people, source.buildings(), households, source.history(), source.endedPairs());
    }

    private static List<Person> replacePerson(List<Person> people, Person replacement) {
        return people.stream().map(person -> person.id().equals(replacement.id()) ? replacement : person).toList();
    }

    private static Person personAtLocation(Person person, PersonLocation location) {
        return new Person(person.id(), person.name(), person.settlementId(), person.alive(),
                person.projectionEpoch(), person.projectionActive(), person.parents(), person.canonicalSpouse(),
                person.birthAt(), location, Occupation.UNASSIGNED, person.biologicalSex());
    }

    private record Fixture(WorldSimulation simulation, Settlement settlement, Person resident,
            Person roommate, Person outsider, Household household, Building home) {
    }
}
