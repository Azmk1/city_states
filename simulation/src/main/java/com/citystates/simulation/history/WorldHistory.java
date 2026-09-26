package com.citystates.simulation.history;

import com.citystates.simulation.SimulationTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The world's history: an append-only, chronologically ordered sequence of facts.
 *
 * <p>Not an event bus, not event sourcing, and not a replay journal. There is no subscribe, no
 * dispatch, no handler, and nothing reconstructs state from facts. It is a log of things that
 * happened, and the only operations are append and read.
 *
 * <p>Design notes:
 *
 * <ul>
 *   <li><b>Append-only, and ordered in time.</b> {@link #record} refuses a fact dated before the last
 *       one, so "history is chronological" is an invariant of the data structure rather than a
 *       convention callers must remember. Facts at the same tick are allowed: two settlements can be
 *       founded in the same tick, and the order they were recorded in is the order they happened.
 *   <li><b>Cheap to append, copies to read.</b> This is the opposite trade to
 *       {@code Settlements}: history is expected to grow for the life of a world, so appending must
 *       stay O(1) rather than rebuilding a snapshot each time. {@link #all()} therefore returns an
 *       immutable copy, which costs O(n) and cannot change under a caller mid-iteration — the two
 *       properties that matter here, since a subsystem may append while another reads.
 *   <li><b>Typed, not generic.</b> Facts are {@link HistoricalFact}s, not name/payload pairs, so
 *       adding a kind of fact is a compile-time change with an exhaustive switch rather than a
 *       stringly-typed lookup.
 *   <li><b>Server thread only.</b> Like the rest of the simulation, this is not synchronised.
 * </ul>
 */
public final class WorldHistory {

    private final List<HistoricalFact> facts = new ArrayList<>();
    private long latestTick = Long.MIN_VALUE;

    private WorldHistory() {
    }

    /** A world with nothing recorded in it yet. */
    public static WorldHistory empty() {
        return new WorldHistory();
    }

    /**
     * Rebuilds history from persisted facts — the load path.
     *
     * <p>Replays {@link #record} so that the chronology invariant is checked by the same code that
     * maintains it, and a stored history that is out of order is treated as unreadable rather than
     * quietly reordered.
     */
    public static WorldHistory restore(List<HistoricalFact> facts) {
        Objects.requireNonNull(facts, "facts");
        WorldHistory history = new WorldHistory();
        for (HistoricalFact fact : facts) {
            history.record(fact);
        }
        return history;
    }

    /**
     * Records that something happened. The only mutation this type offers.
     *
     * @throws IllegalArgumentException if the fact is dated before the newest recorded fact
     */
    public void record(HistoricalFact fact) {
        Objects.requireNonNull(fact, "fact");
        long at = fact.at().tick();
        if (at < latestTick) {
            throw new IllegalArgumentException("history is append-only in time order: cannot record a fact at tick "
                    + at + " after one at tick " + latestTick);
        }
        facts.add(fact);
        latestTick = at;
    }

    /**
     * The time of the newest recorded fact, or empty when nothing has been recorded.
     *
     * <p>Read without copying, so a caller that must decide whether a fact <i>can</i> be recorded can
     * ask before changing anything else — which is how a multi-part domain operation validates its
     * whole transaction before committing any of it.
     */
    public Optional<SimulationTime> latestAt() {
        return facts.isEmpty() ? Optional.empty() : Optional.of(SimulationTime.of(latestTick));
    }

    /** Every fact, oldest first. An immutable copy that later records cannot change. */
    public List<HistoricalFact> all() {
        return List.copyOf(facts);
    }

    public int size() {
        return facts.size();
    }

    public boolean isEmpty() {
        return facts.isEmpty();
    }
}
