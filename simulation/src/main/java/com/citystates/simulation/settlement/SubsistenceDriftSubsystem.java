package com.citystates.simulation.settlement;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.Subsystem;
import java.util.Objects;

/**
 * The first behaviour that varies without a player: a settlement's subsistence capacity drifts now
 * and then, as the conditions behind it change.
 *
 * <p>This is deliberately artificial. A capacity of 200 moving to 201 or 199 is not a model of
 * weather, soil or harvest; it is a placeholder with just enough structure to be worth having —
 * a world that can surprise nobody, only vary — until farming, resources, weather and trade exist
 * to give the number a cause. Nothing here should be mistaken for a claim about why a place gets
 * richer or poorer.
 *
 * <p>Three properties are load-bearing, and each is the reason something was <i>not</i> done:
 *
 * <ul>
 *   <li><b>Coarse cadence.</b> One run every {@link #DRIFT_INTERVAL_DAYS} in-game days, not every
 *       tick. A settlement receives no randomness at all between boundaries, which is what keeps
 *       the per-Minecraft-tick cost of a settlement at exactly zero.
 *   <li><b>Deterministic.</b> Every draw is a pure function of the persisted seed, this tick and the
 *       settlement's id, so two worlds with the same seed evolve identically and a restart does not
 *       restart the sequence. See {@link SimulationRandom} and
 *       {@code docs/adr/0010-deterministic-randomness.md}.
 *   <li><b>Order-independent.</b> A settlement's outcome is addressed by its id, not by where it
 *       happens to sit in a collection, so the pass runs in creation order and cannot be perturbed
 *       by a hash map's iteration order.
 * </ul>
 *
 * <p>Two things it deliberately does not do. It records no history fact, because an ordinary
 * fluctuation is state, not an event worth remembering. And it does not touch population: capacity
 * describes how many people a settlement's conditions could sustain, and nothing follows it into the
 * number of people who are there, because that number is a projection of the living identities and
 * moves only when an identity operation moves it. Growth and decline are not modelled, so a drift in
 * capacity is observed by diagnostics and changes no demographic outcome.
 */
public final class SubsistenceDriftSubsystem implements Subsystem {

    public static final String ID = "subsistence-drift";

    /** In-game days between drift runs. Rare enough that capacity is usually stable for a while. */
    public static final long DRIFT_INTERVAL_DAYS = 10L;

    /**
     * This subsystem's stream in {@link SimulationRandom}.
     *
     * <p>Stream separation is why capacity drift and any future random behaviour are uncorrelated:
     * two systems drawing at the same tick for the same settlement must not see the same number.
     * The value is arbitrary and fixed forever — changing it would change every world's history
     * from the day it changed.
     */
    static final long STREAM = 0x73757374_656e7365L;

    /** Outcomes per drift run: down one, unchanged, or up one. */
    private static final long OUTCOMES = 3L;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public long intervalTicks() {
        return DRIFT_INTERVAL_DAYS * SimulationTime.TICKS_PER_DAY;
    }

    @Override
    public void tick(SimulationContext context) {
        Objects.requireNonNull(context, "context")
                .settlements()
                .applySubsistenceDrift(context.random(), context.time().tick());
    }

    /**
     * The one rule: a settlement's capacity moves by at most one, in a direction chosen by the
     * seeded draw, and is clamped to the model's bounds.
     *
     * <p>Clamping rather than rejection is the point of the bounds. A settlement already at the
     * ceiling cannot go higher, but that must not be an error and must not roll the draw again for a
     * better one — it simply does not move, so the bound is a wall the drift slides along instead of
     * a coin flip that can fail. A one-step change can therefore never carry capacity past either
     * bound, and a long run converges onto them rather than diverging.
     */
    static long nextCapacity(SimulationRandom random, long tick, Settlement settlement) {
        // -1, 0 or +1, addressed by the settlement's id so the result does not depend on the order
        // the settlements happen to be visited in.
        long delta = random.nextLong(OUTCOMES, STREAM, tick, settlement.id().value()) - 1L;
        long moved = settlement.subsistenceCapacity() + delta;
        return Math.clamp(moved, Settlement.MIN_CAPACITY, Settlement.MAX_CAPACITY);
    }
}
