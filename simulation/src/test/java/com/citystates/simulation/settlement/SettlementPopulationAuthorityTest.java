package com.citystates.simulation.settlement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.Subsystem;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.building.BuildingType;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.FoodSecurity;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.person.Occupation;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonDraft;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.person.Persons;
import com.citystates.simulation.resource.ResourceKind;
import com.citystates.simulation.resource.ResourceLedger;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * What a settlement's population <i>is</i>: a projection of the living identities that belong to it,
 * and nothing else.
 *
 * <p>This file is the execution of the authority decision in
 * {@code docs/adr/0035-demographic-authority.md}. It used to characterize a world with two
 * independently built statements about who is present, because that is what the model had; the
 * statements are now one, and what is worth pinning is the ownership map that makes them one and the
 * proof that no outcome-deciding rule reads the number the way an input would be read.
 *
 * <ul>
 *   <li>the count moves with the <b>living identities</b> — a creation, a cohort, a birth, a death,
 *       and the fenced physical-death handoff — and with nothing else at all;
 *   <li>the count and the identities agree after every one of those operations, and time passing
 *       changes neither: the legacy daily step that used to move the count with nobody behind it is
 *       retired, so no cadence can invent or erase a human;
 *   <li><b>no gameplay outcome reads the count</b>: two worlds with identical identities whose counts
 *       are 195 apart produce identical harvests, demand, allocation, food security, labor and
 *       coverage buckets.
 * </ul>
 *
 * <p>The world fixture throws from both {@code WorldView} methods, so nothing here can be satisfied by
 * a clock, a chunk or a loaded world.
 */
class SettlementPopulationAuthorityTest {

    private static final long SEED = 0xE4_0002L;
    private static final SettlementId AQUILEIA = SettlementId.of(1L);
    private static final SettlementId RAVENNA = SettlementId.of(2L);
    private static final WorldPosition ANCHOR = WorldPosition.overworld(64, -32);
    private static final long DAY = SimulationTime.TICKS_PER_DAY;

    private static final WorldView UNREADABLE_WORLD = new WorldView() {
        @Override
        public long worldGameTime() {
            throw new AssertionError("demographic authority must not read the Minecraft clock");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("demographic authority must not inspect or load chunks");
        }
    };

    // ---------------------------------------------------------------------------------------------
    // Who moves the count
    // ---------------------------------------------------------------------------------------------

    /**
     * The ownership map, executed: the count follows the living identities through creation, cohort,
     * birth and death, and a settlement with no records has no people.
     *
     * <p>If a later change makes a household, a membership, an occupation or a resource movement move
     * the count, this fails — and that would be a second population ontology arriving by accident
     * rather than by decision.
     */
    @Test
    void foundingHoldsNobodyAndEveryIdentityOperationMovesTheCountByItsIdentities() {
        WorldSimulation world = world(500L, AQUILEIA, RAVENNA);

        assertEquals(0L, population(world, AQUILEIA), "a settlement with no records has no people");
        assertEquals(0L, population(world, RAVENNA));

        List<Person> cohort = world.createPeople(List.of(
                new PersonDraft(Optional.of("Aulus"), AQUILEIA, Optional.empty()), new PersonDraft(Optional.of("Berta"), AQUILEIA, Optional.empty())));
        assertEquals(2L, population(world, AQUILEIA), "two living identities are two people");
        assertEquals(0L, population(world, RAVENNA), "and the other settlement heard nothing");

        Person single = world.createPerson("Corvus", AQUILEIA, Optional.empty());
        assertEquals(3L, population(world, AQUILEIA));

        Household household = world.createHousehold(AQUILEIA);
        world.addHouseholdMember(household.id(), cohort.get(0).id());
        world.addHouseholdMember(household.id(), cohort.get(1).id());
        assertEquals(3L, population(world, AQUILEIA),
                "a household holds people; it is not one, and it did not change the count");

        Person born = world.birthPerson("Daria", Optional.empty(),  cohort.get(0).id(), cohort.get(1).id(), household.id());
        assertEquals(4L, population(world, AQUILEIA), "a birth is a living identity arriving");

        assertTrue(world.recordLogicalDeath(single.id()));
        assertEquals(3L, population(world, AQUILEIA),
                "and a logical death is one leaving, with the identity retained");

        assertEquals(3L, world.livingPopulationOf(AQUILEIA));
        assertEquals(3L, coverage(world, AQUILEIA).livingPersonRecords());
        assertEquals(0L, coverage(world, AQUILEIA).representationGap());
        assertEquals(4, world.persons().size(), "four identities, three of them living");
        assertFalse(world.persons().find(single.id()).orElseThrow().alive());
        assertTrue(world.persons().find(born.id()).orElseThrow().alive());
    }

    /**
     * Everything that is not a living identity's arrival or departure moves the count by zero: a
     * home, an occupation, a location, a projection generation, a kinship link, a resource movement.
     *
     * <p>These are the neighbours of a demographic change, and the whole point of naming them is that
     * under the previous model some of them <i>could</i> have been argued to belong in the count. They
     * do not.
     */
    @Test
    void nothingButALivingIdentityMovesTheCount() {
        WorldSimulation world = world(500L, AQUILEIA);
        List<Person> people = world.createPeople(List.of(new PersonDraft(Optional.of("Aulus"), AQUILEIA, Optional.empty()),
                new PersonDraft(Optional.of("Berta"), AQUILEIA, Optional.empty()), new PersonDraft(Optional.of("Corvus"), AQUILEIA, Optional.empty())));
        long settled = population(world, AQUILEIA);
        assertEquals(3L, settled);

        Household household = world.createHousehold(AQUILEIA);
        world.addHouseholdMember(household.id(), people.get(0).id());
        world.assignOccupation(people.get(0).id(), Occupation.laborer());
        world.placePersonAtSettlement(people.get(0).id());
        world.assignParent(people.get(2).id(), people.get(0).id());
        world.establishSpouse(people.get(0).id(), people.get(1).id());
        world.creditResource(AQUILEIA, ResourceKind.FOOD, 500L);
        world.debitResource(AQUILEIA, ResourceKind.FOOD, 100L);
        world.materializePerson(people.get(2).id());
        world.dematerializePerson(people.get(2).id());
        world.createBuilding(BuildingType.HALL, AQUILEIA, WorldPosition.overworld(100, 200), 64);
        assertEquals(settled, population(world, AQUILEIA),
                "none of these is a person arriving or leaving");
        assertEquals(3L, world.livingPopulationOf(AQUILEIA));

        // The fenced physical-death handoff is the one other living-identity event, and it lowers the
        // count exactly once even when the notification is repeated or stale.
        Person current = world.materializePerson(people.get(2).id());
        assertTrue(world.recordPersonDeath(current.id(), current.projectionEpoch()));
        assertEquals(settled - 1L, population(world, AQUILEIA),
                "the physical authority reaches the same terminal state and the same count");
        assertFalse(world.recordPersonDeath(current.id(), current.projectionEpoch()),
                "a repeated notification is ignored");
        assertEquals(settled - 1L, population(world, AQUILEIA), "so the count did not fall twice");
    }

    /**
     * The invariant, over a world that keeps changing: after every identity operation, the stored
     * count, the grouped identity count and the coverage view's living count are the same number, and
     * the signed gap is zero.
     *
     * <p>One assertion repeated is the point. The gap is not a tolerated difference any more; it is a
     * measurement of staleness, and a world in which the model's own operations ran should read zero.
     */
    @Test
    void theCountAndTheIdentitiesAgreeAfterEveryOperation() {
        WorldSimulation world = world(500L, AQUILEIA, RAVENNA);
        Household home = world.createHousehold(AQUILEIA);
        assertAgrees(world, AQUILEIA);
        assertAgrees(world, RAVENNA);

        List<Person> cohort = world.createPeople(List.of(new PersonDraft(Optional.of("Aulus"), AQUILEIA, Optional.empty()),
                new PersonDraft(Optional.of("Berta"), AQUILEIA, Optional.empty())));
        assertAgrees(world, AQUILEIA);
        world.createPerson("Corvus", RAVENNA, Optional.empty());
        assertAgrees(world, RAVENNA);

        world.addHouseholdMember(home.id(), cohort.get(0).id());
        world.addHouseholdMember(home.id(), cohort.get(1).id());
        assertAgrees(world, AQUILEIA);

        world.birthPerson("Daria", Optional.empty(),  cohort.get(0).id(), cohort.get(1).id(), home.id());
        assertAgrees(world, AQUILEIA);

        assertTrue(world.recordLogicalDeath(cohort.get(0).id()));
        assertAgrees(world, AQUILEIA);

        Person witness = world.materializePerson(cohort.get(1).id());
        assertTrue(world.recordPersonDeath(witness.id(), witness.projectionEpoch()));
        assertAgrees(world, AQUILEIA);

        // One identity is left in each settlement, and neither count has borrowed from the other.
        assertEquals(1L, population(world, AQUILEIA), "the newborn, after two deaths");
        assertEquals(1L, population(world, RAVENNA), "the one person created there");
    }

    /**
     * A death in one settlement is a statement about that settlement. The other settlement's count is
     * the same record it was, not merely the same number.
     */
    @Test
    void aDeathLowersOnlyItsOwnSettlementsCount() {
        WorldSimulation world = world(500L, AQUILEIA, RAVENNA);
        Person aquileian = world.createPerson("Aulus", AQUILEIA, Optional.empty());
        world.createPerson("Berta", RAVENNA, Optional.empty());
        Settlement ravennaBefore = world.settlements().find(RAVENNA).orElseThrow();

        assertTrue(world.recordLogicalDeath(aquileian.id()));

        assertEquals(0L, population(world, AQUILEIA));
        assertEquals(ravennaBefore, world.settlements().find(RAVENNA).orElseThrow(),
                "the untouched settlement is the same record, not a copy of the same number");
        assertEquals(1L, world.livingPopulationOf(RAVENNA));
    }

    // ---------------------------------------------------------------------------------------------
    // What the count does not affect
    // ---------------------------------------------------------------------------------------------

    /**
     * Two worlds with identical identities and counts 195 apart produce identical outcomes.
     *
     * <p>No production path can drive the count away from the identities any more — that is the whole
     * result of this slice — so the divergence is injected here through the only writer left,
     * {@link Settlements#reconcileLivingPopulations}, purely to prove the other half: every outcome
     * the model can compute is unchanged by a stored count that disagrees. The harvest, the meal, what
     * the households remember, the food-stress view, labor and every identity-side coverage number are
     * compared; only {@code aggregatePopulation} and the gap it produces differ.
     */
    @Test
    void twoWorldsWithDifferentCountsProduceIdenticalOutcomes() {
        WorldSimulation drifted = mismatched(198L);
        WorldSimulation agreeing = mismatched(3L);

        tickOneDay(drifted);
        tickOneDay(agreeing);

        DemographicCoverage left = coverage(drifted, AQUILEIA);
        DemographicCoverage right = coverage(agreeing, AQUILEIA);
        assertNotEquals(left.aggregatePopulation(), right.aggregatePopulation(),
                "the two worlds really do disagree about the count");
        assertEquals(198L, left.aggregatePopulation(), "the injected count, which the day did not move");
        assertEquals(3L, right.aggregatePopulation(), "three living identities, and the day added none");
        assertEquals(195L, left.representationGap(),
                "the gap is the injected drift, measured against the three living identities");
        assertEquals(0L, right.representationGap(),
                "and the other world agrees with its identities exactly");

        assertEquals(right.livingPersonRecords(), left.livingPersonRecords());
        assertEquals(right.deadPersonRecords(), left.deadPersonRecords());
        assertEquals(right.householdedLiving(), left.householdedLiving());
        assertEquals(right.unhouseholdedLiving(), left.unhouseholdedLiving());
        assertEquals(right.householdFoodConsumers(), left.householdFoodConsumers());

        assertEquals(ledger(agreeing), ledger(drifted), "the harvest and the meal are identical");
        assertEquals(2L, ledger(drifted).quantity(ResourceKind.FOOD),
                "two living laborers harvest four units and two household members eat two");
        assertEquals(foodSecurity(drifted), foodSecurity(agreeing));
        assertEquals(drifted.foodStressOf(AQUILEIA).affectedPeople(),
                agreeing.foodStressOf(AQUILEIA).affectedPeople());
        assertEquals(workerIds(agreeing), workerIds(drifted));
        assertEquals(agreeing.livingPopulationOf(AQUILEIA), drifted.livingPopulationOf(AQUILEIA),
                "the identities that decide the outcomes are the same people in both worlds");
    }

    /**
     * The exact contradiction this slice removes, tested from the other side: time passing can no
     * longer manufacture or erase a human.
     *
     * <p>Seven living identities, a whole year of logical days and not one demographic event. The
     * retired daily step would once have walked the count towards capacity and back; now nothing moves
     * it, the identities do not move either, and a save and reload of the world needs no correction
     * because the two never disagreed.
     */
    @Test
    void aYearOfDaysWithNoDemographicEventNeitherGrowsNorShrinksThePopulation() {
        WorldSimulation world = world(500L, AQUILEIA);
        List<Person> people = world.createPeople(List.of(
                new PersonDraft(Optional.of("Aulus"), AQUILEIA, Optional.empty()), new PersonDraft(Optional.of("Berta"), AQUILEIA, Optional.empty()),
                new PersonDraft(Optional.of("Corvus"), AQUILEIA, Optional.empty()), new PersonDraft(Optional.of("Daria"), AQUILEIA, Optional.empty()),
                new PersonDraft(Optional.of("Egnatius"), AQUILEIA, Optional.empty()), new PersonDraft(Optional.of("Fausta"), AQUILEIA, Optional.empty()),
                new PersonDraft(Optional.of("Gaius"), AQUILEIA, Optional.empty())));
        assertEquals(7L, population(world, AQUILEIA));

        for (long day = 0L; day < 365L; day++) {
            tickOneDay(world);
        }

        assertEquals(7L, population(world, AQUILEIA),
                "a year of logical time moves no population without a Person transition");
        assertEquals(7L, world.livingPopulationOf(AQUILEIA));
        assertEquals(0L, coverage(world, AQUILEIA).representationGap());
        assertEquals(7, world.persons().size(), "and no identity was invented or discarded");

        WorldSimulation reloaded = reload(world);
        assertEquals(7L, population(reloaded, AQUILEIA));
        assertTrue(reloaded.populationCorrections().isEmpty(),
                "a world whose two statements never disagreed has nothing to correct at load");
        assertEquals(people.stream().map(Person::id).toList(),
                reloaded.persons().all().stream().map(Person::id).toList(),
                "the same identities, in the same order, through a save and a reload");
    }

    /**
     * Dead identities are never living population, and the count cannot be carried below zero.
     *
     * <p>Every death is a living identity leaving, so a settlement with nobody left reads zero — the
     * exact number of people it has. A change with no identity behind it is the one thing the retired
     * daily step used to do and the one thing the commit shape now refuses: a decrement from zero is an
     * invariant violation, not a state to clamp quietly into place.
     */
    @Test
    void deadIdentitiesAreNeverLivingPopulationAndTheCountNeverFallsBelowZero() {
        WorldSimulation world = world(0L, AQUILEIA);
        List<Person> people = world.createPeople(List.of(new PersonDraft(Optional.of("A"), AQUILEIA, Optional.empty()),
                new PersonDraft(Optional.of("B"), AQUILEIA, Optional.empty()), new PersonDraft(Optional.of("C"), AQUILEIA, Optional.empty())));
        assertTrue(world.recordLogicalDeath(people.get(0).id()));

        DemographicCoverage coverage = coverage(world, AQUILEIA);
        assertEquals(3L, coverage.personRecords(), "the dead record is retained, not deleted");
        assertEquals(2L, coverage.livingPersonRecords());
        assertEquals(1L, coverage.deadPersonRecords());
        assertEquals(2L, coverage.aggregatePopulation(), "two living identities, two people");
        assertEquals(0L, coverage.representationGap());

        assertTrue(world.recordLogicalDeath(people.get(1).id()));
        assertTrue(world.recordLogicalDeath(people.get(2).id()));
        assertEquals(0L, population(world, AQUILEIA),
                "the count reaches zero exactly as the last identity dies");
        assertEquals(0L, world.livingPopulationOf(AQUILEIA));
        assertEquals(3, world.persons().size(), "and every identity is retained");

        // The count cannot be pushed below zero. The one place that could was the legacy daily step;
        // a decrement with nobody to subtract from is refused rather than clamped.
        assertThrows(IllegalStateException.class,
                () -> world.settlements().applyLivingPopulationChanges(Map.of(AQUILEIA, -1L)),
                "a change with no living identity behind it is refused, not silently clamped");
        assertEquals(0L, population(world, AQUILEIA), "and the refusal changed nothing");
    }

    // ---------------------------------------------------------------------------------------------
    // Fixture
    // ---------------------------------------------------------------------------------------------

    /**
     * A world with the given settlements at the given capacity, and no people at all: the shape a
     * legacy file has when nobody was ever recorded in it. The identities each test needs are created
     * through the domain operations, which is what makes the count observable.
     */
    private static WorldSimulation world(long capacity, SettlementId... settlementIds) {
        List<Settlement> settlements = new ArrayList<>();
        for (SettlementId id : settlementIds) {
            settlements.add(new Settlement(id, "S" + id.value(), SimulationTime.ZERO,
                    WorldPosition.overworld((int) (id.value() % 128L), 0), 0L, capacity,
                    ResourceLedger.EMPTY));
        }
        return new WorldSimulation(new SimulationContext(SimulationTime.ZERO, UNREADABLE_WORLD,
                Settlements.restore(settlements), WorldHistory.empty(), new SimulationRandom(SEED),
                Persons.empty(), Buildings.empty(), Households.empty()), subsystems());
    }

    /**
     * The live development world's shape, reduced: four identities in one settlement, two of them
     * laborers in one household, three of them still living. The identities are the same people in
     * every instance; only the stored count differs.
     *
     * <p>No production path can drive the count away from the identities any more, so the divergence
     * is injected through the only writer left — the reconciliation API — and the count is left as the
     * caller asked. That is deliberate: it is how the "no outcome reads the count" proof is set up.
     */
    private static WorldSimulation mismatched(long count) {
        WorldSimulation world = world(500L, AQUILEIA);
        List<Person> created = world.createPeople(List.of(
                new PersonDraft(Optional.of("A"), AQUILEIA, Optional.empty()), new PersonDraft(Optional.of("B"), AQUILEIA, Optional.empty()),
                new PersonDraft(Optional.of("C"), AQUILEIA, Optional.empty()), new PersonDraft(Optional.of("D"), AQUILEIA, Optional.empty())));
        Household household = world.createHousehold(AQUILEIA);
        world.addHouseholdMember(household.id(), created.get(0).id());
        world.addHouseholdMember(household.id(), created.get(1).id());
        world.assignOccupation(created.get(1).id(), Occupation.laborer());
        world.assignOccupation(created.get(2).id(), Occupation.laborer());
        assertTrue(world.recordLogicalDeath(created.get(3).id()));
        world.settlements().reconcileLivingPopulations(Map.of(AQUILEIA, count));
        return world;
    }

    private static List<Subsystem> subsystems() {
        List<Subsystem> subsystems = new ArrayList<>();
        subsystems.add(new FoodProductionSubsystem());
        subsystems.add(new HouseholdConsumptionSubsystem());
        return subsystems;
    }

    private static WorldSimulation reload(WorldSimulation world) {
        return new WorldSimulation(new SimulationContext(SimulationTime.of(world.tickCount()),
                UNREADABLE_WORLD, Settlements.restore(world.settlements().all()),
                WorldHistory.restore(world.history().all()), new SimulationRandom(world.randomSeed()),
                Persons.restore(world.persons().all()), Buildings.restore(world.buildings().all()),
                Households.restore(world.households().all())), subsystems());
    }

    private static void assertAgrees(WorldSimulation world, SettlementId id) {
        long stored = population(world, id);
        assertEquals(world.livingPopulationOf(id), stored,
                "the count must be the living identities of " + id.value());
        assertEquals(world.livingPopulationsBySettlement().getOrDefault(id, 0L), stored,
                "the grouped reading and the per-settlement reading must be the same number");
        assertEquals(stored, coverage(world, id).livingPersonRecords());
        assertEquals(0L, coverage(world, id).representationGap(),
                "a world whose own operations ran has nothing stale to report");
    }

    private static void tickOneDay(WorldSimulation world) {
        for (long tick = 0L; tick < DAY; tick++) {
            world.tick();
        }
    }

    private static long population(WorldSimulation world, SettlementId id) {
        return world.settlements().find(id).orElseThrow().population();
    }

    private static DemographicCoverage coverage(WorldSimulation world, SettlementId id) {
        return world.demographicCoverageOf(id).orElseThrow();
    }

    private static ResourceLedger ledger(WorldSimulation world) {
        return world.settlements().find(AQUILEIA).orElseThrow().resources();
    }

    private static List<FoodSecurity> foodSecurity(WorldSimulation world) {
        List<FoodSecurity> recorded = new ArrayList<>();
        for (Household household : world.households().all()) {
            recorded.add(household.foodSecurity());
        }
        return recorded;
    }

    private static List<PersonId> workerIds(WorldSimulation world) {
        List<PersonId> ids = new ArrayList<>();
        world.workersIn(AQUILEIA).forEach(person -> ids.add(person.id()));
        return ids;
    }
}
