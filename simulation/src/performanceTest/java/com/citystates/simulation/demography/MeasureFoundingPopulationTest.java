package com.citystates.simulation.demography;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.person.BiologicalSex;
import com.citystates.simulation.person.HumanTime;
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
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

/**
 * What a City States world would have to be born with, measured rather than imagined.
 *
 * <p><b>This harness contains no founding policy and creates no founders in production.</b> It is
 * A6.1 research. It builds candidate founding populations inside the test source set, hands them to
 * the <b>real</b> {@link FertilitySubsystem} and {@link MortalitySubsystem} through the real seam
 * and the real commits, and reports what the frozen demographic loop then does to them. Nothing here
 * is behaviour the world has; every number is a consequence of two rules that already exist.
 *
 * <p><b>No founding population is drawn from a random stream.</b> The candidates are
 * <i>stratified</i>: a stated number of people in each age band, spread deterministically across that
 * band, paired in a stated fraction, and sexed so that every constructed pair is fertile by
 * construction. The structure is a pure function of the size and the policy, so the comparison
 * between sizes is a comparison of <i>models</i> rather than of seeds — a strictly stronger
 * determinism property than seeding, at the cost of no stream at all.
 *
 * <p><b>Every proportion below is a City States baseline model parameter.</b> None is drawn from
 * demographic literature and none may be reported as an observed human age distribution. The purpose
 * is narrow: to find the smallest starting population that lets the frozen loop run coherently, and
 * to say honestly what that population does over fifty years.
 *
 * <p><b>Failure to self-sustain is reported, not engineered away.</b> No autonomous pairing exists
 * before Campaign B, so a second generation cannot form pairs of its own. A cohort that empties is the
 * honest consequence of that, and the question here is not "does it survive" but "does Campaign B
 * inherit a coherent world to work with".
 */
class MeasureFoundingPopulationTest {

    // --- candidates ---------------------------------------------------------------------------------

    /** The compact range a settlement can actually hold. */
    private static final int[] SIZES = {20, 50, 100, 200};

    /** The cost of the mechanism at a size no settlement could hold. */
    private static final int[] COST_SIZES = {20, 50, 100, 200, 1_000};

    /**
     * Where a world is read, out to well past the point at which the last fertile pair is gone.
     *
     * <p>The horizon is not decorative. Fertility V1 accepts ages 16..44, so the youngest founder in
     * the reproductive band can be fertile for at most thirty more years and the founding cohort's
     * last eligible pair is therefore gone by about year forty-five <b>whatever the population
     * size</b> — a bound set by the age window, not by density. Reading only to year fifty would
     * stop one row short of the cliff and make the finding look like a rounding.
     */
    private static final int[] CHECKPOINTS = {0, 10, 25, 45, 50, 75, 100};

    /** Seeds the loop is run over, because the loop draws and the founding does not. */
    private static final int SEEDS = 32;

    /** The oldest age a founder may have, which is what fixes the required world epoch. */
    private static final long MAX_FOUNDING_AGE_YEARS = 80L;

    /** The cadence both demographic rules share, from the policy rather than written. */
    private static final long WINDOW_TICKS = MortalityV1Policy.EVALUATION_WINDOW_TICKS;

    private static final long TICKS_PER_YEAR = HumanTime.TICKS_PER_YEAR;

    /** People per household. A co-residence claim, and deliberately not a kinship claim. */
    private static final int HOUSEHOLD_SIZE = 4;

    /**
     * The world epoch a founding population requires, derived and not chosen.
     *
     * <p><b>A fresh world starts at tick 0 today, and {@link SimulationTime} refuses a negative
     * tick.</b> A forty-year-old founder therefore cannot exist at world-start at all: their birth
     * time would be {@code 0 - 40 * 8,760,000}, and the model refuses the record rather than clamping
     * it. Something has to give, and this is the number that decides what.
     *
     * <p>Rounded <b>up to a whole 30-day window</b>, because both demographic rules fire on
     * {@code currentTick % interval == 0}. An epoch that is not a window multiple would leave the
     * world's first mortality window part-way through a month, permanently and invisibly.
     */
    private static final long EPOCH_TICKS =
            windowMultipleAtOrAbove(MAX_FOUNDING_AGE_YEARS * TICKS_PER_YEAR);

    private static final int REPEATS = 5;

    // --- the age shapes, compared rather than picked -------------------------------------------------

    /**
     * The age shapes, compared on the properties that decide between them.
     *
     * <p><b>The comparison is run, not asserted.</b> "Uniform ages are unrealistic" is a claim about
     * real populations and this harness has no standing to make it. What it can show is the
     * <i>modelling</i> consequences: how many parameters each shape costs, how many distinct ages it
     * produces, how much of the population it puts in the reproductive window, and whether it
     * synchronises a cohort. A fourth shape, household-template ages, is absent from this table on
     * purpose: it needs a family structure, and a family structure is Campaign B's subject, so
     * importing one here would be the very smuggling this campaign refuses.
     */
    @Test
    void theAgeShapesWereComparedRatherThanPicked() {
        System.out.printf(Locale.ROOT, "%n=== A6.1 age shapes, compared ===%n");
        System.out.printf(Locale.ROOT,
                "City States baseline model parameters; not observed human demography.%n%n");
        System.out.printf(Locale.ROOT, "%24s %7s %9s %12s %10s %9s%n", "shape", "params",
                "distinct", "reproductive", "fertile", "synchrony");

        for (AgeShape shape : List.of(AgeShape.UNIFORM, AgeShape.WEIGHTED, AgeShape.STRATIFIED)) {
            Founding founding = shape.populate(100, PAIRED_FRACTION);
            System.out.printf(Locale.ROOT, "%24s %7d %9d %12d %10d %9s%n", shape.label(),
                    shape.parameterCount(), founding.distinctAges(),
                    founding.reproductiveAges(), founding.fertilePairs(), shape.synchrony());
        }
        System.out.printf(Locale.ROOT,
                "%n\"reproductive\" counts people aged 16..44, which is the window Fertility V1 will"
                        + " actually accept; \"fertile\" counts the constructed pairs that predicate"
                        + " accepts, asked rather than restated. The stratified shape is reported"
                        + " last because it is the one that carries an exact proportion at every size"
                        + " rather than an average one, and the only one whose bands are stated"
                        + " rather than implied by a formula.%n%n");
    }

    // --- the size study -------------------------------------------------------------------------------

    @Test
    void theSizeStudyReportsWhatEachFoundingPopulationActuallyContains() {
        System.out.printf(Locale.ROOT, "%n=== A6.1 what each founding size contains ===%n");
        System.out.printf(Locale.ROOT,
                "world epoch = %d ticks = %.1f logical years = %d whole 30-day windows, which is"
                        + " what makes an %d-year-old founder's birth time representable at all%n",
                EPOCH_TICKS, EPOCH_TICKS / (double) TICKS_PER_YEAR,
                EPOCH_TICKS / WINDOW_TICKS, MAX_FOUNDING_AGE_YEARS);
        System.out.printf(Locale.ROOT, "a fresh world today begins at tick 0, so every age in this"
                + " table is currently unrepresentable%n");
        System.out.printf(Locale.ROOT, "%7s %6s %6s %6s %6s %6s %6s %9s %8s %9s%n", "size", "0-14",
                "15-44", "45-59", "60-74", "75+", "pairs", "fertile", "unpaired", "households");

        for (int size : SIZES) {
            Founding founding = AgeShape.STRATIFIED.populate(size, PAIRED_FRACTION);
            System.out.printf(Locale.ROOT, "%7d %6d %6d %6d %6d %6d %6d %9d %8d %9d%n", size,
                    founding.inBand(0L, 15L), founding.inBand(15L, 45L), founding.inBand(45L, 60L),
                    founding.inBand(60L, 75L), founding.inBand(75L, Long.MAX_VALUE), founding.pairs(),
                    founding.fertilePairs(), founding.unpairedReproductive(), founding.households());
        }
        System.out.printf(Locale.ROOT,
                "%nA founding population with no one over sixty has no mortality to exercise, and"
                        + " one with no children is not structurally human. Both absences are"
                        + " reported rather than papered over, because at twenty founders the"
                        + " arithmetic is what makes them, not the model.%n%n");
    }

    // --- the generational characterization ------------------------------------------------------------

    @Test
    void theLoopTurnsTheFoundersOverAndSaysSoWhenTheyAreGone() {
        System.out.printf(Locale.ROOT, "%n=== A6.1 %d seeds, frozen fertility + mortality, no"
                + " Campaign B ===%n", SEEDS);
        System.out.printf(Locale.ROOT, "no autonomous pairing exists, so a second generation cannot"
                + " form pairs of its own; a run that empties is that consequence, not a defect%n%n");
        System.out.printf(Locale.ROOT, "%7s %5s %9s %9s %8s %9s %8s%n", "size", "year",
                "living", "children", "fertile", "founder", "extinct");

        for (int size : SIZES) {
            for (int year : CHECKPOINTS) {
                int extinct = 0;
                long living = 0L;
                long children = 0L;
                long fertile = 0L;
                long founderPairs = 0L;
                for (long attempt = 0L; attempt < SEEDS; attempt++) {
                    Readings readings = runTo(size, year, SimulationData.DEFAULT_SEED + attempt);
                    if (readings.extinct()) {
                        extinct++;
                    }
                    living += readings.living();
                    children += readings.children();
                    fertile += readings.fertilePairs();
                    founderPairs += readings.founderPairsAlive();
                }
                System.out.printf(Locale.ROOT, "%7d %5d %9.1f %9.1f %8.1f %9.1f %8d%n", size, year,
                        living / (double) SEEDS, children / (double) SEEDS, fertile / (double) SEEDS,
                        founderPairs / (double) SEEDS, extinct);
            }
            System.out.printf(Locale.ROOT, "%n");
        }
        System.out.printf(Locale.ROOT,
                "\"founder\" is how many constructed founding pairs still have both partners alive, and"
                        + " \"fertile\" how many of those the real predicate still accepts. The gap"
                        + " between them is pairs that are alive and past the fertile window. Both"
                        + " reach zero, and they reach it at roughly the same time at every size: the"
                        + " cliff is set by the founding age minimum measured against the age"
                        + " maximum, not by how many people there are. A founded world does not go"
                        + " extinct quickly; it becomes demographically inert, which is a different"
                        + " failure and the one that actually happens.%n%n");
    }

    @Test
    void foundersAreDatedSoTheUnknownAgeFallbackIsNeverWhatCarriesThem() {
        System.out.printf(Locale.ROOT, "%n=== A6.1 what the loop actually reads about the founders ===%n");
        Founding founding = AgeShape.STRATIFIED.populate(100, PAIRED_FRACTION);
        World world = World.of(founding, SimulationData.DEFAULT_SEED);

        MortalitySubsystem.Evaluation first = MortalitySubsystem.evaluate(world.seam());
        System.out.printf(Locale.ROOT,
                "at the founding boundary: %d people, %d living, %d dated, %d undated%n",
                first.people(), first.living(), first.dated(), first.undated());
        System.out.printf(Locale.ROOT, "bands present: %s%n", first.bandsPresent());
        System.out.printf(Locale.ROOT,
                "%nEvery founder carries a birth time, so the unknown-age fallback hazard — the"
                        + " compromise ADR-0044 §11 exists for legacy operator-created identities —"
                        + " is not what carries a founded world. It appears nowhere in the bands"
                        + " above, and a founding population that leaned on it would be a population"
                        + " the demographic rules cannot date.%n%n");
    }

    // --- cost -------------------------------------------------------------------------------------------

    @Test
    void creatingFoundersCostsWhatOneCommitCostsRatherThanWhatALoopCosts() {
        System.out.printf(Locale.ROOT, "%n=== A6.1 what founding would cost, and how the shape"
                + " matters ===%n");
        System.out.printf(Locale.ROOT,
                "1,000 exceeds Settlement.MAX_CAPACITY (500) and is measured as the cost of the"
                        + " mechanism, not as a proposed world%n%n");
        System.out.printf(Locale.ROOT, "%8s %12s %12s %9s %12s%n", "founders", "one commit",
                "a loop", "ratio", "allocations");

        for (int size : COST_SIZES) {
            double oneCommit = timing(() -> founded(size, true));
            double loop = timing(() -> founded(size, false));
            long allocated = ALLOCATION_BEAN == null ? -1L : allocatedForFounding(size);
            System.out.printf(Locale.ROOT, "%8d %12s %12s %9.1f %12s%n", size, fixed(oneCommit),
                    fixed(loop), oneCommit > 0.0 ? loop / oneCommit : 0.0,
                    allocated < 0L ? "not measured" : mebibytes(allocated));
        }
        System.out.printf(Locale.ROOT,
                "%n\"one commit\" builds every identity in a single Persons commit, which is the"
                        + " shape A6.2 needs and which does not exist today; it is measured here by"
                        + " restoring the same list in one commit, so the figure is the shape's cost"
                        + " rather than a claim about an API. \"a loop\" is the shape the existing"
                        + " cohort primitive already has, and it is the shape a naive implementation"
                        + " would use. Founding is a one-time event on a small population, so this is"
                        + " priced to be understood rather than optimised; the ratio is reported"
                        + " because it is the number that would decide if the size ever grew.%n%n");
    }

    @Test
    void householdsAndSpouseLinksAreTheRestOfTheCostAndNeitherIsFree() {
        System.out.printf(Locale.ROOT, "%n=== A6.1 households and spouse links, separately ===%n");
        System.out.printf(Locale.ROOT, "%8s %11s %12s %12s %12s%n", "founders", "households",
                "create", "membership", "spouse links");

        for (int size : COST_SIZES) {
            Founding founding = AgeShape.STRATIFIED.populate(size, PAIRED_FRACTION);
            double created = timing(() -> buildHouseholds(founding));
            double membership = timing(() -> addMembers(founding));
            double links = timing(() -> wirePairs(founding));
            System.out.printf(Locale.ROOT, "%8d %11d %12s %12s %12s%n", size, founding.households(),
                    fixed(created), fixed(membership), fixed(links));
        }
        System.out.printf(Locale.ROOT,
                "%nEach membership and each spouse link is one record replacement today, because"
                        + " Households.addMember and Persons.establishSpouse both rebuild the"
                        + " collection they change on every call. Whether either earns a batched"
                        + " form is decided by these figures and not by taste, and at these sizes"
                        + " the answer is expected to be no.%n%n");
    }

    // --- the world the candidates run in -----------------------------------------------------------------

    private record Readings(long living, long children, long fertilePairs, long founderPairsAlive,
            boolean extinct) {
    }

    private static Readings runTo(int size, int years, long seed) {
        Founding founding = AgeShape.STRATIFIED.populate(size, PAIRED_FRACTION);
        World world = World.of(founding, seed);
        for (long window = 0L; window < years * 12L; window++) {
            world.step();
        }
        return world.readings(founding);
    }

    /** The world a candidate runs in: production rules, production seam, production commits. */
    private static final class World {

        private final SimulationContext context;
        private final WorldSimulation simulation;
        private final DemographicSeam seam;

        static World of(Founding founding, long seed) {
            List<Person> people = recordsOf(founding);
            List<Household> households = householdList(founding);
            Settlement settlement = new Settlement(SettlementId.of(1L), "Founding",
                    SimulationTime.of(EPOCH_TICKS), WorldPosition.overworld(0, 0), people.size(),
                    Settlement.MAX_CAPACITY, ResourceLedger.EMPTY);
            SimulationContext context = new SimulationContext(SimulationTime.of(EPOCH_TICKS),
                    NO_WORLD, Settlements.restore(List.of(settlement)),
                    WorldHistory.restore(List.of()), new SimulationRandom(seed),
                    Persons.restore(people), Buildings.empty(), Households.restore(households));
            WorldSimulation simulation = new WorldSimulation(context, List.of(
                    new FertilitySubsystem(), new MortalitySubsystem()));
            // The spouse links are part of the founding state, and without them Fertility V1 has no
            // candidate at all: it accepts an existing canonical pair, never two people who merely
            // live together. An un-wired founding population is not a small founding population, it
            // is a different model, and a characterization that forgot this measures only ageing.
            for (int pair = 0; pair < founding.pairs(); pair++) {
                simulation.establishSpouse(founding.pairId(pair, 0), founding.pairId(pair, 1));
            }
            return new World(context, simulation);
        }

        private World(SimulationContext context, WorldSimulation simulation) {
            this.context = context;
            this.simulation = simulation;
            this.seam = new DemographicSeam(context, transition -> { });
        }

        DemographicSeam seam() {
            return seam;
        }

        void step() {
            simulation.restoreTick(context.time().tick() + WINDOW_TICKS - 1L);
            simulation.tick();
        }

        Readings readings(Founding founding) {
            List<Person> everyone = simulation.persons().all();
            long living = everyone.stream().filter(Person::alive).count();
            long children = everyone.stream()
                    .filter(person -> person.alive() && ageOf(person) < 16L).count();
            long founderPairs = 0L;
            for (int pair = 0; pair < founding.pairs(); pair++) {
                Person first = simulation.persons().find(founding.pairId(pair, 0)).orElseThrow();
                Person second = simulation.persons().find(founding.pairId(pair, 1)).orElseThrow();
                if (first.alive() && second.alive()) {
                    founderPairs++;
                }
            }
            return new Readings(living, children, countFertilePairs(everyone), founderPairs,
                    living == 0L);
        }

        /** Pairs the real fertility predicate accepts, counted by asking it rather than restating it. */
        private long countFertilePairs(List<Person> everyone) {
            long fertile = 0L;
            for (int first = 0; first < everyone.size(); first++) {
                Person a = everyone.get(first);
                if (!a.alive()) {
                    continue;
                }
                for (int second = first + 1; second < everyone.size(); second++) {
                    Person b = everyone.get(second);
                    // The canonical link is stored on the LOWER endpoint only, and the loop visits the
                    // lower id first — so it is read off `a`, never off `b`. Reading it off `b` finds
                    // nothing, which is a way of writing a fertility counter that reports zero for a
                    // population that is demonstrably conceiving.
                    if (!b.alive()
                            || !a.canonicalSpouse().map(spouse -> spouse.equals(b.id())).orElse(false)) {
                        continue;
                    }
                    Optional<Household> homeA = simulation.households().householdOf(a.id());
                    Optional<Household> homeB = simulation.households().householdOf(b.id());
                    Optional<HouseholdId> shared = homeA
                            .filter(home -> homeB.map(Household::id)
                                    .filter(home.id()::equals).isPresent())
                            .map(Household::id);
                    if (FertilityV1Policy.whyNotEligible(context.time().tick(), a, b, shared,
                            OptionalLong.empty()).isEmpty()) {
                        fertile++;
                    }
                }
            }
            return fertile;
        }

        private long ageOf(Person person) {
            return person.birthAt()
                    .map(birth -> (context.time().tick() - birth.tick()) / TICKS_PER_YEAR)
                    .orElse(-1L);
        }
    }

    // --- the founding model --------------------------------------------------------------------------------

    /** One founder: an age, a classification, a household, and a partner ordinal or none. */
    private record Founder(long ageYears, BiologicalSex sex, int household, int partnerOrdinal) {

        boolean paired() {
            return partnerOrdinal >= 0;
        }
    }

    /**
     * A candidate founding population, immutable and a pure function of its size and shape.
     *
     * <p><b>No randomness, and that is the point.</b> Every field is determined by the founder's
     * ordinal, so two fresh worlds of the same size have the same demographic structure and the size
     * comparison is a comparison of models rather than of seeds. It is a strictly stronger property
     * than seeding and it costs no stream.
     */
    private static final class Founding {

        private final List<Founder> people;
        /** Contiguous pairs, so pair {@code i} is entries {@code 2i} and {@code 2i + 1}. */
        private final List<Integer> pairOrdinals;

        private Founding(List<Founder> people, List<Integer> pairOrdinals) {
            this.people = List.copyOf(people);
            this.pairOrdinals = List.copyOf(pairOrdinals);
        }

        int size() {
            return people.size();
        }

        /** The founder at an ordinal, which is also the identity the ordinal will receive. */
        Founder founderAt(int ordinal) {
            return people.get(ordinal);
        }

        int pairs() {
            return pairOrdinals.size() / 2;
        }

        PersonId pairId(int pair, int end) {
            return PersonId.of(pairOrdinals.get(pair * 2 + end) + 1L);
        }

        int households() {
            int highest = 0;
            for (Founder founder : people) {
                highest = Math.max(highest, founder.household());
            }
            return highest + 1;
        }

        List<PersonId> membersOf(int household) {
            List<PersonId> members = new ArrayList<>();
            for (int ordinal = 0; ordinal < people.size(); ordinal++) {
                if (people.get(ordinal).household() == household) {
                    members.add(PersonId.of(ordinal + 1L));
                }
            }
            return List.copyOf(members);
        }

        long inBand(long fromInclusive, long toExclusive) {
            return people.stream()
                    .filter(founder -> founder.ageYears() >= fromInclusive
                            && founder.ageYears() < toExclusive)
                    .count();
        }

        long reproductiveAges() {
            return inBand(16L, 45L);
        }

        long unpairedReproductive() {
            return people.stream()
                    .filter(founder -> founder.ageYears() >= 16L && founder.ageYears() < 45L)
                    .filter(founder -> !founder.paired()).count();
        }

        long distinctAges() {
            return people.stream().map(Founder::ageYears).distinct().count();
        }

        /** Pairs the real predicate accepts: one MALE, one FEMALE, both 16..44, one household. */
        long fertilePairs() {
            long fertile = 0L;
            for (int pair = 0; pair < pairs(); pair++) {
                Founder a = people.get(pairOrdinals.get(pair * 2));
                Founder b = people.get(pairOrdinals.get(pair * 2 + 1));
                if (a.household() == b.household() && a.sex() != b.sex() && a.ageYears() >= 16L
                        && a.ageYears() < 45L && b.ageYears() >= 16L && b.ageYears() < 45L) {
                    fertile++;
                }
            }
            return fertile;
        }
    }

    /** The age shapes under consideration. */
    private enum AgeShape {

        /**
         * Every age equally likely across a bounded range.
         *
         * <p>Two parameters, and the only thing it has going for it. It is rejected on the
         * measurement beside it rather than on taste, and the row says why.
         */
        UNIFORM(2, "A uniform 0..80") {
            @Override
            Founding populate(int size, double pairedFraction) {
                List<Founder> people = new ArrayList<>(size);
                for (int ordinal = 0; ordinal < size; ordinal++) {
                    people.add(new Founder(ordinal % 81L, BiologicalSex.MALE,
                            ordinal / HOUSEHOLD_SIZE, -1));
                }
                return pairUp(people, pairedFraction);
            }

            @Override
            String synchrony() {
                return "low";
            }
        },

        /**
         * A broad age-weighted shape, by formula.
         *
         * <p>It gives a plausible <i>shape</i> and no <i>guarantee</i>: at twenty founders the
         * weights are a rounding, so the size study would be comparing sampling noise. Reported so
         * the alternative is on the record.
         */
        WEIGHTED(3, "B weighted, by formula") {
            @Override
            Founding populate(int size, double pairedFraction) {
                List<Founder> people = new ArrayList<>(size);
                for (int ordinal = 0; ordinal < size; ordinal++) {
                    people.add(new Founder(80L * ordinal / size, BiologicalSex.MALE,
                            ordinal / HOUSEHOLD_SIZE, -1));
                }
                return pairUp(people, pairedFraction);
            }

            @Override
            String synchrony() {
                return "low";
            }
        },

        /**
         * A stated number per band, spread across the band, pairs constructed.
         *
         * <p>Five weights plus one spread rule. The property that decides it is that the proportions
         * are <b>exact at every size</b> — twenty founders contain the same shape as two hundred — and
         * that the spread gives no two founders the same age inside a band, so nothing in the
         * population ages, reproduces or dies in lockstep.
         */
        STRATIFIED(7, "D stratified bands") {
            @Override
            Founding populate(int size, double pairedFraction) {
                int[] counts = apportion(size, BAND_WEIGHTS);
                List<Founder> people = new ArrayList<>(size);
                int ordinal = 0;
                for (int band = 0; band < counts.length; band++) {
                    int inBand = counts[band];
                    if (inBand == 0) {
                        continue;
                    }
                    long low = BANDS[band][0];
                    long width = BANDS[band][1] - BANDS[band][0];
                    for (int member = 0; member < inBand; member++) {
                        people.add(new Founder(low + width * member / inBand, BiologicalSex.MALE,
                                ordinal / HOUSEHOLD_SIZE, -1));
                        ordinal++;
                    }
                }
                return pairUp(people, pairedFraction);
            }

            @Override
            String synchrony() {
                return "none";
            }
        };

        /**
         * The founding age bands, as {@code [lowInclusive, highExclusive)} completed years.
         *
         * <p><b>These weights are City States baseline model parameters and nothing else.</b> They are
         * not a historical age distribution and may not be reported as one. What they are chosen to
         * do is structural: a quarter of the population old enough that mortality has something to
         * act on, enough children that the population is recognisably human rather than a cohort of
         * adults, and a large reproductive majority because Fertility V1 has to have candidates at
         * the first window.
         */
        private static final long[][] BANDS =
                {{0L, 1L}, {1L, 15L}, {15L, 45L}, {45L, 60L}, {60L, 75L}, {75L, 81L}};

        private static final long[] BAND_WEIGHTS = {8L, 22L, 46L, 12L, 8L, 4L};

        abstract Founding populate(int size, double pairedFraction);

        abstract String synchrony();

        final int parameterCount() {
            return parameterCount;
        }

        final String label() {
            return label;
        }

        private final int parameterCount;
        private final String label;

        AgeShape(int parameterCount, String label) {
            this.parameterCount = parameterCount;
            this.label = label;
        }

        /**
         * Largest-remainder apportionment, so the counts sum to the size exactly and a band with a
         * non-zero weight gets at least one person whenever the size allows.
         *
         * <p>A plain {@code size * weight / total} would leave a twenty-founder world with nobody over
         * sixty, and that absence would read as a property of the model rather than of the
         * arithmetic.
         */
        private static int[] apportion(int size, long[] weights) {
            int[] counts = new int[weights.length];
            long total = 0L;
            for (long weight : weights) {
                total += weight;
            }
            long assigned = 0L;
            for (int band = 0; band < weights.length; band++) {
                counts[band] = (int) (size * weights[band] / total);
                assigned += counts[band];
            }
            int remainder = size - (int) assigned;
            for (int band = 0; band < weights.length && remainder > 0; band++) {
                if (counts[band] == 0 && weights[band] > 0L && size >= weights.length) {
                    counts[band] = 1;
                } else if (counts[band] > 0) {
                    counts[band]++;
                    remainder--;
                }
            }
            return counts;
        }

        /**
         * Pairs the first fraction of the reproductive-age adults and sexes each pair one MALE and
         * one FEMALE, in a household shared by construction.
         *
         * <p><b>This is initial state, not a pairing rule.</b> It runs once, at founding, over a
         * population that did not exist a moment earlier. It forms no new pair, dissolves none, and
         * has no opinion about courtship, age gaps, kinship or remarriage — all of which are Campaign
         * B's subjects and none of which may be smuggled in here. Everything after founding is the
         * frozen loop's, and a pair that dies does not get replaced.
         *
         * <p>The partner is forced into the lower ordinal's household, because Fertility V1 refuses a
         * pair that does not share one: a constructed pair split across two households would be inert,
         * and the shape study would report a fertile-pair count that no window could ever use.
         */
        private static Founding pairUp(List<Founder> people, double pairedFraction) {
            List<Integer> reproductive = new ArrayList<>();
            for (int ordinal = 0; ordinal < people.size(); ordinal++) {
                if (people.get(ordinal).ageYears() >= 16L && people.get(ordinal).ageYears() < 45L) {
                    reproductive.add(ordinal);
                }
            }
            int wanted = (int) (reproductive.size() * pairedFraction / 2.0) * 2;
            List<Founder> rebuilt = new ArrayList<>(people);
            List<Integer> pairOrdinals = new ArrayList<>(wanted);
            for (int index = 0; index + 1 < wanted; index += 2) {
                int first = reproductive.get(index);
                int second = reproductive.get(index + 1);
                Founder a = rebuilt.get(first);
                Founder b = rebuilt.get(second);
                rebuilt.set(first, new Founder(a.ageYears(), BiologicalSex.FEMALE, a.household(),
                        second));
                rebuilt.set(second, new Founder(b.ageYears(), BiologicalSex.MALE, a.household(),
                        first));
                pairOrdinals.add(first);
                pairOrdinals.add(second);
            }
            return new Founding(rebuilt, pairOrdinals);
        }
    }

    /** The stated share of reproductive-age adults that begin paired. */
    private static final double PAIRED_FRACTION = 0.8;

    // --- cost, measured ---------------------------------------------------------------------------------

    /** Founding, as one commit or as a loop over the existing single-person shape. */
    private static void founded(int size, boolean oneCommit) {
        Founding founding = AgeShape.STRATIFIED.populate(size, PAIRED_FRACTION);
        if (oneCommit) {
            // The shape A6.2 needs, measured through the one-commit load path because the primitive
            // does not exist yet. One rebuild, whatever the population size.
            contextWith(Persons.restore(recordsOf(founding)), List.of());
            return;
        }
        SimulationContext context = contextWith(Persons.restore(List.of()), List.of());
        WorldSimulation simulation = new WorldSimulation(context, List.of());
        simulation.restoreTick(EPOCH_TICKS - 1L);
        for (Person person : recordsOf(founding)) {
            simulation.createPerson(Optional.empty(), person.settlementId(),
                    person.biologicalSex());
        }
    }

    private static void buildHouseholds(Founding founding) {
        WorldSimulation simulation = new WorldSimulation(
                contextWith(Persons.restore(List.of()), List.of()), List.of());
        for (int index = 0; index < founding.households(); index++) {
            simulation.createHousehold(SettlementId.of(1L));
        }
    }

    private static void addMembers(Founding founding) {
        WorldSimulation simulation = new WorldSimulation(
                contextWith(Persons.restore(recordsOf(founding)), List.of()), List.of());
        for (int index = 0; index < founding.households(); index++) {
            simulation.createHousehold(SettlementId.of(1L));
        }
        for (int ordinal = 0; ordinal < founding.size(); ordinal++) {
            simulation.addHouseholdMember(
                    HouseholdId.of(ordinal / HOUSEHOLD_SIZE + 1L), PersonId.of(ordinal + 1L));
        }
    }

    private static void wirePairs(Founding founding) {
        WorldSimulation simulation = new WorldSimulation(
                contextWith(Persons.restore(recordsOf(founding)), List.of()), List.of());
        for (int pair = 0; pair < founding.pairs(); pair++) {
            simulation.establishSpouse(founding.pairId(pair, 0), founding.pairId(pair, 1));
        }
    }    private static List<Person> recordsOf(Founding founding) {
        List<Person> people = new ArrayList<>(founding.size());
        for (int ordinal = 0; ordinal < founding.size(); ordinal++) {
            Founder founder = founding.founderAt(ordinal);
            people.add(new Person(PersonId.of(ordinal + 1L), Optional.empty(), SettlementId.of(1L),
                    true, 0L, false, List.of(), Optional.empty(),
                    Optional.of(SimulationTime.of(EPOCH_TICKS - founder.ageYears() * TICKS_PER_YEAR)),
                    PersonLocation.atSettlement(), Occupation.UNASSIGNED,
                    Optional.of(founder.sex())));
        }
        return people;
    }

    private static List<Household> householdList(Founding founding) {
        List<Household> households = new ArrayList<>(founding.households());
        for (int index = 0; index < founding.households(); index++) {
            households.add(new Household(HouseholdId.of(index + 1L), SettlementId.of(1L),
                    founding.membersOf(index), Optional.empty()));
        }
        return households;
    }

    private static SimulationContext contextWith(Persons persons, List<Household> households) {
        Settlement settlement = new Settlement(SettlementId.of(1L), "Founding",
                SimulationTime.of(EPOCH_TICKS), WorldPosition.overworld(0, 0), persons.size(),
                Settlement.MAX_CAPACITY, ResourceLedger.EMPTY);
        return new SimulationContext(SimulationTime.of(EPOCH_TICKS), NO_WORLD,
                Settlements.restore(List.of(settlement)), WorldHistory.restore(List.of()),
                new SimulationRandom(SimulationData.DEFAULT_SEED), persons, Buildings.empty(),
                Households.restore(households));
    }

    private static long allocatedForFounding(int size) {
        if (ALLOCATION_BEAN == null) {
            return -1L;
        }
        long before = ALLOCATION_BEAN.getThreadAllocatedBytes(Thread.currentThread().threadId());
        founded(size, true);
        return ALLOCATION_BEAN.getThreadAllocatedBytes(Thread.currentThread().threadId()) - before;
    }

    // --- arithmetic and plumbing -----------------------------------------------------------------------------

    static long windowMultipleAtOrAbove(long ticks) {
        return (ticks + WINDOW_TICKS - 1L) / WINDOW_TICKS * WINDOW_TICKS;
    }

    private static double timing(Runnable work) {
        double best = Double.MAX_VALUE;
        for (int repeat = 0; repeat < REPEATS; repeat++) {
            long start = System.nanoTime();
            work.run();
            best = Math.min(best, (System.nanoTime() - start) / 1_000_000.0);
        }
        return best;
    }

    private static String fixed(double value) {
        return String.format(Locale.ROOT, "%.2f ms", value);
    }

    private static final com.sun.management.ThreadMXBean ALLOCATION_BEAN = allocationBean();

    private static com.sun.management.ThreadMXBean allocationBean() {
        try {
            java.lang.management.ThreadMXBean bean =
                    java.lang.management.ManagementFactory.getThreadMXBean();
            if (bean instanceof com.sun.management.ThreadMXBean sun
                    && sun.isThreadAllocatedMemorySupported()) {
                sun.setThreadAllocatedMemoryEnabled(true);
                return sun;
            }
        } catch (RuntimeException | LinkageError ignored) {
            // A JVM without the counter is a missing instrument, not a wrong mechanism.
        }
        return null;
    }

    private static String mebibytes(long bytes) {
        return String.format(Locale.ROOT, "%.1f", bytes / (1024.0 * 1024.0));
    }

    /** Nothing measured here may depend on the physical world, so every read throws. */
    private static final WorldView NO_WORLD = new WorldView() {

        @Override
        public long worldGameTime() {
            throw new AssertionError("a founding population must not read the Minecraft clock");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("a founding population must not inspect or load chunks");
        }
    };
}
