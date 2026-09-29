package com.citystates.simulation.settlement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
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
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.person.Occupation;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.person.PersonLocation;
import com.citystates.simulation.person.Persons;
import com.citystates.simulation.resource.ResourceKind;
import com.citystates.simulation.resource.ResourceLedger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * The load-time authority transition: a world that loads is a world whose population counts are its
 * living identities.
 *
 * <p>This is the execution of the E4.2 contract in {@code docs/adr/0035-demographic-authority.md}. The
 * claims it pins are the ones the slice is judged on: the transition happens in the load path and
 * cannot be skipped, it changes one number per disagreeing settlement and nothing else, it creates and
 * deletes nobody, it consumes no identity, it is deterministic and idempotent, it never guesses at a
 * referential defect, and a save taken after it cannot carry the stale number.
 *
 * <p>Every fixture's {@link WorldView} throws from both methods, so no form of the transition can
 * satisfy these tests by reading a clock, a chunk or a loaded world.
 */
class PopulationReconciliationTest {

    private static final long SEED = 0xE4_2C01L;
    private static final SettlementId AQUILEIA = SettlementId.of(1L);
    private static final SettlementId RAVENNA = SettlementId.of(2L);
    private static final SettlementId VERONA = SettlementId.of(3L);

    private static final WorldView UNREADABLE_WORLD = new WorldView() {
        @Override
        public long worldGameTime() {
            throw new AssertionError("the transition must not read the Minecraft clock");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("the transition must not inspect or load chunks");
        }
    };

    // ---------------------------------------------------------------------------------------------
    // The four conservation cases
    // ---------------------------------------------------------------------------------------------

    /**
     * A world whose counts already agree is not touched at all: nothing is corrected, and the
     * settlement snapshot handed back is the very list that was restored — not a rebuilt list of equal
     * values, which is the difference between "nothing happened" and "something happened to agree".
     */
    @Test
    void anAgreeingWorldIsNotRebuiltAtAll() {
        Settlements settlements = Settlements.restore(
                List.of(settlement(AQUILEIA, "Aquileia", 3L, 500L),
                        settlement(RAVENNA, "Ravenna", 0L, 500L)));
        List<Settlement> restored = settlements.all();
        Persons people = people(AQUILEIA, 3);

        WorldSimulation world = load(settlements, people);

        assertTrue(world.populationCorrections().isEmpty(), "nothing disagreed, so nothing changed");
        assertSame(restored, world.settlements().all(), "the snapshot was not even rebuilt");
        assertEquals(3L, population(world, AQUILEIA));
        assertEquals(0L, population(world, RAVENNA));
    }

    /**
     * A stored count larger than the identities is stale arithmetic and is recomputed downward. The
     * 194 people it claimed are not manufactured: the model cannot name one of them, so creating a
     * record for one would be inventing a human from a disagreement
     * ({@code docs/adr/0035-demographic-authority.md}).
     */
    @Test
    void aStoredCountLargerThanTheIdentitiesIsRecomputedDownwardAndCreatesNobody() {
        List<Person> identities = people(AQUILEIA, 4).all();
        WorldSimulation world = load(List.of(settlement(AQUILEIA, "Aquileia", 198L, 500L)), identities);

        assertEquals(List.of(new Settlements.PopulationCorrection(AQUILEIA, Optional.of("Aquileia"), 198L, 4L)),
                world.populationCorrections());
        assertEquals(4L, population(world, AQUILEIA), "the count is the identities");
        assertEquals(4, world.persons().size(), "and no person was created for the 194");
        assertEquals(4L, world.livingPopulationOf(AQUILEIA));
        assertEquals(0L, world.demographicCoverageOf(AQUILEIA).orElseThrow().representationGap());
        assertTrue(world.history().all().isEmpty(), "and nothing was written to explain it");
    }

    /**
     * A stored count smaller than the identities is recomputed upward, and the identities that were
     * there all along are left exactly where they were. No identity is deleted to satisfy a number.
     */
    @Test
    void aStoredCountSmallerThanTheIdentitiesIsRecomputedUpwardAndDeletesNobody() {
        List<Person> identities = people(AQUILEIA, 5).all();
        WorldSimulation world = load(List.of(settlement(AQUILEIA, "Aquileia", 2L, 500L)), identities);

        assertEquals(1, world.populationCorrections().size());
        Settlements.PopulationCorrection correction = world.populationCorrections().get(0);
        assertEquals(2L, correction.storedPopulation());
        assertEquals(5L, correction.livingIdentities());
        assertEquals(3L, correction.difference(), "signed in the direction of the identities");
        assertEquals(5L, population(world, AQUILEIA));
        assertEquals(identities, world.persons().all(), "the same records, in the same order");
        assertEquals(0L, world.demographicCoverageOf(AQUILEIA).orElseThrow().representationGap());
    }

    /**
     * A settlement whose count is already right is not rebuilt while its neighbour is: the correction
     * is per settlement, and the world's creation order survives it.
     */
    @Test
    void eachSettlementIsCorrectedOnItsOwnAndTheOrderSurvives() {
        List<Settlement> restored = List.of(settlement(AQUILEIA, "Aquileia", 3L, 500L),
                settlement(RAVENNA, "Ravenna", 7L, 500L), settlement(VERONA, "Verona", 0L, 500L));
        Persons people = people(AQUILEIA, 3);
        for (int index = 1; index <= 2; index++) {
            people.create("R" + index, RAVENNA, Optional.empty());
        }

        WorldSimulation world = load(Settlements.restore(restored), people);

        assertEquals(List.of(new Settlements.PopulationCorrection(RAVENNA, Optional.of("Ravenna"), 7L, 2L)),
                world.populationCorrections(), "only the settlement that disagreed");
        assertEquals(List.of("Aquileia", "Ravenna", "Verona"),
                world.settlements().all().stream().map(s -> s.name().orElseThrow()).toList());
        assertEquals(3L, population(world, AQUILEIA));
        assertEquals(2L, population(world, RAVENNA));
        assertEquals(0L, population(world, VERONA));
    }

    /**
     * The dead are retained identity and never living population, on either side of the correction: a
     * count of five over five records, two of which are dead, is corrected to three.
     */
    @Test
    void deadIdentitiesAreNotCountedAsLivingPeople() {
        Persons people = people(AQUILEIA, 3);
        List<Person> identities = new ArrayList<>(people.all());
        identities.add(dead(AQUILEIA, 4L));
        identities.add(dead(AQUILEIA, 5L));

        WorldSimulation world = load(List.of(settlement(AQUILEIA, "Aquileia", 5L, 500L)), identities);

        assertEquals(3L, population(world, AQUILEIA), "the two corpses are not population");
        assertEquals(5, world.persons().size(), "and both are still retained records");
        assertFalse(world.persons().find(PersonId.of(4L)).orElseThrow().alive());
        assertEquals(3L, world.demographicCoverageOf(AQUILEIA).orElseThrow().livingPersonRecords());
        assertEquals(2L, world.demographicCoverageOf(AQUILEIA).orElseThrow().deadPersonRecords());
    }

    // ---------------------------------------------------------------------------------------------
    // What the transition refuses to do
    // ---------------------------------------------------------------------------------------------

    /**
     * Nothing is created, deleted, modified or recorded: every other collection is the same as the one
     * that was handed in, person for person and household for household, and the identity allocator is
     * exactly where the file left it — so the next person created takes the next id and no id was
     * consumed by the correction.
     */
    @Test
    void theTransitionReachesNoIdentityAndConsumesNoId() {
        List<Person> identities = people(AQUILEIA, 4).all();
        List<Household> households = List.of(
                new Household(HouseholdId.of(1L), AQUILEIA, List.of(), Optional.empty()));
        List<HistoricalFact> history = List.of();

        WorldSimulation world = load(List.of(settlement(AQUILEIA, "Aquileia", 198L, 500L)), identities,
                households, history, SimulationTime.of(4_800L));

        assertEquals(4L, population(world, AQUILEIA));
        assertEquals(identities, world.persons().all(), "every record is the instance that was restored");
        assertEquals(households, world.households().all());
        assertEquals(4_800L, world.tickCount(), "and the clock is the file's, not a step's");
        assertTrue(world.history().all().isEmpty());

        Person next = world.createPerson("Newcomer", AQUILEIA, Optional.empty());
        assertEquals(PersonId.of(5L), next.id());
        assertEquals(5L, population(world, AQUILEIA), "and the count follows it");
    }

    /**
     * An identity naming a settlement that is not in the file is a referential defect, and the load
     * refuses it. It is never repaired by guessing: the transition cannot reconcile a count for a
     * settlement the world does not have.
     */
    @Test
    void anIdentityNamingAMissingSettlementRefusesTheLoad() {
        List<Person> orphans = people(SettlementId.of(404L), 2).all();

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> load(List.of(settlement(AQUILEIA, "Aquileia", 0L, 500L)), orphans));

        assertTrue(thrown.getMessage().contains("missing settlement 404"),
                "the refusal names the defect: " + thrown.getMessage());
    }

    // ---------------------------------------------------------------------------------------------
    // Determinism, idempotence and persistence ordering
    // ---------------------------------------------------------------------------------------------

    /**
     * The same file produces the same corrections and the same world, twice, and the order the people
     * happen to be written in cannot reach the answer: the grouping is an order-independent addition
     * over the identities, and the corrections are reported in settlement creation order.
     */
    @Test
    void theTransitionIsDeterministicAndIndependentOfThePersistedOrder() {
        List<Settlement> settlements = List.of(settlement(AQUILEIA, "Aquileia", 40L, 500L),
                settlement(RAVENNA, "Ravenna", 1L, 500L));
        Persons pool = people(AQUILEIA, 3);
        pool.create("R1", RAVENNA, Optional.empty());
        pool.create("R2", RAVENNA, Optional.empty());
        List<Person> identities = pool.all();

        WorldSimulation first = load(settlements, identities);
        WorldSimulation second = load(settlements, identities);
        assertEquals(first.settlements().all(), second.settlements().all());
        assertEquals(first.populationCorrections(), second.populationCorrections());

        List<Person> shuffled = new ArrayList<>(identities);
        Collections.shuffle(shuffled, new Random(20260927L));
        WorldSimulation reordered = load(settlements, shuffled);

        assertEquals(first.settlements().all(), reordered.settlements().all(),
                "the counts cannot depend on the order the people were written in");
        assertEquals(first.populationCorrections(), reordered.populationCorrections());
        assertEquals(3L, population(reordered, AQUILEIA));
        assertEquals(2L, population(reordered, RAVENNA));
    }

    /**
     * A corrected world that is saved and loaded again has nothing left to correct, and the records
     * that come back are the records that went in.
     *
     * <p>This is the restart claim in its testable form: the file the second load reads holds the
     * identity count, so there is no second correction to make and nothing to report.
     */
    @Test
    void aCorrectedWorldLoadsAgainWithNothingToCorrect() {
        WorldSimulation world = load(List.of(settlement(AQUILEIA, "Aquileia", 198L, 500L)),
                people(AQUILEIA, 4).all());
        assertEquals(1, world.populationCorrections().size());

        SimulationData saved = document(world);
        assertEquals(4L, saved.settlements().get(0).population(),
                "the document holds the corrected count, not the stale one");

        WorldSimulation reloaded = load(saved);
        assertTrue(reloaded.populationCorrections().isEmpty(), "the second load has nothing to do");
        assertEquals(world.settlements().all(), reloaded.settlements().all());
        assertEquals(world.persons().all(), reloaded.persons().all());
        assertEquals(4L, population(reloaded, AQUILEIA));
    }

    /**
     * A save requested immediately after a load cannot carry the stale count, because there is no
     * moment in which the simulation exists with the count uncorrected: the transition is inside the
     * constructor, before anything can hold a reference to the world.
     */
    @Test
    void persistenceCannotCaptureTheStaleCount() {
        SimulationData stale = new SimulationData(SimulationData.CURRENT_VERSION,
                SimulationTime.TICKS_PER_DAY, SEED, List.of(settlement(AQUILEIA, "Aquileia", 198L, 500L)),
                List.of(alive(AQUILEIA, 1L)), List.of(), List.of(), List.of());

        // The document itself is stale and stays what it is; what matters is that nothing can ask the
        // world for a save before the world has reconciled it.
        assertEquals(198L, stale.settlements().get(0).population());
        WorldSimulation world = load(stale);
        assertEquals(1L, population(world, AQUILEIA));
        assertEquals(1L, document(world).settlements().get(0).population());
        assertEquals(SimulationTime.TICKS_PER_DAY, document(world).tick(),
                "and the clock was not advanced to get there");
    }

    /**
     * A world built from a mismatched file at a day boundary does not tick its way to agreement: the
     * transition is arithmetic over two collections and consumes no logical time.
     */
    @Test
    void theTransitionConsumesNoLogicalTimeAndRunsNoSubsystem() {
        WorldSimulation world = load(List.of(settlement(AQUILEIA, "Aquileia", 99L, 500L)),
                people(AQUILEIA, 2).all(), List.of(), List.of(),
                SimulationTime.of(SimulationTime.TICKS_PER_DAY * 30L));

        assertEquals(2L, population(world, AQUILEIA), "not 99, and not 99 plus thirty days of drift");
        assertEquals(SimulationTime.TICKS_PER_DAY * 30L, world.tickCount());
        assertEquals(0L, world.resourceQuantity(AQUILEIA, ResourceKind.FOOD),
                "no harvest ran during the load");
    }

    // ---------------------------------------------------------------------------------------------
    // The claim the previous slice made, kept
    // ---------------------------------------------------------------------------------------------

    /**
     * Two worlds with identical identities and counts 194 apart still produce identical outcomes — and
     * now the count a world is <i>loaded</i> with cannot reach any rule at all, because it is
     * reconciled before the world exists.
     */
    @Test
    void aWorldLoadedWithAStaleCountBehavesExactlyLikeOneLoadedWithout() {
        WorldSimulation stale = load(List.of(settlement(AQUILEIA, "Aquileia", 194L, 500L)),
                people(AQUILEIA, 3).all());
        WorldSimulation exact = load(List.of(settlement(AQUILEIA, "Aquileia", 3L, 500L)),
                people(AQUILEIA, 3).all());

        assertEquals(1, stale.populationCorrections().size(), "the stale one was corrected on the way in");
        assertEquals(exact.settlements().all(), stale.settlements().all());
        assertEquals(exact.persons().all(), stale.persons().all());
        assertEquals(exact.demographicCoverageOf(AQUILEIA), stale.demographicCoverageOf(AQUILEIA));
        assertEquals(exact.livingPopulationOf(AQUILEIA), stale.livingPopulationOf(AQUILEIA));
    }

    // ---------------------------------------------------------------------------------------------
    // Fixtures
    // ---------------------------------------------------------------------------------------------

    private static WorldSimulation load(List<Settlement> settlements, List<Person> people) {
        return load(settlements, people, List.of(), List.of(), SimulationTime.ZERO);
    }

    private static WorldSimulation load(Settlements settlements, Persons people) {
        return world(settlements, people, List.of(), SimulationTime.ZERO);
    }

    /** The world a file becomes: every collection restored, the clock restored, then reconciled. */
    private static WorldSimulation load(SimulationData data) {
        return world(Settlements.restore(data.settlements()), Persons.restore(data.people()),
                data.households(), SimulationTime.of(data.tick()),
                WorldHistory.restore(data.history()));
    }

    private static WorldSimulation load(List<Settlement> settlements, List<Person> people,
            List<Household> households, List<HistoricalFact> history, SimulationTime tick) {
        return world(Settlements.restore(settlements), Persons.restore(people), households, tick,
                WorldHistory.restore(history));
    }

    private static WorldSimulation world(Settlements settlements, Persons people,
            List<Household> households, SimulationTime tick) {
        return world(settlements, people, households, tick, WorldHistory.empty());
    }

    private static WorldSimulation world(Settlements settlements, Persons people,
            List<Household> households, SimulationTime tick, WorldHistory history) {
        List<Subsystem> subsystems = List.of();
        return new WorldSimulation(new SimulationContext(tick, UNREADABLE_WORLD, settlements, history,
                new SimulationRandom(SEED), people, Buildings.empty(), Households.restore(households)),
                subsystems);
    }

    private static SimulationData document(WorldSimulation world) {
        return new SimulationData(SimulationData.CURRENT_VERSION, world.tickCount(),
                world.randomSeed(), world.settlements().all(), world.persons().all(),
                world.buildings().all(), world.households().all(), world.history().all());
    }

    private static Settlement settlement(SettlementId id, String name, long population, long capacity) {
        return new Settlement(id, name, SimulationTime.ZERO,
                WorldPosition.overworld((int) (id.value() % 128L), 0), population, capacity,
                ResourceLedger.EMPTY);
    }

    /** `count` living identities in one settlement, ids 1..count in creation order. */
    private static Persons people(SettlementId settlementId, int count) {
        Persons people = Persons.empty();
        for (int index = 1; index <= count; index++) {
            people.create("P" + index, settlementId, Optional.empty());
        }
        return people;
    }

    private static Person alive(SettlementId settlementId, long id) {
        return new Person(PersonId.of(id), "P" + id, settlementId, true, 0L, false, List.of(),
                Optional.empty(), Optional.empty(), PersonLocation.atSettlement(),
                Occupation.UNASSIGNED);
    }

    private static Person dead(SettlementId settlementId, long id) {
        return new Person(PersonId.of(id), "P" + id, settlementId, false, 0L, false, List.of(),
                Optional.empty(), Optional.empty(), PersonLocation.atSettlement(),
                Occupation.UNASSIGNED);
    }

    private static long population(WorldSimulation world, SettlementId id) {
        return world.settlements().find(id).orElseThrow().population();
    }
}
