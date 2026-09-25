package com.citystates.simulation.settlement;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.Subsystem;
import java.util.Objects;

/**
 * The autonomous settlement behavior: once per simulated in-game day, every settlement moves one
 * person towards the number of people its conditions sustain, and a settlement already at that
 * number does not move at all.
 *
 * <p>This is intentionally a deterministic placeholder for a future demographic model, not a claim
 * about how real populations behave. See {@code docs/adr/0007-population.md} and
 * {@code docs/adr/0009-subsistence-capacity.md}.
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
        Objects.requireNonNull(context, "context").settlements().applyDailyPopulationStep();
    }
}
