package com.citystates.simulation.person;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.FreshWorld;
import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.Subsystem;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.building.ConstructionSubsystem;
import com.citystates.simulation.demography.FertilitySubsystem;
import com.citystates.simulation.demography.FertilityV1Policy;
import com.citystates.simulation.demography.MortalitySubsystem;
import com.citystates.simulation.history.HistoricalFact;
import com.citystates.simulation.history.PersonBorn;
import com.citystates.simulation.history.PersonDied;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.settlement.FoodProductionSubsystem;
import com.citystates.simulation.settlement.HouseholdConsumptionSubsystem;
import com.citystates.simulation.settlement.Settlements;
import com.citystates.simulation.settlement.SubsistenceDriftSubsystem;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Whether the frozen {@code 50/1000} is still the right baseline now that a person may hold more than
 * one pair in a life — re-measured on the production lifecycle B1.4.2 built.
 *
 * <p><b>Why the old evidence is stale.</b> B1.3 selected this rate by sweeping the production rule
 * over a century, but in the world it swept a canonical spouse link was never cleared: a survivor of
 * a pair was permanently occupied by a dead partner's link, so the candidate pool shrank with every
 * death and the rate was chosen against an artificially small pool
 * ([ADR-0053](../../../../../../../docs/adr/0053-pairing-v1-policy.md) §11).
 * [ADR-0054](../../../../../../../docs/adr/0054-relationship-lifecycle.md) then made a death clear
 * the link and archive one ended record, so the widowed are back in the pool through the rule as
 * written. B1.4.3's whole question is whether that changes the answer. This harness is the re-run:
 * the same three serious candidates, the same rule, and the lifecycle registered.
 *
 * <p><b>The rule under test is production, and the hazard is stated rather than copied.</b> Each
 * candidate is driven by a harness-local subsystem that calls the real
 * {@link PairingSubsystem#evaluate(Persons, SimulationRandom, long, long)} at the production
 * subsystem's own order and cadence — the same shape the registered rule runs in, with only the
 * constant parameterized, exactly as B1.3's sweep did. Everything else is production: the founding
 * policy's hundred dated founders, Fertility V1, Mortality V1, the death that ends a pair inside its
 * own commit, {@link EndedPairs}, and one shared annual boundary for all three rules.
 *
 * <p><b>What is a result and what is not.</b> The acceptance criteria this sweep is judged against
 * are named by the roadmap's B1.4.3 slice and recorded in ADR-0053 §20: second-generation pair
 * continuity, a meaningful unpaired population, survivors who can pair again, no pathological serial
 * pairing, room left for later social modifiers, and no claim of equilibrium. The largest century is
 * <b>not</b> the winner, and no figure here is calibrated to any human population's statistics. The
 * harness asserts the invariants that make the numbers trustworthy and prints everything else.
 */
class MeasurePairingRateTest {

    /** Several deterministic seeds, so a shape is a shape rather than an anecdote. */
    private static final long[] SEEDS = {1L, 7L, 20_260_929L};

    /** The serious candidates B1.1 named and B1.3 selected among, in parts per thousand per year. */
    private static final long[] CANDIDATES = {20L, 50L, 100L};

    private static final int[] REPORT_YEARS = {0, 1, 3, 5, 25, 50, 75, 100, 125, 150};

    /**
     * A hundred and fifty annual pairing boundaries. B1.3 could only run a hundred, and the lifecycle
     * has larger effects late — so the horizon is extended while the century is this cheap.
     */
    private static final int HORIZON_YEARS = 150;

    private static final long WINDOW_TICKS = PairingV1Policy.WINDOW_TICKS;
    private static final long CADENCE = PairingV1Policy.EVALUATION_WINDOW_TICKS;
    private static final WorldPosition POSITION = WorldPosition.overworld(-64, 96);

    private static final WorldView NO_WORLD = new WorldView() {

        @Override
        public long worldGameTime() {
            throw new AssertionError("the simulation core must not read the Minecraft clock");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("the simulation core must not inspect or load chunks");
        }
    };

    @Test
    void theRateIsRevalidatedByRunningTheProductionLifecycleAtEachCandidate() {
        System.out.printf(Locale.ROOT,
                "%n=== B1.4.3: is 50/1000 still the right baseline once a life may hold several pairs? ===%n"
                        + "the founding policy's hundred dated founders, the registered composition with the"
                        + " pairing rule's own order and cadence at a STATED hazard, Fertility V1, Mortality V1"
                        + " and the B1.4.2 lifecycle (a death clears the link inside its own commit and"
                        + " archives one ended record). Three seeds, ten report years, 150 annual pairing"
                        + " boundaries.%n"
                        + "  cur       : canonical links, which is current pairs%n"
                        + "  ended     : ended records in the store%n"
                        + "  eps/v1    : pair episodes ever formed, and of those, episodes the rule formed"
                        + " (the rest are the founding policy's initial pairs)%n"
                        + "  fcur/desc : founding pairs still current, and current pairs whose partners were"
                        + " both born after the world began%n"
                        + "  dEver     : descendant-descendant episodes ever formed, ended ones included%n"
                        + "  widows    : living people whose pair ended and who hold no current link%n"
                        + "  avail     : living people this rule could pair at this boundary%n"
                        + "  again     : living people on a second-or-later pair (a current link plus an end)%n"
                        + "  p1/p2/p3  : living people on their first, second, third-or-later pair%n"
                        + "  max/mean  : the largest lifetime pair count held by anybody, and the mean over"
                        + " living adults%n"
                        + "  fert/co   : pairs Fertility V1 can conceive for, and current pairs sharing a"
                        + " household%n"
                        + "  pco       : of those, pairs this rule formed%n"
                        + "  ms        : cumulative time in the pairing windows%n%n");

        for (long hazard : CANDIDATES) {
            System.out.printf(Locale.ROOT, "--- %d in 1,000 per year (%.0f%% per candidate) ---%n%n",
                    hazard, hazard / 10.0);
            for (long seed : SEEDS) {
                Century century = runCentury(seed, hazard, true);
                System.out.printf(Locale.ROOT, "  seed %d%n", seed);
                print(century);
            }
        }

        // The same world twice is the same century, twice. The whole table is compared, not a
        // checksum of it, so a change anywhere in the run has to show up as a difference.
        System.out.printf(Locale.ROOT,
                "%n--- determinism: the same seed, rate and composition, run twice ---%n");
        Century first = runCentury(1L, 50L, true);
        Century second = runCentury(1L, 50L, true);
        assertEquals(first.rows(), second.rows(),
                "the same world reaches the same century: every draw is addressed by the boundary and"
                        + " the pair's own id, and nothing iterates a hash map");
        assertEquals(first.timings().size(), second.timings().size());
        assertEquals(first.summary(), second.summary(),
                "including the wait tables, which observe canonical state only");

        System.out.printf(Locale.ROOT,
                "%n--- control: the same world and clock with the pairing rule left out ---%n"
                        + "the lifecycle still runs — founder pairs still end and are still archived — so the"
                        + " difference from the rows above is what the rule does, not what a death does.%n");
        print(runCentury(1L, 50L, false));

        if (PairingV1Policy.PAIRING_HAZARD_NUMERATOR != 50L) {
            throw new AssertionError("the frozen pairing hazard is "
                    + PairingV1Policy.PAIRING_HAZARD_NUMERATOR + " but this re-validation measured 20,"
                    + " 50 and 100 and selected 50; re-run the sweep and record a new selection rather"
                    + " than editing the constant, because every recorded figure describes a world with"
                    + " a different rate");
        }
    }

    // ------------------------------------------------------------------------------------------
    // One century
    // ------------------------------------------------------------------------------------------

    /** One century of one founded world at one stated hazard, with the lifecycle active either way. */
    private static Century runCentury(long seed, long hazard, boolean pairing) {
        HarnessWorld harness = freshWorld(seed, hazard, pairing);
        WorldSimulation world = harness.world();
        long epoch = world.tickCount();
        Set<String> foundingPairs = canonicalKeys(world);
        Observer observer = new Observer();
        List<String> rows = new ArrayList<>();
        List<Double> timings = new ArrayList<>();
        int nextReport = 0;
        int boundaries = 0;

        // The first observation is the world as founded: founders already in a pair are recorded as
        // paired without a wait, because their pair was initial state and not this rule's outcome.
        Counts founded = observe(world, epoch, 0, observer, foundingPairs, true);
        if (REPORT_YEARS.length > 0 && REPORT_YEARS[0] == 0) {
            rows.add(row(founded));
            timings.add(0.0);
            nextReport = 1;
        }

        while (boundaries < HORIZON_YEARS) {
            stepWindow(world);
            if (world.tickCount() % CADENCE != 0L) {
                continue;
            }
            boundaries++;
            int year = boundaries;
            // The rule runs inside the tick, at its own order, on this same boundary: the production
            // matcher and the production canonical commit, with only the hazard stated. The harness
            // does not evaluate a second time after the boundary — that would let a survivor pair in
            // the window their partner died in, which the production order deliberately prevents.
            Counts counts = observe(world, epoch, year, observer, foundingPairs, false);
            if (nextReport < REPORT_YEARS.length && year == REPORT_YEARS[nextReport]) {
                rows.add(row(counts));
                timings.add(harness.pairingNanos() / 1e6);
                nextReport++;
            }
        }

        assertEquals(0L, observer.invariantViolations,
                "a person's lifetime pair count is the ended records about them plus their current"
                        + " pair, for every person at every boundary");
        assertEquals(0L, observer.sameBoundary,
                "no pair ends and re-forms in one window: pairing runs before mortality");
        assertEquals(0L, relationshipFacts(world), "pair formation and pair ending write no fact");
        assertTrue(world.endedPairs().size() > 0L || foundingPairs.isEmpty(),
                "a founded world whose pairs never ended would mean the lifecycle did not run");

        return new Century(rows, timings, summarize(world, epoch, observer, foundingPairs));
    }

    /**
     * One report line: what the world holds at a boundary, in the columns the header names. The
     * pairing window's elapsed milliseconds are deliberately not part of the compared row — the
     * world is deterministic, a stopwatch is not — and are printed beside it.
     */
    private static String row(Counts counts) {
        return String.format(Locale.ROOT,
                "%5d %8d %10d %7d %7d %7d %7d %7d %7d %7d %7d %8d %7d %7d %7d %7d %7d %7d %8d"
                        + " %6.2f %6d %6d %6d",
                counts.year(), counts.living(), counts.identities(), counts.births(), counts.deaths(),
                counts.currentPairs(), counts.endedPairs(), counts.episodes(), counts.ruleEpisodes(),
                counts.founderCurrent(), counts.descendantCurrent(), counts.descendantEver(),
                counts.widows(), counts.available(), counts.again(), counts.firstPair(),
                counts.secondPair(), counts.thirdPair(), counts.maxLifetime(),
                counts.meanAdultLifetime(), counts.fertilePairs(), counts.coResident(),
                counts.pairingCoResident());
    }

    private static void print(Century century) {
        System.out.printf(Locale.ROOT,
                "%5s %8s %10s %7s %7s %7s %7s %7s %7s %7s %7s %8s %7s %7s %7s %7s %7s %7s %8s"
                        + " %6s %6s %6s %6s %9s%n",
                "year", "living", "identities", "births", "deaths", "cur", "ended", "eps", "v1",
                "fcur", "desc", "dEver", "widows", "avail", "again", "p1", "p2", "p3", "max", "mean",
                "fert", "co", "pco", "ms");
        for (int index = 0; index < century.rows().size(); index++) {
            System.out.printf(Locale.ROOT, "%s %9.1f%n", century.rows().get(index),
                    century.timings().get(index));
        }
        System.out.println(century.summary());
        System.out.println();
    }

    // ------------------------------------------------------------------------------------------
    // Observation, wait tracking and the canonical invariant
    // ------------------------------------------------------------------------------------------

    /** What one boundary holds, before anything is interpreted. */
    private record Counts(int year, long living, long identities, long births, long deaths,
            long currentPairs, long endedPairs, long episodes, long ruleEpisodes, long founderCurrent,
            long descendantCurrent, long descendantEver, long widows, long available, long again,
            long firstPair, long secondPair, long thirdPair, long maxLifetime,
            double meanAdultLifetime, long fertilePairs, long coResident, long pairingCoResident) {
    }

    /**
     * One report table's rows, the pairing window's elapsed time beside each, and the wait/lifetime
     * facts that only the whole run can report. Timing is separate because the world is
     * deterministic and a stopwatch is not.
     */
    private record Century(List<String> rows, List<Double> timings, String summary) {
    }

    /** What the whole century adds up to, beyond the boundary-by-boundary rows. */
    private static String summarize(WorldSimulation world, long epoch, Observer observer,
            Set<String> foundingPairs) {
        List<Person> people = world.persons().all();
        int[] distribution = new int[4];
        long maxLifetime = 0L;
        long everPaired = observer.everPaired.size();
        long everRepeated = observer.everRepeated.size();
        for (Person person : people) {
            long lifetime = world.endedPairsOf(person.id()).size()
                    + (world.spouseOf(person.id()).isPresent() ? 1L : 0L);
            maxLifetime = Math.max(maxLifetime, lifetime);
            distribution[(int) Math.min(lifetime, 3L)]++;
        }

        StringBuilder builder = new StringBuilder();
        builder.append("  first pair   : within 1y ").append(fraction(observer.firstWaits, 1))
                .append(", 3y ").append(fraction(observer.firstWaits, 3))
                .append(", 5y ").append(fraction(observer.firstWaits, 5))
                .append("; mean ").append(mean(observer.firstWaits))
                .append("y, median ").append(median(observer.firstWaits)).append("y")
                .append(" (n=").append(observer.firstWaits.size()).append(")")
                .append(System.lineSeparator());
        builder.append("  pair again   : within 1y ").append(fraction(observer.repeatWaits, 1))
                .append(", 3y ").append(fraction(observer.repeatWaits, 3))
                .append(", 5y ").append(fraction(observer.repeatWaits, 5))
                .append("; mean ").append(mean(observer.repeatWaits))
                .append("y, median ").append(median(observer.repeatWaits)).append("y")
                .append(" (n=").append(observer.repeatWaits.size()).append(")")
                .append(System.lineSeparator());
        builder.append("  repeat ages  : ").append(observer.repeatAges.isEmpty() ? "none"
                        : min(observer.repeatAges) + "/" + mean(observer.repeatAges) + "/"
                                + max(observer.repeatAges))
                .append(" (min/mean/max completed years at a second-or-later pair)")
                .append(System.lineSeparator());
        builder.append("  lifetimes    : identities with 0/1/2/3+ lifetime pairs ")
                .append(distribution[0]).append("/").append(distribution[1]).append("/")
                .append(distribution[2]).append("/").append(distribution[3])
                .append("; max ").append(maxLifetime)
                .append("; people ever on a second-or-later pair ").append(everRepeated)
                .append(" of ").append(everPaired).append(" who ever paired")
                .append(System.lineSeparator());
        builder.append("  later births : ").append(birthsAfterAnEndedPair(world))
                .append(" of ").append(facts(world, PersonBorn.class))
                .append(" births have a parent whose earlier pair had already ended (dated ends only;"
                        + " an undated migrated end cannot be judged)")
                .append(System.lineSeparator());
        builder.append("  ended store  : ").append(world.endedPairs().size()).append(" records, ")
                .append(String.format(Locale.ROOT, "%.3f", world.endedPairs().size()
                        / (double) people.size()))
                .append(" per identity; at the recorded 68.9-72.4 B per runtime record that is ~")
                .append(String.format(Locale.ROOT, "%.1f",
                        world.endedPairs().size() * 72.4 / (1024.0 * 1024.0)))
                .append(" MiB")
                .append(System.lineSeparator());
        builder.append("  invariants   : lifetime-pair violations ").append(observer.invariantViolations)
                .append(", same-boundary remarriages ").append(observer.sameBoundary)
                .append(", stale links 0, relationship facts ").append(relationshipFacts(world));
        return builder.toString();
    }

    /** Mutable tracking a century needs and a boundary cannot express: waits and episode counts. */
    private static final class Observer {

        private final Map<Long, Integer> firstAvailableSince = new LinkedHashMap<>();
        private final Map<Long, Integer> againAvailableSince = new LinkedHashMap<>();
        private final Map<Long, Long> endedCount = new LinkedHashMap<>();
        private final Map<Long, Boolean> wasPaired = new LinkedHashMap<>();
        private final Set<Long> everPaired = new LinkedHashSet<>();
        private final Set<Long> everRepeated = new LinkedHashSet<>();
        private final List<Integer> firstWaits = new ArrayList<>();
        private final List<Integer> repeatWaits = new ArrayList<>();
        private final List<Integer> repeatAges = new ArrayList<>();
        private long invariantViolations;
        private long sameBoundary;
    }

    /**
     * One boundary of observation, which also maintains every invariant the slice is about.
     *
     * <p><b>The one that matters most is the canonical identity:</b> a person's lifetime pair count
     * is the ended records about them plus their current pair, for every person at every boundary. The
     * cross-check is the two-sided sum — every episode has exactly two endpoints, so the sum of every
     * person's lifetime count is twice the episode count — and a mismatch is an implementation defect
     * rather than a statistic. The same walk records first-pair and repeat-pair waits from canonical
     * state — when a person was first available, when they first held a pair, and when a pair that
     * ended left them available again — because the model stores no pair start time to read.
     */
    private static Counts observe(WorldSimulation world, long epoch, int year, Observer observer,
            Set<String> foundingPairs, boolean initial) {
        long boundary = world.tickCount();
        long living = 0L;
        long currentPairs = 0L;
        long widows = 0L;
        long available = 0L;
        long again = 0L;
        long firstPair = 0L;
        long secondPair = 0L;
        long thirdPair = 0L;
        long maxLifetime = 0L;
        long adultLifetimeSum = 0L;
        long adults = 0L;
        long fertilePairs = 0L;
        long coResident = 0L;
        long pairingCoResident = 0L;
        long founderCurrent = 0L;
        long descendantCurrent = 0L;
        long descendantEver = 0L;
        long lifetimeSides = 0L;
        long ended = world.endedPairs().size();

        for (Person person : world.persons().all()) {
            long id = person.id().value();
            List<EndedPair> past = world.endedPairsOf(person.id());
            Optional<PersonId> spouse = world.spouseOf(person.id());
            boolean current = spouse.isPresent();
            long lifetime = past.size() + (current ? 1L : 0L);
            lifetimeSides += lifetime;
            maxLifetime = Math.max(maxLifetime, lifetime);
            long previousEnded = observer.endedCount.getOrDefault(id, 0L);
            boolean previousCurrent = observer.wasPaired.getOrDefault(id, false);

            // An end dated at this very boundary cannot coexist with a current pair: pairing runs
            // before mortality, so the window that ended a pair could not have formed one for the
            // same person.
            if (current) {
                for (EndedPair record : past) {
                    if (record.endedAt().isPresent()
                            && record.endedAt().orElseThrow().tick() == boundary) {
                        observer.sameBoundary++;
                    }
                }
            }

            if (person.alive()) {
                living++;

                // A pair formed and ended inside one window — pairing formed it, mortality ended it at
                // the same boundary — is invisible to a scan that runs after the tick, so the ended
                // record itself dates it. It is counted as this person's episode with the wait its
                // availability can supply, rather than dropped. The gate is that the person held NO
                // pair at the previous observation: a person who was paired then and whose pair
                // ended now formed that pair years ago, and its end is not a repeat episode.
                if (past.size() > (int) previousEnded && !initial && !previousCurrent) {
                    long formedAndEnded = past.size() - previousEnded;
                    for (long episode = 0; episode < formedAndEnded; episode++) {
                        if (!observer.everPaired.contains(id)) {
                            Integer since = observer.firstAvailableSince.remove(id);
                            observer.firstWaits.add(year - (since == null ? year : since));
                            observer.everPaired.add(id);
                        } else if (!observer.everRepeated.contains(id)) {
                            Integer since = observer.againAvailableSince.remove(id);
                            observer.repeatWaits.add(year - (since == null ? year : since));
                            observer.everRepeated.add(id);
                            observer.repeatAges.add((int) PairingV1Policy
                                    .completedYearsAt(person, boundary).orElse(0L));
                        }
                    }
                }

                if (current) {
                    Person partner = world.persons().find(spouse.orElseThrow()).orElseThrow();
                    if (!partner.alive()) {
                        throw new AssertionError("a living person holds a link to a dead partner at "
                                + boundary + ": the death commit should have cleared it");
                    }
                    if (!observer.everPaired.contains(id)) {
                        if (!initial) {
                            Integer since = observer.firstAvailableSince.remove(id);
                            observer.firstWaits.add(year - (since == null ? year : since));
                        }
                        observer.everPaired.add(id);
                    }
                    if (!past.isEmpty()) {
                        if (!observer.everRepeated.contains(id)) {
                            observer.everRepeated.add(id);
                            observer.repeatAges.add((int) PairingV1Policy
                                    .completedYearsAt(person, boundary).orElse(0L));
                        }
                        Integer since = observer.againAvailableSince.remove(id);
                        if (since != null) {
                            observer.repeatWaits.add(year - since);
                        }
                    }
                    observer.firstAvailableSince.remove(id);
                    // The link lives on the lower id, so the canonical owner is the only endpoint
                    // that counts a pair once.
                    if (person.id().value() < spouse.orElseThrow().value()) {
                        currentPairs++;
                        String key = key(person.id(), spouse.orElseThrow());
                        if (foundingPairs.contains(key)) {
                            founderCurrent++;
                        }
                        if (bornAfter(person, epoch) && bornAfter(partner, epoch)) {
                            descendantCurrent++;
                            descendantEver++;
                        }
                        Optional<HouseholdId> mine = world.households().householdOf(person.id())
                                .map(Household::id);
                        Optional<HouseholdId> theirs = world.households().householdOf(partner.id())
                                .map(Household::id);
                        boolean together = mine.isPresent() && mine.equals(theirs);
                        if (together) {
                            coResident++;
                            if (!foundingPairs.contains(key)) {
                                pairingCoResident++;
                            }
                        }
                        if (FertilityV1Policy.whyNotEligible(boundary, person, partner,
                                together ? mine : Optional.empty(), OptionalLong.empty()).isEmpty()) {
                            fertilePairs++;
                        }
                    }
                    if (past.isEmpty()) {
                        firstPair++;
                    } else if (past.size() == 1) {
                        secondPair++;
                    } else {
                        thirdPair++;
                    }
                    if (!past.isEmpty()) {
                        again++;
                    }
                } else if (PairingV1Policy.available(person, world.persons(), boundary)) {
                    available++;
                    if (!past.isEmpty()) {
                        widows++;
                        observer.againAvailableSince.putIfAbsent(id, year);
                    } else {
                        observer.firstAvailableSince.putIfAbsent(id, year);
                    }
                } else if (!past.isEmpty()) {
                    // A widowed person the rule cannot consider yet — below adulthood or undated —
                    // is still a survivor whose pair ended; the column counts them as such.
                    widows++;
                }

                boolean isAdult = PairingV1Policy.completedYearsAt(person, boundary)
                        .stream().anyMatch(age -> age >= PairingV1Policy.MINIMUM_PAIRING_AGE_YEARS);
                if (isAdult) {
                    adults++;
                    adultLifetimeSum += lifetime;
                }
            }

            observer.endedCount.put(id, (long) past.size());
            observer.wasPaired.put(id, current);
        }

        // Descendant-descendant episodes ever formed: every ended record plus every current link.
        for (EndedPair record : world.endedPairs()) {
            Person first = world.persons().find(record.first()).orElseThrow();
            Person second = world.persons().find(record.second()).orElseThrow();
            if (bornAfter(first, epoch) && bornAfter(second, epoch)) {
                descendantEver++;
            }
        }

        // The two-sided cross-check: every episode has exactly two endpoints.
        if (lifetimeSides != 2L * (ended + currentPairs)) {
            observer.invariantViolations++;
        }
        // No pair may be both current and ended, which is the whole meaning of the two states.
        for (Person person : world.persons().all()) {
            Optional<PersonId> spouse = person.canonicalSpouse();
            if (spouse.isEmpty()) {
                continue;
            }
            if (world.endedPairs().contains(new EndedPair(person.id(), spouse.orElseThrow(),
                    Optional.empty()))) {
                observer.invariantViolations++;
            }
        }

        long episodes = ended + currentPairs;
        long founderEpisodes = founderCurrent + world.endedPairs().stream()
                .filter(record -> foundingPairs.contains(key(record.first(), record.second())))
                .count();
        return new Counts(year, living, world.persons().size(), facts(world, PersonBorn.class),
                facts(world, PersonDied.class), currentPairs, ended, episodes,
                Math.max(0L, episodes - founderEpisodes), founderCurrent, descendantCurrent,
                descendantEver, widows, available, again, firstPair, secondPair, thirdPair,
                maxLifetime, adults == 0L ? 0.0 : adultLifetimeSum / (double) adults, fertilePairs,
                coResident, pairingCoResident);
    }

    /** The founding policy's initial pairs, as canonical keys, read once at the world's first tick. */
    private static Set<String> canonicalKeys(WorldSimulation world) {
        Set<String> keys = new LinkedHashSet<>();
        for (Person person : world.persons().all()) {
            person.canonicalSpouse().ifPresent(spouse -> keys.add(key(person.id(), spouse)));
        }
        return keys;
    }

    private static String key(PersonId first, PersonId second) {
        return first.value() < second.value() ? first.value() + ":" + second.value()
                : second.value() + ":" + first.value();
    }

    /**
     * Births whose child has a parent that had already ended an earlier pair when the child was born.
     *
     * <p>Read from canonical state: a birth fact carries the newborn with its parent ids, and the
     * parent's ended records carry the tick they ended at. An end with no tick — which only a
     * migration writes — cannot be judged and is not guessed at.
     */
    private static long birthsAfterAnEndedPair(WorldSimulation world) {
        long count = 0L;
        for (HistoricalFact fact : world.history().all()) {
            if (!(fact instanceof PersonBorn born)) {
                continue;
            }
            long at = born.at().tick();
            for (PersonId parentId : born.newborn().parents()) {
                boolean hadEndedPair = world.endedPairsOf(parentId).stream()
                        .anyMatch(record -> record.endedAt().isPresent()
                                && record.endedAt().orElseThrow().tick() < at);
                if (hadEndedPair) {
                    count++;
                    break;
                }
            }
        }
        return count;
    }

    private static String fraction(List<Integer> waits, int withinYears) {
        if (waits.isEmpty()) {
            return "n/a of 0";
        }
        long within = waits.stream().filter(wait -> wait <= withinYears).count();
        return within + "/" + waits.size() + " ("
                + Math.round(100.0 * within / waits.size()) + "%)";
    }

    private static String mean(List<Integer> values) {
        return values.isEmpty() ? "n/a"
                : String.format(Locale.ROOT, "%.1f",
                        values.stream().mapToLong(Integer::longValue).average().orElseThrow());
    }

    private static String median(List<Integer> values) {
        if (values.isEmpty()) {
            return "n/a";
        }
        List<Integer> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        int middle = sorted.size() / 2;
        double median = sorted.size() % 2 == 1 ? sorted.get(middle)
                : (sorted.get(middle - 1) + sorted.get(middle)) / 2.0;
        return String.format(Locale.ROOT, "%.1f", median);
    }

    private static String min(List<Integer> values) {
        return String.valueOf(values.stream().mapToInt(Integer::intValue).min().orElseThrow());
    }

    private static String max(List<Integer> values) {
        return String.valueOf(values.stream().mapToInt(Integer::intValue).max().orElseThrow());
    }

    private static boolean bornAfter(Person person, long epoch) {
        return person.birthAt().map(birth -> birth.tick() > epoch).orElse(false);
    }

    private static long facts(WorldSimulation world, Class<? extends HistoricalFact> type) {
        long count = 0L;
        for (HistoricalFact fact : world.history().all()) {
            if (type.isInstance(fact)) {
                count++;
            }
        }
        return count;
    }

    /** Every historical fact that is about a relationship. There is no such type, so this is zero. */
    private static long relationshipFacts(WorldSimulation world) {
        long count = 0L;
        for (HistoricalFact fact : world.history().all()) {
            if (!(fact instanceof PersonBorn) && !(fact instanceof PersonDied)) {
                count++;
            }
        }
        return count;
    }

    // ------------------------------------------------------------------------------------------
    // The composition and the clock
    // ------------------------------------------------------------------------------------------

    /**
     * A genuinely new world's beginning, exactly as a server's startup path produces one, with the
     * production composition and — when {@code pairing} — the rule at its own order and cadence but
     * at the stated hazard rather than the frozen constant.
     */
    private static HarnessWorld freshWorld(long seed, long hazard, boolean pairing) {
        SimulationContext context = new SimulationContext(SimulationTime.ZERO, NO_WORLD,
                Settlements.empty(), WorldHistory.empty(), new SimulationRandom(seed), Persons.empty(),
                Buildings.empty(), Households.empty(), EndedPairs.empty());
        List<Subsystem> composition = new ArrayList<>(List.of(
                new SubsistenceDriftSubsystem(), new ConstructionSubsystem(),
                new WorkRoutineSubsystem(), new FoodProductionSubsystem(),
                new HouseholdConsumptionSubsystem()));
        StatedHazardPairing rule = pairing ? new StatedHazardPairing(hazard) : null;
        if (rule != null) {
            composition.add(rule);
        }
        composition.add(new FertilitySubsystem());
        composition.add(new MortalitySubsystem());
        WorldSimulation world = new WorldSimulation(context, composition);
        FreshWorld.begin(world, POSITION);
        return new HarnessWorld(world, rule);
    }

    /** One world and the stated-hazard rule inside it, when one is registered. */
    private record HarnessWorld(WorldSimulation world, StatedHazardPairing rule) {

        long pairingNanos() {
            return rule == null ? 0L : rule.nanos;
        }
    }

    /** The server's own clock reaching the next thirty-day boundary, without ticking it 720,000 times. */
    private static void stepWindow(WorldSimulation world) {
        world.restoreTick(world.tickCount() + WINDOW_TICKS - 1L);
        world.tick();
    }

    /**
     * The registered pairing rule's own shape — its id, its interval and its order — with the hazard
     * supplied by the harness rather than read from {@link PairingV1Policy}. Every decision still
     * comes from the production matcher, predicate and canonical commit, and it runs inside the tick
     * at the production rule's own place in the composition.
     */
    private static final class StatedHazardPairing implements Subsystem {

        private final long hazard;
        private long nanos;

        private StatedHazardPairing(long hazard) {
            this.hazard = hazard;
        }

        @Override
        public String id() {
            return PairingSubsystem.ID;
        }

        @Override
        public long intervalTicks() {
            return CADENCE;
        }

        @Override
        public int order() {
            return PairingSubsystem.ORDER;
        }

        @Override
        public void tick(SimulationContext context) {
            long start = System.nanoTime();
            PairingSubsystem.evaluate(context.persons(), context.random(), context.time().tick(), hazard);
            nanos += System.nanoTime() - start;
        }
    }
}
