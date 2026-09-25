package com.citystates.simulation.settlement;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.Subsystem;
import java.util.Objects;

/**
 * The first autonomous settlement behavior: a settlement gains one person per simulated in-game
 * day. This is intentionally a deterministic placeholder for a future demographic model, not a
 * claim about how real populations behave.
 *
 * <p>The engine invokes this once on each day boundary, not once per Minecraft tick. The subsystem
 * then makes one O(n) pass over settlements, so settlement count contributes no cost to an ordinary
 * tick and the daily population step has predictable linear cost.
 */
public final class PopulationSubsystem implements Subsystem {

    public static final String ID = "population";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public long intervalTicks() {
        return SimulationTime.TICKS_PER_DAY;
    }

    @Override
    public void tick(SimulationContext context) {
        Objects.requireNonNull(context, "context").settlements().growPopulationByOnePerDay();
    }
}
