package com.citystates.simulation.household;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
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
import com.citystates.simulation.building.ConstructionSubsystem;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.data.SimulationDataMigrations;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.person.EndedPairs;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.person.Persons;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * The invariants of a household, with no game involved.
 *
 * <p>Every one of them is a property of the model: a household's identity is allocated rather than
 * derived, its members are people who exist and live in the same settlement, a person is in one
 * household and a building is one home, and none of it needs a chunk, a block or an entity to be
 * true. The {@link WorldView} fixture here cannot load anything at all, which is what makes that
 * last claim testable rather than asserted — and {@code Person.projectionActive} is false
 * throughout, so every household in these tests holds people who do not physically exist anywhere.
 */
class HouseholdsTest {

    private static final WorldView NO_WORLD = new WorldView() {
        @Override
        public long worldGameTime() {
            return 0L;
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            return false;
        }
    };

    private static final SettlementId AQUILEIA = SettlementId.of(1L);
    private static final SettlementId RAVENNA = SettlementId.of(2L);

    // ------------------------------------------------------------------------------------------
    // Identity and existence
    // ------------------------------------------------------------------------------------------

    /** A household exists with no people, no home, and nothing physical anywhere. */
    @Test
    void aHouseholdExistsWithNoMembersAndNoHome() {
        WorldSimulation simulation = world();

        Household household = simulation.createHousehold(AQUILEIA);

        assertEquals(HouseholdId.of(1L), household.id());
        assertEquals(AQUILEIA, household.settlementId());
        assertTrue(household.members().isEmpty());
        assertTrue(household.home().isEmpty());
        assertFalse(household.hasHome());
        assertEquals(0, household.memberCount());
        assertEquals(1, simulation.households().size());
        assertEquals(List.of(household), simulation.households().all());
    }

    /** Ids are allocated in creation order and never reused, including across a restart. */
    @Test
    void householdIdsAreAllocatedInCreationOrderAndContinueAfterAReload() {
        WorldSimulation simulation = world();
        simulation.createHousehold(AQUILEIA);
        simulation.createHousehold(RAVENNA);
        simulation.createHousehold(AQUILEIA);

        assertEquals(List.of(HouseholdId.of(1L), HouseholdId.of(2L), HouseholdId.of(3L)),
                simulation.households().ids());

        WorldSimulation reloaded = reload(simulation);
        assertEquals(HouseholdId.of(4L), reloaded.createHousehold(AQUILEIA).id());
        assertEquals(4, reloaded.households().size());
    }

    /** A household cannot belong to a settlement the world does not have. */
    @Test
    void aHouseholdRequiresAnExistingSettlement() {
        WorldSimulation simulation = world();

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> simulation.createHousehold(SettlementId.of(99L)));

        assertTrue(thrown.getMessage().contains("no settlement with id 99"), thrown.getMessage());
        assertTrue(simulation.households().isEmpty());
    }

    /** The record itself rejects a member list that names the same person twice. */
    @Test
    void theHouseholdRecordRejectsDuplicateMembers() {
        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> new Household(HouseholdId.of(1L), AQUILEIA,
                        List.of(PersonId.of(7L), PersonId.of(7L)), Optional.empty()));

        assertTrue(thrown.getMessage().contains("lists person 7 twice"), thrown.getMessage());
    }

    /** A household id, like every other logical id, starts at one. */
    @Test
    void aHouseholdIdMustBePositive() {
        assertThrows(IllegalArgumentException.class, () -> HouseholdId.of(0L));
        assertThrows(IllegalArgumentException.class, () -> HouseholdId.of(-1L));
    }

    // ------------------------------------------------------------------------------------------
    // Membership
    // ------------------------------------------------------------------------------------------

    /** Several people live in one household, in the order they joined. */
    @Test
    void severalPeopleBelongToOneHouseholdInJoinOrder() {
        WorldSimulation simulation = world();
        Person lucia = simulation.createPerson("Lucia", AQUILEIA, Optional.empty());
        Person marco = simulation.createPerson("Marco", AQUILEIA, Optional.empty());
        Person anna = simulation.createPerson("Anna", AQUILEIA, Optional.empty());
        Household household = simulation.createHousehold(AQUILEIA);

        simulation.addHouseholdMember(household.id(), marco.id());
        simulation.addHouseholdMember(household.id(), lucia.id());
        Household grown = simulation.addHouseholdMember(household.id(), anna.id());

        assertEquals(List.of(marco.id(), lucia.id(), anna.id()), grown.members(),
                "membership order is the order people joined, not the order they were created in");
        assertEquals(3, grown.memberCount());
        assertTrue(grown.isMember(lucia.id()));
    }

    /** One person is in one household. The second attempt changes nothing. */
    @Test
    void aPersonBelongsToAtMostOneHousehold() {
        WorldSimulation simulation = world();
        Person lucia = simulation.createPerson("Lucia", AQUILEIA, Optional.empty());
        Household first = simulation.createHousehold(AQUILEIA);
        Household second = simulation.createHousehold(AQUILEIA);
        simulation.addHouseholdMember(first.id(), lucia.id());

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> simulation.addHouseholdMember(second.id(), lucia.id()));

        assertTrue(thrown.getMessage().contains("already belongs to household 1"), thrown.getMessage());
        assertEquals(List.of(lucia.id()), simulation.households().find(first.id()).orElseThrow().members());
        assertTrue(simulation.households().find(second.id()).orElseThrow().members().isEmpty());
    }

    /** Adding somebody who is already a member is rejected rather than silently ignored. */
    @Test
    void addingTheSamePersonTwiceIsRejected() {
        WorldSimulation simulation = world();
        Person lucia = simulation.createPerson("Lucia", AQUILEIA, Optional.empty());
        Household household = simulation.createHousehold(AQUILEIA);
        simulation.addHouseholdMember(household.id(), lucia.id());

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> simulation.addHouseholdMember(household.id(), lucia.id()));

        assertTrue(thrown.getMessage().contains("already has person"), thrown.getMessage());
        assertEquals(1, simulation.households().find(household.id()).orElseThrow().memberCount());
    }

    /** A member must exist, and must live in the household's settlement. */
    @Test
    void aMemberMustExistAndLiveInTheSameSettlement() {
        WorldSimulation simulation = world();
        Person roman = simulation.createPerson("Roman", RAVENNA, Optional.empty());
        Household household = simulation.createHousehold(AQUILEIA);

        IllegalArgumentException missing = assertThrows(IllegalArgumentException.class,
                () -> simulation.addHouseholdMember(household.id(), PersonId.of(99L)));
        assertTrue(missing.getMessage().contains("no person with id 99"), missing.getMessage());

        IllegalArgumentException elsewhere = assertThrows(IllegalArgumentException.class,
                () -> simulation.addHouseholdMember(household.id(), roman.id()));
        assertTrue(elsewhere.getMessage().contains("belongs to settlement 2"), elsewhere.getMessage());
        assertTrue(simulation.households().find(household.id()).orElseThrow().members().isEmpty());
    }

    /** An unknown household is rejected before anything else is looked at. */
    @Test
    void anUnknownHouseholdIsRejected() {
        WorldSimulation simulation = world();
        Person lucia = simulation.createPerson("Lucia", AQUILEIA, Optional.empty());

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> simulation.addHouseholdMember(HouseholdId.of(42L), lucia.id()));

        assertTrue(thrown.getMessage().contains("no household with id 42"), thrown.getMessage());
    }

    /** A person who has died keeps their place in the household they were in. */
    @Test
    void aDeadMemberRemainsAMember() {
        WorldSimulation simulation = world();
        Person lucia = simulation.createPerson("Lucia", AQUILEIA, Optional.empty());
        Person marco = simulation.createPerson("Marco", AQUILEIA, Optional.empty());
        Household household = simulation.createHousehold(AQUILEIA);
        simulation.addHouseholdMember(household.id(), lucia.id());
        Building home = building(simulation, AQUILEIA, 100);
        simulation.assignHouseholdHome(household.id(), home.id());

        Person projection = simulation.materializePerson(lucia.id());
        assertTrue(simulation.recordPersonDeath(lucia.id(), projection.projectionEpoch()));
        assertFalse(simulation.persons().find(lucia.id()).orElseThrow().alive());

        Household after = simulation.households().find(household.id()).orElseThrow();
        assertEquals(List.of(lucia.id()), after.members(),
                "death neither removes a member nor hides the household's record of them");
        assertEquals(Optional.of(home.id()), after.home());
        assertEquals(Optional.of(household.id()), simulation.householdOf(lucia.id()).map(Household::id),
                "a dead person is still somebody's member");
        // And the household carries on: the dead member does not block a home or a new member.
        Household grown = simulation.addHouseholdMember(household.id(), marco.id());
        assertEquals(2, grown.memberCount());
    }

    /** A death cannot be undone by putting the person into a household afterwards. */
    @Test
    void aDeadPersonCannotJoinAHousehold() {
        WorldSimulation simulation = world();
        Person lucia = simulation.createPerson("Lucia", AQUILEIA, Optional.empty());
        Household household = simulation.createHousehold(AQUILEIA);
        Person projection = simulation.materializePerson(lucia.id());
        simulation.recordPersonDeath(lucia.id(), projection.projectionEpoch());

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> simulation.addHouseholdMember(household.id(), lucia.id()));

        assertTrue(thrown.getMessage().contains("is dead"), thrown.getMessage());
        assertTrue(simulation.households().find(household.id()).orElseThrow().members().isEmpty());
    }

    // ------------------------------------------------------------------------------------------
    // Residence
    // ------------------------------------------------------------------------------------------

    /** A household lives in a building, and nothing about the building changes. */
    @Test
    void aHouseholdLivesInABuildingWithoutTouchingIt() {
        WorldSimulation simulation = world();
        Building home = building(simulation, AQUILEIA, 100);
        Household household = simulation.createHousehold(AQUILEIA);
        Building before = simulation.buildings().find(home.id()).orElseThrow();

        Household housed = simulation.assignHouseholdHome(household.id(), home.id());

        assertEquals(Optional.of(home.id()), housed.home());
        assertTrue(housed.hasHome());
        Building after = simulation.buildings().find(home.id()).orElseThrow();
        assertEquals(before, after,
                "residence is logical state: assigning it changes nothing about the building");
        assertEquals(Optional.of(household.id()),
                simulation.households().householdAtHome(home.id()).map(Household::id));
    }

    /**
     * A household lives there whether or not the building exists in the world yet.
     *
     * <p>The home here is a building whose construction has never been ticked and whose projection
     * was never requested, in a world whose every chunk check answers no. That is the whole point of
     * the slice: residence is a fact about a logical building, so it survives an unloaded chunk, an
     * unprojected structure and a construction that has not finished.
     */
    @Test
    void aHouseholdLivesInABuildingThatHasNoBlocksAnywhere() {
        WorldSimulation simulation = world();
        Building home = building(simulation, AQUILEIA, 500);
        Household household = simulation.createHousehold(AQUILEIA);
        simulation.assignHouseholdHome(household.id(), home.id());

        Building unbuilt = simulation.buildings().find(home.id()).orElseThrow();
        assertFalse(unbuilt.construction().isComplete(), "a new building has not finished building");
        assertEquals(BuildingProjection.Status.NOT_STARTED, unbuilt.projection().status());
        assertEquals(0, unbuilt.projection().confirmedCount());

        assertEquals(Optional.of(home.id()),
                simulation.households().find(household.id()).orElseThrow().home(),
                "the household lives there regardless of what the world has been asked to build");
        assertFalse(NO_WORLD.isChunkLoaded(0, 0), "this fixture can never see a loaded chunk");
    }

    /** A building is one household's home; another household cannot claim it. */
    @Test
    void aBuildingIsTheHomeOfAtMostOneHousehold() {
        WorldSimulation simulation = world();
        Building home = building(simulation, AQUILEIA, 100);
        Household first = simulation.createHousehold(AQUILEIA);
        Household second = simulation.createHousehold(AQUILEIA);
        simulation.assignHouseholdHome(first.id(), home.id());

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> simulation.assignHouseholdHome(second.id(), home.id()));

        assertTrue(thrown.getMessage().contains("already the home of household 1"), thrown.getMessage());
        assertTrue(simulation.households().find(second.id()).orElseThrow().home().isEmpty());
    }

    /** Asking for the home it already has changes nothing at all. */
    @Test
    void assigningTheSameHomeTwiceChangesNothing() {
        WorldSimulation simulation = world();
        Building home = building(simulation, AQUILEIA, 100);
        Household household = simulation.createHousehold(AQUILEIA);
        Household housed = simulation.assignHouseholdHome(household.id(), home.id());

        Household again = simulation.assignHouseholdHome(household.id(), home.id());

        assertSame(housed, again, "a repeated assignment is not a change and does not replace the record");
    }

    /** Moving house releases the old building for somebody else. */
    @Test
    void movingReleasesThePreviousHome() {
        WorldSimulation simulation = world();
        Building old = building(simulation, AQUILEIA, 100);
        Building replacement = building(simulation, AQUILEIA, 200);
        Household first = simulation.createHousehold(AQUILEIA);
        Household second = simulation.createHousehold(AQUILEIA);
        simulation.assignHouseholdHome(first.id(), old.id());

        Household moved = simulation.assignHouseholdHome(first.id(), replacement.id());

        assertEquals(Optional.of(replacement.id()), moved.home());
        assertTrue(simulation.households().householdAtHome(old.id()).isEmpty());
        assertEquals(Optional.of(first.id()),
                simulation.households().householdAtHome(replacement.id()).map(Household::id));
        assertEquals(second.id(), simulation.assignHouseholdHome(second.id(), old.id()).id());
    }

    /** A home must exist and belong to the same settlement as the household. */
    @Test
    void aHomeMustExistAndBelongToTheSameSettlement() {
        WorldSimulation simulation = world();
        Building elsewhere = building(simulation, RAVENNA, 100);
        Household household = simulation.createHousehold(AQUILEIA);

        IllegalArgumentException missing = assertThrows(IllegalArgumentException.class,
                () -> simulation.assignHouseholdHome(household.id(), BuildingId.of(99L)));
        assertTrue(missing.getMessage().contains("no building with id 99"), missing.getMessage());

        IllegalArgumentException wrongSettlement = assertThrows(IllegalArgumentException.class,
                () -> simulation.assignHouseholdHome(household.id(), elsewhere.id()));
        assertTrue(wrongSettlement.getMessage().contains("belongs to settlement 2"),
                wrongSettlement.getMessage());
        assertTrue(simulation.households().find(household.id()).orElseThrow().home().isEmpty());
    }

    /** Clearing a home leaves the members and the building exactly as they were. */
    @Test
    void clearingTheHomeLeavesTheMembersAndTheBuildingAlone() {
        WorldSimulation simulation = world();
        Person lucia = simulation.createPerson("Lucia", AQUILEIA, Optional.empty());
        Building home = building(simulation, AQUILEIA, 100);
        Household household = simulation.createHousehold(AQUILEIA);
        simulation.addHouseholdMember(household.id(), lucia.id());
        simulation.assignHouseholdHome(household.id(), home.id());

        Household cleared = simulation.clearHouseholdHome(household.id());

        assertTrue(cleared.home().isEmpty());
        assertEquals(List.of(lucia.id()), cleared.members());
        assertEquals(1, simulation.households().size(), "clearing a home does not dissolve the household");
        assertTrue(simulation.buildings().find(home.id()).isPresent(), "the building still exists");
        assertTrue(simulation.households().householdAtHome(home.id()).isEmpty());
    }

    /** Clearing a home that was never set changes nothing. */
    @Test
    void clearingAHomeThatIsNotSetChangesNothing() {
        WorldSimulation simulation = world();
        Household household = simulation.createHousehold(AQUILEIA);

        Household again = simulation.clearHouseholdHome(household.id());

        assertSame(household, again);
        assertTrue(simulation.households().find(household.id()).orElseThrow().home().isEmpty());
    }

    // ------------------------------------------------------------------------------------------
    // Derived lookups
    // ------------------------------------------------------------------------------------------

    /** Which household a person is in is derived from membership, not stored a second time. */
    @Test
    void aPersonsHouseholdIsDerivedFromMembership() {
        WorldSimulation simulation = world();
        Person lucia = simulation.createPerson("Lucia", AQUILEIA, Optional.empty());
        Person marco = simulation.createPerson("Marco", AQUILEIA, Optional.empty());
        Household household = simulation.createHousehold(AQUILEIA);
        simulation.addHouseholdMember(household.id(), lucia.id());

        assertEquals(Optional.of(household.id()), simulation.householdOf(lucia.id()).map(Household::id));
        assertTrue(simulation.householdOf(marco.id()).isEmpty(),
                "a person in no household has no household");
        assertTrue(simulation.householdOf(PersonId.of(99L)).isEmpty());
    }

    /**
     * The residence chain a person can be read through: person, household, home, building.
     *
     * <p>Nothing was added to {@link Person} for this and nothing needs to be — the person has no
     * household field and no location, and every step is either a derived lookup or the building's
     * own record.
     */
    @Test
    void aPersonsHomeIsReachedThroughTheirHousehold() {
        WorldSimulation simulation = world();
        Person lucia = simulation.createPerson("Lucia", AQUILEIA, Optional.empty());
        Building home = building(simulation, AQUILEIA, 100);
        Household household = simulation.createHousehold(AQUILEIA);
        simulation.addHouseholdMember(household.id(), lucia.id());
        simulation.assignHouseholdHome(household.id(), home.id());

        Optional<BuildingId> reached = simulation.householdOf(lucia.id()).flatMap(Household::home);

        assertEquals(Optional.of(home.id()), reached);
        assertEquals(simulation.buildings().find(home.id()).orElseThrow().anchor(),
                simulation.buildings().find(reached.orElseThrow()).orElseThrow().anchor(),
                "where the person lives is the building's own record, not a coordinate on the person");
    }

    // ------------------------------------------------------------------------------------------
    // Persistence
    // ------------------------------------------------------------------------------------------

    /** Identity, membership order, home and everything else survive a save and a reload. */
    @Test
    void householdsSurviveSaveAndReload() {
        WorldSimulation simulation = world();
        Person lucia = simulation.createPerson("Lucia", AQUILEIA, Optional.empty());
        Person marco = simulation.createPerson("Marco", AQUILEIA, Optional.empty());
        Building home = building(simulation, AQUILEIA, 100);
        Household housed = simulation.createHousehold(AQUILEIA);
        simulation.addHouseholdMember(housed.id(), marco.id());
        simulation.addHouseholdMember(housed.id(), lucia.id());
        simulation.assignHouseholdHome(housed.id(), home.id());
        Household homeless = simulation.createHousehold(RAVENNA);

        WorldSimulation reloaded = reload(simulation);

        assertEquals(simulation.households().all(), reloaded.households().all(),
                "a household must come back exactly as it went in, order included");
        assertEquals(List.of(marco.id(), lucia.id()),
                reloaded.households().find(housed.id()).orElseThrow().members());
        assertEquals(Optional.of(home.id()), reloaded.households().find(housed.id()).orElseThrow().home());
        assertTrue(reloaded.households().find(homeless.id()).orElseThrow().home().isEmpty());
        assertEquals(Optional.of(housed.id()), reloaded.householdOf(lucia.id()).map(Household::id),
                "the derived lookup still works after a reload");
        assertEquals(Optional.of(housed.id()),
                reloaded.households().householdAtHome(home.id()).map(Household::id));
    }

    /** A household's members and home stay put while everybody in it is abstract. */
    @Test
    void householdsSurviveRestartWithNoMaterializedMembers() {
        WorldSimulation simulation = world();
        Person lucia = simulation.createPerson("Lucia", AQUILEIA, Optional.empty());
        Household household = simulation.createHousehold(AQUILEIA);
        simulation.addHouseholdMember(household.id(), lucia.id());
        assertFalse(simulation.persons().find(lucia.id()).orElseThrow().projectionActive());

        WorldSimulation reloaded = reload(simulation);

        assertFalse(reloaded.persons().find(lucia.id()).orElseThrow().projectionActive());
        assertEquals(List.of(lucia.id()),
                reloaded.households().find(household.id()).orElseThrow().members());
        assertEquals(Optional.of(household.id()), reloaded.householdOf(lucia.id()).map(Household::id));
    }

    /** No duplicate identity or reverse relationship is silently shadowed on the restore path. */
    @Test
    void restoreRejectsDuplicateHouseholdIdsAndConflictingMembershipOrHomes() {
        Household household = new Household(HouseholdId.of(1L), AQUILEIA, List.of(), Optional.empty());
        IllegalArgumentException duplicateId = assertThrows(IllegalArgumentException.class,
                () -> Households.restore(List.of(household, household)));
        assertTrue(duplicateId.getMessage().contains("duplicate household id"), duplicateId.getMessage());

        PersonId resident = PersonId.of(1L);
        Household firstMember = new Household(HouseholdId.of(1L), AQUILEIA,
                List.of(resident), Optional.empty());
        Household secondMember = new Household(HouseholdId.of(2L), AQUILEIA,
                List.of(resident), Optional.empty());
        IllegalArgumentException duplicateMember = assertThrows(IllegalArgumentException.class,
                () -> Households.restore(List.of(firstMember, secondMember)));
        assertTrue(duplicateMember.getMessage().contains("is a member of household 1 and of household 2"),
                duplicateMember.getMessage());

        BuildingId home = BuildingId.of(1L);
        Household firstHome = new Household(HouseholdId.of(1L), AQUILEIA,
                List.of(), Optional.of(home));
        Household secondHome = new Household(HouseholdId.of(2L), AQUILEIA,
                List.of(), Optional.of(home));
        IllegalArgumentException duplicateHome = assertThrows(IllegalArgumentException.class,
                () -> Households.restore(List.of(firstHome, secondHome)));
        assertTrue(duplicateHome.getMessage().contains("is the home of household 1 and of household 2"),
                duplicateHome.getMessage());
    }

    /** Restraint, not tidiness: nothing is invented for a world that recorded no households. */
    @Test
    void restoringNoHouseholdsGivesAnEmptyWorldNotAnInventedOne() {
        WorldSimulation simulation = world();
        simulation.createPerson("Lucia", AQUILEIA, Optional.empty());
        building(simulation, AQUILEIA, 100);

        SimulationData saved = new SimulationData(SimulationData.CURRENT_VERSION, simulation.tickCount(),
                simulation.randomSeed(), simulation.settlements().all(), simulation.persons().all(),
                simulation.buildings().all(), List.of(), simulation.history().all());
        SimulationData migrated = SimulationDataMigrations.migrate(saved);

        assertTrue(migrated.households().isEmpty());
        WorldSimulation reloaded = reload(simulation);
        assertEquals(0, reloaded.households().size());
        assertEquals(1, reloaded.persons().size(), "the people are untouched by having no households");
    }

    // ------------------------------------------------------------------------------------------
    // An inconsistent persisted world is a corrupt document
    // ------------------------------------------------------------------------------------------

    /** A household cannot reference a settlement, a person or a building the world does not have. */
    @Test
    void persistedDataRejectsAHouseholdInAMissingSettlement() {
        List<Settlement> settlements = List.of(settlement(AQUILEIA));
        Household household = household(SettlementId.of(9L), List.of(), Optional.empty());

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> new SimulationData(SimulationData.CURRENT_VERSION, 0L, SimulationData.DEFAULT_SEED,
                        settlements, List.of(), List.of(), List.of(household), List.of()));

        assertTrue(thrown.getMessage().contains("references missing settlement 9"), thrown.getMessage());
    }

    @Test
    void persistedDataRejectsAMissingHome() {
        List<Settlement> settlements = List.of(settlement(AQUILEIA));
        Household household = household(AQUILEIA, List.of(), Optional.of(BuildingId.of(9L)));

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> new SimulationData(SimulationData.CURRENT_VERSION, 0L, SimulationData.DEFAULT_SEED,
                        settlements, List.of(), List.of(), List.of(household), List.of()));

        assertTrue(thrown.getMessage().contains("references missing building 9"), thrown.getMessage());
    }

    @Test
    void persistedDataRejectsAMemberWhoDoesNotExist() {
        List<Settlement> settlements = List.of(settlement(AQUILEIA));
        Household household = household(AQUILEIA, List.of(PersonId.of(9L)), Optional.empty());

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> new SimulationData(SimulationData.CURRENT_VERSION, 0L, SimulationData.DEFAULT_SEED,
                        settlements, List.of(), List.of(), List.of(household), List.of()));

        assertTrue(thrown.getMessage().contains("references missing person 9"), thrown.getMessage());
    }

    @Test
    void persistedDataRejectsACrossSettlementMember() {
        List<Settlement> settlements = List.of(settlement(AQUILEIA), settlement(RAVENNA));
        Person roman = new Person(PersonId.of(1L), "Roman", RAVENNA, true, 0L, false);
        Household household = household(AQUILEIA, List.of(roman.id()), Optional.empty());

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> new SimulationData(SimulationData.CURRENT_VERSION, 0L, SimulationData.DEFAULT_SEED,
                        settlements, List.of(roman), List.of(), List.of(household), List.of()));

        assertTrue(thrown.getMessage().contains("but member 1 belongs to settlement 2"),
                thrown.getMessage());
    }

    @Test
    void persistedDataRejectsAPersonInTwoHouseholds() {
        List<Settlement> settlements = List.of(settlement(AQUILEIA));
        Person lucia = new Person(PersonId.of(1L), "Lucia", AQUILEIA, true, 0L, false);
        Household first = household(HouseholdId.of(1L), AQUILEIA, List.of(lucia.id()), Optional.empty());
        Household second = household(HouseholdId.of(2L), AQUILEIA, List.of(lucia.id()), Optional.empty());

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> new SimulationData(SimulationData.CURRENT_VERSION, 0L, SimulationData.DEFAULT_SEED,
                        settlements, List.of(lucia), List.of(), List.of(first, second), List.of()));

        assertTrue(thrown.getMessage().contains("is a member of household 1 and of household 2"),
                thrown.getMessage());
    }

    @Test
    void persistedDataRejectsDuplicateHouseholdIds() {
        List<Settlement> settlements = List.of(settlement(AQUILEIA));
        Household household = household(HouseholdId.of(1L), AQUILEIA, List.of(), Optional.empty());

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> new SimulationData(SimulationData.CURRENT_VERSION, 0L, SimulationData.DEFAULT_SEED,
                        settlements, List.of(), List.of(), List.of(household, household), List.of()));

        assertTrue(thrown.getMessage().contains("duplicate household id: 1"), thrown.getMessage());
    }

    @Test
    void persistedDataRejectsABuildingThatIsTheHomeOfTwoHouseholds() {
        List<Settlement> settlements = List.of(settlement(AQUILEIA));
        Building home = new Building(BuildingId.of(1L), BuildingType.HALL, AQUILEIA,
                WorldPosition.overworld(0, 0), 70, Construction.starting(), BuildingProjection.notStarted());
        Household first = household(HouseholdId.of(1L), AQUILEIA, List.of(), Optional.of(home.id()));
        Household second = household(HouseholdId.of(2L), AQUILEIA, List.of(), Optional.of(home.id()));

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> new SimulationData(SimulationData.CURRENT_VERSION, 0L, SimulationData.DEFAULT_SEED,
                        settlements, List.of(), List.of(home), List.of(first, second), List.of()));

        assertTrue(thrown.getMessage().contains("is the home of household 1 and of household 2"),
                thrown.getMessage());
    }

    /** A home in another settlement is refused on disk exactly as it is by the operation. */
    @Test
    void persistedDataRejectsAHomeInAnotherSettlement() {
        List<Settlement> settlements = List.of(settlement(AQUILEIA), settlement(RAVENNA));
        Building elsewhere = new Building(BuildingId.of(1L), BuildingType.HALL, RAVENNA,
                WorldPosition.overworld(0, 0), 70, Construction.starting(), BuildingProjection.notStarted());
        Household household = household(AQUILEIA, List.of(), Optional.of(elsewhere.id()));

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> new SimulationData(SimulationData.CURRENT_VERSION, 0L, SimulationData.DEFAULT_SEED,
                        settlements, List.of(), List.of(elsewhere), List.of(household), List.of()));

        assertTrue(thrown.getMessage().contains("belongs to settlement 2"), thrown.getMessage());
    }

    // ------------------------------------------------------------------------------------------
    // Neighbours are untouched
    // ------------------------------------------------------------------------------------------

    /** Households change nothing about settlements, people, buildings or history. */
    @Test
    void householdsLeaveSettlementsPeopleBuildingsAndHistoryAlone() {
        WorldSimulation simulation = world();
        Person lucia = simulation.createPerson("Lucia", AQUILEIA, Optional.empty());
        Building home = building(simulation, AQUILEIA, 100);
        Settlement before = simulation.settlements().find(AQUILEIA).orElseThrow();
        Person personBefore = simulation.persons().find(lucia.id()).orElseThrow();
        Building buildingBefore = simulation.buildings().find(home.id()).orElseThrow();
        int factsBefore = simulation.history().size();

        Household household = simulation.createHousehold(AQUILEIA);
        simulation.addHouseholdMember(household.id(), lucia.id());
        simulation.assignHouseholdHome(household.id(), home.id());
        simulation.clearHouseholdHome(household.id());

        assertEquals(before, simulation.settlements().find(AQUILEIA).orElseThrow());
        assertEquals(personBefore, simulation.persons().find(lucia.id()).orElseThrow());
        assertEquals(buildingBefore, simulation.buildings().find(home.id()).orElseThrow());
        assertEquals(factsBefore, simulation.history().size(),
                "ordinary state changes are not history facts");
    }

    // ------------------------------------------------------------------------------------------
    // Harness
    // ------------------------------------------------------------------------------------------

    /** A world with two settlements and nothing else: no people, no buildings, no households. */
    private static WorldSimulation world() {
        WorldSimulation simulation = new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, NO_WORLD, Settlements.empty(),
                        WorldHistory.empty(), new SimulationRandom(SimulationData.DEFAULT_SEED),
                        Persons.empty(), Buildings.empty(), Households.empty()),
                List.of(new ConstructionSubsystem()));
        simulation.foundSettlement("Aquileia", WorldPosition.overworld(0, 0));
        simulation.foundSettlement("Ravenna", WorldPosition.overworld(200, 200));
        return simulation;
    }

    private static Building building(WorldSimulation simulation, SettlementId settlement, int x) {
        return simulation.createBuilding(BuildingType.HALL, settlement, WorldPosition.overworld(x, 0), 70);
    }

    private static Household household(SettlementId settlementId, List<PersonId> members,
            Optional<BuildingId> home) {
        return household(HouseholdId.of(1L), settlementId, members, home);
    }

    private static Household household(HouseholdId id, SettlementId settlementId, List<PersonId> members,
            Optional<BuildingId> home) {
        return new Household(id, settlementId, members, home);
    }

    private static Settlement settlement(SettlementId id) {
        return new Settlement(id, "Settlement " + id.value(), SimulationTime.of(0L),
                WorldPosition.overworld(0, 0), Settlement.INITIAL_POPULATION, Settlement.INITIAL_CAPACITY);
    }

    /** The persisted projection of a live simulation. */
    private static SimulationData data(WorldSimulation simulation) {
        // The production source of a document rather than a hand-built one, so a collection added to
        // the model reaches this mirror without an argument being remembered here.
        return simulation.captureSnapshot().document();
    }

    /** The save/load round trip, through the persisted shape and the real migration chain. */
    private static WorldSimulation reload(WorldSimulation simulation) {
        SimulationData migrated = SimulationDataMigrations.migrate(data(simulation));
        return new WorldSimulation(
                new SimulationContext(SimulationTime.of(migrated.tick()), NO_WORLD,
                        Settlements.restore(migrated.settlements()),
                        WorldHistory.restore(migrated.history()),
                        new SimulationRandom(migrated.seed()),
                        Persons.restore(migrated.people()),
                        Buildings.restore(migrated.buildings()),
                        Households.restore(migrated.households()),
                        EndedPairs.restore(migrated.endedPairs())),
                List.of(new ConstructionSubsystem()));
    }
}
