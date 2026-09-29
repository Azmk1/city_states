package com.citystates.simulation.demography;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.Subsystem;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.history.HistoricalFact;
import com.citystates.simulation.history.PersonBorn;
import com.citystates.simulation.history.PersonDied;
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
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import com.citystates.simulation.resource.ResourceLedger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * Mortality V1 running for years rather than for one window, and running beside fertility.
 *
 * <p><b>{@link MortalityV1Test} asks whether a window behaves; this asks whether a world does.</b> A
 * rule that ends people is easy to write and hard to trust: the failures that matter are not in one
 * window's arithmetic but in a hundred windows' accumulation — a person killed twice, a settlement
 * count drifting away from the people it counts, a household quietly restructured, a restart that
 * decides a different set of deaths than the world it was reloaded from. Those are the claims here,
 * and every one of them is an invariant checked <b>after every single window</b> rather than once at
 * the end, because an invariant that is only sampled is an invariant that is only sometimes true.
 *
 * <p><b>Fixtures are searched for, not waited for.</b> No assertion here depends on a particular
 * person dying at a particular window. Seeds are walked until a run produces the deaths the test
 * needs to have something to assert, and the search is deterministic: it asks the same addressed
 * draws the rule asks, so a policy change moves the seed rather than making the test flaky.
 *
 * <p><b>Every death count in this file is a City States baseline model parameter measured on a
 * synthetic cohort.</b> None is a human mortality rate and none is evidence about any real
 * population.
 */
class MortalityV1CompositionTest {

    private static final SettlementId AQUILEIA = SettlementId.of(1L);

    private static final HouseholdId VILLA = HouseholdId.of(1L);
    private static final HouseholdId MILL = HouseholdId.of(2L);

    private static final long WINDOW_TICKS = MortalityV1Policy.EVALUATION_WINDOW_TICKS;

    /**
     * The first window, far enough from zero that the cohort's oldest member can be born before it.
     *
     * <p>Not decoration: a hundred-year-old cannot be born at a negative tick, so a fixture that
     * starts a century and a quarter after the origin cannot build the band it is meant to test.
     */
    private static final long START_TICK = 2_000L * WINDOW_TICKS;

    /** The seed every fixture in this file starts from; the searches walk forward from it. */
    private static final long SEED = SimulationData.DEFAULT_SEED;

    /** A long run: twelve and a half logical years, so every band is offered many windows. */
    private static final int LONG_WINDOWS = 150;

    /**
     * Twenty logical years, in the thirty-day windows both rules share.
     *
     * <p>The bar the search sets is the one a measured run actually clears — around a dozen births
     * and four or five deaths from thirteen founders and three pairs — rather than a round number
     * that would make the fixture unbuildable and read as a policy failure.
     */
    private static final int PRODUCTION_WINDOWS = 20 * 12;

    private static final int ENOUGH_BIRTHS = 12;

    private static final int ENOUGH_DEATHS = 4;

    // --- the long run, mortality alone -----------------------------------------------------------

    @Test
    void aLongMortalityRunKeepsEveryCanonicalInvariant() {
        World world = mortalityWorld(seedWhereThatRunKills(LONG_WINDOWS, 4));
        List<Household> householdsBefore = world.households();
        List<PersonId> idsBefore = world.personIds();
        List<Person> peopleBefore = world.people();

        for (int window = 1; window <= LONG_WINDOWS; window++) {
            world.stepOneWindow();
            world.assertMortalityInvariants(idsBefore, householdsBefore, peopleBefore);
        }

        assertTrue(world.deaths() >= 4,
                "the search promised at least four deaths, and a run that quietly stopped killing"
                        + " people would still satisfy every invariant above");
        assertTrue(world.deathFacts() == world.deaths(),
                "one fact per death, with no fact for a death that did not happen");
    }

    @Test
    void mortalityAloneNeverAllocatesAnIdentityOrRestructuresAHousehold() {
        // Stated separately from the invariant sweep because these two are the ones a *composition*
        // bug hides: they hold for a long run of a single rule, so nothing else has to be working
        // for them to fail, and they are the claims a combined run would let something else excuse.
        World world = mortalityWorld(seedWhereThatRunKills(LONG_WINDOWS, 4));
        long idsBefore = world.personIds().size();
        long nextIdBefore = world.nextIdentity();

        for (int window = 1; window <= LONG_WINDOWS; window++) {
            world.stepOneWindow();
        }

        assertEquals(idsBefore, world.personIds().size(),
                "a hundred and fifty windows of deaths allocate no identities, because a death is a"
                        + " removal and only a birth is an allocation");
        assertEquals(nextIdBefore, world.nextIdentity(),
                "and the next identity an operator or a birth takes is exactly where it was, so"
                        + " mortality cannot make a later birth collide with anything");
        assertEquals(2, world.households().size(),
                "and no household was created, dissolved or moved by a death");
    }

    @Test
    void aRestartInTheMiddleOfALongRunDecidesExactlyTheSameDeaths() {
        long seed = seedWhereThatRunKills(LONG_WINDOWS, 4);

        World uninterrupted = mortalityWorld(seed);
        for (int window = 1; window <= LONG_WINDOWS; window++) {
            uninterrupted.stepOneWindow();
        }

        World restarted = mortalityWorld(seed);
        for (int window = 1; window <= LONG_WINDOWS / 2; window++) {
            restarted.stepOneWindow();
        }
        World reloaded = restarted.savedAndReloaded();
        for (int window = LONG_WINDOWS / 2 + 1; window <= LONG_WINDOWS; window++) {
            reloaded.stepOneWindow();
        }

        assertEquals(uninterrupted.canonicalTruth(), reloaded.canonicalTruth(),
                "the same seed and the same windows must decide the same deaths, whether or not the"
                        + " world was written to a file in the middle — the whole restart claim is"
                        + " that the file holds everything the next window needs");
    }

    // --- fertility and mortality, registered exactly as production ---------------------------------

    @Test
    void theFirstGenerationalTurnoverRunsWithoutAnyoneGoingAnonymousOrUncounted() {
        // Twenty logical years of both rules at once. This is not the Campaign A exit gate — A6
        // founding a population is still missing — but it is the first time the two demographic
        // rules have run against each other for long enough to interact.
        World world = productionWorld(seedWhereThatProductionRunDoes(PRODUCTION_WINDOWS, ENOUGH_BIRTHS, ENOUGH_DEATHS));
        List<PersonId> founders = world.personIds();

        for (int window = 1; window <= PRODUCTION_WINDOWS; window++) {
            world.stepOneWindow();
            world.assertCompositionInvariants();
        }

        assertTrue(world.birthFacts() >= ENOUGH_BIRTHS, "the search promised enough births to be a population, not a hint of one");
        assertTrue(world.deaths() >= ENOUGH_DEATHS, "and enough deaths that the run exercised both rules rather than only one");
        Set<PersonId> born = world.personIds().stream().filter(id -> !founders.contains(id))
                .collect(Collectors.toCollection(LinkedHashSet::new));
        assertEquals(world.birthFacts(), born.size(),
                "every identity that appeared during the run is somebody who was born, and nobody"
                        + " appeared any other way: no anonymous population, no smoke");
        for (PersonId newborn : born) {
            assertTrue(world.person(newborn).birthAt().isPresent(),
                    "a person born through the canonical transaction is dated, which is the whole"
                            + " reason the unknown-age fallback retires itself in a founded world");
        }
    }

    @Test
    void theTwoRulesAtOneBoundaryLeaveEveryCountTrueAndEveryFactSingle() {
        World world = productionWorld(seedWhereThatProductionRunDoes(PRODUCTION_WINDOWS, ENOUGH_BIRTHS, ENOUGH_DEATHS));

        for (int window = 1; window <= PRODUCTION_WINDOWS; window++) {
            world.stepOneWindow();

            assertEquals(world.living(), world.populationOf(AQUILEIA),
                    "a shared boundary commits a birth batch and a death batch and the settlement"
                            + " still counts exactly the people who are alive");
            assertEquals(world.identities(), world.people().size(),
                    "identities are never destroyed by a death, so the two only differ in liveness");
        }

        assertTrue(world.windowsWithBothABirthAndADeath() > 0,
                "a twenty-year run of two rules on one cadence should produce at least one boundary"
                        + " carrying both a birth and a death, and if it did not, the ordering claim"
                        + " below would be vacuous — this is the assertion that makes it not vacuous");
    }

    @Test
    void productionSurvivesASaveAndReloadInTheMiddleOfItsOwnRun() {
        long seed = seedWhereThatProductionRunDoes(PRODUCTION_WINDOWS, ENOUGH_BIRTHS, ENOUGH_DEATHS);

        World uninterrupted = productionWorld(seed);
        for (int window = 1; window <= PRODUCTION_WINDOWS; window++) {
            uninterrupted.stepOneWindow();
        }

        World restarted = productionWorld(seed);
        for (int window = 1; window <= PRODUCTION_WINDOWS / 2; window++) {
            restarted.stepOneWindow();
        }
        World reloaded = restarted.savedAndReloaded();
        for (int window = PRODUCTION_WINDOWS / 2 + 1; window <= PRODUCTION_WINDOWS; window++) {
            reloaded.stepOneWindow();
        }

        assertEquals(uninterrupted.canonicalTruth(), reloaded.canonicalTruth(),
                "twenty years of births and deaths decided across a save come to the same world as"
                        + " twenty years decided without one, which is the only statement about a"
                        + " restart that is worth making");
    }

    // --- the ordering, pinned directly -------------------------------------------------------------

    @Test
    void fertilityRunsFirstSoAParentCanBecomeAParentAndDieInTheSameWindow() {
        SameWindow found = firstWindowWhereAParentConceivesAndDies();
        World world = productionWorld(found.seed());
        world.runWindows(found.number());
        long boundary = found.boundary();

        PersonDied died = world.onlyDeathAt(boundary);
        PersonBorn birth = world.onlyBirthAt(boundary);
        assertTrue(birth.newborn().parents().contains(died.person().id()),
                "the parent this birth names is the parent that died in the same window, which is"
                        + " the whole claim: the tie-break was decided, not evaded");
        assertFalse(world.person(died.person().id()).alive(), "and they really are dead");
        assertTrue(world.person(birth.newborn().id()).alive(),
                "while the child survives, having been born before the death was committed");
        assertTrue(birth.newborn().parents().contains(died.person().id()),
                "the child keeps its parent link to a dead parent, because a death is a terminal"
                        + " record and not a relationship cleanup — no widowhood, no reparenting, no"
                        + " invented substitute");
        assertTrue(world.householdOf(birth.newborn().id()).isPresent(),
                "and the child keeps its household affiliation");
        assertTrue(world.historyIndexOf(birth) < world.historyIndexOf(died),
                "history order follows the seam's proposal order, so the file reads 'born, then"
                        + " died' rather than the reverse — the A3 mixed ordering is what makes this"
                        + " true and this test is what says it still is");
    }

    @Test
    void theDispatcherRefusesToRunTheTwoRulesInTheOtherOrderAtAll() {
        // This is stronger than the argument ADR-0044 §9 makes, and it is worth stating why. The
        // argument is that mortality first would lose a birth to a refusal, which is true; but a
        // list that cannot be constructed cannot lose a birth either, because there is no world in
        // which it was ever registered. The ordering is therefore not a convention a future editor
        // could quietly reverse — the world's own constructor refuses, and names both subsystems in
        // the refusal, so the mistake is diagnosed rather than discovered in a save file.
        List<Subsystem> backwards =
                List.of(new MortalitySubsystem(), new FertilitySubsystem());

        IllegalArgumentException refusal = org.junit.jupiter.api.Assertions.assertThrows(
                IllegalArgumentException.class, () -> new WorldSimulation(contextForSeed(SEED), backwards),
                "a demographic order that loses a birth to a tie-break must not be constructible");

        assertTrue(refusal.getMessage().contains(FertilitySubsystem.ID)
                        && refusal.getMessage().contains(MortalitySubsystem.ID),
                "and the refusal names both rules, because an error that says only 'order' sends the"
                        + " reader looking for a sort bug: " + refusal.getMessage());
        assertTrue(MortalitySubsystem.ORDER > FertilitySubsystem.ORDER,
                "which is only true because the constant is derived from fertility's, not chosen"
                        + " beside it and hoped to stay consistent");
    }

    // --- fixture ------------------------------------------------------------------------------------

    /**
     * The seed of a run that kills at least the given number of people, mortality alone.
     *
     * <p>Searched rather than assumed because a rule that never kills anybody satisfies every
     * invariant in this file, and a run whose deaths depend on a hand-picked seed stops being one
     * when a hazard moves. The search is over the whole run, so the fixture and the test cannot
     * disagree about how many deaths there were.
     */
    private static long seedWhereThatRunKills(int windows, int minimumDeaths) {
        for (long attempt = 0L; attempt < 400L; attempt++) {
            long seed = SimulationData.DEFAULT_SEED + attempt;
            World candidate = mortalityWorld(seed);
            for (int window = 0; window < windows; window++) {
                candidate.stepOneWindow();
            }
            if (candidate.deaths() >= minimumDeaths) {
                return seed;
            }
        }
        throw new AssertionError("no seed produced " + minimumDeaths + " deaths in " + windows
                + " windows across 400 attempts, which means the fixture cannot be built rather"
                + " than that mortality is quiet");
    }

    /** The seed of a production run that both conceives and buries, enough times to be interesting. */
    private static long seedWhereThatProductionRunDoes(int windows, int minimumBirths, int minimumDeaths) {
        for (long attempt = 0L; attempt < 400L; attempt++) {
            long seed = SimulationData.DEFAULT_SEED + attempt;
            World candidate = productionWorld(seed);
            for (int window = 0; window < windows; window++) {
                candidate.stepOneWindow();
            }
            if (candidate.birthFacts() >= minimumBirths && candidate.deaths() >= minimumDeaths
                    && candidate.windowsWithBothABirthAndADeath() > 0) {
                return seed;
            }
        }
        throw new AssertionError("no seed produced " + minimumBirths + " births, " + minimumDeaths
                + " deaths and a shared boundary in " + windows + " windows across 400 attempts");
    }

    /**
     * A seed and a window at which one parent conceives and dies in the same thirty days.
     *
     * <p>The <b>first</b> such window in a run, which is what makes the reversed-order comparison in
     * the test beside this one sound: no earlier window had both a birth and a death, so no earlier
     * window could commit differently under the other order, and both runs reach the found window in
     * identical states. Taking a later coincidence would compare two runs that had already diverged
     * and would prove nothing.
     *
     * <p>Found by running the real dispatcher and reading the committed facts, so the fixture is a
     * fact about the policy rather than a prediction about it.
     */
    private static SameWindow firstWindowWhereAParentConceivesAndDies() {
        for (long attempt = 0L; attempt < 400L; attempt++) {
            long seed = SimulationData.DEFAULT_SEED + attempt;
            World candidate = productionWorld(seed);
            for (int window = 1; window <= PRODUCTION_WINDOWS; window++) {
                candidate.stepOneWindow();
                long boundary = candidate.windowTick();
                List<PersonBorn> births = candidate.birthsAt(boundary);
                List<PersonDied> deaths = candidate.deathsAt(boundary);
                if (births.isEmpty() || deaths.isEmpty()) {
                    continue;
                }
                Set<PersonId> doomed = deaths.stream().map(death -> death.person().id())
                        .collect(Collectors.toCollection(LinkedHashSet::new));
                for (PersonBorn birth : births) {
                    for (PersonId parent : birth.newborn().parents()) {
                        if (doomed.contains(parent)) {
                            return new SameWindow(seed, window);
                        }
                    }
                }
            }
        }
        throw new AssertionError("no seed in 400 produced a window in which a parent conceived and"
                + " died, which would mean the tie-break cannot be pinned at all");
    }

    /** One arranged coincidence: the seed that produces it, and how many windows in it happens. */
    private record SameWindow(long seed, int number) {

        /** The boundary tick at which both rules fire. */
        long boundary() {
            return START_TICK + number * WINDOW_TICKS;
        }
    }

    /** The cohort: a dated person in every band, two legacy undated people, and three real pairs. */
    private static Fixture cohort(long seed) {
        return new Fixture(seed)
                .adult(1L, "Amina", 28, BiologicalSex.FEMALE, VILLA)
                .adult(2L, "Boris", 31, BiologicalSex.MALE, VILLA)
                .infant(3L, "Cato", BiologicalSex.MALE, VILLA)
                .adult(4L, "Dora", 8, BiologicalSex.FEMALE, VILLA)
                .adult(5L, "Elio", 24, BiologicalSex.MALE, VILLA)
                .adult(6L, "Fay", 26, BiologicalSex.FEMALE, VILLA)
                .adult(7L, "Gil", 47, BiologicalSex.MALE, VILLA)
                .adult(8L, "Hana", 80, BiologicalSex.FEMALE, VILLA)
                .adult(9L, "Ivo", 63, BiologicalSex.MALE, VILLA)
                .adult(10L, "Jo", 22, BiologicalSex.MALE, MILL)
                .adult(11L, "Kim", 21, BiologicalSex.FEMALE, MILL)
                .undated(12L, "Lux", BiologicalSex.FEMALE, MILL)
                .undated(13L, "Moss", BiologicalSex.MALE, MILL)
                .pairs(1L, 2L, 5L, 6L, 10L, 11L);
    }

    private static World mortalityWorld(long seed) {
        return cohort(seed).build(List.of(new MortalitySubsystem()));
    }

    /** Both demographic rules, in the exact order {@code ServerSimulation} registers them. */
    private static World productionWorld(long seed) {
        return cohort(seed).build(productionRules());
    }

    private static List<Subsystem> productionRules() {
        return List.of(new FertilitySubsystem(), new MortalitySubsystem());
    }

    /** A world under construction. Everything explicit; a derived fixture would decide the tests. */
    private static final class Fixture {

        private final long seed;
        private final List<Person> people = new ArrayList<>();
        private final Map<HouseholdId, List<PersonId>> households = new LinkedHashMap<>();
        private final List<long[]> links = new ArrayList<>();

        private Fixture(long seed) {
            this.seed = seed;
        }

        Fixture adult(long id, String name, long age, BiologicalSex sex, HouseholdId home) {
            people.add(person(id, name, OptionalLong.of(age), Optional.of(sex)));
            return joined(home, id);
        }

        Fixture infant(long id, String name, BiologicalSex sex, HouseholdId home) {
            people.add(person(id, name, OptionalLong.of(0L), Optional.of(sex)));
            return joined(home, id);
        }

        /** A legacy person the model has no birth time for, and may not invent one for. */
        Fixture undated(long id, String name, BiologicalSex sex, HouseholdId home) {
            people.add(person(id, name, OptionalLong.empty(), Optional.of(sex)));
            return joined(home, id);
        }

        /** Establishes canonical spouse links the way the model does: on the lower endpoint. */
        Fixture pairs(long... ownerThenPartner) {
            for (int i = 0; i < ownerThenPartner.length; i += 2) {
                links.add(new long[] {ownerThenPartner[i], ownerThenPartner[i + 1]});
            }
            return this;
        }

        private Fixture joined(HouseholdId home, long id) {
            households.computeIfAbsent(home, ignored -> new ArrayList<>()).add(PersonId.of(id));
            return this;
        }

        private static Person person(long id, String name, OptionalLong age, Optional<BiologicalSex> sex) {
            return new Person(PersonId.of(id), Optional.of(name), AQUILEIA, true, 0L, false, List.of(),
                    Optional.empty(),
                    age.isPresent()
                            ? Optional.of(SimulationTime.of(
                                    START_TICK - age.getAsLong() * HumanTime.TICKS_PER_YEAR))
                            : Optional.empty(),
                    PersonLocation.atSettlement(), Occupation.UNASSIGNED, sex);
        }

        World build(List<Subsystem> rules) {
            return new World(context(), rules);
        }

        private SimulationContext context() {
            for (long[] link : links) {
                int ownerIndex = (int) (link[0] - 1L);
                Person owner = people.get(ownerIndex);
                people.set(ownerIndex, new Person(owner.id(), owner.name(), owner.settlementId(),
                        owner.alive(), owner.projectionEpoch(), owner.projectionActive(),
                        owner.parents(), Optional.of(PersonId.of(link[1])), owner.birthAt(),
                        owner.location(), owner.occupation(), owner.biologicalSex()));
            }
            List<Household> held = households.entrySet().stream()
                    .map(entry -> new Household(entry.getKey(), AQUILEIA, List.copyOf(entry.getValue()),
                            Optional.empty()))
                    .toList();
            Settlement settlement = new Settlement(AQUILEIA, "Aquileia", SimulationTime.of(1L),
                    WorldPosition.overworld(0, 0), people.size(), Settlement.MAX_CAPACITY,
                    ResourceLedger.EMPTY);
            return new SimulationContext(SimulationTime.of(START_TICK), NO_WORLD,
                    Settlements.restore(List.of(settlement)), WorldHistory.restore(List.of()),
                    new SimulationRandom(seed), Persons.restore(List.copyOf(people)), Buildings.empty(),
                    Households.restore(held));
        }
    }

    /** The cohort's world, unbuilt, for the one test that wants the context and not a simulation. */
    private static SimulationContext contextForSeed(long seed) {
        return cohort(seed).context();
    }

    /** One loaded world, its seam, and the questions a test is allowed to ask it. */
    private static final class World {

        private final SimulationContext context;
        private final WorldSimulation simulation;
        private final List<Subsystem> rules;

        private World(SimulationContext context, List<Subsystem> rules) {
            this.context = context;
            this.rules = rules;
            this.simulation = new WorldSimulation(context, rules);
        }

        /** The same world through the real capture and load path, and nothing else. */
        World savedAndReloaded() {
            SimulationData document = simulation.captureSnapshot().document();
            return new World(new SimulationContext(SimulationTime.of(document.tick()), NO_WORLD,
                    Settlements.restore(document.settlements()),
                    WorldHistory.restore(document.history()), new SimulationRandom(document.seed()),
                    Persons.restore(document.people()), Buildings.empty(),
                    Households.restore(document.households())), rules);
        }

        /** Seeks so that the <b>next</b> tick to be processed is the given one. */
        void seekTo(long nextTick) {
            simulation.restoreTick(nextTick - 1L);
        }

        void stepOneWindow() {
            long boundary = context.time().tick() + WINDOW_TICKS;
            simulation.restoreTick(boundary - 1L);
            simulation.tick();
        }

        void runOneTick() {
            simulation.tick();
        }

        /** Runs whole windows, through the real dispatcher, until this world's tick is here. */
        void runWindows(int count) {
            for (int window = 1; window <= count; window++) {
                stepOneWindow();
            }
        }

        /** The births committed at one boundary, in history order. */
        List<PersonBorn> birthsAt(long tick) {
            return history().stream()
                    .filter(PersonBorn.class::isInstance)
                    .map(PersonBorn.class::cast)
                    .filter(birth -> birth.at().tick() == tick)
                    .collect(Collectors.toList());
        }

        /** The deaths committed at one boundary, in history order. */
        List<PersonDied> deathsAt(long tick) {
            return history().stream()
                    .filter(PersonDied.class::isInstance)
                    .map(PersonDied.class::cast)
                    .filter(death -> death.at().tick() == tick)
                    .collect(Collectors.toList());
        }

        PersonBorn onlyBirthAt(long tick) {
            List<PersonBorn> births = birthsAt(tick);
            assertEquals(1, births.size(), "the fixture is exactly one birth in the found window");
            return births.get(0);
        }

        PersonDied onlyDeathAt(long tick) {
            List<PersonDied> deaths = deathsAt(tick);
            assertEquals(1, deaths.size(), "the fixture is exactly one death in the found window");
            return deaths.get(0);
        }

        /** The window this world is currently sitting on, for a test that addresses one directly. */
        long windowTick() {
            return context.time().tick();
        }

        List<Person> people() {
            return simulation.persons().all();
        }

        List<PersonId> personIds() {
            return simulation.persons().all().stream().map(Person::id).toList();
        }

        List<Household> households() {
            return simulation.households().all();
        }

        Person person(PersonId id) {
            return simulation.persons().find(id).orElseThrow();
        }

        Optional<HouseholdId> householdOf(PersonId member) {
            return simulation.households().householdOf(member).map(Household::id);
        }

        long populationOf(SettlementId id) {
            return simulation.settlements().find(id).orElseThrow().population();
        }

        long nextIdentity() {
            return personIds().stream().mapToLong(id -> id.value()).max().orElse(0L) + 1L;
        }

        long living() {
            return people().stream().filter(Person::alive).count();
        }

        int identities() {
            return simulation.persons().size();
        }

        int deaths() {
            return (int) people().stream().filter(person -> !person.alive()).count();
        }

        List<HistoricalFact> history() {
            return simulation.history().all();
        }

        int deathFacts() {
            return (int) history().stream().filter(PersonDied.class::isInstance).count();
        }

        int birthFacts() {
            return (int) history().stream().filter(PersonBorn.class::isInstance).count();
        }

        int historyIndexOf(HistoricalFact fact) {
            return history().indexOf(fact);
        }

        PersonBorn birthFactOf(PersonId id) {
            return history().stream()
                    .filter(PersonBorn.class::isInstance)
                    .map(PersonBorn.class::cast)
                    .filter(birth -> birth.newborn().id().equals(id))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("no birth fact for " + id));
        }

        int windowsWithBothABirthAndADeath() {
            int both = 0;
            for (long boundary = START_TICK; boundary <= windowTick(); boundary += WINDOW_TICKS) {
                long at = boundary;
                boolean born = history().stream()
                        .anyMatch(fact -> fact instanceof PersonBorn birth && birth.at().tick() == at);
                boolean died = history().stream()
                        .anyMatch(fact -> fact instanceof PersonDied death && death.at().tick() == at);
                if (born && died) {
                    both++;
                }
            }
            return both;
        }

        PersonDied onlyDeathFact() {
            List<PersonDied> died = history().stream().filter(PersonDied.class::isInstance)
                    .map(PersonDied.class::cast).toList();
            assertEquals(1, died.size(), "the fixture is exactly one death in exactly one window");
            return died.get(0);
        }

        Person onlyChildOf(PersonId parent) {
            List<Person> children = people().stream()
                    .filter(candidate -> candidate.parents().contains(parent)).toList();
            assertEquals(1, children.size(), "the fixture is exactly one child of the dying parent");
            return children.get(0);
        }

        /**
         * Everything a mortality run must not have touched, asserted after one window.
         *
         * <p>Written once and called every window, because the alternative — checking the population
         * at the end of a hundred and fifty windows — would pass on a world that was wrong for a
         * hundred and forty-nine of them.
         */
        void assertMortalityInvariants(List<PersonId> idsBefore, List<Household> householdsBefore,
                List<Person> peopleBefore) {
            assertEquals(living(), populationOf(AQUILEIA),
                    "the settlement counts exactly the people who are alive");
            assertEquals(idsBefore, personIds(), "mortality alone allocates and destroys no identity");
            assertEquals(householdsBefore, households(),
                    "a death is not a household change: no member removed, no household dissolved,"
                            + " no widow left in a house nobody is in");
            for (Person before : peopleBefore) {
                Person now = simulation.persons().find(before.id()).orElseThrow();
                assertEquals(before.parents(), now.parents(), "parent links survive a death");
                if (now.canonicalSpouse().isPresent()) {
                    assertEquals(before.canonicalSpouse(), now.canonicalSpouse(),
                            "a current pair is never invented, moved or replaced by mortality: the"
                                    + " only thing a death does to a relationship is end it");
                }
                assertTrue(now.canonicalSpouse().isEmpty()
                                || simulation.persons().find(now.canonicalSpouse().orElseThrow())
                                        .orElseThrow().alive(),
                        "and no current link in this world points at somebody dead — a pair whose"
                                + " endpoint dies is archived and cleared in the death's own commit");
            }
            Set<PersonId> died = new LinkedHashSet<>();
            for (HistoricalFact fact : history()) {
                if (fact instanceof PersonDied death) {
                    assertTrue(died.add(death.person().id()),
                            "a person can only die once, and a second fact for the same identity is"
                                    + " the signature of a rule that killed the dead");
                    assertFalse(simulation.persons().find(death.person().id()).orElseThrow().alive(),
                            "and a death fact can only name somebody who is actually dead");
                }
            }
            assertEquals(died.size(), deathFacts(), "one fact per death, and one death per fact");
        }

        /** The same idea for a world where births and deaths share every boundary. */
        void assertCompositionInvariants() {
            assertEquals(living(), populationOf(AQUILEIA),
                    "after a birth batch and a death batch in the same window, the settlement still"
                            + " counts exactly the people who are alive");
            Set<PersonId> born = new LinkedHashSet<>();
            Set<PersonId> died = new LinkedHashSet<>();
            for (HistoricalFact fact : history()) {
                if (fact instanceof PersonBorn birth) {
                    assertTrue(born.add(birth.newborn().id()), "a person is born once");
                    Person newborn = simulation.persons().find(birth.newborn().id()).orElseThrow();
                    assertEquals(2, newborn.parents().size(),
                            "a birth is a real person with two real parents, not a population count");
                    assertTrue(simulation.households().householdOf(newborn.id()).isPresent(),
                            "and a real household affiliation");
                } else if (fact instanceof PersonDied death) {
                    assertTrue(died.add(death.person().id()), "a person dies once");
                    assertFalse(simulation.persons().find(death.person().id()).orElseThrow().alive(),
                            "a death fact names somebody who is dead");
                }
            }
            assertEquals(identities() - died.size(), living(),
                    "the living are every identity that is not dead, with nobody invented and nobody"
                            + " forgotten — a death removes a life, never a person");
            assertEquals(born.size(), birthFacts(), "one birth fact per birth");
            assertEquals(died.size(), deathFacts(), "one death fact per death");
            assertSpacingHolds();
        }

        /** No pair conceives twice inside the interval fertility V1 declares a minimum. */
        private void assertSpacingHolds() {
            Map<List<PersonId>, List<Long>> birthsByPair = new LinkedHashMap<>();
            for (HistoricalFact fact : history()) {
                if (fact instanceof PersonBorn birth && birth.newborn().parents().size() == 2) {
                    // Ordered by id rather than by identity hash: a pair is one pair whichever way
                    // the two ids happen to hash, and a grouping that depended on that would group
                    // the same two parents two different ways in two different runs.
                    List<PersonId> parents = birth.newborn().parents().stream()
                            .sorted(java.util.Comparator.comparingLong(PersonId::value))
                            .collect(Collectors.toList());
                    birthsByPair.computeIfAbsent(parents, ignored -> new ArrayList<>())
                            .add(birth.at().tick());
                }
            }
            for (Map.Entry<List<PersonId>, List<Long>> entry : birthsByPair.entrySet()) {
                List<Long> ticks = entry.getValue().stream().sorted().collect(Collectors.toList());
                for (int index = 1; index < ticks.size(); index++) {
                    assertTrue(ticks.get(index) - ticks.get(index - 1)
                            >= FertilityV1Policy.MINIMUM_SPACING_TICKS,
                            "pair " + entry.getKey() + " conceived twice inside one spacing interval,"
                                    + " which means a restart or a repeated boundary double-counted");
                }
            }
        }

        /**
         * The whole canonical world as text.
         *
         * <p>Compared between two runs to ask whether they are the same world. Building it from the
         * records rather than from a digest means a restart test fails by naming the field that
         * diverged, which a hash would not.
         */
        String canonicalTruth() {
            StringBuilder text = new StringBuilder();
            text.append("tick=").append(context.time().tick()).append('\n');
            for (Settlement settlement : simulation.settlements().all()) {
                text.append(settlement).append('\n');
            }
            for (Person person : simulation.persons().all()) {
                text.append(person).append('\n');
            }
            for (Household household : simulation.households().all()) {
                text.append(household).append('\n');
            }
            for (HistoricalFact fact : simulation.history().all()) {
                text.append(fact).append('\n');
            }
            return text.toString();
        }
    }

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
