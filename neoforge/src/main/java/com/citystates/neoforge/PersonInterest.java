package com.citystates.neoforge;

import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonId;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * The small V1 player-interest policy for logical people.
 *
 * <p>The core's semantic location supplies the interest anchor: settlement affiliation for
 * {@code AT_SETTLEMENT}, or household → home building for {@code AT_HOME}. This class resolves that
 * logical anchor to a physical surface position only after the target chunk is already fully loaded
 * and entity-ticking. No chunk request here can load or generate a chunk.
 *
 * <p>The check is deliberately a once-per-second server-side poll rather than a movement event or a
 * per-tick scan. It snapshots the small online-player list once, then visits people round-robin in
 * creation order.
 * A materialization uses the existing {@link PersonProjector}; this is not a second projection path.
 * The inner radius is the acquisition threshold and the larger outer radius is the retention
 * threshold, providing hysteresis without a second state machine.
 *
 * <p>Automatic ownership is kept only in this server adapter. An explicit operator materialization
 * removes the person from the automatic set, so the debugging command remains useful when no player
 * is nearby. Explicit dematerialization likewise releases automatic ownership. The set is not
 * persisted and is never written into a logical person. Physical mutations are capped per poll so a
 * large world change drains as a resumable backlog instead of monopolising one server tick.
 */
final class PersonInterest {

    /** A bounded once-per-second poll; the simulation clock remains the cadence authority. */
    static final int CHECK_INTERVAL_TICKS = 20;

    /** Acquire an abstract projection when a player is at or inside this horizontal radius. */
    static final double MATERIALIZE_RADIUS = 32.0;

    /** Keep an automatic projection while any player is at or inside this larger radius. */
    static final double RETAIN_RADIUS = 48.0;

    /** Hard cap on entity/logical projection mutations attempted by one bounded poll. */
    static final int MAX_PHYSICAL_CHANGES_PER_CHECK = 16;

    private static final double MATERIALIZE_RADIUS_SQUARED = MATERIALIZE_RADIUS * MATERIALIZE_RADIUS;
    private static final double RETAIN_RADIUS_SQUARED = RETAIN_RADIUS * RETAIN_RADIUS;
    private static final Heightmap.Types SURFACE_HEIGHTMAP = Heightmap.Types.MOTION_BLOCKING_NO_LEAVES;

    private final PersonProjector projector;
    private int nextPersonIndex;

    PersonInterest(PersonProjector projector) {
        this.projector = Objects.requireNonNull(projector, "projector");
    }

    /** Runs only on the bounded cadence; the caller invokes this from the server tick. */
    void tick(ServerSimulation active, MinecraftServer server) {
        Objects.requireNonNull(active, "active");
        Objects.requireNonNull(server, "server");
        if (!isCheckTick(active.simulation().tickCount())) {
            return;
        }
        update(active, server);
    }

    private void update(ServerSimulation active, MinecraftServer server) {
        List<PlayerSnapshot> players = snapshotPlayers(server);
        List<Person> people = active.simulation().persons().all();
        if (people.isEmpty()) {
            nextPersonIndex = 0;
            return;
        }

        int physicalChanges = 0;
        int examined = 0;
        while (examined < people.size() && hasPhysicalBudget(physicalChanges)) {
            int index = Math.floorMod(nextPersonIndex, people.size());
            nextPersonIndex = (index + 1) % people.size();
            Person person = people.get(index);
            examined++;

            PersonId id = person.id();
            boolean automatic = projector.isAutomaticProjection(id);

            // Explicit operator projections are outside the automatic policy. They remain available
            // for debugging until the operator explicitly dematerializes them.
            if (person.projectionActive() && !automatic) {
                continue;
            }

            if (players.isEmpty()) {
                if (automatic) {
                    dematerializeAutomatic(active, server, id);
                    physicalChanges++;
                }
                continue;
            }

            Optional<WorldPosition> physicalAnchor = active.simulation().materializationAnchor(person);
            Optional<WorldPosition> semanticAnchor = physicalAnchor.isPresent()
                    ? physicalAnchor
                    : active.simulation().locationAnchor(person);
            if (semanticAnchor.isEmpty()) {
                // SimulationData rejects unresolved references. Skipping remains the safe response
                // if a malformed runtime state is ever assembled outside that load path.
                continue;
            }

            boolean loaded = person.projectionActive()
                    && projector.loadedProjection(server, id).isPresent();
            Relevance relevance = relevance(players, semanticAnchor.orElseThrow());
            ProjectionAction action = action(
                    person.alive(), person.projectionActive(), automatic, loaded,
                    relevance, physicalAnchor.isPresent());
            if (action == ProjectionAction.MATERIALIZE) {
                if (materializeAtSemanticAnchor(active, server, person)) {
                    physicalChanges++;
                }
            } else if (action == ProjectionAction.DEMATERIALIZE) {
                dematerializeAutomatic(active, server, id);
                physicalChanges++;
            }
        }
    }

    static boolean isCheckTick(long simulationTick) {
        return simulationTick >= 0L && simulationTick % CHECK_INTERVAL_TICKS == 0L;
    }

    static boolean hasPhysicalBudget(int physicalChanges) {
        return physicalChanges >= 0 && physicalChanges < MAX_PHYSICAL_CHANGES_PER_CHECK;
    }

    /** The one feature-specific transition selected from logical, ownership and relevance state. */
    static ProjectionAction action(
            boolean alive, boolean projectionActive, boolean automatic, boolean projectionLoaded,
            Relevance relevance) {
        return action(alive, projectionActive, automatic, projectionLoaded, relevance, true);
    }

    /** The one transition, additionally gated on the semantic location having a safe physical anchor. */
    static ProjectionAction action(
            boolean alive, boolean projectionActive, boolean automatic, boolean projectionLoaded,
            Relevance relevance, boolean physicalAnchorReady) {
        Objects.requireNonNull(relevance, "relevance");
        if (!alive) {
            return ProjectionAction.NONE;
        }
        if (projectionActive && !automatic) {
            return ProjectionAction.NONE;
        }
        if (!projectionActive) {
            return relevance.withinMaterializeRadius() && physicalAnchorReady
                    ? ProjectionAction.MATERIALIZE : ProjectionAction.NONE;
        }
        if (!relevance.withinRetainRadius()) {
            return ProjectionAction.DEMATERIALIZE;
        }
        return projectionLoaded || !physicalAnchorReady
                ? ProjectionAction.NONE : ProjectionAction.MATERIALIZE;
    }

    /** Computes whether any current player is inside each threshold for one semantic anchor. */
    static Relevance relevance(List<PlayerSnapshot> players, WorldPosition anchor) {
        Objects.requireNonNull(players, "players");
        Objects.requireNonNull(anchor, "anchor");
        boolean withinMaterialize = false;
        boolean withinRetain = false;
        for (PlayerSnapshot player : players) {
            if (!player.dimensionId().equals(anchor.dimension().id())) {
                continue;
            }
            double dx = player.x() - anchor.x();
            double dz = player.z() - anchor.z();
            double distanceSquared = dx * dx + dz * dz;
            withinMaterialize |= distanceSquared <= MATERIALIZE_RADIUS_SQUARED;
            withinRetain |= distanceSquared <= RETAIN_RADIUS_SQUARED;
        }
        return new Relevance(withinMaterialize, withinRetain);
    }

    /** The production materialization seam, shared with the in-world semantic-anchor test. */
    boolean materializeAtSemanticAnchor(ServerSimulation active, MinecraftServer server, Person person) {
        Objects.requireNonNull(active, "active");
        Objects.requireNonNull(server, "server");
        Objects.requireNonNull(person, "person");
        Optional<WorldPosition> anchor = active.simulation().materializationAnchor(person);
        return anchor.isPresent()
                && materializeIfReady(active, server, person.id(), anchor.orElseThrow());
    }

    private boolean materializeIfReady(
            ServerSimulation active, MinecraftServer server, PersonId id, WorldPosition anchor) {
        ServerLevel level = level(server, anchor.dimension().id());
        if (level == null) {
            return false;
        }
        Optional<BlockPos> position = readySurfacePosition(level, anchor);
        if (position.isEmpty()) {
            return false;
        }
        try {
            projector.materializeAutomatic(active, level, position.orElseThrow(), id);
            return true;
        } catch (RuntimeException e) {
            CityStatesMod.LOGGER.warn(
                    "Could not automatically materialize person {} at {}: {}",
                    id.value(), anchor, e.getMessage(), e);
            return true;
        }
    }

    private void dematerializeAutomatic(ServerSimulation active, MinecraftServer server, PersonId id) {
        try {
            projector.dematerializeAutomatic(active, server, id);
        } catch (RuntimeException e) {
            // Keep the server tick alive. If the logical state was not changed, the automatic marker
            // remains and the next poll retries rather than silently losing ownership.
            CityStatesMod.LOGGER.warn("Could not automatically dematerialize person {}: {}", id.value(), e.getMessage(), e);
        }
    }

    private static List<PlayerSnapshot> snapshotPlayers(MinecraftServer server) {
        List<ServerPlayer> players = server.getPlayerList().getPlayers();
        if (players.isEmpty()) {
            return List.of();
        }
        List<PlayerSnapshot> snapshots = new ArrayList<>(players.size());
        for (ServerPlayer player : players) {
            ServerLevel level = player.level();
            snapshots.add(new PlayerSnapshot(
                    level.dimension().identifier().toString(), player.getX(), player.getZ()));
        }
        return List.copyOf(snapshots);
    }

    private static ServerLevel level(MinecraftServer server, String dimensionId) {
        ResourceKey<Level> key = ResourceKey.create(Registries.DIMENSION, Identifier.parse(dimensionId));
        return server.getLevel(key);
    }

    /**
     * Resolves only an already-loaded, entity-ticking target chunk. In particular, this deliberately
     * uses getChunkNow rather than getChunk/getChunkAt, whose loading overloads could force work.
     */
    static Optional<BlockPos> readySurfacePosition(ServerLevel level, WorldPosition anchor) {
        int chunkX = anchor.x() >> 4;
        int chunkZ = anchor.z() >> 4;
        LevelChunk chunk = level.getChunkSource().getChunkNow(chunkX, chunkZ);
        if (chunk == null
                || !level.isPositionTickingWithEntitiesLoaded(ChunkPos.pack(chunkX, chunkZ))
                || !chunk.hasPrimedHeightmap(SURFACE_HEIGHTMAP)) {
            return Optional.empty();
        }
        int y = chunk.getHeight(SURFACE_HEIGHTMAP, anchor.x() & 15, anchor.z() & 15) + 1;
        if (y < level.getMinY() || y > level.getMaxY()) {
            return Optional.empty();
        }
        return Optional.of(new BlockPos(anchor.x(), y, anchor.z()));
    }

    /** A server-thread snapshot of the only physical state used by the interest check. */
    record PlayerSnapshot(String dimensionId, double x, double z) {
        PlayerSnapshot {
            Objects.requireNonNull(dimensionId, "dimensionId");
        }
    }

    record Relevance(boolean withinMaterializeRadius, boolean withinRetainRadius) {
    }

    enum ProjectionAction {
        NONE,
        MATERIALIZE,
        DEMATERIALIZE
    }
}
