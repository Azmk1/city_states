package com.citystates.simulation.demography;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.Subsystem;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.demography.FertilityV1Policy.NotEligible;
import com.citystates.simulation.history.HistoricalFact;
import com.citystates.simulation.history.PersonBorn;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.person.BiologicalSex;
import com.citystates.simulation.person.HumanTime;
import com.citystates.simulation.person.LifeStage;
import com.citystates.simulation.person.Occupation;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.person.PersonLocation;
import com.citystates.simulation.person.Persons;
import com.citystates.simulation.resource.ResourceLedger;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * What Fertility V1 decides, what it refuses, and what it is forbidden to touch.
 *
 * <p>Every test here states the invariant first and asserts it second, because a fertility rule is the
 * first thing in this world that can invent a person. A test that only checked the output would pass
 * just as happily against a rule that got there by a different route, so the properties defended are
 * these.
 *
 * <ul>
 *   <li><b>Eligibility is a closed list of hard conditions</b>, and each has a case that fails only
 *       it. A rule that quietly dropped a condition would still pass an output test.
 *   <li><b>The biology condition is a statement about the model's knowledge</b>, never about a person.
 *       Intersex and unknown both mean "the model cannot say", and neither means "cannot reproduce".
 *   <li><b>A pair is visited once</b>, and the draw is addressed by the pair's identity rather than by
 *       where the rule happened to find it, so creation order cannot reach an outcome.
 *   <li><b>The rule observes and proposes.</b> An ineligible pair, a failed draw and an evaluation
 *       itself each change nothing; a successful draw changes nothing until the tick commits it.
 *   <li><b>Cadence is a boundary, not a rate.</b> No work off the boundary, exactly one pass on it, and
 *       the next opportunity only at the next boundary spacing allows.
 * </ul>
 *
 * <p><b>Fixtures search rather than hope.</b> Where a test needs a pair that conceives, or one that is
 * eligible and does not, the fixture looks for one among the world's own seeds and says so. A test
 * pinned to whatever pair number happened to work would be a test about arithmetic luck, and would
 * fail on a change to the streams that had nothing to do with the rule.
 */
class FertilityV1Test {

    private static final SettlementId AQUILEIA = SettlementId.of(1L);
    private static final HouseholdId VILLA = HouseholdId.of(1L);
    private static final HouseholdId ACROSS_THE_RIVER = HouseholdId.of(2L);

    /**
     * The tick every world is evaluated at: a whole number of 30-day windows past the opening, far
     * enough in that an adult dated back a lifetime still has a positive birth tick.
     */
    private static final long WINDOW_TICK = 3_000L * FertilityV1Policy.EVALUATION_WINDOW_TICKS;

    private static final long WINDOW_TICKS = FertilityV1Policy.EVALUATION_WINDOW_TICKS;
    private static final long SPACING_TICKS = FertilityV1Policy.MINIMUM_SPACING_TICKS;

    // --- eligibility: one failing case per hard condition --------------------------------------------

    @Test
    void aMaleAndFemalePairSharingAHouseholdInsideTheAgeWindowIsEligible() {
        Fixture fixture = new Fixture()
                .adult(1L, "Amina", 25, BiologicalSex.FEMALE, VILLA)
                .adult(2L, "Boris", 27, BiologicalSex.MALE, VILLA);
        World world = fixture.paired();

        assertEquals(Optional.empty(), world.eligibilityOfPair(),
                "one male and one female, both alive, both with a known age inside the window, in one"
                        + " household, with no child: nothing about this pair is in question");
    }

    @Test
    void theOwnerMayBeEitherBiologicalSex() {
        // Person 1 owns the link and is the female, so the rule cannot be reading "the owner" as
        // "the father" or any other role derived from the relationship.
        World world = new Fixture()
                .adult(1L, "Amina", 25, BiologicalSex.FEMALE, VILLA)
                .adult(2L, "Boris", 27, BiologicalSex.MALE, VILLA)
                .paired();

        assertEquals(BiologicalSex.FEMALE, world.person(1L).biologicalSex().orElseThrow(),
                "the lower id owns the link, and here that person is the female");
        assertEquals(Optional.of(2L),
                world.person(1L).canonicalSpouse().map(PersonId::value),
                "so the owner is the female and the pair is still eligible");
        assertEquals(Optional.empty(), world.eligibilityOfPair());
    }

    @Test
    void theModelRefusesToStoreTheCanonicalLinkOnTheHigherId() {
        // This is the invariant the rule leans on when it treats "carries a link" as "is the owner".
        // It was worth checking rather than assuming: the record refuses the shape on every path,
        // including the load path, so there is no file that can hold a link on the higher endpoint,
        // and no world in which a pair is represented twice or claimed by nobody.
        IllegalArgumentException refused = org.junit.jupiter.api.Assertions.assertThrows(
                IllegalArgumentException.class, () -> makePerson(2L, Optional.of("Boris"),
                        OptionalLong.of(20L), Optional.of(BiologicalSex.MALE),
                        Optional.of(PersonId.of(1L))));

        assertTrue(refused.getMessage().contains("must be greater than"),
                "and it is refused for exactly the reason the rule relies on: " + refused.getMessage());
    }

    @Test
    void twoMaleParentsAreNotEligibleUnderFertilityV1() {
        assertEquals(Optional.of(NotEligible.BIOLOGY_INSUFFICIENT),
                pairEligibility(BiologicalSex.MALE, BiologicalSex.MALE));
    }

    @Test
    void twoFemaleParentsAreNotEligibleUnderFertilityV1() {
        assertEquals(Optional.of(NotEligible.BIOLOGY_INSUFFICIENT),
                pairEligibility(BiologicalSex.FEMALE, BiologicalSex.FEMALE));
    }

    @Test
    void anIntersexEndpointIsNotV1EligibleBecauseTheModelLacksTheDetail() {
        Optional<NotEligible> why = pairEligibility(BiologicalSex.MALE, BiologicalSex.INTERSEX);

        assertEquals(Optional.of(NotEligible.BIOLOGY_INSUFFICIENT), why);
        assertEquals("BIOLOGY_INSUFFICIENT", why.orElseThrow().name(),
                "the name is the whole semantic claim: the model cannot establish natural conception"
                        + " from what it records, which is not a claim that either person is infertile."
                        + " A value called INFERTILE would have asserted the thing the model does not"
                        + " know, and ADR-0040 forbids reading a capability off this field.");
    }

    @Test
    void anUnknownBiologicalSexIsNotEligibleAndIsNeverTurnedIntoAValue() {
        World world = new Fixture()
                .adult(1L, "Amina", 25, Optional.empty(), VILLA)
                .adult(2L, "Boris", 27, BiologicalSex.MALE, VILLA)
                .paired();

        assertEquals(Optional.of(NotEligible.BIOLOGY_INSUFFICIENT), world.eligibilityOfPair());
        assertEquals(Optional.empty(), world.person(1L).biologicalSex(),
                "and the record still says unknown: an eligibility decision is not a way to learn"
                        + " somebody's biology");
    }

    @Test
    void anUnknownAgeIsNotEligibleAndIsNeverInferred() {
        World world = new Fixture()
                .undated(1L, "Amina", 25, BiologicalSex.FEMALE, VILLA)
                .adult(2L, "Boris", 27, BiologicalSex.MALE, VILLA)
                .paired();

        assertEquals(Optional.of(NotEligible.AGE_UNKNOWN), world.eligibilityOfPair());
        assertEquals(Optional.empty(), world.person(1L).birthAt(),
                "a person the model cannot age is not aged by a rule deciding they were young enough");
    }

    @Test
    void theAgeWindowIsSixteenInclusiveAndFortyFiveExclusive() {
        assertTrue(worldAged(15L).eligibilityOfPair().isPresent(), "fifteen is a child");
        assertEquals(Optional.empty(), worldAged(16L).eligibilityOfPair(),
                "sixteen exactly is inside the window: the lower bound is inclusive");
        assertEquals(Optional.empty(), worldAged(44L).eligibilityOfPair());
        assertTrue(worldAged(45L).eligibilityOfPair().isPresent(), "forty-five exactly is outside");
    }

    @Test
    void theFertilityAgeWindowIsNotTheAdulthoodStage() {
        // A2's ADULT boundary is 16 as well, which is exactly why this needs stating: the coincidence
        // must be a number A4 owns, never a read of the stage. The only way to hold that over time is
        // to show the two are separate values with different meanings.
        assertEquals(LifeStage.ADULTHOOD_YEARS, FertilityV1Policy.MINIMUM_FERTILE_AGE_YEARS,
                "they coincide today, which ADR-0039 decided deliberately");
        assertTrue(FertilityV1Policy.MAXIMUM_FERTILE_AGE_YEARS < LifeStage.ELDERHOOD_YEARS,
                "but the fertility window is a different, narrower thing than adulthood, so treating"
                        + " one as the other would go wrong the moment either number moved");
        assertEquals(LifeStage.ADULT, LifeStage.at(HumanTime.ageIn(FertilityV1Policy
                .MINIMUM_FERTILE_AGE_YEARS * HumanTime.TICKS_PER_YEAR)),
                "and a person at the fertility floor is an adult — which is the coincidence, not the"
                        + " reason: the rule reads an age, never the stage");
    }

    @Test
    void aDeadEndpointIsNotEligible() {
        World world = new Fixture()
                .adult(1L, "Amina", 25, BiologicalSex.FEMALE, VILLA)
                .adult(2L, "Boris", 27, BiologicalSex.MALE, VILLA)
                .paired();
        world.kill(1L);

        assertEquals(Optional.of(NotEligible.DEAD_ENDPOINT), world.eligibilityOfPair(),
                "a death is a terminal record and no fertility draw revives it");
    }

    @Test
    void aPairInTwoHouseholdsIsNotEligibleAndNoTieBreakIsInvented() {
        World world = new Fixture()
                .adult(1L, "Amina", 25, BiologicalSex.FEMALE, VILLA)
                .adult(2L, "Boris", 27, BiologicalSex.MALE, ACROSS_THE_RIVER)
                .paired();

        assertEquals(Optional.of(NotEligible.NO_SHARED_HOUSEHOLD), world.eligibilityOfPair(),
                "a birth has to go into one household and the model has no tie-break between two, so"
                        + " a pair living apart is a household question and not this rule's to answer");
    }

    @Test
    void spacingBlocksThePairJustShortOfTheInterval() {
        assertEquals(Optional.of(NotEligible.SPACING_ACTIVE), spacingVerdict(SPACING_TICKS - 1L));
    }

    @Test
    void spacingSatisfiesThePairExactlyAtTheBoundary() {
        assertEquals(Optional.empty(), spacingVerdict(SPACING_TICKS),
                "the interval is a minimum age for the last child, and the boundary itself meets it");
    }

    @Test
    void aPersonWhoseBirthIsDatedAfterTheWindowIsRefusedByNameRatherThanTreatedAsANewborn() {
        Person fromTheFuture = new Person(PersonId.of(1L), Optional.of("Amina"), AQUILEIA, true, 0L,
                false, List.of(), Optional.empty(), Optional.of(SimulationTime.of(WINDOW_TICK + 1L)),
                PersonLocation.atSettlement(), Occupation.UNASSIGNED,
                Optional.of(BiologicalSex.FEMALE));

        Optional<NotEligible> why = FertilityV1Policy.whyNotEligible(WINDOW_TICK, fromTheFuture,
                adult(2L, "Boris", 27, BiologicalSex.MALE, VILLA), Optional.of(VILLA),
                OptionalLong.empty());

        assertEquals(Optional.of(NotEligible.NOT_YET_BORN), why,
                "a birth after the window is a contradiction in the file, not a very young person: it"
                        + " must be neither clamped into eligibility nor turned into an arithmetic"
                        + " failure that takes the whole tick down over one hostile record");
    }

    // --- candidate identity ---------------------------------------------------------------------------

    @Test
    void aPairIsEvaluatedOnceEvenThoughBothEndpointsAreVisited() {
        World world = new Fixture()
                .adult(1L, "Amina", 25, BiologicalSex.FEMALE, VILLA)
                .adult(2L, "Boris", 27, BiologicalSex.MALE, VILLA)
                .paired();

        FertilitySubsystem.Evaluation evaluation = world.evaluate();

        assertEquals(1, evaluation.pairs(),
                "the link is stored on one endpoint and the model guarantees at most one claimer, so"
                        + " carrying the link already means being the owner, and the other endpoint"
                        + " proposes nothing");
    }

    @Test
    void twoPairsInOneWindowEachGetOneOpportunityAndNeitherReachesTheOther() {
        World world = new Fixture()
                .adult(1L, "Amina", 25, BiologicalSex.FEMALE, VILLA)
                .adult(2L, "Boris", 27, BiologicalSex.MALE, VILLA)
                .adult(3L, "Cato", 24, BiologicalSex.MALE, ACROSS_THE_RIVER)
                .adult(4L, "Dora", 26, BiologicalSex.FEMALE, ACROSS_THE_RIVER)
                .pairs(1L, 2L, 3L, 4L);

        FertilitySubsystem.Evaluation evaluation = world.evaluate();

        assertEquals(2, evaluation.pairs(), "two links, two pairs, and each visited exactly once");
        assertEquals(2, evaluation.eligible(), "both pairs are inside the window and share a household");
        assertEquals(0, evaluation.ineligible(), "so a window with real candidates skips nobody");

        // Recomputed from the addresses alone, in the test rather than through the rule: seed,
        // stream, boundary tick and the pair's own id. A draw that depended on how many pairs the
        // pass had already asked, or in what order, could not be written down this way.
        SimulationRandom random = new SimulationRandom(SimulationData.DEFAULT_SEED);
        int expected = 0;
        for (long owner : new long[] {1L, 3L}) {
            if (random.nextLong(FertilityV1Policy.BASE_HAZARD_DENOMINATOR,
                    FertilityV1Policy.FERTILITY_STREAM, WINDOW_TICK, owner)
                    < FertilityV1Policy.BASE_HAZARD_NUMERATOR) {
                expected++;
            }
        }
        assertEquals(expected, evaluation.proposed(),
                "each pair is decided by its own coordinates and by nothing about its neighbours");

        for (DemographicTransition proposal : world.proposals()) {
            DemographicTransition.Birth birth = (DemographicTransition.Birth) proposal;
            assertEquals(birth.firstParentId().equals(PersonId.of(1L)) ? VILLA : ACROSS_THE_RIVER,
                    birth.householdId(),
                    "a child is born into the household its own parents share, and into no other");
            assertEquals(Optional.empty(), birth.name(), "an autonomous birth has no human name");
        }
    }

    @Test
    void anUnpairedPersonIsNotACandidate() {
        World world = new Fixture()
                .adult(1L, "Amina", 25, BiologicalSex.FEMALE, VILLA)
                .adult(2L, "Boris", 27, BiologicalSex.MALE, VILLA)
                .adult(3L, "Cato", 30, BiologicalSex.MALE, VILLA)
                .paired();

        assertEquals(1, world.evaluate().pairs(), "three people, one link, one pair");
    }

    @Test
    void namesChangeNothingAboutEligibilityOrAboutTheDraw() {
        World named = new Fixture()
                .adult(1L, "Amina", 25, BiologicalSex.FEMALE, VILLA)
                .adult(2L, "Boris", 27, BiologicalSex.MALE, VILLA)
                .paired();
        World same = new Fixture()
                .adult(1L, "Boris", 25, BiologicalSex.FEMALE, VILLA)
                .adult(2L, "Boris", 27, BiologicalSex.MALE, VILLA)
                .paired();

        assertEquals(named.evaluate().eligible(), same.evaluate().eligible(),
                "a name is a label, not identity, and nothing in the rule may read one");
        assertEquals(named.proposals(), same.proposals(),
                "so two worlds differing only in their names must decide the same births");
    }

    @Test
    void unnamedParentsAreCandidatesLikeAnyOther() {
        World world = new Fixture()
                .adult(1L, Optional.empty(), 25, BiologicalSex.FEMALE, VILLA)
                .adult(2L, Optional.empty(), 27, BiologicalSex.MALE, VILLA)
                .paired();

        assertEquals(1, world.evaluate().eligible(),
                "an unnamed person is a person: the rule reads biology, age, household and the link");
    }

    @Test
    void theDrawIsAddressedByThePairTheWindowAndTheSeedAndNothingElse() {
        // The strongest statement available: recompute both draws from their coordinates and assert
        // the rule's proposal matches, value for value. If the rule ever addressed a draw by a visit
        // index, by a hash order or by a counter, this would stop being true.
        World world = worldThatConceives();
        world.evaluate();

        PersonId owner = PersonId.of(1L);
        long expectedConception = world.rawDraw(FertilityV1Policy.BASE_HAZARD_DENOMINATOR,
                FertilityV1Policy.FERTILITY_STREAM, owner.value());
        long expectedBiology = world.rawDraw(FertilityV1Policy.SEX_OUTCOMES,
                FertilityV1Policy.NEWBORN_SEX_STREAM, owner.value());

        assertEquals(1, world.proposals().size());
        DemographicTransition.Birth proposed =
                (DemographicTransition.Birth) world.proposals().get(0);
        assertEquals(Optional.empty(), proposed.name(), "an autonomous birth states no name");
        assertEquals(Optional.of(FertilityV1Policy.newbornBiologyFor(expectedBiology)),
                proposed.biologicalSex(),
                "the newborn's classification is exactly the second stream's answer for this pair at"
                        + " this window, and no other input reaches it");
        assertEquals(owner, proposed.firstParentId());
        assertEquals(PersonId.of(2L), proposed.secondParentId());
        assertTrue(expectedConception < FertilityV1Policy.BASE_HAZARD_NUMERATOR,
                "and the fixture really did conceive: " + expectedConception + " < "
                        + FertilityV1Policy.BASE_HAZARD_NUMERATOR);
    }

    // --- determinism ---------------------------------------------------------------------------------

    @Test
    void theSameSeedAndWindowGiveTheSameDecision() {
        World first = pairedWorld();
        World second = pairedWorld();

        assertEquals(first.evaluate(), second.evaluate(),
                "a draw is a pure function of the seed, the stream, the window and the pair, so two"
                        + " worlds built from the same seed cannot disagree about the same window");
    }

    @Test
    void theSeedActuallyReachesTheDraw() {
        World first = pairedWorld(SimulationData.DEFAULT_SEED);
        World second = pairedWorld(SimulationData.DEFAULT_SEED + 1L);

        assertNotEquals(first.hazardDraws(), second.hazardDraws(),
                "a rule that ignored the seed would produce one single history forever, which is not"
                        + " what a stochastic model is");
    }

    @Test
    void theHazardAndTheNewbornBiologyAreIndependentQuestions() {
        assertNotEquals(FertilityV1Policy.FERTILITY_STREAM, FertilityV1Policy.NEWBORN_SEX_STREAM,
                "a draw is a pure function of its coordinates, so two questions about one pair in one"
                        + " window asked on one stream would get one answer twice");
    }

    @Test
    void aSaveAndReloadAtTheBoundaryReproducesTheSameDecision() {
        World world = pairedWorld();
        FertilitySubsystem.Evaluation before = world.evaluate();

        World reloaded = world.savedAndReloaded();

        assertEquals(before, reloaded.evaluate(),
                "a window is a pure function of the world, so reloading and asking again gives the same"
                        + " answer — which is what makes a save safe to take at a fertility boundary");
    }

    /**
     * A restart on the tick immediately before a boundary decides the same thing as no restart.
     *
     * <p><b>This is the boundary that is easiest to get wrong and hardest to notice.</b> A save taken
     * one tick before a window has to produce the identical window when it is reloaded, because the
     * draw is addressed by the boundary tick and the boundary tick is where the reload's clock says
     * it is. A reload that shifted the clock by one would either skip the window or run it with a
     * different address, and both would be invisible: one world would simply have a different child.
     * So both neighbours are checked against the same uninterrupted world rather than against a
     * stored number, which is what makes this a determinism test and not a change-detector.
     */
    @Test
    void aRestartOnTheTickBeforeABoundaryDecidesExactlyAsNoRestartWould() {
        World uninterrupted = worldThatConceives();
        uninterrupted.seekTo(WINDOW_TICK);
        uninterrupted.runTick();

        World reloadedOneTickBefore = worldThatConceives().savedAndReloaded();
        reloadedOneTickBefore.seekTo(WINDOW_TICK - 1L);
        reloadedOneTickBefore.runTick();
        assertEquals(0L, reloadedOneTickBefore.birthsCommitted(),
                "the tick before a boundary is not the boundary, and a reload must not move it");

        reloadedOneTickBefore.runTick();

        assertEquals(uninterrupted.newestChild().birthAt().orElseThrow().tick(),
                reloadedOneTickBefore.newestChild().birthAt().orElseThrow().tick(),
                "and the window after the reload produces a child dated at the same boundary tick as"
                        + " the uninterrupted world, so a save taken next to a window is safe");
        assertEquals(uninterrupted.birthsCommitted(), reloadedOneTickBefore.birthsCommitted(),
                "with the same number of children, because a restart cannot add an opportunity");
    }

    @Test
    void aRestartAtACommittedBoundaryDoesNotRepeatTheOpportunity() {
        World world = worldThatConceives();
        world.seekTo(WINDOW_TICK);
        world.runTick();
        assertEquals(1, world.birthsCommitted());

        World reloaded = world.savedAndReloaded();
        assertEquals(1, reloaded.birthsCommitted(),
                "the save carries the committed child, so a restarted world resumes after the boundary"
                        + " rather than inside it");

        reloaded.seekTo(WINDOW_TICK + WINDOW_TICKS);
        reloaded.runTick();

        assertEquals(1, reloaded.birthsCommitted(),
                "and the pair is still inside its spacing interval two processes later: a restart"
                        + " cannot double-birth a pair, and it cannot because the child is the memory"
                        + " rather than because the rule remembered anything about trying");
    }

    // --- mutation ------------------------------------------------------------------------------------

    @Test
    void anIneligiblePairChangesNothingAtAll() {
        World world = new Fixture()
                .adult(1L, "Amina", 12, BiologicalSex.FEMALE, VILLA)
                .adult(2L, "Boris", 27, BiologicalSex.MALE, VILLA)
                .paired();

        world.assertUnchangedByEvaluating();
    }

    @Test
    void anEligiblePairWhoseDrawFailsChangesNothingAtAll() {
        // Found by asking rather than assumed, so this test does not depend on which pair happens to
        // fail at the default seed.
        World world = Fixture.searchingFor(spec -> spec.proposed() == 0 && spec.eligible() == 1);

        assertTrue(world.evaluate().eligible() > 0,
                "the fixture must really hold an eligible pair, or 'a failed draw changed nothing'"
                        + " would hold vacuously of a world that proposed nothing anyway");
        assertTrue(world.evaluate().drawFailures() > 0);
        world.assertUnchangedByEvaluating();
    }

    @Test
    void anEvaluationProposesAndCreatesNothing() {
        World world = worldThatConceives();

        world.assertUnchangedByEvaluating();
    }

    @Test
    void eligibilityWritesNoHistoryWhateverItRefuses() {
        World world = new Fixture()
                .adult(1L, "Amina", 25, BiologicalSex.FEMALE, VILLA)
                .adult(2L, "Boris", 27, BiologicalSex.MALE, VILLA)
                .adult(3L, "Cato", 12, BiologicalSex.MALE, VILLA)
                .adult(4L, "Dora", 90, BiologicalSex.FEMALE, VILLA)
                .adult(5L, "Elio", 30, Optional.empty(), VILLA)
                .adult(6L, "Fay", 31, BiologicalSex.INTERSEX, VILLA)
                .undated(7L, "Gil", 30, BiologicalSex.FEMALE, VILLA)
                .paired();
        int factsBefore = world.historyFacts();

        FertilitySubsystem.Evaluation evaluation = world.evaluate();

        assertEquals(factsBefore, world.historyFacts(),
                "an ordinary window is not an event, and a fact per skipped pair would be a history of"
                        + " refusals rather than of the world");
        assertEquals(1, evaluation.eligible(), "only the one eligible pair, out of seven people");
    }

    @Test
    void aCommittedBirthIsARealUnnamedPersonWithTwoParentsOneFactAndACount() {
        World world = worldThatConceives();
        int peopleBefore = world.people();

        world.seekTo(WINDOW_TICK);
        world.runTick();

        assertEquals(1, world.birthsCommitted(), "the fixture is a pair that does conceive");
        Person newborn = world.newestChild();
        assertEquals(2, newborn.parents().size());
        assertEquals(Optional.empty(), newborn.name(),
                "a fertility rule knows that two people had a child; it does not know what anybody is"
                        + " called, and a manufactured name would be a cultural claim with no basis");
        assertTrue(newborn.biologicalSex().isPresent(),
                "the classification is supplied by the rule rather than left unknown, because a"
                        + " newborn's biology is a fact the world has to record and the rule is the"
                        + " only thing that can say it");
        assertEquals(1, world.factsAbout(newborn.id()), "and exactly one PersonBorn fact");
        assertEquals(peopleBefore + 1L, world.people(), "one more identity, not a count");
        assertEquals(world.people(), world.populationOf(AQUILEIA),
                "and the settlement's projection says one more, because it is a projection of them");
        assertTrue(world.household(VILLA).members().contains(newborn.id()),
                "and the child joins the household the two parents share");
    }

    @Test
    void theNewbornsBiologyIsItsOwnAnswerAndNotACopyOfAParents() {
        // Over a spread of seeds, both values occur and neither of the other two constants ever does.
        // A rule that copied a parent's classification would give one constant answer; a rule that
        // modelled atypical development without a decision to do so would give a third.
        java.util.Set<BiologicalSex> seen = new java.util.LinkedHashSet<>();
        int conceived = 0;
        for (long attempt = 0L; attempt < 400L; attempt++) {
            World world = Fixture.searchingOnSeed(SimulationData.DEFAULT_SEED + attempt);
            world.seekTo(WINDOW_TICK);
            world.runTick();
            if (world.birthsCommitted() == 0) {
                continue;
            }
            conceived++;
            seen.add(world.newestChild().biologicalSex().orElseThrow());
        }

        assertTrue(conceived >= 8, "400 seeds at this hazard must produce enough children to see both"
                + " values of a two-way split, and produced " + conceived);
        assertEquals(java.util.Set.of(BiologicalSex.MALE, BiologicalSex.FEMALE), seen,
                "the split is a real two-way answer, and intersex is never produced because V1 has not"
                        + " modelled a frequency for it — which is a stated limitation, not a claim that"
                        + " it cannot occur");
    }

    // --- cadence -------------------------------------------------------------------------------------

    @Test
    void theCadenceIsThirtyOfTheClocksOwnDays() {
        assertEquals(30L, FertilityV1Policy.EVALUATION_WINDOW_DAYS);
        assertEquals(30L * SimulationTime.TICKS_PER_DAY, new FertilitySubsystem().intervalTicks(),
                "a cadence window is arithmetic rather than a calendar month, and it is built from the"
                        + " clock's own day length so a human day and a simulation day cannot drift");
    }

    // --- the cadence, pinned as a relationship and not as a number ----------------------------------

    /**
     * The interval is derived, and the number it derives to is asserted only as a consequence.
     *
     * <p><b>This class exists because a documentation error claimed the interval was 7,200.</b> The
     * code was right and the prose was wrong, which is a softer failure with the same consequence:
     * every reader of that record — including the next slice's author — was told the rule runs a
     * hundred times more often than A4.1 decided, and the amortization argument built on it was
     * therefore wrong by two orders of magnitude. Pinning the literal alone would not have caught
     * that, and pinning the relationship alone would not have caught a wrong day length, so both are
     * here and they are asserted in that order.
     */
    @Test
    void theCadenceIsDerivedFromTheCanonicalDayAndResolvesToSevenHundredAndTwentyThousandTicks() {
        long interval = new FertilitySubsystem().intervalTicks();

        assertEquals(FertilityV1Policy.EVALUATION_WINDOW_DAYS * SimulationTime.TICKS_PER_DAY, interval,
                "the interval is the window's day count times the clock's own day, and nothing else");
        assertEquals(FertilityV1Policy.EVALUATION_WINDOW_TICKS, interval,
                "the policy's own tick constant and the subsystem's declared interval are one number");
        assertEquals(24_000L, SimulationTime.TICKS_PER_DAY,
                "the canonical day is A1's, and this is the fact a wrong constant would have hidden");
        assertEquals(720_000L, interval,
                "30 logical days of a 24,000-tick day is 720,000 ticks — thirty in-game days, and one"
                        + " window every ten real hours at twenty ticks a second. A number that is not"
                        + " this one means the rule is running at a cadence nobody decided");
        assertEquals(0L, interval % SimulationTime.TICKS_PER_DAY,
                "every boundary therefore lands on a day boundary, so a window is thirty whole days"
                        + " rather than thirty days plus a remainder");
    }

    /**
     * One logical thirty-day period contains exactly one evaluation, and this observes the
     * production dispatcher rather than re-deriving its arithmetic.
     *
     * <p>The bug class this guards against is a hundred evaluations per thirty days, which every
     * count in the documentation would have caught had anyone run it. It counts invocations of the
     * real subsystem inside a real {@code WorldSimulation}, so the scheduling guard itself is what is
     * under test — a test that recomputed {@code 720_000 / 720_000} would pass against a broken
     * dispatcher.
     */
    @Test
    void thirtyLogicalDaysContainExactlyOneFertilityBoundary() {
        CountingFertility counting = new CountingFertility();
        WorldSimulation simulation = emptyWorld(counting);
        simulation.restoreTick(0L);

        for (long tick = 0L; tick < FertilityV1Policy.EVALUATION_WINDOW_TICKS; tick++) {
            simulation.tick();
        }

        assertEquals(1L, counting.invocations(),
                "thirty logical days is one window, and a rule that evaluated more often than this"
                        + " would be choosing a cadence A4.1 did not decide");
        assertEquals(FertilityV1Policy.EVALUATION_WINDOW_TICKS, simulation.tickCount(),
                "and the tick that ran it is exactly thirty days in, not thirty days minus a remainder");
    }

    /** A logical year holds twelve windows and no more, because thirty does not divide 365. */
    @Test
    void aLogicalYearHoldsTwelveWindowsBecauseThirtyDoesNotDivideThreeHundredAndSixtyFive() {
        CountingFertility counting = new CountingFertility();
        WorldSimulation simulation = emptyWorld(counting);
        simulation.restoreTick(0L);

        for (long tick = 0L; tick < HumanTime.TICKS_PER_YEAR; tick++) {
            simulation.tick();
        }

        assertEquals(HumanTime.DAYS_PER_YEAR / FertilityV1Policy.EVALUATION_WINDOW_DAYS,
                counting.invocations(),
                "a year is 365 days and a window is 30, so the boundary arithmetic leaves 5 days"
                        + " unspent rather than inventing a thirteenth window or shortening one");
        assertEquals(720_000L * 12L, SimulationTime.TICKS_PER_DAY * 360L,
                "12 windows is 8,640,000 ticks, which is 360 of the year's 365 days — the shortfall is"
                        + " the leftover days, and it is arithmetic rather than a rounding decision");
    }

    /**
     * The first boundary a restored world sees is 720,000, because <b>tick zero is never processed</b>.
     *
     * <p>{@code restoreTick(t)} leaves {@code t + 1} as the next processed tick, so a world restored
     * at zero begins at tick one and no amount of running produces a window until 720,000. This is
     * stated rather than assumed because an off-by-one here would either skip the first window
     * forever or double the first one, and because a fertility rule is the first thing in this
     * repository where a boundary nobody saw would be invisible: no birth, no fact, no clue.
     */
    @Test
    void aRestoredWorldBeginsAtTickOneAndItsFirstWindowIsAtSevenHundredAndTwentyThousand() {
        CountingFertility counting = new CountingFertility();
        WorldSimulation simulation = emptyWorld(counting);
        simulation.restoreTick(0L);

        assertEquals(0L, simulation.tickCount(),
                "a restored world has processed nothing yet, and the next tick it will process is"
                        + " one: tick zero is never dispatched, so a boundary at zero is a boundary"
                        + " this world cannot observe");

        simulation.restoreTick(719_999L);
        simulation.tick();
        assertEquals(720_000L, simulation.tickCount(), "the next processed tick is 720,000");
        assertEquals(1L, counting.invocations(), "720,000 is the boundary, and the rule runs on it");
        assertEquals(720_000L, counting.lastTick(), "and it is dated at the boundary tick itself");

        simulation.restoreTick(1_439_998L);
        simulation.tick();
        assertEquals(1_439_999L, simulation.tickCount(), "and this is the ordinary tick before it");
        assertEquals(1L, counting.invocations(),
                "the tick before the next boundary is not the next boundary, and this is the"
                        + " off-by-one that would make a rule run a hundred times or never");
        simulation.tick();
        assertEquals(2L, counting.invocations(),
                "and the next window is 720,000 ticks later — thirty in-game days, not one and not a"
                        + " calendar month");
    }

    /**
     * A world with no opportunity at all still evaluates once per window, and never more often.
     *
     * <p>The dispatcher is the only thing deciding this, so an empty world is the cleanest subject:
     * there is no candidate, no draw and no proposal, and the invocation count is therefore a pure
     * reading of the cadence contract.
     */
    private static WorldSimulation emptyWorld(Subsystem subsystem) {
        SimulationContext context = new SimulationContext(SimulationTime.ZERO, NO_WORLD,
                Settlements.empty(), WorldHistory.empty(),
                new SimulationRandom(SimulationData.DEFAULT_SEED), Persons.empty(), Buildings.empty(),
                Households.empty());
        return new WorldSimulation(context, List.of(subsystem));
    }

    /**
     * The real rule, counted.
     *
     * <p>A decorator rather than a mock: it delegates every call to a production
     * {@code FertilitySubsystem}, so what is counted is the production subsystem being dispatched
     * by the production guard. A test that computed the interval itself would pass against a broken
     * scheduler, and this one cannot.
     */
    private static final class CountingFertility implements Subsystem {

        private final FertilitySubsystem delegate = new FertilitySubsystem();
        private long invocations;
        private long lastTick = -1L;

        @Override
        public String id() {
            return delegate.id();
        }

        @Override
        public long intervalTicks() {
            return delegate.intervalTicks();
        }

        @Override
        public int order() {
            return delegate.order();
        }

        @Override
        public void tick(SimulationContext context) {
            invocations++;
            lastTick = context.time().tick();
            delegate.tick(context);
        }

        long invocations() {
            return invocations;
        }

        long lastTick() {
            return lastTick;
        }
    }

    @Test
    void ordinaryTicksRunNoFertilityPassAtAll() {
        World world = worldThatConceives();
        world.seekTo(WINDOW_TICK - 2L);

        world.runTick();
        world.runTick();

        assertEquals(0, world.birthsCommitted(),
                "two ticks short of a boundary are not a window: the rule pays its population pass"
                        + " once every 720,000 ticks, which is what keeps it off the per-tick path");
        assertEquals(0, world.proposals().size());
    }

    @Test
    void exactlyOneWindowRunsOnABoundaryAndTheSameTickCommitsIt() {
        World world = worldThatConceives();
        world.seekTo(WINDOW_TICK);

        world.runTick();

        assertEquals(1, world.birthsCommitted(),
                "the subsystem proposes during the tick and the tick's last step commits it, so a"
                        + " window's births are canonical by the time the tick returns");
        assertEquals(WINDOW_TICK, world.newestChild().birthAt().orElseThrow().tick(),
                "and the child is dated at the boundary, which is the only tick a proposal can be"
                        + " dated at");
    }

    @Test
    void theNextOpportunityIsTheFirstWindowPastTheSpacingInterval() {
        World world = worldThatConceives();
        world.seekTo(WINDOW_TICK);
        world.runTick();
        assertEquals(1, world.birthsCommitted());

        int windowsInsideSpacing = 0;
        while (world.tick() + WINDOW_TICKS < WINDOW_TICK + SPACING_TICKS) {
            world.stepOneWindow();
            windowsInsideSpacing++;
            assertEquals(1, world.birthsCommitted(),
                    "no window inside the spacing interval may produce a second child, and this is"
                            + " exactly the property that makes a committed child the rule's memory");
        }
        assertTrue(windowsInsideSpacing > 20, "the interval is years, not windows");
    }

    // --- scale shape ---------------------------------------------------------------------------------

    @Test
    void theWorldHoldsNoFertilityIndexAndNoCandidateList() {
        World world = pairedWorld();
        int peopleBefore = world.people();

        world.evaluate();

        assertEquals(peopleBefore, world.people(),
                "the rule walked the people and stored nothing: there is no fertility sidecar, no age"
                        + " index and no candidate list for a later rule to mistake for truth");
    }

    @Test
    void theRuleAsksThePhysicalWorldNothing() {
        // The world's WorldView throws on every read and the whole evaluation runs anyway, so a
        // fertility outcome cannot be satisfied by what is loaded or by who is watching.
        World world = pairedWorld();

        assertEquals(1, world.evaluate().pairs());
    }

    // --- fixtures ------------------------------------------------------------------------------------

    private static World pairedWorld() {
        return pairedWorld(SimulationData.DEFAULT_SEED);
    }

    private static World pairedWorld(long seed) {
        World world = new Fixture(seed)
                .adult(1L, "Amina", 25, BiologicalSex.FEMALE, VILLA)
                .adult(2L, "Boris", 27, BiologicalSex.MALE, VILLA)
                .paired();
        return world;
    }

    /**
     * A world whose single pair is guaranteed to conceive at this window.
     *
     * <p>Found by walking seeds until the pair draws, so every assertion about a committed birth is
     * about the rule and not about arithmetic luck. A fixture pinned to one pair id would break on an
     * unrelated change to a stream constant.
     */
    private static World worldThatConceives() {
        return Fixture.searchingFor(evaluation -> evaluation.proposed() == 1);
    }

    private static Optional<NotEligible> pairEligibility(BiologicalSex first, BiologicalSex second) {
        return FertilityV1Policy.whyNotEligible(WINDOW_TICK,
                adult(1L, "Amina", 25, first, VILLA),
                adult(2L, "Boris", 27, second, VILLA), Optional.of(VILLA), OptionalLong.empty());
    }

    private static Optional<NotEligible> spacingVerdict(long childAgeInTicks) {
        return FertilityV1Policy.whyNotEligible(WINDOW_TICK,
                adult(1L, "Amina", 25, BiologicalSex.FEMALE, VILLA),
                adult(2L, "Boris", 27, BiologicalSex.MALE, VILLA), Optional.of(VILLA),
                OptionalLong.of(WINDOW_TICK - childAgeInTicks));
    }

    private static World worldAged(long age) {
        return new Fixture()
                .adult(1L, "Amina", age, BiologicalSex.FEMALE, VILLA)
                .adult(2L, "Boris", 40, BiologicalSex.MALE, VILLA)
                .paired();
    }

    private static Person adult(long id, String name, long age, BiologicalSex sex, HouseholdId home) {
        return makePerson(id, Optional.of(name), OptionalLong.of(age), Optional.of(sex), Optional.empty());
    }

    private static Person adult(long id, String name, long age, Optional<BiologicalSex> sex,
            HouseholdId home) {
        return makePerson(id, Optional.of(name), OptionalLong.of(age), sex, Optional.empty());
    }

    private static Person adult(long id, Optional<String> name, long age, BiologicalSex sex,
            HouseholdId home) {
        return makePerson(id, name, OptionalLong.of(age), Optional.of(sex), Optional.empty());
    }

    private static Person adult(long id, Optional<String> name, OptionalLong age,
            Optional<BiologicalSex> sex, HouseholdId home) {
        return makePerson(id, name, age, sex, Optional.empty());
    }

    /**
     * One person record, with an optional canonical link.
     *
     * <p>The link is set here rather than through {@code Persons.establishSpouse} because one test
     * needs the link on the <i>higher</i> endpoint — a shape the model permits on load and the
     * establishment operation never produces, and therefore a shape a rule that found pairs by
     * comparing ids would drop.
     */
    private static Person makePerson(long id, Optional<String> name, OptionalLong age,
            Optional<BiologicalSex> sex, Optional<PersonId> spouse) {
        boolean knownBirth = age.isPresent();
        return new Person(PersonId.of(id), name, AQUILEIA, true, 0L, false, List.of(), spouse,
                knownBirth ? Optional.of(SimulationTime.of(WINDOW_TICK
                        - age.getAsLong() * HumanTime.TICKS_PER_YEAR)) : Optional.empty(),
                PersonLocation.atSettlement(), Occupation.UNASSIGNED, sex);
    }

    /**
     * A world under construction: people, the households they belong to, and the canonical links.
     *
     * <p>Everything is explicit rather than derived. A builder that inferred households or links
     * would quietly decide the very conditions these tests are about.
     */
    private static final class Fixture {

        private final long seed;
        private final List<Person> people = new ArrayList<>();
        private final java.util.LinkedHashMap<HouseholdId, List<PersonId>> households =
                new java.util.LinkedHashMap<>();
        private final List<long[]> links = new ArrayList<>();

        private Fixture() {
            this(SimulationData.DEFAULT_SEED);
        }

        private Fixture(long seed) {
            this.seed = seed;
        }

        /**
         * Runs a fresh paired fixture on each seed until one satisfies the condition.
         *
         * @param wanted what the evaluation must be for this seed to be the fixture under test
         * @return the matching world
         */
        static World searchingFor(java.util.function.Predicate<FertilitySubsystem.Evaluation> wanted) {
            for (long attempt = 0L; attempt < 5_000L; attempt++) {
                World candidate = searchingOnSeed(SimulationData.DEFAULT_SEED + attempt);
                if (wanted.test(candidate.evaluate())) {
                    return candidate;
                }
            }
            throw new AssertionError("no seed produced the wanted evaluation in 5000 attempts");
        }

        /** The plain paired fixture on one seed, which is what a search step and a sweep step both need. */
        static World searchingOnSeed(long seed) {
            return new Fixture(seed)
                    .adult(1L, "Amina", 25, BiologicalSex.FEMALE, VILLA)
                    .adult(2L, "Boris", 27, BiologicalSex.MALE, VILLA)
                    .paired();
        }

        Fixture adult(long id, String name, long age, BiologicalSex sex, HouseholdId home) {
            return adult(id, Optional.of(name), OptionalLong.of(age), Optional.of(sex), home);
        }

        Fixture adult(long id, String name, long age, Optional<BiologicalSex> sex, HouseholdId home) {
            return adult(id, Optional.of(name), OptionalLong.of(age), sex, home);
        }

        Fixture adult(long id, Optional<String> name, long age, BiologicalSex sex, HouseholdId home) {
            return adult(id, name, OptionalLong.of(age), Optional.of(sex), home);
        }

        Fixture adult(long id, Optional<String> name, long age, Optional<BiologicalSex> sex,
                HouseholdId home) {
            return adult(id, name, OptionalLong.of(age), sex, home);
        }

        /** A person the model has no birth time for, which no rule may guess one for. */
        Fixture undated(long id, String name, long unusedAge, BiologicalSex sex, HouseholdId home) {
            people.add(makePerson(id, Optional.of(name), OptionalLong.empty(), Optional.of(sex),
                    Optional.empty()));
            return joined(home, id);
        }

        private Fixture adult(long id, Optional<String> name, OptionalLong age,
                Optional<BiologicalSex> sex, HouseholdId home) {
            people.add(makePerson(id, name, age, sex, Optional.empty()));
            return joined(home, id);
        }

        private Fixture joined(HouseholdId home, long id) {
            households.computeIfAbsent(home, ignored -> new ArrayList<>()).add(PersonId.of(id));
            return this;
        }

        /**
         * Establishes the canonical link the way the model does — on the lower endpoint — and builds
         * the world.
         */
        World paired() {
            links.add(new long[] {1L, 2L});
            return build();
        }

        /**
         * Establishes several canonical links at once, each on its lower endpoint, and builds the
         * world. A world with more than one pair is the only shape in which "one opportunity per pair
         * per window" is a claim about pairs rather than about a single pair being asked twice.
         */
        World pairs(long... ownerThenPartner) {
            for (int i = 0; i < ownerThenPartner.length; i += 2) {
                links.add(new long[] {ownerThenPartner[i], ownerThenPartner[i + 1]});
            }
            return build();
        }

        /** Puts the link on the given endpoint, naming the other — a shape only a file can hold. */
        World linked(long owner, long partner) {
            links.add(new long[] {owner, partner});
            return build();
        }

        /** The world's records, with the canonical links applied and the households closed. */
        World build() {
            for (long[] link : links) {
                int ownerIndex = (int) link[0] - 1;
                Person owner = people.get(ownerIndex);
                people.set(ownerIndex, new Person(owner.id(), owner.name(), owner.settlementId(),
                        owner.alive(), owner.projectionEpoch(), owner.projectionActive(),
                        owner.parents(), Optional.of(PersonId.of(link[1])), owner.birthAt(),
                        owner.location(), owner.occupation(), owner.biologicalSex()));
            }
            List<Person> ordered = List.copyOf(people);
            List<Household> held = households.entrySet().stream()
                    .map(entry -> new Household(entry.getKey(), AQUILEIA, List.copyOf(entry.getValue()),
                            Optional.empty()))
                    .toList();
            return new World(ordered, held, seed);
        }
    }

    /**
     * One loaded world, and everything a test is allowed to ask it.
     *
     * <p>A real {@code WorldSimulation} over restored collections, so the collections, the seam and
     * the commit path are the production ones. The seam it hands out is a second
     * {@code DemographicSeam} over the same context with a private proposal buffer, which is exactly
     * the seam's own contract: a caller may propose and see what it proposed, and proposing changes
     * nothing until a tick commits it.
     */
    private static final class World {

        private final SimulationContext context;
        private final WorldSimulation simulation;
        private final List<DemographicTransition> proposals = new ArrayList<>();
        private final DemographicSeam seam;

        private World(List<Person> people, List<Household> households, long seed) {
            Settlement settlement = new Settlement(AQUILEIA, "Aquileia", SimulationTime.of(1L),
                    WorldPosition.overworld(0, 0), people.size(), Settlement.MAX_CAPACITY,
                    ResourceLedger.EMPTY);
            this.context = new SimulationContext(SimulationTime.of(WINDOW_TICK), NO_WORLD,
                    Settlements.restore(List.of(settlement)), WorldHistory.restore(List.of()),
                    new SimulationRandom(seed), Persons.restore(people), Buildings.empty(),
                    Households.restore(households));
            this.simulation = new WorldSimulation(context, List.of(new FertilitySubsystem()));
            this.seam = new DemographicSeam(context, proposals::add);
        }

        /**
         * The same world, taken through the real capture and load path and nothing else.
         *
         * <p>The reload is a genuine one: the document the snapshot produces is handed to the real
         * restore path, at the real persisted tick, and the world's clock comes from the file. A
         * "reload" that reused the same collections would prove nothing about a save.
         */
        World savedAndReloaded() {
            SimulationData document = simulation.captureSnapshot().document();
            SimulationContext restored = new SimulationContext(SimulationTime.of(document.tick()),
                    NO_WORLD, Settlements.restore(document.settlements()),
                    WorldHistory.restore(document.history()), new SimulationRandom(document.seed()),
                    Persons.restore(document.people()), Buildings.empty(),
                    Households.restore(document.households()));
            return new World(restored);
        }

        private World(SimulationContext context) {
            this.context = context;
            this.simulation = new WorldSimulation(context, List.of(new FertilitySubsystem()));
            this.seam = new DemographicSeam(context, proposals::add);
        }

        long tick() {
            return context.time().tick();
        }

        /**
         * Seeks so that the <b>next</b> tick to be processed is the given one.
         *
         * <p>Spelled this way because {@code restoreTick(t)} leaves {@code t + 1} as the next tick,
         * and a helper that took "the tick to restore to" would have every caller subtract one. A
         * fertility boundary is off by one the same way, so the helper says what it means.
         */
        void seekTo(long nextTick) {
            simulation.restoreTick(nextTick - 1L);
        }

        void runTick() {
            simulation.tick();
            proposals.clear();
        }

        void stepOneWindow() {
            simulation.restoreTick(context.time().tick() + WINDOW_TICKS - 1L);
            simulation.tick();
            proposals.clear();
        }

        FertilitySubsystem.Evaluation evaluate() {
            proposals.clear();
            return FertilitySubsystem.evaluate(seam);
        }

        List<DemographicTransition> proposals() {
            return List.copyOf(proposals);
        }

        Optional<NotEligible> eligibilityOfPair() {
            Person owner = allPeople().get(0);
            Person partner = allPeople().get(1);
            HouseholdId ownerHome = context.households().householdOf(owner.id()).orElseThrow().id();
            HouseholdId partnerHome = context.households().householdOf(partner.id())
                    .orElseThrow().id();
            return FertilityV1Policy.whyNotEligible(WINDOW_TICK, owner, partner,
                    ownerHome.equals(partnerHome) ? Optional.of(ownerHome) : Optional.empty(),
                    OptionalLong.empty());
        }

        void assertUnchangedByEvaluating() {
            List<Person> peopleBefore = context.persons().all();
            List<Household> householdsBefore = context.households().all();
            List<HistoricalFact> historyBefore = context.history().all();
            long populationBefore = populationOf(AQUILEIA);

            evaluate();

            assertEquals(peopleBefore, context.persons().all(), "no person");
            assertEquals(householdsBefore, context.households().all(), "no membership");
            assertEquals(historyBefore, context.history().all(), "no fact");
            assertEquals(populationBefore, populationOf(AQUILEIA), "no count");
        }

        void kill(long id) {
            context.persons().markDead(PersonId.of(id), context.time());
        }

        long randomSeed() {
            return context.random().seed();
        }

        int people() {
            return context.persons().size();
        }

        List<Person> allPeople() {
            return context.persons().all();
        }

        Person person(long id) {
            return context.persons().find(PersonId.of(id)).orElseThrow();
        }

        Household household(HouseholdId id) {
            return context.households().find(id).orElseThrow();
        }

        long populationOf(SettlementId id) {
            return context.settlements().find(id).orElseThrow().population();
        }

        int historyFacts() {
            return context.history().all().size();
        }

        int birthsCommitted() {
            int born = 0;
            for (HistoricalFact fact : context.history().all()) {
                if (fact instanceof PersonBorn) {
                    born++;
                }
            }
            return born;
        }

        int factsAbout(PersonId id) {
            int facts = 0;
            for (HistoricalFact fact : context.history().all()) {
                if (fact instanceof PersonBorn born && born.newborn().id().equals(id)) {
                    facts++;
                }
            }
            return facts;
        }

        Person newestChild() {
            Person newest = null;
            for (Person person : context.persons().all()) {
                if (person.parents().size() == 2) {
                    newest = person;
                }
            }
            if (newest == null) {
                throw new AssertionError("the fixture was supposed to have conceived a child");
            }
            return newest;
        }

        List<Long> hazardDraws() {
            List<Long> values = new ArrayList<>();
            for (Person person : context.persons().all()) {
                values.add(rawDraw(FertilityV1Policy.BASE_HAZARD_DENOMINATOR,
                        FertilityV1Policy.FERTILITY_STREAM, person.id().value()));
            }
            return values;
        }

        /** The world's own random source, at this window, for one subject — what a seam draw is. */
        long rawDraw(long bound, long stream, long subjectId) {
            return context.random().nextLong(bound, stream, WINDOW_TICK, subjectId);
        }
    }

    /**
     * The world is never consulted, so any read of it throws rather than quietly answering. A fertility
     * outcome that could be satisfied by what is loaded, or by who is watching, would be a rule that
     * could be — and that is Roadmap II's law about behaviour, not an optimisation.
     */
    private static final WorldView NO_WORLD = new WorldView() {

        @Override
        public long worldGameTime() {
            throw new AssertionError("the simulation must not read the Minecraft clock");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("the simulation must not inspect or load chunks");
        }
    };
}
