package com.citystates.simulation.person;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.data.SimulationDataMigrations;
import com.citystates.simulation.history.PersonDied;
import com.citystates.simulation.history.SettlementFounded;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.settlement.PopulationSubsystem;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import com.citystates.simulation.settlement.SubsistenceDriftSubsystem;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

/**
 * Temporal identity in the pure model: a known birth is a point on the clock, an age is a
 * subtraction, and nobody is ever rewritten to become older.
 */
class TemporalIdentityTest {

    private static final SettlementId AQUILEIA = SettlementId.of(1L);

    private static final WorldView NO_WORLD = new WorldView() {
        @Override
        public long worldGameTime() {
            throw new AssertionError("temporal identity must not read game time");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("temporal identity must not inspect or load chunks");
        }
    };

    @Test
    void aKnownBirthTimeSurvivesSaveAndReloadExactly() {
        WorldSimulation simulation = worldWith(List.of(person(1L, knownBirth(400L))), 1_000L);
        PersonId id = PersonId.of(1L);

        assertEquals(Optional.of(SimulationTime.of(400L)), simulation.persons().find(id).orElseThrow().birthAt());
        assertEquals(OptionalLong.of(600L), simulation.lifetimeAt(id, SimulationTime.of(1_000L)));

        WorldSimulation reloaded = reload(simulation);

        assertEquals(Optional.of(SimulationTime.of(400L)),
                reloaded.persons().find(id).orElseThrow().birthAt());
        assertEquals(OptionalLong.of(600L), reloaded.lifetimeAt(id, SimulationTime.of(1_000L)));
        assertEquals(simulation.persons().all(), reloaded.persons().all());
    }

    @Test
    void aLegacyWorldMigratesWithUnknownBirthTimeAndNeverFabricatesOne() {
        Person legacy = new Person(PersonId.of(1L), "Legacy", AQUILEIA, true, 0L, false);
        List<Settlement> settlements = List.of(settlement());
        SimulationData versionTwelve = new SimulationData(12, 5_000L, 42L, settlements, List.of(legacy),
                List.of(), List.of(), List.of());

        SimulationData migrated = SimulationDataMigrations.migrate(versionTwelve);

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertEquals(settlements, migrated.settlements(), "a migration touches nothing else");
        assertEquals(Optional.empty(), migrated.people().get(0).birthAt(),
                "an unrecorded birth stays unrecorded; the world start is not a birth");

        WorldSimulation world = worldWith(migrated.people(), migrated.tick());
        PersonId id = PersonId.of(1L);
        assertEquals(OptionalLong.empty(), world.lifetimeAt(id, SimulationTime.of(5_000L)));

        advance(world, 240_000L);

        assertTrue(world.persons().find(id).orElseThrow().birthAt().isEmpty(),
                "unknown birth stays unknown as the clock moves");
        assertEquals(OptionalLong.empty(), world.lifetimeAt(id, SimulationTime.of(245_000L)));
    }

    @Test
    void elapsedLifetimeChangesOnlyBecauseTimeMovedAndNothingRewritesThePerson() {
        WorldSimulation simulation = worldWith(List.of(person(1L, knownBirth(400L))), 1_000L);
        PersonId id = PersonId.of(1L);
        Person before = simulation.persons().find(id).orElseThrow();

        assertEquals(OptionalLong.of(0L), simulation.lifetimeAt(id, SimulationTime.of(400L)));
        long atOneThousand = simulation.lifetimeAt(id, SimulationTime.of(1_000L)).orElseThrow();

        advance(simulation, 500L);

        assertSame(before, simulation.persons().find(id).orElseThrow(),
                "the clock moved 500 ticks; the person was not rewritten to be older");
        assertEquals(atOneThousand + 500L,
                simulation.lifetimeAt(id, SimulationTime.of(1_500L)).orElseThrow());
        assertTrue(simulation.lifetimeAt(id, SimulationTime.of(2_000L)).orElseThrow()
                > simulation.lifetimeAt(id, SimulationTime.of(1_500L)).orElseThrow(),
                "elapsed lifetime is monotonic in the time asked about");
    }

    /**
     * The focused invariant the slice exists for: advancing a very large population performs no
     * per-person work at all. Every person is the same instance afterwards — there is no aging pass,
     * because an age is never stored.
     */
    @Test
    void advancingAVeryLargePopulationDoesNoAgingWork() {
        int size = 20_000;
        long ticks = 2L * SimulationTime.TICKS_PER_DAY + 7L;
        long startTick = 2_000L;
        WorldSimulation simulation = worldWith(population(size, 1_000L), startTick,
                List.of(new PopulationSubsystem(), new SubsistenceDriftSubsystem()));
        PersonId id = PersonId.of(1L);
        List<Person> before = simulation.persons().all();
        long elapsedBefore = simulation.lifetimeAt(id, SimulationTime.of(startTick)).orElseThrow();

        advance(simulation, ticks);

        List<Person> after = simulation.persons().all();
        assertEquals(before.size(), after.size());
        for (int i = 0; i < before.size(); i++) {
            assertSame(before.get(i), after.get(i),
                    "no subsystem may visit people to make them older; person " + (i + 1L)
                            + " was replaced after " + ticks + " ticks");
        }
        assertEquals(elapsedBefore + ticks,
                simulation.lifetimeAt(id, SimulationTime.of(startTick + ticks)).orElseThrow());
    }

    @Test
    void queryingBeforeAKnownBirthIsRefusedRatherThanAnsweredWithANegativeLifetime() {
        WorldSimulation simulation = worldWith(List.of(person(1L, knownBirth(400L))), 1_000L);
        PersonId id = PersonId.of(1L);

        assertThrows(IllegalArgumentException.class,
                () -> simulation.lifetimeAt(id, SimulationTime.of(399L)));
        assertEquals(OptionalLong.of(0L), simulation.lifetimeAt(id, SimulationTime.of(400L)));
        assertThrows(IllegalArgumentException.class,
                () -> simulation.lifetimeAt(PersonId.of(99L), SimulationTime.of(1_000L)));
    }

    @Test
    void deathPreservesBirthTimeAndKeepsHistoricalLifetimeAnswerable() {
        WorldSimulation simulation = worldWith(List.of(person(1L, knownBirth(400L))), 1_000L);
        PersonId id = PersonId.of(1L);
        Person projection = simulation.materializePerson(id);

        assertTrue(simulation.recordPersonDeath(id, projection.projectionEpoch()));

        Person dead = simulation.persons().find(id).orElseThrow();
        assertTrue(!dead.alive());
        assertEquals(Optional.of(SimulationTime.of(400L)), dead.birthAt(),
                "death is a field, not a removal of birth");
        assertEquals(OptionalLong.of(1_600L), simulation.lifetimeAt(id, SimulationTime.of(2_000L)),
                "a dead person still has an age at any past tick");

        PersonDied fact = (PersonDied) simulation.history().all().stream()
                .filter(factCandidate -> factCandidate instanceof PersonDied)
                .findFirst()
                .orElseThrow();
        assertEquals(dead.birthAt(), fact.person().birthAt(),
                "the death snapshot retains the exact birth time");
    }

    @Test
    void temporalIdentityLeavesKinshipHouseholdsAndProjectionStateUntouched() {
        WorldSimulation simulation = worldWith(List.of(
                person(1L, knownBirth(400L)),
                person(2L, Optional.empty()),
                person(3L, knownBirth(700L))), 1_000L);
        simulation.assignParent(PersonId.of(2L), PersonId.of(1L));
        simulation.establishSpouse(PersonId.of(2L), PersonId.of(3L));
        Household household = simulation.createHousehold(AQUILEIA);
        simulation.addHouseholdMember(household.id(), PersonId.of(2L));
        List<Person> peopleBefore = simulation.persons().all();
        List<Household> householdsBefore = simulation.households().all();
        List<?> historyBefore = simulation.history().all();

        advance(simulation, 24_000L);

        assertEquals(peopleBefore, simulation.persons().all(), "advancing time changes no person record");
        assertEquals(Optional.of(SimulationTime.of(400L)),
                simulation.persons().find(PersonId.of(1L)).orElseThrow().birthAt());
        assertEquals(Optional.empty(), simulation.persons().find(PersonId.of(2L)).orElseThrow().birthAt());
        assertEquals(List.of(PersonId.of(1L)), simulation.parentsOf(PersonId.of(2L)).orElseThrow());
        assertEquals(Optional.of(PersonId.of(3L)), simulation.spouseOf(PersonId.of(2L)));
        assertEquals(Optional.of(PersonId.of(2L)), simulation.spouseOf(PersonId.of(3L)));
        assertEquals(householdsBefore, simulation.households().all());
        assertEquals(historyBefore, simulation.history().all(), "aging records no history");
        assertTrue(simulation.persons().all().stream().noneMatch(Person::projectionActive));
    }

    @Test
    void restorePreservesDeterministicOrderAndBirthValues() {
        List<Person> restored = Persons.restore(List.of(
                person(1L, knownBirth(100L)),
                person(2L, Optional.empty()),
                person(3L, knownBirth(300L)))).all();

        assertEquals(List.of(PersonId.of(1L), PersonId.of(2L), PersonId.of(3L)),
                restored.stream().map(Person::id).toList());
        assertEquals(List.of(knownBirth(100L), Optional.empty(), knownBirth(300L)),
                restored.stream().map(Person::birthAt).toList());
    }

    @Test
    void aKnownBirthLaterThanTheDocumentTickIsRejectedRatherThanStored() {
        List<Settlement> settlements = List.of(settlement());

        assertThrows(IllegalArgumentException.class, () -> new SimulationData(
                SimulationData.CURRENT_VERSION, 999L, SimulationData.DEFAULT_SEED, settlements,
                List.of(person(1L, knownBirth(1_000L))), List.of(), List.of(), List.of()),
                "a birth after the clock the file was written at is a contradiction");
        new SimulationData(SimulationData.CURRENT_VERSION, 1_000L, SimulationData.DEFAULT_SEED,
                settlements, List.of(person(1L, knownBirth(1_000L))), List.of(), List.of(), List.of());
    }

    private static void advance(WorldSimulation simulation, long ticks) {
        for (long i = 0L; i < ticks; i++) {
            simulation.tick();
        }
    }

    private static List<Person> population(int size, long birthTick) {
        List<Person> people = new ArrayList<>(size);
        for (long id = 1L; id <= (long) size; id++) {
            people.add(person(id, id % 2L == 0L ? Optional.empty() : knownBirth(birthTick)));
        }
        return List.copyOf(people);
    }

    private static Optional<SimulationTime> knownBirth(long tick) {
        return Optional.of(SimulationTime.of(tick));
    }

    private static WorldSimulation worldWith(List<Person> people, long tick) {
        return worldWith(people, tick, List.of());
    }

    /**
     * A world holding the given people in Aquileia, founded at the given tick.
     *
     * <p>The settlement — and its founding fact — are made before the world is constructed rather than
     * through {@code foundSettlement}, because the population reconciliation at construction reads every
     * identity's settlement and refuses an identity that names one which does not exist. This is the same
     * founding {@code foundSettlement} performs, in the same order, just early enough to be the world's
     * initial state rather than its first change.
     */
    private static WorldSimulation worldWith(List<Person> people, long tick, List<Subsystem> subsystems) {
        Settlements settlements = Settlements.empty();
        WorldHistory history = WorldHistory.empty();
        Settlement founded = settlements.create("Aquileia", SimulationTime.of(tick),
                WorldPosition.overworld(0, 0));
        history.record(new SettlementFounded(founded.foundedAt(), founded));
        return new WorldSimulation(
                new SimulationContext(SimulationTime.of(tick), NO_WORLD, settlements, history,
                        new SimulationRandom(SimulationData.DEFAULT_SEED), Persons.restore(people),
                        Buildings.empty(), Households.empty()),
                subsystems);
    }

    private static WorldSimulation reload(WorldSimulation simulation) {
        SimulationData saved = new SimulationData(SimulationData.CURRENT_VERSION, simulation.tickCount(),
                simulation.randomSeed(), simulation.settlements().all(), simulation.persons().all(),
                simulation.buildings().all(), simulation.households().all(), simulation.history().all());
        SimulationData migrated = SimulationDataMigrations.migrate(saved);
        return new WorldSimulation(new SimulationContext(SimulationTime.of(migrated.tick()), NO_WORLD,
                Settlements.restore(migrated.settlements()), WorldHistory.restore(migrated.history()),
                new SimulationRandom(migrated.seed()), Persons.restore(migrated.people()),
                Buildings.restore(migrated.buildings()), Households.restore(migrated.households())),
                List.of());
    }

    private static Person person(long id, Optional<SimulationTime> birthAt) {
        return new Person(PersonId.of(id), "Person " + id, AQUILEIA, true, 0L, false, List.of(),
                Optional.empty(), birthAt);
    }

    private static Settlement settlement() {
        return new Settlement(AQUILEIA, "Aquileia", SimulationTime.ZERO, WorldPosition.overworld(0, 0));
    }
}
