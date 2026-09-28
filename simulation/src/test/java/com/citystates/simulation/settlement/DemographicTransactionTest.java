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
import org.junit.jupiter.api.Test;

/**
 * What every demographic transaction leaves behind: one number, and it is the number of living
 * identities.
 *
 * <p>Where {@link PopulationReconciliationTest} is about the load, this file is about the running
 * world. Each operation that creates, kills or fails to create a person is checked for the same
 * property — the settlement's count and the living identities agree afterwards — because that is the
 * invariant that makes the count a projection rather than a second statement
 * ({@code docs/adr/0035-demographic-authority.md}). The last test is the one exception, kept visible
 * on purpose: the reserved legacy daily step still moves the count with nobody behind the movement,
 * and it is what the next slice has to decide about.
 */
class DemographicTransactionTest {

    private static final long SEED = 0xE4_2C02L;
    private static final SettlementId AQUILEIA = SettlementId.of(1L);
    private static final SettlementId RAVENNA = SettlementId.of(2L);
    private static final long DAY = SimulationTime.TICKS_PER_DAY;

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
        world.createPerson("Existing", AQUILEIA);

        List<PersonDraft> drafts = new ArrayList<>();
        for (int index = 0; index < 50; index++) {
            drafts.add(new PersonDraft("Aquileian " + index, AQUILEIA));
        }
        for (int index = 0; index < 30; index++) {
            drafts.add(new PersonDraft("Ravennan " + index, RAVENNA));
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
        world.createPeople(List.of(new PersonDraft("Aulus", AQUILEIA),
                new PersonDraft("Berta", AQUILEIA)));
        Settlement before = world.settlements().find(AQUILEIA).orElseThrow();

        assertThrows(IllegalArgumentException.class, () -> world.createPeople(List.of(
                new PersonDraft("Corvus", AQUILEIA), new PersonDraft("Missing", SettlementId.of(404L)))));

        assertEquals(2L, population(world, AQUILEIA), "the whole batch failed with no partial commit");
        assertEquals(2, world.persons().size());
        assertEquals(before, world.settlements().find(AQUILEIA).orElseThrow(),
                "the settlement record is the same value it was");

        Person next = world.createPerson("Corvus", AQUILEIA);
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
        Person lucia = world.createPerson("Lucia", AQUILEIA);
        Person marco = world.createPerson("Marco", AQUILEIA);
        Household household = world.createHousehold(AQUILEIA);
        world.addHouseholdMember(household.id(), lucia.id());
        world.addHouseholdMember(household.id(), marco.id());
        assertEquals(2L, population(world, AQUILEIA));

        Person born = world.birthPerson("Giulia", lucia.id(), marco.id(), household.id());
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
        Person person = world.createPerson("Aulus", RAVENNA);
        world.createPerson("Berta", RAVENNA);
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
        Person lucia = world.createPerson("Lucia", AQUILEIA);
        Person marco = world.createPerson("Marco", AQUILEIA);
        Household household = world.createHousehold(AQUILEIA);
        assertTrue(world.history().all().isEmpty(), "three creations wrote no history");

        world.birthPerson("Giulia", lucia.id(), marco.id(), household.id());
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

        List<Person> cohort = world.createPeople(List.of(new PersonDraft("Newcomer", AQUILEIA),
                new PersonDraft("Another", AQUILEIA)));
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
     * The reserved contradiction, kept where a reader can see it: the legacy daily step still moves the
     * settlement's count with no identity behind the movement, so a world that has been ticking can
     * disagree with its own records — and the next load takes the movement away.
     *
     * <p>This is Campaign E's one remaining exit criterion and the subject of the next slice. It is
     * asserted rather than hidden so that removing it is a decision with a failing test to update.
     */
    @Test
    void theLegacyDailyStepStillMovesTheCountWithNobodyBehindIt() {
        WorldSimulation world = world();
        world.createPeople(List.of(new PersonDraft("Aulus", AQUILEIA),
                new PersonDraft("Berta", AQUILEIA)));

        for (long tick = 0L; tick < DAY * 5L; tick++) {
            world.tick();
        }

        assertEquals(7L, population(world, AQUILEIA),
                "five days of the step, on top of the two identities it knows nothing about");
        assertEquals(2L, world.livingPopulationOf(AQUILEIA), "and the identities never moved");
        assertEquals(5L, world.demographicCoverageOf(AQUILEIA).orElseThrow().representationGap(),
                "which the coverage view reports honestly, with its sign");

        WorldSimulation reloaded = new WorldSimulation(new SimulationContext(
                SimulationTime.of(world.tickCount()), UNREADABLE_WORLD,
                Settlements.restore(world.settlements().all()),
                WorldHistory.restore(world.history().all()), new SimulationRandom(world.randomSeed()),
                Persons.restore(world.persons().all()), Buildings.restore(world.buildings().all()),
                Households.restore(world.households().all())), List.of(new PopulationSubsystem()));

        assertEquals(2L, population(reloaded, AQUILEIA),
                "the step's five people do not survive a load: the identities are the population");
        assertEquals(0L, population(reloaded, RAVENNA),
                "and the settlement nobody lives in loses the five the step invented for it too");
        assertEquals(2, reloaded.populationCorrections().size(), "one per settlement, in creation order");
        assertEquals(new Settlements.PopulationCorrection(AQUILEIA, "Aquileia", 7L, 2L),
                reloaded.populationCorrections().get(0));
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
                List.of(new PopulationSubsystem()));
    }

    private static long population(WorldSimulation world, SettlementId id) {
        return world.settlements().find(id).orElseThrow().population();
    }
}
