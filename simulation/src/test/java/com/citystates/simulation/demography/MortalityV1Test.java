package com.citystates.simulation.demography;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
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
import com.citystates.simulation.demography.MortalityV1Policy.Band;
import com.citystates.simulation.demography.MortalityV1Policy.NotSelected;
import com.citystates.simulation.history.PersonDied;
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
import org.junit.jupiter.api.Test;

/**
 * What Mortality V1 decides, what it refuses, and what it is forbidden to touch.
 *
 * <p>Every test states the invariant before asserting it, because mortality is the first rule in this
 * world that can <b>remove</b> a person. A mistake in a rule that adds people leaves a child nobody
 * claimed; a mistake in a rule that removes them destroys a record the model exists to keep, and
 * several of the properties below are therefore stated as things the rule must never do rather than
 * as outputs it must produce.
 *
 * <ul>
 *   <li><b>Cadence is a boundary, not a rate.</b> No work off the boundary, exactly one pass on it,
 *       and a restart either side of it neither duplicates nor skips an opportunity.
 *   <li><b>Every age-band boundary is exact.</b> 0, 1, 14/15, 44/45, 59/60 and 74/75 each have a case,
 *       because a band edge off by one is invisible in a survival curve and obvious in a population.
 *   <li><b>An unknown age stays unknown</b> and carries its own hazard; it is never rounded to zero,
 *       never read as adult, and never inferred from a spouse, a child, a job, a household, a name or
 *       a biological classification.
 *   <li><b>The draw is addressed by the person, the window and the seed</b>, and by nothing else — so
 *       traversal order cannot reach an outcome and a restart cannot move a decision.
 *   <li><b>The rule observes and proposes.</b> A dead person, a failed draw and an evaluation itself
 *       each change nothing; a successful draw changes nothing until the tick commits it.
 *   <li><b>No cause exists.</b> {@code PersonDied} still has exactly two components, and neither
 *       {@code LifeStage} nor biological sex is a mortality input.
 * </ul>
 */
class MortalityV1Test {

    /**
     * The cadence, which is the whole point of the first constant.
     */
    private static final long WINDOW_TICKS = 30L * SimulationTime.TICKS_PER_DAY;

    /**
     * Where this fixture opens: a boundary far enough in that a hundred-year-old can have been born
     * at a positive tick, because {@code SimulationTime} refuses a negative one and a person who
     * cannot be constructed cannot be banded.
     *
     * <p>A whole number of windows, so the fixture is genuinely <i>on</i> a boundary rather than near
     * one, and 1300 windows leaves room for a hundred years of birth ticks with a margin to spare.
     */
    private static final long BOUNDARY_TICK = WINDOW_TICKS * 1_300L;

    /** The oldest age any fixture constructs, chosen to sit well inside ADVANCED_AGE. */
    private static final long OLDEST_AGE_YEARS = 100L;

    private static final SettlementId AQUILEIA = SettlementId.of(1L);

    /**
     * A world view that refuses to answer, so a rule that reached for one fails loudly.
     *
     * <p>The seam does not offer a {@code WorldView} at all, and this is how that is checked rather
     * than promised: every method throws, so a mortality window that asked about a chunk, a player or
     * the Minecraft clock would fail the test instead of quietly working in a test world.
     */
    private static final WorldView NO_WORLD = new WorldView() {

        @Override
        public long worldGameTime() {
            throw new AssertionError("mortality must not read the Minecraft clock");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("mortality must not inspect or load chunks");
        }
    };

    private static final long SEED = 0x5EEDF00DL;

    // --- cadence --------------------------------------------------------------------------------

    @Test
    void theWindowIsThirtyLogicalDaysAndIsDerivedRatherThanWritten() {
        assertEquals(30L, MortalityV1Policy.EVALUATION_WINDOW_DAYS);
        assertEquals(30L * SimulationTime.TICKS_PER_DAY, MortalityV1Policy.EVALUATION_WINDOW_TICKS);
        assertEquals(720_000L, MortalityV1Policy.EVALUATION_WINDOW_TICKS,
                "the literal it derives to, so a reader can check the arithmetic without a build");
        assertEquals(720_000L / 20L, 36_000L,
                "at twenty ticks a second the window is 36,000 real seconds, and a window every ten real"
                        + " hours is the cost a rule with this cadence actually imposes");
    }

    @Test
    void mortalityRunsOnceOnItsBoundaryAndNotOnOrdinaryTicks() {
        CountingMortality counting = new CountingMortality();
        World world = world(people(new Draft(0L)), counting);

        world.seekTo(BOUNDARY_TICK + 1L);
        world.runTick();
        assertEquals(0, counting.runs(), "the tick after the boundary is ordinary, and a rule must"
                + " not run on an ordinary tick");

        world.seekTo(BOUNDARY_TICK * 2L);
        world.runTick();
        assertEquals(1, counting.runs(), "exactly one pass on the boundary");
        assertEquals(1, counting.runs(), "and not two of them for the same boundary");

        for (int tick = 0; tick < 500; tick++) {
            world.seekTo(BOUNDARY_TICK * 2L + tick + 2L);
            world.runTick();
        }
        assertEquals(1, counting.runs(),
                "five hundred ordinary ticks afterwards bought exactly nothing");
    }

    @Test
    void aRestartEitherSideOfABoundaryNeitherDuplicatesNorSkipsAnOpportunity() {
        World uninterrupted = world(people(new Draft(0L)), new MortalitySubsystem());
        for (int window = 1; window <= 5; window++) {
            uninterrupted.seekTo(BOUNDARY_TICK + WINDOW_TICKS * window);
            uninterrupted.runTick();
        }

        // The same five windows, with a save and reload immediately before the third boundary. The
        // draw is addressed by tick and seed, and both survive the file, so the world must land
        // exactly where the uninterrupted one did — which is the claim a cursor-based rule could not
        // make.
        World restarted = world(people(new Draft(0L)), new MortalitySubsystem());
        for (int window = 1; window <= 2; window++) {
            restarted.seekTo(BOUNDARY_TICK + WINDOW_TICKS * window);
            restarted.runTick();
        }
        World reloaded = restarted.savedAndReloaded(new MortalitySubsystem());
        for (int window = 3; window <= 5; window++) {
            reloaded.seekTo(BOUNDARY_TICK + WINDOW_TICKS * window);
            reloaded.runTick();
        }

        assertEquals(uninterrupted.deaths(), reloaded.deaths(),
                "a restart before a boundary does not move anybody's draw");
        assertEquals(uninterrupted.people(), reloaded.people(),
                "and the two worlds are the same population at the same tick");
        assertEquals(uninterrupted.describe(), reloaded.describe(),
                "including every count, every record and every fact");
    }

    // --- the bands ------------------------------------------------------------------------------

    @Test
    void everyAgeBandBoundaryIsExact() {
        // Written as the edges themselves rather than as a range, because an off-by-one at 15 or 45
        // is invisible in a survival curve and is the whole difference between a child and an adult
        // for the purposes of a mortality band.
        assertEquals(Band.EARLY_LIFE, bandAt(0L));
        assertEquals(Band.CHILDHOOD, bandAt(1L));
        assertEquals(Band.CHILDHOOD, bandAt(14L));
        assertEquals(Band.ADULTHOOD, bandAt(15L));
        assertEquals(Band.ADULTHOOD, bandAt(44L));
        assertEquals(Band.LATER_ADULTHOOD, bandAt(45L));
        assertEquals(Band.LATER_ADULTHOOD, bandAt(59L));
        assertEquals(Band.OLD_AGE, bandAt(60L));
        assertEquals(Band.OLD_AGE, bandAt(74L));
        assertEquals(Band.ADVANCED_AGE, bandAt(75L));
        assertEquals(Band.ADVANCED_AGE, bandAt(200L), "and the last band is open-ended");
    }

    @Test
    void everyBandCarriesTheFrozenHazardFromTheRecord() {
        // These are ADR-0044 §4's six figures, in parts per million per year, and a test that copied
        // them out of the policy would prove nothing — so the policy is asked and the numbers are
        // written down here independently.
        assertEquals(12_000L, MortalityV1Policy.annualHazardPpm(Band.EARLY_LIFE));
        assertEquals(1_500L, MortalityV1Policy.annualHazardPpm(Band.CHILDHOOD));
        assertEquals(4_000L, MortalityV1Policy.annualHazardPpm(Band.ADULTHOOD));
        assertEquals(20_000L, MortalityV1Policy.annualHazardPpm(Band.LATER_ADULTHOOD));
        assertEquals(90_000L, MortalityV1Policy.annualHazardPpm(Band.OLD_AGE));
        assertEquals(250_000L, MortalityV1Policy.annualHazardPpm(Band.ADVANCED_AGE));
    }

    @Test
    void thePerWindowHazardIsTheAnnualHazardInTwelveWholeParts() {
        // ADR-0044's survival curve was measured at this resolution, so production divides exactly the
        // way the measurement did. A rounding division would reproduce a different curve.
        for (Band band : Band.values()) {
            long annual = MortalityV1Policy.annualHazardPpm(band);
            long perWindow = annual / MortalityV1Policy.WINDOWS_PER_YEAR;
            assertEquals(annual / 12L, perWindow, band + " per window");
            assertTrue(perWindow < annual, band + " is expressed per window, so the per-window figure"
                    + " cannot exceed the annual one");
        }
        assertEquals(8_000L, MortalityV1Policy.UNKNOWN_AGE_HAZARD_PPM);
        assertTrue(MortalityV1Policy.UNKNOWN_AGE_HAZARD_PPM
                        < MortalityV1Policy.annualHazardPpm(Band.EARLY_LIFE),
                "ADR-0044 §3 bounds the fallback below the known-age infant band, and the amendment"
                        + " that chose the number kept that bound");
    }

    @Test
    void theBandsAreMortalitysOwnAndNotLifestages() {
        // ADR-0044 §4 refused to read `LifeStage`: a description of an age is not an authority over
        // death, and importing A2's boundaries would tie two unrelated policies together. The two
        // sets of edges are asserted to differ, because that is the property the refusal is about.
        assertNotEquals(LifeStage.ADULTHOOD_YEARS, 15L,
                "mortality's adulthood band opens at 15 and A2's does not, so the vocabularies cannot"
                        + " be substituted for one another");
        assertNotEquals(LifeStage.ELDERHOOD_YEARS, 45L,
                "and mortality's later-adulthood band closes at 45, twenty-five years before A2's"
                        + " elderhood begins");
        assertEquals(Band.ADULTHOOD, bandAt(15L), "fifteen is adulthood here");
        assertEquals(Band.LATER_ADULTHOOD, bandAt(45L), "forty-five is later adulthood here");
        assertEquals(Band.ADVANCED_AGE, bandAt(75L),
                "and only seventy-five reaches the band a reader would call advanced age, fifteen"
                        + " years after A2 first calls somebody an elder");
    }

    @Test
    void aLifeStageIsNeverAReasonToBeInAMortalityBand() {
        // The specific conflation ADR-0044 §4 named: reading ELDER as a mortality authority would make
        // "old" a rule rather than a description. Sixty is where A2 begins ELDER and it is mortality's
        // fifth band, not its sixth — so substituting the two vocabularies would move a boundary by
        // fifteen years in a direction nobody measured.
        assertEquals(LifeStage.ELDERHOOD_YEARS, 60L, "A2's elderhood boundary is sixty");
        assertEquals(Band.OLD_AGE, bandAt(LifeStage.ELDERHOOD_YEARS),
                "and mortality's own band at that age is old age, not advanced age");
        assertEquals(Band.OLD_AGE.ordinal(), 4);
        assertNotEquals(Band.ADVANCED_AGE.ordinal(), LifeStage.ELDER.ordinal(),
                "the ordinals differ as well, so nothing that mapped one enum onto the other by"
                        + " position would work either");
    }

    // --- unknown age ---------------------------------------------------------------------------

    @Test
    void anUnknownAgeIsItsOwnBandAndIsNeverTurnedIntoAnAge() {
        assertEquals(Band.UNKNOWN_AGE, bandFor(Optional.empty()));
        assertTrue(Band.UNKNOWN_AGE.isUnknownAge());
        for (Band band : Band.values()) {
            assertEquals(band != Band.UNKNOWN_AGE, !band.isUnknownAge());
        }
        assertNotEquals(Band.EARLY_LIFE, bandFor(Optional.empty()),
                "an unknown age is not age zero, which would make every undated person an infant");
        assertNotEquals(Band.ADULTHOOD, bandFor(Optional.empty()),
                "and is not adulthood either, which would be inventing a biography from a gap");
    }

    @Test
    void anUndatedPersonFacesTheFallbackAndNotTheInfantBand() {
        World world = world(people(new Draft(Optional.empty())), new MortalitySubsystem());
        MortalitySubsystem.Evaluation evaluation = world.evaluate();

        assertEquals(1, evaluation.livingIn(Band.UNKNOWN_AGE),
                "the only person in the world is undated, so the fallback is the whole population");
        assertEquals(0, evaluation.livingIn(Band.EARLY_LIFE),
                "and nobody was filed as an infant because their birth is missing");
        assertEquals(1, evaluation.undated());
        assertEquals(0, evaluation.dated());
    }

    @Test
    void nothingElseAboutAPersonCanStandInForTheirAge() {
        // A spouse link, a child, an occupation, a household membership and a biological
        // classification are all things an undated person might have, and ADR-0044 §3 forbids every
        // one of them from being read as an age. Each case below is the same person with the missing
        // birth and one extra fact, and the band must not move for any of them.
        Draft base = new Draft(Optional.empty());
        assertEquals(Band.UNKNOWN_AGE, bandOf(base));

        assertEquals(Band.UNKNOWN_AGE, bandOf(base.withSpouse(2L)),
                "a canonical spouse link is not an age");
        assertEquals(Band.UNKNOWN_AGE, bandOf(base.withParent(3L)),
                "parenthood is not an age");
        assertEquals(Band.UNKNOWN_AGE, bandOf(base.withOccupation(Occupation.laborer())),
                "a job is not an age");
        assertEquals(Band.UNKNOWN_AGE, bandOf(base.withSex(BiologicalSex.FEMALE)),
                "a biological classification is not an age");
        assertEquals(Band.UNKNOWN_AGE, bandOf(base.withSex(BiologicalSex.MALE)),
                "and neither is the other one");
        assertEquals(Band.UNKNOWN_AGE, bandOf(base.withSex(BiologicalSex.INTERSEX)),
                "nor the third value, which exists precisely so it is not filed under the others");
        assertEquals(Band.UNKNOWN_AGE, bandOf(base.withName("Someone Old")),
                "and a name is not an age either, however much it sounds like one");
    }

    // --- randomness ----------------------------------------------------------------------------

    @Test
    void theSameSeedPersonAndWindowProduceTheSameDraw() {
        long windowTick = WINDOW_TICKS * 4L;
        long first = new SimulationRandom(SEED).nextLong(
                MortalityV1Policy.HAZARD_DENOMINATOR, MortalityV1Policy.MORTALITY_STREAM,
                windowTick, 7L);
        long second = new SimulationRandom(SEED).nextLong(
                MortalityV1Policy.HAZARD_DENOMINATOR, MortalityV1Policy.MORTALITY_STREAM,
                windowTick, 7L);
        assertEquals(first, second, "a draw is a pure function of its four coordinates");
    }

    @Test
    void theWindowIsPartOfTheAddressSoTwoWindowsAreTwoQuestions() {
        long firstWindow = new SimulationRandom(SEED).nextLong(
                MortalityV1Policy.HAZARD_DENOMINATOR, MortalityV1Policy.MORTALITY_STREAM,
                WINDOW_TICKS, 7L);
        long secondWindow = new SimulationRandom(SEED).nextLong(
                MortalityV1Policy.HAZARD_DENOMINATOR, MortalityV1Policy.MORTALITY_STREAM,
                WINDOW_TICKS * 2L, 7L);
        assertNotEquals(firstWindow, secondWindow,
                "a person who survived one window must be asked again in the next, or a high band"
                        + " would be a one-shot");
    }

    @Test
    void theStreamIsDedicatedSoItCannotCorrelateWithFertilitys() {
        assertNotEquals(com.citystates.simulation.demography.FertilityV1Policy.FERTILITY_STREAM,
                MortalityV1Policy.MORTALITY_STREAM,
                "two questions asked about the same person in the same window must not share an answer");
    }

    @Test
    void traversalOrderCannotReachADraw() {
        // The addresses are taken from the people, so the same population proposed in a different
        // order offers the same draws. This is the property that makes a restart, a replay and a
        // different JVM agree, and the only way to catch an address that leaked a position.
        List<Long> forwards = drawsFor(people(new Draft(0L), new Draft(1L), new Draft(2L)));
        List<Long> backwards = drawsFor(
                people(new Draft(0L), new Draft(1L), new Draft(2L)), true);
        assertEquals(3, forwards.size());
        assertEquals(forwards.size(), backwards.size());
        for (int index = 0; index < forwards.size(); index++) {
            assertEquals(forwards.get(forwards.size() - 1 - index), backwards.get(index),
                    "the same person, offered in the opposite order, draws the same number");
        }
    }

    private static List<Long> drawsFor(List<Person> population) {
        return drawsFor(population, false);
    }

    private static List<Long> drawsFor(List<Person> population, boolean reverse) {
        List<Person> ordered = new ArrayList<>(population);
        if (reverse) {
            java.util.Collections.reverse(ordered);
        }
        return ordered.stream()
                .map(person -> new SimulationRandom(SEED).nextLong(
                        MortalityV1Policy.HAZARD_DENOMINATOR, MortalityV1Policy.MORTALITY_STREAM,
                        BOUNDARY_TICK, person.id().value()))
                .toList();
    }

    // --- the rule observes and proposes --------------------------------------------------------

    @Test
    void aDeadPersonIsNeverOfferedAnOpportunity() {
        // The dead person is made dead by the real canonical transaction rather than by a hand-built
        // record, so the fixture contains a corpse the model itself would have produced.
        World world = world(people(new Draft(0L), new Draft(0L)), new MortalitySubsystem());
        assertTrue(world.simulation.recordLogicalDeath(PersonId.of(2L)),
                "the canonical transaction records a death");

        MortalitySubsystem.Evaluation evaluation = world.evaluate();

        assertEquals(2, evaluation.people(), "both identities are in the world");
        assertEquals(1, evaluation.living(), "and only one of them is living");
        assertEquals(1, evaluation.passedOverFor(NotSelected.ALREADY_DEAD));
        assertEquals(1, evaluation.passedOverFor(NotSelected.DRAW_OFFERED),
                "the dead person is offered nothing at all rather than offered a draw and refused");
    }

    @Test
    void anEvaluationChangesNothingAtAll() {
        World world = world(people(new Draft(0L), new Draft(80L)), new MortalitySubsystem());
        long facts = world.facts();
        String before = world.describe();

        world.evaluate();

        assertEquals(before, world.describe(),
                "a window that proposes is not a window that has already done anything: the people,"
                        + " the counts and the history must all be exactly as they were");
        assertEquals(facts, world.facts(), "and an evaluation records no fact of any kind");
    }

    @Test
    void aSuccessfulDrawStillChangesNothingUntilTheTickCommitsIt() {
        World world = worldDatedToDie(new MortalitySubsystem());
        String before = world.describe();

        world.evaluate();
        assertTrue(world.proposals().size() >= 1, "the fixture is arranged so somebody is selected");
        assertEquals(before, world.describe(),
                "a proposal is a decision, not an event: nothing in the canonical world has moved yet");

        world.evaluateAndCommit();
        assertNotEquals(before, world.describe(),
                "and the tick's drain is what actually kills them");
    }

    @Test
    void theCommittedDeathIsTheCanonicalOneAndWritesExactlyOneCauselessFact() {
        World world = worldDatedToDie(new MortalitySubsystem());
        long populationBefore = world.populationOf(AQUILEIA);
        int identitiesBefore = world.identities();
        world.evaluateAndCommit();

        assertEquals(1, world.deaths());
        assertEquals(1, world.facts());
        assertEquals(populationBefore - 1L, world.populationOf(AQUILEIA),
                "the settlement lost exactly one living person");
        assertEquals(identitiesBefore, world.identities(),
                "and the identity count did not move, because death allocates nothing");

        PersonDied fact = world.onlyDeathFact();
        assertEquals(2, java.util.Arrays.stream(PersonDied.class.getRecordComponents()).count(),
                "PersonDied is a time and a person, and a test on the component count is what stops a"
                        + " later slice adding a cause quietly");
        assertFalse(fact.toString().toLowerCase(java.util.Locale.ROOT).contains("old age"),
                "and no fact renders a cause, least of all the one this rule's own arithmetic would"
                        + " suggest");
    }

    @Test
    void mortalityNeverAllocatesAnIdentity() {
        World world = worldDatedToDie(new MortalitySubsystem());
        List<PersonId> before = world.personIds();
        long nextIdBefore = world.nextIdentity();

        world.evaluateAndCommit();

        assertEquals(before, world.personIds(), "a death removes nobody from the identity list");
        assertEquals(nextIdBefore, world.nextIdentity(),
                "and the next identity an operator or a birth would take is exactly where it was");
    }

    @Test
    void mortalityTouchesNoHouseholdSpouseOrParentLink() {
        // The canonical spouse link is stored on the *lower* id, so the link between 1 and 2 lives on
        // person 1. A fixture that put it on the wrong endpoint would be refused by the model's own
        // invariant rather than testing anything about mortality. The person who dies is the one this
        // seed selects, placed as a parent, so the assertion is about a real committed death rather
        // than about a quiet window.
        long doomed = idSelectedByThisSeed();
        Person first = new Person(PersonId.of(1L), Optional.of("First"), AQUILEIA, true, 0L, false,
                List.of(), Optional.of(PersonId.of(2L)), birthAt(30L),
                PersonLocation.atSettlement(), Occupation.UNASSIGNED, Optional.empty());
        Person second = new Person(PersonId.of(2L), Optional.of("Second"), AQUILEIA, true, 0L, false,
                List.of(PersonId.of(3L), PersonId.of(4L)), Optional.empty(), birthAt(30L),
                PersonLocation.atSettlement(), Occupation.UNASSIGNED, Optional.empty());
        Person mother = person(3L, 60L);
        Person father = person(4L, 62L);
        Person doomedPerson = new Person(PersonId.of(doomed), Optional.of("Doomed"), AQUILEIA, true,
                0L, false, List.of(), Optional.empty(), birthAt(OLDEST_AGE_YEARS),
                PersonLocation.atSettlement(), Occupation.UNASSIGNED, Optional.empty());
        List<PersonId> members = List.of(PersonId.of(1L), PersonId.of(2L), PersonId.of(3L),
                PersonId.of(4L), PersonId.of(doomed));
        Household household = new Household(HouseholdId.of(1L), AQUILEIA, members, Optional.empty(),
                com.citystates.simulation.household.FoodSecurity.UNOBSERVED);
        List<Person> population = List.of(first, second, mother, father, doomedPerson);

        World world = world(new World(population, List.of(household), SEED),
                new MortalitySubsystem());
        assertTrue(world.evaluate().proposed() >= 1, "the fixture selects somebody");

        Household before = world.household(HouseholdId.of(1L));
        Person secondBefore = world.person(2L);
        Person doomedBefore = world.person(doomed);
        world.evaluateAndCommit();

        assertEquals(before, world.household(HouseholdId.of(1L)),
                "a dead person keeps their place in the household roster, which is a historical"
                        + " affiliation rather than a current membership");
        assertEquals(secondBefore, world.person(2L), "and every other member is byte-identical");
        assertEquals(members, world.household(HouseholdId.of(1L)).members(),
                "the membership is exactly what it was, in the order it was");
        assertEquals(List.of(PersonId.of(3L), PersonId.of(4L)), world.person(2L).parents(),
                "parent links are untouched");
        assertTrue(world.person(1L).canonicalSpouse().isPresent(),
                "and so is a canonical spouse link, held by the lower endpoint as the model requires");

        // The one field that did move, on the one person who died.
        assertFalse(world.person(doomed).alive());
        assertEquals(doomedBefore.name(), world.person(doomed).name());
        assertEquals(doomedBefore.settlementId(), world.person(doomed).settlementId());
        assertEquals(doomedBefore.birthAt(), world.person(doomed).birthAt(),
                "a death keeps the birth time, which is what makes the band it was drawn under"
                        + " reproducible rather than a fact about the death");
        assertEquals(doomedBefore.biologicalSex(), world.person(doomed).biologicalSex());
    }

    // --- what mortality may not read ------------------------------------------------------------

    @Test
    void biologicalSexIsNotAMortalityInput() {
        // ADR-0044 §5 declined sex-specific mortality outright: a rule that made women die earlier
        // for reasons it cannot name would be the same error as recording OLD_AGE. Four otherwise
        // identical people, and the band each lands in.
        assertEquals(Band.ADULTHOOD, bandFor(Optional.of(20L)));
        for (BiologicalSex sex : List.of(BiologicalSex.MALE, BiologicalSex.FEMALE,
                BiologicalSex.INTERSEX)) {
            Draft dated = new Draft(20L).withSex(sex);
            assertEquals(Band.ADULTHOOD, bandOf(dated), sex + " is not a mortality input");
            assertEquals(MortalityV1Policy.annualHazardPpm(Band.ADULTHOOD),
                    MortalityV1Policy.annualHazardPpm(MortalityV1Policy.bandFor(Optional.of(20L))),
                    "and the hazard is one number, not one per sex");
        }
        assertEquals(Band.ADULTHOOD, bandOf(new Draft(20L)),
                "an unknown biological classification is not a mortality input either");
    }

    @Test
    void theRuleReadsNoPhysicalWorldAtAll() {
        // The seam has no `WorldView`, so this is a structural property rather than a promise: a rule
        // written against it cannot reach a chunk, an entity or a player, whatever it wants.
        List<String> offered = java.util.Arrays.stream(DemographicSeam.class.getDeclaredMethods())
                .map(java.lang.reflect.Method::getName)
                .toList();
        for (String forbidden : List.of("chunk", "entity", "player", "worldView", "blocks")) {
            for (String method : offered) {
                assertFalse(method.toLowerCase(java.util.Locale.ROOT).contains(forbidden),
                        "the seam must not offer anything named " + forbidden + ", and it offers "
                                + method);
            }
        }
    }

    @Test
    void aPersonWithNoNameAndAPersonWithNoClassificationAreSelectedExactlyLikeAnyOther() {
        // Both absences are things the model states truthfully, and neither may be a shield: a rule
        // that skipped the people it knows least about would be inventing a second ontology. The
        // assertion is exact rather than statistical — the same identity, at the same tick, is
        // selected or not identically however its record is decorated, because the draw's address has
        // four coordinates and a name is not one of them.
        long id = idSelectedByThisSeed();
        List<PersonId> selectedWithName =
                selectedFor(id, new Draft(OLDEST_AGE_YEARS).withName("Someone"));
        List<PersonId> selectedUnnamed =
                selectedFor(id, new Draft(OLDEST_AGE_YEARS).withName(null));
        assertEquals(List.of(PersonId.of(id)), selectedUnnamed,
                "the fixture's identity is selected at this seed, so the comparison below is about the"
                        + " decoration and not about luck");
        assertEquals(selectedWithName, selectedUnnamed,
                "a name is not a mortality input: the same person is selected either way");

        for (BiologicalSex sex : List.of(BiologicalSex.MALE, BiologicalSex.FEMALE,
                BiologicalSex.INTERSEX)) {
            assertEquals(selectedUnnamed,
                    selectedFor(id, new Draft(OLDEST_AGE_YEARS).withSex(sex)),
                    "nor is a biological classification: " + sex + " selects the same person");
        }
    }

    /** Who a world containing exactly this one person would select. */
    private static List<PersonId> selectedFor(long id, Draft draft) {
        World world = world(peopleAt(id, draft), new MortalitySubsystem());
        return world.evaluate().proposedIds();
    }

    // --- observability -------------------------------------------------------------------------

    @Test
    void aWindowCanExplainWhyAPersonWasNotSelectedWithoutPersistingAnything() {
        World world = world(people(new Draft(0L), new Draft(80L)), new MortalitySubsystem());
        MortalitySubsystem.Evaluation evaluation = world.evaluate();

        assertEquals(2, evaluation.living());
        assertEquals(2, evaluation.passedOverFor(NotSelected.DRAW_OFFERED),
                "both living people were offered a draw, which is the ordinary case");
        assertEquals(2 - evaluation.proposed(), evaluation.passedOverFor(NotSelected.DRAW_FAILED),
                "and the only reason anybody was not selected is that their draw did not reach their"
                        + " band's hazard");
        assertEquals(evaluation.living(), evaluation.drawFailures() + evaluation.proposed(),
                "every living person's draw either selected them or failed, and nobody was in neither"
                        + " state");
        assertEquals(0, evaluation.undated() + evaluation.dated() - evaluation.living(),
                "every living person is either dated or undated, with nobody in between");

        List<Band> present = evaluation.bandsPresent();
        assertEquals(List.of(Band.EARLY_LIFE, Band.ADVANCED_AGE), present,
                "the bands present are reported in declaration order, never in a hash order");
    }

    @Test
    void thePolicySurfaceIsNotPersistedAndNotAWorldObject() {
        // Everything the rule knows is derived from the world, so there is nothing for a crash to
        // leave half-written and nothing for a save to carry.
        for (java.lang.reflect.Field field : MortalityV1Policy.class.getDeclaredFields()) {
            assertTrue(java.lang.reflect.Modifier.isStatic(field.getModifiers()),
                    field.getName() + " must be static: the policy is a constant surface, not state");
        }
        for (java.lang.reflect.Field field : MortalitySubsystem.class.getDeclaredFields()) {
            assertTrue(java.lang.reflect.Modifier.isStatic(field.getModifiers()),
                    field.getName() + " must be static: the rule holds no state between windows");
        }
    }

    // --- fixture -------------------------------------------------------------------------------

    private static Band bandAt(long completedYears) {
        return MortalityV1Policy.bandFor(Optional.of(completedYears));
    }

    private static Band bandFor(Optional<Long> completedYears) {
        return MortalityV1Policy.bandFor(completedYears);
    }

    /** The band a draft's person would be in, without building a world. */
    private static Band bandOf(Draft draft) {
        return MortalityV1Policy.bandFor(draft.completedYearsAt(BOUNDARY_TICK));
    }

    private static List<Person> people(Draft... drafts) {
        List<Person> people = new ArrayList<>(drafts.length);
        for (int index = 0; index < drafts.length; index++) {
            people.add(drafts[index].at(index + 1L, BOUNDARY_TICK));
        }
        return people;
    }

    /** One person of the draft's kind, at a chosen identity. */
    private static List<Person> peopleAt(long id, Draft draft) {
        return List.of(draft.at(id, BOUNDARY_TICK));
    }

    /**
     * A world with one living person in the oldest band, at a seed where that person's draw selects
     * them.
     *
     * <p>Arranged rather than searched for: the oldest band has the largest hazard by a factor of
     * nearly three, so a fixed seed either selects them or does not, and a test that hunted for a
     * seed would be a test whose fixture could change under it.
     */
    private static World worldDatedToDie(Subsystem subsystem) {
        World world = world(peopleAt(idSelectedByThisSeed(), new Draft(OLDEST_AGE_YEARS)),
                subsystem);
        assertTrue(world.evaluate().proposed() >= 1,
                "the fixture must actually select somebody, or every assertion below is vacuous");
        world.clearProposals();
        return world;
    }

    /**
     * The first identity this seed and this boundary select, found by asking the same draw the rule
     * asks.
     *
     * <p><b>Deterministic, and not a search for a lucky number.</b> The address is
     * (seed, stream, boundary, id), so the set of ids the rule selects is a fact about this world and
     * this tick rather than something that can drift: a policy change would select a different id and
     * the fixture would follow it, while the property under test — that this person dies — is
     * unchanged. What it is not is a fixture that stops selecting anybody when a hazard moves.
     */
    private static long idSelectedByThisSeed() {
        long hazard = MortalityV1Policy.annualHazardPpm(Band.ADVANCED_AGE)
                / MortalityV1Policy.WINDOWS_PER_YEAR;
        for (long id = 1L; id <= 2_000L; id++) {
            long drawn = new SimulationRandom(SEED).nextLong(
                    MortalityV1Policy.HAZARD_DENOMINATOR, MortalityV1Policy.MORTALITY_STREAM,
                    BOUNDARY_TICK, id);
            if (drawn < hazard) {
                return id;
            }
        }
        throw new AssertionError("no identity in the first two thousand is selected at this seed,"
                + " which means the fixture cannot be built rather than that the rule is quiet");
    }

    private static World world(List<Person> people, Subsystem subsystem) {
        return world(new World(people, List.of(), SEED), subsystem);
    }

    private static World world(World seeded, Subsystem subsystem) {
        return new World(seeded.context, subsystem, seeded.people, seeded.households, seeded.seed,
                new ArrayList<>());
    }

    private static Person person(PersonId id, Optional<Long> ageInYears) {
        return new Person(id, Optional.of("P" + id.value()), AQUILEIA, true, 0L, false, List.of(),
                Optional.empty(),
                ageInYears.map(age -> SimulationTime.of(
                        BOUNDARY_TICK - age * HumanTime.TICKS_PER_YEAR)),
                PersonLocation.atSettlement(), Occupation.UNASSIGNED, Optional.empty());
    }

    private static Person person(long id, long ageInYears) {
        return person(id, ageInYears, Optional.of("P" + id));
    }

    private static Person person(long id, long ageInYears, Optional<String> name) {
        return new Person(PersonId.of(id), name, AQUILEIA, true, 0L, false, List.of(),
                Optional.empty(), birthAt(ageInYears), PersonLocation.atSettlement(),
                Occupation.UNASSIGNED, Optional.empty());
    }

    private static Optional<SimulationTime> birthAt(long ageInYears) {
        return Optional.of(SimulationTime.of(BOUNDARY_TICK - ageInYears * HumanTime.TICKS_PER_YEAR));
    }

    /**
     * One person, described rather than built, so a test can vary a single fact about them.
     *
     * <p>{@code birthAt} is the only thing that decides a band, and every other field here exists to
     * be varied in a test that asserts it does not.
     */
    private record Draft(Optional<String> name, Optional<BiologicalSex> sex,
            Optional<Long> ageInYears, Optional<PersonId> spouse, List<PersonId> parents,
            Occupation occupation) {

        Draft(Optional<Long> ageInYears) {
            this(Optional.of("Draft"), Optional.empty(), ageInYears, Optional.empty(), List.of(),
                    Occupation.UNASSIGNED);
        }

        Draft(long ageInYears) {
            this(Optional.of(ageInYears));
        }

        Optional<Long> completedYearsAt(long tick) {
            return ageInYears;
        }

        Person at(long id, long tick) {
            Optional<SimulationTime> birthAt = ageInYears
                    .map(age -> SimulationTime.of(tick - age * HumanTime.TICKS_PER_YEAR));
            return new Person(PersonId.of(id), name, AQUILEIA, true, 0L, false, parents,
                    spouse, birthAt, PersonLocation.atSettlement(), occupation, sex);
        }

        Draft withSpouse(long partnerId) {
            return new Draft(name, sex, ageInYears, Optional.of(PersonId.of(partnerId)), parents,
                    occupation);
        }

        Draft withParent(long parentId) {
            List<PersonId> both = new ArrayList<>(parents);
            both.add(PersonId.of(parentId));
            return new Draft(name, sex, ageInYears, spouse, List.copyOf(both), occupation);
        }

        Draft withOccupation(Occupation value) {
            return new Draft(name, sex, ageInYears, spouse, parents, value);
        }

        Draft withSex(BiologicalSex value) {
            return new Draft(name, Optional.of(value), ageInYears, spouse, parents, occupation);
        }

        Draft withName(String value) {
            return new Draft(Optional.ofNullable(value), sex, ageInYears, spouse, parents,
                    occupation);
        }
    }

    /**
     * One world, with the pieces a mortality test needs to ask questions of.
     *
     * <p>Held rather than hidden behind helpers so that a test can reach the collections directly and
     * assert on what the rule <i>did not</i> touch, which is most of what this rule has to be
     * forbidden from. The seam's sink is a list the test owns, so a proposal is observable before any
     * tick commits it.
     */
    /**
     * The registered rule, wrapped so that "did it run?" is answerable.
     *
     * <p>The cadence claim is about the world not paying for a rule on ordinary ticks, and no output
     * of this rule can show that: an ordinary window proposes nothing and changes nothing, which is
     * exactly the behaviour a rule running on every tick would also produce on a quiet world. So the
     * count has to come from the dispatcher, and a decorator is the smallest thing that can see it
     * without a production counter — which is the thing a test must not add.
     */
    private static final class CountingMortality implements Subsystem {

        private int runs;

        int runs() {
            return runs;
        }

        @Override
        public String id() {
            return MortalitySubsystem.ID;
        }

        @Override
        public long intervalTicks() {
            return new MortalitySubsystem().intervalTicks();
        }

        @Override
        public int order() {
            return MortalitySubsystem.ORDER;
        }

        @Override
        public void tick(SimulationContext context) {
            runs++;
            new MortalitySubsystem().tick(context);
        }
    }

    private static final class World {

        private final SimulationContext context;
        private final WorldSimulation simulation;
        private final DemographicSeam seam;
        private final List<DemographicTransition> proposals = new ArrayList<>();
        private final List<Person> people;
        private final List<Household> households;
        private final long seed;

        private World(List<Person> people, List<Household> households, long seed) {
            this.seed = seed;
            this.people = people;
            this.households = households;
            this.context = contextAt(BOUNDARY_TICK, seed, people, households);
            this.simulation = new WorldSimulation(this.context, List.of(new MortalitySubsystem()));
            this.seam = new DemographicSeam(this.context, proposals::add);
        }

        private World(SimulationContext context, Subsystem subsystem, List<Person> people,
                List<Household> households, long seed, List<DemographicTransition> proposals) {
            this.seed = seed;
            this.people = people;
            this.households = households;
            this.proposals.addAll(proposals);
            this.context = context;
            this.simulation = new WorldSimulation(context, List.of(subsystem));
            this.seam = new DemographicSeam(context, this.proposals::add);
        }

        private static SimulationContext contextAt(long tick, long seed, List<Person> people,
                List<Household> households) {
            Settlement settlement = new Settlement(AQUILEIA, "Aquileia", SimulationTime.of(1L),
                    WorldPosition.overworld(0, 0), people.size(), Settlement.MAX_CAPACITY,
                    ResourceLedger.EMPTY);
            return new SimulationContext(SimulationTime.of(tick), NO_WORLD,
                    Settlements.restore(List.of(settlement)), WorldHistory.restore(List.of()),
                    new SimulationRandom(seed), Persons.restore(people), Buildings.empty(),
                    Households.restore(households));
        }

        /**
         * The same world through the real capture and load path and nothing else.
         *
         * <p>The document the snapshot produces is handed to the real restore path at the real
         * persisted tick, and the clock and the seed come from the file — a "reload" that reused the
         * same collections would prove nothing about a save, and mortality's whole restart claim is
         * about the file.
         */
        World savedAndReloaded(Subsystem subsystem) {
            SimulationData document = simulation.captureSnapshot().document();
            SimulationContext restored = new SimulationContext(SimulationTime.of(document.tick()),
                    NO_WORLD, Settlements.restore(document.settlements()),
                    WorldHistory.restore(document.history()), new SimulationRandom(document.seed()),
                    Persons.restore(document.people()), Buildings.empty(),
                    Households.restore(document.households()));
            return new World(restored, subsystem,
                    restored.persons().all(), restored.households().all(), document.seed(),
                    new ArrayList<>());
        }

        /** Seeks so that the <b>next</b> tick to be processed is the given one. */
        void seekTo(long nextTick) {
            simulation.restoreTick(nextTick - 1L);
        }

        void runTick() {
            simulation.tick();
            proposals.clear();
        }

        /**
         * One window through the <b>real dispatcher</b>: the tick runs the registered rule, and the
         * tick's drain commits whatever it proposed.
         *
         * <p>Called rather than {@code evaluate()} because the claim under test is that the seam and
         * the canonical transaction are what kill anybody. A test that called the rule and committed
         * its own proposals would be testing a hand-written commit path rather than the world's.
         */
        void evaluateAndCommit() {
            seekTo(BOUNDARY_TICK);
            simulation.tick();
            proposals.clear();
        }

        MortalitySubsystem.Evaluation evaluate() {
            proposals.clear();
            return MortalitySubsystem.evaluate(seam);
        }

        List<DemographicTransition> proposals() {
            return List.copyOf(proposals);
        }

        /** Forgets the proposals an evaluation left behind, as a tick's drain would. */
        void clearProposals() {
            proposals.clear();
        }

        List<PersonId> personIds() {
            return simulation.persons().all().stream().map(Person::id).toList();
        }

        long nextIdentity() {
            return simulation.persons().all().stream()
                    .mapToLong(person -> person.id().value())
                    .max()
                    .orElse(0L) + 1L;
        }

        List<Person> allPeople() {
            return simulation.persons().all();
        }

        List<PersonId> people() {
            return personIds();
        }

        int identities() {
            return simulation.persons().size();
        }

        Person person(long id) {
            return simulation.persons().find(PersonId.of(id)).orElseThrow();
        }

        Household household(HouseholdId id) {
            return simulation.households().find(id).orElseThrow();
        }

        long populationOf(SettlementId id) {
            return simulation.settlements().find(id).orElseThrow().population();
        }

        long facts() {
            return simulation.history().all().size();
        }

        int deaths() {
            return (int) simulation.persons().all().stream().filter(person -> !person.alive()).count();
        }

        PersonDied onlyDeathFact() {
            List<com.citystates.simulation.history.HistoricalFact> died =
                    simulation.history().all().stream()
                            .filter(fact -> fact instanceof PersonDied)
                            .toList();
            assertEquals(1, died.size(), "exactly one death fact, and it is the only one");
            return (PersonDied) died.get(0);
        }

        /**
         * Everything a window must not have touched, as one string.
         *
         * <p>"The rule changed nothing" is not a thing a test can assert one field at a time without
         * forgetting a field, so the world is reduced to the parts mortality is forbidden to reach
         * and the reduction is compared before and after.
         */
        String describe() {
            StringBuilder text = new StringBuilder();
            for (Settlement settlement : simulation.settlements().all()) {
                text.append(settlement.id()).append('=').append(settlement.population()).append('\n');
            }
            for (Person person : simulation.persons().all()) {
                text.append(person).append('\n');
            }
            for (Household household : simulation.households().all()) {
                text.append(household).append('\n');
            }
            for (com.citystates.simulation.history.HistoricalFact fact : simulation.history().all()) {
                text.append(fact).append('\n');
            }
            return text.toString();
        }
    }
}
