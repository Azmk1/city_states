package com.citystates.simulation.demography;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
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
import com.citystates.simulation.history.HistoricalFact;
import com.citystates.simulation.history.PersonBorn;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.person.BiologicalSex;
import com.citystates.simulation.person.EndedPairs;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.person.Persons;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * A window of births committed as one batch.
 *
 * <p>The decision under test is {@code docs/adr/0042-batched-canonical-birth.md}. The load-bearing
 * claim is not that the batch is fast — the harness owns that — but that <b>it is the same birth</b>:
 * a window and the same births one at a time must leave the world in the same state, down to the ids,
 * the membership order and the order the facts were appended. Everything else here is a corollary of
 * that, so the class is written as a list of <b>equivalences and refusals</b>.
 */
class BatchedBirthCommitTest {

    private static final SettlementId AQUILEIA = SettlementId.of(1L);
    private static final SettlementId FAR_ANCHOR = SettlementId.of(2L);

    // --- the empty and the trivial case -------------------------------------------------------

    @Test
    void anEmptyBatchTouchesNothing() {
        World world = world();

        assertEquals(List.of(), world.simulation().commitBirthBatch(List.of()));

        assertEquals(world.founders(), world.simulation().persons().all().size());
        assertEquals(0L, births(world.simulation()));
        assertEquals(4L, world.populationOf(AQUILEIA), "and the count did not move either");
    }

    @Test
    void aBatchOfOneIsTheCanonicalBirth() {
        World world = world();

        Person born = assertInstanceOf(DemographicOutcome.Committed.class,
                world.simulation().commitBirthBatch(
                        List.of(world.birth("Giulia", Optional.of(BiologicalSex.FEMALE)))).get(0)).person();

        assertEquals(Optional.of("Giulia"), born.name());
        assertEquals(Optional.of(BiologicalSex.FEMALE), born.biologicalSex());
        assertEquals(AQUILEIA, born.settlementId());
        assertEquals(Optional.of(SimulationTime.ZERO), born.birthAt());
        assertEquals(List.of(world.first().id(), world.second().id()), born.parents());
    }

    // --- the primary law: a batch is the same births, in the same order ------------------------

    @Test
    void aBatchLeavesTheWorldIdenticalToTheSameBirthsCommittedOneAtATime() {
        World batched = world();
        World sequential = world();
        List<DemographicTransition.Birth> proposals = List.of(
                batched.birth("Amina", Optional.of(BiologicalSex.FEMALE)),
                batched.birth("Berta", Optional.of(BiologicalSex.FEMALE)),
                batched.birth("Cyril", Optional.empty()),
                batched.birth("Daria", Optional.empty()));

        batched.simulation().commitBirthBatch(proposals);
        for (DemographicTransition.Birth proposal : proposals) {
            sequential.simulation().birthPerson(proposal.name(), proposal.biologicalSex(),
                    proposal.firstParentId(), proposal.secondParentId(), proposal.householdId());
        }

        assertEquals(sequential.simulation().persons().all(), batched.simulation().persons().all(),
                "the identities, their ids and their order are the same, which is the whole claim:"
                        + " batching changes when the world is rebuilt, never what it contains");
        assertEquals(sequential.simulation().households().all(), batched.simulation().households().all());
        assertEquals(sequential.simulation().settlements().all(), batched.simulation().settlements().all());
        assertEquals(sequential.simulation().history().all(), batched.simulation().history().all(),
                "and the facts are in the same order, because the order they were proposed in is the"
                        + " order they happened in");
    }

    @Test
    void aBatchOfTenCommitsEveryChildWithItsOwnIdentityAndFact() {
        World world = world();
        List<DemographicTransition.Birth> proposals = new ArrayList<>();
        for (int index = 1; index <= 10; index++) {
            proposals.add(world.birth("Child " + index, Optional.empty()));
        }

        List<DemographicOutcome> outcomes = world.simulation().commitBirthBatch(proposals);

        assertEquals(10, outcomes.size());
        assertTrue(outcomes.stream().allMatch(DemographicOutcome.Committed.class::isInstance));
        assertEquals(world.founders() + 10, world.simulation().persons().all().size());
        assertEquals(10L, births(world.simulation()));
        assertEquals(14L, world.populationOf(AQUILEIA),
                "every founder except the one who is dead, plus every child");
    }

    // --- one outcome per input, in input order ------------------------------------------------

    @Test
    void aMixedWindowReturnsOneOutcomePerInputInInputOrder() {
        World world = world();
        List<DemographicTransition.Birth> proposals = List.of(
                world.birth("Amina", Optional.empty()),
                world.birth("", Optional.empty()),
                world.birth("Cyril", Optional.empty()),
                world.birth("Twin", world.second().id(), world.second().id()),
                world.birth("Daria", Optional.empty()));

        List<DemographicOutcome> outcomes = world.simulation().commitBirthBatch(proposals);

        assertEquals(5, outcomes.size(), "one outcome per proposal, no more and no fewer");
        assertInstanceOf(DemographicOutcome.Committed.class, outcomes.get(0));
        assertInstanceOf(DemographicOutcome.Refused.class, outcomes.get(1), "a blank name is refused");
        assertInstanceOf(DemographicOutcome.Committed.class, outcomes.get(2));
        assertInstanceOf(DemographicOutcome.Refused.class, outcomes.get(3), "the same parent twice");
        assertInstanceOf(DemographicOutcome.Committed.class, outcomes.get(4));
        assertEquals(List.of("Amina", "Cyril", "Daria"),
                world.simulation().persons().all().stream().map(Person::name)
                        .filter(Optional::isPresent).map(Optional::orElseThrow)
                        .filter(name -> !name.equals("Lucia") && !name.equals("Marco")
                                && !name.equals("Silent") && !name.equals("Tullia")
                                && !name.equals("Vero") && !name.equals("Nadia")
                                && !name.equals("Oren"))
                        .toList(),
                "and the committed children keep their proposal order");
    }

    @Test
    void aRefusedProposalConsumesNoIdentityAndLeavesNoGap() {
        World world = world();
        long highestBefore = world.simulation().persons().all().stream()
                .mapToLong(person -> person.id().value()).max().orElse(0L);

        List<DemographicOutcome> outcomes = world.simulation().commitBirthBatch(List.of(
                world.birth("Amina", Optional.empty()),
                world.birth("  ", Optional.empty()),
                world.birth("Cyril", Optional.empty())));

        assertEquals(3, outcomes.size());
        assertEquals(highestBefore + 1L, ((DemographicOutcome.Committed) outcomes.get(0)).person()
                .id().value());
        assertEquals(highestBefore + 2L, ((DemographicOutcome.Committed) outcomes.get(2)).person()
                .id().value(),
                "the refused proposal in the middle consumed no identity, so the accepted ids are"
                        + " contiguous with no hole where it was");
        assertEquals(world.founders() + 2, world.simulation().persons().all().size());
    }

    @Test
    void anInvalidParentOrHouseholdIsRefusedAndCommitsNothingOfItsOwn() {
        World world = world();

        List<DemographicOutcome> outcomes = world.simulation().commitBirthBatch(List.of(
                world.birth("Ghost", world.first().id(), PersonId.of(9_999L)),
                world.birth("Nowhere", world.first().id(), world.second().id(), HouseholdId.of(9_999L)),
                world.birth("Dead", world.first().id(), world.dead().id())));

        assertInstanceOf(DemographicOutcome.Refused.class, outcomes.get(0));
        assertInstanceOf(DemographicOutcome.Refused.class, outcomes.get(1));
        assertInstanceOf(DemographicOutcome.Refused.class, outcomes.get(2));
        assertEquals(world.founders(), world.simulation().persons().all().size(), "nothing was created");
        assertEquals(0L, births(world.simulation()));
        assertEquals(4L, world.populationOf(AQUILEIA));
    }

    // --- grouping: households and settlements ------------------------------------------------

    @Test
    void severalBirthsJoinTheSameHouseholdInProposalOrder() {
        World world = world();

        List<DemographicOutcome> outcomes = world.simulation().commitBirthBatch(List.of(
                world.birth("Amina", Optional.empty(), world.household().id()),
                world.birth("Berta", Optional.empty(), world.secondHousehold().id()),
                world.birth("Cyril", Optional.empty(), world.household().id())));

        assertEquals(3, outcomes.size());
        List<PersonId> intoFirst = world.simulation().households().find(world.household().id())
                .orElseThrow().members();
        assertEquals(List.of(world.first().id(), world.second().id(),
                ((DemographicOutcome.Committed) outcomes.get(0)).person().id(),
                ((DemographicOutcome.Committed) outcomes.get(2)).person().id()), intoFirst,
                "a batch into one household keeps the membership order a sequence of single births"
                        + " would have produced, and one snapshot rebuild serves both children");
        assertEquals(3, world.simulation().households().find(world.secondHousehold().id()).orElseThrow()
                .members().size());
    }

    @Test
    void birthsAcrossHouseholdsAndSettlementsLeaveEveryCountEqualToItsLivingPeople() {
        World world = world();

        world.simulation().commitBirthBatch(List.of(
                world.birth("Amina", Optional.empty()),
                world.birth("Berta", Optional.empty()),
                world.farBirth("Cyril", Optional.empty()),
                world.farBirth("Daria", Optional.empty())));

        assertEquals(6L, world.populationOf(AQUILEIA), "four founders living, plus two children");
        assertEquals(4L, world.populationOf(FAR_ANCHOR),
                "one delta per affected settlement, not one per child");
        assertEquals(world.simulation().livingPopulationOf(AQUILEIA), world.populationOf(AQUILEIA),
                "and every affected settlement's count is its authoritative living-person count");
        assertEquals(world.simulation().livingPopulationOf(FAR_ANCHOR), world.populationOf(FAR_ANCHOR));
    }

    // --- history: one fact per child, in committed order ---------------------------------------

    @Test
    void everyCommittedChildEarnsExactlyOneFactInProposalOrder() {
        World world = world();
        List<DemographicTransition.Birth> proposals = List.of(
                world.birth("Amina", Optional.empty()),
                world.birth("", Optional.empty()),
                world.birth("Cyril", Optional.empty()));

        world.simulation().commitBirthBatch(proposals);

        List<HistoricalFact> recorded = world.simulation().history().all().stream()
                .filter(PersonBorn.class::isInstance).toList();
        assertEquals(2, recorded.size(), "one fact per committed child and none for the refused one");
        assertEquals(List.of(Optional.of("Amina"), Optional.of("Cyril")),
                recorded.stream().map(fact -> ((PersonBorn) fact).newborn().name()).toList(),
                "a window is never collapsed into one aggregate fact: a hundred births are a hundred"
                        + " individually meaningful events");
    }

    // --- the facts a birth carries ------------------------------------------------------------

    @Test
    void duplicateUnknownNamesAndStatedSexesAreAllCarriedThrough() {
        World world = world();

        world.simulation().commitBirthBatch(List.of(
                world.birth("Aulus", Optional.of(BiologicalSex.MALE)),
                world.birth("Aulus", Optional.of(BiologicalSex.MALE)),
                world.birth("Aulus", Optional.empty()),
                world.birth(null, Optional.of(BiologicalSex.INTERSEX))));

        List<Person> born = world.simulation().persons().all().subList(world.founders(),
                world.founders() + 4);
        assertEquals(List.of(Optional.of("Aulus"), Optional.of("Aulus"), Optional.of("Aulus"),
                Optional.empty()), born.stream().map(Person::name).toList(),
                "a name is not a key, so a batch may repeat one without the model objecting");
        assertEquals(List.of(Optional.of(BiologicalSex.MALE), Optional.of(BiologicalSex.MALE),
                Optional.empty(), Optional.of(BiologicalSex.INTERSEX)),
                born.stream().map(Person::biologicalSex).toList(),
                "and a stated classification, or a stated unknown, is recorded as given and never"
                        + " derived from the parents");
    }

    @Test
    void theBatchStillJudgesNobodyByTheirBiology() {
        World world = world();
        world.simulation().createPerson("Rhea", AQUILEIA, Optional.of(BiologicalSex.MALE));
        Person male = world.simulation().persons().all().stream()
                .filter(person -> person.name().equals(Optional.of("Rhea"))).findFirst().orElseThrow();

        List<DemographicOutcome> outcomes = world.simulation().commitBirthBatch(List.of(
                new DemographicTransition.Birth(Optional.of("FromTwoMen"),
                        Optional.of(BiologicalSex.FEMALE), world.first().id(), male.id(),
                        world.household().id())));

        assertInstanceOf(DemographicOutcome.Committed.class, outcomes.get(0),
                "two recorded male parents and a female newborn commit, because whether a pair could"
                        + " conceive is fertility's predicate and not an invariant of this transaction");
    }

    // --- publication ---------------------------------------------------------------------------

    @Test
    void aStructuralFailureInOneProposalLeavesTheWholeWindowUnpublished() {
        World world = world();
        List<Person> before = world.simulation().persons().all();
        List<HistoricalFact> historyBefore = world.simulation().history().all();
        long populationBefore = world.populationOf(AQUILEIA);
        Household householdBefore = world.simulation().households().find(world.household().id())
                .orElseThrow();

        // A null element is a broken caller rather than an impossible birth, so it is not caught as a
        // refusal. It must not take the window with it either: staging happens before publication, so
        // the two legitimate births ahead of it must not be canonical either.
        assertThrows(NullPointerException.class, () -> world.simulation().commitBirthBatch(
                java.util.Arrays.asList(world.birth("Amina", Optional.empty()),
                        (DemographicTransition.Birth) null,
                        world.birth("Cyril", Optional.empty()))));

        assertEquals(before, world.simulation().persons().all(), "no person");
        assertEquals(historyBefore, world.simulation().history().all(), "no fact");
        assertEquals(populationBefore, world.populationOf(AQUILEIA), "no count");
        assertEquals(householdBefore, world.simulation().households().find(world.household().id())
                .orElseThrow(), "and no membership: a half-applied window is not a state the world"
                        + " can describe");
    }

    @Test
    void aCommittedWindowSurvivesASaveAndARestart() {
        World world = world();
        world.simulation().commitBirthBatch(List.of(
                world.birth("Amina", Optional.of(BiologicalSex.FEMALE)),
                world.birth("", Optional.empty()),
                world.birth("Cyril", Optional.empty())));
        SimulationData document = world.simulation().captureSnapshot().document();

        WorldSimulation restored = reload(world.simulation());

        assertEquals(document.people(), restored.persons().all());
        assertEquals(document.history(), restored.history().all());
        assertEquals(document.households(), restored.households().all());
        assertEquals(document.settlements(), restored.settlements().all());
        assertEquals(world.simulation().livingPopulationOf(AQUILEIA),
                restored.settlements().find(AQUILEIA).orElseThrow().population(),
                "and the count a batch moved comes back equal to the identities it describes, so a"
                        + " correct world needs no demographic reconciliation after a restart");
    }

    // --- the A3 mixed-window ordering contract, which this slice must not disturb ---------------

    @Test
    void aDeathProposedBeforeABirthRefusesThatBirth() {
        World world = world();

        List<DemographicOutcome> outcomes = world.simulation().commitDemographicTransitions(List.of(
                new DemographicTransition.Death(world.first().id()),
                world.birth("Giulia", Optional.empty())));

        assertInstanceOf(DemographicOutcome.Committed.class, outcomes.get(0));
        assertInstanceOf(DemographicOutcome.Refused.class, outcomes.get(1),
                "proposal order is the only ordering there is, and batching the births must not let a"
                        + " birth skip past the death that preceded it");
    }

    @Test
    void aBirthProposedBeforeADeathIsUnaffectedByIt() {
        World world = world();

        List<DemographicOutcome> outcomes = world.simulation().commitDemographicTransitions(List.of(
                world.birth("Giulia", Optional.empty()),
                new DemographicTransition.Death(world.first().id())));

        assertInstanceOf(DemographicOutcome.Committed.class, outcomes.get(0),
                "the parents were living when this birth was proposed, and the contract has always"
                        + " been that they stay living for it");
        assertInstanceOf(DemographicOutcome.Committed.class, outcomes.get(1));
    }

    @Test
    void aDeathBetweenTwoBatchesDecidesTheSecondOneAndNotTheFirst() {
        World world = world();

        List<DemographicOutcome> outcomes = world.simulation().commitDemographicTransitions(List.of(
                world.birth("Amina", Optional.empty()),
                world.birth("Berta", Optional.empty()),
                new DemographicTransition.Death(world.first().id()),
                world.birth("Cyril", Optional.empty()),
                world.birth("Daria", Optional.empty())));

        assertInstanceOf(DemographicOutcome.Committed.class, outcomes.get(0));
        assertInstanceOf(DemographicOutcome.Committed.class, outcomes.get(1),
                "the run before the death is judged against the state before the run");
        assertInstanceOf(DemographicOutcome.Committed.class, outcomes.get(2));
        assertInstanceOf(DemographicOutcome.Refused.class, outcomes.get(3),
                "and the run after the death is judged against the state the death left behind, which"
                        + " is what one-at-a-time commits would have done");
        assertInstanceOf(DemographicOutcome.Refused.class, outcomes.get(4));
        assertEquals(2L, births(world.simulation()));
    }

    @Test
    void aRunOfBirthsNeverObservesTheChildrenEarlierInTheSameRun() {
        World world = world();
        // Two births into one household: the second must not have to know the first's id, and the
        // household must not reject it for already holding a member. This is the pre-batch-state
        // contract stated as a test rather than as a comment.
        world.simulation().commitBirthBatch(List.of(
                world.birth("Amina", Optional.empty()),
                world.birth("Berta", Optional.empty())));

        assertEquals(4, world.simulation().households().find(world.household().id()).orElseThrow()
                .members().size());
        assertEquals(2L, births(world.simulation()));
    }

    // --- determinism ---------------------------------------------------------------------------

    @Test
    void aWindowCommittedTwiceFromTheSameStateIsIdentical() {
        World first = world();
        World second = world();
        List<DemographicTransition.Birth> proposals = List.of(
                first.birth("Amina", Optional.empty()),
                first.birth("", Optional.empty()),
                first.birth("Cyril", Optional.empty()));

        first.simulation().commitBirthBatch(proposals);
        second.simulation().commitBirthBatch(proposals);

        assertEquals(first.simulation().persons().all(), second.simulation().persons().all());
        assertEquals(first.simulation().history().all(), second.simulation().history().all());
        assertEquals(first.simulation().households().all(), second.simulation().households().all());
    }

    @Test
    void aSingleBirthStillThrowsOnRefusalExactlyAsItDid() {
        World world = world();

        assertThrows(IllegalArgumentException.class, () -> world.simulation().birthPerson(
                Optional.of("  "), Optional.empty(), world.first().id(), world.second().id(),
                world.household().id()));
        assertThrows(IllegalArgumentException.class, () -> world.simulation().birthPerson(
                Optional.of("Amina"), Optional.empty(), world.first().id(), world.first().id(),
                world.household().id()));
        assertEquals(world.founders(), world.simulation().persons().all().size(),
                "a refused single birth still consumes no identity");
        assertFalse(world.simulation().history().all().stream()
                .anyMatch(fact -> fact instanceof PersonBorn));
    }

    // --- fixture -------------------------------------------------------------------------------

    private static long births(WorldSimulation simulation) {
        return simulation.history().all().stream().filter(PersonBorn.class::isInstance).count();
    }

    /**
     * Two settlements, a household of two living parents in each, a second Aquileian household for
     * the grouping tests, and one person already dead.
     *
     * <p>The proposal builders live on the record rather than in static helpers so that a test cannot
     * silently name the previous test's parents — and each settlement has its own pair because a
     * household may only hold people who belong to its own settlement, which the model already
     * enforces and which a fixture that ignored would be quietly papering over.
     */
    private record World(WorldSimulation simulation, Person first, Person second, Person dead,
            Household household, Person farFirst, Person farSecond, Household farHousehold,
            Household secondHousehold, int founders) {

        long populationOf(SettlementId settlementId) {
            return simulation.settlements().find(settlementId).orElseThrow().population();
        }
        DemographicTransition.Birth birth(String name, Optional<BiologicalSex> sex) {
            return new DemographicTransition.Birth(Optional.ofNullable(name), sex,
                    first.id(), second.id(), household.id());
        }

        DemographicTransition.Birth birth(String name, Optional<BiologicalSex> sex,
                HouseholdId householdId) {
            return new DemographicTransition.Birth(Optional.ofNullable(name), sex,
                    first.id(), second.id(), householdId);
        }

        DemographicTransition.Birth farBirth(String name, Optional<BiologicalSex> sex) {
            return new DemographicTransition.Birth(Optional.ofNullable(name), sex,
                    farFirst.id(), farSecond.id(), farHousehold.id());
        }

        DemographicTransition.Birth birth(String name, PersonId firstParent, PersonId secondParent) {
            return new DemographicTransition.Birth(Optional.of(name), Optional.empty(),
                    firstParent, secondParent, household.id());
        }            DemographicTransition.Birth birth(String name, PersonId firstParent, PersonId secondParent,
                HouseholdId householdId) {
            return new DemographicTransition.Birth(Optional.of(name), Optional.empty(),
                    firstParent, secondParent, householdId);
        }
    }

    private static World world() {
        SimulationContext context = new SimulationContext(SimulationTime.ZERO, UNREADABLE_WORLD,
                Settlements.empty(), WorldHistory.empty(),
                new SimulationRandom(SimulationData.DEFAULT_SEED), Persons.empty(), Buildings.empty(),
                Households.empty());
        WorldSimulation simulation = new WorldSimulation(context, List.of());
        simulation.foundSettlement("Aquileia", WorldPosition.overworld(64, -32));
        simulation.foundSettlement("FarAnchor", WorldPosition.overworld(-512, 512));
        Person first = simulation.createPerson("Lucia", AQUILEIA, Optional.empty());
        Person second = simulation.createPerson("Marco", AQUILEIA, Optional.empty());
        Household household = simulation.createHousehold(AQUILEIA);
        simulation.addHouseholdMember(household.id(), first.id());
        simulation.addHouseholdMember(household.id(), second.id());
        Person dead = simulation.createPerson("Silent", AQUILEIA, Optional.empty());
        simulation.recordLogicalDeath(dead.id());
        Person third = simulation.createPerson("Tullia", AQUILEIA, Optional.empty());
        Person fourth = simulation.createPerson("Vero", AQUILEIA, Optional.empty());
        Household secondHousehold = simulation.createHousehold(AQUILEIA);
        simulation.addHouseholdMember(secondHousehold.id(), third.id());
        simulation.addHouseholdMember(secondHousehold.id(), fourth.id());
        Person farFirst = simulation.createPerson("Nadia", FAR_ANCHOR, Optional.empty());
        Person farSecond = simulation.createPerson("Oren", FAR_ANCHOR, Optional.empty());
        Household farHousehold = simulation.createHousehold(FAR_ANCHOR);
        simulation.addHouseholdMember(farHousehold.id(), farFirst.id());
        simulation.addHouseholdMember(farHousehold.id(), farSecond.id());
        return new World(simulation, first, second, dead, household, farFirst, farSecond,
                farHousehold, secondHousehold, simulation.persons().all().size());
    }

    private static WorldSimulation reload(WorldSimulation simulation) {
        // The production source of a document rather than a hand-built one: this is the snapshot a
        // live world captures, so a collection added to the model reaches this mirror for free and the
        // list of arguments here can never fall one behind the schema again.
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
}
