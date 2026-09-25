package com.citystates.simulation.person;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.data.SimulationDataMigrations;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.settlement.PopulationSubsystem;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import java.util.List;
import org.junit.jupiter.api.Test;

class PersonLifecycleTest {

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
    void personIdentityIsDeterministicAndNamesAreNotIdentity() {
        Persons people = Persons.empty();

        Person first = people.create("Lucia", SettlementId.of(1L));
        Person second = people.create("Lucia", SettlementId.of(1L));

        assertEquals(PersonId.of(1L), first.id());
        assertEquals(PersonId.of(2L), second.id());
        assertEquals(List.of(first, second), people.all());
        assertEquals(List.of(PersonId.of(1L), PersonId.of(2L)), people.ids());
    }

    @Test
    void restorePreservesPersistedOrderAndRejectsDuplicateIds() {
        Person ten = new Person(PersonId.of(10L), "Lucia", SettlementId.of(1L), 0L, false);
        Person twenty = new Person(PersonId.of(20L), "Ravenna", SettlementId.of(1L), 0L, false);

        Persons restored = Persons.restore(List.of(ten, twenty));

        assertEquals(List.of(ten, twenty), restored.all());
        assertEquals(21L, restored.create("Verona", SettlementId.of(1L)).id().value());

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> Persons.restore(List.of(ten, new Person(
                        PersonId.of(10L), "Duplicate", SettlementId.of(1L), 0L, false))));
        assertTrue(thrown.getMessage().contains("duplicate person id"));
    }

    @Test
    void personNamesAndIdsAreValidated() {
        assertThrows(IllegalArgumentException.class, () -> PersonId.of(0L));
        assertThrows(IllegalArgumentException.class, () -> new Person(
                PersonId.of(1L), "  ", SettlementId.of(1L), 0L, false));
        assertThrows(IllegalArgumentException.class, () -> new Person(
                PersonId.of(1L), "A\nB", SettlementId.of(1L), 0L, false));
        assertThrows(IllegalArgumentException.class, () -> new Person(
                PersonId.of(1L), "Lucia", SettlementId.of(1L), -1L, false));
        assertThrows(IllegalArgumentException.class, () -> new Person(
                PersonId.of(1L), "Lucia", SettlementId.of(1L), 0L, true));
    }

    @Test
    void logicalPersonSurvivesSaveAndReloadWithoutAnyEntity() {
        WorldSimulation simulation = simulation(Persons.empty());
        simulation.foundSettlement("Aquileia", WorldPosition.overworld(0, 0));
        Person person = simulation.createPerson("Lucia", SettlementId.of(1L));

        SimulationData saved = new SimulationData(
                SimulationData.CURRENT_VERSION,
                simulation.tickCount(),
                simulation.randomSeed(),
                simulation.settlements().all(),
                simulation.persons().all(),
                simulation.history().all());
        SimulationData loaded = SimulationDataMigrations.migrate(saved);
        Persons reloadedPeople = Persons.restore(loaded.people());

        assertEquals(List.of(person), reloadedPeople.all());
        assertEquals(person.id(), reloadedPeople.find(person.id()).orElseThrow().id());
        assertEquals(SettlementId.of(1L), reloadedPeople.find(person.id()).orElseThrow().settlementId());
    }

    @Test
    void abstractPeopleDoNotStopOrReceiveSimulationProgression() {
        Persons people = Persons.empty();
        WorldSimulation simulation = simulation(people);
        simulation.foundSettlement("Aquileia", WorldPosition.overworld(0, 0));
        Person person = simulation.createPerson("Lucia", SettlementId.of(1L));
        Settlement before = simulation.settlements().all().get(0);

        advanceDays(simulation, 1L);

        Settlement after = simulation.settlements().all().get(0);
        assertEquals(before.population() + 1L, after.population());
        assertEquals(List.of(person), simulation.persons().all());
        assertFalse(simulation.persons().find(person.id()).orElseThrow().projectionActive());
        assertSame(person, simulation.persons().find(person.id()).orElseThrow());
    }

    @Test
    void materializeDematerializeRematerializeKeepsTheSameLogicalIdentity() {
        WorldSimulation simulation = simulation(Persons.empty());
        simulation.foundSettlement("Aquileia", WorldPosition.overworld(0, 0));
        Person created = simulation.createPerson("Lucia", SettlementId.of(1L));

        Person first = simulation.materializePerson(created.id());
        Person abstractAgain = simulation.dematerializePerson(created.id());
        Person second = simulation.materializePerson(created.id());

        assertEquals(created.id(), first.id());
        assertEquals(first.id(), abstractAgain.id());
        assertEquals(first.id(), second.id());
        assertEquals(1L, first.projectionEpoch());
        assertFalse(abstractAgain.projectionActive());
        assertEquals(2L, second.projectionEpoch());
        assertTrue(second.projectionActive());
        assertEquals("Lucia", second.name());
        assertEquals(SettlementId.of(1L), second.settlementId());
    }

    @Test
    void repeatedMaterializeFencesTheOlderProjection() {
        WorldSimulation simulation = simulation(Persons.empty());
        simulation.foundSettlement("Aquileia", WorldPosition.overworld(0, 0));
        Person created = simulation.createPerson("Lucia", SettlementId.of(1L));

        Person first = simulation.materializePerson(created.id());
        Person second = simulation.materializePerson(created.id());

        Person current = simulation.persons().find(created.id()).orElseThrow();
        assertFalse(current.acceptsProjection(first.projectionEpoch()),
                "the replaced generation must no longer be valid");
        assertTrue(current.acceptsProjection(second.projectionEpoch()));
        assertFalse(current.acceptsProjection(first.projectionEpoch()),
                "stale projection metadata must not match the current generation");
    }

    @Test
    void restartInvalidatesAStoredProjectionBeforeAnyNewEntityExists() {
        Persons people = Persons.empty();
        WorldSimulation beforeRestart = simulation(people);
        beforeRestart.foundSettlement("Aquileia", WorldPosition.overworld(0, 0));
        Person materialized = beforeRestart.materializePerson(
                beforeRestart.createPerson("Lucia", SettlementId.of(1L)).id());

        SimulationData saved = new SimulationData(
                SimulationData.CURRENT_VERSION, 0L, SimulationData.DEFAULT_SEED,
                beforeRestart.settlements().all(), beforeRestart.persons().all(), beforeRestart.history().all());
        Persons restoredPeople = Persons.restore(SimulationDataMigrations.migrate(saved).people());
        WorldSimulation restarted = simulation(restoredPeople);

        assertEquals(1, restarted.recoverPersonProjections());
        Person recovered = restarted.persons().find(materialized.id()).orElseThrow();
        assertFalse(recovered.projectionActive());
        assertFalse(recovered.acceptsProjection(materialized.projectionEpoch()));
        assertEquals(0, restarted.recoverPersonProjections(), "recovery must be idempotent");

        Person rematerialized = restarted.materializePerson(materialized.id());
        assertEquals(materialized.id(), rematerialized.id());
        assertTrue(rematerialized.projectionEpoch() > materialized.projectionEpoch());
    }

    @Test
    void personCannotReferenceAMissingSettlementInPersistedData() {
        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> new SimulationData(
                        SimulationData.CURRENT_VERSION,
                        0L,
                        SimulationData.DEFAULT_SEED,
                        List.of(),
                        List.of(new Person(PersonId.of(1L), "Lucia", SettlementId.of(99L), 0L, false)),
                        List.of()));

        assertTrue(thrown.getMessage().contains("missing settlement"));
    }

    private static WorldSimulation simulation(Persons people) {
        return new WorldSimulation(
                new SimulationContext(
                        SimulationTime.ZERO, NO_WORLD, Settlements.empty(), WorldHistory.empty(),
                        new SimulationRandom(SimulationData.DEFAULT_SEED), people),
                List.of(new PopulationSubsystem()));
    }

    private static void advanceDays(WorldSimulation simulation, long days) {
        for (long day = 0L; day < days; day++) {
            for (long tick = 0L; tick < SimulationTime.TICKS_PER_DAY; tick++) {
                simulation.tick();
            }
        }
    }
}
