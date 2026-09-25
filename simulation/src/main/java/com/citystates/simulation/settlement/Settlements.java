package com.citystates.simulation.settlement;

import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldPosition;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The set of settlements in a world: creation, lookup and enumeration.
 *
 * <p>This is not a repository abstraction. It is one concrete, boring data structure for one
 * concrete domain object, and it will stay that way until a second caller proves it should not.
 *
 * <p>Design notes:
 *
 * <ul>
 *   <li><b>No mutable collection escapes.</b> Internally the set is two immutable snapshots (an
 *       index for lookup and a list in creation order). {@link #all()} hands out the list itself,
 *       which is safe precisely because snapshots are never mutated in place.
 *   <li><b>Copy on write.</b> Allocation rebuilds the snapshots, so a create is O(n). Settlements
 *       are created rarely and enumerated often, so this is the right side to pay on; if counts ever
 *       make it hot, measure before changing it.
 *   <li><b>Enumeration order is creation order, by construction.</b> The lookup index is a hash map
 *       and its order is irrelevant and never read; the creation order is carried by the ordered
 *       list alone, and is appended to rather than rebuilt. Rebuilding it from the index would make
 *       it depend on a hash map's iteration order — which for the immutable collections is
 *       randomised per JVM, not merely unspecified.
 *   <li><b>Deterministic ids.</b> The next id is always one past the highest id ever seen, so the
 *       same settlements created in the same order get the same ids in every run and every test.
 *   <li><b>Names are not identities.</b> Two settlements may share a name, intentionally.
 *   <li><b>Population is replaced as immutable state.</b> The only normal update is the
 *       package-private daily operation called by {@link PopulationSubsystem}, which moves each
 *       settlement one person towards its subsistence capacity; there is no public setter and
 *       callers holding a {@link Settlement} cannot mutate it.
 *   <li><b>Capacity is replaced as immutable state too.</b> It changes only through the
 *       package-private drift operation called by {@link SubsistenceDriftSubsystem}. No public
 *       setter, and no admin command to set it: the simulation is the only writer.
 *   <li><b>Server thread only.</b> Like the rest of the simulation, this is not synchronised.
 * </ul>
 *
 * <p>Not thread-safe, and not a subsystem: nothing here is ticked.
 */
public final class Settlements {

    private Map<SettlementId, Settlement> byId;
    private List<Settlement> ordered;
    private long nextId;

    private Settlements(Map<SettlementId, Settlement> byId, List<Settlement> ordered, long nextId) {
        this.byId = byId;
        this.ordered = ordered;
        this.nextId = nextId;
    }

    /** A world with no settlements yet. */
    public static Settlements empty() {
        return new Settlements(Map.of(), List.of(), 1L);
    }

    /**
     * Rebuilds the set from persisted settlements — the load path.
     *
     * <p>This is the only way a {@link SettlementId} can enter the model without being allocated
     * here, so it is also where duplicate identity is rejected: two settlements with the same id
     * would silently shadow each other in any index built later, and a save file that contains them
     * is corrupt. Rejecting is deliberate; the caller is expected to treat the data as unreadable
     * rather than silently dropping one of them.
     *
     * <p>Enumeration order is the given order, which for on-disk data is the order it was written.
     *
     * @throws IllegalArgumentException if the same id appears twice
     */
    public static Settlements restore(List<Settlement> settlements) {
        Objects.requireNonNull(settlements, "settlements");
        Map<SettlementId, Settlement> byId = new LinkedHashMap<>();
        long highestId = 0L;
        for (Settlement settlement : settlements) {
            Objects.requireNonNull(settlement, "settlement");
            Settlement previous = byId.putIfAbsent(settlement.id(), settlement);
            if (previous != null) {
                throw new IllegalArgumentException("duplicate settlement id: " + settlement.id()
                        + " (already held by " + previous.name() + ")");
            }
            highestId = Math.max(highestId, settlement.id().value());
        }
        return new Settlements(Map.copyOf(byId), List.copyOf(byId.values()), highestId + 1L);
    }

    /**
     * Founds a new settlement, allocating its id and the next founded time.
     *
     * @param name the display name; validated by {@link Settlement}
     * @param foundedAt when it was founded
     * @param location where it is
     * @return the newly created settlement, also present in this set
     */
    public Settlement create(String name, SimulationTime foundedAt, WorldPosition location) {
        Objects.requireNonNull(foundedAt, "foundedAt");
        Objects.requireNonNull(location, "location");
        Settlement settlement = new Settlement(SettlementId.of(nextId), name, foundedAt, location);

        Map<SettlementId, Settlement> updated = new LinkedHashMap<>(byId);
        updated.put(settlement.id(), settlement);

        // Appended from the existing ordered list, never rebuilt from the new map's values.
        // Map.copyOf returns a map whose iteration order is not merely unspecified but randomised
        // per JVM (ImmutableCollections seeds itself from a random salt), so deriving the creation
        // order from it made enumeration order — and therefore the order settlements are written to
        // disk — vary from run to run. That is precisely the property this class exists to
        // guarantee, and it was caught by a test that had been passing by luck.
        List<Settlement> ordered = new ArrayList<>(this.ordered.size() + 1);
        ordered.addAll(this.ordered);
        ordered.add(settlement);

        this.byId = Map.copyOf(updated);
        this.ordered = List.copyOf(ordered);
        this.nextId = settlement.id().value() + 1L;
        return settlement;
    }

    /** The settlement with the given id, if it exists. */
    public Optional<Settlement> find(SettlementId id) {
        Objects.requireNonNull(id, "id");
        return Optional.ofNullable(byId.get(id));
    }

    /** All settlements, in creation order. Immutable and safe to hold across later creations. */
    public List<Settlement> all() {
        return ordered;
    }

    public int size() {
        return ordered.size();
    }

    public boolean isEmpty() {
        return ordered.isEmpty();
    }

    /**
     * One deterministic population step for every settlement: each moves one person towards its
     * subsistence capacity, and stops there. Package-private so population changes enter live state
     * only through the simulation subsystem, not through an arbitrary caller or a public storage
     * mutation API.
     *
     * <p>Called once per simulated day. One pass rebuilds the two immutable snapshots, O(n) total;
     * it does not perform n separate copy-on-write insertions.
     */
    void applyDailyPopulationStep() {
        if (ordered.isEmpty()) {
            return;
        }

        Map<SettlementId, Settlement> updatedById = new LinkedHashMap<>();
        List<Settlement> updatedInOrder = new ArrayList<>(ordered.size());
        boolean changed = false;
        for (Settlement settlement : ordered) {
            Settlement updated = settlement.withPopulation(nextPopulation(settlement));
            updatedById.put(updated.id(), updated);
            updatedInOrder.add(updated);
            changed |= updated != settlement;
        }

        if (changed) {
            this.byId = Map.copyOf(updatedById);
            this.ordered = List.copyOf(updatedInOrder);
        }
    }

    /**
     * The whole demographic rule, in one readable place: a settlement moves one person a day towards
     * the number its conditions sustain, and a step of one cannot carry it past that number — so
     * equilibrium is reached exactly and held, from either side.
     */
    private static long nextPopulation(Settlement settlement) {
        long population = settlement.population();
        long capacity = settlement.subsistenceCapacity();
        if (population < capacity) {
            return population + 1L;
        }
        if (population > capacity) {
            // Population is validated non-negative, and capacity is too, so a settlement above zero
            // has at least one person to lose; the floor is therefore unreachable and population can
            // never cross it.
            return population - 1L;
        }
        return population;
    }

    /**
     * One deterministic subsistence-drift step for every settlement: each may gain or lose a little
     * capacity, clamped to the model's bounds, because its conditions changed. Package-private for
     * the same reason as {@link #applyDailyPopulationStep()} — the simulation owns this mutation,
     * not an arbitrary caller.
     *
     * <p>Called on a coarse cadence, not every tick. One pass rebuilds the two immutable snapshots,
     * O(n) total, exactly as the population step does. Iteration is over the creation-ordered list,
     * never the lookup index, so the outcome cannot depend on a hash map's iteration order.
     */
    void applySubsistenceDrift(SimulationRandom random, long tick) {
        if (ordered.isEmpty()) {
            return;
        }

        Map<SettlementId, Settlement> updatedById = new LinkedHashMap<>();
        List<Settlement> updatedInOrder = new ArrayList<>(ordered.size());
        boolean changed = false;
        for (Settlement settlement : ordered) {
            Settlement updated = settlement.withSubsistenceCapacity(
                    SubsistenceDriftSubsystem.nextCapacity(random, tick, settlement));
            updatedById.put(updated.id(), updated);
            updatedInOrder.add(updated);
            changed |= updated != settlement;
        }

        if (changed) {
            this.byId = Map.copyOf(updatedById);
            this.ordered = List.copyOf(updatedInOrder);
        }
    }

    /** The ids of all settlements, in creation order. Diagnostics and tests. */
    public List<SettlementId> ids() {
        List<SettlementId> ids = new ArrayList<>(ordered.size());
        for (Settlement settlement : ordered) {
            ids.add(settlement.id());
        }
        return List.copyOf(ids);
    }
}
