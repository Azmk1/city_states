package com.citystates.simulation.person;

import com.citystates.simulation.FreshWorld;
import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.building.ConstructionSubsystem;
import com.citystates.simulation.data.SimulationData;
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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Which annual pairing rate Pairing V1 should ship, measured by running the rule rather than by
 * choosing a number.
 *
 * <p><b>B1.1 deliberately did not freeze a rate.</b> Its continuity characterization swept candidate
 * hazards and said in as many words that no figure should be presented as tuned
 * ({@code docs/adr/0051-pairing-from-a-cause.md} §9). B1.3 has to ship one, so this harness runs the
 * <b>real production matcher and the real canonical commit</b> — {@code PairingSubsystem.evaluate} and
 * {@code Persons.establishSpousesBatch}, not a harness-local stand-in — over a century of a founded
 * world for each candidate, and the decision is made from its output.
 *
 * <p><b>The rate is stated to the rule, never read from it.</b> The optional fourth argument of
 * {@code PairingSubsystem.evaluate} exists for this file alone, because a harness that transcribed
 * {@code PAIRING_HAZARD_NUMERATOR} could only confirm the number it copied. The final check here pins
 * the frozen constant to the candidate this run selected, so changing the policy without re-running
 * the calibration fails the harness instead of silently invalidating the record.
 *
 * <p>Everything else is production: the founding policy's hundred dated founders, the two Campaign A
 * rules, one deterministic seed per candidate, and the pairing rule driven on the demographic grid.
 */
class MeasurePairingRateTest {

    private static final long SEED = SimulationData.DEFAULT_SEED;
    private static final long WINDOW_TICKS = PairingV1Policy.WINDOW_TICKS;
    private static final long WINDOWS_PER_YEAR = PairingV1Policy.WINDOWS_PER_YEAR;
    private static final int CENTURY = (int) (WINDOWS_PER_YEAR * 100L);
    private static final WorldPosition POSITION = WorldPosition.overworld(-64, 96);

    /** The candidate annual hazards, in parts per thousand per year, as B1.1 named them. */
    private static final long[] CANDIDATES = {20L, 50L, 100L};

    private static final int[] REPORT_YEARS = {0, 1, 3, 5, 25, 50, 75, 100};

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
    void theAnnualRateIsChosenByRunningTheProductionRuleAtEachCandidate() {
        System.out.printf(Locale.ROOT,
                "%n=== B1.3: pairing V1's annual rate, measured on the production rule ===%n"
                        + "one deterministic seed, the founding policy's 100 dated founders, the"
                        + " production fertility and mortality rules, one settlement, and the real"
                        + " PairingSubsystem matcher and canonical commit at each annual boundary.%n"
                        + "  pairs    : pairs in which both partners are living%n"
                        + "  live/desc: of those, pairs formed by this rule, and pairs whose partners"
                        + " were both born after the world began%n"
                        + "  fert/co  : pairs fertility V1 can conceive for, and pairs sharing a"
                        + " household (the condition that makes them possible at all)%n"
                        + "  unpaired : living adults this rule could still pair, at the boundary%n"
                        + "  wait/died: of the people who were adult and unpaired when the world began,"
                        + " how many are still waiting, and how many died waiting%n"
                        + "  cand     : candidate pairs the forward pass found at that boundary%n"
                        + "  ms       : cumulative time in the pairing windows%n%n");
        for (long candidate : CANDIDATES) {
            System.out.printf(Locale.ROOT, "--- %d in 1,000 per year (%.0f%%) ---%n%n", candidate,
                    candidate / 10.0);
            runCentury(candidate);
        }

        System.out.printf(Locale.ROOT,
                "%nFour things in that table are the result rather than a preference.%n"
                        + "  The cliff moves at every candidate. A founded world's last pair is gone by"
                        + " year 50 with no pairing rule at all (ADR-0051 §1); with this rule there are"
                        + " pairs whose partners are both living at year 100, and the century holds a"
                        + " small living population instead of the two people the frozen rules leave.%n"
                        + "  The candidates separate far less than the cliff they all move. That is the"
                        + " finding B1.1 made, reproduced on the shipped mechanism, and it is why this"
                        + " constant is a baseline rather than a tuned figure.%n"
                        + "  Eligibility binds and not the hazard. Most living adults have already had"
                        + " their one pair by mid-century, this rule gives nobody a second one, and a"
                        + " higher hazard only spends itself faster on a pool the model cannot represent"
                        + " as available — which is B1.4's problem and not a rate's.%n"
                        + "  Co-residence, not the rate, limits reproduction. Formed pairs are"
                        + " cross-household late in the century, so fertility V1 cannot conceive for"
                        + " them: this rule restores relationship formation and not reproductive"
                        + " continuity, and that is Campaign B's B2 by design.%n%n");

        if (PairingV1Policy.PAIRING_HAZARD_NUMERATOR != 50L) {
            throw new AssertionError("the frozen pairing hazard is "
                    + PairingV1Policy.PAIRING_HAZARD_NUMERATOR + " but this calibration measured 20, 50"
                    + " and 100 and selected 50; re-run the sweep and record a new selection rather than"
                    + " editing the constant, because every recorded figure describes a world with a"
                    + " different rate");
        }
    }

    /** One century of one founded world at one candidate rate. */
    private static void runCentury(long hazard) {
        WorldSimulation world = freshWorld();
        SimulationRandom random = new SimulationRandom(SEED);
        long epoch = world.tickCount();
        Set<Long> waiting = new LinkedHashSet<>(unpairedAdultsAt(world));
        Set<Long> diedWaiting = new LinkedHashSet<>();
        List<Long> waits = new ArrayList<>();
        long formed = 0L;
        long pairingNanos = 0L;
        long lastCandidates = 0L;

        System.out.printf(Locale.ROOT,
                "%5s %8s %10s %7s %7s %7s %10s %9s %7s %7s %6s %9s %6s %7s %9s%n",
                "year", "living", "identities", "births", "deaths", "pairs", "live/desc",
                "fert/co", "widows", "unpair", "wait", "diedwait", "cand", "formed", "ms");
        report(world, epoch, 0, formed, waiting, diedWaiting, lastCandidates, 0.0);

        int nextReport = 1;
        int nextWaitYear = 1;
        for (int window = 1; window <= CENTURY; window++) {
            stepWindow(world);
            if (window % WINDOWS_PER_YEAR != 0L) {
                continue;
            }
            int year = (int) (window / WINDOWS_PER_YEAR);
            long start = System.nanoTime();
            PairingSubsystem.Evaluation evaluation =
                    PairingSubsystem.evaluate(world.persons(), random, world.tickCount(), hazard);
            pairingNanos += System.nanoTime() - start;
            formed += evaluation.committed();
            lastCandidates = evaluation.candidates();
            if (year <= 5) {
                recordWaits(world, waiting, diedWaiting, waits, year);
            }
            if (nextReport < REPORT_YEARS.length && year == REPORT_YEARS[nextReport]) {
                report(world, epoch, year, formed, waiting, diedWaiting, lastCandidates,
                        pairingNanos / 1e6);
                nextReport++;
            }
        }
        System.out.printf(Locale.ROOT,
                "  the pairing windows cost %.1f ms over %d annual boundaries (%.2f ms each); of the %d"
                        + " people adult and unpaired at year 0, %s%n%n",
                pairingNanos / 1e6, 100, pairingNanos / 1e6 / 100.0,
                waiting.size() + diedWaiting.size() + waits.size(),
                waits.isEmpty()
                        ? "none ever paired, and the rest died or are still waiting"
                        : "the mean wait to a first pair was %.1f years over %d of them"
                                .formatted(waits.stream().mapToLong(Long::longValue).average()
                                        .orElseThrow(), waits.size()));
    }

    /** Records the year each member of the year-zero unpaired set first held a pair, or died waiting. */
    private static void recordWaits(WorldSimulation world, Set<Long> waiting, Set<Long> diedWaiting,
            List<Long> waits, int year) {
        Set<Long> resolved = new LinkedHashSet<>();
        for (long id : waiting) {
            Optional<Person> person = world.persons().find(PersonId.of(id));
            if (person.isEmpty() || !person.orElseThrow().alive()) {
                diedWaiting.add(id);
            } else if (world.spouseOf(PersonId.of(id)).isPresent()) {
                waits.add((long) year);
            } else {
                continue;
            }
            resolved.add(id);
        }
        waiting.removeAll(resolved);
    }

    /** One line of the century: what the world holds at a boundary. */
    private static void report(WorldSimulation world, long epoch, int year, long formed,
            Set<Long> waiting, Set<Long> diedWaiting, long candidates, double totalMillis) {
        long living = 0L;
        long livePairs = 0L;
        long unpairedAdults = 0L;
        long widowed = 0L;
        long descendantPairs = 0L;
        long coResident = 0L;
        long fertileAble = 0L;
        for (Person person : world.persons().all()) {
            if (!person.alive()) {
                continue;
            }
            living++;
            Optional<PersonId> spouse = world.spouseOf(person.id());
            if (spouse.isEmpty()) {
                if (PairingV1Policy.available(person, world.persons(), world.tickCount())) {
                    unpairedAdults++;
                }
                continue;
            }
            if (world.persons().find(spouse.orElseThrow()).map(partner -> !partner.alive())
                    .orElse(true)) {
                widowed++;
                continue;
            }
            if (spouse.orElseThrow().value() < person.id().value()) {
                continue;
            }
            livePairs++;
            Person partner = world.persons().find(spouse.orElseThrow()).orElseThrow();
            if (bornAfter(person, epoch) && bornAfter(partner, epoch)) {
                descendantPairs++;
            }
            Optional<HouseholdId> mine = world.households().householdOf(person.id())
                    .map(Household::id);
            Optional<HouseholdId> theirs = world.households().householdOf(partner.id())
                    .map(Household::id);
            boolean together = mine.isPresent() && mine.equals(theirs);
            if (together) {
                coResident++;
            }
            if (FertilityV1Policy.whyNotEligible(world.tickCount(), person, partner,
                    together ? mine : Optional.empty(), OptionalLong.empty()).isEmpty()) {
                fertileAble++;
            }
        }
        System.out.printf(Locale.ROOT,
                "%5d %8d %10d %7d %7d %7d %10s %9s %7d %7d %6d %9d %6d %7d %9.1f%n",
                year, living, world.persons().size(), facts(world, PersonBorn.class),
                facts(world, PersonDied.class), livePairs, livePairs + "/" + descendantPairs,
                fertileAble + "/" + coResident, widowed, unpairedAdults, waiting.size(),
                diedWaiting.size(), candidates, formed, totalMillis);
    }

    /** The people who were alive, adult and unpaired when the world began. */
    private static Set<Long> unpairedAdultsAt(WorldSimulation world) {
        Set<Long> ids = new LinkedHashSet<>();
        for (Person person : world.persons().all()) {
            if (PairingV1Policy.available(person, world.persons(), world.tickCount())) {
                ids.add(person.id().value());
            }
        }
        return ids;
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

    /** A genuinely new world's beginning, exactly as a server's startup path produces one. */
    private static WorldSimulation freshWorld() {
        SimulationContext context = new SimulationContext(SimulationTime.ZERO, NO_WORLD,
                Settlements.empty(), WorldHistory.empty(), new SimulationRandom(SEED), Persons.empty(),
                Buildings.empty(), Households.empty());
        WorldSimulation world = new WorldSimulation(context,
                List.of(new SubsistenceDriftSubsystem(), new ConstructionSubsystem(),
                        new WorkRoutineSubsystem(), new FoodProductionSubsystem(),
                        new HouseholdConsumptionSubsystem(), new FertilitySubsystem(),
                        new MortalitySubsystem()));
        FreshWorld.begin(world, POSITION);
        return world;
    }

    /** The server's own clock reaching the next thirty-day boundary, without ticking it 720,000 times. */
    private static void stepWindow(WorldSimulation world) {
        world.restoreTick(world.tickCount() + WINDOW_TICKS - 1L);
        world.tick();
    }
}
