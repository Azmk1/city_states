package com.citystates.simulation.person;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
import com.citystates.simulation.demography.MortalitySubsystem;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.data.SimulationDataMigrations;
import com.citystates.simulation.history.HistoricalFact;
import com.citystates.simulation.history.SettlementFounded;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.settlement.FoodProductionSubsystem;
import com.citystates.simulation.settlement.HouseholdConsumptionSubsystem;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import com.citystates.simulation.settlement.SubsistenceDriftSubsystem;
import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Life stages: child, adult and elder as a derived reading of an age, and age dependency as the one
 * narrow dependency the model currently has.
 *
 * <p>The properties defended here are that the boundaries are exact, that an unknown birth has no stage
 * and is never a child, that a time before a known birth is refused rather than answered, that crossing a
 * boundary rewrites nobody and records nothing, and that nothing about a stage is persisted or scheduled.
 * The complementary property — that no production rule defines a second adulthood — is not assertable
 * here, so it is a repository property: the audit is recorded in {@code docs/adr/0037-life-stages.md}, and
 * the only age arithmetic in production is `HumanTime`'s.
 *
 * <p>This file does not test that `:simulation` is Minecraft-free, because that is a build fact rather
 * than a test: `:simulation:checkNoMinecraftReferences` scans the compiled core and runs as part of
 * `check`.
 */
class LifeStageTest {

    private static final SettlementId AQUILEIA = SettlementId.of(1L);

    /** Ticks in one human year, spelled out so the constant cannot drift silently. */
    private static final long A_YEAR = 8_760_000L;

    private static final WorldView NO_WORLD = new WorldView() {
        @Override
        public long worldGameTime() {
            throw new AssertionError("a life stage must not read game time");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("a life stage must not inspect or load chunks");
        }
    };

    @Test
    void theThresholdsAreTheOnesThisModelChoseAndThereAreExactlyThreeStages() {
        assertEquals(16L, LifeStage.ADULTHOOD_YEARS,
                "the model's own adulthood threshold, and not a claim of universal truth");
        assertEquals(60L, LifeStage.ELDERHOOD_YEARS,
                "the model's own elderhood threshold, and not a claim of universal truth");
        assertTrue(LifeStage.ADULTHOOD_YEARS < LifeStage.ELDERHOOD_YEARS, "the stages do not overlap");
        assertEquals(List.of(LifeStage.CHILD, LifeStage.ADULT, LifeStage.ELDER),
                List.of(LifeStage.values()),
                "there are exactly three stages: an unknown stage is the absence of an answer, not a "
                        + "fourth constant, so it cannot be confused with a real one");
    }

    @Test
    void aKnownNewbornIsAChildAndNothingEarlierIsAStage() {
        WorldSimulation simulation = worldWith(List.of(person(1L, 1_000L)), 1_000L);

        assertEquals(Optional.of(LifeStage.CHILD), simulation.lifeStageOf(PersonId.of(1L)));
        assertEquals(Optional.of(LifeStage.CHILD),
                simulation.lifeStageAt(PersonId.of(1L), SimulationTime.of(1_000L)));
    }

    @Test
    void theChildToAdultBoundaryIsExact() {
        long birth = 1_000L;
        long adulthood = birth + LifeStage.ADULTHOOD_YEARS * A_YEAR;
        WorldSimulation simulation = worldWith(List.of(person(1L, birth)), adulthood);
        PersonId id = PersonId.of(1L);

        assertEquals(Optional.of(LifeStage.CHILD),
                simulation.lifeStageAt(id, SimulationTime.of(adulthood - 1L)),
                "one tick before the sixteenth birthday is still a child");
        assertEquals(Optional.of(LifeStage.ADULT),
                simulation.lifeStageAt(id, SimulationTime.of(adulthood)),
                "the boundary itself is the birthday, not the tick after it");
        assertEquals(Optional.of(LifeStage.ADULT),
                simulation.lifeStageAt(id, SimulationTime.of(adulthood + 1L)));
    }

    @Test
    void theAdultToElderBoundaryIsExact() {
        long birth = 1_000L;
        long elderhood = birth + LifeStage.ELDERHOOD_YEARS * A_YEAR;
        WorldSimulation simulation = worldWith(List.of(person(1L, birth)), elderhood);
        PersonId id = PersonId.of(1L);

        assertEquals(Optional.of(LifeStage.ADULT),
                simulation.lifeStageAt(id, SimulationTime.of(elderhood - 1L)),
                "one tick before the sixtieth birthday is still an adult");
        assertEquals(Optional.of(LifeStage.ELDER),
                simulation.lifeStageAt(id, SimulationTime.of(elderhood)));
        assertEquals(Optional.of(LifeStage.ELDER),
                simulation.lifeStageAt(id, SimulationTime.of(elderhood + 1L)));
    }

    @Test
    void everyCompletedYearFallsInExactlyOneStageAndNoPartialOneMovesIt() {
        long birth = 500L;
        WorldSimulation simulation = worldWith(List.of(person(1L, birth)), birth);
        PersonId id = PersonId.of(1L);

        for (long years = 0L; years <= 80L; years++) {
            LifeStage expected = years < LifeStage.ADULTHOOD_YEARS ? LifeStage.CHILD
                    : years < LifeStage.ELDERHOOD_YEARS ? LifeStage.ADULT : LifeStage.ELDER;
            long boundary = birth + years * A_YEAR;
            assertEquals(Optional.of(expected), simulation.lifeStageAt(id, SimulationTime.of(boundary)),
                    "the stage on the " + years + "-year boundary");
            assertEquals(Optional.of(expected),
                    simulation.lifeStageAt(id, SimulationTime.of(boundary + A_YEAR - 1L)),
                    "and one tick short of the next boundary: " + years + " completed years in");
        }
    }

    @Test
    void aVeryOldPersonIsStillAnElder() {
        long birth = 7L;
        WorldSimulation simulation = worldWith(List.of(person(1L, birth)), birth + 120L * A_YEAR);

        assertEquals(Optional.of(LifeStage.ELDER), simulation.lifeStageOf(PersonId.of(1L)));
    }

    @Test
    void thePolicyReadsCompletedYearsAndRefusesNoAge() {
        assertEquals(LifeStage.CHILD, LifeStage.at(new HumanTime.Age(0L, 0L)));
        assertEquals(LifeStage.CHILD,
                LifeStage.at(HumanTime.ageIn(16L * A_YEAR - 1L)));
        assertEquals(LifeStage.ADULT, LifeStage.at(HumanTime.ageIn(16L * A_YEAR)));
        assertEquals(LifeStage.ADULT, LifeStage.at(HumanTime.ageIn(60L * A_YEAR - 1L)));
        assertEquals(LifeStage.ELDER, LifeStage.at(HumanTime.ageIn(60L * A_YEAR)));
        assertEquals(LifeStage.ELDER, LifeStage.at(HumanTime.ageIn(1_000L * A_YEAR)));
        assertThrows(NullPointerException.class, () -> LifeStage.at(null));
    }

    @Test
    void anUnknownBirthHasNoStageAndIsNeverAChild() {
        WorldSimulation simulation = worldWith(
                List.of(person(1L, 0L), unknownPerson(2L), unknownPerson(3L)), 10_000_000L);

        assertNotEquals(Optional.empty(), simulation.lifeStageOf(PersonId.of(1L)));
        assertEquals(Optional.empty(), simulation.lifeStageOf(PersonId.of(2L)),
                "an unknown birth has no stage, not the stage of a child");
        assertNotEquals(Optional.of(LifeStage.CHILD), simulation.lifeStageOf(PersonId.of(2L)),
                "the unknown answer is structurally distinct from CHILD");
        assertEquals(Optional.empty(), simulation.lifeStageAt(PersonId.of(2L), SimulationTime.ZERO));
        assertTrue(simulation.persons().find(PersonId.of(2L)).orElseThrow().birthAt().isEmpty(),
                "and asking did not invent a birth");
    }

    /**
     * Unknown is never inferred from anything else the model happens to know about a person. The person
     * in this test has a household, a settlement, an occupation, a parent and a spouse — every fact that
     * a careless implementation might read a stage off — and still answers no stage.
     */
    @Test
    void anUnknownStageIsNotInferredFromHouseholdOrKinshipOrOccupationOrTheTick() {
        WorldSimulation simulation = worldWith(List.of(person(9L, 0L), unknownPerson(2L)), 900_000_000L);
        PersonId unknown = PersonId.of(2L);

        simulation.assignParent(unknown, PersonId.of(9L));
        simulation.establishSpouse(PersonId.of(9L), unknown);
        var household = simulation.createHousehold(AQUILEIA);
        simulation.addHouseholdMember(household.id(), unknown);

        assertTrue(simulation.householdOf(unknown).isPresent(), "the person really is in a household");
        assertEquals(1, simulation.parentsOf(unknown).orElseThrow().size(), "and really has a parent");
        assertTrue(simulation.spouseOf(unknown).isPresent(), "and really has a spouse");
        assertEquals(Optional.empty(), simulation.lifeStageOf(unknown),
                "none of which is a birth, so the stage stays unknown");
        assertEquals(Optional.empty(), simulation.isAgeDependent(unknown),
                "and an unknown dependency is unknown, not dependent and not independent");
    }

    @Test
    void aQueryBeforeAKnownBirthIsRefusedThroughEveryEntryPointAndIsNotAnEmptyAnswer() {
        long birth = 5_000L;
        WorldSimulation simulation = worldWith(List.of(person(1L, birth)), 5_000L);
        PersonId id = PersonId.of(1L);

        assertThrows(IllegalArgumentException.class,
                () -> simulation.lifeStageAt(id, SimulationTime.of(4_999L)),
                "contradictory known data is refused, not reported as an unknown stage");
        assertThrows(IllegalArgumentException.class,
                () -> simulation.persons().lifeStageAt(id, SimulationTime.of(4_999L)));
        assertThrows(IllegalArgumentException.class,
                () -> simulation.isAgeDependentAt(id, SimulationTime.of(4_999L)));
        assertEquals(Optional.of(LifeStage.CHILD),
                simulation.lifeStageAt(id, SimulationTime.of(birth)),
                "while the boundary itself is answered, not refused");
    }

    @Test
    void dependencyIsNarrowDerivedAndNeverPersisted() {
        long birth = 1_000L;
        long adulthood = birth + LifeStage.ADULTHOOD_YEARS * A_YEAR;
        long elderhood = birth + LifeStage.ELDERHOOD_YEARS * A_YEAR;
        WorldSimulation simulation = worldWith(
                List.of(person(1L, birth), person(2L, birth), person(3L, birth), unknownPerson(4L)),
                elderhood);
        PersonId child = PersonId.of(1L);
        PersonId adult = PersonId.of(2L);
        PersonId elder = PersonId.of(3L);

        assertEquals(Optional.of(Boolean.TRUE), simulation.isAgeDependentAt(child, SimulationTime.of(birth)),
                "a person who has not reached demographic adulthood is the one dependent the model has");
        assertEquals(Optional.of(Boolean.FALSE), simulation.isAgeDependentAt(adult,
                SimulationTime.of(adulthood)), "an adult is not dependent");
        assertEquals(Optional.of(Boolean.FALSE), simulation.isAgeDependentAt(elder,
                SimulationTime.of(elderhood)), "an elder is not dependent: old age is not a dependency");
        assertEquals(Optional.empty(), simulation.isAgeDependent(PersonId.of(4L)),
                "an unknown birth gives an unknown dependency, which is neither true nor false");
        assertTrue(LifeStage.CHILD.isAgeDependent() && !LifeStage.ADULT.isAgeDependent()
                && !LifeStage.ELDER.isAgeDependent(), "the dependency rule lives on the stage itself");

        Person record = simulation.persons().find(child).orElseThrow();
        assertEquals(Optional.of(Boolean.TRUE),
                simulation.isAgeDependentAt(child, SimulationTime.of(birth)),
                "the same person is dependent at their birth tick");
        assertSame(record, simulation.persons().find(child).orElseThrow(),
                "asking for a dependency is a read: it rewrites nobody");
        assertThatPersonPersistsNoStageOrDependency();
    }

    /**
     * A structural guard, not a behavioural one: a stage or a dependency that became a field of the
     * person would be duplicated truth that can disagree with the clock, which is the exact thing this
     * slice refuses. The check is on the record's own shape, so adding one fails here.
     */
    private static void assertThatPersonPersistsNoStageOrDependency() {
        for (RecordComponent component : Person.class.getRecordComponents()) {
            String name = component.getName().toLowerCase(Locale.ROOT);
            assertFalse(name.contains("stage") || name.contains("depend") || name.contains("age"),
                    "a person must not persist a stage, a dependency or an age: " + component.getName());
        }
        for (Method method : Person.class.getDeclaredMethods()) {
            String name = method.getName().toLowerCase(Locale.ROOT);
            assertFalse(name.contains("stage") || name.contains("depend") || name.contains("age"),
                    "a person must not expose a stored stage, dependency or age: " + method.getName());
        }
    }

    @Test
    void crossingAStageBoundaryRewritesNobodyRecordsNothingAndSchedulesNothing() {
        // Start a hundred ticks short of the sixteenth birthday and advance past it.
        long birth = 0L;
        long adulthood = LifeStage.ADULTHOOD_YEARS * A_YEAR;
        WorldSimulation simulation = worldWith(List.of(person(1L, birth), person(2L, birth)),
                adulthood - 100L);
        List<Person> before = simulation.persons().all();
        List<HistoricalFact> historyBefore = simulation.history().all();
        List<String> subsystemsBefore = simulation.subsystemIds();
        SimulationData documentBefore = simulation.captureSnapshot().document();

        assertEquals(Optional.of(LifeStage.CHILD), simulation.lifeStageOf(PersonId.of(1L)));

        advance(simulation, 200L);

        assertEquals(Optional.of(LifeStage.ADULT), simulation.lifeStageOf(PersonId.of(1L)),
                "the boundary was crossed while time moved");
        assertEquals(before.size(), simulation.persons().all().size());
        for (int i = 0; i < before.size(); i++) {
            assertSame(before.get(i), simulation.persons().all().get(i),
                    "crossing a stage boundary must not rewrite a person record");
        }
        assertEquals(historyBefore, simulation.history().all(),
                "becoming an adult is not a historical fact");
        assertEquals(subsystemsBefore, simulation.subsystemIds(),
                "nothing was registered to notice the crossing");
        SimulationData documentAfter = simulation.captureSnapshot().document();
        assertEquals(documentBefore.people(), documentAfter.people(),
                "the saved people are identical across the boundary, so no stage dirtied persistence");
        assertEquals(documentBefore.history(), documentAfter.history());
        assertEquals(documentBefore.dataVersion(), documentAfter.dataVersion(),
                "and the schema did not move, because nothing new is stored");
    }

    @Test
    void aStageIsIdenticalAfterASaveAndAReload() {
        long birth = 900_000L;
        long now = birth + 40L * A_YEAR + 25_000L;
        WorldSimulation simulation = worldWith(List.of(person(1L, birth)), now);
        WorldSimulation reloaded = reload(simulation);

        assertEquals(Optional.of(LifeStage.ADULT), simulation.lifeStageOf(PersonId.of(1L)));
        assertEquals(simulation.lifeStageOf(PersonId.of(1L)), reloaded.lifeStageOf(PersonId.of(1L)));
        assertEquals(simulation.isAgeDependent(PersonId.of(1L)), reloaded.isAgeDependent(PersonId.of(1L)));
        assertEquals(simulation.tickCount(), reloaded.tickCount(),
                "a restart at the same tick returns the same stage because nothing about it was stored");
    }

    @Test
    void aStageDoesNotDependOnTheOrderPeopleWereRestoredIn() {
        List<Person> forwards = List.of(person(1L, 1_000L), person(2L, 2_000L), person(3L, 3_000L));
        List<Person> backwards = List.of(forwards.get(2), forwards.get(1), forwards.get(0));

        WorldSimulation forwardWorld = worldWith(forwards, 30L * A_YEAR);
        WorldSimulation backwardWorld = worldWith(backwards, 30L * A_YEAR);

        for (long id = 1L; id <= 3L; id++) {
            assertEquals(forwardWorld.lifeStageOf(PersonId.of(id)),
                    backwardWorld.lifeStageOf(PersonId.of(id)),
                    "the stage of person " + id + " is a fact about one person, not about a list");
        }
        assertNotEquals(forwardWorld.persons().ids(), backwardWorld.persons().ids(),
                "the two worlds really are ordered differently");
    }

    @Test
    void noSubsystemIsRegisteredForLifeStages() {
        List<String> registered = productionSubsystems().stream().map(Subsystem::id).toList();

        assertEquals(List.of("subsistence-drift", "building-construction", "work-routine",
                "food-production", "household-consumption", "pairing", "fertility", "mortality"),
                registered,
                "the registered set is every subsystem the server registers, in order — the five A2"
                        + " wrote this test against, the two demographic rules and the pairing rule, so"
                        + " the claim is made about what ships rather than about what existed at the"
                        + " time");
        for (String id : registered) {
            assertFalse(id.contains("stage") || id.contains("life-stage"),
                    "no subsystem exists to update a stage: " + id);
        }
        // The guard above is lexical, and that is worth saying: a name is not evidence of what a
        // rule writes. This test originally forbade the substrings "fertility" and "mortal" as well,
        // which was sound when no such subsystem was registered and became nonsense the moment both
        // were — fertility reads an age to decide about a birth and mortality reads an age to decide
        // about a death, and neither writes a LifeStage anywhere. Fertility's own policy explicitly
        // declines to consult one, and mortality's owns its own band edges for the same reason.
    }

    /**
     * The subsystems the server registers, as a list this module can name.
     *
     * <p>This is a <b>copy</b>, and the honest reason it is not a registry is that a registry would
     * be a second source of truth for what the server runs, which is the failure this slice had to
     * repair twice already. It is kept current by {@code WorldCompositionTest}, which asserts this
     * same list, and by {@code ServerSimulation}, which is the only place that actually registers
     * anything; when a subsystem is added, a stale copy here fails that assertion rather than
     * quietly measuring a world that no longer exists.
     */
    private static List<Subsystem> productionSubsystems() {
        return List.of(new SubsistenceDriftSubsystem(), new ConstructionSubsystem(),
                new WorkRoutineSubsystem(), new FoodProductionSubsystem(),
                new HouseholdConsumptionSubsystem(), new PairingSubsystem(), new FertilitySubsystem(),
                new MortalitySubsystem());
    }

    private static void advance(WorldSimulation simulation, long ticks) {
        for (long i = 0L; i < ticks; i++) {
            simulation.tick();
        }
    }

    private static WorldSimulation worldWith(List<Person> people, long tick) {
        Settlements settlements = Settlements.empty();
        WorldHistory history = WorldHistory.empty();
        Settlement founded = settlements.create("Aquileia", SimulationTime.of(tick),
                WorldPosition.overworld(0, 0));
        history.record(new SettlementFounded(founded.foundedAt(), founded));
        return new WorldSimulation(
                new SimulationContext(SimulationTime.of(tick), NO_WORLD, settlements, history,
                        new SimulationRandom(SimulationData.DEFAULT_SEED), Persons.restore(people),
                        Buildings.empty(), Households.empty()),
                List.of());
    }

    private static WorldSimulation reload(WorldSimulation simulation) {
        // The production source of a document rather than a hand-built one, so a collection added to
        // the model reaches this mirror without an argument being remembered here.
        SimulationData saved = simulation.captureSnapshot().document();
        SimulationData migrated = SimulationDataMigrations.migrate(saved);
        return new WorldSimulation(new SimulationContext(SimulationTime.of(migrated.tick()), NO_WORLD,
                Settlements.restore(migrated.settlements()), WorldHistory.restore(migrated.history()),
                new SimulationRandom(migrated.seed()), Persons.restore(migrated.people()),
                Buildings.restore(migrated.buildings()), Households.restore(migrated.households()),
                EndedPairs.restore(migrated.endedPairs())),
                List.of());
    }

    private static Person person(long id, long birthTick) {
        return new Person(PersonId.of(id), "Person " + id, AQUILEIA, true, 0L, false, List.of(),
                Optional.empty(), Optional.of(SimulationTime.of(birthTick)));
    }

    private static Person unknownPerson(long id) {
        return new Person(PersonId.of(id), "Person " + id, AQUILEIA, true, 0L, false, List.of(),
                Optional.empty(), Optional.empty());
    }
}
