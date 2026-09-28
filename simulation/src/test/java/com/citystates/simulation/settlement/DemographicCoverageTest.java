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
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.data.SimulationDataMigrations;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.FoodSecurity;
import com.citystates.simulation.household.FoodSecurity.DailyAllocation;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.person.Occupation;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.person.PersonLocation;
import com.citystates.simulation.person.Persons;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * What a settlement's demographic coverage counts, what its signed gap means, and what deriving it
 * refuses to do.
 *
 * <p>The world here is a {@link WorldView} that throws from both of its methods, so nothing in this
 * file can be quietly reading a clock, inspecting a chunk or loading one. Most of this file is the
 * partition between householded and unhouseholded identities, the liveness rule and the sign of the
 * gap; the rest is the claim that deriving the view changes nothing — not the settlement's aggregate
 * population, not a person, not a household, and not one historical fact. The last test is the
 * point of the slice: the query reports a disagreement between the count and the identities rather
 * than reconciling it.
 *
 * <p><b>Where a disagreement can still come from.</b> Since the authority decision
 * ({@code docs/adr/0035-demographic-authority.md}) a loaded world's count <i>is</i> its living
 * identities, every demographic operation keeps them equal, and the legacy daily step that could move
 * the count with nobody behind it has been retired — so a running world reaches this view already
 * agreeing and reads zero. The signed-gap shapes are still pinned, against the record itself, because
 * a projection can be stale in a file written by an older build and the view is built to report that
 * rather than hide it. What the view never does is reconcile: it reports.
 */
class DemographicCoverageTest {

    private static final long SEED = 0x0C0_4E6AL;

    private static final WorldView UNREADABLE_WORLD = new WorldView() {
        @Override
        public long worldGameTime() {
            throw new AssertionError("demographic coverage must not read the Minecraft clock");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("demographic coverage must not inspect or load chunks");
        }
    };

    // ----------------------------------------------------------------------------------------
    // The zero cases and the unknown settlement
    // ----------------------------------------------------------------------------------------

    @Test
    void anEmptySettlementReportsZeroIdentitiesAndNoGap() {
        WorldSimulation world = world(settlement(1L, 100L));

        DemographicCoverage coverage = coverage(world, 1L);

        // The stored hundred is reconciled to the identities as the world loads: a settlement with no
        // people has a population of nobody, and the view says so rather than reporting the staleness
        // it was handed.
        assertEquals(0L, coverage.aggregatePopulation());
        assertEquals(0L, coverage.personRecords());
        assertEquals(0L, coverage.livingPersonRecords());
        assertEquals(0L, coverage.deadPersonRecords());
        assertEquals(0L, coverage.householdedLiving());
        assertEquals(0L, coverage.unhouseholdedLiving());
        assertEquals(0L, coverage.representationGap());
        assertEquals(0L, coverage.householdFoodConsumers());
    }

    /**
     * The divergence from the sibling food views, pinned deliberately.
     *
     * <p>{@code foodStressOf} answers a zero view for an unknown settlement because an empty set of
     * households is a truthful answer to "what do its households record". This view's headline
     * number is the settlement's own aggregate population, which a missing settlement has not got:
     * zero would invent a real-looking settlement containing nobody. So an unknown id answers empty,
     * the same convention {@code Settlements.resourcesOf} uses, and nothing is synthesized.
     */
    @Test
    void anUnknownSettlementAnswersEmptyRatherThanInventingAZeroPopulation() {
        WorldSimulation world = world(settlement(1L, 100L));

        assertTrue(world.demographicCoverageOf(SettlementId.of(404L)).isEmpty());
        assertTrue(world.demographicCoverageOf(SettlementId.of(404L)).isEmpty(),
                "asking twice must not make it any less absent");
    }

    // ----------------------------------------------------------------------------------------
    // Identities: living, dead, retained
    // ----------------------------------------------------------------------------------------

    @Test
    void aLivingPersonRaisesTheRepresentedCountAndTheCountWithIt() {
        WorldSimulation world = world(settlement(1L, 100L));
        world.createPerson("Aulus", SettlementId.of(1L), Optional.empty());

        DemographicCoverage coverage = coverage(world, 1L);

        assertEquals(1L, coverage.personRecords());
        assertEquals(1L, coverage.livingPersonRecords());
        assertEquals(0L, coverage.deadPersonRecords());
        assertEquals(1L, coverage.unhouseholdedLiving());
        assertEquals(1L, coverage.aggregatePopulation(),
                "one living identity is one person, and the count follows the records");
        assertEquals(0L, coverage.representationGap());
    }

    @Test
    void aDeadPersonLeavesTheLivingCountAndRemainsARetainedIdentity() {
        WorldSimulation world = world(settlement(1L, 100L));
        Person living = world.createPerson("Aulus", SettlementId.of(1L), Optional.empty());
        PersonId deadId = world.createPerson("Berta", SettlementId.of(1L), Optional.empty()).id();
        assertTrue(world.recordLogicalDeath(deadId));

        DemographicCoverage coverage = coverage(world, 1L);

        assertEquals(2L, coverage.personRecords(), "the dead record is retained, not deleted");
        assertEquals(1L, coverage.livingPersonRecords());
        assertEquals(1L, coverage.deadPersonRecords());
        assertEquals(1L, coverage.unhouseholdedLiving());
        assertEquals(1L, coverage.aggregatePopulation(), "a death is a demographic change, and it fell");
        assertEquals(0L, coverage.representationGap(), "the corpse was never living population");
        assertTrue(world.persons().find(living.id()).orElseThrow().alive());
        assertFalse(world.persons().find(deadId).orElseThrow().alive());
        assertTrue(world.persons().find(deadId).isPresent(), "the identity still exists");
    }

    // ----------------------------------------------------------------------------------------
    // The household partition, and the food-demand coverage it names
    // ----------------------------------------------------------------------------------------

    @Test
    void aHouseholdedLivingPersonCountsExactlyOnceAndConsumes() {
        WorldSimulation world = world(settlement(1L, 100L));
        SettlementId settlementId = SettlementId.of(1L);
        Person member = world.createPerson("Aulus", settlementId, Optional.empty());
        Household household = world.createHousehold(settlementId);
        world.addHouseholdMember(household.id(), member.id());

        DemographicCoverage coverage = coverage(world, 1L);

        assertEquals(1L, coverage.householdedLiving());
        assertEquals(0L, coverage.unhouseholdedLiving());
        assertEquals(coverage.householdedLiving() + coverage.unhouseholdedLiving(),
                coverage.livingPersonRecords(), "the living identities partition exactly once");
        // The V0 food rule is one unit per living household member, so the people the model feeds
        // are exactly the living householded identities, and nothing else.
        assertEquals(coverage.householdedLiving(), coverage.householdFoodConsumers());
        assertEquals(coverage.householdFoodConsumers(), world.dailyFoodDemandOf(settlementId));
        assertEquals(coverage.householdFoodConsumers(), world.livingHouseholdMembersOf(settlementId));
    }

    @Test
    void aDeadHouseholdMemberIsNeitherLivingNorAConsumer() {
        WorldSimulation world = world(settlement(1L, 100L));
        SettlementId settlementId = SettlementId.of(1L);
        Person stays = world.createPerson("Aulus", settlementId, Optional.empty());
        PersonId dies = world.createPerson("Berta", settlementId, Optional.empty()).id();
        world.createPerson("Corvus", settlementId, Optional.empty());
        Household household = world.createHousehold(settlementId);
        world.addHouseholdMember(household.id(), stays.id());
        world.addHouseholdMember(household.id(), dies);
        assertTrue(world.recordLogicalDeath(dies));

        DemographicCoverage coverage = coverage(world, 1L);

        assertEquals(3L, coverage.personRecords());
        assertEquals(2L, coverage.livingPersonRecords());
        assertEquals(1L, coverage.deadPersonRecords());
        assertEquals(1L, coverage.householdedLiving(), "the dead member is still a member, not a consumer");
        assertEquals(1L, coverage.unhouseholdedLiving());
        assertEquals(1L, coverage.householdFoodConsumers());
        assertEquals(1L, world.dailyFoodDemandOf(settlementId));
        assertEquals(Optional.of("Berta"), world.persons().find(dies).orElseThrow().name(),
                "the dead person's record keeps their name and their life state");
    }

    @Test
    void theLivingIdentitiesPartitionAcrossAMixtureOfHouseholdedAndUnhouseholded() {
        WorldSimulation world = world(settlement(1L, 137L));
        SettlementId settlementId = SettlementId.of(1L);
        Person householdedLivingOne = world.createPerson("Aulus", settlementId, Optional.empty());
        Person householdedLivingTwo = world.createPerson("Berta", settlementId, Optional.empty());
        PersonId householdedDead = world.createPerson("Corvus", settlementId, Optional.empty()).id();
        Person unhouseholdedLiving = world.createPerson("Daria", settlementId, Optional.empty());
        PersonId unhouseholdedDead = world.createPerson("Egnatius", settlementId, Optional.empty()).id();
        Household household = world.createHousehold(settlementId);
        world.addHouseholdMember(household.id(), householdedLivingOne.id());
        world.addHouseholdMember(household.id(), householdedLivingTwo.id());
        world.addHouseholdMember(household.id(), householdedDead);
        assertTrue(world.recordLogicalDeath(householdedDead));
        assertTrue(world.recordLogicalDeath(unhouseholdedDead));

        DemographicCoverage coverage = coverage(world, 1L);

        assertEquals(3L, coverage.aggregatePopulation(), "the three who are still alive");
        assertEquals(5L, coverage.personRecords());
        assertEquals(3L, coverage.livingPersonRecords());
        assertEquals(2L, coverage.deadPersonRecords());
        assertEquals(2L, coverage.householdedLiving());
        assertEquals(1L, coverage.unhouseholdedLiving());
        assertEquals(coverage.householdedLiving() + coverage.unhouseholdedLiving(),
                coverage.livingPersonRecords());
        assertEquals(2L, coverage.householdFoodConsumers());
        assertEquals(2L, world.dailyFoodDemandOf(settlementId));
        assertEquals(0L, coverage.representationGap());
        // Membership is read from the households' member lists, not from a home, a location or
        // kinship: these are the only two living people any household lists.
        assertTrue(world.households().householdOf(householdedLivingOne.id()).isPresent());
        assertTrue(world.households().householdOf(unhouseholdedLiving.id()).isEmpty());
    }

    // ----------------------------------------------------------------------------------------
    // The signed gap: never clamped, both directions honest
    // ----------------------------------------------------------------------------------------

    /**
     * A count below the identities is reported with its sign, and the view removes nobody.
     *
     * <p>This shape can no longer come out of a running world: the count follows the identities and a
     * decrement with nobody behind it is refused, so the reading is defensive — for a file written by
     * an older build, or a projection not yet recomputed. It is pinned against the record: five
     * identities, an aggregate of two, a gap of minus three, and not one identity touched.
     */
    @Test
    void moreIdentitiesThanTheCountIsANegativeGapAndRemovesNobody() {
        SettlementId settlementId = SettlementId.of(1L);
        List<Person> people = new ArrayList<>();
        for (long index = 1L; index <= 5L; index++) {
            people.add(person(index, "P" + index, settlementId, true));
        }

        DemographicCoverage coverage = DemographicCoverage.of(settlementId, 2L, people, List.of());

        assertEquals(2L, coverage.aggregatePopulation());
        assertEquals(5L, coverage.livingPersonRecords());
        assertEquals(-3L, coverage.representationGap(),
                "the gap keeps its sign and is never clamped at zero");
        assertEquals(-3L, coverage.aggregatePopulation() - coverage.livingPersonRecords());
        assertEquals(5, people.size(), "and not one identity was deleted to close it");
        assertEquals(5L, coverage.unhouseholdedLiving(),
                "the identities still say five, whatever the count says");
    }

    @Test
    void equalCountsProduceAZeroGap() {
        WorldSimulation world = world(settlement(1L, 7L));
        for (int index = 1; index <= 7; index++) {
            world.createPerson("P" + index, SettlementId.of(1L), Optional.empty());
        }

        DemographicCoverage coverage = coverage(world, 1L);

        assertEquals(0L, coverage.representationGap());
        assertEquals(7L, coverage.aggregatePopulation());
        assertEquals(7L, coverage.livingPersonRecords());
    }

    /**
     * The explicit proof that this view observes a disagreement and does not attempt to reconcile it:
     * a count 93 above the identities is reported as a gap of 93, both values stay exactly what they
     * were, and nothing is created to close the difference.
     *
     * <p>The count is what the view is built from, so a view cannot move it: it reports, and it
     * reconciles nothing. Reconciling a stale count is the load's job, not the query's — and under the
     * single authority a running world reaches this view already agreeing.
     */
    @Test
    void theQueryReportsAStaleCountWithoutReconcilingIt() {
        SettlementId settlementId = SettlementId.of(1L);
        List<Person> people = new ArrayList<>();
        for (long index = 1L; index <= 7L; index++) {
            people.add(person(index, "P" + index, settlementId, true));
        }
        List<Person> before = List.copyOf(people);

        DemographicCoverage coverage = DemographicCoverage.of(settlementId, 100L, people, List.of());

        assertEquals(100L, coverage.aggregatePopulation());
        assertEquals(7L, coverage.livingPersonRecords());
        assertEquals(93L, coverage.representationGap());

        // Both canonical values remain exactly as they were afterward: no identity spawned to fill
        // the count and no household fabricated to hold the identities.
        assertEquals(before, people, "deriving the view changed no canonical value");
        assertEquals(7L, coverage.unhouseholdedLiving(),
                "every identity is unhouseholded, exactly as the canonical state says");
        assertEquals(0L, coverage.deadPersonRecords(), "worth nothing yet: nobody was born or died");
    }

    // ----------------------------------------------------------------------------------------
    // Determinism, persistence and non-mutation
    // ----------------------------------------------------------------------------------------

    @Test
    void insertionOrderDoesNotChangeTheCoverage() {
        WorldSimulation first = world(settlement(1L, 5L));
        Person householdedFirst = first.createPerson("Aulus", SettlementId.of(1L), Optional.empty());
        first.createPerson("Berta", SettlementId.of(1L), Optional.empty());
        Household firstHousehold = first.createHousehold(SettlementId.of(1L));
        first.addHouseholdMember(firstHousehold.id(), householdedFirst.id());

        WorldSimulation second = world(settlement(1L, 5L));
        second.createPerson("Berta", SettlementId.of(1L), Optional.empty());
        Person householdedSecond = second.createPerson("Aulus", SettlementId.of(1L), Optional.empty());
        Household secondHousehold = second.createHousehold(SettlementId.of(1L));
        second.addHouseholdMember(secondHousehold.id(), householdedSecond.id());

        assertEquals(coverage(first, 1L), coverage(second, 1L),
                "the same structure created in the opposite order must derive the same view");
    }

    /**
     * Records restored in a shuffled order derive the same coverage: the counts are order-independent
     * additions, and the member set is only queried, never enumerated into the result.
     */
    @Test
    void shuffledRestoreOrderingProducesEqualCoverage() {
        SettlementId settlementId = SettlementId.of(1L);
        Settlement record = settlement(1L, 3L);
        Person householdedLiving = person(1L, "Aulus", settlementId, true);
        Person householdedDead = person(2L, "Berta", settlementId, false);
        Person secondHouseholdLiving = person(3L, "Corvus", settlementId, true);
        Person unhouseholdedLiving = person(4L, "Daria", settlementId, true);
        List<Person> people = List.of(householdedLiving, householdedDead, secondHouseholdLiving,
                unhouseholdedLiving);
        List<Household> households = List.of(
                new Household(HouseholdId.of(1L), settlementId,
                        List.of(householdedLiving.id(), householdedDead.id()), Optional.empty()),
                new Household(HouseholdId.of(2L), settlementId,
                        List.of(secondHouseholdLiving.id()), Optional.empty()));

        DemographicCoverage ordered = coverage(restoredWorld(record, people, households), 1L);
        DemographicCoverage shuffled = coverage(restoredWorld(record, shuffled(people, 20260926L),
                shuffled(households, 20260927L)), 1L);
        List<Person> reversed = new ArrayList<>(people);
        Collections.reverse(reversed);
        DemographicCoverage backwards = coverage(restoredWorld(record, reversed,
                List.of(households.get(1), households.get(0))), 1L);

        assertEquals(ordered, shuffled);
        assertEquals(ordered, backwards);
        assertEquals(3L, ordered.aggregatePopulation());
        assertEquals(4L, ordered.personRecords());
        assertEquals(3L, ordered.livingPersonRecords());
        assertEquals(1L, ordered.deadPersonRecords());
        assertEquals(2L, ordered.householdedLiving());
        assertEquals(1L, ordered.unhouseholdedLiving());
        assertEquals(0L, ordered.representationGap());
    }

    /**
     * A save and a reload of unchanged canonical state produce the same coverage, because everything
     * the view carries is derived from the settlement record, the people and the households — the
     * gap and the coverage totals are persisted nowhere.
     */
    @Test
    void aSaveAndReloadProducesEqualCoverage() {
        WorldSimulation world = world(settlement(1L, 12L));
        SettlementId settlementId = SettlementId.of(1L);
        Person householded = world.createPerson("Aulus", settlementId, Optional.empty());
        PersonId dead = world.createPerson("Berta", settlementId, Optional.empty()).id();
        world.createPerson("Corvus", settlementId, Optional.empty());
        Household household = world.createHousehold(settlementId);
        world.addHouseholdMember(household.id(), householded.id());
        world.addHouseholdMember(household.id(), dead);
        assertTrue(world.recordLogicalDeath(dead));

        DemographicCoverage before = coverage(world, 1L);

        SimulationData saved = new SimulationData(SimulationData.CURRENT_VERSION, world.tickCount(),
                SEED, world.settlements().all(), world.persons().all(), world.buildings().all(),
                world.households().all(), world.history().all());
        SimulationData loaded = SimulationDataMigrations.migrate(saved);
        WorldSimulation reloaded = new WorldSimulation(
                new SimulationContext(SimulationTime.of(loaded.tick()), UNREADABLE_WORLD,
                        Settlements.restore(loaded.settlements()), WorldHistory.restore(loaded.history()),
                        new SimulationRandom(loaded.seed()), Persons.restore(loaded.people()),
                        Buildings.restore(loaded.buildings()), Households.restore(loaded.households())),
                List.of());

        assertEquals(before, coverage(reloaded, 1L),
                "reloading unchanged state must not change a derived value");
        assertEquals(2L, before.livingPersonRecords());
        assertEquals(0L, before.representationGap(), "two living identities and a count of two");
    }

    @Test
    void derivingTheViewMutatesNothingAndRecordsNoFact() {
        WorldSimulation world = world(settlement(1L, 40L));
        SettlementId settlementId = SettlementId.of(1L);
        Person member = world.createPerson("Aulus", settlementId, Optional.empty());
        PersonId dead = world.createPerson("Berta", settlementId, Optional.empty()).id();
        Household household = world.createHousehold(settlementId);
        world.addHouseholdMember(household.id(), member.id());
        world.addHouseholdMember(household.id(), dead);
        assertTrue(world.recordLogicalDeath(dead));

        List<Settlement> settlementsBefore = world.settlements().all();
        List<Person> peopleBefore = world.persons().all();
        List<Household> householdsBefore = world.households().all();
        int factsBefore = world.history().size();

        for (int round = 0; round < 5; round++) {
            coverage(world, 1L);
        }

        assertEquals(settlementsBefore, world.settlements().all());
        assertEquals(peopleBefore, world.persons().all());
        assertEquals(householdsBefore, world.households().all());
        assertEquals(factsBefore, world.history().size(), "no history fact is generated");
    }

    // ----------------------------------------------------------------------------------------
    // Several settlements, food stress, and the record's own arithmetic checks
    // ----------------------------------------------------------------------------------------

    @Test
    void settlementsNeverMixIdentitiesOrMembership() {
        WorldSimulation world = world(settlement(1L, 10L), settlement(2L, 20L));
        SettlementId firstId = SettlementId.of(1L);
        SettlementId secondId = SettlementId.of(2L);
        Person firstHouseholded = world.createPerson("Aulus", firstId, Optional.empty());
        world.createPerson("Berta", firstId, Optional.empty());
        Person secondHouseholded = world.createPerson("Corvus", secondId, Optional.empty());
        world.createPerson("Daria", secondId, Optional.empty());
        Household firstHousehold = world.createHousehold(firstId);
        Household secondHousehold = world.createHousehold(secondId);
        world.addHouseholdMember(firstHousehold.id(), firstHouseholded.id());
        world.addHouseholdMember(secondHousehold.id(), secondHouseholded.id());

        DemographicCoverage first = coverage(world, 1L);
        DemographicCoverage second = coverage(world, 2L);

        assertEquals(2L, first.aggregatePopulation(), "two identities, and only in the first settlement");
        assertEquals(2L, first.personRecords());
        assertEquals(1L, first.householdedLiving());
        assertEquals(1L, first.unhouseholdedLiving());
        assertEquals(2L, second.aggregatePopulation());
        assertEquals(2L, second.personRecords());
        assertEquals(1L, second.householdedLiving());
        assertEquals(1L, second.unhouseholdedLiving());
        assertEquals(1L, world.dailyFoodDemandOf(firstId));
        assertEquals(1L, world.dailyFoodDemandOf(secondId));
    }

    /**
     * Food stress keeps its own semantics beside the coverage, and the coverage makes visible why
     * the food numbers cannot be read as whole-settlement coverage: the short household's living
     * members are counted, the dead member is not, and the settlement's aggregate population and its
     * unhouseholded living person are outside the food model altogether.
     */
    @Test
    void foodStressKeepsItsAffectedPeopleSemanticsBesideTheCoverage() {
        SettlementId settlementId = SettlementId.of(1L);
        Settlement record = settlement(1L, 50L);
        Person fed = person(1L, "Aulus", settlementId, true);
        Person shortOne = person(2L, "Berta", settlementId, true);
        Person shortTwo = person(3L, "Corvus", settlementId, true);
        Person deadMember = person(4L, "Daria", settlementId, false);
        Person unhouseholded = person(5L, "Egnatius", settlementId, true);
        FoodSecurity shortRecord = new FoodSecurity(Optional.of(new DailyAllocation(3L, 2L)), 1L,
                Optional.empty());
        List<Household> households = List.of(
                new Household(HouseholdId.of(1L), settlementId, List.of(shortOne.id(), shortTwo.id(),
                        deadMember.id()), Optional.empty(), shortRecord),
                new Household(HouseholdId.of(2L), settlementId, List.of(fed.id()), Optional.empty()));
        WorldSimulation world = restoredWorld(record, List.of(fed, shortOne, shortTwo, deadMember,
                unhouseholded), households);

        SettlementFoodStress stress = world.foodStressOf(settlementId);
        DemographicCoverage coverage = coverage(world, 1L);

        assertEquals(1L, stress.shortHouseholds());
        assertEquals(2L, stress.affectedPeople(),
                "the short household's living members, exactly as before this view existed");
        assertEquals(4L, coverage.livingPersonRecords());
        assertEquals(3L, coverage.householdedLiving(),
                "two living members of the short household and the fed one next door");
        assertEquals(1L, coverage.unhouseholdedLiving());
        assertEquals(1L, coverage.deadPersonRecords());
        assertEquals(4L, coverage.aggregatePopulation(), "the four who are alive");
        assertTrue(stress.affectedPeople() < coverage.aggregatePopulation(),
                "affected people are not coverage of the settlement's aggregate population");
        assertEquals(coverage.householdFoodConsumers(), world.dailyFoodDemandOf(settlementId));
        assertEquals(stress, world.foodStressOf(settlementId),
                "deriving the coverage changed no food-stress number");
    }

    @Test
    void theRecordRefusesCountsThatDoNotAddUp() {
        SettlementId id = SettlementId.of(1L);
        assertThrows(IllegalArgumentException.class,
                () -> new DemographicCoverage(id, 10L, 3L, 1L, 1L, 1L, 0L),
                "living plus dead must account for the records");
        assertThrows(IllegalArgumentException.class,
                () -> new DemographicCoverage(id, 10L, 2L, 1L, 1L, 2L, 0L),
                "householded identities cannot exceed living ones");
        assertThrows(IllegalArgumentException.class,
                () -> new DemographicCoverage(id, -1L, 0L, 0L, 0L, 0L, 0L),
                "aggregate population is never negative");
        assertThrows(IllegalArgumentException.class,
                () -> new DemographicCoverage(id, 10L, 2L, 1L, 1L, 1L, -1L),
                "counts are never negative");
    }

    // ----------------------------------------------------------------------------------------
    // Fixtures
    // ----------------------------------------------------------------------------------------

    private static WorldSimulation world(Settlement... settlements) {
        return new WorldSimulation(new SimulationContext(SimulationTime.ZERO, UNREADABLE_WORLD,
                Settlements.restore(List.of(settlements)), WorldHistory.empty(),
                new SimulationRandom(SEED), Persons.empty(), Buildings.empty(), Households.empty()),
                List.of());
    }

    private static WorldSimulation restoredWorld(Settlement settlement, List<Person> people,
            List<Household> households) {
        return new WorldSimulation(new SimulationContext(SimulationTime.ZERO, UNREADABLE_WORLD,
                Settlements.restore(List.of(settlement)), WorldHistory.empty(),
                new SimulationRandom(SEED), Persons.restore(people), Buildings.empty(),
                Households.restore(households)), List.of());
    }

    /**
     * A settlement record as a file might hold it: a stored count the reconciliation will replace
     * with the number of identities the world actually holds, and an explicit capacity for the cases
     * that need one below or above the identity count.
     */
    private static Settlement settlement(long id, long population, long capacity) {
        return new Settlement(SettlementId.of(id), "S" + id, SimulationTime.ZERO,
                WorldPosition.overworld((int) (id % 128L), 0), population, capacity);
    }

    private static Settlement settlement(long id, long population) {
        return settlement(id, population, Settlement.MAX_CAPACITY);
    }

    private static Person person(long id, String name, SettlementId settlementId, boolean alive) {
        return new Person(PersonId.of(id), name, settlementId, alive, 0L, false, List.of(),
                Optional.empty(), Optional.empty(), PersonLocation.atSettlement(),
                Occupation.unassigned());
    }

    private static DemographicCoverage coverage(WorldSimulation world, long settlementId) {
        return world.demographicCoverageOf(SettlementId.of(settlementId)).orElseThrow();
    }

    private static <T> List<T> shuffled(List<T> values, long seed) {
        List<T> copy = new ArrayList<>(values);
        Collections.shuffle(copy, new Random(seed));
        return copy;
    }
}
