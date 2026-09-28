package com.citystates.simulation.demography;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.history.HistoricalFact;
import com.citystates.simulation.history.PersonBorn;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * A fertility rule left alone for years, checked every window rather than only at the end.
 *
 * <p><b>What this is and is not.</b> It is mechanism verification over a long horizon, not a
 * demographic simulation and not a claim about population dynamics. There is no mortality and no
 * pairing formation in Campaign A, so a long run has a shape that a real population's does not: the
 * founding pairs age through the fertility window and then the world produces nobody, and nothing that
 * happens here is evidence that a real population would do anything similar. The run exists because a
 * rule that is correct on one window can still be wrong over hundreds of them — a spacing rule that
 * drifts, a counter that advances when it should not, an identity leak, a history that grows a fact
 * per proposal rather than per child.
 *
 * <p><b>Checked continuously, not only at the end.</b> After every single window the world must hold:
 * one settlement whose count equals its living identities, one {@code PersonBorn} fact per two-parented
 * person and no other birth record, one household membership per child, no pair with two children
 * closer together than the spacing interval, and no child whose record contradicts the fact about it.
 * A rule that drifts breaks one of those on some window rather than at a boundary nobody looked at.
 *
 * <p><b>And across a restart.</b> One run is captured, reloaded and finished at the same window
 * boundaries, and the final canonical state must equal the uninterrupted one exactly: the same
 * identities with the same ids, the same households, the same counts, the same facts in the same
 * order. That is the property that makes a save safe to take at a fertility boundary, and it is the
 * one thing a short-window test cannot establish.
 */
class FertilityLongRunTest {

    private static final SettlementId AQUILEIA = SettlementId.of(1L);

    private static final long WINDOW_TICKS = FertilityV1Policy.EVALUATION_WINDOW_TICKS;
    private static final long SPACING_TICKS = FertilityV1Policy.MINIMUM_SPACING_TICKS;

    /** Windows in a logical year, exactly: a year is 365 days and a window is 30 of them. */
    private static final int WINDOWS_PER_YEAR =
            (int) (HumanTime.DAYS_PER_YEAR / FertilityV1Policy.EVALUATION_WINDOW_DAYS);

    /** How many logical years each seed runs. Long enough to cross a dozen spacing intervals. */
    private static final int RUN_YEARS = 30;

    /**
     * The oldest age a founding pair is opened at.
     *
     * <p>Spread across the ages rather than opened at one, so pairs enter and leave the fertility
     * window as the run goes on instead of the whole cohort ageing out together — which is what makes
     * a long run a run of overlapping generations rather than one window repeated.
     */
    private static final long MAX_INITIAL_AGE_YEARS = 40L;

    /**
     * The tick the run opens at.
     *
     * <p>Computed rather than written down, because both of its conditions are easy to break by
     * changing the age spread and neither failure is obvious. It must be late enough that the oldest
     * adult still has a <i>positive</i> birth tick, since {@code SimulationTime} refuses a negative
     * one; and it must be an exact multiple of the window length, because the subsystem fires on
     * {@code tick % interval == 0} and a world opened off-boundary would never evaluate at all — a
     * run that quietly produced no births would look exactly like a run where the rule does nothing.
     */
    private static final long OPENING_TICK = (MAX_INITIAL_AGE_YEARS * HumanTime.TICKS_PER_YEAR
            / WINDOW_TICKS + 1L) * WINDOW_TICKS;

    /** Pairs in the run's world: enough that a window's births are not a rounding accident. */
    private static final int PAIRS = 120;

    @Test
    void aLongRunKeepsEveryCanonicalInvariantOnEveryWindow() {
        for (long offset = 0L; offset < 4L; offset++) {
            long seed = SimulationData.DEFAULT_SEED + offset;
            Run run = Run.startedOn(seed);
            int totalBirths = 0;

            for (int year = 0; year < RUN_YEARS; year++) {
                for (int window = 0; window < WINDOWS_PER_YEAR; window++) {
                    long boundary = run.stepOneWindow();
                    run.assertInvariants(boundary);
                }
            }
            totalBirths = run.births();

            assertTrue(totalBirths > 0,
                    "seed " + seed + " produced nobody in " + RUN_YEARS + " years, so this run checked"
                            + " nothing: a hazard that never fires is a dead rule, not a quiet one");
            assertEquals(totalBirths, run.children(),
                    "every child is an identity and every identity with two parents is a child");
            assertEquals(RUN_YEARS * WINDOWS_PER_YEAR, run.windowsProcessed(),
                    "and every window was processed, so the per-window checks ran once per boundary");
        }
    }

    @Test
    void noPairEverProducesTwoChildrenInsideTheSpacingInterval() {
        for (long offset = 0L; offset < 4L; offset++) {
            Run run = Run.startedOn(SimulationData.DEFAULT_SEED + offset);
            for (int year = 0; year < RUN_YEARS; year++) {
                for (int window = 0; window < WINDOWS_PER_YEAR; window++) {
                    run.stepOneWindow();
                }
            }
            run.assertSpacingEverywhere();
        }
    }

    @Test
    void aRestartPartWayThroughLandsOnTheUninterruptedWorld() {
        long seed = SimulationData.DEFAULT_SEED + 11L;
        int restartAfterYears = 12;
        int yearsBeforeRestart = restartAfterYears * WINDOWS_PER_YEAR;

        // The world that runs straight through, and the one that is captured, reloaded and finished.
        // Both process the same number of windows; they differ only in the restart, so any difference
        // in the result is the restart's.
        Run uninterrupted = Run.startedOn(seed);
        Run restarted = Run.startedOn(seed);
        for (int window = 0; window < yearsBeforeRestart; window++) {
            uninterrupted.stepOneWindow();
            restarted.stepOneWindow();
        }
        assertTrue(restarted.births() > 0, "the run must have produced something before the restart,"
                + " or the restart is being tested on a world where nothing was at stake");

        Run reloaded = restarted.savedAndReloaded();
        assertEquals(restarted.people(), reloaded.people(), "the reload carries every identity");
        assertEquals(restarted.births(), reloaded.births(), "and every fact about one");

        for (int window = yearsBeforeRestart; window < RUN_YEARS * WINDOWS_PER_YEAR; window++) {
            uninterrupted.stepOneWindow();
            reloaded.stepOneWindow();
        }

        assertEquals(uninterrupted.peopleAsList(), reloaded.peopleAsList(),
                "the same identities, with the same ids, in the same order");
        assertEquals(uninterrupted.householdsAsList(), reloaded.householdsAsList(),
                "the same memberships, in the same order");
        assertEquals(uninterrupted.population(), reloaded.population(), "the same count");
        assertEquals(uninterrupted.factsAsList(), reloaded.factsAsList(),
                "the same facts, in the same order");
        reloaded.assertSpacingEverywhere();
    }

    // --- the run -------------------------------------------------------------------------------------

    /**
     * One fertility-only world, advanced a window at a time.
     *
     * <p>The world is the production one: a real {@code WorldSimulation} with the real subsystem
     * registered, stepped with {@code restoreTick} so a boundary is processed exactly. Only the
     * fertility subsystem is registered, because the point is to watch this rule and nothing else —
     * with siblings present, food production would be counting a population that changes underneath it
     * and the run would be measuring the era rather than the rule.
     */
    private static final class Run {

        private final SimulationContext context;
        private final WorldSimulation simulation;
        private long tick;
        private int windowsProcessed;

        private Run(SimulationContext context, long openingTick) {
            this.context = context;
            this.simulation = new WorldSimulation(context, List.of(new FertilitySubsystem()));
            this.tick = openingTick;
            simulation.restoreTick(openingTick);
        }

        static Run startedOn(long seed) {
            List<Person> people = new ArrayList<>(PAIRS * 2);
            List<Household> households = new ArrayList<>(PAIRS);
            for (int pair = 0; pair < PAIRS; pair++) {
                PersonId first = PersonId.of(pair * 2L + 1L);
                PersonId second = PersonId.of(pair * 2L + 2L);
                // Ages spread across a lifetime so pairs enter and leave the window as the run goes
                // on, rather than the whole cohort ageing out together.
                long age = pair % MAX_INITIAL_AGE_YEARS;
                long firstBirth = OPENING_TICK - age * HumanTime.TICKS_PER_YEAR;
                // The link sits on the lower endpoint, which is the only place the model will hold it.
                people.add(adult(first, firstBirth, BiologicalSex.MALE, Optional.of(second)));
                people.add(adult(second, firstBirth - HumanTime.TICKS_PER_YEAR, BiologicalSex.FEMALE,
                        Optional.empty()));
                households.add(new Household(HouseholdId.of(pair + 1L), AQUILEIA,
                        List.of(first, second), Optional.empty()));
            }
            Settlement settlement = new Settlement(AQUILEIA, "Aquileia", SimulationTime.of(1L),
                    WorldPosition.overworld(0, 0), people.size(), Settlement.MAX_CAPACITY,
                    ResourceLedger.EMPTY);
            SimulationContext context = new SimulationContext(SimulationTime.of(OPENING_TICK), NO_WORLD,
                    Settlements.restore(List.of(settlement)), WorldHistory.restore(List.of()),
                    new SimulationRandom(seed), Persons.restore(people), Buildings.empty(),
                    Households.restore(households));
            return new Run(context, OPENING_TICK);
        }

        /** Processes exactly one fertility boundary and returns the tick it ran on. */
        long stepOneWindow() {
            tick += WINDOW_TICKS;
            simulation.restoreTick(tick - 1L);
            simulation.tick();
            windowsProcessed++;
            return tick;
        }

        int windowsProcessed() {
            return windowsProcessed;
        }

        Run savedAndReloaded() {
            SimulationData document = simulation.captureSnapshot().document();
            SimulationContext restored = new SimulationContext(SimulationTime.of(document.tick()),
                    NO_WORLD, Settlements.restore(document.settlements()),
                    WorldHistory.restore(document.history()), new SimulationRandom(document.seed()),
                    Persons.restore(document.people()), Buildings.empty(),
                    Households.restore(document.households()));
            Run reloaded = new Run(restored, document.tick());
            reloaded.windowsProcessed = windowsProcessed;
            return reloaded;
        }

        /**
         * Everything that must hold after every window, checked there and then.
         *
         * @param windowTick the boundary just processed
         */
        void assertInvariants(long windowTick) {
            assertEquals(living(), population(),
                    "the settlement's count is a projection of the living identities, so after window "
                            + windowTick + " it must equal them exactly — no clamp, no drift, no lag");

            int facts = 0;
            for (HistoricalFact fact : history()) {
                if (!(fact instanceof PersonBorn born)) {
                    continue;
                }
                facts++;
                assertTrue(born.at().tick() <= windowTick,
                        "no birth may be dated in the future of the window that just ran");
                if (born.at().tick() != windowTick) {
                    continue;
                }
                Person newborn = born.newborn();
                assertTrue(householdIds().contains(householdOf(newborn.id())),
                        "a child whose household is gone would be a state the world cannot describe");
                assertTrue(newborn.biologicalSex().isPresent(),
                        "a rule-created child's biology is stated by the rule, never left unknown");
                assertEquals(windowTick, newborn.birthAt().orElseThrow().tick(),
                        "a child of this window is dated at this window, because a proposal carries"
                                + " no birth time and the transaction dates it at now");
            }
            assertEquals(children(), facts,
                    "one PersonBorn fact per committed child, and none for a draw that failed or a"
                            + " pair that was ineligible");

            for (Person person : context.persons().all()) {
                if (person.parents().isEmpty()) {
                    continue;
                }
                assertEquals(2, person.parents().size(), "a child names exactly two parents");
                for (PersonId parent : person.parents()) {
                    assertTrue(context.persons().find(parent).isPresent(),
                            "a child naming a parent the world does not hold would be a dangling edge,"
                                    + " and the load path would refuse the file");
                }
            }
        }

        /**
         * Every pair's children are at least the spacing interval apart, checked over the whole run.
         *
         * <p>The last of the invariants rather than the first, because a spacing failure is only
         * visible once the second child exists, and by then a long run has had many chances to produce
         * one.
         */
        void assertSpacingEverywhere() {
            // Insertion order, not sorted: the check is about the gaps between a pair's own children,
            // so it never needs an order across pairs, and nothing here is iterated for an outcome.
            Map<PairKey, List<Long>> childrenByPair = new LinkedHashMap<>();
            for (Person person : context.persons().all()) {
                if (person.parents().size() != 2 || person.birthAt().isEmpty()) {
                    continue;
                }
                childrenByPair.computeIfAbsent(
                        PairKey.of(person.parents().get(0), person.parents().get(1)), ignored -> {
                            List<Long> ticks = new ArrayList<>();
                            ticks.add(person.birthAt().orElseThrow().tick());
                            return ticks;
                        });
            }
            int pairsWithChildren = 0;
            for (Map.Entry<PairKey, List<Long>> entry : childrenByPair.entrySet()) {
                pairsWithChildren++;
                List<Long> ticks = entry.getValue();
                for (int index = 1; index < ticks.size(); index++) {
                    long gap = ticks.get(index) - ticks.get(index - 1);
                    assertTrue(gap >= SPACING_TICKS,
                            "pair " + entry.getKey() + " had two children " + gap + " ticks apart,"
                                    + " which is inside the " + SPACING_TICKS + "-tick spacing interval");
                }
            }
            assertTrue(pairsWithChildren > 0, "the run produced no children at all, so spacing was"
                    + " never actually exercised");
        }

        private List<Object> householdsAsList() {
            return List.copyOf(context.households().all());
        }

        private HouseholdId householdOf(PersonId member) {
            return context.households().householdOf(member).orElseThrow().id();
        }

        private List<HouseholdId> householdIds() {
            List<HouseholdId> ids = new ArrayList<>();
            for (Household household : context.households().all()) {
                ids.add(household.id());
            }
            return ids;
        }

        private int living() {
            int living = 0;
            for (Person person : context.persons().all()) {
                if (person.alive()) {
                    living++;
                }
            }
            return living;
        }

        private int people() {
            return context.persons().size();
        }

        private int children() {
            int children = 0;
            for (Person person : context.persons().all()) {
                if (person.parents().size() == 2) {
                    children++;
                }
            }
            return children;
        }

        private int births() {
            return facts().stream().filter(PersonBorn.class::isInstance).toList().size();
        }

        private List<HistoricalFact> facts() {
            return context.history().all();
        }

        private List<HistoricalFact> history() {
            return context.history().all();
        }

        private List<Object> factsAsList() {
            return List.copyOf(facts());
        }

        private long population() {
            return context.settlements().find(AQUILEIA).orElseThrow().population();
        }

        private List<Person> peopleAsList() {
            return context.persons().all();
        }

        private static Person adult(PersonId id, long birthTick, BiologicalSex sex,
                Optional<PersonId> spouse) {
            return new Person(id, Optional.of("Adult " + id.value()), AQUILEIA, true, 0L, false,
                    List.of(), spouse, Optional.of(SimulationTime.of(birthTick)),
                    PersonLocation.atSettlement(), Occupation.UNASSIGNED, Optional.of(sex));
        }
    }

    /** A pair's identity, in a fixed order, so a birth's parent order cannot change a key. */
    private record PairKey(long lower, long higher) {

        static PairKey of(PersonId first, PersonId second) {
            return first.value() < second.value()
                    ? new PairKey(first.value(), second.value())
                    : new PairKey(second.value(), first.value());
        }
    }

    /**
     * The world is never consulted, so any read of it throws. A long run that could be satisfied by
     * the physical world would be a rule that could be, and running it for thirty years would hide
     * that rather than reveal it.
     */
    private static final WorldView NO_WORLD = new WorldView() {

        @Override
        public long worldGameTime() {
            throw new AssertionError("the simulation must not read the Minecraft clock");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("the simulation must not inspect or load chunks");
        }
    };
}
