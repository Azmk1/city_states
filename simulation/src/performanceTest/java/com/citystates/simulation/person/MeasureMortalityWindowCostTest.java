package com.citystates.simulation.person;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.Subsystem;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.building.Building;
import com.citystates.simulation.demography.DemographicSeam;
import com.citystates.simulation.demography.DemographicTransition;
import com.citystates.simulation.demography.FertilitySubsystem;
import com.citystates.simulation.demography.MortalitySubsystem;
import com.citystates.simulation.demography.MortalityV1Policy;
import com.citystates.simulation.history.HistoricalFact;
import com.citystates.simulation.history.PersonBorn;
import com.citystates.simulation.history.PersonDied;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.person.BiologicalSex;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/**
 * What one Mortality V1 window costs at the sizes a world might actually reach.
 *
 * <p><b>Phases are attributed, not estimated.</b> A single number for a boundary hides the only
 * question worth asking about it — whether the cost is the scan, the classification, the draws or
 * the commit — because the four scale differently and only some of them are worth changing. So the
 * traversal, the band lookup and the addressed draw are measured one at a time over the same people,
 * using the same public policy functions the rule itself calls, and the production
 * {@link MortalitySubsystem#evaluate} is then measured over those people again. The difference
 * between the last two is what the rule's own decisions cost rather than what reading a person
 * costs. Attribution here is by subtraction, and that is said rather than hidden, because the
 * alternative is a single number that could have been anything at all.
 *
 * <p><b>Nothing here is instrumented in production.</b> A counter inside the rule would make the
 * rule slower so that it could report how slow it is, and the repository's law is that the
 * simulation carries no bookkeeping for its own diagnosis. The phases are re-run from the harness
 * against the same public surface instead.
 *
 * <p><b>World construction is never inside a measurement.</b> Building a million identities costs
 * more than running a window over them, so a figure that included it would be a figure about the
 * fixture. Every measurement here times work on a world that already exists.
 *
 * <p><b>The age mixture is a fixture parameter and the death counts are reported, not
 * predicted.</b> The band spread below exists so every band is exercised and so the cost of a lookup
 * does not depend on which band it lands in. It is not a claim about any population, and the deaths
 * it produces follow from {@link MortalityV1Policy}'s frozen hazards rather than from any
 * expectation about a world. Nothing in this file's output may be read as a demographic finding.
 */
class MeasureMortalityWindowCostTest {

    private static final int[] SIZES = {10_000, 100_000, 1_000_000};

    /** The cadence, from the policy, rather than written here. */
    private static final long WINDOW_TICKS = MortalityV1Policy.EVALUATION_WINDOW_TICKS;

    /**
     * A window boundary far enough out that the oldest person in the fixture can be eighty.
     *
     * <p>Derived rather than picked: a logical year is 365 days of 24,000 ticks, so eighty years is
     * a little over 700 million ticks, and a boundary below that cannot date an eighty-year-old at
     * all. The model refuses a birth after the current time rather than clamping it, so a boundary
     * that is too low would not fail — it would quietly measure a world with nobody elderly in it.
     */
    private static final long BOUNDARY_TICK = WINDOW_TICKS * 2_000L;

    /** Ticks per real second at the server's rate, for the cadence line and nothing else. */
    private static final double TICKS_PER_SECOND = 20.0;

    /** Repetitions. The <b>fastest</b> is reported: the least noisy estimator of a cost. */
    private static final int REPEATS = 3;

    /**
     * The band mixture, one bucket per hundred identities: undated, then the six dated bands.
     *
     * <p>Undated people are a fifth of the population because
     * {@link IdentityScaleFixture}'s own detailed fixture already produces that share of them, and
     * because the unknown-age fallback is a real code path which a fixture of only dated people
     * would never execute at all. The dated buckets carry a representative age <i>inside</i> their
     * band so every band is represented and so a lookup costs the same whichever band it lands in.
     * These proportions are a City States fixture parameter and nothing more.
     */
    private static final int[] MIX_BUCKETS = {20, 10, 20, 30, 10, 6, 4};

    @Test
    void aMortalityWindowCostsWhatEveryPartOfItCosts() {
        System.out.printf(Locale.ROOT, "%n=== A5.3 mortality window, phase by phase ===%n");
        System.out.printf(Locale.ROOT, "boundary tick = %d, a %d-day window = %d ticks%n",
                BOUNDARY_TICK, MortalityV1Policy.EVALUATION_WINDOW_DAYS, WINDOW_TICKS);
        System.out.printf(Locale.ROOT,
                "at %.0f TPS that is %.0f real seconds = %.1f real hours between windows%n",
                TICKS_PER_SECOND, WINDOW_TICKS / TICKS_PER_SECOND,
                WINDOW_TICKS / TICKS_PER_SECOND / 3600.0);
        System.out.printf(Locale.ROOT,
                "City States model parameters on a synthetic world; not observed human mortality."
                        + "%n%n");
        warmUp();
        System.out.printf(Locale.ROOT, "%9s %9s %9s %9s %9s %9s %9s %10s %8s%n", "identities",
                "scan", "classify", "draw", "evaluate", "commit", "total", "perId", "deaths");

        for (int size : SIZES) {
            IdentityScaleFixture.World world = IdentityScaleFixture.world(mortalityLists(size));
            SimulationContext context = contextFor(world, BOUNDARY_TICK);
            MortalitySubsystem.Evaluation evaluation = MortalitySubsystem.evaluate(
                    new DemographicSeam(context, transition -> { }));
            int proposed = evaluation.proposed();

            double scan = repeating(() -> scanOnly(world));
            double classify = repeating(() -> classifyOnly(world));
            double draw = repeating(() -> drawOnly(world));
            double evaluateCost = repeating(() -> MortalitySubsystem.evaluate(
                    new DemographicSeam(context, transition -> { })));
            double commit = proposed > 0 ? fresh(() -> commitBatch(size, proposed)) : 0.0;
            double total = fresh(() -> totalBoundary(size, List.of(new MortalitySubsystem())));

            System.out.printf(Locale.ROOT, "%9d %9.1f %9.1f %9.1f %9.1f %9.1f %9.1f %10.4f %8d%n",
                    size, scan, classify, draw, evaluateCost, commit, total, total / size * 1000.0,
                    proposed);
        }
        System.out.printf(Locale.ROOT,
                "%nscan/classify/draw/evaluate are milliseconds over one world; commit is the A5.2"
                        + " batch; total is a whole tick through the real dispatcher.%n%n");
    }

    @Test
    void aZeroDeathWindowAndANonemptyOneCostDifferentThings() {
        // A quiet boundary is found rather than assumed, and it has to be found at a size where one
        // can exist. At ten thousand identities a window expects around seventeen deaths, so a
        // quiet window there is not rare, it is arithmetically unreachable — which is itself the
        // answer to "what does a zero-death window cost" at the sizes anybody will run. So the two
        // rows are measured at two hundred identities, where both cases occur often, and the
        // arithmetic that rules the case out at scale is printed rather than left as a guess.
        int probe = 200;
        long quiet = findBoundary(probe, 0);
        long loud = findBoundary(probe, 1);
        System.out.printf(Locale.ROOT, "%n=== A5.3 zero-death window against a nonempty one ===%n");
        System.out.printf(Locale.ROOT,
                "%d identities, where both cases occur; at 10,000 a window holds about %d deaths"
                        + " and at 1,000,000 about %d, so a quiet window at those sizes is not"
                        + " something to be measured but arithmetic that cannot happen.%n%n",
                probe, deathsCommittedAt(10_000, BOUNDARY_TICK),
                deathsCommittedAt(1_000_000, BOUNDARY_TICK));
        System.out.printf(Locale.ROOT, "%10s %8s %11s %11s %11s%n", "boundary", "deaths",
                "evaluate", "commit", "total");

        for (long boundary : new long[] {quiet, loud}) {
            int deaths = deathsCommittedAt(probe, boundary);
            IdentityScaleFixture.World world = IdentityScaleFixture.world(mortalityLists(probe));
            SimulationContext context = contextFor(world, boundary);
            double evaluate = repeating(() -> MortalitySubsystem.evaluate(
                    new DemographicSeam(context, transition -> { })));
            double commit = fresh(() -> commitBatchAt(probe, boundary, deaths));
            double total = fresh(() -> totalBoundaryAt(probe, boundary,
                    List.of(new MortalitySubsystem())));
            System.out.printf(Locale.ROOT, "%10d %8d %11s %11s %11s%n", boundary, deaths,
                    fixed(evaluate), fixed(commit), fixed(total));
        }
        System.out.printf(Locale.ROOT,
                "%nthe gap between the rows is the whole of the A5.2 commit, which is exactly why it"
                        + " is measured rather than averaged into a single boundary figure.%n%n");
    }

    @Test
    void theProductionBoundaryIsOneWholePersonRebuildAndAllocatesLikeIt() {
        // A5.2 left one whole-people rebuild per nonempty window standing, and A4.6 already carries a
        // named snapshot debt. This counts the bytes a nonempty boundary actually allocates, which
        // is a property of the mechanism rather than of how fast this host is.
        if (ALLOCATION_BEAN == null) {
            System.out.printf(Locale.ROOT, "%n=== A5.3 allocation check skipped: this JVM exposes"
                    + " no per-thread allocation counter ===%n%n");
            return;
        }
        System.out.printf(Locale.ROOT, "%n=== A5.3 what a mortality boundary allocates ===%n");
        System.out.printf(Locale.ROOT, "%12s %8s %13s %12s %12s%n", "identities", "deaths",
                "evaluate MiB", "commit MiB", "tick MiB");

        for (int size : SIZES) {
            long boundary = findBoundary(size, 1);
            int deaths = deathsCommittedAt(size, boundary);

            IdentityScaleFixture.World world = IdentityScaleFixture.world(mortalityLists(size));
            SimulationContext context = contextFor(world, boundary);
            long afterWorld = allocatedBytes();
            MortalitySubsystem.Evaluation evaluation =
                    MortalitySubsystem.evaluate(new DemographicSeam(context, transition -> { }));
            long afterEvaluate = allocatedBytes();
            if (evaluation.proposed() != deaths) {
                throw new AssertionError("the boundary proposed " + evaluation.proposed()
                        + " but committed " + deaths + ", so the columns are not comparable");
            }

            List<DemographicTransition.Death> proposals = new ArrayList<>(deaths);
            for (Person person : world.persons().all()) {
                if (person.alive() && proposals.size() < deaths) {
                    proposals.add(new DemographicTransition.Death(person.id()));
                }
            }
            WorldSimulation forCommit =
                    simulationFor(mortalityLists(size), boundary, List.of());
            long beforeCommit = allocatedBytes();
            forCommit.commitDeathBatch(proposals);
            long afterCommit = allocatedBytes();

            WorldSimulation forTick =
                    simulationFor(mortalityLists(size), boundary, List.of(new MortalitySubsystem()));
            forTick.restoreTick(boundary - 1L);
            long beforeTick = allocatedBytes();
            forTick.tick();
            long afterTick = allocatedBytes();

            System.out.printf(Locale.ROOT, "%12d %8d %13s %12s %12s%n", size, deaths,
                    mebibytes(afterEvaluate - afterWorld), mebibytes(afterCommit - beforeCommit),
                    mebibytes(afterTick - beforeTick));
        }
        System.out.printf(Locale.ROOT,
                "%neach column is timed over a world that already exists: the fixture is built"
                        + " outside every one of them, because building a million identities"
                        + " allocates more than the window does and would be reported as the"
                        + " window.%n%n");
    }

    @Test
    void aSharedBoundaryCarriesBothRulesAndIsMeasuredAsTheWorldRunsIt() {
        // The question A5.2 could not answer: fertility and mortality share a cadence, so a boundary
        // that fires both commits a birth batch and a death batch. Measured through the real
        // dispatcher rather than by adding two numbers, because the dispatcher's own cost is part of
        // what a boundary costs.
        List<Subsystem> production =
                List.of(new FertilitySubsystem(), new MortalitySubsystem());
        System.out.printf(Locale.ROOT, "%n=== A5.3 combined fertility + mortality boundary ===%n");
        System.out.printf(Locale.ROOT, "registered exactly as production: fertility, then"
                + " mortality.%n%n");
        System.out.printf(Locale.ROOT, "%12s %8s %8s %12s %12s %10s%n", "identities", "births",
                "deaths", "mortality", "combined", "difference");

        for (int size : SIZES) {
            Counts counts = runCombined(size, production);
            double mortalityOnly = fresh(
                    () -> totalBoundary(size, List.of(new MortalitySubsystem())));
            double combined = fresh(() -> totalBoundary(size, production));
            System.out.printf(Locale.ROOT, "%12d %8d %8d %12s %12s %10s%n", size, counts.births(),
                    counts.deaths(), fixed(mortalityOnly), fixed(combined),
                    fixed(combined - mortalityOnly));
        }
        System.out.printf(Locale.ROOT, "%n");
    }

    // --- phases -------------------------------------------------------------------------------------

    /** The traversal alone: walk the people and read the two fields the rule needs. */
    private static long scanOnly(IdentityScaleFixture.World world) {
        long living = 0L;
        for (Person person : world.persons().all()) {
            if (person.alive()) {
                living++;
            }
        }
        return living;
    }

    /** The traversal plus what the rule decides from a person: a band, and that band's hazard. */
    private static long classifyOnly(IdentityScaleFixture.World world) {
        long hazard = 0L;
        for (Person person : world.persons().all()) {
            if (!person.alive()) {
                continue;
            }
            hazard += MortalityV1Policy.perWindowHazardPpm(person, ageAt(BOUNDARY_TICK, person));
        }
        return hazard;
    }

    /** The traversal, the classification, and one addressed draw per living person. */
    private static long drawOnly(IdentityScaleFixture.World world) {
        SimulationRandom random = new SimulationRandom(IdentityScaleFixture.SEED);
        long selected = 0L;
        for (Person person : world.persons().all()) {
            if (!person.alive()) {
                continue;
            }
            long hazard = MortalityV1Policy.perWindowHazardPpm(person, ageAt(BOUNDARY_TICK, person));
            if (random.nextLong(MortalityV1Policy.HAZARD_DENOMINATOR,
                    MortalityV1Policy.MORTALITY_STREAM, BOUNDARY_TICK, person.id().value()) < hazard) {
                selected++;
            }
        }
        return selected;
    }

    /**
     * The A5.2 batch, alone, over as many deaths as the boundary really committed.
     *
     * <p>Returns the work rather than doing it, because the world has to exist before the clock
     * starts and a million identities cost far more to build than a window costs to run.
     */
    private static Runnable commitBatch(int size, int proposed) {
        return commitBatchAt(size, BOUNDARY_TICK, proposed);
    }

    private static Runnable commitBatchAt(int size, long boundary, int proposed) {
        IdentityScaleFixture.World world = IdentityScaleFixture.world(mortalityLists(size));
        WorldSimulation simulation = simulationFor(mortalityLists(size), boundary, List.of());
        List<DemographicTransition.Death> deaths = new ArrayList<>(proposed);
        for (Person person : world.persons().all()) {
            if (person.alive() && deaths.size() < proposed) {
                deaths.add(new DemographicTransition.Death(person.id()));
            }
        }
        if (deaths.size() != proposed) {
            throw new AssertionError("the fixture holds fewer than " + proposed + " living people");
        }
        return () -> simulation.commitDeathBatch(deaths);
    }

    /** One whole boundary through the real dispatcher, which is what a server actually pays. */
    private static Runnable totalBoundary(int size, List<Subsystem> rules) {
        return totalBoundaryAt(size, BOUNDARY_TICK, rules);
    }

    private static Runnable totalBoundaryAt(int size, long boundary, List<Subsystem> rules) {
        WorldSimulation simulation = simulationFor(mortalityLists(size), boundary, rules);
        simulation.restoreTick(boundary - 1L);
        return simulation::tick;
    }

    // --- the fixture -------------------------------------------------------------------------------

    /**
     * The detailed identity mixture with its ages moved into the band spread above.
     *
     * <p>Only {@code birthAt} changes. Households, kinship, workplaces, spouses, settlements and the
     * dead are the fixture's own mixture, because what a window costs depends on how many people
     * there are and what reading one costs — not on who they live with.
     */
    private static IdentityScaleFixture.Lists mortalityLists(int size) {
        IdentityScaleFixture.Lists base = IdentityScaleFixture.detailed(size, 0L);
        List<Person> reaged = new ArrayList<>(base.people().size());
        for (Person person : base.people()) {
            reaged.add(aged(person));
        }
        List<Household> households = IdentityScaleFixture.households(reaged);
        List<Building> buildings =
                IdentityScaleFixture.buildings(base.settlements().size(), households);
        return new IdentityScaleFixture.Lists(base.settlements(), reaged, households, buildings,
                IdentityScaleFixture.history(base.settlements(), reaged));
    }

    /** One person with the birth time their band implies, or none at all if they are undated. */
    private static Person aged(Person person) {
        int bucket = bucketOf(person.id().value());
        Optional<SimulationTime> birthAt = bucket == 0
                ? Optional.empty()
                : Optional.of(SimulationTime.of(
                        BOUNDARY_TICK - representativeAgeYears(bucket) * HumanTime.TICKS_PER_YEAR));
        return new Person(person.id(), person.name(), person.settlementId(), person.alive(),
                person.projectionEpoch(), person.projectionActive(), person.parents(),
                person.canonicalSpouse(), birthAt, person.location(), person.occupation(),
                Optional.of(sexOf(person.id().value())));
    }

    /**
     * A biological classification for every identity, so the spouse links are usable pairs.
     *
     * <p><b>Without this the combined measurement is a lie about fertility.</b> The shared identity
     * fixture builds its people through the constructor that leaves the classification empty, and
     * fertility V1 will not conceive for a pair whose biology it does not know — so a combined
     * boundary measured on it reports a scan and no births, and the reader concludes the birth batch
     * is free. The fixture's links run from {@code id} to {@code id + 1} for every {@code id} that
     * is 2 modulo 5, so the two slots that meet in those pairs are given opposite classifications and
     * every linked pair is a pair the rule can act on.
     */
    private static BiologicalSex sexOf(long id) {
        long slot = id % 10L;
        if (slot == 2L) {
            return BiologicalSex.FEMALE;
        }
        if (slot == 7L) {
            return BiologicalSex.MALE;
        }
        return id % 2L == 0L ? BiologicalSex.FEMALE : BiologicalSex.MALE;
    }

    /**
     * Which mixture bucket an identity falls in, by id.
     *
     * <p>By id and not by a random draw, so the spread is exact at every size rather than exact on
     * average, and so a ten-thousand-identity world and a million-identity world contain the same
     * mixture in the same proportions — which is what makes the per-identity figures comparable.
     */
    private static int bucketOf(long id) {
        int offset = (int) ((id - 1L) % 100L);
        int running = 0;
        for (int bucket = 0; bucket < MIX_BUCKETS.length; bucket++) {
            running += MIX_BUCKETS[bucket];
            if (offset < running) {
                return bucket;
            }
        }
        throw new IllegalStateException("the mixture does not cover a hundred identities");
    }

    /** A representative completed age inside each dated band; unused for the undated bucket. */
    private static long representativeAgeYears(int bucket) {
        return switch (bucket) {
            case 0, 1 -> 0L;
            case 2 -> 7L;
            case 3 -> 30L;
            case 4 -> 50L;
            case 5 -> 65L;
            default -> 80L;
        };
    }

    /** Whole completed years at a boundary, or empty when the model cannot date the person. */
    private static Optional<Long> ageAt(long tick, Person person) {
        return person.birthAt().map(birth -> (tick - birth.tick()) / HumanTime.TICKS_PER_YEAR);
    }

    private static SimulationContext contextFor(IdentityScaleFixture.World world, long tick) {
        return new SimulationContext(SimulationTime.of(tick), IdentityScaleFixture.NO_WORLD,
                world.settlements(), world.history(),
                new SimulationRandom(IdentityScaleFixture.SEED), world.persons(), world.buildings(),
                world.households());
    }

    private static WorldSimulation simulationFor(IdentityScaleFixture.Lists lists, long tick,
            List<Subsystem> rules) {
        IdentityScaleFixture.World world = IdentityScaleFixture.world(lists);
        return new WorldSimulation(contextFor(world, tick), rules);
    }

    // --- finding a quiet and a loud boundary ---------------------------------------------------------

    /**
     * The first boundary at or after the default one where the world has {@code minimumDeaths}
     * deaths, or none at all when that is zero.
     *
     * <p>Found by running the real dispatcher, because a window's death count is a fact about
     * (seed, stream, boundary, id) and not something that can be worked out from the hazards.
     */
    private static long findBoundary(int size, int minimumDeaths) {
        for (int step = 0; step < 200; step++) {
            long boundary = BOUNDARY_TICK + step * WINDOW_TICKS;
            int deaths = deathsCommittedAt(size, boundary);
            if (minimumDeaths == 0 ? deaths == 0 : deaths > 0) {
                return boundary;
            }
        }
        throw new AssertionError("no boundary with " + minimumDeaths + " deaths at " + size
                + " identities in 200 windows");
    }

    /**
     * How many deaths the window itself committed.
     *
     * <p>Counted as <b>facts</b>, not as the world's dead population. The identity fixture arrives
     * with a fifth of its people already dead, so counting dead records would report that standing
     * population on every boundary and call it the window's work — which at ten thousand identities
     * is two thousand and seventeen rather than the seventeen a window actually produces.
     */
    private static int deathsCommittedAt(int size, long boundary) {
        WorldSimulation simulation = simulationFor(mortalityLists(size), boundary,
                List.of(new MortalitySubsystem()));
        simulation.restoreTick(boundary - 1L);
        simulation.tick();
        return (int) simulation.history().all().stream().filter(PersonDied.class::isInstance).count();
    }

    private record Counts(int births, int deaths) {
    }

    /**
     * What one shared boundary committed: births, and deaths.
     *
     * <p>Births are counted as the facts naming an identity <b>above the fixture's own range</b>.
     * {@link IdentityScaleFixture} already carries a {@code PersonBorn} for every living dated
     * person it builds, so counting birth facts naively would report the fixture's six hundred
     * thousand founding births as this boundary's work.
     */
    private static Counts runCombined(int size, List<Subsystem> production) {
        WorldSimulation simulation =
                simulationFor(mortalityLists(size), BOUNDARY_TICK, production);
        simulation.restoreTick(BOUNDARY_TICK - 1L);
        simulation.tick();
        int births = 0;
        int deaths = 0;
        for (HistoricalFact fact : simulation.history().all()) {
            if (fact instanceof PersonBorn born && born.newborn().id().value() > size) {
                births++;
            } else if (fact instanceof PersonDied) {
                deaths++;
            }
        }
        return new Counts(births, deaths);
    }

    /**
     * Runs every phase once at a small size before anything is measured.
     *
     * <p>Without this the ten-thousand row is largely a measurement of the compiler: the figures
     * below show a ten-thousand-identity scan costing more per identity than a million-identity
     * one, which is not a property of either. Warming the small path costs a second and makes the
     * first row a measurement of the work.
     */
    private static void warmUp() {
        IdentityScaleFixture.World world = IdentityScaleFixture.world(mortalityLists(10_000));
        SimulationContext context = contextFor(world, BOUNDARY_TICK);
        for (int round = 0; round < 3; round++) {
            scanOnly(world);
            classifyOnly(world);
            drawOnly(world);
            MortalitySubsystem.evaluate(new DemographicSeam(context, transition -> { }));
        }
        for (int round = 0; round < 2; round++) {
            totalBoundary(10_000, List.of(new MortalitySubsystem())).run();
            commitBatch(10_000, 20).run();
        }
    }

    // --- timing and formatting ----------------------------------------------------------------------

    /**
     * The fastest of {@link #REPEATS} runs of work that changes nothing, on one existing world.
     *
     * <p>Safe to repeat only because these phases are read-only: the proposals an evaluation makes
     * go to a sink this harness owns and is thrown away, and no world is mutated. The fastest run is
     * reported rather than the mean because a mean of a cost includes every GC pause that happened
     * to land inside it, and this is a cost of code rather than of the heap it ran on.
     */
    private static double repeating(Runnable work) {
        double best = Double.MAX_VALUE;
        for (int repeat = 0; repeat < REPEATS; repeat++) {
            long start = System.nanoTime();
            work.run();
            best = Math.min(best, (System.nanoTime() - start) / 1_000_000.0);
        }
        return best;
    }

    /**
     * The fastest of {@link #REPEATS} runs of work that mutates, on a world built before the clock.
     *
     * <p>The supplier is called once per repeat, so every repeat gets a world of its own, and it is
     * called <b>outside</b> the measured region. Building a million identities costs more than
     * running a window over them, so a figure that included construction would be a figure about the
     * fixture and would look like a very slow mortality window.
     */
    private static double fresh(Supplier<Runnable> preparation) {
        double best = Double.MAX_VALUE;
        for (int repeat = 0; repeat < REPEATS; repeat++) {
            Runnable work = preparation.get();
            long start = System.nanoTime();
            work.run();
            best = Math.min(best, (System.nanoTime() - start) / 1_000_000.0);
        }
        return best;
    }

    private static String fixed(double value) {
        return String.format(Locale.ROOT, "%.1f ms", value);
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

    private static long allocatedBytes() {
        return ALLOCATION_BEAN == null
                ? -1L
                : ALLOCATION_BEAN.getThreadAllocatedBytes(Thread.currentThread().threadId());
    }

    private static String mebibytes(long bytes) {
        return String.format(Locale.ROOT, "%.1f", bytes / (1024.0 * 1024.0));
    }
}
