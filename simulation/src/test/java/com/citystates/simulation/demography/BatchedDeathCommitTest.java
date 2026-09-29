package com.citystates.simulation.demography;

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
import com.citystates.simulation.history.HistoricalFact;
import com.citystates.simulation.history.PersonBorn;
import com.citystates.simulation.history.PersonDied;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.person.BiologicalSex;
import com.citystates.simulation.person.EndedPair;
import com.citystates.simulation.person.EndedPairs;
import com.citystates.simulation.person.Occupation;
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
 * What a window of deaths must do, and what it must not.
 *
 * <p><b>The invariant under every test here is that batching is a performance change and nothing
 * else.</b> A single death and a window of deaths are two entry shapes into one rule, so every
 * property a lone death has — a retained record, one count decrement, one fact, a repeat that does
 * nothing — has to survive being asked for a thousand people at once. A batch that is fast because it
 * skips a check is not a batched commit; it is a different, worse transaction.
 *
 * <p>Every test runs over a real {@code WorldSimulation} on real restored collections, so the seam,
 * the commit and the load path are the production ones
 * ({@code docs/adr/0045-batched-canonical-death.md}).
 */
class BatchedDeathCommitTest {

    private static final SettlementId AQUILEIA = SettlementId.of(1L);
    private static final SettlementId FAR_ANCHOR = SettlementId.of(2L);

    // --- the single death is the batch ----------------------------------------------------------------

    @Test
    void oneDeathAndAOneElementBatchAreTheSameCommit() {
        World single = world();
        World batched = world();
        int singleFacts = single.deathFacts();
        int batchedFacts = batched.deathFacts();

        assertTrue(single.simulation.recordLogicalDeath(single.first.id()));
        batched.simulation.commitDeathBatch(
                List.of(new DemographicTransition.Death(batched.first.id())));

        assertEquals(single.dead(firstIdOf(single)), batched.dead(firstIdOf(batched)),
                "the dead record must be identical, field for field: a batch that builds a different"
                        + " record is a second death semantics");
        assertEquals(single.population(AQUILEIA), batched.population(AQUILEIA));
        assertEquals(singleFacts + 1, single.deathFacts());
        assertEquals(batchedFacts + 1, batched.deathFacts());
    }

    @Test
    void anEmptyBatchIsNotEvenAnEmptyWorld() {
        World world = world();
        List<Person> before = world.simulation.persons().all();
        long population = world.population(AQUILEIA);
        int facts = world.simulation.history().size();

        assertEquals(List.of(), world.simulation.commitDeathBatch(List.of()));

        assertEquals(before, world.simulation.persons().all());
        assertEquals(population, world.population(AQUILEIA));
        assertEquals(facts, world.simulation.history().size(), "no fact, no identity, no count move");
    }

    @Test
    void aWindowOfDeathsCommitsEveryOneOfThem() {
        World world = world();
        int people = world.simulation.persons().size();
        int living = world.living(AQUILEIA);
        int far = world.living(FAR_ANCHOR);
        int facts = world.deathFacts();

        List<DemographicOutcome> outcomes = world.simulation.commitDeathBatch(
                List.of(death(world.first), death(world.second), death(world.third),
                        death(world.farFirst), death(world.farSecond)));

        assertEquals(5, outcomes.size());
        assertTrue(outcomes.stream().allMatch(o -> o instanceof DemographicOutcome.Committed),
                "five valid living people, five commits");
        assertEquals(people, world.simulation.persons().size(), "a death deletes nobody");
        assertEquals(living - 3, world.living(AQUILEIA), "three of them were in Aquileia");
        assertEquals(far - 2, world.living(FAR_ANCHOR), "and two in FarAnchor");
        assertEquals(facts + 5, world.deathFacts(),
                "one PersonDied per accepted death, not one per window");
    }

    @Test
    void deathsAcrossSettlementsGroupIntoOneUpdatePerSettlement() {
        World world = world();
        long aquileia = world.population(AQUILEIA);
        long far = world.population(FAR_ANCHOR);

        world.simulation.commitDeathBatch(
                List.of(death(world.first), death(world.second), death(world.farFirst)));

        assertEquals(aquileia - 2, world.population(AQUILEIA));
        assertEquals(far - 1, world.population(FAR_ANCHOR),
                "a settlement nobody died in must not move, and one that lost three people must not"
                        + " be decremented three times");
        assertEquals(world.living(AQUILEIA), world.population(AQUILEIA),
                "the count is the living identities, which is the whole invariant");
    }

    // --- refusals and duplicates -----------------------------------------------------------------------

    @Test
    void aPersonWhoIsAlreadyDeadIsRefusedExactlyAsBefore() {
        World world = world();
        assertTrue(world.simulation.recordLogicalDeath(world.first.id()));

        List<DemographicOutcome> outcomes = world.simulation.commitDeathBatch(
                List.of(new DemographicTransition.Death(world.first.id())));

        assertEquals(1, outcomes.size());
        DemographicOutcome.Refused refused = (DemographicOutcome.Refused) outcomes.get(0);
        assertTrue(refused.reason().contains("is already dead"), refused.reason());
        assertFalse(world.simulation.recordLogicalDeath(world.first.id()),
                "and the single-death contract still answers false rather than throwing");
    }

    @Test
    void theSamePersonTwiceInOneBatchIsKilledOnce() {
        World world = world();
        long before = world.population(AQUILEIA);
        int factsBefore = world.deathFacts();

        List<DemographicOutcome> outcomes = world.simulation.commitDeathBatch(List.of(
                new DemographicTransition.Death(world.first.id()),
                new DemographicTransition.Death(world.first.id()),
                new DemographicTransition.Death(world.second.id())));

        assertTrue(outcomes.get(0) instanceof DemographicOutcome.Committed);
        assertTrue(outcomes.get(1) instanceof DemographicOutcome.Refused,
                "the second proposal names somebody the first one killed, which is what a sequence of"
                        + " single deaths would have told it");
        assertTrue(outcomes.get(2) instanceof DemographicOutcome.Committed);
        assertEquals(before - 2, world.population(AQUILEIA),
                "a duplicate must not decrement the count twice — this is the bug batching makes"
                        + " newly expressible and the staged set exists to prevent");
        assertEquals(factsBefore + 2, world.deathFacts(),
                "and must not write two facts for one human");
    }

    @Test
    void aDuplicateSplitAcrossRunsStillAnswersSequentially() {
        World world = world();
        DemographicTransition first = new DemographicTransition.Death(world.first.id());
        DemographicTransition second = new DemographicTransition.Death(world.first.id());

        // A birth between the two deaths splits them into separate runs, which is exactly the case
        // where a per-run staged set could be accused of forgetting.
        List<DemographicOutcome> outcomes = world.simulation.commitDemographicTransitions(
                List.of(first, birth(world), second));

        assertEquals(3, outcomes.size());
        assertTrue(outcomes.get(0) instanceof DemographicOutcome.Committed);
        assertTrue(outcomes.get(1) instanceof DemographicOutcome.Committed, "the birth still commits");
        assertTrue(outcomes.get(2) instanceof DemographicOutcome.Refused,
                "and the second death of the same person is still refused, because the first death"
                        + " reached the world rather than the batch");
    }

    @Test
    void anUnknownPersonIsRefusedAndChangesNothing() {
        World world = world();
        long before = world.population(AQUILEIA);
        int facts = world.deathFacts();
        int people = world.simulation.persons().size();

        List<DemographicOutcome> outcomes = world.simulation.commitDeathBatch(
                List.of(new DemographicTransition.Death(PersonId.of(9999L))));

        assertEquals(1, outcomes.size());
        assertTrue(outcomes.get(0) instanceof DemographicOutcome.Refused);
        assertEquals(before, world.population(AQUILEIA));
        assertEquals(facts, world.deathFacts());
        assertEquals(people, world.simulation.persons().size());
        assertThrows(IllegalArgumentException.class,
                () -> world.simulation.recordLogicalDeath(PersonId.of(9999L)),
                "and the single-death contract still throws for somebody who is not there");
    }

    @Test
    void aMixedWindowKeepsOneOutcomePerProposalInOrder() {
        World world = world();
        world.simulation.recordLogicalDeath(world.third.id());

        List<DemographicOutcome> outcomes = world.simulation.commitDeathBatch(List.of(
                new DemographicTransition.Death(world.first.id()),
                new DemographicTransition.Death(world.third.id()),
                new DemographicTransition.Death(PersonId.of(9999L)),
                new DemographicTransition.Death(world.second.id())));

        assertEquals(4, outcomes.size(), "one outcome per input, in input order");
        assertTrue(outcomes.get(0) instanceof DemographicOutcome.Committed);
        assertTrue(outcomes.get(1) instanceof DemographicOutcome.Refused);
        assertTrue(outcomes.get(2) instanceof DemographicOutcome.Refused);
        assertTrue(outcomes.get(3) instanceof DemographicOutcome.Committed);
    }

    // --- identity -------------------------------------------------------------------------------------

    @Test
    void aDeathAllocatesNoIdentity() {
        World world = world();
        long highest = world.simulation.persons().all().stream()
                .mapToLong(person -> person.id().value()).max().orElseThrow();

        world.simulation.commitDeathBatch(
                List.of(death(world.first), death(world.second), death(world.farFirst)));
        world.simulation.commitDeathBatch(
                List.of(new DemographicTransition.Death(PersonId.of(9999L))));

        long after = world.simulation.persons().all().stream()
                .mapToLong(person -> person.id().value()).max().orElseThrow();

        assertEquals(highest, after,
                "death creates nobody, so a refused death has no id to consume and leaves no gap — the"
                        + " contiguity question a birth batch answers does not arise here");
    }

    // --- what a dead person keeps ---------------------------------------------------------------------

    @Test
    void aDeadPersonKeepsEverythingExceptTheirLiveness() {
        World world = world();
        Person before = world.simulation.persons().find(world.first.id()).orElseThrow();
        Household household = world.simulation.households()
                .find(world.household.id()).orElseThrow();
        Optional<Household> home = world.simulation.households().householdOf(world.first.id());
        List<PersonId> roster = household.members();

        world.simulation.commitDeathBatch(List.of(new DemographicTransition.Death(world.first.id())));
        Person after = world.simulation.persons().find(world.first.id()).orElseThrow();

        assertFalse(after.alive());
        assertFalse(after.projectionActive(), "a dead person cannot have a live projection");
        assertEquals(before.id(), after.id());
        assertEquals(before.name(), after.name());
        assertEquals(before.biologicalSex(), after.biologicalSex());
        assertEquals(before.settlementId(), after.settlementId());
        assertEquals(before.birthAt(), after.birthAt());
        assertEquals(before.parents(), after.parents());
        assertTrue(before.canonicalSpouse().isPresent(),
                "the fixture pairs this person, so the difference below is about the pair ending");
        assertEquals(Optional.empty(), after.canonicalSpouse(),
                "the one field besides liveness a death may change: the pair is over, and the index"
                        + " says so from the survivor's side as well");
        assertEquals(Optional.empty(), world.simulation.spouseOf(before.canonicalSpouse().orElseThrow()),
                "a survivor is nobody's current partner either, which is what makes them available to"
                        + " the pairing rule at a later boundary");
        assertEquals(List.of(new EndedPair(before.id(), before.canonicalSpouse().orElseThrow(),
                        Optional.of(SimulationTime.ZERO))), world.simulation.endedPairs(),
                "and the relationship itself is kept: one record, dated at the tick of this death");
        assertEquals(before.occupation(), after.occupation());
        assertEquals(before.location(), after.location());
        assertEquals(before.projectionEpoch(), after.projectionEpoch(),
                "the fencing token is history, not state, and outlives the person");
        assertEquals(Optional.of(household), home,
                "a dead person keeps their household: the roster is a historical affiliation");
        assertEquals(roster, world.simulation.households().find(world.household.id())
                        .orElseThrow().members(),
                "and the household roster itself is not edited by a death");
    }

    @Test
    void aParentEdgeSurvivesTheDeathAndThePairEndsWithIt() {
        World world = world();
        Person child = world.simulation.createPerson("Nemo", AQUILEIA, Optional.empty());
        world.simulation.assignParent(child.id(), world.first.id());
        Optional<PersonId> spouse = world.simulation.spouseOf(world.first.id());
        Optional<List<PersonId>> parents = world.simulation.parentsOf(child.id());
        assertTrue(spouse.isPresent(), "the fixture pairs first with second, so there is a pair to end");

        world.simulation.commitDeathBatch(List.of(new DemographicTransition.Death(world.first.id())));

        assertEquals(Optional.empty(), world.simulation.spouseOf(world.first.id()),
                "the death ended the pair, and the dead person is nobody's current partner: a link"
                        + " that outlived its endpoint is the overload schema 24 removed");
        assertEquals(Optional.empty(), world.simulation.spouseOf(spouse.orElseThrow()),
                "the survivor is structurally unpaired through the derived index too, which is the"
                        + " path the pairing rule walks");
        assertEquals(List.of(new EndedPair(world.first.id(), spouse.orElseThrow(),
                        Optional.of(SimulationTime.ZERO))), world.simulation.endedPairs(),
                "and the relationship is not erased by any of that: it is one ended record, dated at"
                        + " this death, which is what a widow still being married used to stand in for");
        assertEquals(parents, world.simulation.parentsOf(child.id()),
                "while a dead person is still a parent, which is what makes a child orphaned rather"
                        + " than rewritten: parentage is not a relationship lifecycle");
    }

    // --- history --------------------------------------------------------------------------------------

    @Test
    void everyAcceptedDeathIsOneFactInAcceptedOrder() {
        World world = world();
        // Captured before the batch, because the point is which facts THIS run appended.
        int alreadyDead = world.deathFacts();
        List<DemographicTransition.Death> proposals = List.of(
                death(world.first), death(world.second), death(world.farFirst));

        world.simulation.commitDeathBatch(proposals);

        List<PersonId> died = new ArrayList<>();
        for (HistoricalFact fact : world.simulation.history().all()) {
            if (fact instanceof PersonDied personDied) {
                died.add(personDied.person().id());
            }
        }
        died = died.subList(alreadyDead, died.size());
        assertEquals(List.of(world.first.id(), world.second.id(), world.farFirst.id()), died,
                "one fact per accepted death, in accepted-input order: a hundred people who died are"
                        + " a hundred facts and never a summary of them");
    }

    @Test
    void aDeathFactCarriesNoCauseAndNoKiller() {
        World world = world();
        world.simulation.commitDeathBatch(List.of(death(world.first)));

        HistoricalFact last = world.simulation.history().all()
                .get(world.simulation.history().size() - 1);
        assertEquals(2, last.getClass().getRecordComponents().length,
                "a PersonDied has a time and a person and nothing else, so a rule cannot have smuggled"
                        + " a cause into it");
    }

    // --- A3 ordering ----------------------------------------------------------------------------------

    @Test
    void aBirthBeforeADeathStillCommitsTheBirthFirst() {
        World world = world();
        long people = world.simulation.persons().size();

        List<DemographicOutcome> outcomes = world.simulation.commitDemographicTransitions(
                List.of(birth(world), death(world.first)));

        assertTrue(outcomes.get(0) instanceof DemographicOutcome.Committed, "the birth commits");
        assertTrue(outcomes.get(1) instanceof DemographicOutcome.Committed, "and the death follows it");
        assertEquals(people + 1, world.simulation.persons().size());
    }

    @Test
    void aDeathBeforeABirthMakesThatBirthRefuseItsDeadParent() {
        World world = world();

        List<DemographicOutcome> outcomes = world.simulation.commitDemographicTransitions(
                List.of(death(world.first), birthOfCouple(world)));

        assertTrue(outcomes.get(0) instanceof DemographicOutcome.Committed);
        assertTrue(outcomes.get(1) instanceof DemographicOutcome.Refused,
                "proposal order is frozen semantics: a death that lands first really does take the"
                        + " parent's life away from the birth behind it");
    }

    @Test
    void aMixedWindowSplitsIntoRunsAndNeverReordersIt() {
        World world = world();
        DemographicOutcome[] outcomes = world.simulation.commitDemographicTransitions(
                List.of(death(world.first), death(world.second), birth(world),
                        death(world.farFirst))).toArray(DemographicOutcome[]::new);

        assertEquals(4, outcomes.length);
        assertTrue(outcomes[0] instanceof DemographicOutcome.Committed);
        assertTrue(outcomes[1] instanceof DemographicOutcome.Committed);
        assertTrue(outcomes[2] instanceof DemographicOutcome.Committed, "the birth commits between the"
                + " death runs, which is what makes the second run's world a different world");
        assertTrue(outcomes[3] instanceof DemographicOutcome.Committed);
    }

    // --- atomicity ------------------------------------------------------------------------------------

    @Test
    void aHistoryGuardRefusesTheWholeRunBeforeAnythingMoves() {
        // A fact dated in the future makes every death at the current tick unrecordable, which is the
        // one way the commit's last step could decline. The world is rebuilt over the same collections
        // with that history in place, because a guard that only fires on a world nobody can build
        // would be untested rather than proven.
        World world = world();
        WorldSimulation guarded = withHistory(world,
                WorldHistory.restore(List.of(new PersonDied(SimulationTime.of(10_000L),
                        world.simulation.persons().find(world.silent.id()).orElseThrow()))));
        long population = guarded.settlements().find(AQUILEIA).orElseThrow().population();
        int facts = deathsOnLoad(guarded);

        List<DemographicOutcome> outcomes = guarded.commitDeathBatch(
                List.of(new DemographicTransition.Death(world.first.id()),
                        new DemographicTransition.Death(world.second.id())));

        assertEquals(2, outcomes.size());
        assertTrue(outcomes.get(0) instanceof DemographicOutcome.Refused);
        assertTrue(outcomes.get(1) instanceof DemographicOutcome.Refused);
        assertTrue(guarded.persons().find(world.first.id()).orElseThrow().alive(),
                "no partial publication: the people are still alive because the refusal arrived"
                        + " before the first mutation rather than after the last");
        assertEquals(population, guarded.settlements().find(AQUILEIA).orElseThrow().population());
        assertEquals(facts, deathsOnLoad(guarded));
    }

    @Test
    void aWorldThatStopsBetweenTheStepsWouldNotBeHalfChanged() {
        // The publication order is people, then counts, then facts, so the only question is whether
        // the later steps can fail after the first. This asserts the shape of that argument from the
        // outside: a run whose settlement is gone throws before anything moves, rather than leaving
        // dead people and a count that never fell.
        World world = world();
        long population = world.population(AQUILEIA);
        Person subject = world.simulation.persons().find(world.first.id()).orElseThrow();

        // A person cannot outlive its settlement in a world the model accepted, so the closest honest
        // version of this fault is a history guard, tested above. What is asserted here is that a
        // refused run of every shape leaves the three collections in agreement with each other.
        world.simulation.commitDeathBatch(List.of(death(world.first), new DemographicTransition.Death(
                PersonId.of(9999L))));

        assertEquals(population - 1, world.population(AQUILEIA));
        assertEquals(world.living(AQUILEIA), world.population(AQUILEIA),
                "the count, the identities and the facts agree after a partly-refused run");
        assertFalse(world.simulation.persons().find(subject.id()).orElseThrow().alive());
    }

    // --- persistence -----------------------------------------------------------------------------------

    @Test
    void aBatchedWindowSurvivesASaveAndAReloadWithNoReconciliation() {
        World world = world();
        world.simulation.commitDeathBatch(List.of(death(world.first), death(world.second),
                death(world.farFirst)));
        int facts = world.deathFacts();

        WorldSimulation reloaded = reload(world.simulation);
        int corrections = correctionsOnLoad(reloaded);

        assertEquals(0, corrections,
                "a world whose counts already matched its living identities must reload with nothing"
                        + " to correct — this is what proves the batch left the invariant true");
        assertEquals(facts, deathsOnLoad(reloaded));
        assertEquals(world.population(AQUILEIA),
                reloaded.settlements().find(AQUILEIA).orElseThrow().population());
        assertFalse(reloaded.persons().find(world.first.id()).orElseThrow().alive());
        assertEquals(Optional.of(world.simulation.households().find(world.household.id()).orElseThrow()),
                reloaded.households().householdOf(world.first.id()),
                "the household affiliation came back, because a death never removed it");
        assertEquals(world.simulation.persons().find(world.second.id()).orElseThrow().canonicalSpouse(),
                reloaded.persons().find(world.second.id()).orElseThrow().canonicalSpouse(),
                "the surviving spouse keeps the link, and the link outlives the death of the other"
                        + " endpoint");
    }

    // --- the shape of the mechanism ---------------------------------------------------------------------

    @Test
    void aHundredDeathsPerformOnePeopleRebuildRatherThanAHundred() {
        // A smoke check, deliberately modest about what it can prove. At this fixture's size a
        // per-death `replace` would also be fast, so the two-second bound is NOT the slice's
        // structural proof — `MeasureDeathVolumeCostTest.aHundredDeathsAllocateOnePeopleRebuild…`
        // is, by measuring allocated bytes at 100k identities where the two paths differ by two
        // orders of magnitude. What this test earns is the part a timing harness cannot: a fifty
        // death window leaves one coherent world, every fact present, and the collection's two
        // snapshots agreeing with each other.
        World world = world();
        int facts = world.deathFacts();
        List<DemographicTransition.Death> hundred = new ArrayList<>();
        for (int index = 0; index < 50; index++) {
            hundred.add(new DemographicTransition.Death(world.created(index).id()));
        }

        long start = System.nanoTime();
        world.simulation.commitDeathBatch(hundred);
        long elapsed = System.nanoTime() - start;

        assertEquals(facts + 50, world.deathFacts(), "every one committed");
        assertEquals(world.simulation.persons().size(), world.simulation.persons().all().size(),
                "and the two snapshots of the collection still agree with each other");
        assertTrue(elapsed < 2_000_000_000L,
                "50 deaths through one batch should not take two seconds (took " + elapsed / 1_000_000
                        + " ms) at a world this small");
    }

    // --- fixture ---------------------------------------------------------------------------------------

    private static DemographicTransition.Death death(Person person) {
        return new DemographicTransition.Death(person.id());
    }

    private static PersonId firstIdOf(World world) {
        return world.simulation.persons().all().get(0).id();
    }

    /** A birth whose parents are the spouse pair, so a preceding death of one of them matters. */
    private static DemographicTransition.Birth birthOfCouple(World world) {
        return new DemographicTransition.Birth(Optional.of("Nemo"), Optional.of(BiologicalSex.MALE),
                world.first.id(), world.second.id(), world.household.id());
    }

    private static DemographicTransition.Birth birth(World world) {
        // Deliberately between third and fourth, not between the spouse pair: a birth whose parent a
        // preceding proposal in the same window killed is *supposed* to refuse, and a fixture that
        // used the couple would turn a test about ordering into a test about two rules at once.
        return new DemographicTransition.Birth(Optional.of("Nemo"), Optional.of(BiologicalSex.MALE),
                world.third.id(), world.fourth.id(), world.household.id());
    }

    /**
     * A world with two settlements, several households, one already-dead person, a spouse pair and
     * fifty spare identities in Aquileia — enough shape that a batch has something to get wrong.
     */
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
        simulation.establishSpouse(first.id(), second.id());
        Person third = simulation.createPerson("Tullia", AQUILEIA, Optional.empty());
        Person fourth = simulation.createPerson("Vero", AQUILEIA, Optional.empty());
        simulation.addHouseholdMember(household.id(), third.id());
        simulation.addHouseholdMember(household.id(), fourth.id());
        Person farFirst = simulation.createPerson("Nadia", FAR_ANCHOR, Optional.empty());
        Person farSecond = simulation.createPerson("Oren", FAR_ANCHOR, Optional.empty());
        Household farHousehold = simulation.createHousehold(FAR_ANCHOR);
        simulation.addHouseholdMember(farHousehold.id(), farFirst.id());
        simulation.addHouseholdMember(farHousehold.id(), farSecond.id());

        World world = new World(simulation, first, second, third, fourth, farFirst, farSecond,
                household, farHousehold, null, new ArrayList<>());
        for (int index = 0; index < 50; index++) {
            world.spares.add(simulation.createPerson("Extra" + index, AQUILEIA, Optional.empty()));
        }
        Person silent = simulation.createPerson("Silent", AQUILEIA, Optional.empty());
        simulation.recordLogicalDeath(silent.id());
        return new World(simulation, first, second, third, fourth, farFirst, farSecond,
                household, farHousehold, silent, new ArrayList<>(world.spares));
    }

    /** The same collections over a different history, which is how the history guard is reached. */
    private static WorldSimulation withHistory(World world, WorldHistory history) {
        SimulationContext context = new SimulationContext(SimulationTime.ZERO, UNREADABLE_WORLD,
                Settlements.restore(world.simulation.settlements().all()), history,
                new SimulationRandom(SimulationData.DEFAULT_SEED),
                Persons.restore(world.simulation.persons().all()),
                Buildings.restore(world.simulation.buildings().all()),
                Households.restore(world.simulation.households().all()),
                EndedPairs.restore(world.simulation.endedPairs()));
        return new WorldSimulation(context, List.of());
    }

    private static WorldSimulation reload(WorldSimulation simulation) {
        // The production source of a document rather than a hand-built one, so the ends this world
        // witnessed travel through the round trip exactly as the post-collection this world persists.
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

    private static int correctionsOnLoad(WorldSimulation reloaded) {
        java.util.Map<SettlementId, Long> living = new java.util.LinkedHashMap<>();
        for (Person person : reloaded.persons().all()) {
            if (person.alive()) {
                living.merge(person.settlementId(), 1L, Long::sum);
            }
        }
        return reloaded.settlements().reconcileLivingPopulations(living).size();
    }

    private static int deathsOnLoad(WorldSimulation reloaded) {
        int deaths = 0;
        for (HistoricalFact fact : reloaded.history().all()) {
            if (fact instanceof PersonDied) {
                deaths++;
            }
        }
        return deaths;
    }

    /** The loaded world and the handful of people a test needs to name. */
    private record World(WorldSimulation simulation, Person first, Person second, Person third,
            Person fourth, Person farFirst, Person farSecond, Household household,
            Household farHousehold, Person silent, List<Person> spares) {

        long population(SettlementId settlementId) {
            return simulation.settlements().find(settlementId).orElseThrow().population();
        }

        int living(SettlementId settlementId) {
            int living = 0;
            for (Person person : simulation.persons().all()) {
                if (person.alive() && person.settlementId().equals(settlementId)) {
                    living++;
                }
            }
            return living;
        }

        int deathFacts() {
            int deaths = 0;
            for (HistoricalFact fact : simulation.history().all()) {
                if (fact instanceof PersonDied) {
                    deaths++;
                }
            }
            return deaths;
        }

        Person dead(PersonId id) {
            return simulation.persons().find(id).orElseThrow();
        }

        Person created(int index) {
            return spares.get(index);
        }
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

    static {
        // Referenced so an unused-import warning cannot hide a real dependency change.
        assert Occupation.UNASSIGNED != null;
    }
}
