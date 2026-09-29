package com.citystates.simulation.founding;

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
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.person.BiologicalSex;
import com.citystates.simulation.person.EndedPairs;
import com.citystates.simulation.person.Occupation;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.person.PersonLocation;
import com.citystates.simulation.person.Persons;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/**
 * The founding commit: a whole initial population, created in one transaction, as people who
 * predated the record.
 *
 * <p>The decision under test is {@code docs/adr/0047-batched-founding-commit.md}; the model it
 * builds on is {@code docs/adr/0046-founding-population-research.md}. The class is a list of
 * <b>claims and counter-attacks</b>, because a founding commit is a mechanism whose whole value is
 * in what it refuses. Every test is one of three things: a fact a committed founder must have, a
 * state a malformed plan must leave untouched, or a boundary that must not exist — a birth fact, a
 * parent link, a stored founder flag, an inferred spouse.
 *
 * <p><b>Why the clock is at a large positive tick.</b> A6.1 found that {@link SimulationTime}
 * refuses a negative tick, so a world starting at zero cannot represent a founder of any age at
 * all. That gap is real and it belongs to the bootstrap slice, not to this one, so it is
 * <b>not</b> solved here and <b>no production constant is introduced for it</b>. These tests simply
 * place the synthetic world far enough along that their birth times are representable, which is
 * exactly the contract {@code commitFounding} states: representable birth times relative to the
 * current clock. The number below is A6.1's measured epoch used as a test fixture, and nothing in
 * the mechanism reads it.
 */
class FoundingCommitTest {

    private static final SettlementId AQUILEIA = SettlementId.of(1L);
    private static final SettlementId FAR_ANCHOR = SettlementId.of(2L);
    private static final SettlementId NOWHERE = SettlementId.of(99L);

    /** Ticks in a logical year; the only age arithmetic these tests need. */
    private static final long TICKS_PER_YEAR = 365L * 24_000L;

    /**
     * A tick far enough along that a founder of any plausible age is representable. A fixture, not
     * a decision: see the class comment.
     */
    private static final long EPOCH = 701_280_000L;

    private static final Persons.FounderRef R0 = new Persons.FounderRef(0);
    private static final Persons.FounderRef R1 = new Persons.FounderRef(1);
    private static final Persons.FounderRef R2 = new Persons.FounderRef(2);
    private static final Persons.FounderRef R3 = new Persons.FounderRef(3);
    private static final Persons.FounderRef R4 = new Persons.FounderRef(4);
    private static final Persons.FounderRef R5 = new Persons.FounderRef(5);
    private static final Persons.FounderRef R6 = new Persons.FounderRef(6);
    private static final Persons.FounderRef R7 = new Persons.FounderRef(7);
    private static final Persons.FounderRef R9 = new Persons.FounderRef(9);

    // --- what a founder is ----------------------------------------------------------------------------

    @Test
    void oneFounderIsAnOrdinaryPersonWithAKnownBirthTimeAndNothingElse() {
        World world = world();
        long born = EPOCH - 40 * TICKS_PER_YEAR;

        Person founder = world.simulation().commitFounding(plan(named("Lucia", AQUILEIA, born,
                BiologicalSex.FEMALE))).get(0);

        assertEquals(PersonId.of(1L), founder.id());
        assertEquals(Optional.of("Lucia"), founder.name());
        assertEquals(AQUILEIA, founder.settlementId());
        assertEquals(Optional.of(SimulationTime.of(born)), founder.birthAt());
        assertEquals(Optional.of(BiologicalSex.FEMALE), founder.biologicalSex());
        assertTrue(founder.alive(), "a founder is a living person");
        assertEquals(List.of(), founder.parents(), "and knows nobody who had them");
        assertEquals(Optional.empty(), founder.canonicalSpouse());
        assertEquals(PersonLocation.atSettlement(), founder.location(),
                "at the settlement their own record already names, and nowhere invented");
        assertEquals(Occupation.UNASSIGNED, founder.occupation(), "no economic role is invented");
        assertFalse(founder.projectionActive(), "and no physical entity is needed to exist");
        assertEquals(0L, founder.projectionEpoch());
    }

    @Test
    void everyFounderCarriesItsOwnBirthTime() {
        World world = world();

        List<Person> founders = world.simulation().commitFounding(plan(
                plain(AQUILEIA, EPOCH, null),
                plain(AQUILEIA, EPOCH - 9 * TICKS_PER_YEAR, null),
                plain(AQUILEIA, EPOCH - 27 * TICKS_PER_YEAR, null),
                plain(AQUILEIA, EPOCH - 71 * TICKS_PER_YEAR, null)));

        assertEquals(List.of(EPOCH, EPOCH - 9 * TICKS_PER_YEAR, EPOCH - 27 * TICKS_PER_YEAR,
                        EPOCH - 71 * TICKS_PER_YEAR),
                founders.stream().map(f -> f.birthAt().orElseThrow().tick()).toList(),
                "four founders, four different ages, and not one shared timestamp");
    }

    @Test
    void aNameMayBeKnownOrUnknownAndNothingIsEverInvented() {
        World world = world();

        List<Person> founders = world.simulation().commitFounding(plan(
                named("Lucia", AQUILEIA, EPOCH - 20 * TICKS_PER_YEAR, BiologicalSex.FEMALE),
                plain(AQUILEIA, EPOCH - 20 * TICKS_PER_YEAR, null)));

        assertEquals(Optional.of("Lucia"), founders.get(0).name());
        assertEquals(Optional.empty(), founders.get(1).name(),
                "a name the world does not have stays unknown; no label is derived from the id");
        assertEquals(Optional.of(BiologicalSex.FEMALE), founders.get(0).biologicalSex());
        assertEquals(Optional.empty(), founders.get(1).biologicalSex());
    }

    @Test
    void everyBiologicalSexIsRecordedExactlyAsStated() {
        World world = world();

        List<Person> founders = world.simulation().commitFounding(plan(
                plain(AQUILEIA, EPOCH, BiologicalSex.MALE),
                plain(AQUILEIA, EPOCH, BiologicalSex.FEMALE),
                plain(AQUILEIA, EPOCH, BiologicalSex.INTERSEX),
                plain(AQUILEIA, EPOCH, null)));

        assertEquals(List.of(Optional.of(BiologicalSex.MALE), Optional.of(BiologicalSex.FEMALE),
                        Optional.of(BiologicalSex.INTERSEX), Optional.empty()),
                founders.stream().map(Person::biologicalSex).toList(),
                "the full canonical vocabulary passes through unchanged, unknown included");
    }

    // --- time ------------------------------------------------------------------------------------------

    @Test
    void aFounderBornAtTheCurrentInstantIsAllowed() {
        World world = world();

        Person founder = world.simulation().commitFounding(plan(plain(AQUILEIA, EPOCH, null))).get(0);

        assertEquals(Optional.of(SimulationTime.of(EPOCH)), founder.birthAt());
        assertEquals(0L, world.simulation().ageOf(founder.id()).orElseThrow().years(),
                "and is a newborn, which is a real state and not an error");
    }

    @Test
    void aFounderBornAfterTheWorldIsRefusedRatherThanClampedOrUnknown() {
        World world = world();

        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> world.simulation().commitFounding(plan(
                        plain(AQUILEIA, EPOCH - 20 * TICKS_PER_YEAR, null),
                        plain(AQUILEIA, EPOCH + 1L, null))));

        assertTrue(refused.getMessage().contains("born after the world already is"),
                refused.getMessage());
        assertEquals(0, world.simulation().persons().size(),
                "one valid founder and one impossible one is a refusal, not a population of one");
        assertEquals(0L, populationOf(world, AQUILEIA));
    }

    @Test
    void aBirthTimeBeforeTheWorldsOriginIsStructurallyImpossible() {
        assertThrows(IllegalArgumentException.class, () -> SimulationTime.of(-1L),
                "the clock refuses a negative tick, so 'born before the world began' cannot even be"
                        + " written down — it is unrepresentable rather than merely rejected");
    }

    @Test
    void ageIsDerivedFromTheBirthTimeAndNeverStored() {
        World world = world();

        Person elder = world.simulation().commitFounding(
                plan(plain(AQUILEIA, EPOCH - 71 * TICKS_PER_YEAR, null))).get(0);

        assertEquals(71L, world.simulation().ageOf(elder.id()).orElseThrow().years());
        assertEquals(71L * TICKS_PER_YEAR,
                world.simulation().lifetimeAt(elder.id(), SimulationTime.of(EPOCH)).orElseThrow(),
                "lifetime is answered in ticks and the human reading is a conversion of it");
        assertEquals(false, world.simulation().isAgeDependent(elder.id()).orElseThrow(),
                "an elder is not age-dependent, and the age was never a stored field to fall behind");
    }

    // --- identity --------------------------------------------------------------------------------------

    @Test
    void identitiesAreAllocatedInFounderOrderContiguously() {
        World world = world();

        List<Person> founders = world.simulation().commitFounding(plan(
                named("A", AQUILEIA, EPOCH, null), named("B", AQUILEIA, EPOCH, null),
                named("C", AQUILEIA, EPOCH, null), named("D", AQUILEIA, EPOCH, null)));

        assertEquals(List.of(PersonId.of(1L), PersonId.of(2L), PersonId.of(3L), PersonId.of(4L)),
                founders.stream().map(Person::id).toList(),
                "ordinal n is the n-th id, contiguously, by the ordinary max + 1 law");
        assertEquals(founders, world.simulation().persons().all(), "and creation order is founder order");
    }

    @Test
    void aRefusedPlanConsumesNoIdentity() {
        World world = world();

        assertThrows(IllegalArgumentException.class, () -> world.simulation().commitFounding(plan(
                named("A", AQUILEIA, EPOCH, null), named("B", AQUILEIA, EPOCH, null),
                plain(AQUILEIA, EPOCH + 1L, null))));

        List<Person> founders = world.simulation().commitFounding(plan(
                named("A", AQUILEIA, EPOCH, null), named("B", AQUILEIA, EPOCH, null)));

        assertEquals(List.of(PersonId.of(1L), PersonId.of(2L)),
                founders.stream().map(Person::id).toList(),
                "the corrected plan allocates the ids the failed one would have, because a refusal"
                        + " left no gap behind");
    }

    @Test
    void aFounderReferenceNeverReachesTheRecord() {
        World world = world();
        List<FoundingHousehold> households = List.of(household(AQUILEIA, R0, R1));
        List<Founding.SpousePair> pairs = List.of(new Founding.SpousePair(R0, R1));

        List<Person> founders = world.simulation().commitFounding(plan(households, pairs,
                named("A", AQUILEIA, EPOCH, BiologicalSex.MALE), named("B", AQUILEIA, EPOCH, null)));

        // The whole of what a founder is, field by field. Anything the mechanism had smuggled onto
        // the record — a founder flag, a founding ordinal, a stored age — would be an extra
        // component here and this equality would stop holding.
        Person first = new Person(PersonId.of(1L), Optional.of("A"), AQUILEIA, true, 0L, false,
                List.of(), Optional.of(PersonId.of(2L)), Optional.of(SimulationTime.of(EPOCH)),
                PersonLocation.atSettlement(), Occupation.UNASSIGNED, Optional.of(BiologicalSex.MALE));
        Person second = new Person(PersonId.of(2L), Optional.of("B"), AQUILEIA, true, 0L, false,
                List.of(), Optional.empty(), Optional.of(SimulationTime.of(EPOCH)),
                PersonLocation.atSettlement(), Occupation.UNASSIGNED, Optional.empty());

        assertEquals(List.of(first, second), founders,
                "a founder is an ordinary person, and the plan-local reference went nowhere near it");
    }

    // --- settlements -----------------------------------------------------------------------------------

    @Test
    void foundingPlansSettlementCountsExactly() {
        World world = world();

        world.simulation().commitFounding(plan(
                plain(AQUILEIA, EPOCH, null), plain(AQUILEIA, EPOCH, null),
                plain(AQUILEIA, EPOCH, null), plain(FAR_ANCHOR, EPOCH, null)));

        assertEquals(3L, populationOf(world, AQUILEIA));
        assertEquals(1L, populationOf(world, FAR_ANCHOR));
        assertEquals(world.simulation().livingPopulationOf(AQUILEIA),
                populationOf(world, AQUILEIA),
                "the stored count is the authoritative identities, with nothing to reconcile");
        assertEquals(world.simulation().livingPopulationOf(FAR_ANCHOR), populationOf(world, FAR_ANCHOR));
    }

    @Test
    void anUnknownSettlementRefusesTheWholePlan() {
        World world = world();

        assertThrows(IllegalArgumentException.class, () -> world.simulation().commitFounding(plan(
                plain(AQUILEIA, EPOCH, null), plain(NOWHERE, EPOCH, null))));

        assertEquals(0, world.simulation().persons().size());
        assertEquals(0L, populationOf(world, AQUILEIA));
    }

    @Test
    void aHouseholdInASettlementThatDoesNotExistRefusesTheWholePlan() {
        World world = world();
        List<FoundingHousehold> households = List.of(household(NOWHERE, R0));

        assertThrows(IllegalArgumentException.class,
                () -> world.simulation().commitFounding(plan(households, plain(AQUILEIA, EPOCH, null))));

        assertEquals(0, world.simulation().persons().size());
        assertEquals(0, world.simulation().households().size());
    }

    // --- households ------------------------------------------------------------------------------------

    @Test
    void explicitMembershipIsExact() {
        World world = world();
        List<FoundingHousehold> households = List.of(
                household(AQUILEIA, R0, R1, R3), household(AQUILEIA, R2, R4));

        List<Person> founders = world.simulation().commitFounding(plan(households,
                named("A", AQUILEIA, EPOCH, null), named("B", AQUILEIA, EPOCH, null),
                named("C", AQUILEIA, EPOCH, null), named("D", AQUILEIA, EPOCH, null),
                named("E", AQUILEIA, EPOCH, null)));

        List<Household> householdsInWorld = world.simulation().households().all();
        assertEquals(2, householdsInWorld.size());
        assertEquals(List.of(founders.get(0).id(), founders.get(1).id(), founders.get(3).id()),
                householdsInWorld.get(0).members(),
                "exactly who the plan said, in the order it said it");
        assertEquals(List.of(founders.get(2).id(), founders.get(4).id()),
                householdsInWorld.get(1).members());
        assertEquals(Optional.empty(), householdsInWorld.get(0).home(), "and no house is invented");
    }

    @Test
    void aPopulationMayBeFoundedWithNoHouseholdsAtAll() {
        World world = world();

        world.simulation().commitFounding(plan(named("A", AQUILEIA, EPOCH, null)));

        assertEquals(0, world.simulation().households().size());
        assertEquals(1L, populationOf(world, AQUILEIA), "and it is still a real, counted person");
    }

    @Test
    void aHouseholdNamingNobodyIsAPlanDefectRatherThanAnInitialState() {
        World world = world();
        List<FoundingHousehold> households = List.of(household(AQUILEIA));

        assertThrows(IllegalArgumentException.class,
                () -> world.simulation().commitFounding(plan(households, plain(AQUILEIA, EPOCH, null))));

        assertEquals(0, world.simulation().persons().size());
    }

    @Test
    void aFounderCannotBeAddedToOneHouseholdTwice() {
        World world = world();
        List<FoundingHousehold> households = List.of(household(AQUILEIA, R0, R1, R1));

        assertThrows(IllegalArgumentException.class,
                () -> world.simulation().commitFounding(plan(households,
                        plain(AQUILEIA, EPOCH, null), plain(AQUILEIA, EPOCH, null))));

        assertEquals(0, world.simulation().persons().size());
        assertEquals(0, world.simulation().households().size());
    }

    @Test
    void aFounderCannotBeClaimedByTwoHouseholds() {
        World world = world();
        List<FoundingHousehold> households =
                List.of(household(AQUILEIA, R0, R1), household(AQUILEIA, R0));

        assertThrows(IllegalArgumentException.class,
                () -> world.simulation().commitFounding(plan(households,
                        plain(AQUILEIA, EPOCH, null), plain(AQUILEIA, EPOCH, null))));

        assertEquals(0, world.simulation().persons().size());
        assertEquals(0, world.simulation().households().size(),
                "and the first household was not left behind holding a member of a refused world");
    }

    @Test
    void aHouseholdMayNotHoldPeopleFromAnotherSettlement() {
        World world = world();
        List<FoundingHousehold> households = List.of(household(AQUILEIA, R0, R1));

        assertThrows(IllegalArgumentException.class,
                () -> world.simulation().commitFounding(plan(households,
                        plain(AQUILEIA, EPOCH, null), plain(FAR_ANCHOR, EPOCH, null))));

        assertEquals(0, world.simulation().persons().size());
    }

    @Test
    void aHouseholdReferenceNamingNobodyRefusesTheWholePlan() {
        World world = world();
        List<FoundingHousehold> households = List.of(household(AQUILEIA, R7));

        assertThrows(IllegalArgumentException.class,
                () -> world.simulation().commitFounding(plan(households, plain(AQUILEIA, EPOCH, null))));

        assertEquals(0, world.simulation().persons().size());
        assertEquals(0, world.simulation().households().size());
    }

    @Test
    void membershipClaimsCoResidenceAndNothingElse() {
        World world = world();
        List<FoundingHousehold> households = List.of(household(AQUILEIA, R0, R1));

        List<Person> founders = world.simulation().commitFounding(plan(households,
                named("A", AQUILEIA, EPOCH, null), named("B", AQUILEIA, EPOCH, null)));

        for (Person founder : founders) {
            assertEquals(List.of(), founder.parents(),
                    "living together is not kinship, and the model asserts no genealogy it did not"
                            + " witness — their parents are unknown, not proven absent");
            assertEquals(Optional.empty(), founder.canonicalSpouse(),
                    "and it is not a partnership either");
        }
    }

    // --- spouse links ----------------------------------------------------------------------------------

    @Test
    void anExplicitPairIsEstablishedOnTheLowerIdEndpoint() {
        World world = world();
        List<Founding.SpousePair> pairs = List.of(new Founding.SpousePair(R0, R2));

        List<Person> founders = world.simulation().commitFounding(plan(List.of(), pairs,
                named("A", AQUILEIA, EPOCH, null), named("B", AQUILEIA, EPOCH, null),
                named("C", AQUILEIA, EPOCH, null)));

        assertEquals(Optional.of(founders.get(2).id()), founders.get(0).canonicalSpouse(),
                "the link is stored once, on the lower id, exactly as every other spouse link is");
        assertEquals(Optional.empty(), founders.get(2).canonicalSpouse());
        assertEquals(Optional.of(founders.get(2).id()), world.simulation().spouseOf(founders.get(0).id()));
        assertEquals(Optional.of(founders.get(0).id()),
                world.simulation().spouseOf(founders.get(2).id()),
                "and the other endpoint is answered from the derived index");
    }

    @Test
    void theOrientationOfAPairCannotChangeWhatIsStored() {
        World forward = world();
        World reversed = world();
        Persons.Founder[] people = {
                named("A", AQUILEIA, EPOCH, null), named("B", AQUILEIA, EPOCH, null),
                named("C", AQUILEIA, EPOCH, null), named("D", AQUILEIA, EPOCH, null),
                named("E", AQUILEIA, EPOCH, null), named("F", AQUILEIA, EPOCH, null)};

        forward.simulation().commitFounding(
                new Founding(List.of(people), List.of(), List.of(new Founding.SpousePair(R2, R5))));
        reversed.simulation().commitFounding(
                new Founding(List.of(people), List.of(), List.of(new Founding.SpousePair(R5, R2))));

        assertEquals(forward.simulation().persons().all(), reversed.simulation().persons().all(),
                "pair(2, 5) and pair(5, 2) are the same statement about the same two people");
        assertEquals(Optional.of(PersonId.of(6L)), spouseLinkOf(forward, 3L),
                "and both land on founder 2, the lower id");
        assertEquals(Optional.of(PersonId.of(6L)), spouseLinkOf(reversed, 3L));
    }

    @Test
    void aFounderCannotBeTheirOwnSpouse() {
        World world = world();
        List<Founding.SpousePair> pairs = List.of(new Founding.SpousePair(R1, R1));

        assertThrows(IllegalArgumentException.class,
                () -> world.simulation().commitFounding(plan(List.of(), pairs,
                        plain(AQUILEIA, EPOCH, null), plain(AQUILEIA, EPOCH, null))));

        assertEquals(0, world.simulation().persons().size());
    }

    @Test
    void aFounderCannotReceiveASecondSpouse() {
        World world = world();
        List<Founding.SpousePair> pairs =
                List.of(new Founding.SpousePair(R0, R1), new Founding.SpousePair(R0, R2));

        assertThrows(IllegalArgumentException.class,
                () -> world.simulation().commitFounding(plan(List.of(), pairs,
                        plain(AQUILEIA, EPOCH, null), plain(AQUILEIA, EPOCH, null),
                        plain(AQUILEIA, EPOCH, null), plain(AQUILEIA, EPOCH, null))));

        assertEquals(0, world.simulation().persons().size(),
                "the first pair was valid and was still not committed: a conflict anywhere in the plan"
                        + " refuses all of it");
    }

    @Test
    void aPairReferringToNobodyRefusesTheWholePlan() {
        World world = world();
        List<Founding.SpousePair> pairs = List.of(new Founding.SpousePair(R0, R9));

        assertThrows(IllegalArgumentException.class,
                () -> world.simulation().commitFounding(plan(List.of(), pairs,
                        plain(AQUILEIA, EPOCH, null), plain(AQUILEIA, EPOCH, null))));

        assertEquals(0, world.simulation().persons().size());
    }

    @Test
    void fertilityBiologyIsNotAConditionOfACanonicalPair() {
        World world = world();
        long thirty = EPOCH - 30 * TICKS_PER_YEAR;
        List<Founding.SpousePair> pairs =
                List.of(new Founding.SpousePair(R0, R1), new Founding.SpousePair(R2, R3));

        List<Person> founders = world.simulation().commitFounding(plan(List.of(), pairs,
                plain(AQUILEIA, thirty, BiologicalSex.MALE), plain(AQUILEIA, thirty, BiologicalSex.MALE),
                plain(AQUILEIA, thirty, null), plain(AQUILEIA, thirty, null)));

        assertEquals(4, founders.size());
        assertEquals(Optional.of(founders.get(1).id()), world.simulation().spouseOf(founders.get(0).id()),
                "two men of fertile age are recorded as married without complaint");
        assertEquals(Optional.of(founders.get(3).id()), world.simulation().spouseOf(founders.get(2).id()),
                "and so are two people whose biology the world does not know");
    }

    // --- history ---------------------------------------------------------------------------------------

    @Test
    void foundingWritesNoHistoryAtAll() {
        World world = world();
        List<HistoricalFact> before = List.copyOf(world.simulation().history().all());
        long thirty = EPOCH - 30 * TICKS_PER_YEAR;
        List<FoundingHousehold> households = List.of(household(AQUILEIA, R0, R1, R2));
        List<Founding.SpousePair> pairs = List.of(new Founding.SpousePair(R0, R1));

        world.simulation().commitFounding(plan(households, pairs,
                plain(AQUILEIA, thirty, BiologicalSex.MALE), plain(AQUILEIA, thirty, BiologicalSex.FEMALE),
                plain(AQUILEIA, EPOCH - 8 * TICKS_PER_YEAR, null)));

        assertEquals(before, world.simulation().history().all(),
                "a founder predates the record, so there is no birth to witness and no substitute"
                        + " fact to invent in its place");
        assertEquals(0L, births(world.simulation()));
    }

    // --- atomicity -------------------------------------------------------------------------------------

    @Test
    void everyMalformedPlanLeavesTheWorldExactlyAsItWas() {
        List<Malformed> malformed = List.of(
                new Malformed("a name the model refuses", () -> plan(
                        named("A", AQUILEIA, EPOCH, null), named("   ", AQUILEIA, EPOCH, null))),
                new Malformed("a founder born after the world", () -> plan(
                        named("A", AQUILEIA, EPOCH, null), plain(AQUILEIA, EPOCH + 1L, null))),
                new Malformed("a settlement that is not there", () -> plan(
                        named("A", AQUILEIA, EPOCH, null), named("B", NOWHERE, EPOCH, null))),
                new Malformed("a household naming no founder", () -> plan(
                        List.of(household(AQUILEIA, R7)), plain(AQUILEIA, EPOCH, null))),
                new Malformed("a pair naming no founder", () -> plan(List.of(),
                        List.of(new Founding.SpousePair(R0, R9)),
                        plain(AQUILEIA, EPOCH, null), plain(AQUILEIA, EPOCH, null))),
                new Malformed("a founder in two households", () -> plan(
                        List.of(household(AQUILEIA, R0), household(AQUILEIA, R0, R1)),
                        plain(AQUILEIA, EPOCH, null), plain(AQUILEIA, EPOCH, null))),
                new Malformed("a founder with a second spouse", () -> plan(List.of(),
                        List.of(new Founding.SpousePair(R0, R1), new Founding.SpousePair(R0, R2)),
                        plain(AQUILEIA, EPOCH, null), plain(AQUILEIA, EPOCH, null),
                        plain(AQUILEIA, EPOCH, null))),
                new Malformed("a self-spouse", () -> plan(List.of(),
                        List.of(new Founding.SpousePair(R1, R1)),
                        plain(AQUILEIA, EPOCH, null), plain(AQUILEIA, EPOCH, null))),
                new Malformed("a member of another settlement's household", () -> plan(
                        List.of(household(AQUILEIA, R0, R1)),
                        plain(AQUILEIA, EPOCH, null), plain(FAR_ANCHOR, EPOCH, null))));

        for (Malformed candidate : malformed) {
            World world = world();
            List<Person> peopleBefore = world.simulation().persons().all();
            List<Household> householdsBefore = world.simulation().households().all();
            List<Settlement> settlementsBefore = world.simulation().settlements().all();
            List<HistoricalFact> historyBefore = world.simulation().history().all();

            assertThrows(IllegalArgumentException.class,
                    () -> world.simulation().commitFounding(candidate.plan().get()),
                    candidate.description());

            assertEquals(peopleBefore, world.simulation().persons().all(), candidate.description());
            assertEquals(householdsBefore, world.simulation().households().all(), candidate.description());
            assertEquals(settlementsBefore, world.simulation().settlements().all(), candidate.description());
            assertEquals(historyBefore, world.simulation().history().all(), candidate.description());
            assertEquals(PersonId.of(1L),
                    world.simulation().createPerson("Next", AQUILEIA, Optional.empty()).id(),
                    candidate.description() + " — and the next identity is still the first one");
        }
    }

    @Test
    void anEmptyPlanTouchesNothing() {
        World world = world();
        List<HistoricalFact> before = List.copyOf(world.simulation().history().all());

        assertEquals(List.of(), world.simulation().commitFounding(new Founding(List.of(), List.of(), List.of())));

        assertEquals(0, world.simulation().persons().size());
        assertEquals(0, world.simulation().households().size());
        assertEquals(before, world.simulation().history().all());
    }

    // --- existing world --------------------------------------------------------------------------------

    @Test
    void foundingRefusesAWorldThatAlreadyHasPeople() {
        World world = world();
        world.simulation().createPerson("Existing", AQUILEIA, Optional.empty());
        List<Person> before = world.simulation().persons().all();

        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> world.simulation().commitFounding(plan(named("A", AQUILEIA, EPOCH, null))));

        assertTrue(refused.getMessage().contains("initial population"), refused.getMessage());
        assertEquals(before, world.simulation().persons().all(),
                "and the civilization that was already there is exactly as it was");
        assertEquals(1L, populationOf(world, AQUILEIA));
        assertEquals(0, world.simulation().households().size());
    }

    // --- persistence -----------------------------------------------------------------------------------

    @Test
    void aFoundedWorldSurvivesASaveAndRestartWithoutCorrection() {
        World world = world();
        long forty = EPOCH - 40 * TICKS_PER_YEAR;
        long nine = EPOCH - 9 * TICKS_PER_YEAR;
        long sixtySix = EPOCH - 66 * TICKS_PER_YEAR;
        long thirtyThree = EPOCH - 33 * TICKS_PER_YEAR;
        List<FoundingHousehold> households = List.of(household(AQUILEIA, R0, R1, R2));
        List<Founding.SpousePair> pairs = List.of(new Founding.SpousePair(R2, R3));

        world.simulation().commitFounding(plan(households, pairs,
                named("Lucia", AQUILEIA, forty, BiologicalSex.FEMALE),
                plain(AQUILEIA, nine, BiologicalSex.MALE),
                named("Tullia", AQUILEIA, sixtySix, null),
                named("Oren", FAR_ANCHOR, thirtyThree, BiologicalSex.FEMALE)));
        List<Person> people = world.simulation().persons().all();
        List<Household> householdsInWorld = world.simulation().households().all();
        List<Settlement> settlements = world.simulation().settlements().all();
        List<HistoricalFact> history = List.copyOf(world.simulation().history().all());

        WorldSimulation reloaded = reload(world.simulation());

        assertEquals(people, reloaded.persons().all(), "ids, names, birth times and biology, exactly");
        assertEquals(householdsInWorld, reloaded.households().all());
        assertEquals(settlements, reloaded.settlements().all());
        assertEquals(history, reloaded.history().all());
        assertEquals(3L, reloaded.livingPopulationOf(AQUILEIA));
        assertEquals(1L, reloaded.livingPopulationOf(FAR_ANCHOR));
        assertEquals(List.of(), reloaded.populationCorrections(),
                "a stored count that already agrees with the identities needs no reconciliation");
        assertEquals(66L, reloaded.ageOf(PersonId.of(3L)).orElseThrow().years(),
                "and age is still derived from the stored birth time on the other side of a restart");
        assertEquals(Optional.of(PersonId.of(4L)), spouseLinkOf(reloaded, 3L),
                "with the spouse link on the same endpoint it was on before the save");
    }

    // --- builders --------------------------------------------------------------------------------------

    private record Malformed(String description, Supplier<Founding> plan) {
    }

    private record World(WorldSimulation simulation) {
    }

    private static Persons.Founder named(String name, SettlementId settlementId, long birthAt,
            BiologicalSex sex) {
        return new Persons.Founder(Optional.of(name), settlementId, SimulationTime.of(birthAt),
                Optional.ofNullable(sex));
    }

    private static Persons.Founder plain(SettlementId settlementId, long birthAt, BiologicalSex sex) {
        return new Persons.Founder(Optional.empty(), settlementId, SimulationTime.of(birthAt),
                Optional.ofNullable(sex));
    }

    private static FoundingHousehold household(SettlementId settlementId, Persons.FounderRef... members) {
        return new FoundingHousehold(settlementId, List.of(members));
    }

    /** A plan with founders only: no households, no pairs. */
    private static Founding plan(Persons.Founder... founders) {
        return new Founding(List.of(founders), List.of(), List.of());
    }

    /** A plan with households and no pairs. */
    private static Founding plan(List<FoundingHousehold> households, Persons.Founder... founders) {
        return new Founding(List.of(founders), households, List.of());
    }

    /** The whole plan, for the tests that need all three parts. */
    private static Founding plan(List<FoundingHousehold> households, List<Founding.SpousePair> pairs,
            Persons.Founder... founders) {
        return new Founding(List.of(founders), households, pairs);
    }

    private static Optional<PersonId> spouseLinkOf(World world, long personId) {
        return world.simulation().persons().find(PersonId.of(personId)).orElseThrow().canonicalSpouse();
    }

    private static Optional<PersonId> spouseLinkOf(WorldSimulation simulation, long personId) {
        return simulation.persons().find(PersonId.of(personId)).orElseThrow().canonicalSpouse();
    }

    private static long births(WorldSimulation simulation) {
        return simulation.history().all().stream().filter(PersonBorn.class::isInstance).count();
    }

    private static long populationOf(World world, SettlementId settlementId) {
        return world.simulation().settlements().find(settlementId).orElseThrow().population();
    }

    /**
     * Two settlements and no people, with the clock far enough along for a founder's birth time to
     * be representable. Both settlements are found at that tick, so the history a founding test
     * compares against is the two founding facts and nothing else.
     */
    private static World world() {
        SimulationContext context = new SimulationContext(SimulationTime.of(EPOCH), UNREADABLE_WORLD,
                Settlements.empty(), WorldHistory.empty(),
                new SimulationRandom(SimulationData.DEFAULT_SEED), Persons.empty(), Buildings.empty(),
                Households.empty());
        WorldSimulation simulation = new WorldSimulation(context, List.of());
        simulation.foundSettlement("Aquileia", WorldPosition.overworld(64, -32));
        simulation.foundSettlement("FarAnchor", WorldPosition.overworld(-512, 512));
        return new World(simulation);
    }

    private static WorldSimulation reload(WorldSimulation simulation) {
        // The production source of a document rather than a hand-built one, so the pair state a
        // founded world holds travels through the round trip with everything else.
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
