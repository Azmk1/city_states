package com.citystates.simulation.settlement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.Subsystem;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.history.HistoricalFact;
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
import org.junit.jupiter.api.Test;

/**
 * What {@code Settlement.population} is authoritative <i>for</i>, characterized rather than assumed.
 *
 * <p>The model carries two statements about who is present: the settlement's aggregate count and the
 * persistent identities that belong to it. ADR-0029 made their disagreement visible and refused to
 * reconcile it; this file is the evidence base for the decision about which one is the authority. It
 * changes no production behaviour and asserts only what the code does today, so that a later authority
 * transition has a specification to be measured against and a failure it would have to explain.
 *
 * <p>Three claims are pinned here, and each of them is false-able by a single line of production code:
 *
 * <ul>
 *   <li>the aggregate is initialized by founding and moved <b>only</b> by the daily population step —
 *       no identity event and no resource movement touches it;
 *   <li>every identity and demographic event moves exactly one of the two counts, so the gap records
 *       which events have happened and by how much;
 *   <li><b>no gameplay outcome reads the aggregate</b>: two worlds with identical identities and
 *       different aggregates produce identical harvests, demand, allocation, food security, labor and
 *       coverage counts.
 * </ul>
 *
 * <p>The world fixture throws from both {@code WorldView} methods, so nothing here can be satisfied by
 * a clock, a chunk or a loaded world.
 */
class SettlementPopulationAuthorityTest {

    private static final long SEED = 0xE4_0001L;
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
    // Who writes the aggregate
    // ---------------------------------------------------------------------------------------------

    /**
     * Founding initializes it, the daily step moves it, and nothing else does — not an identity, not a
     * household, not a birth, not a death, not a resource movement.
     *
     * <p>This is the ownership map executed: if a later change makes any of these events move the
     * aggregate, the test fails and the authority question has been answered by accident rather than
     * by decision.
     */
    @Test
    void foundingInitializesTheAggregateAndOnlyTheDailyStepMovesIt() {
        WorldSimulation world = world(100L, 200L, List.of());
        assertEquals(Settlement.INITIAL_POPULATION,
                population(world, AQUILEIA), "founding sets the founding population");

        List<Person> created = world.createPeople(List.of(
                new PersonDraft("A", AQUILEIA), new PersonDraft("B", AQUILEIA)));
        assertEquals(100L, population(world, AQUILEIA), "an identity cohort moves nothing");

        Person single = world.createPerson("C", AQUILEIA);
        assertEquals(100L, population(world, AQUILEIA), "a single creation moves nothing");

        Household household = world.createHousehold(AQUILEIA);
        world.addHouseholdMember(household.id(), created.get(0).id());
        world.addHouseholdMember(household.id(), created.get(1).id());
        assertEquals(100L, population(world, AQUILEIA), "a household and its membership move nothing");

        Person born = world.birthPerson("D", created.get(0).id(), created.get(1).id(), household.id());
        assertEquals(100L, population(world, AQUILEIA), "a birth moves nothing");
        assertTrue(world.recordLogicalDeath(single.id()), "the death was committed");
        assertEquals(100L, population(world, AQUILEIA), "a logical death moves nothing");

        world.creditResource(AQUILEIA, ResourceKind.FOOD, 500L);
        assertEquals(100L, population(world, AQUILEIA), "a resource movement moves nothing");

        tickOneDay(world);
        assertEquals(101L, population(world, AQUILEIA),
                "and the daily step is the one thing that moves it, by one towards capacity");

        // The identities are all still there, in creation order, unaffected by the step.
        assertEquals(4, world.persons().size());
        assertEquals(List.of(created.get(0).id(), created.get(1).id(), single.id(), born.id()),
                ids(world), "creation order survived the day");
        assertFalse(world.persons().find(single.id()).orElseThrow().alive());
    }

    /**
     * Every event moves exactly one count, and the signed gap records it: a creation narrows the gap,
     * a death widens it, and the daily step widens it by growing the claim without growing the people.
     */
    @Test
    void eachEventMovesExactlyOneCountAndTheGapRecordsWhichOne() {
        WorldSimulation world = world(100L, 500L, List.of());
        assertEquals(100L, gap(world, AQUILEIA));

        world.createPeople(List.of(new PersonDraft("A", AQUILEIA), new PersonDraft("B", AQUILEIA)));
        assertEquals(98L, gap(world, AQUILEIA), "two identities narrow the gap by two");

        Household household = world.createHousehold(AQUILEIA);
        world.addHouseholdMember(household.id(), PersonId.of(1L));
        world.birthPerson("C", PersonId.of(1L), PersonId.of(2L), household.id());
        assertEquals(97L, gap(world, AQUILEIA), "a birth narrows it by one more identity");

        world.recordLogicalDeath(PersonId.of(3L));
        assertEquals(98L, gap(world, AQUILEIA), "a death widens it, because the aggregate does not fall");

        tickOneDay(world);
        assertEquals(99L, gap(world, AQUILEIA),
                "and the daily step widens it by growing the claim, not the people");
        assertEquals(101L, population(world, AQUILEIA));
        assertEquals(2, world.demographicCoverageOf(AQUILEIA).orElseThrow().livingPersonRecords(),
                "the aggregate grew while the living identities did not");
    }

    // ---------------------------------------------------------------------------------------------
    // What the aggregate does and does not affect
    // ---------------------------------------------------------------------------------------------

    /**
     * Two worlds with identical identities and different aggregates produce identical outcomes.
     *
     * <p>The aggregates differ by nearly two orders of magnitude — the live development world's shape,
     * an aggregate of 198 against a handful of identities, beside a world whose aggregate happens to
     * agree with them. Everything the model can compute is compared: the harvest, what the households
     * were given, what they remember, the food-stress view, labor, the coverage counts, and the
     * aggregate after a day. Only {@code aggregatePopulation} differs.
     */
    @Test
    void aPositiveGapChangesNoGameplayOutcome() {
        WorldSimulation overclaimed = mismatched(198L, 500L);
        WorldSimulation agreeing = mismatched(4L, 500L);

        tickOneDay(overclaimed);
        tickOneDay(agreeing);

        DemographicCoverage left = overclaimed.demographicCoverageOf(AQUILEIA).orElseThrow();
        DemographicCoverage right = agreeing.demographicCoverageOf(AQUILEIA).orElseThrow();
        assertNotEquals(left.aggregatePopulation(), right.aggregatePopulation(),
                "the two worlds really do disagree about the aggregate");
        assertEquals(195L, left.representationGap(),
                "the aggregate stepped from 198 to 199 against four identities");
        assertEquals(1L, right.representationGap(), "and the one that nearly agreed stepped too");

        assertEquals(right.livingPersonRecords(), left.livingPersonRecords());
        assertEquals(right.deadPersonRecords(), left.deadPersonRecords());
        assertEquals(right.householdedLiving(), left.householdedLiving());
        assertEquals(right.unhouseholdedLiving(), left.unhouseholdedLiving());
        assertEquals(right.householdFoodConsumers(), left.householdFoodConsumers());

        assertEquals(ledger(agreeing), ledger(overclaimed), "the harvest and the meal are identical");
        assertEquals(2L, ledger(overclaimed).quantity(ResourceKind.FOOD),
                "two living laborers harvest four units and two household members eat two");
        assertEquals(foodSecurity(overclaimed), foodSecurity(agreeing));
        assertEquals(overclaimed.foodStressOf(AQUILEIA).affectedPeople(),
                agreeing.foodStressOf(AQUILEIA).affectedPeople());
        assertEquals(workerIds(agreeing), workerIds(overclaimed));

        // And the aggregate's own dynamic ignores the identities entirely.
        assertEquals(199L, population(overclaimed, AQUILEIA));
        assertEquals(5L, population(agreeing, AQUILEIA));
        assertEquals(195L, gap(overclaimed, AQUILEIA), "the gap simply travels with the step");
    }

    /**
     * A negative gap is a reported inconsistency, never a deletion: more living identities than the
     * aggregate claims leaves every identity exactly where it was.
     */
    @Test
    void aNegativeGapIsReportedAndRemovesNobody() {
        WorldSimulation world = mismatched(2L, 500L);
        List<Person> before = world.persons().all();

        DemographicCoverage coverage = world.demographicCoverageOf(AQUILEIA).orElseThrow();
        assertEquals(4L, coverage.livingPersonRecords());
        assertEquals(2L, coverage.aggregatePopulation());
        assertEquals(-2L, coverage.representationGap(), "negative is a finding, and is never clamped");
        assertEquals(before, world.persons().all(), "and it removes nobody");
        assertEquals(4, world.persons().size());
    }

    /**
     * Dead identities are retained and are never living population, on either side of the gap.
     *
     * <p>The aggregate is not asked about them at all — it is a claim about living people — and the
     * coverage view counts them separately, so a settlement's living count can only fall by a death
     * that the aggregate never hears about.
     */
    @Test
    void deadIdentitiesAreNeverLivingPopulation() {
        WorldSimulation world = world(10L, 500L, List.of());
        world.createPeople(List.of(new PersonDraft("A", AQUILEIA), new PersonDraft("B", AQUILEIA),
                new PersonDraft("C", AQUILEIA)));
        world.recordLogicalDeath(PersonId.of(2L));

        DemographicCoverage coverage = world.demographicCoverageOf(AQUILEIA).orElseThrow();
        assertEquals(10L, coverage.aggregatePopulation());
        assertEquals(2L, coverage.livingPersonRecords());
        assertEquals(1L, coverage.deadPersonRecords(), "the corpse is a retained identity");
        assertEquals(8L, coverage.representationGap());
        assertEquals(3, world.persons().size(), "and it was not deleted");
        assertFalse(world.persons().find(PersonId.of(2L)).orElseThrow().alive());
    }

    /**
     * The daily step keeps moving the aggregate through a mismatch and stops at capacity, so a gap is
     * neither self-correcting nor self-limiting — it is simply carried.
     */
    @Test
    void theDailyStepMovesTheAggregateThroughAMismatchAndStopsAtCapacity() {
        WorldSimulation world = mismatched(198L, 200L);

        tickOneDay(world);
        tickOneDay(world);
        assertEquals(200L, population(world, AQUILEIA), "it reached capacity in two steps");
        assertEquals(196L, gap(world, AQUILEIA));

        tickOneDay(world);
        assertEquals(200L, population(world, AQUILEIA), "and holds there, whatever the identities do");
        assertEquals(4, world.persons().size());
    }

    // ---------------------------------------------------------------------------------------------
    // A mismatch is loadable, not corruption
    // ---------------------------------------------------------------------------------------------

    /**
     * A world whose counts disagree loads, round-trips and reloads with the disagreement intact.
     *
     * <p>This is the premise of any authority transition: the existing save format has never validated
     * the aggregate against the identities, so a mismatched file is a legal world rather than a
     * corrupt one — and a transition has to be able to tell those two apart.
     */
    @Test
    void aMismatchIsLoadableAndSurvivesARoundTripUnchanged() {
        WorldSimulation world = mismatched(198L, 500L);
        List<Person> identities = world.persons().all();
        List<HistoricalFact> history = world.history().all();

        SimulationData document = new SimulationData(SimulationData.CURRENT_VERSION, world.tickCount(),
                world.randomSeed(), world.settlements().all(), identities, world.buildings().all(),
                world.households().all(), history);
        WorldSimulation reloaded = load(document);

        assertEquals(198L, population(reloaded, AQUILEIA), "the aggregate came back as stored");
        assertEquals(identities, reloaded.persons().all(), "and so did every identity");
        assertEquals(194L, gap(reloaded, AQUILEIA), "the gap survived the round trip");
        assertEquals(history, reloaded.history().all(), "and nothing was invented to explain it");
    }

    // ---------------------------------------------------------------------------------------------
    // Fixture
    // ---------------------------------------------------------------------------------------------

    /**
     * A settlement whose aggregate is given, and four identities that disagree with it: two laborers
     * in one household, so the harvest, the meal and labor all have something to say.
     */
    private static WorldSimulation mismatched(long population, long capacity) {
        WorldSimulation world = world(population, capacity, List.of());
        List<Person> created = world.createPeople(List.of(
                new PersonDraft("A", AQUILEIA), new PersonDraft("B", AQUILEIA),
                new PersonDraft("C", AQUILEIA), new PersonDraft("D", AQUILEIA)));
        Household household = world.createHousehold(AQUILEIA);
        world.addHouseholdMember(household.id(), created.get(0).id());
        world.addHouseholdMember(household.id(), created.get(1).id());
        world.assignOccupation(created.get(1).id(), Occupation.laborer());
        world.assignOccupation(created.get(2).id(), Occupation.laborer());
        return world;
    }

    private static WorldSimulation world(long population, long capacity, List<Person> people) {
        List<Subsystem> subsystems = new ArrayList<>();
        subsystems.add(new PopulationSubsystem());
        subsystems.add(new SubsistenceDriftSubsystem());
        subsystems.add(new FoodProductionSubsystem());
        subsystems.add(new HouseholdConsumptionSubsystem());
        Settlements settlements = Settlements.restore(List.of(
                new Settlement(AQUILEIA, "Aquileia", SimulationTime.ZERO, ANCHOR, population, capacity,
                        ResourceLedger.EMPTY),
                new Settlement(RAVENNA, "Ravenna", SimulationTime.ZERO,
                        WorldPosition.overworld(200, 200), population, capacity, ResourceLedger.EMPTY)));
        return new WorldSimulation(new SimulationContext(SimulationTime.ZERO, UNREADABLE_WORLD,
                settlements, WorldHistory.empty(), new SimulationRandom(SEED), Persons.restore(people),
                Buildings.empty(), Households.empty()), subsystems);
    }

    private static WorldSimulation load(SimulationData document) {
        return new WorldSimulation(new SimulationContext(SimulationTime.of(document.tick()),
                UNREADABLE_WORLD, Settlements.restore(document.settlements()),
                WorldHistory.restore(document.history()), new SimulationRandom(document.seed()),
                Persons.restore(document.people()), Buildings.restore(document.buildings()),
                Households.restore(document.households())),
                List.of(new PopulationSubsystem(), new FoodProductionSubsystem(),
                        new HouseholdConsumptionSubsystem()));
    }

    private static void tickOneDay(WorldSimulation world) {
        for (long tick = 0L; tick < DAY; tick++) {
            world.tick();
        }
    }

    private static long population(WorldSimulation world, SettlementId id) {
        return world.settlements().find(id).orElseThrow().population();
    }

    private static long gap(WorldSimulation world, SettlementId id) {
        return world.demographicCoverageOf(id).orElseThrow().representationGap();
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

    private static List<PersonId> ids(WorldSimulation world) {
        List<PersonId> ids = new ArrayList<>();
        for (Person person : world.persons().all()) {
            ids.add(person.id());
        }
        return ids;
    }

    private static List<PersonId> workerIds(WorldSimulation world) {
        List<PersonId> ids = new ArrayList<>();
        world.workersIn(AQUILEIA).forEach(person -> ids.add(person.id()));
        return ids;
    }
}
