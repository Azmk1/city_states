package com.citystates.simulation.history;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class WorldHistoryTest {

    @Test
    void aNewWorldHasNoHistory() {
        WorldHistory history = WorldHistory.empty();

        assertTrue(history.isEmpty());
        assertEquals(0, history.size());
        assertEquals(List.of(), history.all());
    }

    @Test
    void recordsFactsInOrder() {
        WorldHistory history = WorldHistory.empty();

        history.record(founded(1200L, 1L, "Aquileia"));
        history.record(founded(3600L, 2L, "Ravenna"));

        assertEquals(List.of("Aquileia", "Ravenna"), names(history));
    }

    /**
     * Chronology is an invariant of the log, not a convention: appending a fact from the past would
     * leave a history whose order no longer means anything.
     */
    @Test
    void refusesAFactDatedBeforeTheNewestOne() {
        WorldHistory history = WorldHistory.empty();
        history.record(founded(1200L, 1L, "Aquileia"));

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> history.record(founded(1199L, 2L, "Ravenna")));

        assertTrue(thrown.getMessage().contains("append-only in time order"));
        assertEquals(1, history.size());
    }

    /** Two settlements can be founded in the same tick; the order recorded is the order that happened. */
    @Test
    void allowsFactsAtTheSameTickAndKeepsTheirOrder() {
        WorldHistory history = WorldHistory.empty();

        history.record(founded(1200L, 1L, "Aquileia"));
        history.record(founded(1200L, 2L, "Ravenna"));

        assertEquals(List.of("Aquileia", "Ravenna"), names(history));
    }

    @Test
    void exposesNoMutableCollection() {
        WorldHistory history = WorldHistory.empty();
        history.record(founded(1200L, 1L, "Aquileia"));

        List<HistoricalFact> all = history.all();

        assertThrows(UnsupportedOperationException.class, () -> all.add(founded(2400L, 2L, "Ravenna")));
        assertThrows(UnsupportedOperationException.class, () -> all.remove(0));
    }

    /** Reading history hands out a snapshot: a reader may append while another iterates. */
    @Test
    void snapshotsAreUnaffectedByLaterRecords() {
        WorldHistory history = WorldHistory.empty();
        history.record(founded(1200L, 1L, "Aquileia"));
        List<HistoricalFact> before = history.all();

        history.record(founded(3600L, 2L, "Ravenna"));

        assertEquals(1, before.size());
        assertNotSame(before, history.all());
        assertEquals(2, history.all().size());
    }

    @Test
    void rejectsNullFacts() {
        assertThrows(NullPointerException.class, () -> WorldHistory.empty().record(null));
    }

    @Test
    void restoreReplaysTheOrderAndRebuildsTheSameHistory() {
        WorldHistory history = WorldHistory.empty();
        history.record(founded(1200L, 1L, "Aquileia"));
        history.record(founded(3600L, 2L, "Ravenna"));

        WorldHistory restored = WorldHistory.restore(history.all());

        assertEquals(history.all(), restored.all());
        assertEquals(List.of("Aquileia", "Ravenna"), names(restored));
    }

    @Test
    void restoreRejectsHistoryThatIsOutOfOrder() {
        WorldHistory history = WorldHistory.empty();
        history.record(founded(3600L, 2L, "Ravenna"));
        List<HistoricalFact> outOfOrder = new ArrayList<>(history.all());
        outOfOrder.add(founded(1200L, 1L, "Aquileia"));

        assertThrows(IllegalArgumentException.class, () -> WorldHistory.restore(outOfOrder));
    }

    @Test
    void restoreRejectsNullInput() {
        assertThrows(NullPointerException.class, () -> WorldHistory.restore(null));
        assertThrows(NullPointerException.class, () -> WorldHistory.restore(Arrays.asList(null, null)));
    }

    private static List<String> names(WorldHistory history) {
        return history.all().stream()
                .map(fact -> ((SettlementFounded) fact).settlement().name().orElseThrow())
                .toList();
    }

    /** A founding fact at {@code tick}, for a settlement that did not exist before this test. */
    private static SettlementFounded founded(long tick, long id, String name) {
        SimulationTime at = SimulationTime.of(tick);
        Settlement settlement = new Settlement(SettlementId.of(id), name, at, WorldPosition.overworld(0, 0));
        return new SettlementFounded(at, settlement);
    }
}
