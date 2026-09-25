package com.citystates.simulation.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SimulationDataMigrationsTest {

    @Test
    void currentVersionPassesThroughUnchanged() {
        SimulationData data = new SimulationData(SimulationData.CURRENT_VERSION, 4321L, List.of(), List.of());

        assertEquals(data, SimulationDataMigrations.migrate(data));
    }

    @Test
    void migratesVersionOneAllTheWayToTheCurrentVersion() {
        SimulationData migrated = SimulationDataMigrations.migrate(new SimulationData(1, 5000L, List.of(), List.of()));

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertEquals(5000L, migrated.tick());
        assertTrue(migrated.settlements().isEmpty());
        assertTrue(migrated.history().isEmpty());
    }

    /**
     * A world that had settlements before history existed keeps them, and keeps <b>no</b> historical
     * facts. The founding time of each settlement is known and a fact could be reconstructed from
     * it; manufacturing one would be writing history that was never recorded.
     */
    @Test
    void migratesVersionTwoKeepingSettlementsAndInventingNoHistory() {
        List<Settlement> settlements = List.of(settlement(1L, "Aquileia", 1200L), settlement(2L, "Ravenna", 3600L));
        SimulationData migrated = SimulationDataMigrations.migrate(new SimulationData(2, 4800L, settlements, List.of()));

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertEquals(4800L, migrated.tick());
        assertEquals(settlements, migrated.settlements());
        assertTrue(migrated.history().isEmpty());
    }

    /**
     * A v3 world becomes a v5 world with everything it already had. The 3→4 and 4→5 steps stamp the
     * version and nothing else — the population and capacity baselines are applied while the
     * document is decoded, not manufactured here, and no history is back-filled.
     */
    @Test
    void migratesVersionThreeStampingTheVersionAndAddingNothing() {
        List<Settlement> settlements = List.of(settlement(1L, "Aquileia", 1200L));
        SimulationData versionThree = new SimulationData(3, 4800L, settlements, List.of());

        SimulationData migrated = SimulationDataMigrations.migrate(versionThree);

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertEquals(5, migrated.dataVersion());
        assertEquals(4800L, migrated.tick());
        assertEquals(settlements, migrated.settlements());
        assertTrue(migrated.history().isEmpty(), "migrating must not invent historical facts");
    }

    /**
     * The newest chain link: a v4 world becomes a v5 world with its population intact. The step
     * stamps the version and nothing else — the capacity baseline is applied while the document is
     * decoded, not manufactured here, and no history is back-filled.
     */
    @Test
    void migratesVersionFourStampingTheVersionAndAddingNothing() {
        List<Settlement> settlements = List.of(settlementWithPopulation(1L, "Aquileia", 1200L, 137L));
        SimulationData versionFour = new SimulationData(4, 4800L, settlements, List.of());

        SimulationData migrated = SimulationDataMigrations.migrate(versionFour);

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertEquals(5, migrated.dataVersion());
        assertEquals(4800L, migrated.tick());
        assertEquals(settlements, migrated.settlements());
        assertEquals(137L, migrated.settlements().get(0).population());
        assertTrue(migrated.history().isEmpty(), "migrating must not invent historical facts");
    }

    /** A step owns its literal version: the v1 step must still produce v2 once v4 exists. */
    @Test
    void aStepProducesItsOwnLiteralVersionNotTheCurrentOne() {
        Map<Integer, SimulationDataMigrations.Step> steps = Map.of(
                1, data -> new SimulationData(2, data.tick(), data.settlements(), data.history()),
                2, data -> new SimulationData(3, data.tick(), data.settlements(), data.history()));

        SimulationData onlyOneStep = SimulationDataMigrations.migrate(new SimulationData(1, 7L, List.of(), List.of()), steps, 2);

        assertEquals(2, onlyOneStep.dataVersion());
    }

    @Test
    void rejectsDataWrittenByANewerBuild() {
        SimulationData fromTheFuture =
                new SimulationData(SimulationData.CURRENT_VERSION + 1, 0L, List.of(), List.of());

        UnsupportedDataVersionException thrown = assertThrows(UnsupportedDataVersionException.class,
                () -> SimulationDataMigrations.migrate(fromTheFuture));

        assertEquals(SimulationData.CURRENT_VERSION + 1, thrown.foundVersion());
        assertEquals(SimulationData.CURRENT_VERSION, thrown.supportedVersion());
        assertTrue(thrown.getMessage().contains("newer build"));
    }

    @Test
    void rejectsUnversionedOrCorruptData() {
        UnsupportedDataVersionException thrown = assertThrows(UnsupportedDataVersionException.class,
                () -> SimulationDataMigrations.migrate(new SimulationData(0, 10L, List.of(), List.of())));

        assertEquals(0, thrown.foundVersion());
        assertTrue(thrown.getMessage().contains("not versioned"));
    }

    @Test
    void rejectsAnOlderVersionWithNoRegisteredStep() {
        UnsupportedDataVersionException thrown = assertThrows(UnsupportedDataVersionException.class,
                () -> SimulationDataMigrations.migrate(new SimulationData(1, 0L, List.of(), List.of()), Map.of(), 2));

        assertTrue(thrown.getMessage().contains("no migration step"));
    }

    @Test
    void appliesStepsInOrderUntilTheTargetVersion() {
        Map<Integer, SimulationDataMigrations.Step> steps = Map.of(
                1, data -> new SimulationData(2, data.tick() + 100L, data.settlements(), data.history()),
                2, data -> new SimulationData(3, data.tick() * 2L, data.settlements(), data.history()));

        SimulationData migrated = SimulationDataMigrations.migrate(new SimulationData(1, 5L, List.of(), List.of()), steps, 3);

        assertEquals(new SimulationData(3, (5L + 100L) * 2L, List.of(), List.of()), migrated);
    }

    @Test
    void rejectsAStepThatDoesNotAdvanceTheVersion() {
        Map<Integer, SimulationDataMigrations.Step> broken = Map.of(1, data -> data);

        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> SimulationDataMigrations.migrate(new SimulationData(1, 0L, List.of(), List.of()), broken, 2));

        assertTrue(thrown.getMessage().contains("must produce v2"));
    }

    @Test
    void rejectsANegativeTick() {
        assertThrows(IllegalArgumentException.class, () -> new SimulationData(1, -1L, List.of(), List.of()));
    }

    @Test
    void rejectsMissingLists() {
        assertThrows(NullPointerException.class, () -> new SimulationData(3, 0L, null, null));
        assertThrows(NullPointerException.class, () -> new SimulationData(3, 0L, List.of(), null));
        assertThrows(NullPointerException.class,
                () -> new SimulationData(3, 0L, Arrays.asList(null, null), List.of()));
        assertThrows(NullPointerException.class,
                () -> new SimulationData(3, 0L, List.of(), Arrays.asList(null, null)));
    }

    @Test
    void freshDataIsCurrentAndEmpty() {
        SimulationData fresh = SimulationData.fresh();

        assertTrue(fresh.isCurrent());
        assertEquals(0L, fresh.tick());
        assertTrue(fresh.settlements().isEmpty());
        assertTrue(fresh.history().isEmpty());
    }

    private static Settlement settlement(long id, String name, long foundedAt) {
        SimulationTime at = SimulationTime.of(foundedAt);
        return new Settlement(SettlementId.of(id), name, at, WorldPosition.overworld(0, 0));
    }

    private static Settlement settlementWithPopulation(long id, String name, long foundedAt, long population) {
        SimulationTime at = SimulationTime.of(foundedAt);
        return new Settlement(SettlementId.of(id), name, at, WorldPosition.overworld(0, 0), population,
                Settlement.INITIAL_CAPACITY);
    }
}
