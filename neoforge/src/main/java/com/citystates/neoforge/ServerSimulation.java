package com.citystates.neoforge;

import com.citystates.neoforge.persistence.SavedSimulationState;
import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.building.ConstructionSubsystem;
import com.citystates.simulation.settlement.FoodProductionSubsystem;
import com.citystates.simulation.settlement.HouseholdConsumptionSubsystem;
import com.citystates.simulation.person.WorkRoutineSubsystem;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.data.SimulationDataMigrations;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.person.Persons;
import com.citystates.simulation.settlement.PopulationSubsystem;
import com.citystates.simulation.settlement.Settlements;
import com.citystates.simulation.settlement.SubsistenceDriftSubsystem;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.server.MinecraftServer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStartingEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Owns the single live {@link WorldSimulation} for a running server and decides when it advances.
 *
 * <p>This class owns the live simulation lifecycle: build it from persisted state when a server
 * starts, advance it from the server tick, coordinate bounded automatic person interest, and write
 * it back periodically and on shutdown. There is no client-side counterpart, on purpose.
 *
 * <p>Server-side authority is the invariant this class exists to hold: the world's simulation runs
 * once, in {@code ServerTickEvent}, and never anywhere else.
 */
@EventBusSubscriber(modid = CityStatesMod.MOD_ID)
public final class ServerSimulation {

    /** Roughly once a minute. Simulation progress is cheap to lose, so this is not precious. */
    private static final long SAVE_INTERVAL_TICKS = 1200L;

    /**
     * Live simulations, keyed by the server instance. Keyed by identity because a single-player
     * client can host more than one server in one process across session restarts.
     */
    private static final Map<MinecraftServer, ServerSimulation> ACTIVE = new IdentityHashMap<>();

    private final WorldSimulation simulation;
    private final SavedSimulationState savedState;
    private final PersonProjector personProjector;
    private final PersonInterest personInterest;
    private final BuildingProjector buildingProjector;
    private final boolean persistent;

    private ServerSimulation(WorldSimulation simulation, SavedSimulationState savedState, boolean persistent) {
        this.simulation = simulation;
        this.savedState = savedState;
        this.persistent = persistent;
        this.personProjector = new PersonProjector();
        this.personInterest = new PersonInterest(personProjector);
        this.buildingProjector = new BuildingProjector();
    }

    @SubscribeEvent
    public static void onServerStarting(ServerStartingEvent event) {
        MinecraftServer server = event.getServer();

        SavedSimulationState savedState = server.getDataStorage().computeIfAbsent(SavedSimulationState.TYPE);

        SimulationData restored = SimulationData.fresh();
        Settlements settlements = Settlements.empty();
        Persons persons = Persons.empty();
        Buildings buildings = Buildings.empty();
        Households households = Households.empty();
        WorldHistory history = WorldHistory.empty();
        boolean persistent = true;
        try {
            SimulationData onDisk = savedState.data();
            restored = SimulationDataMigrations.migrate(onDisk);
            settlements = Settlements.restore(restored.settlements());
            persons = Persons.restore(restored.people());
            buildings = Buildings.restore(restored.buildings());
            households = Households.restore(restored.households());
            history = WorldHistory.restore(restored.history());
            if (onDisk.dataVersion() != restored.dataVersion()) {
                CityStatesMod.LOGGER.info("Upgraded simulation data from schema v{} to v{}",
                        onDisk.dataVersion(), restored.dataVersion());
            }
            // Normalise the file to the schema this build writes (a no-op unless a migration ran).
            savedState.applyData(restored);
        } catch (RuntimeException e) {
            // Not a crash: starting a fresh simulation is recoverable, destroying somebody's world
            // data is not. So we keep the bad file exactly as it is and refuse to write this
            // session. This also covers integrity failures such as duplicate settlement ids or
            // history that is out of order, which are just as unreadable as an unknown version.
            // See docs/persistence.md for the policy.
            persistent = false;
            restored = SimulationData.fresh();
            settlements = Settlements.empty();
            persons = Persons.empty();
            buildings = Buildings.empty();
            households = Households.empty();
            history = WorldHistory.empty();
            CityStatesMod.LOGGER.error("Could not read persisted simulation data: {}", e.getMessage());
            CityStatesMod.LOGGER.error(
                    "Simulation will start fresh for this session and nothing will be written back, "
                            + "so the existing data file is preserved for inspection.");
        }

        // The random source is rebuilt from the persisted seed on every load. It is stateless, so
        // there is no cursor to restore: the same seed and the same tick always give the same draw,
        // which is what lets a restarted world continue its random sequence rather than restart it.
        SimulationRandom random = new SimulationRandom(restored.seed());
        SimulationContext context = new SimulationContext(
                SimulationTime.ZERO, new MinecraftWorldView(server.overworld()), settlements, history, random,
                persons, buildings, households);

        // The world's autonomous systems, registered here and nowhere else. All of them run on a
        // coarse cadence: population once per simulated day, subsistence drift once every ten days,
        // building construction once per in-game hour, the work routine once per daily phase
        // boundary, and food production once per simulated day. No player action, no per-tick cost,
        // and settlements, buildings and people themselves remain state that nothing ticks. Order is
        // the order listed: population reacts to the capacity as of the previous drift on a shared
        // boundary, and food production reads the capacity as of the same boundary, which is a
        // fixed, documented rule rather than an accident.
        // See docs/adr/0007-population.md, docs/adr/0010-deterministic-randomness.md,
        // docs/adr/0012-logical-construction.md, docs/adr/0021-work-routine.md and
        // docs/adr/0023-food-production.md.
        WorldSimulation simulation = new WorldSimulation(context, List.of(
                new PopulationSubsystem(), new SubsistenceDriftSubsystem(), new ConstructionSubsystem(),
                new WorkRoutineSubsystem(), new FoodProductionSubsystem(),
                new HouseholdConsumptionSubsystem()));
        simulation.restoreTick(restored.tick());
        int invalidatedProjections = simulation.recoverPersonProjections();

        ServerSimulation active = new ServerSimulation(simulation, savedState, persistent);
        ACTIVE.put(server, active);
        if (persistent && invalidatedProjections > 0) {
            // Persist the conservative restart decision immediately. If the process dies before the
            // periodic save, the next startup safely repeats the same invalidation.
            active.save();
        }
        CityStatesMod.LOGGER.info(
                "City States simulation started at tick {} (data schema v{}, {} settlement(s), "
                        + "{} person(s), {} building(s), {} household(s), {} historical fact(s), "
                        + "{} subsystem(s), seed={}, "
                        + "persistent={}, invalidated projection(s)={}, building construction: {}, "
                        + "building projections: {}, households: {})",
                simulation.tickCount(), restored.dataVersion(), settlements.size(), persons.size(),
                buildings.size(), households.size(), history.size(),
                simulation.subsystemIds().size(), restored.seed(), persistent, invalidatedProjections,
                // Both halves are reported because they can legitimately disagree: a half-built
                // projection is resumed by the poll from exactly this state, and a building whose
                // construction is still running is resumed by the hourly pass. So the line is how an
                // operator sees that a restart picked up where it left off rather than starting
                // again.
                BuildingSummary.constructions(buildings.all()),
                BuildingSummary.projections(buildings.all()),
                // Households are reported for the same reason: nothing in the game shows them, so a
                // world whose households came back is only visible in this line. This was the gap
                // that made a command surface necessary in the first place.
                HouseholdSummary.describe(households.all()));
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        ServerSimulation active = ACTIVE.get(event.getServer());
        if (active == null) {
            return;
        }

        active.simulation.tick();
        active.personInterest.tick(active, event.getServer());
        active.buildingProjector.tick(active, event.getServer());

        if (active.persistent && active.simulation.tickCount() % SAVE_INTERVAL_TICKS == 0L) {
            active.save();
        }
    }

    /**
     * Save before the server's data storage closes. ServerStoppedEvent is too late in the current
     * NeoForge lifecycle to guarantee that a newly dirtied SavedData is flushed.
     */
    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        ServerSimulation active = ACTIVE.get(event.getServer());
        if (active != null) {
            active.save();
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        ServerSimulation active = ACTIVE.remove(event.getServer());
        if (active != null) {
            active.save();
        }
    }

    /** Saves the current logical projection and marks the SavedData dirty. */
    void save() {
        if (!persistent) {
            return;
        }
        savedState.applyData(new SimulationData(
                SimulationData.CURRENT_VERSION,
                simulation.tickCount(),
                simulation.randomSeed(),
                simulation.settlements().all(),
                simulation.persons().all(),
                simulation.buildings().all(),
                simulation.households().all(),
                simulation.history().all()));
    }

    /** The live simulation for a server, if one is running. Exists for tests and diagnostics. */
    static WorldSimulation simulationOf(MinecraftServer server) {
        ServerSimulation active = of(server);
        return active == null ? null : active.simulation;
    }

    /**
     * The active state for a server, or {@code null} if this server has no live simulation. A null
     * server yields null rather than throwing, because a command source can in principle be a
     * console without a server behind it, and "the simulation is not running" is the useful answer.
     */
    static ServerSimulation of(MinecraftServer server) {
        return server == null ? null : ACTIVE.get(server);
    }

    /** The live simulation. The only way to reach simulation state from outside this class. */
    WorldSimulation simulation() {
        return simulation;
    }

    /** The feature-specific physical person projection adapter for this server. */
    PersonProjector personProjector() {
        return personProjector;
    }

    /** The feature-specific player-interest policy, exposed to the in-game boundary test. */
    PersonInterest personInterest() {
        return personInterest;
    }

    /** The feature-specific physical building projection adapter for this server. */
    BuildingProjector buildingProjector() {
        return buildingProjector;
    }

    /**
     * The world's persisted random seed, for the admin status output.
     *
     * <p>Readable but not settable. There is no command to change it, because changing a world's
     * seed is a decision about replaying that world from the beginning rather than an operation the
     * running simulation has; see {@code docs/adr/0010-deterministic-randomness.md}.
     */
    long randomSeed() {
        return simulation.randomSeed();
    }

    /**
     * The schema version of the data this session holds: what was read (after migration), and what
     * would be written. An administrator reading a status line wants to know the version of their
     * save, not only the version this build prefers.
     */
    int dataVersion() {
        return savedState.data().dataVersion();
    }

    /**
     * True when the load failed and this session is forbidden from writing. Read-only, because the
     * whole point of the policy in {@link #onServerStarting} is that an unreadable save is preserved
     * untouched — an operator needs to know that is the state they are in.
     */
    boolean readOnlySession() {
        return !persistent;
    }
}
