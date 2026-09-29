package com.citystates.simulation.person;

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
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.demography.FertilitySubsystem;
import com.citystates.simulation.demography.FertilityV1Policy;
import com.citystates.simulation.demography.MortalitySubsystem;
import com.citystates.simulation.history.HistoricalFact;
import com.citystates.simulation.history.PersonBorn;
import com.citystates.simulation.history.PersonDied;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.Persons;
import com.citystates.simulation.person.WorkRoutineSubsystem;
import com.citystates.simulation.settlement.FoodProductionSubsystem;
import com.citystates.simulation.settlement.HouseholdConsumptionSubsystem;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import com.citystates.simulation.settlement.SubsistenceDriftSubsystem;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

/**
 * Whether a candidate pairing rule actually buys a second generation, measured from the world Campaign
 * A's founding policy begins rather than from a fixture: one hundred dated founders, the production
 * fertility and mortality rules, and a century of logical time.
 *
 * <p><b>This is the measurement Campaign B exists for.</b> Campaign A left a recorded cliff: a founded
 * world's pairs are initial state, the rules form none, and the population goes demographically inert
 * at about year forty-five when the founding cohort leaves the fertility window. A pairing rule that
 * does not move that cliff has not done the thing the campaign needs, and a rule that appears to move
 * it while producing no co-resident pair has not either — which is why this harness reports the two
 * numbers separately: <b>pairs formed</b> and <b>pairs that can conceive</b>.
 *
 * <p><b>Why those two numbers come apart.</b> Fertility V1 requires a pair to share a household, and a
 * formed pair in this rule does not move anybody: the model can represent a pair across households, and
 * [ADR-0015](../../../../../../../../docs/adr/0015-kinship.md) says in as many words that a spouse need
 * not live in the household. So a century of settlement-local pairing can raise the pair count, raise
 * the number of people who have a partner, and still produce no second-generation child — and if that
 * is what the numbers show, then B1 restores relationship formation and Campaign B's continuity arrives
 * with the household slice, not with this one. That is a finding about the campaign's shape, and the
 * harness is built to be able to produce it.
 *
 * <p><b>The pairing pass is research and runs beside the production rules, not inside them.</b> It is a
 * separate pass at each window boundary, after the subsystems have run, calling the canonical spouse
 * operation on the pairs the rule forms. It is not a subsystem, it is not registered, and it does not
 * exist in any server: the point is to characterize what such a rule would do to a demographic curve
 * before anything is authorized to do it for real.
 */
class MeasurePairingContinuityTest {

    private static final long WINDOW_TICKS = FertilityV1Policy.EVALUATION_WINDOW_TICKS;

    private static final long SEED = SimulationData.DEFAULT_SEED;

    private static final WorldPosition POSITION = WorldPosition.overworld(-64, 96);

    /** A century of logical time, in the windows the demographic rules run on. */
    private static final int WINDOWS_PER_YEAR = (int) (HumanTime.DAYS_PER_YEAR / 30L);

    private static final int CENTURY_WINDOWS = WINDOWS_PER_YEAR * 100;

    private static final int[] REPORT_YEARS = {0, 25, 50, 75, 100};

    /** Candidate per-window hazards, per thousand: the rate parameter the R&D has to characterize. */
    private static final long[] HAZARDS = {20L, 50L, 100L};

    /**
     * The cadences a pairing rule could run at, in demographic windows: every window, and once a year.
     *
     * <p>A pairing rule is not obliged to share the demographic cadence, and this is the comparison that
     * decides whether borrowing it is worth anything. The yearly setting is twelve windows, which is one
     * A1 year at the rule's own thirty-day cadence.
     */
    private static final int[] CADENCES = {1, WINDOWS_PER_YEAR};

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
    void pairingChangesWhoHasAPartnerAndIsCharacterizedRatherThanAssumed() {
        System.out.printf(Locale.ROOT,
                "%n=== B1.1: a century of a founded world, with and without the candidate pairing rule ===%n"
                        + "one seed, the production fertility and mortality rules, one settlement, 100 dated"
                        + " founders. \"Pairs\" counts pairs in which both people are living, so it excludes"
                        + " the widowed; \"co-resident"
                        + "\" counts the pairs a shared household makes visible to Fertility V1, which is the"
                        + " only kind that can conceive; \"universal\" counts pairs passing every condition"
                        + " except the spacing interval, which this harness does not index.%n%n");

        for (long hazard : HAZARDS) {
            System.out.printf(Locale.ROOT, "--- pairing hazard %d in 1,000 per 30-day window ---%n", hazard);
            runCentury(hazard, 1);
        }
        for (int cadence : CADENCES) {
            if (cadence == 1) {
                continue;
            }
            System.out.printf(Locale.ROOT,
                    "--- hazard 50 in 1,000, evaluated every %dth window (one logical year) ---%n", cadence);
            runCentury(50L, cadence);
        }
        System.out.printf(Locale.ROOT, "--- no pairing at all, for the cliff this campaign has to move ---%n");
        runCentury(0L, 1);
        System.out.printf(Locale.ROOT,
                "%nFour things in that table are the research result rather than a preference.%n"
                        + "  The frozen rules alone lose their last pair by year 50 and are down to two living"
                        + " people at year 100: 77 births against 175 deaths across the century, which is the"
                        + " cliff Campaign A measured and this campaign exists to move.%n"
                        + "  A candidate rule roughly doubles the century's births -- 77 to 182 at a hazard of"
                        + " 50 in 1,000 -- and 82 of its 112 pairs joined two people born after the world"
                        + " began, so descendants do form pairs and do reproduce. The population still declines"
                        + " after year 50, and no run here reaches an equilibrium.%n"
                        + "  Co-residence, not the hazard, is what limits reproduction. Formed pairs that share"
                        + " a household peak at 25 in year 25 and are down to none by year 100 in every hazard,"
                        + " because the rule moves nobody: the second-generation pairs it forms are"
                        + " cross-household, and Fertility V1 cannot conceive for a pair that does not share a"
                        + " household. A pairing rule restores relationship formation; what restores continuity"
                        + " is a pair that lives together.%n"
                        + "  The three hazards separate far less than the cliff does -- 153, 182 and 199 births"
                        + " across a century -- so the rate parameter is not the binding constraint and no"
                        + " figure here should be presented as a tuned one. Eligibility is: at year 100, 16 of"
                        + " 39 living people carry a pair whose partner has died, this rule gives nobody a"
                        + " second one, and what remains for a later window to choose from is mostly people the"
                        + " model cannot represent as available at all.%n%n");
    }

    /**
     * One century of one world.
     *
     * @param hazard the per-window formation hazard in {@link PairingResearch#PAIRING_DENOMINATOR}ths,
     *     or zero for the world the frozen rules produce on their own
     * @param cadenceWindows how many demographic windows pass between two pairing evaluations
     */
    private static void runCentury(long hazard, int cadenceWindows) {
        WorldSimulation world = freshWorld();
        SimulationRandom random = new SimulationRandom(SEED);
        SettlementId settlementId = world.settlements().all().get(0).id();
        long epoch = world.tickCount();

        System.out.printf(Locale.ROOT,
                "%5s %7s %7s %7s %7s %8s %12s %10s %9s %10s %9s %9s %10s%n", "year", "living",
                "births", "deaths", "pairs", "formed", "co-resident", "universal", "no pair",
                "widowed", "settlem.", "househd.", "pass ms");

        long formed = 0L;
        long pairPassNanos = 0L;
        int nextReport = 1;

        report(world, settlementId, 0, 0L, 0, epoch, 0.0);
        for (int window = 1; window <= CENTURY_WINDOWS; window++) {
            step(world);
            if (hazard > 0L && window % cadenceWindows == 0) {
                long start = System.nanoTime();
                formed += pairOnce(world, random, hazard, window);
                pairPassNanos += System.nanoTime() - start;
            }
            if (nextReport < REPORT_YEARS.length && window == REPORT_YEARS[nextReport] * WINDOWS_PER_YEAR) {
                report(world, settlementId, REPORT_YEARS[nextReport], formed,
                        window, epoch, pairPassNanos / 1e6);
                nextReport++;
            }
        }
        System.out.printf(Locale.ROOT,
                "  the pairing pass cost %.1f ms over %d windows (%.3f ms per window, %.3f ms per living"
                        + " person per window)%n%n",
                pairPassNanos / 1e6, CENTURY_WINDOWS, pairPassNanos / 1e6 / CENTURY_WINDOWS,
                pairPassNanos / 1e6 / CENTURY_WINDOWS / Math.max(1, world.persons().size()));
    }

    /**
     * One window of the candidate rule: find the pools, find the candidates, draw for each in order,
     * and commit the pairs that pass through the canonical operation.
     *
     * @return how many pairs formed in this window
     */
    private static long pairOnce(WorldSimulation world, SimulationRandom random, long hazard,
            int window) {
        long boundary = world.tickCount();
        long established = 0L;
        Map<SettlementId, List<Person>> bySettlement = PairingResearch.livingBySettlement(world.persons());
        for (List<Person> pool : bySettlement.values()) {
            for (PairingResearch.Candidate candidate : PairingResearch.candidates(pool, world.persons(),
                    boundary)) {
                if (PairingResearch.forms(random, candidate, boundary, hazard)) {
                    world.establishSpouse(candidate.first(), candidate.second());
                    established++;
                }
            }
        }
        return established;
    }

    /** One line of the century: what the world holds at a boundary. */
    private static void report(WorldSimulation world, SettlementId settlementId, int year, long formed,
            int windows, long epoch, double passMillis) {
        Persons persons = world.persons();
        long living = 0L;
        long coResident = 0L;
        long universal = 0L;
        long pairs = 0L;
        long noPair = 0L;
        long widowed = 0L;
        Households households = world.households();
        for (Person person : persons.all()) {
            if (!person.alive()) {
                continue;
            }
            living++;
            Optional<PersonId> spouse = PairingResearch.spouseOf(persons, person.id());
            if (spouse.isEmpty()) {
                noPair++;
                continue;
            }
            if (persons.find(spouse.orElseThrow()).map(partner -> !partner.alive()).orElse(true)) {
                // The link outlives the partner, so a survivor is neither unpaired nor paired. Counting
                // them as a pair was the first version's mistake and it made three columns disagree with
                // the population; the three states are disjoint here so that they add up.
                widowed++;
                continue;
            }
            if (spouse.orElseThrow().value() < person.id().value()) {
                continue;
            }
            pairs++;
            Person partner = persons.find(spouse.orElseThrow()).orElseThrow();
            Optional<Household> mine = PairingResearch.householdOf(households, person.id());
            Optional<Household> theirs = PairingResearch.householdOf(households, partner.id());
            boolean together = mine.isPresent() && theirs.isPresent()
                    && mine.orElseThrow().id().equals(theirs.orElseThrow().id());
            if (together) {
                coResident++;
            }
            if (FertilityV1Policy.whyNotEligible(world.tickCount(), person, partner,
                    together ? mine.map(Household::id) : Optional.empty(), OptionalLong.empty())
                    .isEmpty()) {
                universal++;
            }
        }
        // The two causal boundaries, counted the same way: what a rule would consider in the whole
        // settlement, and what one confined to a household would have to choose from.
        long settlementCandidates = 0L;
        for (List<Person> pool : PairingResearch.livingBySettlement(persons).values()) {
            settlementCandidates += PairingResearch.candidates(pool, persons, world.tickCount()).size();
        }
        long householdCandidates = 0L;
        for (Household household : households.all()) {
            List<Person> members = new java.util.ArrayList<>(household.members().size());
            for (PersonId member : household.members()) {
                persons.find(member).filter(Person::alive).ifPresent(members::add);
            }
            householdCandidates += PairingResearch.candidates(members, persons, world.tickCount()).size();
        }
        System.out.printf(Locale.ROOT,
                "%5d %7d %7d %7d %7d %8d %12d %10d %9d %10d %9d %9d %10.1f%n", year, living,
                facts(world, PersonBorn.class), facts(world, PersonDied.class), pairs, formed,
                coResident, universal, noPair, widowed, settlementCandidates, householdCandidates,
                passMillis);
        if (year > 0 && living == 0L) {
            System.out.printf(Locale.ROOT, "  the settlement is empty at year %d%n", year);
        }
        if (year == 100 && windows == CENTURY_WINDOWS) {
            long secondGeneration = 0L;
            for (Person person : persons.all()) {
                Optional<PersonId> spouse = PairingResearch.spouseOf(persons, person.id());
                if (spouse.isEmpty() || spouse.orElseThrow().value() < person.id().value()) {
                    continue;
                }
                Person partner = persons.find(spouse.orElseThrow()).orElseThrow();
                if (bornAfter(person, epoch) && bornAfter(partner, epoch)) {
                    secondGeneration++;
                }
            }
            System.out.printf(Locale.ROOT,
                    "  pairs formed in a century: %d, of which %d joined two people born after the world"
                            + " began; at year 100 the settlement holds %d living people of whom %d carry no"
                            + " pair at all and %d carry a pair whose partner has died%n",
                    formed, secondGeneration, living, noPair, widowed);
        }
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
        WorldSimulation world = new WorldSimulation(context, productionSubsystems());
        FreshWorld.begin(world, POSITION);
        return world;
    }

    private static List<Subsystem> productionSubsystems() {
        return List.of(new SubsistenceDriftSubsystem(), new ConstructionSubsystem(),
                new WorkRoutineSubsystem(), new FoodProductionSubsystem(),
                new HouseholdConsumptionSubsystem(), new FertilitySubsystem(),
                new MortalitySubsystem());
    }

    /** The server's own clock reaching the next thirty-day boundary, without ticking it 720,000 times. */
    private static void step(WorldSimulation world) {
        world.restoreTick(world.tickCount() + WINDOW_TICKS - 1L);
        world.tick();
    }
}
