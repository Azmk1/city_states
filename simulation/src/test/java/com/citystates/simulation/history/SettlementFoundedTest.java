package com.citystates.simulation.history;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class SettlementFoundedTest {

    private static final SimulationTime AT = SimulationTime.of(1200L);
    private static final Settlement SETTLEMENT =
            new Settlement(SettlementId.of(1L), "Aquileia", AT, WorldPosition.overworld(64, -32));

    @Test
    void recordsTheSettlementAsItWasFounded() {
        SettlementFounded fact = new SettlementFounded(AT, SETTLEMENT);

        assertEquals(AT, fact.at());
        assertEquals(SETTLEMENT, fact.settlement());
        assertEquals(Optional.of("Aquileia"), fact.settlement().name());
    }

    /**
     * A fact must not be able to claim a founding time the settlement disagrees with: the two are
     * persisted separately, so the invariant has to hold where they meet.
     */
    @Test
    void rejectsAFactDatedDifferentlyFromItsSettlement() {
        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> new SettlementFounded(SimulationTime.of(2400L), SETTLEMENT));

        assertTrue(thrown.getMessage().contains("cannot be founded at"));
    }

    @Test
    void rejectsMissingArguments() {
        assertThrows(NullPointerException.class, () -> new SettlementFounded(null, SETTLEMENT));
        assertThrows(NullPointerException.class, () -> new SettlementFounded(AT, null));
    }

    @Test
    void factsWithTheSameContentAreEqual() {
        assertEquals(new SettlementFounded(AT, SETTLEMENT), new SettlementFounded(AT, SETTLEMENT));
    }
}
