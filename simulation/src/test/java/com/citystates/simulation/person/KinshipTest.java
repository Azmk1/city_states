package com.citystates.simulation.person;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.data.SimulationDataMigrations;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Persistent person-to-person facts, proven in the pure model with no entities or chunks. */
class KinshipTest {

    private static final SettlementId AQUILEIA = SettlementId.of(1L);

    private static final WorldView NO_WORLD = new WorldView() {
        @Override
        public long worldGameTime() {
            throw new AssertionError("kinship must not read game time");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("kinship must not inspect or load chunks");
        }
    };

    @Test
    void twoParentsKeepAssignmentOrderAndDerivedChildrenAreInPersonCreationOrder() {
        WorldSimulation simulation = world();
        Person child = simulation.createPerson("Child", AQUILEIA, Optional.empty());
        Person firstParent = simulation.createPerson("First", AQUILEIA, Optional.empty());
        Person secondParent = simulation.createPerson("Second", AQUILEIA, Optional.empty());
        Person laterChild = simulation.createPerson("Later", AQUILEIA, Optional.empty());

        simulation.assignParent(child.id(), secondParent.id());
        simulation.assignParent(child.id(), firstParent.id());
        simulation.assignParent(laterChild.id(), firstParent.id());

        assertEquals(List.of(secondParent.id(), firstParent.id()), simulation.parentsOf(child.id()).orElseThrow());
        assertEquals(List.of(child.id(), laterChild.id()), simulation.childrenOf(firstParent.id()).orElseThrow());
        assertEquals(List.of(child.id()), simulation.childrenOf(secondParent.id()).orElseThrow());
        assertTrue(simulation.parentsOf(PersonId.of(99L)).isEmpty());
        assertTrue(simulation.childrenOf(PersonId.of(99L)).isEmpty());
    }

    @Test
    void rejectsSelfDuplicateMissingThirdParentAndDirectAncestryCyclesWithoutMutation() {
        WorldSimulation simulation = world();
        Person child = simulation.createPerson("Child", AQUILEIA, Optional.empty());
        Person parent = simulation.createPerson("Parent", AQUILEIA, Optional.empty());
        Person other = simulation.createPerson("Other", AQUILEIA, Optional.empty());
        Person third = simulation.createPerson("Third", AQUILEIA, Optional.empty());

        assertThrows(IllegalArgumentException.class, () -> simulation.assignParent(child.id(), child.id()));
        assertThrows(IllegalArgumentException.class,
                () -> simulation.assignParent(child.id(), PersonId.of(99L)));
        simulation.assignParent(child.id(), parent.id());
        assertThrows(IllegalArgumentException.class, () -> simulation.assignParent(child.id(), parent.id()));
        simulation.assignParent(parent.id(), other.id());
        assertThrows(IllegalArgumentException.class,
                () -> simulation.assignParent(other.id(), child.id()),
                "assigning child as ancestor of an ancestor would close the direct cycle");
        simulation.assignParent(child.id(), third.id());
        Person fourth = simulation.createPerson("Fourth", AQUILEIA, Optional.empty());
        assertThrows(IllegalArgumentException.class, () -> simulation.assignParent(child.id(), fourth.id()));

        assertEquals(List.of(parent.id(), third.id()), simulation.parentsOf(child.id()).orElseThrow());
        assertEquals(List.of(other.id()), simulation.parentsOf(parent.id()).orElseThrow());
        assertTrue(simulation.parentsOf(other.id()).orElseThrow().isEmpty(),
                "a rejected cycle does not modify the candidate parent");
    }

    @Test
    void spouseIsSymmetricAndHasOneCanonicalStoredEndpoint() {
        WorldSimulation simulation = world();
        Person first = simulation.createPerson("First", AQUILEIA, Optional.empty());
        Person second = simulation.createPerson("Second", AQUILEIA, Optional.empty());

        simulation.establishSpouse(second.id(), first.id());

        assertEquals(Optional.of(second.id()), simulation.spouseOf(first.id()));
        assertEquals(Optional.of(first.id()), simulation.spouseOf(second.id()));
        assertEquals(Optional.of(second.id()),
                simulation.persons().find(first.id()).orElseThrow().canonicalSpouse());
        assertEquals(Optional.empty(), simulation.persons().find(second.id()).orElseThrow().canonicalSpouse());
    }

    @Test
    void rejectsSelfMarriageMissingPeopleAndAnySecondSpouseWithoutChangingExistingPairs() {
        WorldSimulation simulation = world();
        Person first = simulation.createPerson("First", AQUILEIA, Optional.empty());
        Person second = simulation.createPerson("Second", AQUILEIA, Optional.empty());
        Person third = simulation.createPerson("Third", AQUILEIA, Optional.empty());
        Person fourth = simulation.createPerson("Fourth", AQUILEIA, Optional.empty());

        assertThrows(IllegalArgumentException.class, () -> simulation.establishSpouse(first.id(), first.id()));
        assertThrows(IllegalArgumentException.class,
                () -> simulation.establishSpouse(first.id(), PersonId.of(99L)));
        simulation.establishSpouse(first.id(), second.id());
        assertThrows(IllegalArgumentException.class, () -> simulation.establishSpouse(first.id(), third.id()));
        assertThrows(IllegalArgumentException.class, () -> simulation.establishSpouse(third.id(), second.id()));
        simulation.establishSpouse(third.id(), fourth.id());

        assertEquals(Optional.of(second.id()), simulation.spouseOf(first.id()));
        assertEquals(Optional.of(first.id()), simulation.spouseOf(second.id()));
        assertEquals(Optional.of(fourth.id()), simulation.spouseOf(third.id()));
        assertEquals(Optional.of(third.id()), simulation.spouseOf(fourth.id()));
    }

    @Test
    void kinshipSurvivesDeathWithoutTouchingHouseholdsOrOtherWorldState() {
        WorldSimulation simulation = world();
        Person parent = simulation.createPerson("Parent", AQUILEIA, Optional.empty());
        Person spouse = simulation.createPerson("Spouse", AQUILEIA, Optional.empty());
        Person child = simulation.createPerson("Child", AQUILEIA, Optional.empty());
        simulation.assignParent(child.id(), parent.id());
        simulation.establishSpouse(parent.id(), spouse.id());
        Household household = simulation.createHousehold(AQUILEIA);
        simulation.addHouseholdMember(household.id(), parent.id());
        List<Household> householdsBefore = simulation.households().all();
        int factsBefore = simulation.history().size();

        Person projection = simulation.materializePerson(parent.id());
        assertTrue(simulation.recordPersonDeath(parent.id(), projection.projectionEpoch()));

        assertEquals(List.of(parent.id()), simulation.parentsOf(child.id()).orElseThrow());
        assertEquals(Optional.empty(), simulation.spouseOf(parent.id()),
                "the pair this death ended is no longer current, and the survivor is unpaired");
        assertEquals(Optional.empty(), simulation.spouseOf(spouse.id()),
                "from the survivor's side too, because the link is stored on one endpoint and read"
                        + " from both");
        assertEquals(1, simulation.endedPairs().size(),
                "and the relationship is not gone: it is one ended record, which is the whole"
                        + " difference between \"not current\" and \"never happened\"");
        assertTrue(simulation.endedPairs().get(0).involves(parent.id())
                        && simulation.endedPairs().get(0).involves(spouse.id()));
        assertEquals(List.of(child.id()), simulation.childrenOf(parent.id()).orElseThrow());
        assertFalse(simulation.persons().find(parent.id()).orElseThrow().alive());
        assertEquals(householdsBefore, simulation.households().all());
        assertEquals(1, simulation.history().size() - factsBefore,
                "only the existing death fact is recorded; kinship adds no history facts");
        assertFalse(simulation.persons().find(child.id()).orElseThrow().projectionActive());
    }

    @Test
    void relationshipsAreUnrelatedToHouseholdMembershipAndResidence() {
        WorldSimulation simulation = world();
        Person parent = simulation.createPerson("Parent", AQUILEIA, Optional.empty());
        Person child = simulation.createPerson("Child", AQUILEIA, Optional.empty());
        Person spouse = simulation.createPerson("Spouse", AQUILEIA, Optional.empty());
        simulation.assignParent(child.id(), parent.id());
        simulation.establishSpouse(parent.id(), spouse.id());
        List<Household> before = simulation.households().all();

        assertTrue(simulation.householdOf(parent.id()).isEmpty());
        assertTrue(simulation.householdOf(child.id()).isEmpty());
        assertTrue(simulation.householdOf(spouse.id()).isEmpty());
        assertEquals(List.of(parent.id()), simulation.parentsOf(child.id()).orElseThrow());
        assertEquals(Optional.of(spouse.id()), simulation.spouseOf(parent.id()));
        assertEquals(before, simulation.households().all());
        assertFalse(simulation.persons().find(parent.id()).orElseThrow().projectionActive());
        assertFalse(simulation.persons().find(child.id()).orElseThrow().projectionActive());
    }

    @Test
    void relationshipsSurviveSaveReloadExactlyIncludingADeadParentAndAnEndedPair() {
        WorldSimulation simulation = world();
        Person parent = simulation.createPerson("Parent", AQUILEIA, Optional.empty());
        Person coParent = simulation.createPerson("Co-parent", AQUILEIA, Optional.empty());
        Person child = simulation.createPerson("Child", AQUILEIA, Optional.empty());
        Person spouse = simulation.createPerson("Spouse", AQUILEIA, Optional.empty());
        simulation.assignParent(child.id(), coParent.id());
        simulation.assignParent(child.id(), parent.id());
        simulation.establishSpouse(spouse.id(), parent.id());
        Person projection = simulation.materializePerson(parent.id());
        simulation.recordPersonDeath(parent.id(), projection.projectionEpoch());
        List<Person> peopleBefore = simulation.persons().all();
        List<EndedPair> endedBefore = simulation.endedPairs();
        List<Household> householdsBefore = simulation.households().all();
        List<?> settlementsBefore = simulation.settlements().all();
        List<?> buildingsBefore = simulation.buildings().all();
        List<?> historyBefore = simulation.history().all();

        WorldSimulation reloaded = reload(simulation);

        assertEquals(peopleBefore, reloaded.persons().all(),
                "every identity comes back byte for byte, the cleared link included");
        assertEquals(endedBefore, reloaded.endedPairs(),
                "and the pair that ended comes back as exactly the record that was written — a restart"
                        + " cannot resurrect it as current, and cannot lose it either");
        assertEquals(List.of(coParent.id(), parent.id()), reloaded.parentsOf(child.id()).orElseThrow());
        assertEquals(List.of(child.id()), reloaded.childrenOf(parent.id()).orElseThrow());
        assertEquals(Optional.empty(), reloaded.spouseOf(parent.id()),
                "a dead parent is nobody's current spouse of record: the relationship is historical");
        assertEquals(Optional.empty(), reloaded.spouseOf(spouse.id()));
        assertEquals(householdsBefore, reloaded.households().all());
        assertEquals(settlementsBefore, reloaded.settlements().all());
        assertEquals(buildingsBefore, reloaded.buildings().all());
        assertEquals(historyBefore, reloaded.history().all());
        assertFalse(reloaded.persons().find(parent.id()).orElseThrow().alive());
        assertTrue(reloaded.persons().all().stream().noneMatch(Person::projectionActive));
    }

    @Test
    void restoreRejectsMissingParentsSpousesAndAmbiguousSpouseClaims() {
        Person person = person(1L, List.of(PersonId.of(99L)), Optional.empty());
        assertThrows(IllegalArgumentException.class, () -> Persons.restore(List.of(person)));

        Person missingSpouse = person(1L, List.of(), Optional.of(PersonId.of(99L)));
        assertThrows(IllegalArgumentException.class, () -> Persons.restore(List.of(missingSpouse)));

        Person first = person(1L, List.of(), Optional.of(PersonId.of(2L)));
        Person second = person(2L, List.of(), Optional.of(PersonId.of(3L)));
        Person third = person(3L, List.of(), Optional.empty());
        assertThrows(IllegalArgumentException.class, () -> Persons.restore(List.of(first, second, third)),
                "person 2 cannot be both spouse and canonical owner of a second pair");
    }

    @Test
    void restoreAndPersistedProjectionRejectParentCyclesEvenWhenBuiltOutsideOperations() {
        Person first = person(1L, List.of(PersonId.of(2L)), Optional.empty());
        Person second = person(2L, List.of(PersonId.of(1L)), Optional.empty());
        assertThrows(IllegalArgumentException.class, () -> Persons.restore(List.of(first, second)));
        assertThrows(IllegalArgumentException.class, () -> new SimulationData(
                SimulationData.CURRENT_VERSION, 0L, SimulationData.DEFAULT_SEED,
                List.of(settlement()), List.of(first, second), List.of(), List.of(), List.of()));
    }

    @Test
    void restoreRejectsDuplicateParentsAndPersonRejectsMoreThanTwoOrSelf() {
        assertThrows(IllegalArgumentException.class,
                () -> person(3L, List.of(PersonId.of(1L), PersonId.of(1L)), Optional.empty()));
        assertThrows(IllegalArgumentException.class,
                () -> person(1L, List.of(PersonId.of(1L)), Optional.empty()));
        assertThrows(IllegalArgumentException.class,
                () -> person(4L, List.of(PersonId.of(1L), PersonId.of(2L), PersonId.of(3L)),
                        Optional.empty()));
    }

    private static WorldSimulation world() {
        WorldSimulation simulation = new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, NO_WORLD, Settlements.empty(), WorldHistory.empty(),
                        new SimulationRandom(SimulationData.DEFAULT_SEED), Persons.empty(),
                        com.citystates.simulation.building.Buildings.empty(), Households.empty()),
                List.of());
        simulation.foundSettlement("Aquileia", WorldPosition.overworld(0, 0));
        return simulation;
    }

    private static WorldSimulation reload(WorldSimulation simulation) {
        // The production source of a document rather than a hand-built one: this is the snapshot a
        // live world captures, so every collection this build persists is in it and a new one cannot
        // be forgotten here.
        SimulationData saved = simulation.captureSnapshot().document();
        SimulationData migrated = SimulationDataMigrations.migrate(saved);
        return new WorldSimulation(new SimulationContext(SimulationTime.of(migrated.tick()), NO_WORLD,
                Settlements.restore(migrated.settlements()), WorldHistory.restore(migrated.history()),
                new SimulationRandom(migrated.seed()), Persons.restore(migrated.people()),
                com.citystates.simulation.building.Buildings.restore(migrated.buildings()),
                Households.restore(migrated.households()),
                EndedPairs.restore(migrated.endedPairs())), List.of());
    }

    private static Person person(long id, List<PersonId> parents, Optional<PersonId> spouse) {
        return new Person(PersonId.of(id), "Person " + id, AQUILEIA, true, 0L, false, parents, spouse);
    }

    private static com.citystates.simulation.settlement.Settlement settlement() {
        return new com.citystates.simulation.settlement.Settlement(AQUILEIA, "Aquileia", SimulationTime.ZERO,
                WorldPosition.overworld(0, 0));
    }
}
