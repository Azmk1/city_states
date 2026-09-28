package com.citystates.simulation.person;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.building.Building;
import com.citystates.simulation.building.BuildingId;
import com.citystates.simulation.building.BuildingProjection;
import com.citystates.simulation.building.BuildingType;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.building.Construction;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.data.SimulationDataMigrations;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * The V0 work routine: an employed, housed person alternates between home and work as a function of
 * the clock, entirely abstract.
 *
 * <p>The fixture hands the world a {@link WorldView} whose every method throws. A transition that
 * consulted the game clock, a chunk or an entity would fail the run rather than quietly pass, which
 * is how "no Minecraft entity or chunk is required" is checked rather than asserted in prose.
 */
class WorkRoutineTest {

    private static final SettlementId AQUILEIA = SettlementId.of(1L);
    private static final SettlementId RAVENNA = SettlementId.of(2L);
    private static final long SEED = 0x51ECA710L;
    private static final long WORK_START = WorkRoutineSubsystem.WORK_START_TICKS_INTO_DAY;
    private static final long WORK_END = WorkRoutineSubsystem.WORK_END_TICKS_INTO_DAY;

    /** A pure-core fixture that fails if the routine asks the world anything at all. */
    private static final WorldView NO_WORLD = new WorldView() {
        @Override
        public long worldGameTime() {
            throw new AssertionError("the work routine must not read the Minecraft clock");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("the work routine must not inspect or load chunks");
        }
    };

    /** The phase constants are the whole rule, so they are asserted rather than assumed. */
    @Test
    void theDayIsTwoHomePhasesAndOneWorkPhaseOnExplicitTickBoundaries() {
        assertEquals(8_000L, WORK_START, "work begins a third of the way into the logical day");
        assertEquals(16_000L, WORK_END, "and ends two thirds of the way in");
        assertEquals(8_000L, WorkRoutineSubsystem.INTERVAL_TICKS,
                "one pass per phase, so the cadence lands on both boundaries");

        assertEquals(WorkRoutineSubsystem.Phase.HOME, WorkRoutineSubsystem.phaseAt(SimulationTime.of(0L)));
        assertEquals(WorkRoutineSubsystem.Phase.HOME, WorkRoutineSubsystem.phaseAt(SimulationTime.of(7_999L)));
        assertEquals(WorkRoutineSubsystem.Phase.WORK, WorkRoutineSubsystem.phaseAt(SimulationTime.of(WORK_START)));
        assertEquals(WorkRoutineSubsystem.Phase.WORK,
                WorkRoutineSubsystem.phaseAt(SimulationTime.of(WORK_END - 1L)));
        assertEquals(WorkRoutineSubsystem.Phase.HOME, WorkRoutineSubsystem.phaseAt(SimulationTime.of(WORK_END)));
        assertEquals(WorkRoutineSubsystem.Phase.WORK, WorkRoutineSubsystem.phaseAt(
                SimulationTime.of(SimulationTime.TICKS_PER_DAY + WORK_START)), "and the day repeats");
    }

    /** The whole point: an abstract, employed, housed person goes to work and comes home. */
    @Test
    void anEligibleWorkerAlternatesBetweenHomeAndWorkAtTheBoundaries() {
        Fixture fixture = fixture();
        WorldSimulation simulation = fixture.simulation();
        PersonId worker = fixture.worker();
        simulation.placePersonAtHome(worker, fixture.household().id());

        assertEquals(PersonLocation.atHome(fixture.household().id()), locationOf(simulation, worker));

        crossBoundary(simulation, WORK_START);
        assertEquals(PersonLocation.atWork(), locationOf(simulation, worker), "work begins at the boundary");

        crossBoundary(simulation, WORK_END);
        assertEquals(PersonLocation.atHome(fixture.household().id()), locationOf(simulation, worker),
                "and the work phase ends one boundary later");
    }

    /** The exact ticks either side of each boundary, which is where an off-by-one would hide. */
    @Test
    void nothingMovesOneTickEarlyOrOneTickLate() {
        Fixture fixture = fixture();
        WorldSimulation simulation = fixture.simulation();
        PersonId worker = fixture.worker();
        simulation.placePersonAtHome(worker, fixture.household().id());

        crossBoundary(simulation, WORK_START - 1L);
        assertEquals(PersonLocation.atHome(fixture.household().id()), locationOf(simulation, worker),
                "the tick before the boundary is still the home phase");

        crossBoundary(simulation, WORK_START);
        assertEquals(PersonLocation.atWork(), locationOf(simulation, worker));

        crossBoundary(simulation, WORK_END - 1L);
        assertEquals(PersonLocation.atWork(), locationOf(simulation, worker),
                "the last tick of the work phase is still the work phase");

        crossBoundary(simulation, WORK_END);
        assertEquals(PersonLocation.atHome(fixture.household().id()), locationOf(simulation, worker));
    }

    /** A person at the settlement, with everything else satisfied, is put at work like anybody else. */
    @Test
    void aSettlementResidentWithAJobAndAHomeIsAlsoPutAtWork() {
        Fixture fixture = fixture();
        WorldSimulation simulation = fixture.simulation();

        assertEquals(PersonLocation.atSettlement(), locationOf(simulation, fixture.resident()));
        crossBoundary(simulation, WORK_START);

        assertEquals(PersonLocation.atWork(), locationOf(simulation, fixture.resident()));
    }

    /** One boundary changes exactly the location, and nothing else about the person or the world. */
    @Test
    void aCommuteChangesNothingButTheLocation() {
        Fixture fixture = fixture();
        WorldSimulation simulation = fixture.simulation();
        PersonId worker = fixture.worker();
        simulation.placePersonAtHome(worker, fixture.household().id());
        Person before = simulation.persons().find(worker).orElseThrow();
        long factsBefore = simulation.history().all().size();
        Building buildingBefore = simulation.buildings().find(fixture.workplace().id()).orElseThrow();
        Household householdBefore = simulation.householdOf(worker).orElseThrow();

        crossBoundary(simulation, WORK_START);
        Person after = simulation.persons().find(worker).orElseThrow();

        assertEquals(PersonLocation.atWork(), after.location());
        assertEquals(before.settlementId(), after.settlementId());
        assertEquals(householdBefore, simulation.householdOf(worker).orElseThrow(),
                "household membership is untouched");
        assertEquals(before.parents(), after.parents());
        assertEquals(before.canonicalSpouse(), after.canonicalSpouse());
        assertEquals(before.birthAt(), after.birthAt());
        assertEquals(before.occupation(), after.occupation(), "the occupation is not rewritten by a commute");
        assertEquals(factsBefore, simulation.history().all().size(),
                "walking to work is state, not a historical fact");
        assertEquals(buildingBefore, simulation.buildings().find(fixture.workplace().id()).orElseThrow(),
                "and no building's construction or projection moves");
    }

    /**
     * Every missing prerequisite is a reason to stay put, and each is checked on its own.
     *
     * <p>These are the cases where a routine that invented what it needed — a household, a home, a
     * job, a workplace — would look like a working city. It must not: each person below is missing
     * exactly one thing, and none of them may be at work.
     */
    @Test
    void aMissingPrerequisiteMeansNoRoutine() {
        Fixture base = fixture();
        Fixture noOccupation = fixture();
        noOccupation.simulation().clearOccupation(noOccupation.resident());

        Fixture noWorkplace = fixture();
        noWorkplace.simulation().assignOccupation(noWorkplace.resident(), Occupation.laborer());

        Fixture noHome = fixture();
        noHome.simulation().clearHouseholdHome(noHome.household().id());

        assertEquals(base.simulation().followsWorkRoutine(base.worker()), true,
                "the same fixture with nothing missing is eligible, or the cases below prove nothing");

        List<Subject> cases = List.of(
                new Subject("no occupation", noOccupation.simulation(), noOccupation.resident()),
                new Subject("no workplace", noWorkplace.simulation(), noWorkplace.resident()),
                new Subject("no home", noHome.simulation(), noHome.resident()),
                new Subject("no household", base.simulation(), base.homeless()));
        for (Subject subject : cases) {
            assertFalse(subject.simulation().followsWorkRoutine(subject.person()),
                    subject.label() + " is not eligible");
            crossBoundary(subject.simulation(), WORK_START);
            assertFalse(subject.simulation().locationOf(subject.person()).orElseThrow()
                            instanceof PersonLocation.AtWork,
                    subject.label() + " must not be at work at the work boundary");
        }
    }

    /** A worker is frozen where they died, and the routine never touches them again. */
    @Test
    void deathFreezesTheLocationAndTheRoutineLeavesACorpseAlone() {
        Fixture fixture = fixture();
        WorldSimulation simulation = fixture.simulation();
        PersonId worker = fixture.worker();
        simulation.placePersonAtHome(worker, fixture.household().id());
        crossBoundary(simulation, WORK_START);
        assertEquals(PersonLocation.atWork(), locationOf(simulation, worker));

        assertTrue(simulation.recordLogicalDeath(worker));
        assertEquals(PersonLocation.atWork(), locationOf(simulation, worker), "death preserves AT_WORK");

        crossBoundary(simulation, WORK_END);
        assertEquals(PersonLocation.atWork(), locationOf(simulation, worker),
                "and the work phase ending does not move a dead person home");
        crossBoundary(simulation, SimulationTime.TICKS_PER_DAY + WORK_START);
        assertEquals(PersonLocation.atWork(), locationOf(simulation, worker),
                "nor does the next day's work phase move them anywhere");
    }

    /**
     * A person at work whose household home is taken away is moved to the settlement, not left at
     * work.
     *
     * <p>They are at work, so nothing is semantically residing at the home and clearing it is legal.
     * At the work-end boundary they have nowhere to return to, and leaving them at work would keep a
     * location that no longer has the household reference behind it. Falling back to the settlement
     * is the one place the model can always justify.
     */
    @Test
    void aWorkerWhoseHomeIsTakenAwayIsMovedToTheSettlementRatherThanLeftAtWork() {
        Fixture fixture = fixture();
        WorldSimulation simulation = fixture.simulation();
        PersonId worker = fixture.worker();
        simulation.placePersonAtHome(worker, fixture.household().id());
        crossBoundary(simulation, WORK_START);
        assertEquals(PersonLocation.atWork(), locationOf(simulation, worker));

        simulation.clearHouseholdHome(fixture.household().id());
        assertFalse(simulation.followsWorkRoutine(worker), "with no home there is no routine to follow");

        crossBoundary(simulation, WORK_END);
        assertEquals(PersonLocation.atSettlement(), locationOf(simulation, worker));
    }

    /**
     * A person at work may not have the workplace taken away.
     *
     * <p>{@code AT_WORK} resolves through the occupation, so removing the workplace would leave a
     * location that names nothing. The operation is refused rather than relocating them, so no
     * occupation change ever silently moves a person — and once they are somewhere else, the same
     * change is allowed.
     */
    @Test
    void theWorkplaceCannotBeTakenFromAPersonWhoIsAtWork() {
        Fixture fixture = fixture();
        WorldSimulation simulation = fixture.simulation();
        PersonId worker = fixture.worker();
        simulation.placePersonAtWork(worker);

        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> simulation.clearOccupation(worker), "clearing the job of somebody at work is refused");
        assertTrue(refused.getMessage().contains("at work"), refused.getMessage());
        assertEquals(PersonLocation.atWork(), locationOf(simulation, worker));
        assertEquals(Occupation.craftsman(fixture.workplace().id()),
                simulation.occupationOf(worker).orElseThrow(), "and the occupation is unchanged");

        simulation.placePersonAtSettlement(worker);
        simulation.clearOccupation(worker);
        assertEquals(Occupation.unassigned(), simulation.occupationOf(worker).orElseThrow(),
                "a person who is not at work loses their workplace like anybody else");
    }

    /** An already-correct location is a no-op, and the batch reports having moved nobody. */
    @Test
    void aPersonAlreadyWhereThePhasePutsThemIsNotTouched() {
        Fixture fixture = fixture();
        WorldSimulation simulation = fixture.simulation();
        PersonId worker = fixture.worker();
        simulation.placePersonAtHome(worker, fixture.household().id());
        Person atHome = simulation.persons().find(worker).orElseThrow();

        assertEquals(atHome, simulation.placePersonAtHome(worker, fixture.household().id()),
                "a repeat of the current location is the no-op it always was");
        assertEquals(0, simulation.persons().relocateForRoutine(
                        List.of(new RoutineMove(worker, PersonLocation.atHome(fixture.household().id())))),
                "and a routine move to the location already held moves nobody");
        assertEquals(atHome, simulation.persons().find(worker).orElseThrow());
    }

    /**
     * Relocating a person ends their physical projection in the same commit.
     *
     * <p>This is the routine's authority, the same one logical death has: an entity must not be left
     * standing at the anchor the person has just left. The adapter discards the stale generation
     * through the existing lifecycle, and nothing physical is asked for to do it.
     */
    @Test
    void theRoutineEndsAStaleProjectionInsteadOfLeavingAnEntityBehind() {
        Fixture fixture = fixture();
        WorldSimulation simulation = fixture.simulation();
        PersonId worker = fixture.worker();
        simulation.placePersonAtHome(worker, fixture.household().id());
        simulation.materializePerson(worker);
        assertTrue(simulation.persons().find(worker).orElseThrow().projectionActive());

        crossBoundary(simulation, WORK_START);

        Person moved = simulation.persons().find(worker).orElseThrow();
        assertEquals(PersonLocation.atWork(), moved.location());
        assertFalse(moved.projectionActive(),
                "the projection generation is stale the moment the location changes");
        assertEquals(1L, moved.projectionEpoch(), "ending a generation does not consume an epoch");

        simulation.materializePerson(worker);
        assertEquals(2L, simulation.persons().find(worker).orElseThrow().projectionEpoch(),
                "and the next materialization gets the next generation, as any other person would");
    }

    /** Two worlds at the same ticks with the same records are in the same places, in the same order. */
    @Test
    void theRoutineIsDeterministicForTheSameTimeAndState() {
        Fixture first = fixture();
        Fixture second = fixture();
        for (long tick : List.of(WORK_START, WORK_END, SimulationTime.TICKS_PER_DAY + WORK_START)) {
            crossBoundary(first.simulation(), tick);
            crossBoundary(second.simulation(), tick);
        }

        assertEquals(idsAndLocations(first.simulation()), idsAndLocations(second.simulation()),
                "the same ticks reach the same people in the same order");
        assertEquals(save(first.simulation()), save(second.simulation()),
                "and the two worlds save identical documents");
    }

    /** A reload mid-phase needs no repair and the next boundary still happens exactly once. */
    @Test
    void aReloadMidPhaseKeepsTheLocationAndStillTransitionsAtTheNextBoundary() {
        Fixture fixture = fixture();
        WorldSimulation simulation = fixture.simulation();
        PersonId worker = fixture.worker();
        simulation.placePersonAtHome(worker, fixture.household().id());
        crossBoundary(simulation, WORK_START);
        assertEquals(PersonLocation.atWork(), locationOf(simulation, worker));

        WorldSimulation reloaded = reload(save(simulation));
        assertEquals(PersonLocation.atWork(), locationOf(reloaded, worker),
                "the save carries the current semantic location");
        assertEquals(fixture.workplace().anchor(), reloaded.locationAnchor(worker).orElseThrow(),
                "and the anchor still resolves through the workplace after a reload");

        crossBoundary(reloaded, WORK_END - 1L);
        assertEquals(PersonLocation.atWork(), locationOf(reloaded, worker));
        reloaded.tick();
        assertEquals(PersonLocation.atHome(fixture.household().id()), locationOf(reloaded, worker),
                "the boundary after a reload still moves them home, exactly once");
    }

    /** The anchor is the workplace building's, reached through the occupation and nothing else. */
    @Test
    void aWorkLocationResolvesToTheWorkplaceBuildingsAnchor() {
        Fixture fixture = fixture();
        WorldSimulation simulation = fixture.simulation();
        PersonId worker = fixture.worker();
        simulation.placePersonAtWork(worker);

        assertEquals(fixture.workplace().anchor(), simulation.locationAnchor(worker).orElseThrow(),
                "AT_WORK resolves person -> occupation -> workplace building -> anchor");
        assertEquals(PersonLocation.atWork(), simulation.locationOf(worker).orElseThrow(),
                "and resolving an anchor never rewrites the logical location");
        assertEquals(fixture.workplace().anchor(), simulation.materializationAnchor(worker).orElseThrow(),
                "a complete but unprojected workplace is materializable, as a home is");
    }

    /**
     * A workplace still constructing defers the physical person and nothing else.
     *
     * <p>The pair of anchors is the whole policy: the logical one exists from the moment the
     * occupation names the building, and the materializable one appears only when there is a
     * structure to stand on. Nothing here needs a chunk, and the logical location is the same
     * before and after.
     */
    @Test
    void anUnfinishedWorkplaceDefersOnlyThePhysicalPerson() {
        Fixture fixture = fixture(false);
        WorldSimulation simulation = fixture.simulation();
        PersonId worker = fixture.worker();
        simulation.placePersonAtWork(worker);

        assertEquals(fixture.workplace().anchor(), simulation.locationAnchor(worker).orElseThrow(),
                "the logical anchor is the building's whatever state that building is in");
        assertTrue(simulation.materializationAnchor(worker).isEmpty(),
                "but an unfinished workplace is not a place to stand yet");
        assertEquals(PersonLocation.atWork(), simulation.locationOf(worker).orElseThrow());

        simulation.buildings().advanceConstruction(Construction.DEFAULT_REQUIRED_WORK);
        assertEquals(fixture.workplace().anchor(), simulation.materializationAnchor(worker).orElseThrow(),
                "finishing it is the only thing that was missing");
        assertEquals(PersonLocation.atWork(), simulation.locationOf(worker).orElseThrow(),
                "and the logical location never moved to say so");
    }

    /**
     * The batch commit is a cohort commit, and it keeps the collection's two orderings.
     *
     * <p>It exists because the per-record rebuild is quadratic, which the measurement harness
     * records. What has to hold is that it is still the same collection afterwards: creation order
     * preserved, and each person appearing exactly once.
     */
    @Test
    void theBatchCommitMovesACohortAndPreservesCreationOrder() {
        Fixture fixture = fixture();
        WorldSimulation simulation = fixture.simulation();
        List<Person> cohort = simulation.persons().all().stream()
                .filter(person -> person.settlementId().equals(AQUILEIA)).toList();
        List<PersonId> everyone = simulation.persons().all().stream().map(Person::id).toList();
        for (Person person : cohort) {
            Household household = simulation.householdOf(person.id())
                    .orElseGet(() -> simulation.createHousehold(AQUILEIA));
            if (!household.isMember(person.id())) {
                simulation.addHouseholdMember(household.id(), person.id());
            }
            if (household.home().isEmpty()) {
                // One building is the home of at most one household, so a new household needs its
                // own; the point here is that every person is genuinely eligible to be at work.
                Building own = simulation.createBuilding(BuildingType.HALL, AQUILEIA,
                        WorldPosition.overworld(300, 300), 70);
                simulation.assignHouseholdHome(household.id(), own.id());
            }
            simulation.assignOccupation(person.id(), Occupation.laborer(fixture.workplace().id()));
        }
        assertTrue(cohort.size() > 1, "a cohort of one would prove nothing about a cohort commit");

        int moved = simulation.persons().relocateForRoutine(cohort.stream()
                .map(person -> new RoutineMove(person.id(), PersonLocation.atWork())).toList());

        assertEquals(cohort.size(), moved, "every member of the cohort was moved");
        assertEquals(everyone, simulation.persons().all().stream().map(Person::id).toList(),
                "creation order is unchanged by a cohort commit, and so is the rest of the world");
        assertEquals(cohort.size(), simulation.persons().all().stream()
                .filter(person -> person.location() instanceof PersonLocation.AtWork).count(),
                "and each member appears exactly once");
    }

    /** A batch naming a person who does not exist changes nothing and is refused. */
    @Test
    void theBatchCommitRefusesAnUnknownPersonWithoutChangingAnything() {
        Fixture fixture = fixture();
        WorldSimulation simulation = fixture.simulation();
        Person before = simulation.persons().find(fixture.worker()).orElseThrow();

        assertThrows(IllegalArgumentException.class, () -> simulation.persons().relocateForRoutine(
                        List.of(new RoutineMove(PersonId.of(999L), PersonLocation.atWork()))),
                "a move for a person this world does not hold is a caller bug");
        assertEquals(before, simulation.persons().find(fixture.worker()).orElseThrow());
    }

    /** A plan that moves nobody is not a mutation, and an empty one costs nothing. */
    @Test
    void anEmptyPlanIsNotAMutation() {
        Fixture fixture = fixture();
        WorldSimulation simulation = fixture.simulation();
        Person before = simulation.persons().find(fixture.worker()).orElseThrow();

        assertEquals(0, simulation.persons().relocateForRoutine(List.of()));
        assertEquals(before, simulation.persons().find(fixture.worker()).orElseThrow());
    }

    /**
     * Ticks inside a phase, and the day rollover, are not routine passes.
     *
     * <p>Two of the three passes a day are the boundaries; the third is midnight, where the phase
     * has not changed and there is nothing to decide. The observable property is that crossing a day
     * changes no record — and the phase memo is what makes that true by cost rather than by luck.
     */
    @Test
    void ticksInsideAPhaseAndTheDayRolloverChangeNothing() {
        Fixture fixture = fixture();
        WorldSimulation simulation = fixture.simulation();
        PersonId worker = fixture.worker();
        simulation.placePersonAtHome(worker, fixture.household().id());

        crossBoundary(simulation, WORK_START);
        Person atWork = simulation.persons().find(worker).orElseThrow();
        assertEquals(PersonLocation.atWork(), atWork.location());

        simulation.restoreTick(WORK_START + 4_000L);
        simulation.tick();
        simulation.restoreTick(WORK_END - 4_000L);
        simulation.tick();
        assertEquals(atWork, simulation.persons().find(worker).orElseThrow(),
                "ticks inside the work phase are not routine passes and change no record");

        crossBoundary(simulation, WORK_END);
        Person atHome = simulation.persons().find(worker).orElseThrow();
        crossBoundary(simulation, SimulationTime.TICKS_PER_DAY);
        assertEquals(atHome, simulation.persons().find(worker).orElseThrow(),
                "and midnight is not a boundary: the home phase simply continues");
        crossBoundary(simulation, SimulationTime.TICKS_PER_DAY + WORK_START);
        assertEquals(PersonLocation.atWork(), locationOf(simulation, worker),
                "so the next day's work phase is the next time anything happens");
    }

    /** The routine is an ordinary subsystem with its own id and cadence. */
    @Test
    void theRoutineIsASubsystemWithItsOwnIdAndCadence() {
        WorkRoutineSubsystem routine = new WorkRoutineSubsystem();
        assertEquals("work-routine", routine.id());
        assertEquals(8_000L, routine.intervalTicks());
        assertEquals(WorkRoutineSubsystem.INTERVAL_TICKS, routine.intervalTicks());
    }

    /**
     * Walks the clock onto exactly {@code boundary}.
     *
     * <p>{@code tick()} advances to {@code restoredTick + 1} and a subsystem runs on multiples of
     * its interval, so a test has to stand one tick below the boundary and step onto it. A real world
     * arrives there by ticking, which is why this is a helper and not three lines at each call site.
     */
    private static void crossBoundary(WorldSimulation simulation, long boundary) {
        simulation.restoreTick(boundary - 1L);
        simulation.tick();
    }

    private static PersonLocation locationOf(WorldSimulation simulation, PersonId id) {
        return simulation.locationOf(id).orElseThrow();
    }

    private static List<String> idsAndLocations(WorldSimulation simulation) {
        return simulation.persons().all().stream()
                .map(person -> person.id().value() + ":" + person.location().persistedId())
                .toList();
    }

    private static SimulationData save(WorldSimulation simulation) {
        return new SimulationData(SimulationData.CURRENT_VERSION, simulation.tickCount(), simulation.randomSeed(),
                simulation.settlements().all(), simulation.persons().all(), simulation.buildings().all(),
                simulation.households().all(), simulation.history().all());
    }

    private static WorldSimulation reload(SimulationData source) {
        SimulationData data = SimulationDataMigrations.migrate(source);
        return new WorldSimulation(new SimulationContext(SimulationTime.of(data.tick()), NO_WORLD,
                Settlements.restore(data.settlements()), WorldHistory.restore(data.history()),
                new SimulationRandom(data.seed()), Persons.restore(data.people()),
                Buildings.restore(data.buildings()), Households.restore(data.households())),
                List.of(new WorkRoutineSubsystem()));
    }

    private static Fixture fixture() {
        return fixture(true);
    }

    /** A fixture whose buildings are either finished or one work unit in. */
    private static Fixture fixture(boolean completeBuildings) {
        Settlements settlements = Settlements.restore(List.of(
                new Settlement(AQUILEIA, "Aquileia", SimulationTime.ZERO, WorldPosition.overworld(16, 16)),
                new Settlement(RAVENNA, "Ravenna", SimulationTime.ZERO, WorldPosition.overworld(-40, 200))));
        Building home = completeBuildings ? hall(1, AQUILEIA) : unfinishedHall(1L, AQUILEIA);
        Building workplace = completeBuildings ? hall(2, AQUILEIA) : unfinishedHall(2L, AQUILEIA);
        Households households = Households.restore(List.of(
                new Household(HouseholdId.of(1L), AQUILEIA, List.of(), Optional.of(home.id()))));
        WorldSimulation simulation = new WorldSimulation(new SimulationContext(SimulationTime.ZERO, NO_WORLD,
                settlements, WorldHistory.empty(), new SimulationRandom(SEED), Persons.empty(),
                Buildings.restore(List.of(home, workplace)), households),
                List.of(new WorkRoutineSubsystem()));
        HouseholdId home1 = HouseholdId.of(1L);
        simulation.addHouseholdMember(home1, simulation.createPerson("Lucia", AQUILEIA, Optional.empty()).id());
        simulation.addHouseholdMember(home1, simulation.createPerson("Marco", AQUILEIA, Optional.empty()).id());
        Person homeless = simulation.createPerson("Nia", AQUILEIA, Optional.empty());
        simulation.createPerson("Faraway", RAVENNA, Optional.empty());
        Household household = simulation.households().find(home1).orElseThrow();
        simulation.assignOccupation(homeless.id(), Occupation.laborer(home.id()));
        for (Person person : simulation.persons().all()) {
            if (household.isMember(person.id())) {
                simulation.assignOccupation(person.id(), Occupation.craftsman(workplace.id()));
            }
        }
        return new Fixture(simulation, PersonId.of(1L), PersonId.of(2L), homeless.id(), household, home,
                workplace);
    }

    /** A finished building: the fixture's default, so that materialization is not the thing tested. */
    private static Building hall(int id, SettlementId settlement) {
        return new Building(BuildingId.of(id), BuildingType.HALL, settlement,
                WorldPosition.overworld(100 * id, 200), 70,
                new Construction(Construction.DEFAULT_REQUIRED_WORK, Construction.DEFAULT_REQUIRED_WORK),
                BuildingProjection.notStarted());
    }

    /** The same building one work unit in, which is not a place to stand yet. */
    private static Building unfinishedHall(long id, SettlementId settlement) {
        return new Building(BuildingId.of(id), BuildingType.HALL, settlement,
                WorldPosition.overworld((int) (100L * id), 200), 70,
                new Construction(1L, 3L), BuildingProjection.notStarted());
    }

    /**
     * The fixture: one household with a home, a worker and a resident inside it, a homeless employed
     * person outside it, and one person in a second settlement.
     */
    private record Fixture(WorldSimulation simulation, PersonId resident, PersonId worker, PersonId homeless,
            Household household, Building home, Building workplace) {
    }

    /** One eligibility case, named so a failure says which prerequisite was missing. */
    private record Subject(String label, WorldSimulation simulation, PersonId person) {
    }
}
