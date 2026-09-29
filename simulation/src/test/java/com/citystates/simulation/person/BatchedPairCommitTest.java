package com.citystates.simulation.person;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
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
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.person.Persons.PairFormation;
import com.citystates.simulation.person.Persons.PairOutcome;
import com.citystates.simulation.person.Persons.PairRefusal;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * What a window of canonical pairs must do, and what it must not.
 *
 * <p><b>The invariant under every test here is that batching is a performance change and nothing
 * else.</b> One pair and a window of pairs are two entry shapes into one relationship rule, so every
 * property a lone pair has — the link on the lower id, the derived reverse answer, the refusal to give
 * anybody a second spouse, the untouched household, the absent fact — has to survive being asked for
 * many at once. A batch that is fast because it checks once instead of many times is not a batched
 * commit; it is a different, worse transaction.
 *
 * <p><b>And the other half, which is easier to get wrong:</b> this transaction stays ignorant of
 * everything a pairing <i>policy</i> would decide. Age, known age, biology, settlement, household and
 * kinship are all refused here as inputs, and the tests that prove it pair people a V1 policy would
 * never propose — across settlements, with no recorded biology, of the same classification, with no
 * date of birth, and inside one recorded family — because a canonical pair is a stated relationship
 * and not a reproductive capacity ({@code docs/adr/0052-batched-canonical-pair-commit.md}).
 *
 * <p>Every test runs over a real {@code WorldSimulation} on real collections, and the reload test goes
 * through the production document and migration path, so the commit and the load path are the ones a
 * server uses.
 */
class BatchedPairCommitTest {

    private static final SettlementId AQUILEIA = SettlementId.of(1L);
    private static final SettlementId FAR_ANCHOR = SettlementId.of(2L);

    // --- the single pair is the batch ---------------------------------------------------------------

    @Test
    void anEmptyBatchWritesNothingAndAllocatesNothing() {
        World world = world();
        List<Person> before = world.simulation.persons().all();
        int facts = world.historySize();

        assertEquals(List.of(), world.simulation.establishSpousesBatch(List.of()));

        assertEquals(before, world.simulation.persons().all());
        assertEquals(facts, world.historySize(), "a relationship is state, and this one records no fact");
        assertEquals(world.probe.id().value() + 1L, nextIdentity(world),
                "an empty batch cannot consume an identity");
    }

    @Test
    void onePairThroughTheBatchIsTheSameCommitAsTheSingleOperation() {
        World single = world();
        World batched = world();

        Person updated = single.simulation.establishSpouse(single.first.id(), single.second.id());
        List<PairOutcome> outcomes = batched.simulation.establishSpousesBatch(
                List.of(new PairFormation(batched.first.id(), batched.second.id())));

        assertEquals(1, outcomes.size());
        assertTrue(outcomes.get(0).committed(), "two unpaired people, one commit");
        assertEquals(single.simulation.persons().all(), batched.simulation.persons().all(),
                "the whole people list must be identical field for field: a batch that builds a"
                        + " different record is a second relationship semantics");
        assertEquals(updated, batched.simulation.persons().find(updated.id()).orElseThrow(),
                "and the single entry shape still returns the canonical endpoint it always returned");
    }

    @Test
    void aWindowOfPairsCommitsEveryOneOfThemAndRewritesOnlyThePairedEndpoints() {
        World world = world();
        List<Person> before = world.simulation.persons().all();

        List<PairOutcome> outcomes = world.simulation.establishSpousesBatch(List.of(
                new PairFormation(world.first.id(), world.second.id()),
                new PairFormation(world.third.id(), world.fourth.id()),
                new PairFormation(world.fifth.id(), world.sixth.id())));

        assertEquals(3, outcomes.size());
        assertTrue(outcomes.stream().allMatch(PairOutcome::committed),
                "six unpaired people, three commits");
        assertEquals(before.size(), world.simulation.persons().all().size(),
                "a pair creates nobody and deletes nobody");
        for (int index = 0; index < before.size(); index++) {
            Person person = world.simulation.persons().all().get(index);
            if (person.id().equals(world.first.id()) || person.id().equals(world.second.id())
                    || person.id().equals(world.third.id()) || person.id().equals(world.fourth.id())
                    || person.id().equals(world.fifth.id()) || person.id().equals(world.sixth.id())) {
                continue;
            }
            assertSame(person, before.get(index), "person " + person.id().value() + " is in no pair and"
                    + " must not have been rebuilt at all");
        }
        assertEquals(world.probe.id().value() + 1L, nextIdentity(world),
                "a relationship allocates no identity, so the next person's id cannot have moved");
        for (PairOutcome outcome : outcomes) {
            Person one = world.simulation.persons().find(outcome.pair().first()).orElseThrow();
            Person other = world.simulation.persons().find(outcome.pair().second()).orElseThrow();
            assertEquals(Optional.of(other.id()), world.simulation.spouseOf(one.id()));
            assertEquals(Optional.of(one.id()), world.simulation.spouseOf(other.id()),
                    "both endpoints answer, one of them from the derived link");
            assertEquals(other.id(), one.canonicalSpouse().orElseThrow(),
                    "the persisted link lives on the lower id and nowhere else");
            assertTrue(other.canonicalSpouse().isEmpty(),
                    "the higher endpoint stores nothing and is answered from the index");
        }
    }

    @Test
    void orientationCannotChangeWhatIsStored() {
        World forwards = world();
        World backwards = world();

        forwards.simulation.establishSpousesBatch(
                List.of(new PairFormation(forwards.first.id(), forwards.second.id())));
        backwards.simulation.establishSpousesBatch(
                List.of(new PairFormation(backwards.second.id(), backwards.first.id())));

        assertEquals(forwards.simulation.persons().all(), backwards.simulation.persons().all(),
                "stating the pair the other way round must produce byte-identical truth");
    }

    // --- sequential conflicts --------------------------------------------------------------------------

    @Test
    void aPairThisBatchAlreadyFormedIsRefusedRatherThanFormedTwice() {
        World world = world();

        List<PairOutcome> outcomes = world.simulation.establishSpousesBatch(List.of(
                new PairFormation(world.first.id(), world.second.id()),
                new PairFormation(world.first.id(), world.second.id()),
                new PairFormation(world.second.id(), world.first.id())));

        assertTrue(outcomes.get(0).committed());
        assertEquals(Optional.of(PairRefusal.ALREADY_PAIRED), outcomes.get(1).refusal(),
                "the exact duplicate is judged against the pair this call has already accepted");
        assertEquals(Optional.of(PairRefusal.ALREADY_PAIRED), outcomes.get(2).refusal(),
                "and the reversed duplicate is the same request, because orientation is canonicalised");
        assertEquals(Optional.of(world.second.id()), world.simulation.spouseOf(world.first.id()),
                "still exactly one pair");
    }

    @Test
    void aSharedEndpointRefusesEveryLaterRequestAndKeepsTheFirst() {
        World world = world();

        List<PairOutcome> outcomes = world.simulation.establishSpousesBatch(List.of(
                new PairFormation(world.first.id(), world.second.id()),
                new PairFormation(world.first.id(), world.third.id()),
                new PairFormation(world.fourth.id(), world.fifth.id())));

        assertTrue(outcomes.get(0).committed());
        assertEquals(Optional.of(PairRefusal.ALREADY_PAIRED), outcomes.get(1).refusal(),
                "the second request wants somebody the first one already paired");
        assertTrue(outcomes.get(2).committed(), "and an independent pair is unaffected");
        assertTrue(world.simulation.spouseOf(world.third.id()).isEmpty(),
                "a refused request mutates nothing at all");
    }

    @Test
    void aChainOverlapsOnlyAtItsLinks() {
        World world = world();

        List<PairOutcome> outcomes = world.simulation.establishSpousesBatch(List.of(
                new PairFormation(world.first.id(), world.second.id()),
                new PairFormation(world.second.id(), world.third.id()),
                new PairFormation(world.third.id(), world.fourth.id())));

        assertTrue(outcomes.get(0).committed());
        assertEquals(Optional.of(PairRefusal.ALREADY_PAIRED), outcomes.get(1).refusal(),
                "the second link wants the second person, who the first link already paired");
        assertTrue(outcomes.get(2).committed(),
                "and the third link is unaffected: a refused request consumed nobody, so the third"
                        + " person is still free to pair with the fourth");
        assertEquals(4, pairedPeople(world), "two pairs, and the middle pair it proposed is not one");
    }

    @Test
    void onePersonNeverEndsUpWithTwoSpouses() {
        World world = world();

        world.simulation.establishSpousesBatch(List.of(
                new PairFormation(world.first.id(), world.second.id()),
                new PairFormation(world.first.id(), world.third.id()),
                new PairFormation(world.first.id(), world.fourth.id()),
                new PairFormation(world.second.id(), world.fifth.id()),
                new PairFormation(world.third.id(), world.sixth.id())));

        assertEquals(Optional.of(world.second.id()), world.simulation.spouseOf(world.first.id()));
        assertEquals(Optional.of(world.first.id()), world.simulation.spouseOf(world.second.id()));
        assertEquals(Optional.of(world.sixth.id()), world.simulation.spouseOf(world.third.id()),
                "the third person was refused a first pair and paired with the sixth later in the same"
                        + " window, which is the difference between a refusal and a consumed person");
        assertTrue(world.simulation.spouseOf(world.fourth.id()).isEmpty());
        assertTrue(world.simulation.spouseOf(world.fifth.id()).isEmpty(),
                "the fifth person wanted somebody the first request had already paired");
        assertEquals(4, pairedPeople(world));
        for (Person person : world.simulation.persons().all()) {
            if (person.canonicalSpouse().isPresent()) {
                assertEquals(Optional.of(person.id()),
                        world.simulation.spouseOf(person.canonicalSpouse().orElseThrow()),
                        "nobody holds a link that does not hold them back");
            }
        }
    }

    // --- pre-existing relationships ---------------------------------------------------------------------

    @Test
    void aPreexistingPairIsNeverOverwritten() {
        World world = world();
        world.simulation.establishSpouse(world.first.id(), world.second.id());

        List<PairOutcome> outcomes = world.simulation.establishSpousesBatch(List.of(
                new PairFormation(world.first.id(), world.third.id()),
                new PairFormation(world.third.id(), world.fourth.id())));

        assertEquals(Optional.of(PairRefusal.ALREADY_PAIRED), outcomes.get(0).refusal());
        assertTrue(outcomes.get(1).committed(),
                "the third person is not paired, so they may pair with somebody else");
        assertEquals(Optional.of(world.second.id()), world.simulation.spouseOf(world.first.id()),
                "the first relationship is untouched by a request that wanted to replace it");
    }

    @Test
    void aPairEndedByDeathLeavesTheSurvivorFreeToPairAgainAndKeepsTheFirstRelationship() {
        World world = world();
        // The link is stored on the lower id, so this leaves a survivor who is the *higher* id: the
        // survivor's availability can only come from the derived index, which is the path being
        // tested — and the death clears that entry rather than the survivor's own record.
        world.simulation.establishSpouse(world.first.id(), world.second.id());
        world.simulation.recordLogicalDeath(world.first.id());

        List<PairOutcome> outcomes = world.simulation.establishSpousesBatch(
                List.of(new PairFormation(world.second.id(), world.third.id())));

        assertTrue(outcomes.get(0).committed(),
                "the death ended the pair, so the survivor is structurally unpaired and this commit"
                        + " has nothing to refuse: the transaction's rule is unchanged, and only the"
                        + " world it reads has become truthful");
        assertEquals(Optional.of(world.third.id()), world.simulation.spouseOf(world.second.id()),
                "the second pair occupies the current link from the survivor's side");
        assertEquals(List.of(new EndedPair(world.first.id(), world.second.id(),
                        Optional.of(SimulationTime.ZERO))), world.simulation.endedPairs(),
                "and the first relationship is still there, exactly once: a second pair does not"
                        + " overwrite the pair that ended, which is the whole difference between this"
                        + " and the field overload schema 24 removed");
        assertEquals(Optional.empty(), world.simulation.spouseOf(world.first.id()),
                "while the dead endpoint stays unpaired rather than becoming available through some"
                        + " other door");
    }

    // --- what the transaction deliberately does not enforce --------------------------------------------

    @Test
    void theCommitEnforcesNothingBeyondTheRelationshipItself() {
        World world = world();
        Person parent = world.simulation.createPerson("Parent", AQUILEIA, Optional.empty());
        Person child = world.simulation.createPerson("Child", AQUILEIA, Optional.empty());
        world.simulation.assignParent(child.id(), parent.id());
        Person siblingOne = world.simulation.createPerson("SiblingOne", AQUILEIA, Optional.empty());
        Person siblingTwo = world.simulation.createPerson("SiblingTwo", AQUILEIA, Optional.empty());
        world.simulation.assignParent(siblingOne.id(), parent.id());
        world.simulation.assignParent(siblingTwo.id(), parent.id());

        List<PairOutcome> outcomes = world.simulation.establishSpousesBatch(List.of(
                // across settlements
                new PairFormation(world.first.id(), world.farFirst.id()),
                // neither has a recorded biological classification
                new PairFormation(world.second.id(), world.farSecond.id()),
                // the same recorded classification
                new PairFormation(world.third.id(), world.fourth.id()),
                // neither has a date of birth, so neither has any age at all
                new PairFormation(world.fifth.id(), world.sixth.id()),
                // a parent and their child
                new PairFormation(parent.id(), child.id()),
                // two people sharing a recorded parent
                new PairFormation(siblingOne.id(), siblingTwo.id())));

        assertEquals(6, outcomes.size());
        assertTrue(outcomes.stream().allMatch(PairOutcome::committed),
                "the canonical transaction states the relationship it is given: age, biology,"
                        + " settlement, household and kinship are a policy's questions, not this"
                        + " commit's, and every one of these is a pair the world can hold");
        assertEquals(12, pairedPeople(world));
        assertTrue(world.simulation.households().all().isEmpty(),
                "a pair is not a household and this commit creates none");
    }

    @Test
    void aPairAcrossHouseholdsIsUnremarkable() {
        World world = world();
        Household one = world.simulation.createHousehold(AQUILEIA);
        Household two = world.simulation.createHousehold(AQUILEIA);
        world.simulation.addHouseholdMember(one.id(), world.first.id());
        world.simulation.addHouseholdMember(two.id(), world.second.id());

        assertTrue(world.simulation.establishSpousesBatch(
                List.of(new PairFormation(world.first.id(), world.second.id()))).get(0).committed());

        assertEquals(Optional.of(world.second.id()), world.simulation.spouseOf(world.first.id()));
        assertEquals(one.id(),
                world.simulation.households().householdOf(world.first.id()).orElseThrow().id(),
                "nobody was moved");
        assertEquals(two.id(),
                world.simulation.households().householdOf(world.second.id()).orElseThrow().id(),
                "and no household was created, merged or emptied");
    }

    // --- defects are not refusals ---------------------------------------------------------------------

    @Test
    void aRequestNamingNobodyThrowsAndCommitsNoneOfTheBatch() {
        World world = world();

        assertThrows(IllegalArgumentException.class, () -> world.simulation.establishSpousesBatch(List.of(
                new PairFormation(world.first.id(), world.second.id()),
                new PairFormation(world.third.id(), PersonId.of(9_999L)))));

        assertTrue(world.simulation.spouseOf(world.first.id()).isEmpty(),
                "a defect in the caller is not a conflict in the window: the whole call is refused,"
                        + " including the pair it had already accepted");
        assertTrue(world.simulation.spouseOf(world.third.id()).isEmpty());
    }

    @Test
    void aPersonCannotBeTheirOwnSpouse() {
        World world = world();

        assertThrows(IllegalArgumentException.class, () -> world.simulation.establishSpousesBatch(
                List.of(new PairFormation(world.first.id(), world.first.id()))));
        assertThrows(IllegalArgumentException.class,
                () -> world.simulation.establishSpouse(world.first.id(), world.first.id()),
                "and the single entry shape still throws exactly as it did");
        assertEquals(0, pairedPeople(world));
    }

    @Test
    void theSingleOperationStillRefusesASecondSpouseAndAnUnknownPerson() {
        World world = world();
        world.simulation.establishSpouse(world.first.id(), world.second.id());

        IllegalArgumentException message = assertThrows(IllegalArgumentException.class,
                () -> world.simulation.establishSpouse(world.first.id(), world.third.id()));
        assertTrue(message.getMessage().contains("cannot be assigned a second spouse"),
                message.getMessage());
        assertTrue(message.getMessage().contains(Long.toString(world.first.id().value())),
                message.getMessage());
        assertThrows(IllegalArgumentException.class,
                () -> world.simulation.establishSpouse(world.first.id(), PersonId.of(9_999L)));
        assertEquals(2, pairedPeople(world));
    }

    // --- preservation ----------------------------------------------------------------------------------

    @Test
    void everyUnrelatedFieldSurvivesTheCommit() {
        World world = world();
        Person married = world.simulation.createPerson(Optional.of("Tullia"), AQUILEIA,
                Optional.of(BiologicalSex.FEMALE));
        Person partner = world.simulation.createPerson("Vero", AQUILEIA,
                Optional.of(BiologicalSex.MALE));
        world.simulation.materializePerson(married.id());
        Person before = world.simulation.persons().find(married.id()).orElseThrow();

        world.simulation.establishSpousesBatch(List.of(new PairFormation(married.id(), partner.id())));

        Person after = world.simulation.persons().find(married.id()).orElseThrow();
        assertEquals(before.name(), after.name());
        assertEquals(before.settlementId(), after.settlementId());
        assertEquals(before.biologicalSex(), after.biologicalSex());
        assertEquals(before.birthAt(), after.birthAt());
        assertEquals(before.parents(), after.parents());
        assertEquals(before.alive(), after.alive());
        assertEquals(before.occupation(), after.occupation());
        assertEquals(before.location(), after.location());
        assertEquals(before.projectionEpoch(), after.projectionEpoch(),
                "a relationship does not touch the projection generation");
        assertEquals(before.projectionActive(), after.projectionActive(),
                "and does not discard an entity that may already be standing");
        assertEquals(1L, after.projectionEpoch(), "the fixture did materialize this person");
    }

    // --- side effects -----------------------------------------------------------------------------------

    @Test
    void aPairingWindowWritesNoHistoryNoPopulationAndNoHousehold() {
        World world = world();
        long aquileia = world.population(AQUILEIA);
        int facts = world.historySize();
        long identities = world.simulation.persons().size();

        world.simulation.establishSpousesBatch(List.of(
                new PairFormation(world.first.id(), world.second.id()),
                new PairFormation(world.third.id(), world.fourth.id())));

        assertEquals(facts, world.historySize(),
                "no PairFormed and no SpouseLinked: a relationship is state, and whether it is ever a"
                        + " fact is a decision B1.4 owns rather than this commit's");
        assertEquals(aquileia, world.population(AQUILEIA),
                "a pair changes no population: pairing and birth are different rules");
        assertEquals(identities, world.simulation.persons().size());
        assertTrue(world.simulation.households().all().isEmpty());
    }

    // --- persistence ------------------------------------------------------------------------------------

    @Test
    void aSavedWorldReloadsWithTheSamePairsAndTheSameRefusals() {
        World world = world();
        world.simulation.establishSpousesBatch(List.of(
                new PairFormation(world.first.id(), world.second.id()),
                new PairFormation(world.third.id(), world.fourth.id())));
        int facts = world.historySize();

        WorldSimulation reloaded = reload(world.simulation);

        assertEquals(world.simulation.persons().all(), reloaded.persons().all(),
                "the document carries the same records, link and all");
        assertEquals(Optional.of(world.second.id()), reloaded.spouseOf(world.first.id()));
        assertEquals(Optional.of(world.first.id()), reloaded.spouseOf(world.second.id()),
                "the derived reverse lookup is rebuilt from the one persisted field");
        assertTrue(reloaded.persons().find(world.second.id()).orElseThrow().canonicalSpouse().isEmpty(),
                "and the higher endpoint still stores nothing after a round trip");
        assertEquals(facts, reloaded.history().size());
        assertEquals(Optional.of(PairRefusal.ALREADY_PAIRED),
                reloaded.establishSpousesBatch(
                        List.of(new PairFormation(world.first.id(), world.fifth.id()))).get(0).refusal(),
                "after a restart the pair is as binding as it was before one");
    }

    // --- fixtures --------------------------------------------------------------------------------------

    private static long nextIdentity(World world) {
        return world.simulation.createPerson("Probe", AQUILEIA, Optional.empty()).id().value();
    }

    private static int pairedPeople(World world) {
        int paired = 0;
        for (Person person : world.simulation.persons().all()) {
            if (world.simulation.spouseOf(person.id()).isPresent()) {
                paired++;
            }
        }
        return paired;
    }

    private static WorldSimulation reload(WorldSimulation simulation) {
        // The production source of a document rather than a hand-built one: the snapshot a live world
        // captures, so the current pairs and the ended ones both travel through the round trip.
        SimulationData saved = simulation.captureSnapshot().document();
        SimulationData migrated = SimulationDataMigrations.migrate(saved);
        SimulationContext context = new SimulationContext(SimulationTime.of(migrated.tick()),
                UNREADABLE_WORLD, Settlements.restore(migrated.settlements()),
                WorldHistory.restore(migrated.history()), new SimulationRandom(migrated.seed()),
                Persons.restore(migrated.people()), Buildings.restore(migrated.buildings()),
                Households.restore(migrated.households()),
                EndedPairs.restore(migrated.endedPairs()));
        return new WorldSimulation(context, List.of());
    }

    private static World world() {
        SimulationContext context = new SimulationContext(SimulationTime.ZERO, UNREADABLE_WORLD,
                Settlements.empty(), WorldHistory.empty(),
                new SimulationRandom(SimulationData.DEFAULT_SEED), Persons.empty(), Buildings.empty(),
                Households.empty());
        WorldSimulation simulation = new WorldSimulation(context, List.of());
        simulation.foundSettlement("Aquileia", WorldPosition.overworld(64, -32));
        simulation.foundSettlement("FarAnchor", WorldPosition.overworld(-512, 512));
        // Six unpaired people in one settlement and two in another: enough for a window holding
        // independent pairs, a shared endpoint and a chain. Nothing about them is stated — no date of
        // birth, no biological classification, no household, no occupation — which is exactly what a
        // fixture for this transaction should be.
        List<Person> people = new ArrayList<>();
        for (int index = 0; index < 6; index++) {
            people.add(simulation.createPerson("Aquileia" + index, AQUILEIA, Optional.empty()));
        }
        Person farFirst = simulation.createPerson("FarFirst", FAR_ANCHOR, Optional.empty());
        Person farSecond = simulation.createPerson("FarSecond", FAR_ANCHOR, Optional.empty());
        Person probe = simulation.createPerson("Probe", AQUILEIA, Optional.empty());
        return new World(simulation, people.get(0), people.get(1), people.get(2), people.get(3),
                people.get(4), people.get(5), farFirst, farSecond, probe);
    }

    private static final WorldView UNREADABLE_WORLD = new WorldView() {

        @Override
        public long worldGameTime() {
            throw new AssertionError("the simulation must not read the game clock");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("the simulation must not inspect or load chunks");
        }
    };

    /**
     * The world, the eight people a test needs to name, and one person already created past them.
     *
     * <p>The probe exists because an identity counter has no public reading: creating one person and
     * checking what id they got is the only way to see whether anything else consumed an id in
     * between, and it is a real allocation rather than a peek at an internal field.
     */
    private record World(WorldSimulation simulation, Person first, Person second, Person third,
            Person fourth, Person fifth, Person sixth, Person farFirst, Person farSecond, Person probe) {

        long population(SettlementId settlementId) {
            return simulation.settlements().find(settlementId).orElseThrow().population();
        }

        int historySize() {
            return simulation.history().size();
        }
    }
}
