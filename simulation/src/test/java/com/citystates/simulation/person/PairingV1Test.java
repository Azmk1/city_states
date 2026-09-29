package com.citystates.simulation.person;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.person.PairingV1Policy.Candidate;
import com.citystates.simulation.person.PairingV1Policy.NotEligible;
import com.citystates.simulation.settlement.SettlementId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

/**
 * What Pairing V1 will and will not form, and the boundary between the two.
 *
 * <p><b>The rule is a strict subset of "a pair may exist".</b> The canonical transaction stores any
 * stated pair and enforces only existence and exclusivity
 * ({@code docs/adr/0052-batched-canonical-pair-commit.md}); this rule is what a world proposes on its
 * own. So every test here is about a <i>candidate condition</i> — age, biology, settlement, recorded
 * kinship, the recorded pair — and {@code BatchedPairCommitTest} keeps proving the complementary half,
 * that the transaction itself accepts relationships this rule would never choose.
 *
 * <p><b>The two pins that matter most.</b> The rule consults the <i>presence</i> of the canonical link
 * and never the partner's liveness, and there is no {@code if the partner is dead, treat them as free}
 * branch anywhere in it. That is deliberate: since schema 24 the link means <i>a pair whose two members
 * are both alive</i>, so a death clears it and archives an ended record
 * ({@code docs/adr/0054-relationship-lifecycle.md}), and a liveness test here would be a second,
 * competing answer to a question the ontology already answers once. The fixture below hand-builds the
 * pre-24 shape — a living person holding a link to a dead partner — precisely to pin that the rule would
 * not free them if such a link existed; the shape itself is what a schema-24 document now refuses.
 *
 * <p>The fixture is a real {@code Persons} collection over records with stated birth times, so ages,
 * parent walks and spouse lookups are the production ones. The clock is a grid-aligned boundary, so an
 * age in years is exact.
 */
class PairingV1Test {

    private static final SettlementId AQUILEIA = SettlementId.of(1L);
    private static final SettlementId RAVENNA = SettlementId.of(2L);
    private static final long SEED = SimulationData.DEFAULT_SEED;

    /** A grid-aligned boundary old enough that a person aged eighty-five can have been born. */
    private static final long BOUNDARY = 1_200L * PairingV1Policy.WINDOW_TICKS;

    // --- age ------------------------------------------------------------------------------------------

    @Test
    void adulthoodIsTheLowerBoundAndThereIsNoCeiling() {
        World world = world();
        assertEquals(OptionalLong.of(15L), PairingV1Policy.completedYearsAt(person(world, 115L), BOUNDARY),
                "the fixture's fifteen-year-old is exactly fifteen");
        assertEquals(Optional.of(NotEligible.NOT_AN_ADULT), whyNotEligible(world, 115L, 13L),
                "fifteen is one year short of the model's adulthood threshold");
        assertEquals(Optional.of(NotEligible.NOT_AN_ADULT), whyNotEligible(world, 19L, 13L),
                "and so is twelve");
        for (long[] pair : new long[][] {{30L, 31L}, {144L, 244L}, {145L, 245L}, {160L, 260L},
                {175L, 275L}}) {
            assertEquals(Optional.empty(), whyNotEligible(world, pair[0], pair[1]),
                    "an age of sixteen, forty-four, forty-five, sixty or seventy-five is eligible:"
                            + " pairing is one threshold with no ceiling, and Fertility V1's forty-five"
                            + " is deliberately not this rule's limit");
        }
    }

    @Test
    void anUnknownAgeIsNotEligible() {
        World world = world();
        assertEquals(Optional.of(NotEligible.AGE_UNKNOWN), whyNotEligible(world, 15L, 12L),
                "a person the model cannot date is not given a rate: pairing is not inevitable the way"
                        + " death is, so no fallback hazard is invented for them");
        assertEquals(Optional.of(NotEligible.AGE_UNKNOWN), whyNotEligible(world, 24L, 13L),
                "in either position, and with no classification either");
        assertFalse(PairingV1Policy.available(person(world, 15L), world.persons(), BOUNDARY));
    }

    // --- biology --------------------------------------------------------------------------------------

    @Test
    void biologyIsOneMaleAndOneFemaleInEitherOrder() {
        World world = world();
        assertEquals(Optional.empty(), whyNotEligible(world, 12L, 13L), "female then male");
        assertEquals(Optional.empty(), whyNotEligible(world, 13L, 12L), "male then female");
        assertEquals(Optional.of(NotEligible.BIOLOGY_INSUFFICIENT), whyNotEligible(world, 13L, 22L),
                "two males");
        assertEquals(Optional.of(NotEligible.BIOLOGY_INSUFFICIENT), whyNotEligible(world, 12L, 23L),
                "two females");
        assertEquals(Optional.of(NotEligible.BIOLOGY_INSUFFICIENT), whyNotEligible(world, 20L, 13L),
                "an INTERSEX endpoint is a statement that V1 has no second pair concept to be broader"
                        + " in, not a claim about the person");
        assertEquals(Optional.of(NotEligible.BIOLOGY_INSUFFICIENT), whyNotEligible(world, 21L, 13L),
                "and neither is an unrecorded classification");
        assertEquals(OptionalLong.of(30L), PairingV1Policy.completedYearsAt(person(world, 21L), BOUNDARY),
                "person 21 is dated, so the refusal above is about biology and not about age");
    }

    // --- the causal pool ------------------------------------------------------------------------------

    @Test
    void thePoolIsTheSettlementAndNothingPhysicalIsRead() {
        World world = world();
        assertEquals(Optional.of(NotEligible.DIFFERENT_SETTLEMENT), whyNotEligible(world, 12L, 14L),
                "two settlements are two social environments, and this rule never matches across them");
        assertTrue(PairingSubsystem.livingBySettlement(world.persons()).containsKey(RAVENNA),
                "the discovery pass groups by the settlement the record already carries");
        assertTrue(PairingSubsystem.livingBySettlement(world.persons()).containsKey(AQUILEIA));
    }

    // --- the existing pair ----------------------------------------------------------------------------

    @Test
    void anAlreadyPairedPersonIsNotAvailable() {
        World world = world();
        assertEquals(Optional.of(NotEligible.ALREADY_PAIRED), whyNotEligible(world, 3L, 9L),
                "person 3 holds the canonical link to person 6");
        assertEquals(Optional.of(NotEligible.ALREADY_PAIRED), whyNotEligible(world, 6L, 9L),
                "and the higher endpoint answers the same pair from the derived side");
        assertFalse(PairingV1Policy.available(person(world, 3L), world.persons(), BOUNDARY));
    }

    @Test
    void theRuleReadsTheLinkAndNotThePartnersLiveness() {
        World world = world();
        assertFalse(person(world, 18L).alive(), "the fixture's partner really is dead");
        assertEquals(Optional.of(id(18L)), world.persons().spouseOf(id(17L)),
                "the hand-built fixture keeps the pre-24 shape: the surviving endpoint still carries it");
        assertEquals(Optional.of(id(17L)), world.persons().spouseOf(id(18L)),
                "and so does the derived answer");
        assertEquals(Optional.of(NotEligible.ALREADY_PAIRED), whyNotEligible(world, 17L, 13L),
                "so a present link refuses its holder: the rule tests presence, not the partner's"
                        + " liveness. Production never reaches this state — a death clears the link and"
                        + " archives an ended record (ADR-0054) — and this pin is what keeps a liveness"
                        + " test from appearing here as a second answer");
        assertFalse(PairingV1Policy.available(person(world, 17L), world.persons(), BOUNDARY),
                "and the discovery pass does not hold her pending either");
    }

    @Test
    void nobodyCanPairWithThemselves() {
        World world = world();
        assertEquals(Optional.of(NotEligible.THE_SAME_PERSON), whyNotEligible(world, 12L, 12L));
        assertTrue(PairingV1Policy.knownKin(person(world, 12L), person(world, 12L), world.persons()));
    }

    @Test
    void aDeadPersonIsNeverACandidate() {
        World world = world();
        assertEquals(Optional.of(NotEligible.NOT_LIVING), whyNotEligible(world, 16L, 12L),
                "liveness is checked before anything else, and a dead person forms nothing");
        assertFalse(PairingV1Policy.available(person(world, 16L), world.persons(), BOUNDARY));
    }

    // --- recorded kinship -----------------------------------------------------------------------------

    @Test
    void everyRelationshipTheFourGenerationWalkCanSeeIsRefused() {
        World world = world();
        assertKin(world, 1L, 3L, "a parent and their child");
        assertKin(world, 3L, 4L, "full siblings");
        assertKin(world, 3L, 5L, "half-siblings, through their recorded father");
        assertKin(world, 1L, 7L, "a grandparent and their grandchild");
        assertKin(world, 11L, 7L, "a great-grandparent and their great-grandchild");
        assertKin(world, 4L, 7L, "an aunt and her niece");
        assertKin(world, 7L, 10L, "first cousins, through their shared grandparents");
    }

    @Test
    void theRecordedKinshipCheckIsSymmetricOverEveryPairOfPeople() {
        World world = world();
        List<Person> people = world.persons().all();
        for (Person first : people) {
            for (Person second : people) {
                assertEquals(PairingV1Policy.knownKin(first, second, world.persons()),
                        PairingV1Policy.knownKin(second, first, world.persons()),
                        "kinship must not depend on which way round the rule asks: "
                                + first.id().value() + " and " + second.id().value());
            }
        }
    }

    @Test
    void unknownGenealogyIsNotCalledUnrelated() {
        World world = world();
        assertFalse(PairingV1Policy.knownKin(person(world, 12L), person(world, 13L), world.persons()),
                "two people with no recorded parents have no prohibited recorded kinship — which is not"
                        + " the same statement as being unrelated, and the model does not make it");
        assertEquals(Optional.empty(), whyNotEligible(world, 12L, 13L),
                "so the rule allows the pair, because what it cannot see it does not exclude");
        assertFalse(PairingV1Policy.knownKin(person(world, 3L), person(world, 6L), world.persons()),
                "nor is co-parenting: the model records parents on the child, and it does not invent a"
                        + " relationship between the two adults out of the child they share");
        assertFalse(PairingV1Policy.knownKin(person(world, 7L), person(world, 8L), world.persons()),
                "and a cousin's other parent is not recorded kin of anybody in the walk either");
    }

    // --- one window of the rule -----------------------------------------------------------------------

    @Test
    void oneAnnualWindowFormsExactlyTheCandidatesItsDrawsSelect() {
        World world = poolWorld(200);
        SimulationRandom random = new SimulationRandom(SEED);
        List<Person> before = List.copyOf(world.persons().all());

        PairingSubsystem.Evaluation evaluation =
                PairingSubsystem.evaluate(world.persons(), random, BOUNDARY);

        assertEquals(200, evaluation.visited(), "every living person is looked at exactly once");
        assertEquals(200, evaluation.eligible());
        assertEquals(100, evaluation.candidates(),
                "alternating female and male in creation order, so every adjacent pair is a candidate");
        assertEquals(0, evaluation.passedOverFor(NotEligible.KNOWN_KIN),
                "nobody in this pool has a recorded family");

        // The expected commitment is recomputed from the draw alone, which is addressed by the pair and
        // the boundary and by nothing about the pass that found it. A rule that read a traversal
        // position or a hash order could not pass this.
        int expected = 0;
        for (int index = 0; index < 200; index += 2) {
            long first = before.get(index).id().value();
            long second = before.get(index + 1).id().value();
            if (PairingV1Policy.forms(random, new Candidate(id(first), id(second)), BOUNDARY,
                    PairingV1Policy.PAIRING_HAZARD_NUMERATOR)) {
                expected++;
            }
        }
        assertEquals(expected, evaluation.draws(), "exactly the successful draws");
        assertEquals(expected, evaluation.committed(),
                "and every successful draw reaches canonical truth, because a matching is disjoint");
        assertEquals(0, evaluation.refused(), "a matching has no conflict to report");
        for (int index = 0; index < 200; index += 2) {
            Person first = world.persons().find(before.get(index).id()).orElseThrow();
            Person second = world.persons().find(before.get(index + 1).id()).orElseThrow();
            boolean shouldHaveFormed = PairingV1Policy.forms(random,
                    new Candidate(id(first.id().value()), id(second.id().value())), BOUNDARY,
                    PairingV1Policy.PAIRING_HAZARD_NUMERATOR);
            assertEquals(shouldHaveFormed, world.persons().spouseOf(first.id()).isPresent(),
                    "the committed state must be exactly the set of successful draws");
            assertEquals(shouldHaveFormed
                            ? Optional.of(second.id())
                            : Optional.empty(),
                    world.persons().spouseOf(first.id()),
                    "and the pair is the one the candidate named");
            assertEquals(shouldHaveFormed
                            ? Optional.of(first.id())
                            : Optional.empty(),
                    world.persons().spouseOf(second.id()),
                    "with the reverse answer agreeing from the derived side");
        }
    }

    @Test
    void aPersonReceivesAtMostOneChancePerWindow() {
        World world = poolWorld(200);

        PairingSubsystem.Evaluation evaluation =
                PairingSubsystem.evaluate(world.persons(), new SimulationRandom(SEED), BOUNDARY);

        assertTrue(evaluation.candidates() * 2 <= evaluation.eligible(),
                "a matching consumes each endpoint at most once, so candidates can never exceed half"
                        + " the eligible people however large the pool is");
        for (Person person : world.persons().all()) {
            world.persons().spouseOf(person.id()).ifPresent(partner -> assertEquals(
                    Optional.of(person.id()), world.persons().spouseOf(partner),
                    "nobody holds two pairs, so the window gave nobody two opportunities"));
        }
    }

    @Test
    void aSecondEvaluationOfTheSameBoundaryFormsNothingNew() {
        World world = poolWorld(2_000);
        SimulationRandom random = new SimulationRandom(SEED);
        PairingSubsystem.Evaluation first = PairingSubsystem.evaluate(world.persons(), random, BOUNDARY);
        assertTrue(first.committed() > 0,
                "the fixture is large enough that at least one draw must succeed, so the test below is"
                        + " about the second pass and not about an empty first one");

        PairingSubsystem.Evaluation again = PairingSubsystem.evaluate(world.persons(), random, BOUNDARY);

        assertEquals(0, again.committed(),
                "the pairs the first pass formed are canonical truth, so the second finds them already"
                        + " paired and proposes nobody");
        assertEquals(2_000 - 2 * first.committed(), again.eligible(),
                "eligibility is derived entirely from the world: nothing about the first pass is stored,"
                        + " and each committed pair takes both of its endpoints out of the pool");
    }

    @Test
    void theRuleFormsNobodyWhenNobodyIsEligible() {
        // A pool of children: the forward pass must hold nobody pending and the window must form
        // nothing, rather than reaching for a candidate the policy would refuse.
        List<Person> children = new ArrayList<>();
        for (int index = 0; index < 10; index++) {
            children.add(dated(index + 1L, AQUILEIA, 8L,
                    Optional.of(index % 2 == 0 ? BiologicalSex.FEMALE : BiologicalSex.MALE),
                    List.of(), Optional.empty()));
        }
        Persons persons = Persons.restore(children);

        PairingSubsystem.Evaluation evaluation =
                PairingSubsystem.evaluate(persons, new SimulationRandom(SEED), BOUNDARY);

        assertEquals(10, evaluation.visited(), "the pass still looks at everybody");
        assertEquals(0, evaluation.eligible(), "a child is not half of anything");
        assertEquals(0, evaluation.candidates());
        assertEquals(0, evaluation.committed());
        assertFalse(evaluation.formedAnyPair());
        assertTrue(persons.all().stream().allMatch(person -> person.canonicalSpouse().isEmpty()));
    }

    // --- determinism and cadence ----------------------------------------------------------------------

    @Test
    void orientationCannotReachTheDraw() {
        SimulationRandom random = new SimulationRandom(SEED);
        Candidate forwards = new Candidate(id(10L), id(20L));
        Candidate backwards = new Candidate(id(20L), id(10L));

        assertEquals(forwards, backwards, "the candidate canonicalises in its own constructor");
        assertEquals(10L, forwards.address(), "and the pair's address is its lower id");
        assertEquals(PairingV1Policy.forms(random, forwards, BOUNDARY, 50L),
                PairingV1Policy.forms(random, backwards, BOUNDARY, 50L));
    }

    @Test
    void theDrawIsAddressedAndNotSequential() {
        SimulationRandom random = new SimulationRandom(SEED);
        Candidate candidate = new Candidate(id(7L), id(9L));

        long direct = random.nextLong(PairingV1Policy.PAIRING_DENOMINATOR,
                PairingV1Policy.PAIRING_STREAM, BOUNDARY, candidate.address());

        assertEquals(direct < PairingV1Policy.PAIRING_HAZARD_NUMERATOR,
                PairingV1Policy.forms(random, candidate, BOUNDARY,
                        PairingV1Policy.PAIRING_HAZARD_NUMERATOR),
                "a decision is a pure function of the seed, the stream, the boundary and the pair's own"
                        + " address: no cursor, no pool index and no hash order enters it");
        assertEquals(PairingV1Policy.forms(random, candidate, BOUNDARY, 50L),
                PairingV1Policy.forms(new SimulationRandom(SEED), candidate, BOUNDARY, 50L),
                "and the same world reaches the same decision again");
        assertEquals(0x70616972_696e67L, PairingV1Policy.PAIRING_STREAM,
                "the pairing stream is its own, so a pairing draw is not a function of the mortality or"
                        + " fertility streams' state");
    }

    @Test
    void theCadenceIsOneLogicalYearOnTheDemographicGrid() {
        assertEquals(30L * SimulationTime.TICKS_PER_DAY, PairingV1Policy.WINDOW_TICKS);
        assertEquals(12L * 30L * SimulationTime.TICKS_PER_DAY, PairingV1Policy.EVALUATION_WINDOW_TICKS,
                "twelve demographic windows, so the boundary lands on the grid fertility and mortality"
                        + " already run on");
        assertEquals(0L, PairingV1Policy.EVALUATION_WINDOW_TICKS % PairingV1Policy.WINDOW_TICKS,
                "a pairing boundary is always also a demographic boundary");
        assertEquals(PairingV1Policy.EVALUATION_WINDOW_TICKS, new PairingSubsystem().intervalTicks());
        assertEquals("pairing", new PairingSubsystem().id());
        assertEquals(com.citystates.simulation.person.LifeStage.ADULTHOOD_YEARS,
                PairingV1Policy.MINIMUM_PAIRING_AGE_YEARS,
                "the threshold is the model's own adulthood constant and not a copy of the fertility"
                        + " window");
    }

    // --- fixtures -------------------------------------------------------------------------------------

    private static void assertKin(World world, long firstId, long secondId, String what) {
        assertTrue(PairingV1Policy.knownKin(person(world, firstId), person(world, secondId),
                world.persons()), what + " must be refused as known kin");
        assertTrue(PairingV1Policy.knownKin(person(world, secondId), person(world, firstId),
                world.persons()), what + " must be refused in both directions");
    }

    private static Optional<NotEligible> whyNotEligible(World world, long firstId, long secondId) {
        return PairingV1Policy.whyNotEligible(person(world, firstId), person(world, secondId),
                world.persons(), BOUNDARY);
    }

    private static Person person(World world, long personId) {
        return world.persons().find(id(personId)).orElseThrow();
    }

    private static PersonId id(long value) {
        return PersonId.of(value);
    }

    /** A settled pool of alternating female and male adults with no recorded family at all. */
    private static World poolWorld(int size) {
        List<Person> people = new ArrayList<>(size);
        for (int index = 0; index < size; index++) {
            people.add(dated(index + 1L, AQUILEIA, 30L,
                    Optional.of(index % 2 == 0 ? BiologicalSex.FEMALE : BiologicalSex.MALE),
                    List.of(), Optional.empty()));
        }
        return new World(Persons.restore(people));
    }

    private static Person dated(long personId, SettlementId settlement, long ageYears,
            Optional<BiologicalSex> sex, List<PersonId> parents, Optional<PersonId> spouse) {
        return new Person(id(personId), Optional.of("P" + personId), settlement, true, 0L, false, parents,
                spouse, Optional.of(SimulationTime.of(BOUNDARY - ageYears * HumanTime.TICKS_PER_YEAR)),
                PersonLocation.atSettlement(), Occupation.UNASSIGNED, sex);
    }

    /** One record with no birth time at all, the shape an operator-created identity has. */
    private static Person undated(long personId, SettlementId settlement, Optional<BiologicalSex> sex) {
        return new Person(id(personId), Optional.of("P" + personId), settlement, true, 0L, false, List.of(),
                Optional.empty(), Optional.empty(), PersonLocation.atSettlement(), Occupation.UNASSIGNED,
                sex);
    }

    /** One dead record, with a known birth so its age is not the reason it is refused. */
    private static Person dead(long personId, SettlementId settlement, long ageYears,
            Optional<BiologicalSex> sex) {
        return new Person(id(personId), Optional.of("P" + personId), settlement, false, 0L, false, List.of(),
                Optional.empty(), Optional.of(SimulationTime.of(BOUNDARY - ageYears * HumanTime.TICKS_PER_YEAR)),
                PersonLocation.atSettlement(), Occupation.UNASSIGNED, sex);
    }

    /**
     * A world with one recorded family, two adults with no recorded family, a person hand-built holding
     * a link to a dead partner, a child, a dead man and undated identities, so a single fixture can
     * answer every eligibility question.
     *
     * <p>The family is deliberate rather than convenient: 1 and 2 are the parents of 3 and 4; 1 and 9 are
     * the parents of 5, which makes 5 a half-sibling of 3 and 4; 3 and 6 are the parents of 7, and 4 and
     * 8 the parents of 10, which makes 7 and 10 first cousins. Person 11 is 1's own parent, so 11 is 7's
     * and 10's great-grandparent. Every relationship the four-generation walk is supposed to see
     * therefore exists in this one fixture.
     */
    private static World world() {
        List<Person> people = new ArrayList<>();
        people.add(dated(11L, AQUILEIA, 85L, Optional.of(BiologicalSex.MALE), List.of(), Optional.empty()));
        people.add(dated(1L, AQUILEIA, 60L, Optional.of(BiologicalSex.MALE), List.of(id(11L)),
                Optional.of(id(2L))));
        people.add(dated(2L, AQUILEIA, 58L, Optional.of(BiologicalSex.FEMALE), List.of(), Optional.empty()));
        people.add(dated(3L, AQUILEIA, 30L, Optional.of(BiologicalSex.MALE), List.of(id(1L), id(2L)),
                Optional.of(id(6L))));
        people.add(dated(4L, AQUILEIA, 28L, Optional.of(BiologicalSex.FEMALE), List.of(id(1L), id(2L)),
                Optional.of(id(8L))));
        people.add(dated(9L, AQUILEIA, 55L, Optional.of(BiologicalSex.FEMALE), List.of(), Optional.empty()));
        people.add(dated(5L, AQUILEIA, 26L, Optional.of(BiologicalSex.MALE), List.of(id(1L), id(9L)),
                Optional.empty()));
        people.add(dated(6L, AQUILEIA, 30L, Optional.of(BiologicalSex.FEMALE), List.of(), Optional.empty()));
        people.add(dated(8L, AQUILEIA, 29L, Optional.of(BiologicalSex.MALE), List.of(), Optional.empty()));
        people.add(dated(7L, AQUILEIA, 5L, Optional.of(BiologicalSex.FEMALE), List.of(id(3L), id(6L)),
                Optional.empty()));
        people.add(dated(10L, AQUILEIA, 4L, Optional.of(BiologicalSex.MALE), List.of(id(4L), id(8L)),
                Optional.empty()));
        // Two adults with no recorded family, which is what "unknown genealogy" is.
        people.add(dated(12L, AQUILEIA, 40L, Optional.of(BiologicalSex.FEMALE), List.of(), Optional.empty()));
        people.add(dated(13L, AQUILEIA, 42L, Optional.of(BiologicalSex.MALE), List.of(), Optional.empty()));
        people.add(dated(14L, RAVENNA, 30L, Optional.of(BiologicalSex.MALE), List.of(), Optional.empty()));
        people.add(undated(15L, AQUILEIA, Optional.of(BiologicalSex.MALE)));
        people.add(dead(16L, AQUILEIA, 30L, Optional.of(BiologicalSex.MALE)));
        // A pair one of whose partners has died: the link lives on the lower id, 17.
        people.add(dated(17L, AQUILEIA, 40L, Optional.of(BiologicalSex.FEMALE), List.of(), Optional.of(id(18L))));
        people.add(dead(18L, AQUILEIA, 45L, Optional.of(BiologicalSex.MALE)));
        people.add(dated(19L, AQUILEIA, 12L, Optional.of(BiologicalSex.FEMALE), List.of(), Optional.empty()));
        people.add(dated(20L, AQUILEIA, 30L, Optional.of(BiologicalSex.INTERSEX), List.of(), Optional.empty()));
        people.add(dated(21L, AQUILEIA, 30L, Optional.empty(), List.of(), Optional.empty()));
        people.add(undated(24L, AQUILEIA, Optional.of(BiologicalSex.MALE)));
        people.add(dated(22L, AQUILEIA, 30L, Optional.of(BiologicalSex.MALE), List.of(), Optional.empty()));
        people.add(dated(23L, AQUILEIA, 30L, Optional.of(BiologicalSex.FEMALE), List.of(), Optional.empty()));
        // The two adults the age test names by id, plus one adult of each classification per age.
        people.add(dated(30L, AQUILEIA, 16L, Optional.of(BiologicalSex.FEMALE), List.of(), Optional.empty()));
        people.add(dated(31L, AQUILEIA, 16L, Optional.of(BiologicalSex.MALE), List.of(), Optional.empty()));
        people.add(dated(115L, AQUILEIA, 15L, Optional.of(BiologicalSex.FEMALE), List.of(), Optional.empty()));
        for (long age : new long[] {44L, 45L, 60L, 75L}) {
            people.add(dated(100L + age, AQUILEIA, age, Optional.of(BiologicalSex.FEMALE), List.of(),
                    Optional.empty()));
            people.add(dated(200L + age, AQUILEIA, age, Optional.of(BiologicalSex.MALE), List.of(),
                    Optional.empty()));
        }
        return new World(Persons.restore(people));
    }

    private record World(Persons persons) {
    }
}
