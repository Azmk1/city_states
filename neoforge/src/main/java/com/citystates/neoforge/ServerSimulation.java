package com.citystates.neoforge;

import com.citystates.neoforge.persistence.CodecSavePreparer;
import com.citystates.neoforge.persistence.SavedSimulationState;
import com.citystates.neoforge.persistence.SimulationPersistenceService;
import com.citystates.simulation.FreshWorld;
import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.building.ConstructionSubsystem;
import com.citystates.simulation.demography.FertilitySubsystem;
import com.citystates.simulation.demography.MortalitySubsystem;
import com.citystates.simulation.settlement.FoodProductionSubsystem;
import com.citystates.simulation.settlement.HouseholdConsumptionSubsystem;
import com.citystates.simulation.person.WorkRoutineSubsystem;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.Subsystem;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.data.SimulationDataMigrations;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.person.EndedPairs;
import com.citystates.simulation.person.PairingSubsystem;
import com.citystates.simulation.person.Persons;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.Settlements;
import com.citystates.simulation.settlement.SubsistenceDriftSubsystem;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.LevelEvent;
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

    /**
     * The durability service that owns the simulation file, or {@code null} in a read-only session.
     *
     * <p>Null is not a missing dependency: a session that could not read its save is a session with no
     * write path at all, and the null is how that is expressed rather than a flag checked at every call
     * site. See {@link #onServerStarting}.
     */
    private final SimulationPersistenceService persistence;

    private ServerSimulation(WorldSimulation simulation, SavedSimulationState savedState,
            SimulationPersistenceService persistence, boolean persistent) {
        this.simulation = simulation;
        this.savedState = savedState;
        this.persistence = persistence;
        this.persistent = persistent;
        this.personProjector = new PersonProjector();
        this.personInterest = new PersonInterest(personProjector);
        this.buildingProjector = new BuildingProjector();
    }

    @SubscribeEvent
    public static void onServerStarting(ServerStartingEvent event) {
        MinecraftServer server = event.getServer();

        // Whether this world has ever recorded a simulation, asked of the world's own save directory
        // before the storage is consulted. This is the create/load discriminator, and it is asked here
        // because nothing downstream can answer it: a missing file and a real file both produce a
        // SimulationData, and a migrated world carries the current schema version exactly as a
        // bootstrapped one does. The file's existence is the world's own durable record that it has
        // begun, and it is what makes bootstrap exactly-once across restarts, extinction and
        // migration alike. See docs/adr/0048-fresh-world-bootstrap.md.
        boolean simulationDocumentOnDisk = Files.exists(simulationFile(server));

        SavedSimulationState savedState = server.getDataStorage().computeIfAbsent(SavedSimulationState.TYPE);

        SimulationData restored = SimulationData.fresh();
        Settlements settlements = Settlements.empty();
        Persons persons = Persons.empty();
        Buildings buildings = Buildings.empty();
        Households households = Households.empty();
        WorldHistory history = WorldHistory.empty();
        EndedPairs endedPairs = EndedPairs.empty();
        boolean persistent = true;
        boolean migrated = false;
        boolean bootstrapped = false;
        try {
            SimulationData onDisk = savedState.data();
            restored = SimulationDataMigrations.migrate(onDisk);
            settlements = Settlements.restore(restored.settlements());
            persons = Persons.restore(restored.people());
            buildings = Buildings.restore(restored.buildings());
            households = Households.restore(restored.households());
            history = WorldHistory.restore(restored.history());
            // Pairs that ended before this session are canonical relationship state, so they come back
            // exactly as they were written — including the ones a migration archived without a tick.
            // A pair whose end this world never witnessed is a pair this world must not pretend to
            // have dated (docs/adr/0054-relationship-lifecycle.md).
            endedPairs = EndedPairs.restore(restored.endedPairs());
            if (onDisk.dataVersion() != restored.dataVersion()) {
                CityStatesMod.LOGGER.info("Upgraded simulation data from schema v{} to v{}",
                        onDisk.dataVersion(), restored.dataVersion());
                migrated = true;
            }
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
            endedPairs = EndedPairs.empty();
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
                persons, buildings, households, endedPairs);

        // The world's autonomous systems, registered here and nowhere else. All of them run on a
        // coarse cadence: subsistence drift once every ten days, building construction once per
        // in-game hour, the work routine once per daily phase boundary, food production and household
        // consumption once per simulated day, and fertility and mortality once every thirty days. No
        // player action, no per-tick cost, and settlements, buildings and people themselves remain
        // state that nothing ticks. Order is the order listed: food production reads the capacity as of
        // the last drift on the same boundary that consumption spends on, and **mortality is listed
        // after fertility because the tie-break is a refusal** — a birth proposed in the same window
        // commits while the parent is alive, rather than being silently refused because a sibling
        // subsystem ran first. Both are fixed, documented rules rather than accidents
        // (docs/adr/0044-mortality-v1-research.md §9).
        //
        // Fertility and mortality are the first registered systems that can change who exists, and
        // three things about them are worth saying where they are registered rather than only in their
        // own files. First, neither can manufacture or erase a human on its own: each proposes
        // through the demographic seam and a canonical transaction commits it, so a settlement's
        // population still moves only when an identity operation moves it
        // (docs/adr/0035-demographic-authority.md). Second, **a world founded by this build begins
        // with dated people and immediate candidates** — the fresh-world beginning commits a founding
        // population whose every member has a recorded birth time, so the loop below has something to
        // act on from its first window (docs/adr/0049-founding-population-policy.md). A world loaded
        // from an older save is the other case: every identity an operator command created has no
        // stored birth time, so it has no age and can never be a fertility candidate, and A4
        // deliberately does not backfill one (docs/adr/0043-fertility-v1-policy.md). Third, **the same
        // gap gives mortality a legacy save's whole population**: such identities are undated, so they
        // face the fallback hazard rather than the age curve, which is why an older save starts losing
        // people shortly after this subsystem is registered. The fallback's rate was measured for
        // exactly that population (docs/adr/0044-mortality-v1-research.md §11), and a founded world
        // uses it for nobody.
        // See docs/adr/0007-population.md, docs/adr/0010-deterministic-randomness.md,
        // docs/adr/0012-logical-construction.md, docs/adr/0021-work-routine.md,
        // docs/adr/0023-food-production.md and docs/adr/0039-fertility-v1.md.
        WorldSimulation simulation = new WorldSimulation(context, productionSubsystems());
        // The load-time authority transition, reported rather than silent. A settlement's stored
        // population is a projection of the living identities that belong to it, so a file whose two
        // statements about who is present disagree is corrected as it loads
        // (docs/adr/0035-demographic-authority.md). One line per settlement, naming both numbers,
        // because a count moving from 198 to 34 is something an operator has to be able to see; a
        // world that arrives already agreeing says nothing at all, which is the common case.
        for (Settlements.PopulationCorrection correction : simulation.populationCorrections()) {
            CityStatesMod.LOGGER.info(
                    "Settlement {} (\"{}\") stored population {} disagrees with the {} living "
                            + "identities recorded there; the identities are authoritative, so the "
                            + "count is now {}, and no person was created or removed.",
                    correction.settlementId().value(), correction.settlementName(),
                    correction.storedPopulation(), correction.livingIdentities(),
                    correction.livingIdentities());
        }
        simulation.restoreTick(restored.tick());

        // A genuinely new world begins here, and only here: the epoch, the settlement, and the
        // population it starts with, in one operation that has no separable half.
        //
        // **The order of this method is the durable guarantee, and it is the reason there is no flush
        // between the two halves of a beginning.** The provenance question is asked before anything is
        // read; the beginning is one call; and the first persistence request happens further down, after
        // it, and nowhere before it. Once a founding population exists, a document recording a world
        // with an epoch and a settlement and nobody in it is not a state this code can be interrupted
        // into, because it is not a state this code ever holds: a refusal out of the founding
        // transaction aborts startup with nothing written, so the next boot re-runs the identical
        // operation rather than inheriting a world that has been recorded as begun and can never be
        // populated (docs/adr/0049-founding-population-policy.md).
        //
        // The anchor is the world's own spawn point, read from the level data. That is the only
        // location a new world truthfully offers: inventing coordinates would be a fabricated
        // geography, exactly as inventing a name would be a fabricated one, and the settlement's name
        // is left absent for that reason (schema 23). No chunk is loaded, no player is consulted and no
        // entity is touched by reading it.
        if (persistent && FreshWorld.isGenuinelyNew(simulationDocumentOnDisk, restored)) {
            BlockPos spawn = server.overworld().getRespawnData().pos();
            FreshWorld.Beginning beginning = FreshWorld.begin(simulation,
                    WorldPosition.overworld(spawn.getX(), spawn.getZ()));
            bootstrapped = true;
            CityStatesMod.LOGGER.info(
                    "This world has never been simulated, so it begins at epoch tick {}: settlement"
                            + " {} at {} ({}, {}), unnamed, hosting {} founder(s) with recorded birth"
                            + " times and no names, no parents and no history. The whole of it is written"
                            + " by the first flush, so that it is never begun again.",
                    FreshWorld.EPOCH_TICKS, beginning.settlement().id().value(),
                    beginning.settlement().location().dimension(), beginning.settlement().location().x(),
                    beginning.settlement().location().z(), beginning.founders().size());
        }

        int invalidatedProjections = simulation.recoverPersonProjections();

        // The durability service owns the file from here on, and it is created only for a session that
        // is allowed to write: an unreadable save leaves the file exactly as it is, which means having no
        // writer at all rather than a writer that is careful.
        SimulationPersistenceService persistence = persistent
                ? new SimulationPersistenceService(simulationFile(server), new CodecSavePreparer(),
                        (message, cause) -> CityStatesMod.LOGGER.error(
                                "Simulation persistence: {}", message, cause))
                : null;

        ServerSimulation active = new ServerSimulation(simulation, savedState, persistence, persistent);
        // Now that this record is only how the file is read, it must not be dirty: a dirty record is one
        // the game's flush encodes and writes itself, which would put a second, slower writer on the same
        // file. It can be dirty here without anybody asking — the storage dirties the record it creates
        // when a file is missing or unreadable — so the guarantee is made explicitly, every session.
        savedState.keepClean();
        ACTIVE.put(server, active);
        if (persistent && (invalidatedProjections > 0 || migrated || bootstrapped)) {
            // Persist the conservative restart decision immediately, and normalise a migrated file to the
            // schema this build writes. Both are the same request: make the state the world is in now the
            // generation the next flush commits. If the process dies before that flush, the next startup
            // repeats the same invalidation (or migration) safely. A newly begun world is requested for the
            // same reason and one more: writing its document is what records that it has begun, and the
            // state this request commits **already contains the founding population**, because the
            // beginning above runs to completion before this line is reached. That is the whole of the
            // first-save boundary — there is one request, it is here, and it is after the founders exist.
            active.requestSave();
        }
        CityStatesMod.LOGGER.info(
                "City States simulation started at tick {} (data schema v{}, {} settlement(s), "
                        + "{} person(s), {} building(s), {} household(s), {} historical fact(s), "
                        + "{} subsystem(s), seed={}, "
                        + "persistent={}, invalidated projection(s)={}, population correction(s)={}, "
                        + "fresh bootstrap={}, "
                        + "building construction: {}, "
                        + "building projections: {}, households: {})",
                simulation.tickCount(), restored.dataVersion(), settlements.size(), persons.size(),
                buildings.size(), households.size(), history.size(),
                simulation.subsystemIds().size(), restored.seed(), persistent, invalidatedProjections,
                simulation.populationCorrections().size(), bootstrapped,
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
            active.requestSave();
        }
    }

    /**
     * Makes the simulation's file durable inside a flush the game is already performing.
     *
     * <p>{@code LevelEvent.Save} is posted inside {@code ServerLevel.save}, which every flush path
     * ({@code MinecraftServer.saveAllChunks}) calls before it writes saved data — for autosave, for
     * {@code /save-all} and for shutdown alike. So this hook is a durability flush rather than a timer:
     * when it returns, the simulation's file holds the newest generation the server asked for, and the
     * command or the autosave that triggered it can report success truthfully.
     *
     * <p>It fires once per level, and the extra firings are harmless: the second one finds the required
     * generation already committed and does nothing.
     */
    @SubscribeEvent
    public static void onLevelSave(LevelEvent.Save event) {
        if (!(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        ServerSimulation active = ACTIVE.get(level.getServer());
        if (active != null) {
            active.flushPersistence();
        }
    }

    /**
     * Make the newest generation durable and drain the persistence service before the server's data
     * storage closes.
     *
     * <p>ServerStoppedEvent is too late in the current NeoForge lifecycle: by then the storage is
     * closed, and the point of this hook is that the newest canonical generation is on disk before
     * anything starts shutting down. The newest state is requested first, so what gets committed is the
     * world as it is now rather than as it was at the last interval — the same thing the previous design
     * did by marking the record dirty on the way out.
     *
     * <p>The flush is explicit rather than left to the drain inside {@code close}, and that is deliberate:
     * a commit performed by the drain is a commit nothing reports, and a shutdown is exactly the moment
     * where "which generation is on disk" is worth a line in the log. Both do the same thing, so the
     * second one finds the generation already committed and writes nothing.
     */
    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        ServerSimulation active = ACTIVE.get(event.getServer());
        if (active != null) {
            active.requestSave();
            active.flushPersistence();
            active.closePersistence();
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        ServerSimulation active = ACTIVE.remove(event.getServer());
        if (active != null) {
            active.closePersistence();
        }
    }

    /**
     * Makes the current world the generation the next flush will commit, and returns immediately.
     *
     * <p>This is what used to be "save": the deliberate request that the state as of right now is worth
     * persisting. It is called from the world's own interval and from the commands and projections that
     * change something an operator would be annoyed to lose. It is deliberately <b>not</b> called from any
     * per-tick or per-mutation path inside the simulation: capturing a generation costs a copy of
     * history, and coalescing means a burst of requests prepares one file rather than many.
     *
     * <p>A request is not durability. The file changes at a flush — autosave, {@code /save-all} or
     * shutdown — which is the cadence this project has always had.
     */
    void requestSave() {
        if (persistence == null) {
            return;
        }
        persistence.request(simulation.captureSnapshot());
    }

    /**
     * Makes the required generation durable, on this thread, inside a flush.
     *
     * <p>Promotes a prepared candidate when one is fresh enough and prepares the document here when it is
     * not, so this never reports success for work that is only queued and never commits a stale world.
     */
    void flushPersistence() {
        if (persistence == null) {
            return;
        }
        keepTheGameOutOfTheFile();
        SimulationPersistenceService.Commit commit = persistence.commitForFlush();
        if (commit == SimulationPersistenceService.Commit.FAILED) {
            CityStatesMod.LOGGER.error("The simulation file was not written: {} may be stale. {}",
                    savedState.TYPE.id(), persistence.state().lastFailure());
            return;
        }
        if (commit == SimulationPersistenceService.Commit.PROMOTED
                || commit == SimulationPersistenceService.Commit.SYNCHRONOUS) {
            // Worth a line either way: which of the two happened is exactly what an operator wants to
            // know when a save felt slow, and the fallback is the visible case where the background
            // worker did not keep up with the flush.
            CityStatesMod.LOGGER.info("Simulation file committed at tick {} by {} (generation {})",
                    simulation.tickCount(),
                    commit == SimulationPersistenceService.Commit.PROMOTED
                            ? "promoting a prepared file"
                            : "a synchronous preparation, because nothing fresh was prepared",
                    persistence.state().committed());
        }
    }

    /**
     * Stops the persistence worker, after making the newest required generation durable.
     *
     *
     * <p>Idempotent, because the server is stopped through more than one event and both want the same
     * guarantee. After this the flush hook still runs — the game saves again on its way out — and finds
     * the generation already committed.
     */
    void closePersistence() {
        if (persistence != null) {
            persistence.close();
        }
    }

    /**
     * Guards the one way the game could end up writing this file itself.
     *
     * <p>Only this mod ever dirties the record, so a dirty record here is a bug worth seeing in the log —
     * and it is cleared rather than logged and left, because leaving it would let the game's own encoder
     * overwrite the file with a document from an older generation. Doing it inside the flush, before the
     * storage reads the flag, is what makes the guarantee unconditional rather than hopeful.
     */
    private void keepTheGameOutOfTheFile() {
        if (savedState.isDirty()) {
            CityStatesMod.LOGGER.error(
                    "The simulation saved-data record was dirty, which would have made the game write the "
                            + "file as well; clearing it and leaving the persistence service as the only writer.");
            savedState.keepClean();
        }
    }

    /**
     * Where this world's simulation file lives.
     *
     * <p>Derived from the registered type the same way the game's own storage derives it — the identifier
     * with {@code .dat} appended, resolved against the world's data directory — so the service writes the
     * file the game reads rather than a path that merely looks like it.
     */
    private static Path simulationFile(MinecraftServer server) {
        return SavedSimulationState.TYPE.id().withSuffix(".dat")
                .resolveAgainst(server.getWorldPath(LevelResource.DATA));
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

    /**
     * The subsystems a real server registers, in dispatch order.
     *
     * <p><b>This exists so the list has one owner.</b> A4.6's falsification pass found that three
     * harnesses and a test each wrote down what they believed the production set was, and that the
     * one assertion guarding them compared a list with itself — so registering a sixth subsystem
     * left every measurement describing a world the server does not run, and nothing failed. The fix
     * recorded there was to correct the copies; the hole was left open.
     *
     * <p>It is not closed with a registry, because a registry is generalized infrastructure and this
     * is one list. What it is closed with is a method a test can read, so the ids a server actually
     * registers are asserted in one place rather than copied into four.
     *
     * @return a fresh list of fresh subsystems; a caller may mutate it without affecting the next
     *     call, because these hold no state between ticks
     */
    static List<Subsystem> productionSubsystems() {
        return List.of(
                new SubsistenceDriftSubsystem(), new ConstructionSubsystem(),
                new WorkRoutineSubsystem(), new FoodProductionSubsystem(),
                new HouseholdConsumptionSubsystem(), new PairingSubsystem(), new FertilitySubsystem(),
                new MortalitySubsystem());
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
     * The schema version of the file: what was read (after migration), and what this build writes.
     *
     * <p>An administrator reading a status line wants to know the version of their save, not only the
     * version this build prefers. Until this session has committed anything, that is the version the
     * file was read as; from its first commit onward it is this build's version, because every document
     * a snapshot produces is written in the current schema. Read from the persistence service rather
     * than from a fresh document, deliberately: building a document to answer a diagnostic would cost
     * the same hundreds of milliseconds the write path exists to avoid.
     */
    int dataVersion() {
        return persistence != null && persistence.state().committed() > 0L
                ? SimulationData.CURRENT_VERSION
                : savedState.data().dataVersion();
    }

    /** The persistence service's own state, or {@code null} when this session cannot write. */
    SimulationPersistenceService.State persistenceState() {
        return persistence == null ? null : persistence.state();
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
