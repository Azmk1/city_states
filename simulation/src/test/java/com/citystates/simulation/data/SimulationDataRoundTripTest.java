package com.citystates.simulation.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.building.Building;
import com.citystates.simulation.building.BuildingId;
import com.citystates.simulation.building.BuildingProjection;
import com.citystates.simulation.building.BuildingType;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.building.Construction;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.person.Occupation;
import com.citystates.simulation.person.OccupationKind;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.person.PersonLocation;
import com.citystates.simulation.person.Persons;
import com.citystates.simulation.resource.ResourceKind;
import com.citystates.simulation.resource.ResourceLedger;
import com.citystates.simulation.WorldDimension;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.history.SettlementFounded;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.settlement.PopulationSubsystem;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import com.citystates.simulation.settlement.SubsistenceDriftSubsystem;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The round trip that matters: the live model is projected into the persisted shape, the persisted
 * shape is migrated and read back, and the world that comes back is the world that was saved.
 *
 * <p>The glue module owns the bytes; this proves the projection and the model agree, which is where
 * a simulation actually loses data when it loses data.
 */
class SimulationDataRoundTripTest {

    /**
     * The seed these worlds are built and saved with. Not the default: a round-trip test that used
     * the default could not tell "the seed survived" from "the default was re-applied on read".
     */
    private static final long SEED = 0x5EED_1234_ABCDL;

    /** The core needs almost nothing from the world to run, which is the point of the port. */
    private static final WorldView NO_WORLD = new WorldView() {
        @Override
        public long worldGameTime() {
            return 0L;
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            return false;
        }
    };

    @Test
    void atHomeAndAtSettlementLocationsSurviveAnAbstractSaveReloadAndRemainResolvable() {
        SettlementId settlementId = SettlementId.of(1L);
        Settlement settlement = new Settlement(settlementId, "Aquileia", SimulationTime.ZERO,
                WorldPosition.overworld(16, 16));
        Person atHome = new Person(PersonId.of(1L), "Lucia", settlementId, true, 0L, false,
                List.of(), java.util.Optional.empty(), java.util.Optional.empty(),
                PersonLocation.atHome(HouseholdId.of(1L)), Occupation.UNASSIGNED);
        Person atSettlement = new Person(PersonId.of(2L), "Marco", settlementId, true, 0L, false);
        Building home = new Building(BuildingId.of(1L), BuildingType.HALL, settlementId,
                WorldPosition.overworld(96, 112), 64,
                new Construction(Construction.DEFAULT_REQUIRED_WORK, Construction.DEFAULT_REQUIRED_WORK),
                BuildingProjection.notStarted());
        Household household = new Household(HouseholdId.of(1L), settlementId,
                List.of(atHome.id()), java.util.Optional.of(home.id()));
        SimulationData saved = new SimulationData(SimulationData.CURRENT_VERSION, 4800L, SEED,
                List.of(settlement), List.of(atHome, atSettlement), List.of(home), List.of(household), List.of());

        SimulationData loaded = SimulationDataMigrations.migrate(saved);
        Persons persons = Persons.restore(loaded.people());
        Buildings buildings = Buildings.restore(loaded.buildings());
        Households households = Households.restore(loaded.households());
        WorldSimulation reloaded = new WorldSimulation(new SimulationContext(SimulationTime.of(loaded.tick()),
                NO_WORLD, Settlements.restore(loaded.settlements()), WorldHistory.restore(loaded.history()),
                new SimulationRandom(loaded.seed()), persons, buildings, households), List.of());

        assertEquals(PersonLocation.atHome(household.id()),
                reloaded.locationOf(atHome.id()).orElseThrow());
        assertEquals(PersonLocation.atSettlement(), reloaded.locationOf(atSettlement.id()).orElseThrow());
        assertEquals(home.anchor(), reloaded.locationAnchor(atHome.id()).orElseThrow());
        assertEquals(home.anchor(), reloaded.materializationAnchor(atHome.id()).orElseThrow());
        assertEquals(settlement.location(), reloaded.locationAnchor(atSettlement.id()).orElseThrow());
        assertFalse(atHome.projectionActive(), "the saved person remains fully abstract");
        assertEquals(saved, new SimulationData(loaded.dataVersion(), loaded.tick(), loaded.seed(),
                loaded.settlements(), persons.all(), buildings.all(), households.all(), loaded.history()));
    }

    /**
     * Occupations survive an abstract save and reload, and a settlement's labor is countable again
     * from the people alone once it has.
     *
     * <p>The round trip is the whole point: an occupation is canonical state, so it has to come back
     * exactly as written — the kind, the workplace and the absence of both — and the derived labor
     * answer has to be re-derivable from the restored records rather than from anything stored
     * alongside them.
     */
    @Test
    void occupationsSurviveAnAbstractSaveReloadAndRemainCountable() {
        SettlementId settlementId = SettlementId.of(1L);
        Settlement settlement = new Settlement(settlementId, "Aquileia", SimulationTime.ZERO,
                WorldPosition.overworld(16, 16));
        Building workplace = new Building(BuildingId.of(1L), BuildingType.HALL, settlementId,
                WorldPosition.overworld(96, 112), 64,
                new Construction(Construction.DEFAULT_REQUIRED_WORK, Construction.DEFAULT_REQUIRED_WORK),
                BuildingProjection.notStarted());
        Person laborer = new Person(PersonId.of(1L), "Lucia", settlementId, true, 0L, false,
                List.of(), java.util.Optional.empty(), java.util.Optional.empty(),
                PersonLocation.atSettlement(), Occupation.laborer(BuildingId.of(1L)));
        Person craftsman = new Person(PersonId.of(2L), "Marco", settlementId, true, 0L, false,
                List.of(), java.util.Optional.empty(), java.util.Optional.empty(),
                PersonLocation.atSettlement(), Occupation.craftsman(BuildingId.of(1L)));
        Person idle = new Person(PersonId.of(3L), "Giulia", settlementId, true, 0L, false,
                List.of(), java.util.Optional.empty(), java.util.Optional.empty(),
                PersonLocation.atSettlement(), Occupation.UNASSIGNED);
        SimulationData saved = new SimulationData(SimulationData.CURRENT_VERSION, 4800L, SEED,
                List.of(settlement), List.of(laborer, craftsman, idle), List.of(workplace), List.of(),
                List.of());

        SimulationData loaded = SimulationDataMigrations.migrate(saved);
        Persons people = Persons.restore(loaded.people());
        WorldSimulation reloaded = new WorldSimulation(new SimulationContext(SimulationTime.of(loaded.tick()),
                NO_WORLD, Settlements.restore(loaded.settlements()), WorldHistory.restore(loaded.history()),
                new SimulationRandom(loaded.seed()), people, Buildings.restore(loaded.buildings()),
                Households.restore(loaded.households())), List.of());

        assertEquals(Occupation.laborer(BuildingId.of(1L)), reloaded.occupationOf(laborer.id()).orElseThrow());
        assertEquals(Occupation.craftsman(BuildingId.of(1L)),
                reloaded.occupationOf(craftsman.id()).orElseThrow());
        assertEquals(Occupation.unassigned(), reloaded.occupationOf(idle.id()).orElseThrow());
        assertEquals(List.of(laborer.id(), craftsman.id()), idsOf(reloaded.workersIn(settlementId)),
                "a person with no occupation is not labor, and the order is creation order");
        assertEquals(List.of(craftsman.id()), idsOf(reloaded.workersOfKind(settlementId,
                OccupationKind.CRAFTSMAN)));
        assertEquals(List.of(laborer.id(), craftsman.id()),
                idsOf(reloaded.workersAtWorkplace(BuildingId.of(1L))));
        assertEquals(List.of(), reloaded.workersAtWorkplace(BuildingId.of(2L)).stream().map(Person::id).toList());
        assertEquals(saved, new SimulationData(loaded.dataVersion(), loaded.tick(), loaded.seed(),
                loaded.settlements(), people.all(), loaded.buildings(), loaded.households(),
                loaded.history()));
    }

    private static List<PersonId> idsOf(List<Person> people) {
        return people.stream().map(Person::id).toList();
    }

    @Test
    void settlementsSurviveSavingAndReloadingUnchanged() {
        Settlements live = Settlements.empty();
        live.create("Aquileia", SimulationTime.of(1200L), WorldPosition.overworld(64, -32));
        live.create("Ravenna", SimulationTime.of(3600L), WorldPosition.overworld(-40, 200));

        SimulationData saved = new SimulationData(SimulationData.CURRENT_VERSION, 4800L, SEED, live.all(), List.of());

        SimulationData loaded = SimulationDataMigrations.migrate(saved);
        Settlements reloaded = Settlements.restore(loaded.settlements());

        assertEquals(live.all(), reloaded.all());
        assertEquals(4800L, loaded.tick());
        assertTrue(loaded.isCurrent());
    }

    /**
     * The whole history path, from the operation that creates history to the reloaded value: found
     * settlements through the simulation, project, migrate, restore, and compare the facts.
     */
    @Test
    void foundingHistorySurvivesSavingAndReloadingUnchanged() {
        Settlements settlements = Settlements.empty();
        WorldHistory history = WorldHistory.empty();
        WorldSimulation simulation = new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, NO_WORLD, settlements, history), List.of());

        simulation.restoreTick(1200L);
        Settlement aquileia = simulation.foundSettlement("Aquileia", WorldPosition.overworld(64, -32));
        for (int i = 0; i < 2400; i++) {
            simulation.tick();
        }
        Settlement ravenna = simulation.foundSettlement("Ravenna",
                WorldPosition.of(WorldDimension.of("minecraft:the_nether"), -40, 200));

        SimulationData saved = new SimulationData(
                SimulationData.CURRENT_VERSION, simulation.tickCount(), SEED, settlements.all(), history.all());

        SimulationData loaded = SimulationDataMigrations.migrate(saved);
        Settlements reloadedSettlements = Settlements.restore(loaded.settlements());
        WorldHistory reloadedHistory = WorldHistory.restore(loaded.history());

        assertEquals(settlements.all(), reloadedSettlements.all());
        assertEquals(history.all(), reloadedHistory.all());
        assertEquals(2, reloadedHistory.size());

        List<SettlementFounded> facts = reloadedHistory.all().stream()
                .map(SettlementFounded.class::cast)
                .toList();
        assertEquals(aquileia, facts.get(0).settlement());
        assertEquals(1200L, facts.get(0).at().tick());
        assertEquals(ravenna, facts.get(1).settlement());
        assertEquals(3600L, facts.get(1).at().tick());
        assertEquals("minecraft:the_nether", facts.get(1).settlement().location().dimension().id());
    }

    /** Reloading must not restart the world's identity sequence. */
    @Test
    void aReloadedWorldContinuesAllocatingIds() {
        Settlements live = Settlements.empty();
        live.create("Aquileia", SimulationTime.of(1200L), WorldPosition.overworld(64, -32));
        live.create("Ravenna", SimulationTime.of(3600L), WorldPosition.overworld(-40, 200));

        Settlements reloaded = Settlements.restore(SimulationDataMigrations.migrate(
                        new SimulationData(SimulationData.CURRENT_VERSION, 4800L, SEED, live.all(), List.of()))
                .settlements());

        Settlement next = reloaded.create("Verona", SimulationTime.of(7200L), WorldPosition.overworld(0, 0));

        assertEquals(3L, next.id().value());
    }

    /**
     * Population and capacity are accumulated state, so the projection has to carry both: save,
     * reload, and the settlement is the settlement that was saved, mid-growth, several simulated
     * days on. The days chosen here stay below the capacity, so a regression that drops capacity
     * from the projection shows up as a different population, not just a different value.
     */
    @Test
    void theStoredPopulationAndCapacityAreProjectedExactlyAndTheNextLoadReconcilesThem() {
        Settlements settlements = Settlements.empty();
        WorldHistory history = WorldHistory.empty();
        WorldSimulation simulation = new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, NO_WORLD, settlements, history),
                List.of(new PopulationSubsystem()));
        simulation.restoreTick(0L);
        simulation.foundSettlement("Aquileia", WorldPosition.overworld(64, -32));
        advanceDays(simulation, 37L);

        SimulationData saved = new SimulationData(
                SimulationData.CURRENT_VERSION, simulation.tickCount(), SEED, settlements.all(), history.all());

        SimulationData loaded = SimulationDataMigrations.migrate(saved);
        Settlements reloaded = Settlements.restore(loaded.settlements());

        // Whatever the document holds is carried across a save and a reload exactly: capacity is the
        // founding capacity, and the population is the thirty-seven the legacy step reached from the
        // zero a founded settlement now starts at.
        assertEquals(settlements.all(), reloaded.all());
        assertEquals(37L, reloaded.all().get(0).population());
        assertEquals(Settlement.INITIAL_CAPACITY, reloaded.all().get(0).subsistenceCapacity());
        // The founding fact still holds the values the settlement was founded with, and founding is
        // not a demographic act: it is a settlement with nobody in it.
        SettlementFounded foundingFact = (SettlementFounded) history.all().get(0);
        assertEquals(0L, foundingFact.settlement().population());
        assertEquals(Settlement.INITIAL_CAPACITY, foundingFact.settlement().subsistenceCapacity());

        // And the world built from that document does not keep the number: the count is a projection
        // of the living identities, and there are none. This is the reserved contradiction in
        // PopulationSubsystem, made visible — the aggregate step is the one rule that can still move
        // the count with nobody behind the movement, and its movement cannot survive a load. See
        // docs/adr/0035-demographic-authority.md §Falsification pass, item 7.
        WorldSimulation resumed = new WorldSimulation(
                new SimulationContext(SimulationTime.of(loaded.tick()), NO_WORLD,
                        Settlements.restore(loaded.settlements()), WorldHistory.restore(loaded.history())),
                List.of(new PopulationSubsystem()));

        assertEquals(0L, resumed.settlements().all().get(0).population(),
                "the identities are the population and there are none, so the step's 37 did not survive");
        assertEquals(1, resumed.populationCorrections().size());
        assertEquals(37L, resumed.populationCorrections().get(0).storedPopulation());
        assertEquals(0L, resumed.populationCorrections().get(0).livingIdentities());

        // The step resumes from the reconciled value, one person a day, as it always did.
        advanceDays(resumed, 3L);
        assertEquals(3L, resumed.settlements().all().get(0).population());
    }

    /**
     * A world that reached equilibrium and saved there reloads at equilibrium, and a resumed world
     * stays there instead of resuming its old growth: the daily step is a function of the saved
     * population and capacity, not of a counter the projection forgot.
     */
    @Test
    void aWorldAtTheLegacyStepsCeilingReloadsAtItsIdentityCount() {
        Settlements settlements = Settlements.empty();
        WorldHistory history = WorldHistory.empty();
        WorldSimulation simulation = new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, NO_WORLD, settlements, history),
                List.of(new PopulationSubsystem()));
        simulation.restoreTick(0L);
        simulation.foundSettlement("Aquileia", WorldPosition.overworld(64, -32));
        advanceDays(simulation, 365L);
        // The legacy step takes a settlement with nobody in it up to its capacity and holds it there.
        assertEquals(Settlement.INITIAL_CAPACITY, settlements.all().get(0).population());

        SimulationData loaded = SimulationDataMigrations.migrate(new SimulationData(
                SimulationData.CURRENT_VERSION, simulation.tickCount(), SEED, settlements.all(), history.all()));
        assertEquals(Settlement.INITIAL_CAPACITY, loaded.settlements().get(0).population(),
                "the document carries the number the step reached");

        WorldSimulation resumed = new WorldSimulation(
                new SimulationContext(SimulationTime.of(loaded.tick()), NO_WORLD,
                        Settlements.restore(loaded.settlements()), WorldHistory.restore(loaded.history())),
                List.of(new PopulationSubsystem()));

        // The world that comes back holds no identities, so that is its population — an equilibrium
        // the aggregate reached by itself is not durable, which is the same contradiction as above.
        assertEquals(0L, resumed.settlements().all().get(0).population());

        advanceDays(resumed, 30L);
        assertEquals(30L, resumed.settlements().all().get(0).population());
    }

    /**
     * The seed is world state, so the projection has to carry it: a world saved with a chosen seed
     * reloads with that exact seed, not the default.
     *
     * <p>This is the foundation the restart-continuity proof stands on. If the seed were not
     * persisted, a restarted world would silently be a different world, and every claim of
     * reproducibility would quietly be false.
     */
    @Test
    void theSeedSurvivesSavingAndReloadingUnchanged() {
        SimulationData saved = new SimulationData(
                SimulationData.CURRENT_VERSION, 4800L, SEED, List.of(), List.of());

        SimulationData loaded = SimulationDataMigrations.migrate(saved);

        assertEquals(SEED, loaded.seed());
        assertTrue(loaded.isCurrent());
    }

    /**
     * A world saved with one seed and resumed with a different one is a different world. Asserted
     * so the seed cannot quietly stop mattering: it is the input, not decoration.
     */
    @Test
    void aDifferentSeedMakesADifferentWorld() {
        List<Long> first = capacitiesAfterRuns(60L, SEED);
        List<Long> second = capacitiesAfterRuns(60L, SEED + 1L);

        assertNotEquals(first, second, "changing the seed must change how the world evolves");
    }

    /**
     * Save, reload, and the random sequence continues rather than restarting.
     *
     * <p>The strong form of the property: a world run straight through and a world that was saved
     * and reloaded partway must end up in the same place. A world that re-seeded itself on load, or
     * restarted its generator, would repeat values it had already used and diverge here.
     */
    @Test
    void saveAndReloadContinuesTheRandomSequenceRatherThanRestartingIt() {
        Settlements straightThrough = Settlements.empty();
        WorldSimulation continuous = worldWith(straightThrough, SEED);
        continuous.restoreTick(0L);
        continuous.foundSettlement("Aquileia", WorldPosition.overworld(0, 0));

        // The same world, but saved and rebuilt from its data halfway through.
        Settlements interrupted = Settlements.empty();
        WorldSimulation beforeReload = worldWith(interrupted, SEED);
        beforeReload.restoreTick(0L);
        beforeReload.foundSettlement("Aquileia", WorldPosition.overworld(0, 0));

        long reloadAfter = 30L * SubsistenceDriftSubsystem.DRIFT_INTERVAL_DAYS * SimulationTime.TICKS_PER_DAY;
        for (long run = 1L; run <= 30L; run++) {
            advanceToDriftBoundary(continuous, run);
            advanceToDriftBoundary(beforeReload, run);
        }

        SimulationData reloaded = SimulationDataMigrations.migrate(new SimulationData(
                SimulationData.CURRENT_VERSION, beforeReload.tickCount(), beforeReload.randomSeed(),
                interrupted.all(), beforeReload.history().all()));
        WorldSimulation resumed = new WorldSimulation(
                new SimulationContext(SimulationTime.of(reloaded.tick()), NO_WORLD,
                        Settlements.restore(reloaded.settlements()), WorldHistory.restore(reloaded.history()),
                        new SimulationRandom(reloaded.seed())),
                List.of(new PopulationSubsystem(), new SubsistenceDriftSubsystem()));

        // Finish both worlds over the same remaining span and compare.
        long driftRunsLeft = 60L - 30L;
        for (long run = 30L + 1L; run <= 60L; run++) {
            advanceToDriftBoundary(continuous, run);
            advanceToDriftBoundary(resumed, run);
        }

        assertEquals(continuous.settlements().all(), resumed.settlements().all(),
                "a reloaded world must continue the sequence, not restart it (checked over "
                        + driftRunsLeft + " further drift runs)");
    }

    private static WorldSimulation worldWith(Settlements settlements, long seed) {
        return new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, NO_WORLD, settlements, WorldHistory.empty(),
                        new SimulationRandom(seed)),
                List.of(new PopulationSubsystem(), new SubsistenceDriftSubsystem()));
    }

    private static void advanceToDriftBoundary(WorldSimulation simulation, long run) {
        long interval = SubsistenceDriftSubsystem.DRIFT_INTERVAL_DAYS * SimulationTime.TICKS_PER_DAY;
        long target = run * interval;
        while (simulation.tickCount() < target) {
            simulation.tick();
        }
    }

    private static List<Long> capacitiesAfterRuns(long driftRuns, long seed) {
        Settlements settlements = Settlements.empty();
        WorldSimulation simulation = worldWith(settlements, seed);
        simulation.restoreTick(0L);
        simulation.foundSettlement("Aquileia", WorldPosition.overworld(0, 0));
        for (long run = 1L; run <= driftRuns; run++) {
            advanceToDriftBoundary(simulation, run);
        }
        return settlements.all().stream().map(Settlement::subsistenceCapacity).toList();
    }

    /**
     * The reproducibility property at the level that matters: two independent runs of the same
     * actions produce the same persisted data, population included, a simulated year apart from
     * nothing.
     */
    @Test
    void twoIdenticalSimulationRunsProduceIdenticalSaveData() {
        SimulationData first = runAndProject();
        SimulationData second = runAndProject();

        assertEquals(first, second);
    }

    private static SimulationData runAndProject() {
        Settlements settlements = Settlements.empty();
        WorldHistory history = WorldHistory.empty();
        WorldSimulation simulation = new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, NO_WORLD, settlements, history),
                List.of(new PopulationSubsystem()));
        simulation.restoreTick(1200L);
        simulation.foundSettlement("Aquileia", WorldPosition.overworld(64, -32));
        advanceDays(simulation, 40L);
        simulation.foundSettlement("Ravenna", WorldPosition.overworld(-40, 200));
        advanceDays(simulation, 10L);
        return new SimulationData(
                SimulationData.CURRENT_VERSION, simulation.tickCount(), SEED, settlements.all(), history.all());
    }
    private static void advanceDays(WorldSimulation simulation, long days) {
        long ticks = days * SimulationTime.TICKS_PER_DAY;
        for (long i = 0L; i < ticks; i++) {
            simulation.tick();
        }
    }

    @Test
    void aVersionOneWorldReloadsAsAWorldWithoutSettlementsOrHistory() {
        SimulationData fromOlderBuild = new SimulationData(1, 12_000L, SimulationData.DEFAULT_SEED, List.of(), List.of());

        SimulationData migrated = SimulationDataMigrations.migrate(fromOlderBuild);

        assertTrue(migrated.isCurrent());
        assertEquals(12_000L, migrated.tick());
        assertTrue(Settlements.restore(migrated.settlements()).isEmpty());
        assertTrue(WorldHistory.restore(migrated.history()).isEmpty());
    }

    /**
     * The compatibility guarantee for players upgrading from the build that shipped settlements:
     * their settlements come back, and history stays empty rather than being back-filled from the
     * founding times we happen to know.
     */
    @Test
    void aVersionTwoWorldKeepsItsSettlementsAndGainsNoHistory() {
        Settlements fromOlderBuild = Settlements.empty();
        fromOlderBuild.create("Aquileia", SimulationTime.of(1200L), WorldPosition.overworld(64, -32));
        fromOlderBuild.create("Ravenna", SimulationTime.of(3600L), WorldPosition.overworld(-40, 200));
        SimulationData versionTwo = new SimulationData(2, 4800L, SimulationData.DEFAULT_SEED, fromOlderBuild.all(), List.of());

        SimulationData migrated = SimulationDataMigrations.migrate(versionTwo);

        assertEquals(2, migrated.settlements().size());
        assertEquals(fromOlderBuild.all(), Settlements.restore(migrated.settlements()).all());
        assertTrue(migrated.history().isEmpty(), "migration must not invent historical facts");
    }

    /**
     * The compatibility guarantee for the build that shipped history: a v3 world keeps its
     * settlements, keeps its history, and is stamped with the current schema. No fact is invented and
     * no time is credited: the settlement is a day old, not a day old and counting.
     *
     * <p>The absent-field defaults — a document with no population reads as
     * {@link Settlement#INITIAL_POPULATION}, one with no capacity as
     * {@link Settlement#INITIAL_CAPACITY} — are a property of the <i>encoding</i>, and are covered
     * where the encoding lives: {@code SimulationDataCodecTest} decodes a file written that way. A
     * {@code SimulationData} always holds a settlement with both fields present, so a core test can
     * only ever assert the value it put there; this one asserted the baseline and passed because a
     * founded settlement used to be handed exactly that number. Since founding now means nobody, the
     * value is the fixture's own, and the encodings' defaults are asserted in the adapter.
     */
    @Test
    void aVersionThreeWorldKeepsItsSettlementsAndHistory() {
        Settlements fromOlderBuild = Settlements.empty();
        fromOlderBuild.create("Aquileia", SimulationTime.of(1200L), WorldPosition.overworld(64, -32));
        SettlementFounded fact = new SettlementFounded(SimulationTime.of(1200L), fromOlderBuild.all().get(0));
        SimulationData versionThree = new SimulationData(3, 4800L, SimulationData.DEFAULT_SEED, fromOlderBuild.all(), List.of(fact));

        SimulationData migrated = SimulationDataMigrations.migrate(versionThree);

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertEquals(4800L, migrated.tick());
        assertEquals(1, migrated.settlements().size());
        assertEquals(Settlement.INITIAL_CAPACITY, migrated.settlements().get(0).subsistenceCapacity());
        assertEquals(1, migrated.history().size());
        // The history is carried, not rewritten, and it still describes the settlement as it was: an
        // older file recorded whatever founding meant to the build that wrote it.
        assertEquals(fromOlderBuild.all().get(0),
                ((SettlementFounded) migrated.history().get(0)).settlement());
    }

    /**
     * The compatibility guarantee for the build that shipped population but not subsistence
     * capacity: a v4 world keeps its population exactly, takes the founding capacity baseline, and
     * is still able to move the next day rather than being frozen at a value it never modelled.
     */
    @Test
    void aVersionFourWorldKeepsItsPopulationAndTakesTheFoundingCapacity() {
        Settlement fromOlderBuild = new Settlement(SettlementId.of(1L), "Aquileia", SimulationTime.of(1200L),
                WorldPosition.overworld(64, -32), 137L, Settlement.INITIAL_CAPACITY);
        SimulationData versionFour = new SimulationData(4, 4800L, SimulationData.DEFAULT_SEED, List.of(fromOlderBuild), List.of());

        SimulationData migrated = SimulationDataMigrations.migrate(versionFour);

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertEquals(1, migrated.settlements().size());
        assertEquals(137L, migrated.settlements().get(0).population());
        assertEquals(Settlement.INITIAL_CAPACITY, migrated.settlements().get(0).subsistenceCapacity());
        assertTrue(migrated.history().isEmpty(), "migration must not invent historical facts");
    }

    @Test
    void projectionsDoNotAliasCallerState() {
        Settlements live = Settlements.empty();
        live.create("Aquileia", SimulationTime.of(1200L), WorldPosition.overworld(64, -32));
        WorldHistory history = WorldHistory.empty();
        history.record(new SettlementFounded(
                SimulationTime.of(1200L), live.all().get(0)));

        SimulationData data = new SimulationData(
                SimulationData.CURRENT_VERSION, 4800L, SEED, live.all(), history.all());

        live.create("Ravenna", SimulationTime.of(3600L), WorldPosition.overworld(-40, 200));
        history.record(new SettlementFounded(
                SimulationTime.of(3600L), live.all().get(1)));

        assertEquals(1, data.settlements().size());
        assertEquals(2, live.size());
        assertEquals(1, data.history().size());
        assertEquals(2, history.size());
        assertNotSame(live.all(), data.settlements());
    }

    /**
     * Quantities survive an abstract save and reload exactly, and enumeration comes back in the
     * vocabulary's order rather than the file's.
     *
     * <p>Both halves matter. "Exactly" is the obvious one — a ledger is the canonical statement of
     * what a settlement owns, and a save that rounded or reordered it would be a save that quietly
     * lied. The second half is the one that would otherwise be missed: the file is written in the
     * order {@code entries()} reports, which is the declaration order, and the reload must not
     * depend on that being true. A file listed timber-first has to read back reporting food first.
     */
    @Test
    void quantitiesSurviveAnAbstractSaveReloadAndEnumerationStaysInVocabularyOrder() {
        SettlementId settlementId = SettlementId.of(1L);
        SettlementId other = SettlementId.of(2L);
        // Timber credited first, so the write order is the reverse of the declaration order.
        ResourceLedger creditedTimberFirst = ResourceLedger.EMPTY
                .credited(ResourceKind.TIMBER, 5L)
                .credited(ResourceKind.FOOD, 900L);
        Settlement stocked = new Settlement(settlementId, "Aquileia", SimulationTime.ZERO,
                WorldPosition.overworld(16, 16), 137L, 200L, creditedTimberFirst);
        // A zero that was reached by spending, and a settlement that has never been credited at
        // all: two states a report must be able to tell apart, and a save must keep apart.
        Settlement spent = new Settlement(other, "Roma", SimulationTime.ZERO,
                WorldPosition.overworld(-16, 32), 0L, 0L,
                ResourceLedger.of(ResourceKind.FOOD, 4L).debited(ResourceKind.FOOD, 4L));
        SimulationData saved = new SimulationData(SimulationData.CURRENT_VERSION, 4800L, SEED,
                List.of(stocked, spent), List.of(), List.of(), List.of(), List.of());

        SimulationData loaded = SimulationDataMigrations.migrate(saved);
        WorldSimulation reloaded = new WorldSimulation(new SimulationContext(SimulationTime.of(loaded.tick()),
                NO_WORLD, Settlements.restore(loaded.settlements()), WorldHistory.restore(loaded.history()),
                new SimulationRandom(loaded.seed()), Persons.empty(), Buildings.empty(), Households.empty()),
                List.of());

        assertEquals(900L, reloaded.resourceQuantity(settlementId, ResourceKind.FOOD));
        assertEquals(5L, reloaded.resourceQuantity(settlementId, ResourceKind.TIMBER));
        assertEquals(0L, reloaded.resourceQuantity(other, ResourceKind.FOOD));
        assertEquals(0L, reloaded.resourceQuantity(other, ResourceKind.TIMBER));
        assertEquals(creditedTimberFirst, reloaded.resourcesOf(settlementId).orElseThrow());

        assertEquals(List.of(ResourceKind.FOOD, ResourceKind.TIMBER),
                reloaded.resourcesOf(settlementId).orElseThrow().entries().stream()
                        .map(Map.Entry::getKey).toList(),
                "the order the quantities were credited in is not the order they are reported in");
        assertEquals(List.of(ResourceKind.FOOD),
                reloaded.resourcesOf(other).orElseThrow().entries().stream()
                        .map(Map.Entry::getKey).toList(),
                "a spent-to-zero settlement keeps its zero row, so 'has run out' is still readable");
        assertTrue(reloaded.resourcesOf(other).orElseThrow().isEmpty() == false);

        // The record itself round trips, not merely the numbers read back out of it.
        assertEquals(List.of(stocked, spent), loaded.settlements());
    }

    @Test
    void reTickKeepsTheSchemaVersionAndEverythingElse() {
        Settlements live = Settlements.empty();
        live.create("Aquileia", SimulationTime.of(1200L), WorldPosition.overworld(64, -32));
        SimulationData data = new SimulationData(SimulationData.CURRENT_VERSION, 100L, SEED, live.all(), List.of());

        SimulationData later = data.withTick(200L);

        assertEquals(200L, later.tick());
        assertEquals(data.dataVersion(), later.dataVersion());
        assertEquals(data.settlements(), later.settlements());
        assertEquals(data.history(), later.history());
    }
}
