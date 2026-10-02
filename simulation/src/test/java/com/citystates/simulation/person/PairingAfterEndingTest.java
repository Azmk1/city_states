package com.citystates.simulation.person;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.FreshWorld;
import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.Subsystem;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.building.ConstructionSubsystem;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.data.SimulationDataMigrations;
import com.citystates.simulation.demography.DemographicTransition;
import com.citystates.simulation.demography.FertilitySubsystem;
import com.citystates.simulation.demography.MortalitySubsystem;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.settlement.FoodProductionSubsystem;
import com.citystates.simulation.settlement.HouseholdConsumptionSubsystem;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import com.citystates.simulation.settlement.SubsistenceDriftSubsystem;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * What changes once a pair may end and the person in it may pair again — and what must not.
 *
 * <p><b>This is B1.4.3's correctness suite, and its subject is the same rule, not a new one.</b>
 * A person whose earlier pair ended through a partner's death is <i>unpaired</i>: the canonical link
 * was cleared by the death, so they are an ordinary candidate at the next annual boundary through
 * {@link PairingV1Policy} as written. There is no remarriage hazard, no cooldown, no widow branch and
 * no second relationship semantics, and the tests here are the ones that would fail if any of those
 * appeared:
 *
 * <ul>
 *   <li><b>Eligibility with history</b> — one ended pair, or several, leaves a person available;
 *       a current pair still refuses no matter what is behind it; a dead person is never available.
 *   <li><b>The shared boundary</b> — pairing runs before mortality, so a partner's death at an
 *       annual boundary cannot produce a pair in that same window. The next annual boundary is the
 *       first opportunity, and it is a real one.
 *   <li><b>A migrated widow</b> — a schema 23 file whose pair has a dead endpoint becomes an
 *       <i>undated</i> ended record and a free survivor, who then pairs through the unchanged rule;
 *       the unknown end tick stays unknown through the pairing, a save and a restart.
 *   <li><b>Restart equivalence with a second pair in the run</b> — a world in which somebody has
 *       formed a pair, lost a partner and formed another is saved and reloaded and must continue into
 *       the same future, document for document.
 * </ul>
 *
 * <p><b>The invariant every one of them leans on:</b> a person's lifetime pair count is the ended
 * records about them plus the current pair, if any — nothing else can have happened to a pair in this
 * version. It is asserted directly wherever a fixture holds history.
 *
 * @see RelationshipLifecycleTest for what an ended pair is, and for the fertility and ancestry
 *     scenarios that a second pair must not disturb
 * @see docs/adr/0053-pairing-v1-policy.md for the rule and its re-validated rate
 * @see docs/adr/0054-relationship-lifecycle.md for the end transition
 */
class PairingAfterEndingTest {

    private static final SettlementId AQUILEIA = SettlementId.of(1L);
    private static final HouseholdId HOME = HouseholdId.of(1L);
    private static final long SEED = SimulationData.DEFAULT_SEED;

    /** Every adult in these fixtures is comfortably inside every policy window. */
    private static final long ADULT_AGE_YEARS = 30L;

    /** A settlement clock past every fixture birth, on no particular cadence. */
    private static final long NOW = 100L * HumanTime.TICKS_PER_YEAR;

    private static final long CADENCE = PairingV1Policy.EVALUATION_WINDOW_TICKS;

    private static final WorldView NO_WORLD = new WorldView() {

        @Override
        public long worldGameTime() {
            throw new AssertionError("no simulation rule may read the Minecraft clock");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("no simulation rule may inspect or load a chunk");
        }
    };

    // ------------------------------------------------------------------------------------------
    // A person whose pairs have ended is unpaired, and that is all
    // ------------------------------------------------------------------------------------------

    @Test
    void aPersonWhosePairsHaveEndedIsAnOrdinaryCandidateAgain() {
        WorldSimulation world = world(document(List.of(
                person(1L, BiologicalSex.FEMALE, List.of()),
                person(2L, BiologicalSex.MALE, List.of()),
                person(3L, BiologicalSex.MALE, List.of()),
                person(5L, BiologicalSex.MALE, List.of())),
                List.of(ended(1L, 2L), ended(1L, 3L)), List.of()));

        assertEquals(List.of(ended(1L, 2L), ended(1L, 3L)), world.endedPairsOf(PersonId.of(1L)),
                "two relationships ended and both are still canonical truth");
        assertEquals(2, lifetimePairs(world, 1L),
                "and the lifetime-pair count is exactly the ended records plus the current pair");

        assertTrue(PairingV1Policy.available(person(world, 1L), world.persons(), NOW),
                "a person with ended pairs and no current pair is available: the ontology cleared"
                        + " the link and this predicate reads presence, never history");
        assertEquals(Optional.empty(),
                PairingV1Policy.whyNotEligible(person(world, 1L), person(world, 5L), world.persons(),
                        NOW),
                "and the pairwise judgement has nothing to object to, at the same hazard and"
                        + " cadence as anybody's first pair");

        // History is not a penalty either: several ended pairs leave the candidate pool treating
        // this person exactly like an adult who has never paired.
        world.establishSpouse(PersonId.of(1L), PersonId.of(5L));
        assertEquals(3, lifetimePairs(world, 1L),
                "the third episode is current and the two earlier ones are ended");
        assertFalse(PairingV1Policy.available(person(world, 1L), world.persons(), NOW),
                "but a current pair refuses, exactly as it always did");
        assertEquals(Optional.of(PairingV1Policy.NotEligible.ALREADY_PAIRED),
                PairingV1Policy.whyNotEligible(person(world, 1L), person(world, 3L), world.persons(),
                        NOW),
                "a person holding a current pair is unavailable whatever ended behind them");
    }

    @Test
    void aDeadPersonIsUnavailableHoweverManyPairsEnded() {
        WorldSimulation world = world(document(List.of(
                person(1L, BiologicalSex.FEMALE, List.of()),
                deadPerson(2L, BiologicalSex.MALE),
                person(3L, BiologicalSex.MALE, List.of())),
                List.of(ended(1L, 2L)), List.of()));

        assertEquals(1, lifetimePairs(world, 2L),
                "the dead person's lifetime count is their one ended pair");
        assertEquals(Optional.of(PairingV1Policy.NotEligible.NOT_LIVING),
                PairingV1Policy.whyNotEligible(person(world, 2L), person(world, 3L), world.persons(),
                        NOW),
                "and no amount of history makes a dead person a candidate: liveness is checked"
                        + " before anything else");
        assertFalse(PairingV1Policy.available(person(world, 2L), world.persons(), NOW));
    }

    // ------------------------------------------------------------------------------------------
    // The shared boundary
    // ------------------------------------------------------------------------------------------

    @Test
    void aDeathAtTheSharedBoundaryCannotRemarryTheSurvivorInTheSameWindow() {
        SimulationData document = document(List.of(
                person(1L, BiologicalSex.FEMALE, List.of()),
                person(2L, BiologicalSex.MALE, List.of()),
                person(3L, BiologicalSex.MALE, List.of())),
                List.of(), List.of(pair(1L, 2L)));

        // The boundary is chosen so that the survivor's next pair would form at it AND at the next
        // annual boundary if the survivor were free at both: the same-candidate double pin is what
        // makes "the window did not form it" a statement about the order rather than about the draw.
        PairingV1Policy.Candidate nextPair =
                new PairingV1Policy.Candidate(PersonId.of(1L), PersonId.of(3L));
        SimulationRandom random = new SimulationRandom(SEED);
        long boundary = CADENCE * 1_200L;
        while (!(PairingV1Policy.forms(random, nextPair, boundary,
                        PairingV1Policy.PAIRING_HAZARD_NUMERATOR)
                && PairingV1Policy.forms(random, nextPair, boundary + CADENCE,
                        PairingV1Policy.PAIRING_HAZARD_NUMERATOR))) {
            boundary += CADENCE;
        }

        WorldSimulation world = world(document, List.of(new PairingSubsystem(),
                new DeathAt(PersonId.of(2L), boundary)));
        world.restoreTick(boundary - 1L);
        world.tick();

        assertEquals(Optional.empty(), world.spouseOf(PersonId.of(1L)),
                "the survivor cannot pair in the window their partner died in, even though that"
                        + " window's draw would have formed the pair: pairing runs before mortality"
                        + " on the shared boundary, and the survivor was still paired when it ran");
        assertEquals(Optional.empty(), world.spouseOf(PersonId.of(3L)),
                "and nobody else formed a pair either, so the window really formed nothing");
        assertEquals(List.of(ended(1L, 2L, boundary)), world.endedPairs(),
                "the death ended the pair inside its own commit, dated at the boundary");
        assertEquals(0, world.persons().all().stream()
                        .filter(person -> person.canonicalSpouse().isPresent()).count(),
                "and no canonical link survives a boundary whose death ended a pair");

        // The next annual boundary is the survivor's first real opportunity, and the draw chosen
        // above is a successful one there.
        world.restoreTick(boundary + CADENCE - 1L);
        world.tick();

        assertEquals(Optional.of(PersonId.of(3L)), world.spouseOf(PersonId.of(1L)),
                "the next Pairing V1 opportunity pairs the survivor through the unchanged rule,"
                        + " at a different boundary and therefore at a different addressed draw");
        assertEquals(1, world.endedPairs().size(),
                "and the earlier relationship is still exactly one record");
        assertEquals(2, lifetimePairs(world, 1L),
                "so the survivor's lifetime pair count is their ended pair plus their current one");
    }

    // ------------------------------------------------------------------------------------------
    // A migrated widow
    // ------------------------------------------------------------------------------------------

    @Test
    void aMigratedWidowPairsAgainAndHerUnknownEndStaysUnknown() {
        List<Person> legacyPeople = List.of(
                person(1L, BiologicalSex.FEMALE, List.of())
                        .withCanonicalSpouse(PersonId.of(2L)),
                deadPerson(2L, BiologicalSex.MALE),
                person(3L, BiologicalSex.MALE, List.of()));
        SimulationData legacy = new SimulationData(23, NOW, SEED, List.of(settlement(legacyPeople)),
                legacyPeople, List.of(), List.of(household(legacyPeople)), List.of(), List.of());

        SimulationData migrated = SimulationDataMigrations.migrate(legacy);
        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertEquals(List.of(new EndedPair(PersonId.of(1L), PersonId.of(2L), Optional.empty())),
                migrated.endedPairs(),
                "schema 23's dead-endpoint link becomes one record with no end tick: Person"
                        + " carries no death tick and the migration does not invent one");
        assertEquals(Optional.empty(), migrated.people().get(0).canonicalSpouse(),
                "and the survivor is free the moment the world loads");

        WorldSimulation world = world(migrated, List.of(new PairingSubsystem()));
        int boundaries = 0;
        while (world.spouseOf(PersonId.of(1L)).isEmpty()) {
            // The rule is due only on its own cadence, so the clock is moved to the next annual
            // boundary rather than by one cadence from wherever the migration left it.
            long next = (world.tickCount() / CADENCE + 1L) * CADENCE;
            world.restoreTick(next - 1L);
            world.tick();
            if (++boundaries > 10_000) {
                throw new AssertionError("the migrated widow was never formed into a pair");
            }
        }

        assertEquals(Optional.of(PersonId.of(3L)), world.spouseOf(PersonId.of(1L)),
                "the migrated widow pairs through Pairing V1 as written, with no migration-specific"
                        + " policy and no liveness branch anywhere");
        assertEquals(List.of(new EndedPair(PersonId.of(1L), PersonId.of(2L), Optional.empty())),
                world.endedPairs(),
                "the new current pair coexists with the historical ended one, whose tick is still"
                        + " exactly as unknown as migration left it");
        assertEquals(2, lifetimePairs(world, 1L));

        // A save and a real load: the unknown end must not acquire a tick from the clock, and the
        // current pair must survive beside it.
        SimulationData saved = world.captureSnapshot().document();
        WorldSimulation restarted = world(saved, List.of(new PairingSubsystem()));
        assertEquals(Optional.of(PersonId.of(3L)), restarted.spouseOf(PersonId.of(1L)),
                "the pair formed after migration survives a restart");
        assertEquals(List.of(new EndedPair(PersonId.of(1L), PersonId.of(2L), Optional.empty())),
                restarted.endedPairs(),
                "and the archived end is still undated: a restart is not an observer that finally"
                        + " saw it happen");
        assertEquals(saved, SimulationDataMigrations.migrate(restarted.captureSnapshot().document()),
                "the reloaded world is the document it was saved from");
    }

    // ------------------------------------------------------------------------------------------
    // Restart equivalence with a second pair in the run
    // ------------------------------------------------------------------------------------------

    @Test
    void anInterruptedRunWithASecondPairInItContinuesIdentically() {
        WorldSimulation uninterrupted = freshWorld();
        int years = 0;
        while (years < 120 && !someoneHasASecondPair(uninterrupted)) {
            stepYear(uninterrupted);
            years++;
        }
        assertTrue(someoneHasASecondPair(uninterrupted),
                "the production composition at this seed reaches a living person who formed a pair,"
                        + " lost a partner and formed another, within 120 years — or this test is"
                        + " asserting the restart of a world the scenario never happened in");

        SimulationData snapshot = uninterrupted.captureSnapshot().document();
        WorldSimulation reloaded = reload(snapshot);
        assertEquals(snapshot, reloaded.captureSnapshot().document(),
                "a reload changes nothing while the clock stands still, second pair and all");

        for (int window = 0; window < 24; window++) {
            stepWindow(uninterrupted);
            stepWindow(reloaded);
            assertEquals(uninterrupted.captureSnapshot().document(),
                    reloaded.captureSnapshot().document(),
                    "the interrupted run and the uninterrupted one must agree after window "
                            + (window + 1) + " of the second half: the draws are addressed by the"
                            + " boundary and the pair's own lower id, and the ended store is canonical"
                            + " state rather than a replayable log");
        }

        // Every dimension the restart must preserve, asserted on its own as well as through the
        // document: people record for record (liveness, birth times, parents, current links),
        // ended pairs, households, settlements, history and the clock.
        assertEquals(uninterrupted.persons().all(), reloaded.persons().all());
        assertEquals(uninterrupted.endedPairs(), reloaded.endedPairs(),
                "the ended records are part of what a restart preserves");
        assertEquals(uninterrupted.households().all(), reloaded.households().all(),
                "pairing and pairing again move nobody");
        assertEquals(uninterrupted.settlements().all(), reloaded.settlements().all());
        assertEquals(uninterrupted.history().all(), reloaded.history().all(),
                "and no relationship fact entered the history on either side");
        assertEquals(uninterrupted.tickCount(), reloaded.tickCount());
        assertTrue(someoneHasASecondPair(uninterrupted),
                "the second-pair life is still there after the restart, so the equality above is"
                        + " not the equality of two worlds that never had one");
        assertEquals(0, lifetimePairInvariantViolations(uninterrupted),
                "and every person's lifetime pair count is their ended records plus their current"
                        + " pair, in the uninterrupted world and therefore in both");
    }

    // ------------------------------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------------------------------

    /** Whether some living person holds a current pair and at least one ended one. */
    private static boolean someoneHasASecondPair(WorldSimulation world) {
        for (Person person : world.persons().all()) {
            if (person.alive() && world.spouseOf(person.id()).isPresent()
                    && !world.endedPairsOf(person.id()).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    /** A person's lifetime pair count: the ended records about them plus the current pair. */
    private static long lifetimePairs(WorldSimulation world, long personId) {
        return world.endedPairsOf(PersonId.of(personId)).size()
                + (world.spouseOf(PersonId.of(personId)).isPresent() ? 1L : 0L);
    }

    /**
     * How many people violate the lifetime-pair invariant, which is asserted to be zero: a person's
     * lifetime pair count is the ended records about them plus the current pair, because nothing
     * else can happen to a pair in this version.
     */
    private static long lifetimePairInvariantViolations(WorldSimulation world) {
        long violations = 0L;
        for (Person person : world.persons().all()) {
            // The current-pair term is the derived answer, because the link lives on the lower id
            // and the higher endpoint's own record carries none.
            long ended = world.endedPairsOf(person.id()).size();
            long current = world.spouseOf(person.id()).isPresent() ? 1L : 0L;
            long expected = ended + current;
            if (lifetimePairs(world, person.id().value()) != expected) {
                violations++;
            }
        }
        return violations;
    }

    private static Person person(long id, BiologicalSex sex, List<PersonId> parents) {
        return new Person(PersonId.of(id), Optional.of("P" + id), AQUILEIA, true, 0L, false, parents,
                Optional.empty(),
                Optional.of(SimulationTime.of(NOW - ADULT_AGE_YEARS * HumanTime.TICKS_PER_YEAR)),
                PersonLocation.atSettlement(), Occupation.UNASSIGNED, Optional.of(sex));
    }

    private static Person deadPerson(long id, BiologicalSex sex) {
        return new Person(PersonId.of(id), Optional.of("P" + id), AQUILEIA, false, 0L, false, List.of(),
                Optional.empty(),
                Optional.of(SimulationTime.of(NOW - ADULT_AGE_YEARS * HumanTime.TICKS_PER_YEAR)),
                PersonLocation.atSettlement(), Occupation.UNASSIGNED, Optional.of(sex));
    }

    private static Person person(WorldSimulation world, long id) {
        return world.persons().find(PersonId.of(id)).orElseThrow();
    }

    private static EndedPair ended(long first, long second) {
        return new EndedPair(PersonId.of(first), PersonId.of(second), Optional.empty());
    }

    private static EndedPair ended(long first, long second, long tick) {
        return new EndedPair(PersonId.of(first), PersonId.of(second),
                Optional.of(SimulationTime.of(tick)));
    }

    private static Persons.PairFormation pair(long first, long second) {
        return new Persons.PairFormation(PersonId.of(first), PersonId.of(second));
    }

    private static Settlement settlement(List<Person> people) {
        long living = people.stream().filter(Person::alive).count();
        return new Settlement(AQUILEIA, "Aquileia", SimulationTime.ZERO,
                WorldPosition.overworld(0, 0), living, 200L);
    }

    private static Household household(List<Person> people) {
        return new Household(HOME, AQUILEIA, people.stream().map(Person::id).toList(),
                Optional.empty());
    }

    /**
     * The document a save would hold: one household with everybody in it, the pairs stated as current
     * links and the ended ones stated separately, validated by the record's own constructor.
     */
    private static SimulationData document(List<Person> people, List<EndedPair> ended,
            List<Persons.PairFormation> pairs) {
        List<Person> linked = new ArrayList<>(people);
        for (Persons.PairFormation formation : pairs) {
            int index = indexOf(linked, formation.first());
            linked.set(index, linked.get(index).withCanonicalSpouse(formation.second()));
        }
        return new SimulationData(SimulationData.CURRENT_VERSION, NOW, SEED,
                List.of(settlement(linked)), linked, List.of(), List.of(household(linked)), List.of(),
                ended);
    }

    private static int indexOf(List<Person> people, PersonId id) {
        for (int index = 0; index < people.size(); index++) {
            if (people.get(index).id().equals(id)) {
                return index;
            }
        }
        throw new IllegalArgumentException("no person " + id.value() + " in this fixture");
    }

    /** The real load path, with a stated composition, so a rule can be registered over the fixture. */
    private static WorldSimulation world(SimulationData document, List<Subsystem> composition) {
        SimulationData migrated = SimulationDataMigrations.migrate(document);
        SimulationContext context = new SimulationContext(SimulationTime.of(migrated.tick()), NO_WORLD,
                Settlements.restore(migrated.settlements()), WorldHistory.restore(migrated.history()),
                new SimulationRandom(migrated.seed()), Persons.restore(migrated.people()),
                Buildings.restore(migrated.buildings()), Households.restore(migrated.households()),
                EndedPairs.restore(migrated.endedPairs()));
        return new WorldSimulation(context, composition);
    }

    private static WorldSimulation world(SimulationData document) {
        return world(document, List.of());
    }

    /** A genuinely new world's beginning, exactly as a server's startup path produces one. */
    private static WorldSimulation freshWorld() {
        SimulationContext context = new SimulationContext(SimulationTime.ZERO, NO_WORLD,
                Settlements.empty(), WorldHistory.empty(), new SimulationRandom(SEED), Persons.empty(),
                Buildings.empty(), Households.empty(), EndedPairs.empty());
        WorldSimulation world = new WorldSimulation(context, productionComposition());
        FreshWorld.begin(world, WorldPosition.overworld(-64, 96));
        return world;
    }

    private static WorldSimulation reload(SimulationData document) {
        return world(document, productionComposition());
    }

    private static List<Subsystem> productionComposition() {
        return List.of(new SubsistenceDriftSubsystem(), new ConstructionSubsystem(),
                new WorkRoutineSubsystem(), new FoodProductionSubsystem(),
                new HouseholdConsumptionSubsystem(), new PairingSubsystem(), new FertilitySubsystem(),
                new MortalitySubsystem());
    }

    /** The server's own clock reaching the next thirty-day boundary, without ticking it 720,000 times. */
    private static void stepWindow(WorldSimulation world) {
        world.restoreTick(world.tickCount() + PairingV1Policy.WINDOW_TICKS - 1L);
        world.tick();
    }

    private static void stepYear(WorldSimulation world) {
        for (int window = 0; window < PairingV1Policy.WINDOWS_PER_YEAR; window++) {
            stepWindow(world);
        }
    }

    /**
     * A harness-only mortality shape: one named person is proposed dead at one stated annual
     * boundary. It sits at the mortality rule's own order and proposes through the demographic seam,
     * so the commit is the production death commit and the ordering being tested is the production
     * ordering rather than a test's idea of it.
     */
    private record DeathAt(PersonId who, long boundary) implements Subsystem {

        @Override
        public String id() {
            return "death-at-the-test-boundary";
        }

        @Override
        public long intervalTicks() {
            return CADENCE;
        }

        @Override
        public int order() {
            return MortalitySubsystem.ORDER;
        }

        @Override
        public void tick(SimulationContext context) {
            if (context.time().tick() == boundary) {
                context.demography().propose(new DemographicTransition.Death(who));
            }
        }
    }
}
