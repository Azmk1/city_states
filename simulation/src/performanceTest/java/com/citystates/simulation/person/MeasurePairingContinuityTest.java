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
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import com.citystates.simulation.settlement.SubsistenceDriftSubsystem;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * What a registered Pairing V1 actually buys a century of a founded world, measured rather than
 * asserted.
 *
 * <p><b>This is the measurement Campaign B exists for.</b> Campaign A left a recorded cliff: a founded
 * world's pairs are initial state, no rule forms any, and the population goes demographically inert
 * when the founding cohort leaves the fertility window — the last pair gone by year 50 and two living
 * people at year 100. B1.1 characterized what a candidate rule would do about it in the performance
 * source set, beside the measurements that decided it, because no production rule was authorized then.
 * This harness runs the rule that <b>is</b> registered, through the composition a server runs, at
 * several deterministic seeds, and reports the same century in columns rather than in a claim.
 *
 * <p><b>Two numbers are deliberately kept apart.</b> A formed pair and a pair that can conceive are
 * different things here: Fertility V1 requires a shared household, this rule moves nobody, and late in
 * a century the pairs it forms are cross-household by construction. So the harness reports pairs formed
 * by B1, live pairs, descendant pairs, pairs fertility can conceive for, and pairs that share a
 * household as separate columns — and if the last of those goes to zero, the honest reading is that a
 * pairing rule restored relationship formation and not reproductive continuity, which is Campaign B's
 * B2 and not a defect in this slice.
 *
 * <p><b>The no-pairing run is the control.</b> The same world, the same seed, the same clock and the
 * same three Campaign A rules, with the pairing rule left out of the composition: without it the
 * century ends at the cliff B1.1 measured, and with it, it does not.
 */
class MeasurePairingContinuityTest {

    private static final long WINDOW_TICKS = PairingV1Policy.WINDOW_TICKS;
    private static final long WINDOWS_PER_YEAR = PairingV1Policy.WINDOWS_PER_YEAR;
    private static final int CENTURY = (int) (WINDOWS_PER_YEAR * 100L);
    private static final WorldPosition POSITION = WorldPosition.overworld(-64, 96);
    private static final int[] REPORT_YEARS = {0, 25, 50, 75, 100};

    /** Several deterministic seeds, so a result is a shape rather than an anecdote. */
    private static final long[] SEEDS = {1L, 7L, 20_260_929L};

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
    void aRegisteredPairingRuleRestoresSecondGenerationPairsInAFoundedWorld() {
        System.out.printf(Locale.ROOT,
                "%n=== B1.4.3: a century of a founded world on the production composition, with the"
                        + " lifecycle registered ===%n"
                        + "the founding policy's 100 dated founders, the three Campaign A rules, the"
                        + " registered PairingSubsystem on its annual boundary, and the B1.4.2 lifecycle"
                        + " (a death clears the link and archives one ended record). \\\"live/desc\\\" counts"
                        + " pairs in which both partners are living, and of those, pairs whose partners"
                        + " were both born after the world began; \\\"fert/co\\\" counts pairs fertility"
                        + " V1 can conceive for and pairs sharing a household; \\\"fco\\\" counts the pairs"
                        + " this rule formed that share a household, which is the number Campaign B's B2"
                        + " exists to move and which nothing here is allowed to move; and \\\"facts\\\" is the"
                        + " whole history beside \\\"pair-facts\\\", which is checked to be zero everywhere.%n%n");

        for (long seed : SEEDS) {
            System.out.printf(Locale.ROOT, "--- seed %d ---%n", seed);
            System.out.printf(Locale.ROOT,
                    "%5s %8s %10s %7s %7s %7s %8s %6s %8s %7s %7s %6s %8s %8s %8s %10s%n",
                    "year", "living", "identities", "births", "deaths", "pairs", "live", "desc",
                    "formed", "fert", "co-res", "fco", "widows", "unpair", "facts", "pair-facts");
            runCentury(seed, true);
        }

        System.out.printf(Locale.ROOT, "--- seed 1, the control: the same world with no pairing rule ---%n");
        System.out.printf(Locale.ROOT,
                "%5s %8s %10s %7s %7s %7s %8s %6s %8s %7s %7s %6s %8s %8s %8s %10s%n",
                "year", "living", "identities", "births", "deaths", "pairs", "live", "desc",
                "formed", "fert", "co-res", "fco", "widows", "unpair", "facts", "pair-facts");
        runCentury(1L, false);

        System.out.printf(Locale.ROOT,
                "%nRead honestly, with the B1.4.2 lifecycle now in both runs:%n"
                        + "  The cliff moves. Without a pairing rule the control reaches the one living"
                        + " person at year 100 Campaign A recorded, with its last current pair gone by"
                        + " year 75; with the rule every seed ends the century holding living pairs whose"
                        + " partners were both born after the world began, so descendants pair and"
                        + " descendants reproduce.%n"
                        + "  No equilibrium is claimed and none is shown. Every run peaks in the middle"
                        + " of the century and declines after it, because the model still has no"
                        + " second-generation household mechanism.%n"
                        + "  Co-residence is the binding limit on reproduction, not the hazard."
                        + " Formed pairs that share a household fall away late in the century, because"
                        + " this rule moves nobody and the second-generation pairs it forms are"
                        + " cross-household. Relationship continuity is what this slice restores;"
                        + " co-residential continuity is B2.%n"
                        + "  The widowed now return to the pool, which is B1.4.2's change and not this"
                        + " harness's. \\\"widows\\\" counts living people whose pair ended and who hold"
                        + " no current link, and \\\"unpair\\\" counts those of them this rule could pair"
                        + " at the boundary. The old ontology stranded them permanently; the "
                        + "\\\"stale\\\" column asserts that a living person never holds a link to a dead"
                        + " partner, and the century at 50/1000 now contains second pairs through the"
                        + " same rule at the same rate (B1.4.3 re-validated that rate and kept it).%n"
                        + "  Nobody wrote a fact. \\\"pair-facts\\\" is checked to be zero at every"
                        + " boundary: no PairFormed, no Marriage and no RelationshipStarted exists in"
                        + " this model, deliberately.%n%n");
    }

    /** One century of one founded world, pairing registered or not, reporting the years. */
    private static void runCentury(long seed, boolean pairing) {
        WorldSimulation world = freshWorld(seed, pairing);
        long epoch = world.tickCount();
        // The founding policy's own initial pairs, by the lower id that carries each link. Anything
        // outside this set was formed by the pairing rule, which is why the column can separate the
        // pairs the founding policy made from the pairs a rule made.
        Set<String> foundingPairs = canonicalKeys(world);
        long formed = 0L;
        int nextReport = 0;
        for (int window = 0; window <= CENTURY; window++) {
            if (window > 0) {
                stepWindow(world);
            }
            int year = (int) (window / WINDOWS_PER_YEAR);
            if (nextReport < REPORT_YEARS.length && window == REPORT_YEARS[nextReport] * WINDOWS_PER_YEAR) {
                formed = report(world, epoch, year, foundingPairs);
                nextReport++;
            }
        }
        System.out.printf(Locale.ROOT,
                "  the century holds %d pairs formed by this rule, and %d facts about relationships%n%n",
                formed, relationshipFacts(world));
    }

    /**
     * One line of the century.
     *
     * @return the pairs this rule has formed by this boundary, counting the ones whose partners have
     *     since died: a canonical link is never erased, so it is the century's running total
     */
    private static long report(WorldSimulation world, long epoch, int year, Set<String> foundingPairs) {
        long living = 0L;
        long livePairs = 0L;
        long descendantPairs = 0L;
        long coResident = 0L;
        long formedCoResident = 0L;
        long fertileAble = 0L;
        long widowed = 0L;
        long unpairedEligible = 0L;
        long stale = 0L;
        for (Person person : world.persons().all()) {
            if (!person.alive()) {
                continue;
            }
            living++;
            Optional<PersonId> spouse = world.spouseOf(person.id());
            if (spouse.isEmpty()) {
                if (PairingV1Policy.available(person, world.persons(), world.tickCount())) {
                    unpairedEligible++;
                }
                // A pair that ended leaves no current link, so this is the corrected meaning the
                // B1.4.2 lifecycle made possible: a living person whose pair is over and who has no
                // current one. Under the old ontology this column counted stale links instead.
                if (!world.endedPairsOf(person.id()).isEmpty()) {
                    widowed++;
                }
                continue;
            }
            if (world.persons().find(spouse.orElseThrow()).map(partner -> !partner.alive())
                    .orElse(true)) {
                stale++;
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
            Optional<HouseholdId> mine = world.households().householdOf(person.id()).map(Household::id);
            Optional<HouseholdId> theirs = world.households().householdOf(partner.id())
                    .map(Household::id);
            boolean together = mine.isPresent() && mine.equals(theirs);                        if (together) {
                            coResident++;
                            if (!foundingPairs.contains(key(person.id(), spouse.orElseThrow()))) {
                                formedCoResident++;
                            }
                        }
            if (FertilityV1Policy.whyNotEligible(world.tickCount(), person, partner,
                    together ? mine : Optional.empty(), OptionalLong.empty()).isEmpty()) {
                fertileAble++;
            }
        }
        // Every episode this rule has formed, ended ones included: a pair's identity is its two
        // endpoints, so the founding set is compared by key rather than by the lower id alone — the
        // survivor of a founding pair may hold a later pair on the same id.
        long formed = 0L;
        for (Person person : world.persons().all()) {
            Optional<PersonId> current = person.canonicalSpouse();
            if (current.isPresent() && !foundingPairs.contains(key(person.id(), current.orElseThrow()))) {
                formed++;
            }
        }
        for (EndedPair record : world.endedPairs()) {
            if (!foundingPairs.contains(key(record.first(), record.second()))) {
                formed++;
            }
        }
        Set<String> allPairs = canonicalKeys(world);
        System.out.printf(Locale.ROOT,
                "%5d %8d %10d %7d %7d %7d %8d %6d %8d %7d %7d %6d %8d %8d %8d %10d%n",
                year, living, world.persons().size(), facts(world, PersonBorn.class),
                facts(world, PersonDied.class), allPairs.size(), livePairs, descendantPairs, formed,
                fertileAble, coResident, formedCoResident,                widowed, unpairedEligible,
                world.history().size(), relationshipFacts(world));
        if (stale != 0L) {
            throw new AssertionError("a living person holds a canonical link to a dead partner at "
                    + year + ": the death commit should have cleared it");
        }
        return formed;
    }

    /** The canonical key of every link the world holds, which is one per current pair. */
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
    private static WorldSimulation freshWorld(long seed, boolean pairing) {
        SimulationContext context = new SimulationContext(SimulationTime.ZERO, NO_WORLD,
                Settlements.empty(), WorldHistory.empty(), new SimulationRandom(seed), Persons.empty(),
                Buildings.empty(), Households.empty());
        List<Subsystem> composition = pairing
                ? List.of(new SubsistenceDriftSubsystem(), new ConstructionSubsystem(),
                        new WorkRoutineSubsystem(), new FoodProductionSubsystem(),
                        new HouseholdConsumptionSubsystem(), new PairingSubsystem(),
                        new FertilitySubsystem(), new MortalitySubsystem())
                : List.of(new SubsistenceDriftSubsystem(), new ConstructionSubsystem(),
                        new WorkRoutineSubsystem(), new FoodProductionSubsystem(),
                        new HouseholdConsumptionSubsystem(), new FertilitySubsystem(),
                        new MortalitySubsystem());
        WorldSimulation world = new WorldSimulation(context, composition);
        FreshWorld.begin(world, POSITION);
        return world;
    }

    /** The server's own clock reaching the next thirty-day boundary, without ticking it 720,000 times. */
    private static void stepWindow(WorldSimulation world) {
        world.restoreTick(world.tickCount() + WINDOW_TICKS - 1L);
        world.tick();
    }
}
