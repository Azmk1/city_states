package com.citystates.simulation.data;

import com.citystates.simulation.building.Building;
import com.citystates.simulation.history.HistoricalFact;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.person.EndedPair;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.settlement.Settlement;
import java.util.List;
import java.util.Objects;

/**
 * One coherent set of the world's canonical collections, frozen at a single reading of the clock.
 *
 * <p><b>Why this is not {@link SimulationData}.</b> A document is a <i>validated</i> projection: its
 * constructor walks every family and refuses a world whose people, households, buildings, locations,
 * occupations and history do not all agree with each other. That is exactly the right thing to do
 * before writing a file and exactly the wrong thing to do on the server tick — at a million identities
 * it costs hundreds of milliseconds. A snapshot is the other half of that split: it is the same lists,
 * taken from a settled state of the world, with nothing checked and nothing copied beyond what
 * {@link List#copyOf} must do to keep them immutable. Turning one into a document is one call, and it
 * is a call the caller can make on whatever thread is allowed to pay for it.
 *
 * <p><b>What "frozen" means, and why it is true.</b> The live collections are copy-on-write: every
 * commit replaces a list rather than mutating one, and {@code all()} hands back the immutable list
 * instance the world is holding. So a snapshot taken on the server thread is a set of references to
 * values that no later commit can change, and a later commit cannot even be seen through it, because
 * the snapshot points at the list that was current when it was taken. The one caveat, and it is
 * deliberate: {@link com.citystates.simulation.history.WorldHistory} appends in place and copies to
 * read, so its {@code all()} is what makes a capture cost anything at all — a snapshot of a world with
 * a large history copies that history's fact list. That trade is unchanged here; see
 * {@code docs/PERFORMANCE.md}.
 *
 * <p><b>No validation, no versioning, no persistence.</b> A snapshot carries no schema version,
 * because it is not a persisted shape and nothing reads one back: the version belongs to the document
 * that {@link #document()} produces, and choosing it is that method's job, not this record's. It is
 * not a save format, it is not durable, and it is not a place to add fields the world does not have.
 * The clock and the seed travel with it because a document cannot be built without them and they are
 * the only two facts the world holds that are not in a collection.
 *
 * <p><b>Threads.</b> A snapshot may cross threads: it is immutable from the moment it exists, holds no
 * reference to the simulation and exposes nothing a reader could mutate. That is the whole reason this
 * type exists, and it is why the persistence service can validate and encode one on a worker thread
 * while the server thread keeps simulating. Nothing in this class reads the live world, the Minecraft
 * world, or any clock.
 *
 * @param tick the simulation clock when the lists were taken
 * @param seed the world's random seed
 * @param settlements every settlement, in creation order
 * @param people every logical person, in creation order
 * @param buildings every logical building, in creation order
 * @param households every logical household, in creation order
 * @param history every historical fact, oldest first
 * @param endedPairs every pair that has ended, in the order the ends were committed
 */
public record SimulationSnapshot(long tick, long seed, List<Settlement> settlements, List<Person> people,
        List<Building> buildings, List<Household> households, List<HistoricalFact> history,
        List<EndedPair> endedPairs) {

    /**
     * Takes the lists as given this build's documents describe them, and copies only what is not
     * already immutable.
     *
     * <p>{@code List.copyOf} returns the very same instance when handed an immutable list, which is the
     * property that makes this cheap: every collection the live world exposes is already one. A caller
     * that hands over a mutable list gets a copy, which is the safe reading of "frozen" — a snapshot
     * must not be able to change under the thread that is encoding it.
     */
    public SimulationSnapshot {
        if (tick < 0L) {
            throw new IllegalArgumentException("tick must not be negative but was " + tick);
        }
        settlements = List.copyOf(Objects.requireNonNull(settlements, "settlements"));
        people = List.copyOf(Objects.requireNonNull(people, "people"));
        buildings = List.copyOf(Objects.requireNonNull(buildings, "buildings"));
        households = List.copyOf(Objects.requireNonNull(households, "households"));
        history = List.copyOf(Objects.requireNonNull(history, "history"));
        endedPairs = List.copyOf(Objects.requireNonNull(endedPairs, "endedPairs"));
    }

    /** Compatibility constructor for snapshots taken before a pair could end; it holds no ends. */
    public SimulationSnapshot(long tick, long seed, List<Settlement> settlements, List<Person> people,
            List<Building> buildings, List<Household> households, List<HistoricalFact> history) {
        this(tick, seed, settlements, people, buildings, households, history, List.of());
    }

    /**
     * The validated document this snapshot describes, in the schema this build writes.
     *
     * <p>This is the expensive half of persistence — every cross-reference between people, households,
     * buildings, locations, occupations and history is checked here — and the only place a snapshot is
     * checked at all. It is deliberately a method rather than a field: a snapshot is taken on the
     * thread that owns the world and a document is built wherever the caller can afford it.
     *
     * @throws IllegalArgumentException if the snapshot cannot describe one consistent world
     */
    public SimulationData document() {
        return new SimulationData(SimulationData.CURRENT_VERSION, tick, seed, settlements, people,
                buildings, households, history, endedPairs);
    }

    /** Every record this snapshot holds, across every family. */
    public int records() {
        return settlements.size() + people.size() + buildings.size() + households.size()
                + history.size() + endedPairs.size();
    }

    /** Whether this snapshot holds nothing at all, which a world that has never been simulated does. */
    public boolean isEmpty() {
        return records() == 0;
    }
}
