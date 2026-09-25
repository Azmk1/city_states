package com.citystates.neoforge;

import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldDimension;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.history.HistoricalFact;
import com.citystates.simulation.history.PersonDied;
import com.citystates.simulation.history.SettlementFounded;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.permissions.PermissionCheck;
import net.minecraft.world.entity.Entity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/**
 * The server-side operator commands for inspecting and exercising the simulation.
 *
 * <p>This is deliberately development and administrative tooling, not gameplay: there is no client
 * command, no tab completion of world content beyond the three vanilla dimension ids, and nothing
 * here can do what a settlement's own API does not already allow. It exists so a developer can
 * drive the world and read its state without hand-editing a save file — which, before this existed,
 * was the only way to put a settlement in the world at all.
 *
 * <p>Three properties are load-bearing:
 *
 * <ol>
 *   <li><b>Every mutating command goes through {@link WorldSimulation}.</b> {@code found} calls
 *       {@link WorldSimulation#foundSettlement}, which creates the settlement <i>and</i> records its
 *       founding fact. Nothing here reaches into {@code Settlements}, so a command cannot leave the
 *       world in a state the model itself would have refused to build.
 *   <li><b>Read-only commands read through the simulation and format what they find.</b> The
 *       formatting is the whole of their logic, which is why those methods are static and take a
 *       {@link WorldSimulation}: they can be tested with no server, no game and no Brigadier.
 *   <li><b>Logical mutation still goes through the simulation.</b> Projection commands first call
 *       {@link WorldSimulation} to issue or invalidate a projection generation, then hand that
 *       narrow result to the feature-specific Minecraft adapter. Brigadier and command types never
 *       enter the core.
 * </ol>
 *
 * <p>The permission boundary is one named constant, checked by Brigadier before any argument is
 * parsed, so a non-operator is not even shown the subcommands.
 *
 * <p>Output is plain ASCII on purpose. These lines are read in the server console and over RCON,
 * where a non-ASCII separator arrives mangled, and a log an operator cannot read is a tool that
 * does not work.
 */
@EventBusSubscriber(modid = CityStatesMod.MOD_ID)
public final class SimulationCommands {

    /**
     * Vanilla's gamemaster operator level — the boundary vanilla itself uses for administrative
     * commands. A constant so the level is stated once, and can be asserted in a test.
     */
    static final PermissionCheck REQUIRED_PERMISSION = Commands.LEVEL_GAMEMASTERS;

    /** How many settlements {@code list} prints before summarising the remainder. */
    private static final int LIST_LIMIT = 20;

    private static final String OVERWORLD = WorldDimension.OVERWORLD.id();

    private SimulationCommands() {
    }

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(root());
    }

    /** The command tree as a pure function, so it can be built and inspected without a server. */
    static LiteralArgumentBuilder<CommandSourceStack> root() {
        return Commands.literal("citystates")
                .requires(source -> REQUIRED_PERMISSION.check(source.permissions()))
                .then(Commands.literal("status").executes(SimulationCommands::status))
                .then(Commands.literal("list").executes(SimulationCommands::listSettlements))
                .then(Commands.literal("info")
                        .then(Commands.argument("id", LongArgumentType.longArg(1L))
                                .executes(SimulationCommands::inspectSettlement)))
                .then(personCommands())
                .then(Commands.literal("found")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .then(Commands.argument("x", IntegerArgumentType.integer())
                                        .then(Commands.argument("z", IntegerArgumentType.integer())
                                                .executes(context -> found(context, OVERWORLD))
                                                .then(Commands.argument("dimension", StringArgumentType.greedyString())
                                                        .suggests(SimulationCommands::suggestDimensions)
                                                        .executes(context -> found(context, StringArgumentType
                                                                .getString(context, "dimension"))))))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> personCommands() {
        return Commands.literal("person")
                .then(Commands.literal("create")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .then(Commands.argument("settlement", LongArgumentType.longArg(1L))
                                        .executes(SimulationCommands::createPerson))))
                .then(Commands.literal("info")
                        .then(Commands.argument("id", LongArgumentType.longArg(1L))
                                .executes(SimulationCommands::inspectPerson)))
                .then(Commands.literal("materialize")
                        .then(Commands.argument("id", LongArgumentType.longArg(1L))
                                .then(Commands.argument("position", BlockPosArgument.blockPos())
                                        .executes(SimulationCommands::materializePerson))))
                .then(Commands.literal("dematerialize")
                        .then(Commands.argument("id", LongArgumentType.longArg(1L))
                                .executes(SimulationCommands::dematerializePerson)));
    }

    private static CompletableFuture<Suggestions> suggestDimensions(CommandContext<CommandSourceStack> context,
            SuggestionsBuilder builder) {
        builder.suggest(OVERWORLD);
        builder.suggest("minecraft:the_nether");
        builder.suggest("minecraft:the_end");
        return builder.buildFuture();
    }

    // ------------------------------------------------------------------------------------------
    // Handlers: resolve the simulation, then hand off to the pure formatting below
    // ------------------------------------------------------------------------------------------

    private static int status(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ServerSimulation active = ServerSimulation.of(source.getServer());
        if (active == null) {
            return noSimulation(source);
        }
        return reply(source,
                statusLines(active.simulation(), active.dataVersion(), active.readOnlySession()));
    }

    private static int listSettlements(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        WorldSimulation simulation = simulation(source);
        if (simulation == null) {
            return noSimulation(source);
        }
        return reply(source, listLines(simulation));
    }

    private static int inspectSettlement(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        WorldSimulation simulation = simulation(source);
        if (simulation == null) {
            return noSimulation(source);
        }
        SettlementId id = SettlementId.of(LongArgumentType.getLong(context, "id"));
        List<String> lines = inspectLines(simulation, id);
        if (lines == null) {
            source.sendFailure(Component.literal("No settlement with id " + id.value() + "."));
            return 0;
        }
        return reply(source, lines);
    }

    private static int found(CommandContext<CommandSourceStack> context, String dimensionId) {
        CommandSourceStack source = context.getSource();
        WorldSimulation simulation = simulation(source);
        if (simulation == null) {
            return noSimulation(source);
        }

        String name = StringArgumentType.getString(context, "name");
        int x = IntegerArgumentType.getInteger(context, "x");
        int z = IntegerArgumentType.getInteger(context, "z");

        Settlement founded;
        try {
            // The core owns what may be founded: it validates the coordinate range, the dimension
            // id and the name. Reporting its own message keeps one source of truth for the world's
            // rules instead of a second copy of them here, and keeps a rejected command from looking
            // like a crash — the operator gets the reason, and nothing was created.
            WorldPosition location = WorldPosition.of(WorldDimension.of(dimensionId), x, z);

            // The simulation owns this operation, and with it the invariant that a settlement and
            // the record of its founding come into existence together.
            founded = simulation.foundSettlement(name, location);
        } catch (IllegalArgumentException e) {
            source.sendFailure(Component.literal(e.getMessage()));
            return 0;
        }

        return reply(source, List.of(
                "Founded settlement " + founded.id().value() + " \"" + founded.name() + "\" at "
                        + founded.location().dimension() + " (" + founded.location().x() + ", "
                        + founded.location().z() + "), population " + founded.population() + ".",
                "It is part of the world and of its history already; it will be saved on the normal schedule."));
    }

    private static int createPerson(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        WorldSimulation simulation = simulation(source);
        if (simulation == null) {
            return noSimulation(source);
        }
        String name = StringArgumentType.getString(context, "name");
        SettlementId settlementId = SettlementId.of(LongArgumentType.getLong(context, "settlement"));
        try {
            Person person = simulation.createPerson(name, settlementId);
            activeSave(source);
            return reply(source, List.of(
                    "Created person " + person.id().value() + " \"" + person.name()
                            + "\" in settlement " + settlementId.value() + ".",
                    "The logical person is persistent and currently has no physical entity."));
        } catch (IllegalArgumentException e) {
            source.sendFailure(Component.literal(e.getMessage()));
            return 0;
        }
    }

    private static int inspectPerson(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        WorldSimulation simulation = simulation(source);
        if (simulation == null) {
            return noSimulation(source);
        }
        PersonId id = PersonId.of(LongArgumentType.getLong(context, "id"));
        List<String> lines = personInfoLines(simulation, id);
        if (lines == null) {
            source.sendFailure(Component.literal("No person with id " + id.value() + "."));
            return 0;
        }
        return reply(source, lines);
    }

    private static int materializePerson(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ServerSimulation active = ServerSimulation.of(source.getServer());
        if (active == null) {
            return noSimulation(source);
        }
        PersonId id = PersonId.of(LongArgumentType.getLong(context, "id"));
        BlockPos position;
        try {
            // Brigadier rejects a position in an unloaded chunk. It never loads one.
            position = BlockPosArgument.getLoadedBlockPos(context, "position");
            PersonProjector.MaterializationResult result = active.personProjector()
                    .materialize(active, source.getLevel(), position, id);
            Entity entity = result.entity();
            String common = "person " + result.person().id().value()
                    + " \"" + result.person().name() + "\", projection epoch "
                    + result.person().projectionEpoch() + ", entity UUID " + entity.getUUID();
            return reply(source, result.created()
                    ? List.of("Materialized " + common + " at " + position.toShortString() + ".",
                            "The entity is only a projection; PersonId remains the logical identity.")
                    : List.of("Person " + result.person().id().value()
                            + " already has one valid projection (entity UUID " + entity.getUUID()
                            + ", epoch " + result.person().projectionEpoch() + "). No duplicate was created."));
        } catch (IllegalArgumentException | IllegalStateException e) {
            source.sendFailure(Component.literal(e.getMessage()));
            return 0;
        } catch (CommandSyntaxException e) {
            source.sendFailure(Component.literal(e.getMessage()));
            return 0;
        }
    }

    private static int dematerializePerson(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ServerSimulation active = ServerSimulation.of(source.getServer());
        if (active == null) {
            return noSimulation(source);
        }
        PersonId id = PersonId.of(LongArgumentType.getLong(context, "id"));
        try {
            PersonProjector.DematerializationResult result = active.personProjector()
                    .dematerialize(active, source.getServer(), id);
            return reply(source, List.of(
                    "Dematerialized person " + result.person().id().value()
                            + (result.removedLoadedEntity() ? " and removed its loaded entity." : "."),
                    "The logical person still exists at projection epoch "
                            + result.person().projectionEpoch() + " with no active projection."));
        } catch (IllegalArgumentException e) {
            source.sendFailure(Component.literal(e.getMessage()));
            return 0;
        }
    }

    // ------------------------------------------------------------------------------------------
    // Formatting: pure, server-free, and the part worth testing
    // ------------------------------------------------------------------------------------------

    /** The lines {@code /citystates status} prints. */
    static List<String> statusLines(WorldSimulation simulation, int dataVersion, boolean readOnly) {
        SimulationTime time = SimulationTime.of(simulation.tickCount());
        List<String> lines = new ArrayList<>();
        lines.add("City States simulation status");
        lines.add("  time: tick " + time.tick() + " (day " + time.day() + ")");
        lines.add("  schema: v" + dataVersion + " in the save state, v" + SimulationData.CURRENT_VERSION
                + " written by this build");
        lines.add("  subsystems: " + (simulation.subsystemIds().isEmpty()
                ? "none"
                : String.join(", ", simulation.subsystemIds())));
        lines.add("  settlements: " + simulation.settlements().size());
        lines.add("  people: " + simulation.persons().size());
        lines.add("  historical facts: " + simulation.history().size());
        // The seed is here so an operator reproducing a surprising world can read it off the status
        // line and reproduce it. Read-only: there is no command that changes it.
        lines.add("  random seed: " + simulation.randomSeed());
        lines.add("  persistence: " + (readOnly
                ? "READ-ONLY this session - the save could not be read, so nothing will be written"
                : "normal - written on the usual schedule and at shutdown"));
        return lines;
    }

    /** The lines {@code /citystates list} prints: one per settlement, capped with a summary. */
    static List<String> listLines(WorldSimulation simulation) {
        List<Settlement> settlements = simulation.settlements().all();
        if (settlements.isEmpty()) {
            return List.of("No settlements have been founded yet.");
        }

        List<String> lines = new ArrayList<>();
        lines.add(settlements.size() + " settlement(s):");
        for (Settlement settlement : settlements.subList(0, Math.min(settlements.size(), LIST_LIMIT))) {
            // The population/capacity pair is the useful pair: it says whether a settlement is
            // growing, already at its equilibrium, or shrinking, without the operator having to know
            // the rule.
            lines.add(String.format("  [%d] %s - population %d of %d - %s (%d, %d) - founded at tick %d",
                    settlement.id().value(), settlement.name(), settlement.population(),
                    settlement.subsistenceCapacity(), settlement.location().dimension(),
                    settlement.location().x(), settlement.location().z(), settlement.foundedAt().tick()));
        }
        if (settlements.size() > LIST_LIMIT) {
            lines.add("  ... and " + (settlements.size() - LIST_LIMIT)
                    + " more (use `/citystates info <id>`)");
        }
        return lines;
    }

    /**
     * The lines {@code /citystates info <id>} prints, or {@code null} when no such settlement
     * exists — the caller turns that into a command failure, so "no such id" is never reported as
     * success.
     */
    static List<String> inspectLines(WorldSimulation simulation, SettlementId id) {
        return simulation.settlements().find(id)
                .map(settlement -> inspectLines(simulation, settlement))
                .orElse(null);
    }

    private static List<String> inspectLines(WorldSimulation simulation, Settlement settlement) {
        List<String> lines = new ArrayList<>();
        lines.add("Settlement " + settlement.id().value());
        lines.add("  name: " + settlement.name());
        lines.add("  location: " + settlement.location().dimension()
                + " (" + settlement.location().x() + ", " + settlement.location().z() + ")");
        lines.add("  founded at: tick " + settlement.foundedAt().tick()
                + " (day " + settlement.foundedAt().day() + ")");
        lines.add("  population: " + settlement.population()
                + " of " + settlement.subsistenceCapacity() + " supported");

        List<HistoricalFact> relevant = factsAbout(simulation, settlement.id());
        lines.add("  history: " + relevant.size() + " fact(s)");
        for (HistoricalFact fact : relevant) {
            lines.add("    tick " + fact.at().tick() + " - " + describe(fact));
        }
        return lines;
    }

    /** The lines {@code /citystates person info <id>} prints, or {@code null} for an unknown id. */
    static List<String> personInfoLines(WorldSimulation simulation, PersonId id) {
        return simulation.persons().find(id).map(person -> List.of(
                "Person " + person.id().value(),
                "  name: " + person.name(),
                "  settlement: " + person.settlementId().value(),
                "  life: " + (person.alive() ? "alive" : "dead"),
                "  projection epoch: " + person.projectionEpoch(),
                "  projection: " + (person.projectionActive() ? "active" : "none"))).orElse(null);
    }

    /**
     * The facts concerning one settlement.
     *
     * <p>A linear scan, deliberately: history has no per-settlement index yet, and this is an
     * operator command rather than a hot path. The exhaustive switch is the point — the fact type
     * is sealed, so a second kind of fact will not compile until someone decides, here and in one
     * visible place, whether it can even be about a settlement.
     */
    private static List<HistoricalFact> factsAbout(WorldSimulation simulation, SettlementId id) {
        return simulation.history().all().stream()
                .filter(fact -> isAbout(fact, id))
                .toList();
    }

    private static boolean isAbout(HistoricalFact fact, SettlementId id) {
        return switch (fact) {
            case SettlementFounded founded -> founded.settlement().id().equals(id);
            case PersonDied died -> died.person().settlementId().equals(id);
        };
    }

    private static String describe(HistoricalFact fact) {
        return switch (fact) {
            case SettlementFounded founded -> "founded at tick " + founded.at().tick()
                    + " with population " + founded.settlement().population();
            case PersonDied died -> "person " + died.person().id().value() + " died at tick "
                    + died.at().tick();
        };
    }

    // ------------------------------------------------------------------------------------------
    // Plumbing
    // ------------------------------------------------------------------------------------------

    private static WorldSimulation simulation(CommandSourceStack source) {
        ServerSimulation active = ServerSimulation.of(source.getServer());
        return active == null ? null : active.simulation();
    }

    private static void activeSave(CommandSourceStack source) {
        ServerSimulation active = ServerSimulation.of(source.getServer());
        if (active != null) {
            active.save();
        }
    }

    private static int noSimulation(CommandSourceStack source) {
        source.sendFailure(Component.literal(
                "The simulation is not running on this server; these commands work on a running server only."));
        return 0;
    }

    private static int reply(CommandSourceStack source, List<String> lines) {
        source.sendSuccess(() -> Component.literal(String.join("\n", lines)), false);
        return 1;
    }
}
