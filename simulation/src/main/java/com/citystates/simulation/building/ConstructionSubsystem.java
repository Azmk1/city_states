package com.citystates.simulation.building;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.Subsystem;
import java.util.Objects;

/**
 * The only thing that moves a building's construction forward.
 *
 * <p>It is a subsystem rather than a method on the building collection for one reason: cadence. Work
 * is done once every {@link #INTERVAL_TICKS} ticks, so a city of any size costs one linear scan per
 * interval and nothing at all on the ticks in between. No Minecraft tick ever pays for construction.
 *
 * <p>Three properties are load-bearing, and each is the reason something obvious was <i>not</i>
 * done:
 *
 * <ul>
 *   <li><b>Coarse cadence.</b> One pass per in-game hour, aligned to the interval. A building is not
 *       progressed a little every tick, so the per-tick cost of existing buildings is exactly zero.
 *   <li><b>No randomness.</b> Every building gains the same fixed amount of work per pass. A draw
 *       here would need a seeded source, and would mean a building finished at a tick that depends
 *       on nothing about the building — see
 *       {@code docs/adr/0010-deterministic-randomness.md} for why randomness is addressed rather
 *       than shared, and why there is nothing to address here.
 *   <li><b>Order-independent.</b> The pass adds the same work to every unfinished building, so the
 *       order it visits them in cannot affect the result. It still walks them in creation order, so
 *       the scan is a straight read of the world's own ordering and never a hash map's.
 * </ul>
 *
 * <p>What it deliberately does not do: ask the world anything. It never consults
 * {@link com.citystates.simulation.WorldView#isChunkLoaded}, never looks at a block, and never
 * records a historical fact. Construction finishing is state, not an event worth remembering —
 * see {@code docs/adr/0006-world-history.md} — and a fact per building completion would turn the
 * history into a building log.
 */
public final class ConstructionSubsystem implements Subsystem {

    public static final String ID = "building-construction";

    /**
     * Ticks between construction passes: one in-game hour at the default day length.
     *
     * <p>Deliberately much longer than any physical projection cadence, and long enough that a
     * settlement is usually finished several times over before a single block is placed. That gap is
     * the feature: the world the model describes and the world the player walks through are allowed
     * to disagree for hours, and neither has to wait for the other.
     */
    public static final long INTERVAL_TICKS = SimulationTime.TICKS_PER_DAY / 24L;

    /** Work one pass does to each unfinished building. Fixed, so completion is not random. */
    public static final long WORK_PER_PASS = 1L;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public long intervalTicks() {
        return INTERVAL_TICKS;
    }

    @Override
    public void tick(SimulationContext context) {
        Objects.requireNonNull(context, "context").buildings().advanceConstruction(WORK_PER_PASS);
    }
}
