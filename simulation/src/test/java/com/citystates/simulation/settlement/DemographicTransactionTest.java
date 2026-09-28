package com.citystates.simulation.settlement;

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
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.history.PersonBorn;
import com.citystates.simulation.history.PersonDied;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.person.Occupation;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonDraft;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.person.PersonLocation;
import com.citystates.simulation.person.Persons;
import com.citystates.simulation.resource.ResourceLedger;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * What every demographic transaction leaves behind: one number, and it is the number of living
 * identities.
 *
 * <p>Where {@link PopulationReconciliationTest} is about the load, this file is about the running
 * world. Each operation that creates, kills or fails to create a person is checked for the same
 * property — the settlement's count and the living identities agree afterwards — because that is the
 * invariant that makes the count a projection rather than a second statement
 * ({@code docs/adr/0035-demographic-authority.md}). The failure tests are here for the other half of
 * the contract: a transaction that refuses must leave <i>both</i> truths exactly as they were, so no
 * caller can observe a Person added without the count, a count moved without a Person, or a partly
 * applied cohort.
 */
class DemographicTransactionTest {

    private static final long SEED = 0xE4_2C02L;
    private static final SettlementId AQUILEIA = SettlementId.of(1L);
    private static final SettlementId RAVENNA = SettlementId.of(2L);

    private static final WorldView UNREADABLE_WORLD = new WorldView() {
        @Override
        public long worldGameTime() {
            throw new AssertionError("a demographic transaction must not read the Minecraft clock");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("a demographic transaction must not inspect or load chunks");
        }
    };

    /**
     * A cohort is one commit over two settlements' counts: each settlement moves by the identities
     * created in it, and by nothing else. There is no per-person increment that could half-succeed.
     */
    @Test
    void aCohortMovesEachSettlementsCountByItsOwnIdentities() {
        WorldSimulation world = world();
        world.createPerson("Existing", AQUILEIA, Optional.empty());

        List<PersonDraft> drafts = new ArrayList<>();
        for (int index = 0; index < 50; index++) {
            drafts.add(new PersonDraft(Optional.of("Aquileian " + index), AQUILEIA, Optional.empty()));
        }
        for (int index = 0; index < 30; index++) {
            drafts.add(new PersonDraft(Optional.of("Ravennan " + index), RAVENNA, Optional.empty()));
        }
        world.createPeople(drafts);

        assertEquals(51L, population(world, AQUILEIA));
        assertEquals(30L, population(world, RAVENNA));
        assertEquals(51L, world.livingPopulationOf(AQUILEIA));
        assertEquals(30L, world.livingPopulationOf(RAVENNA));
        assertEquals(0L, world.demographicCoverageOf(AQUILEIA).orElseThrow().representationGap());
        assertEquals(0L, world.demographicCoverageOf(RAVENNA).orElseThrow().representationGap());
    }

    /**
     * A refused cohort moves no count and consumes no identity. The validation happens before the
     * commit, so the world is exactly what it was and the next successful creation takes the id the
     * refused cohort would have used.
     */
    @Test
    void aRefusedCohortMovesNoCountAndConsumesNoId() {
        WorldSimulation world = world();
        world.createPeople(List.of(new PersonDraft(Optional.of("Aulus"), AQUILEIA, Optional.empty()),
                new PersonDraft(Optional.of("Berta"), AQUILEIA, Optional.empty())));
        Settlement before = world.settlements().find(AQUILEIA).orElseThrow();

        assertThrows(IllegalArgumentException.class, () -> world.createPeople(List.of(
                new PersonDraft(Optional.of("Corvus"), AQUILEIA, Optional.empty()), new PersonDraft(Optional.of("Missing"), SettlementId.of(404L), Optional.empty()))));

        assertEquals(2L, population(world, AQUILEIA), "the whole batch failed with no partial commit");
        assertEquals(2, world.persons().size());
        assertEquals(before, world.settlements().find(AQUILEIA).orElseThrow(),
                "the settlement record is the same value it was");

        Person next = world.createPerson("Corvus", AQUILEIA, Optional.empty());
        assertEquals(PersonId.of(3L), next.id(), "the refused identities were not consumed");
        assertEquals(3L, population(world, AQUILEIA));
    }

    /**
     * A birth and a logical death each move the count by exactly one, and the rest of the world stays
     * where it was: this is the pair of real demographic transitions the model has, and neither of them
     * is an aggregate mutation beside the records — the count is recomputed from the records the same
     * commit already holds.
     */
    @Test
    void birthAndLogicalDeathEachMoveTheCountByOne() {
        WorldSimulation world = world();
        Person lucia = world.createPerson("Lucia", AQUILEIA, Optional.empty());
        Person marco = world.createPerson("Marco", AQUILEIA, Optional.empty());
        Household household = world.createHousehold(AQUILEIA);
        world.addHouseholdMember(household.id(), lucia.id());
        world.addHouseholdMember(household.id(), marco.id());
        assertEquals(2L, population(world, AQUILEIA));

        Person born = world.birthPerson("Giulia", Optional.empty(),  lucia.id(), marco.id(), household.id());
        assertEquals(3L, population(world, AQUILEIA), "one more living identity exists");
        assertEquals(3L, world.livingPopulationOf(AQUILEIA));
        assertEquals(0L, world.demographicCoverageOf(AQUILEIA).orElseThrow().representationGap());

        assertTrue(world.recordLogicalDeath(marco.id()));
        assertEquals(2L, population(world, AQUILEIA), "and one of them stopped being living population");
        assertEquals(2L, world.livingPopulationOf(AQUILEIA));
        assertEquals(0L, world.demographicCoverageOf(AQUILEIA).orElseThrow().representationGap());
        assertFalse(world.persons().find(marco.id()).orElseThrow().alive(),
                "the dead identity is retained, not removed");
        assertTrue(world.persons().find(born.id()).orElseThrow().alive());

        assertFalse(world.recordLogicalDeath(marco.id()), "a repeated death is not a second subtraction");
        assertEquals(2L, population(world, AQUILEIA));
    }

    /**
     * The fenced physical-death handoff is the other terminal path, and it lands on the same count as
     * the logical one: a physical notification that proves it is current moves the same one person,
     * and a stale or repeated one moves nothing.
     */
    @Test
    void thePhysicalDeathHandoffMovesTheSameOnePerson() {
        WorldSimulation world = world();
        Person person = world.createPerson("Aulus", RAVENNA, Optional.empty());
        world.createPerson("Berta", RAVENNA, Optional.empty());
        assertEquals(2L, population(world, RAVENNA));

        Person projected = world.materializePerson(person.id());
        assertTrue(world.recordPersonDeath(projected.id(), projected.projectionEpoch()));

        assertEquals(1L, population(world, RAVENNA));
        assertEquals(1L, world.livingPopulationOf(RAVENNA));
        assertFalse(world.recordPersonDeath(projected.id(), projected.projectionEpoch()),
                "a duplicate notification is ignored");
        assertEquals(1L, population(world, RAVENNA), "so the count fell once, not twice");
    }

    /**
     * The transactions record what actually happened and invent nothing: a birth is one fact at the
     * current tick, a death is one fact, and a cohort — which is identity creation, not birth — writes
     * no fact at all, no birth time, no parent, no household and no occupation.
     */
    @Test
    void theTransactionsRecordOnlyWhatHappened() {
        WorldSimulation world = world();
        world.restoreTick(1200L);
        Person lucia = world.createPerson("Lucia", AQUILEIA, Optional.empty());
        Person marco = world.createPerson("Marco", AQUILEIA, Optional.empty());
        Household household = world.createHousehold(AQUILEIA);
        assertTrue(world.history().all().isEmpty(), "three creations wrote no history");

        world.birthPerson("Giulia", Optional.empty(),  lucia.id(), marco.id(), household.id());
        assertEquals(1, world.history().size());
        PersonBorn fact = (PersonBorn) world.history().all().get(0);
        assertEquals(SimulationTime.of(1200L), fact.at());
        assertEquals(fact.newborn().id(), world.persons().find(fact.newborn().id()).orElseThrow().id());
        assertEquals(fact.at(),
                world.persons().find(fact.newborn().id()).orElseThrow().birthAt().orElseThrow(),
                "the born person's own record carries the same time the fact does");

        assertTrue(world.recordLogicalDeath(marco.id()));
        assertEquals(2, world.history().size());
        assertTrue(world.history().all().get(1) instanceof PersonDied);

        List<Person> cohort = world.createPeople(List.of(new PersonDraft(Optional.of("Newcomer"), AQUILEIA, Optional.empty()),
                new PersonDraft(Optional.of("Another"), AQUILEIA, Optional.empty())));
        assertEquals(2, world.history().size(), "a cohort is not a birth and records no fact");
        for (Person person : cohort) {
            assertTrue(person.birthAt().isEmpty(), "and its people have an unknown birth, not an invented one");
            assertTrue(person.parents().isEmpty());
            assertTrue(world.households().householdOf(person.id()).isEmpty());
            assertEquals(Occupation.UNASSIGNED, person.occupation());
            assertEquals(PersonLocation.atSettlement(), person.location());
        }
        assertEquals(4L, population(world, AQUILEIA), "Giulia, Lucia and the two newcomers");
    }

    /**
     * A single creation that fails changes nothing at all — neither truth. The settlement is checked
     * before the identity is allocated, so no id is consumed and the count does not move.
     */
    @Test
    void aRefusedSingleCreationLeavesBothTruthsUnchanged() {
        WorldSimulation world = world();
        world.createPerson("Aulus", AQUILEIA, Optional.empty());
        Settlement before = world.settlements().find(AQUILEIA).orElseThrow();

        assertThrows(IllegalArgumentException.class,
                () -> world.createPerson("Nobody", SettlementId.of(404L), Optional.empty()));

        assertEquals(1L, population(world, AQUILEIA));
        assertEquals(1, world.persons().size());
        assertEquals(before, world.settlements().find(AQUILEIA).orElseThrow(),
                "a refused creation leaves the settlement record the same value it was");
        assertEquals(PersonId.of(2L), world.createPerson("Berta", AQUILEIA, Optional.empty()).id(),
                "the refused id was not consumed");
    }

    /**
     * A birth that fails one of its preconditions changes nothing: no identity, no membership, no
     * fact and no count. Each case is a check the transaction makes before it commits, so a caller
     * cannot get a half-born person out of any of them.
     */
    @Test
    void aRefusedBirthLeavesBothTruthsUnchanged() {
        WorldSimulation world = world();
        Person lucia = world.createPerson("Lucia", AQUILEIA, Optional.empty());
        Person marco = world.createPerson("Marco", AQUILEIA, Optional.empty());
        Household household = world.createHousehold(AQUILEIA);
        world.addHouseholdMember(household.id(), lucia.id());
        world.addHouseholdMember(household.id(), marco.id());
        int facts = world.history().size();

        // The same person named twice.
        assertThrows(IllegalArgumentException.class,
                () -> world.birthPerson("Self", Optional.empty(),  lucia.id(), lucia.id(), household.id()));
        // An unknown household.
        assertThrows(IllegalArgumentException.class,
                () -> world.birthPerson("Ghost", Optional.empty(),  lucia.id(), marco.id(), HouseholdId.of(404L)));
        // A dead parent.
        assertTrue(world.recordLogicalDeath(marco.id()));
        assertThrows(IllegalArgumentException.class,
                () -> world.birthPerson("Orphan", Optional.empty(),  lucia.id(), marco.id(), household.id()));

        assertEquals(1L, population(world, AQUILEIA), "Lucia alone is the living population");
        assertEquals(2, world.persons().size(), "no identity was born and none was consumed");
        assertEquals(facts + 1, world.history().size(), "the only fact is Marco's death");
    }

    /**
     * A refused death changes nothing: an already-dead person is reported as not transitioned, an
     * unknown one is refused, and neither moves the count nor appends a second fact.
     */
    @Test
    void aRefusedDeathLeavesBothTruthsUnchanged() {
        WorldSimulation world = world();
        Person aulus = world.createPerson("Aulus", AQUILEIA, Optional.empty());
        assertTrue(world.recordLogicalDeath(aulus.id()));
        int facts = world.history().size();

        assertFalse(world.recordLogicalDeath(aulus.id()), "a repeated death is not a second one");
        assertThrows(IllegalArgumentException.class, () -> world.recordLogicalDeath(PersonId.of(404L)));

        assertEquals(0L, population(world, AQUILEIA));
        assertEquals(facts, world.history().size(), "no second death fact was appended");
    }

    private static WorldSimulation world() {
        List<Settlement> settlements = List.of(
                new Settlement(AQUILEIA, "Aquileia", SimulationTime.ZERO, WorldPosition.overworld(0, 0),
                        0L, Settlement.INITIAL_CAPACITY, ResourceLedger.EMPTY),
                new Settlement(RAVENNA, "Ravenna", SimulationTime.ZERO, WorldPosition.overworld(200, 200),
                        0L, Settlement.INITIAL_CAPACITY, ResourceLedger.EMPTY));
        return new WorldSimulation(new SimulationContext(SimulationTime.ZERO, UNREADABLE_WORLD,
                Settlements.restore(settlements), WorldHistory.empty(), new SimulationRandom(SEED),
                Persons.empty(), Buildings.empty(), Households.empty()),
                List.of());
    }

    private static long population(WorldSimulation world, SettlementId id) {
        return world.settlements().find(id).orElseThrow().population();
    }
}
