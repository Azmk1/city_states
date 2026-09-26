package com.citystates.simulation.history;

import com.citystates.simulation.SimulationTime;

/**
 * A fact that became true in the world at a known simulation time.
 *
 * <p>This is history, not state. State is what is true now and can be queried; a
 * {@code HistoricalFact} is what happened, and it stays as it was recorded even if the world moves
 * on. History is a record in its own right rather than a log that state can be rebuilt from: the
 * settlements themselves remain authoritative, and nothing here is replayed to reconstruct anything.
 *
 * <p>The type is sealed so that the set of facts is closed and knowable: a future fact type is an
 * explicit addition to this interface, not a name in a string map. {@link #at()} is the only
 * guarantee every fact makes, which is what lets {@link WorldHistory} enforce chronological order
 * without knowing what any particular fact means.
 */
public sealed interface HistoricalFact permits SettlementFounded, PersonDied, PersonBorn {

    /** The simulation time at which this fact became true. */
    SimulationTime at();
}
