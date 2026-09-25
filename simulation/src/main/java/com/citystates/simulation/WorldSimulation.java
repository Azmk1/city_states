package com.citystates.simulation;

import com.citystates.simulation.history.PersonDied;
import com.citystates.simulation.history.SettlementFounded;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.person.Persons;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * The root of the simulation: an ordered set of subsystems plus the clock that drives them.
 *
 * <p>Ownership and lifetime: exactly one instance per running server, owned by the glue module,
 * advanced from the server tick only. There is no global or static accessor here on purpose, so
 * that a second instance (tests, a second world) is always possible.
 *
 * <p>Cost model: a tick advances the clock once and then calls only those subsystems whose
 * declared cadence is due. Nothing in this class iterates the world, and nothing iterates
 * settlements or history either: they are state, not systems, and they cost nothing per tick until
 * some subsystem decides to look at them.
 *
 * <p>This is also where operations that must keep more than one part of the world consistent live.
 * Founding a settlement and recording a person's death each create a state change and its
 * historical fact together, so no caller has to remember to do both.
 */
public final class WorldSimulation {

    private final SimulationContext context;
    private final List<Subsystem> subsystems;

    /**
     * @param context the clock, world view, settlements and history handed to subsystems
     * @param subsystems subsystems in a fixed, deterministic order; ids must be unique
     */
    public WorldSimulation(SimulationContext context, List<Subsystem> subsystems) {
        this.context = Objects.requireNonNull(context, "context");
        this.subsystems = validate(subsystems);
    }

    /** The most recent tick this simulation has processed. */
    public long tickCount() {
        return context.time().tick();
    }

    /** Subsystem ids in dispatch order, for startup logging and diagnostics. */
    public List<String> subsystemIds() {
        return subsystems.stream().map(Subsystem::id).toList();
    }

    /** The world's settlements. Owned by the context; this is a convenience accessor for the glue. */
    public Settlements settlements() {
        return context.settlements();
    }

    /** The world's people. Owned by the context and never advanced merely because they exist. */
    public Persons persons() {
        return context.persons();
    }

    /** The world's history. Owned by the context; this is a convenience accessor for the glue. */
    public WorldHistory history() {
        return context.history();
    }

    /**
     * The world's random seed, as loaded from persistence or as supplied at construction.
     *
     * <p>Read-only. There is deliberately no way to reseed a running world: the seed identifies the
     * world's random history, and changing it mid-life would silently fork that history in two.
     * See {@code docs/adr/0010-deterministic-randomness.md}.
     */
    public long randomSeed() {
        return context.random().seed();
    }

    /**
     * Founds a settlement at the current simulation time, and records that it happened.
     *
     * <p>This is the operation, rather than a convenience on top of one: the settlement and its
     * historical fact are created together here because a settlement that exists with no record of
     * having been founded is a world whose history has a hole in it, and nothing outside this method
     * should have to remember that.
     *
     * <p>{@link Settlements#create} remains the raw storage primitive and records nothing; calling it
     * directly is how tests build worlds, and it deliberately bypasses history so that the two paths
     * can be told apart.
     *
     * @param name the settlement's display name
     * @param location where it is; the dimension is part of the location
     * @return the settlement that was founded
     */
    public Settlement foundSettlement(String name, WorldPosition location) {
        Settlement settlement = context.settlements().create(name, context.time(), location);
        context.history().record(new SettlementFounded(settlement.foundedAt(), settlement));
        return settlement;
    }

    /** Creates a person associated with an existing settlement. */
    public Person createPerson(String name, SettlementId settlementId) {
        Objects.requireNonNull(settlementId, "settlementId");
        if (!context.settlements().find(settlementId).isPresent()) {
            throw new IllegalArgumentException("no settlement with id " + settlementId.value());
        }
        return context.persons().create(name, settlementId);
    }

    /**
     * Starts one new physical projection generation for an existing person.
     *
     * <p>The core allocates only the logical fencing token. The adapter may then create an entity;
     * no entity type, UUID or world position enters the simulation.
     */
    public Person materializePerson(PersonId id) {
        return context.persons().beginMaterialization(id);
    }

    /** Invalidates the current physical projection generation without removing the logical person. */
    public Person dematerializePerson(PersonId id) {
        return context.persons().endMaterialization(id);
    }

    /**
     * Records the death of the one projection epoch that is current for this logical person.
     *
     * <p>The state transition and its historical fact are committed together by this domain
     * operation. Entity state is never copied over a person. A stale epoch, an inactive projection
     * or a duplicate death notification is ignored, so this method is idempotent.
     *
     * @return whether this call recorded the transition and its fact
     */
    public boolean recordPersonDeath(PersonId id, long projectionEpoch) {
        var dead = context.persons().markDead(id, projectionEpoch);
        if (dead.isEmpty()) {
            return false;
        }
        context.history().record(new PersonDied(context.time(), dead.orElseThrow()));
        return true;
    }

    /**
     * Invalidates projection generations restored from persistence. V1 never guesses that a
     * physical entity survived a restart; loaded entities with old metadata are stale by fencing.
     */
    public int recoverPersonProjections() {
        return context.persons().invalidateActiveProjections();
    }

    /**
     * Restores the clock from persisted state. The next {@link #tick()} processes
     * {@code restoredTick + 1}, so restarting a world never re-runs or skips a tick.
     */
    public void restoreTick(long restoredTick) {
        context.setTime(SimulationTime.of(restoredTick));
    }

    /** Advances the simulation by exactly one tick. */
    public void tick() {
        context.setTime(context.time().advance());
        long currentTick = context.time().tick();
        for (Subsystem subsystem : subsystems) {
            if (currentTick % subsystem.intervalTicks() == 0L) {
                subsystem.tick(context);
            }
        }
    }

    private static List<Subsystem> validate(List<Subsystem> subsystems) {
        Objects.requireNonNull(subsystems, "subsystems");
        List<Subsystem> copy = new ArrayList<>(subsystems.size());
        Set<String> ids = new HashSet<>();
        for (Subsystem subsystem : subsystems) {
            Objects.requireNonNull(subsystem, "subsystem");
            String id = Objects.requireNonNull(subsystem.id(), "subsystem id");
            if (id.isBlank()) {
                throw new IllegalArgumentException("subsystem id must not be blank");
            }
            if (!ids.add(id)) {
                throw new IllegalArgumentException("duplicate subsystem id: " + id);
            }
            if (subsystem.intervalTicks() < 1L) {
                throw new IllegalArgumentException(
                        "subsystem " + id + " declared a non-positive interval: " + subsystem.intervalTicks());
            }
            copy.add(subsystem);
        }
        return List.copyOf(copy);
    }
}
