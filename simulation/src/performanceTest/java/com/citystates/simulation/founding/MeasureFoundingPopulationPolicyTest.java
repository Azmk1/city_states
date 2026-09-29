package com.citystates.simulation.founding;

import com.citystates.simulation.FreshWorld;
import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.demography.FertilitySubsystem;
import com.citystates.simulation.demography.FertilityV1Policy;
import com.citystates.simulation.demography.MortalitySubsystem;
import com.citystates.simulation.demography.MortalityV1Policy;
import com.citystates.simulation.history.HistoricalFact;
import com.citystates.simulation.history.PersonBorn;
import com.citystates.simulation.history.PersonDied;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.person.HumanTime;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.person.Persons;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

/**
 * Which founding population a world should begin with, measured on the production policy.
 *
 * <p><b>This harness is the evidence for {@link FoundingPolicy#FOUNDER_COUNT} and it decides nothing
 * itself.</b> The candidates ADR-0046 retained are built by the <i>same</i> {@link FoundingPolicy#plan}
 * the production startup calls — not by a second model living here — and are then committed through the
 * real founding transaction and run through the real {@link FertilitySubsystem} and
 * {@link MortalitySubsystem}, through the real seam and the real commits. So the comparison is between
 * populations the world could actually have, by the rules it actually has.
 *
 * <p><b>Nothing here is a claim about human populations.</b> Every proportion is a City States baseline
 * model parameter, and the question asked is a game-design question: which size gives the frozen
 * demographic loop a coherent world to work on, with room to spare under the settlement's own
 * capacity, over the period Campaign A verifies.
 *
 * <p><b>No run is reported as self-sustaining.</b> No autonomous pairing exists before Campaign B, so
 * the founding pairs age out of the fertility window and the population becomes demographically inert
 * at about year forty-five whatever the size. That is the finding, and it is not a defect this slice
 * may fix: fixing it means adding a pairing rule, which is Campaign B's subject.
 *
 * <p>It runs standalone with
 * {@code ./gradlew :simulation:performanceTest --tests '*MeasureFoundingPopulationPolicyTest'}.
 */
class MeasureFoundingPopulationPolicyTest {

    /** The serious candidates ADR-0046 retained: the middle one is what the policy selects. */
    private static final int[] SIZES = {50, 100, 200};

    /** Read points, in logical years. Past fifty, because the inertness is the point of the last row. */
    private static final int[] YEARS = {0, 10, 25, 50};

    /** Distinct seeds, so a size that empties is reported as a rate rather than as a single run. */
    private static final int SEEDS = 16;

    /** The cadence both demographic rules fire on, read from the policy rather than restated. */
    private static final long WINDOW_TICKS = MortalityV1Policy.EVALUATION_WINDOW_TICKS;

    private static final int REPEATS = 5;

    @Test
    void theCandidateSizesWereComparedOnTheProductionPolicy() {
        System.out.printf(Locale.ROOT, "%n=== A6.4 what each candidate contains at year 0 ===%n");
        System.out.printf(Locale.ROOT,
                "every row is the production FoundingPolicy, committed through the production founding"
                        + " transaction; the selected size is %d%n%n", FoundingPolicy.FOUNDER_COUNT);
        System.out.printf(Locale.ROOT, "%7s %9s %8s %8s %8s %8s %8s %8s %11s%n", "size", "children",
                "16-44", "45-59", "60-74", "75+", "pairs", "fertile", "households");

        for (int size : SIZES) {
            Readings atZero = new World(size, SimulationData.DEFAULT_SEED).readings();
            System.out.printf(Locale.ROOT, "%7d %9d %8d %8d %8d %8d %8d %8d %11d%n", size,
                    atZero.children(), atZero.reproductive(), atZero.middleAged(), atZero.elders(),
                    atZero.oldest(), atZero.pairs(), atZero.fertilePairs(), atZero.households());
        }
        System.out.printf(Locale.ROOT,
                "%n\"fertile\" is asked of FertilityV1Policy itself rather than restated, and the"
                        + " number that must not be zero is this one: a founded world with no eligible"
                        + " pair is a world the demographic loop cannot start in. The oldest band is"
                        + " bounded by the epoch rather than by taste — no founder may need a birth"
                        + " before tick zero — and INTERSEX is representable but never generated,"
                        + " because ADR-0040 refused to invent a frequency.%n%n");

        System.out.printf(Locale.ROOT, "=== A6.4 what the frozen loop does to each candidate ===%n");
        System.out.printf(Locale.ROOT, "%d seeds per row, production fertility + mortality, no Campaign"
                + " B%n%n", SEEDS);
        System.out.printf(Locale.ROOT, "%7s %6s %9s %8s %8s %9s %8s %8s %8s%n", "size", "year",
                "living", "births", "deaths", "children", "fertile", "peak", "empty");

        for (int size : SIZES) {
            for (int year : YEARS) {
                long living = 0L;
                long births = 0L;
                long deaths = 0L;
                long children = 0L;
                long fertile = 0L;
                long peak = 0L;
                int empty = 0;
                for (int attempt = 0; attempt < SEEDS; attempt++) {
                    World world = new World(size, SimulationData.DEFAULT_SEED + attempt);
                    world.stepTo(year);
                    Readings readings = world.readings();
                    living += readings.living();
                    births += readings.births();
                    deaths += readings.deaths();
                    children += readings.children();
                    fertile += readings.fertilePairs();
                    peak = Math.max(peak, world.peakLiving());
                    if (readings.living() == 0L) {
                        empty++;
                    }
                }
                System.out.printf(Locale.ROOT, "%7d %6d %9.1f %8.1f %8.1f %9.1f %8.1f %8d %8d%n",
                        size, year, living / (double) SEEDS, births / (double) SEEDS,
                        deaths / (double) SEEDS, children / (double) SEEDS,
                        fertile / (double) SEEDS, peak, empty);
            }
            System.out.printf(Locale.ROOT, "%n");
        }
        System.out.printf(Locale.ROOT,
                "\"births\" and \"deaths\" are canonical history facts, \"children\" are"
                        + " living people under sixteen, and \"peak\" is the largest living"
                        + " population any seed reached up to that year — the number that decides"
                        + " whether the settlement's capacity of %d is a limit anything reaches.%n%n",
                Settlement.MAX_CAPACITY);
    }

    @Test
    void theCasesTheSelectionDoesNotUseAreReportedToo() {
        System.out.printf(Locale.ROOT, "%n=== A6.4 capacity headroom and initialization cost ===%n");
        for (int size : SIZES) {
            long peak = 0L;
            int overCapacity = 0;
            for (int attempt = 0; attempt < SEEDS; attempt++) {
                World world = new World(size, SimulationData.DEFAULT_SEED + attempt);
                world.stepTo(50);
                peak = Math.max(peak, world.peakLiving());
                if (world.everOverCapacity()) {
                    overCapacity++;
                }
            }
            System.out.printf(Locale.ROOT,
                    "%7d founders: largest living population over 50 years = %d; the settlement's own"
                            + " capacity is %d and %d/%d seeds exceed it; the ceiling MAX_CAPACITY is %d;"
                            + " fresh-world initialization costs %s%n",
                    size, peak, Settlement.INITIAL_CAPACITY, overCapacity, SEEDS,
                    Settlement.MAX_CAPACITY, fixed(costOf(size)));
        }
        System.out.printf(Locale.ROOT,
                "%ncapacity is not enforced on a birth: MAX_CAPACITY is the ceiling the subsistence"
                        + " drift clamps to and the term food production reads, and nothing refuses a"
                        + " person for it. What a size must therefore satisfy is not that it fails to"
                        + " crash but that the population it grows stays under the capacity the"
                        + " settlement actually has, because a world founded already past its own"
                        + " capacity is a world whose food term was never about it.%n");
        System.out.printf(Locale.ROOT,
                "%ncentury extinction is deliberately not a selection input — a larger founding"
                        + " population buys more people, not more generations, because no second-"
                        + "generation pairing exists before Campaign B. Reported for the record only:%n");
        for (int size : SIZES) {
            int empty = 0;
            for (int attempt = 0; attempt < SEEDS; attempt++) {
                World world = new World(size, SimulationData.DEFAULT_SEED + attempt);
                world.stepTo(100);
                if (world.readings().living() == 0L) {
                    empty++;
                }
            }
            System.out.printf(Locale.ROOT, "%7d founders: empty at year 100 in %d/%d runs%n", size,
                    empty, SEEDS);
        }
        System.out.printf(Locale.ROOT, "%n");
    }

    // --- the world a candidate runs in -----------------------------------------------------------------

    /**
     * One candidate world: the production policy, the production founding transaction, the production
     * demographic rules, and nothing else.
     *
     * <p>Only the two demographic subsystems are registered, because this study asks a demographic
     * question. Registering the food, subsistence and construction rules would add their capacity
     * handling to the answer without changing what a founding population <i>contains</i>, and the point
     * here is the population rather than the settlement's economy.
     *
     * <p>The world is built through {@link FreshWorld#bootstrap} exactly as the startup path builds one
     * — an empty context, a settlement created by the ordinary allocator, the clock moved to the epoch
     * — so a candidate is a world this repository can actually produce.
     */
    private static final class World {

        private final WorldSimulation simulation;
        private long peakLiving;
        private boolean overCapacity;

        World(int founders, long seed) {
            SimulationContext context = new SimulationContext(SimulationTime.ZERO, NO_WORLD,
                    Settlements.empty(), WorldHistory.empty(), new SimulationRandom(seed),
                    Persons.empty(), Buildings.empty(), Households.empty());
            this.simulation = new WorldSimulation(context, List.of(new FertilitySubsystem(),
                    new MortalitySubsystem()));
            Settlement host = FreshWorld.bootstrap(simulation, WorldPosition.overworld(0, 0));
            simulation.commitFounding(
                    FoundingPolicy.plan(host.id(), FreshWorld.epoch(), founders));
            sample();
        }

        /** One demographic window: exactly one cadence step of the production clock. */
        void step() {
            simulation.restoreTick(simulation.tickCount() + WINDOW_TICKS - 1L);
            simulation.tick();
            sample();
        }

        /** Runs to a whole number of logical years, which is not a whole number of 30-day windows. */
        void stepTo(int years) {
            long windows = (long) years * HumanTime.DAYS_PER_YEAR / FertilityV1Policy.EVALUATION_WINDOW_DAYS;
            while (simulation.tickCount() - FreshWorld.EPOCH_TICKS < windows * WINDOW_TICKS) {
                step();
            }
        }

        long peakLiving() {
            return peakLiving;
        }

        boolean everOverCapacity() {
            return overCapacity;
        }

        private void sample() {
            long living = 0L;
            for (Person person : simulation.persons().all()) {
                if (person.alive()) {
                    living++;
                }
            }
            peakLiving = Math.max(peakLiving, living);
            for (Settlement settlement : simulation.settlements().all()) {
                overCapacity |= living > settlement.subsistenceCapacity();
            }
        }

        Readings readings() {
            List<Person> everyone = simulation.persons().all();
            long tick = simulation.tickCount();
            long living = 0L;
            long children = 0L;
            long reproductive = 0L;
            long middleAged = 0L;
            long elders = 0L;
            long oldest = 0L;
            for (Person person : everyone) {
                if (!person.alive()) {
                    continue;
                }
                living++;
                long age = ageOf(person, tick);
                if (age < 16L) {
                    children++;
                }
                if (age >= FertilityV1Policy.MINIMUM_FERTILE_AGE_YEARS
                        && age < FertilityV1Policy.MAXIMUM_FERTILE_AGE_YEARS) {
                    reproductive++;
                }
                if (age >= 45L && age < 60L) {
                    middleAged++;
                } else if (age >= 60L && age < 75L) {
                    elders++;
                } else if (age >= 75L) {
                    oldest++;
                }
            }

            // The canonical link is stored on the lower endpoint only, so each pair is visited once —
            // by its owner. Reading it off both endpoints would double every count.
            long pairs = 0L;
            long fertilePairs = 0L;
            for (Person owner : everyone) {
                Optional<PersonId> spouse = owner.canonicalSpouse();
                if (spouse.isEmpty() || !owner.alive()) {
                    continue;
                }
                Person partner = simulation.persons().find(spouse.orElseThrow()).orElseThrow();
                if (!partner.alive()) {
                    continue;
                }
                pairs++;
                Optional<Household> homeA = simulation.households().householdOf(owner.id());
                Optional<Household> homeB = simulation.households().householdOf(partner.id());
                Optional<HouseholdId> shared = homeA
                        .filter(home -> homeB.map(Household::id).filter(home.id()::equals).isPresent())
                        .map(Household::id);
                if (FertilityV1Policy.whyNotEligible(tick, owner, partner, shared,
                        OptionalLong.empty()).isEmpty()) {
                    fertilePairs++;
                }
            }

            long births = 0L;
            long deaths = 0L;
            for (HistoricalFact fact : simulation.history().all()) {
                if (fact instanceof PersonBorn) {
                    births++;
                } else if (fact instanceof PersonDied) {
                    deaths++;
                }
            }
            return new Readings(living, births, deaths, children, reproductive, middleAged, elders,
                    oldest, pairs, fertilePairs, simulation.households().all().size());
        }
    }

    private record Readings(long living, long births, long deaths, long children, long reproductive,
            long middleAged, long elders, long oldest, long pairs, long fertilePairs,
            long households) {
    }

    private static long ageOf(Person person, long tick) {
        return person.birthAt().map(birth -> HumanTime.yearsLived(tick - birth.tick())).orElse(-1L);
    }

    /** The cost of the whole fresh-world operation — epoch, settlement and population — best of five. */
    private static double costOf(int size) {
        double best = Double.MAX_VALUE;
        for (int repeat = 0; repeat < REPEATS; repeat++) {
            long start = System.nanoTime();
            new World(size, SimulationData.DEFAULT_SEED);
            best = Math.min(best, (System.nanoTime() - start) / 1_000_000.0);
        }
        return best;
    }

    private static String fixed(double value) {
        return String.format(Locale.ROOT, "%.2f ms", value);
    }

    /** A founding population must not read the physical world, so every read throws. */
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
