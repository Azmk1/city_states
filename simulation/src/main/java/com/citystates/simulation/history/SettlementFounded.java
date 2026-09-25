package com.citystates.simulation.history;

import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.settlement.Settlement;
import java.util.Objects;

/**
 * A settlement came into existence.
 *
 * <p>The fact carries the settlement <i>as it was founded</i>, by holding the immutable
 * {@link Settlement} value rather than a reference into the live settlement set. That is the point
 * of a historical fact: if a settlement is later renamed or moved, history must still say what was
 * true at the time.
 *
 * <p>It also means the settlement's own validation is the only validation a fact needs; the two are
 * tied together by the invariant below.
 *
 * @param at when it was founded
 * @param settlement the settlement as it was founded
 */
public record SettlementFounded(SimulationTime at, Settlement settlement) implements HistoricalFact {

    public SettlementFounded {
        Objects.requireNonNull(at, "at");
        Objects.requireNonNull(settlement, "settlement");
        if (!settlement.foundedAt().equals(at)) {
            throw new IllegalArgumentException("a settlement cannot be founded at " + at
                    + " while carrying the founding time " + settlement.foundedAt());
        }
    }
}
