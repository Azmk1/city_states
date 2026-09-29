package com.citystates.neoforge;

import com.citystates.neoforge.persistence.SimulationPersistenceService;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldDimension;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.building.Building;
import com.citystates.simulation.building.BuildingId;
import com.citystates.simulation.building.BuildingProjection;
import com.citystates.simulation.building.BuildingType;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.history.HistoricalFact;
import com.citystates.simulation.history.PersonBorn;
import com.citystates.simulation.history.PersonDied;
import com.citystates.simulation.history.SettlementFounded;
import com.citystates.simulation.household.FoodSecurity;
import com.citystates.simulation.household.FoodSecurity.DailyAllocation;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.settlement.HouseholdFoodAllocation;
import com.citystates.simulation.person.BiologicalSex;
import com.citystates.simulation.person.HumanTime;
import com.citystates.simulation.person.LifeStage;
import com.citystates.simulation.person.Occupation;
import com.citystates.simulation.person.OccupationKind;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonDraft;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.person.PersonLocation;
import com.citystates.simulation.person.WorkRoutineSubsystem;
import com.citystates.simulation.person.WorkRoutineSubsystem.Phase;
import com.citystates.simulation.resource.ResourceKind;
import com.citystates.simulation.resource.ResourceLedger;
import com.citystates.simulation.settlement.DemographicCoverage;
import com.citystates.simulation.settlement.FoodProductionSubsystem;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementFoodStress;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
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
import java.util.Locale;
import java.util.Optional;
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
                .then(Commands.literal("labor")
                        .then(Commands.argument("id", LongArgumentType.longArg(1L))
                                .executes(SimulationCommands::inspectLabor)))
                .then(personCommands())
                .then(buildingCommands())
                .then(householdCommands())
                .then(resourceCommands())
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
                                        .then(Commands.argument("sex",
                                                StringArgumentType.word())
                                                .suggests(SimulationCommands::sexSuggestions)
                                                .executes(SimulationCommands::createPerson)))))
                .then(Commands.literal("cohort")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .then(Commands.argument("settlement", LongArgumentType.longArg(1L))
                                        .then(Commands.argument("count", IntegerArgumentType.integer(1))
                                                .then(Commands.argument("sex",
                                                        StringArgumentType.word())
                                                        .suggests(SimulationCommands::sexSuggestions)
                                                        .executes(SimulationCommands::createPersonCohort))))))
                .then(Commands.literal("birth")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .then(Commands.argument("sex", StringArgumentType.word())
                                        .suggests(SimulationCommands::sexSuggestions)
                                        .then(Commands.argument("firstParent", LongArgumentType.longArg(1L))
                                                .then(Commands.argument("secondParent",
                                                                LongArgumentType.longArg(1L))
                                                        .then(Commands.argument("household",
                                                                LongArgumentType.longArg(1L))
                                                                .executes(SimulationCommands::birthPerson)))))))
                .then(Commands.literal("info")
                        .then(Commands.argument("id", LongArgumentType.longArg(1L))
                                .executes(SimulationCommands::inspectPerson)))
                .then(Commands.literal("parent")
                        .then(Commands.argument("child", LongArgumentType.longArg(1L))
                                .then(Commands.argument("parent", LongArgumentType.longArg(1L))
                                        .executes(SimulationCommands::assignParent))))
                .then(Commands.literal("spouse")
                        .then(Commands.argument("first", LongArgumentType.longArg(1L))
                                .then(Commands.argument("second", LongArgumentType.longArg(1L))
                                        .executes(SimulationCommands::establishSpouse))))
                .then(Commands.literal("place")
                        .then(Commands.literal("settlement")
                                .then(Commands.argument("person", LongArgumentType.longArg(1L))
                                        .executes(SimulationCommands::placePersonAtSettlement)))
                        .then(Commands.literal("home")
                                .then(Commands.argument("person", LongArgumentType.longArg(1L))
                                        .then(Commands.argument("household", LongArgumentType.longArg(1L))
                                                .executes(SimulationCommands::placePersonAtHome))))
                        .then(Commands.literal("work")
                                .then(Commands.argument("person", LongArgumentType.longArg(1L))
                                        .executes(SimulationCommands::placePersonAtWork))))
                .then(Commands.literal("die")
                        .then(Commands.argument("id", LongArgumentType.longArg(1L))
                                .executes(SimulationCommands::diePerson)))
                .then(Commands.literal("occupation")
                        .then(Commands.literal("assign")
                                .then(Commands.argument("id", LongArgumentType.longArg(1L))
                                        .then(Commands.argument("kind", StringArgumentType.word())
                                                .suggests(SimulationCommands::suggestOccupationKinds)
                                                .executes(SimulationCommands::assignOccupation)
                                                .then(Commands.argument("workplace",
                                                                LongArgumentType.longArg(1L))
                                                        .executes(SimulationCommands::assignOccupation)))))
                        .then(Commands.literal("clear")
                                .then(Commands.argument("id", LongArgumentType.longArg(1L))
                                        .executes(SimulationCommands::clearOccupation))))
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

    /**
     * Suggests the assigned occupation kinds only.
     *
     * <p>{@code unassigned} is deliberately absent: it is a state a person is cleared into, not a
     * job to hand out, and offering it as a kind would invite an operator to write the long way
     * round the command that clears.
     */
    private static CompletableFuture<Suggestions> suggestOccupationKinds(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        for (OccupationKind kind : OccupationKind.values()) {
            if (kind.allowsWorkplace()) {
                builder.suggest(kind.persistedId());
            }
        }
        return builder.buildFuture();
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildingCommands() {
        return Commands.literal("building")
                .then(Commands.literal("create")
                        .then(Commands.argument("type", StringArgumentType.word())
                                .suggests(SimulationCommands::suggestBuildingTypes)
                                .then(Commands.argument("settlement", LongArgumentType.longArg(1L))
                                        .then(Commands.argument("x", IntegerArgumentType.integer())
                                                .then(Commands.argument("y", IntegerArgumentType.integer())
                                                        .then(Commands.argument("z",
                                                                        IntegerArgumentType.integer())
                                                                .executes(context -> createBuilding(context,
                                                                        OVERWORLD))
                                                                .then(Commands.argument("dimension",
                                                                        StringArgumentType.greedyString())
                                                                        .suggests(
                                                                                SimulationCommands::suggestDimensions)
                                                                        .executes(context -> createBuilding(
                                                                                context,
                                                                                StringArgumentType
                                                                                        .getString(context,
                                                                                                "dimension"))))))))))
                .then(Commands.literal("info")
                        .then(Commands.argument("id", LongArgumentType.longArg(1L))
                                .executes(SimulationCommands::inspectBuilding)))
                .then(Commands.literal("project")
                        .then(Commands.argument("id", LongArgumentType.longArg(1L))
                                .executes(SimulationCommands::projectBuilding)));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> householdCommands() {
        return Commands.literal("household")
                .then(Commands.literal("create")
                        .then(Commands.argument("settlement", LongArgumentType.longArg(1L))
                                .executes(SimulationCommands::createHousehold)))
                .then(Commands.literal("member")
                        .then(Commands.literal("add")
                                .then(Commands.argument("household", LongArgumentType.longArg(1L))
                                        .then(Commands.argument("person", LongArgumentType.longArg(1L))
                                                .executes(SimulationCommands::addHouseholdMember)))))
                .then(Commands.literal("home")
                        .then(Commands.literal("assign")
                                .then(Commands.argument("household", LongArgumentType.longArg(1L))
                                        .then(Commands.argument("building", LongArgumentType.longArg(1L))
                                                .executes(SimulationCommands::assignHouseholdHome))))
                        .then(Commands.literal("clear")
                                .then(Commands.argument("household", LongArgumentType.longArg(1L))
                                        .executes(SimulationCommands::clearHouseholdHome))))
                .then(Commands.literal("info")
                        .then(Commands.argument("id", LongArgumentType.longArg(1L))
                                .executes(SimulationCommands::inspectHousehold)));
    }

    private static CompletableFuture<Suggestions> suggestBuildingTypes(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        for (BuildingType type : BuildingType.values()) {
            builder.suggest(type.persistedId());
        }
        return builder.buildFuture();
    }

    /**
     * Resource accounting: one read and two writes, and nothing that touches the Minecraft world.
     *
     * <p>Deliberately diagnostic in shape and vocabulary. There is no command to set a quantity to
     * a chosen number — only to add or subtract an amount, so that every quantity in the world is
     * reachable as the sum of movements rather than as an edit — and no command that converts a
     * resource to an item, because the ledger is not a chest and an inventory may project onto it
     * later without ever becoming its source of truth.
     *
     * <p>The amount is a brigadier long rather than an unsigned one, so a negative amount is
     * <i>typed</i> and reaches the model, which refuses it with a message that says why. Silently
     * coercing it to an absolute value would be an accounting system disagreeing with its operator.
     */
    private static LiteralArgumentBuilder<CommandSourceStack> resourceCommands() {
        return Commands.literal("resource")
                .then(Commands.literal("info")
                        .then(Commands.argument("settlement", LongArgumentType.longArg(1L))
                                .executes(SimulationCommands::inspectResources)))
                .then(Commands.literal("credit")
                        .then(Commands.argument("settlement", LongArgumentType.longArg(1L))
                                .then(Commands.argument("kind", StringArgumentType.word())
                                        .suggests(SimulationCommands::suggestResourceKinds)
                                        .then(Commands.argument("amount", LongArgumentType.longArg())
                                                .executes(SimulationCommands::creditResource)))))
                .then(Commands.literal("debit")
                        .then(Commands.argument("settlement", LongArgumentType.longArg(1L))
                                .then(Commands.argument("kind", StringArgumentType.word())
                                        .suggests(SimulationCommands::suggestResourceKinds)
                                        .then(Commands.argument("amount", LongArgumentType.longArg())
                                                .executes(SimulationCommands::debitResource)))));
    }

    private static CompletableFuture<Suggestions> suggestResourceKinds(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        for (ResourceKind kind : ResourceKind.values()) {
            builder.suggest(kind.persistedId());
        }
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
        return reply(source, statusLines(active.simulation(), active.dataVersion(),
                active.readOnlySession(), active.persistenceState()));
    }

    private static int listSettlements(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        WorldSimulation simulation = simulation(source);
        if (simulation == null) {
            return noSimulation(source);
        }
        return reply(source, listLines(simulation));
    }

    private static int inspectLabor(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        WorldSimulation simulation = simulation(source);
        if (simulation == null) {
            return noSimulation(source);
        }
        SettlementId id = SettlementId.of(LongArgumentType.getLong(context, "id"));
        List<String> lines = laborLines(simulation, id);
        if (lines == null) {
            source.sendFailure(Component.literal("No settlement with id " + id.value() + "."));
            return 0;
        }
        return reply(source, lines);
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
                "Founded settlement " + founded.id().value() + " " + nameOrIdReference(founded) + " at "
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
        Optional<BiologicalSex> sex = biologicalSexOf(context, "sex");
        if (sex == null) {
            return 0;
        }
        try {
            Person person = simulation.createPerson(name, settlementId, sex);
            activeSave(source);
            return reply(source, List.of(
                    "Created person " + person.id().value() + " " + nameOrIdReference(person)
                            + " in settlement " + settlementId.value() + ".",
                    "Biological sex recorded as " + biologicalSexLine(person.biologicalSex())
                            + " — a biological classification, not a capability and not a gender.",
                    "The logical person is persistent and currently has no physical entity."));
        } catch (IllegalArgumentException e) {
            source.sendFailure(Component.literal(e.getMessage()));
            return 0;
        }
    }

    /**
     * The word a creation command uses to say the model does not know a person's biological
     * classification.
     *
     * <p>It is a word rather than an omitted argument on purpose. Omitting it would leave the model
     * to decide, and the decision it would reach for is a guess; an operator who genuinely does not
     * know must be able to say so, and a guess about a person who does not exist yet is exactly the
     * fabrication this field exists to prevent. It is also what {@code person info} prints, so the
     * same word reads the same way in a command and on a person.
     */
    private static final String UNKNOWN_SEX_ARGUMENT = "unknown";

    /**
     * How a diagnostic prints a person whose name the model does not know.
     *
     * <p>Deliberately the same word the biological classification uses for its own unknown, so an
     * operator reads one vocabulary for "the model has no record of this" rather than learning two.
     */
    private static final String UNKNOWN_NAME_LABEL = "unknown";

    /**
     * The biological classifications a creation command accepts, and the one word that means "the
     * model does not know".
     *
     * <p>{@code unknown} is offered alongside the three values rather than left out, because an
     * operator who genuinely does not know must be able to say so.
     */
    private static final List<String> SEX_ARGUMENTS = List.of("male", "female", "intersex", "unknown");

    private static CompletableFuture<Suggestions> sexSuggestions(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        for (BiologicalSex sex : BiologicalSex.values()) {
            builder.suggest(sex.persistedId());
        }
        builder.suggest(UNKNOWN_SEX_ARGUMENT);
        return builder.buildFuture();
    }

    /**
     * Reads a {@code sex} argument, or reports the failure and returns {@code null}.
     *
     * <p>{@code unknown} becomes an absent value, which is how the model says a fact it does not
     * have; anything else must name a class this build knows, and a word that names none is a
     * reported failure rather than a guess.
     */
    private static Optional<BiologicalSex> biologicalSexOf(CommandContext<CommandSourceStack> context,
            String argument) {
        String word = StringArgumentType.getString(context, argument);
        if (word.equalsIgnoreCase(UNKNOWN_SEX_ARGUMENT)) {
            return Optional.empty();
        }
        try {
            return Optional.of(BiologicalSex.byPersistedId(word.toLowerCase(Locale.ROOT)));
        } catch (IllegalArgumentException e) {
            context.getSource().sendFailure(Component.literal("unknown biological sex \"" + word
                    + "\"; expected one of " + String.join(", ", SEX_ARGUMENTS)));
            return null;
        }
    }

    /** The operator's wording for a recorded classification, honest when there is none. */
    private static String biologicalSexLine(Optional<BiologicalSex> sex) {
        return sex.map(BiologicalSex::persistedId).orElse(UNKNOWN_SEX_ARGUMENT);
    }

    /**
     * Creates a cohort of identities in one commit: the operator's version of what a future
     * demographic initializer will call, and nothing more than that.
     *
     * <p>The names are the only thing this handler invents — {@code <name> 1}, {@code <name> 2} and so
     * on — because a name is what the operator has to supply and the domain does not name people for
     * them. Everything else is the model's: the identities, their order, their ids and the fact that
     * none of them has a birth time, a household or a history. The biological classification is
     * stated once by the operator and recorded on every identity, including {@code unknown} when
     * that is the answer: the model assigns nothing and invents no distribution. The reply says so,
     * prints the aggregate population beside the represented count so the gap the cohort just widened
     * is visible rather than implied, and the cohort is requested for persistence like any other
     * change.
     */
    private static int createPersonCohort(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        WorldSimulation simulation = simulation(source);
        if (simulation == null) {
            return noSimulation(source);
        }
        String name = StringArgumentType.getString(context, "name");
        SettlementId settlementId = SettlementId.of(LongArgumentType.getLong(context, "settlement"));
        int count = IntegerArgumentType.getInteger(context, "count");
        Optional<BiologicalSex> sex = biologicalSexOf(context, "sex");
        if (sex == null) {
            return 0;
        }
        List<PersonDraft> drafts = new ArrayList<>(count);
        for (int index = 1; index <= count; index++) {
            drafts.add(new PersonDraft(Optional.of(name + " " + index), settlementId, sex));
        }
        try {
            List<Person> created = simulation.createPeople(drafts);
            activeSave(source);
            long first = created.get(0).id().value();
            long last = created.get(created.size() - 1).id().value();
            Settlement settlement = simulation.settlements().find(settlementId).orElseThrow();
            DemographicCoverage coverage = simulation.demographicCoverageOf(settlementId)
                    .orElseThrow();
            return reply(source, List.of(
                    "Created " + created.size() + " people \"" + name + " 1\" to \"" + name + " "
                            + created.size() + "\" in settlement " + settlementId.value()
                            + ", ids " + first + "-" + last + ".",
                    "They are persistent identities with an unknown birth time: no birth, parent, "
                            + "household, occupation, home or history fact was recorded for them.",
                    "Population is now " + settlement.population() + " with "
                            + coverage.livingPersonRecords() + " living identities recorded here "
                            + "(representation gap " + signed(coverage.representationGap()) + ").",
                    "The population count is a projection of the living identities: it moves when "
                            + "they do, and it is recomputed from them whenever the world loads."));
        } catch (IllegalArgumentException e) {
            source.sendFailure(Component.literal(e.getMessage()));
            return 0;
        }
    }

    /**
     * The one command that runs the birth transaction. It goes through {@link WorldSimulation}, so
     * the identity, both parent links, the household membership and the historical fact are
     * committed by the model together; nothing here can create half of a birth.
     */
    private static int birthPerson(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        WorldSimulation simulation = simulation(source);
        if (simulation == null) {
            return noSimulation(source);
        }
        String name = StringArgumentType.getString(context, "name");
        Optional<BiologicalSex> sex = biologicalSexOf(context, "sex");
        if (sex == null) {
            return 0;
        }
        PersonId firstParentId = PersonId.of(LongArgumentType.getLong(context, "firstParent"));
        PersonId secondParentId = PersonId.of(LongArgumentType.getLong(context, "secondParent"));
        HouseholdId householdId = HouseholdId.of(LongArgumentType.getLong(context, "household"));
        try {
            Person born = simulation.birthPerson(name, sex, firstParentId, secondParentId, householdId);
            activeSave(source);
            return reply(source, List.of(
                    "Person " + born.id().value() + " " + nameOrIdReference(born) + " was born at tick "
                            + born.birthAt().orElseThrow().tick() + " in settlement "
                            + born.settlementId().value() + ".",
                    "Parents: person " + firstParentId.value() + " and person "
                            + secondParentId.value() + ". Household: " + householdId.value()
                            + " (the newborn is a member already).",
                    "Biological sex recorded as " + biologicalSexLine(born.biologicalSex())
                            + " — stated by this command, not inferred and not checked against the"
                            + " parents'.",
                    "The identity, both parent links, the household membership and the birth fact were"
                            + " committed together, and a rejected birth would have changed nothing."));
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

    private static int assignParent(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        WorldSimulation simulation = simulation(source);
        if (simulation == null) {
            return noSimulation(source);
        }
        PersonId childId = PersonId.of(LongArgumentType.getLong(context, "child"));
        PersonId parentId = PersonId.of(LongArgumentType.getLong(context, "parent"));
        try {
            simulation.assignParent(childId, parentId);
            activeSave(source);
            return reply(source, List.of("Person " + parentId.value() + " is now a parent of person "
                    + childId.value() + "."));
        } catch (IllegalArgumentException e) {
            source.sendFailure(Component.literal(e.getMessage()));
            return 0;
        }
    }

    private static int establishSpouse(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        WorldSimulation simulation = simulation(source);
        if (simulation == null) {
            return noSimulation(source);
        }
        PersonId firstId = PersonId.of(LongArgumentType.getLong(context, "first"));
        PersonId secondId = PersonId.of(LongArgumentType.getLong(context, "second"));
        try {
            simulation.establishSpouse(firstId, secondId);
            activeSave(source);
            return reply(source, List.of("Person " + firstId.value() + " and person "
                    + secondId.value() + " are now spouses."));
        } catch (IllegalArgumentException e) {
            source.sendFailure(Component.literal(e.getMessage()));
            return 0;
        }
    }

    /**
     * The one command that records a logical death.
     *
     * <p>It calls the pure domain operation, so the terminal state and its single fact are committed
     * by the model at the current simulation tick. Nothing here damages, removes or even looks for a
     * physical entity, which is what makes `person die` usable on an operator-created person nobody
     * has ever materialized — and what keeps the entity-death path independently testable.
     */
    /**
     * The two commands that set one person's semantic location.
     *
     * <p>Both call the domain operation, which is where membership, settlement agreement, the
     * household's home and the building's eligibility as a home are decided; a refusal is reported
     * in the model's own words. Nothing here resolves a world position, asks about a chunk or
     * touches an entity, so a person can be placed at a home whose chunk nobody has ever loaded,
     * which is the point of a location being logical.
     *
     * <p>The two literals are single words on purpose. A Brigadier literal is matched as one token,
     * so a name containing a space ("at home") is unreachable from a typed command line and only
     * parses in a test that builds the context by hand — which is exactly the sort of command
     * defect the dev server is here to find.
     */
    private static int placePersonAtSettlement(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        WorldSimulation simulation = simulation(source);
        if (simulation == null) {
            return noSimulation(source);
        }
        PersonId personId = PersonId.of(LongArgumentType.getLong(context, "person"));
        try {
            Person person = simulation.placePersonAtSettlement(personId);
            activeSave(source);
            return reply(source, placedAtSettlementLines(person));
        } catch (IllegalArgumentException | IllegalStateException e) {
            source.sendFailure(Component.literal(e.getMessage()));
            return 0;
        }
    }

    private static int placePersonAtHome(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        WorldSimulation simulation = simulation(source);
        if (simulation == null) {
            return noSimulation(source);
        }
        PersonId personId = PersonId.of(LongArgumentType.getLong(context, "person"));
        HouseholdId householdId = HouseholdId.of(LongArgumentType.getLong(context, "household"));
        try {
            Person person = simulation.placePersonAtHome(personId, householdId);
            activeSave(source);
            return reply(source, placedAtHomeLines(person));
        } catch (IllegalArgumentException | IllegalStateException e) {
            source.sendFailure(Component.literal(e.getMessage()));
            return 0;
        }
    }

    private static int placePersonAtWork(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        WorldSimulation simulation = simulation(source);
        if (simulation == null) {
            return noSimulation(source);
        }
        PersonId personId = PersonId.of(LongArgumentType.getLong(context, "person"));
        try {
            Person person = simulation.placePersonAtWork(personId);
            activeSave(source);
            return reply(source, placedAtWorkLines(person));
        } catch (IllegalArgumentException | IllegalStateException e) {
            source.sendFailure(Component.literal(e.getMessage()));
            return 0;
        }
    }

    /**
     * The two commands that set and clear one person's occupation.
     *
     * <p>Both call the domain operation, which is where a workplace is checked against the world:
     * the building must exist, be in the person's settlement and be a kind that may be worked in. A
     * refused assignment reports the model's own reason and changes nothing. The kind is a word with
     * suggestions rather than a literal, so an unknown one is answered with the whole vocabulary
     * instead of Brigadier's "invalid argument"; the {@code unassigned} case is refused here for the
     * same reason it is not suggested, since clearing is what that state is for.
     */
    private static int assignOccupation(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        WorldSimulation simulation = simulation(source);
        if (simulation == null) {
            return noSimulation(source);
        }
        PersonId personId = PersonId.of(LongArgumentType.getLong(context, "id"));
        OccupationKind kind = occupationKind(StringArgumentType.getString(context, "kind"));
        if (kind == null) {
            source.sendFailure(Component.literal("unknown occupation kind "
                    + StringArgumentType.getString(context, "kind") + "; expected one of "
                    + assignedKinds() + ", or use `person occupation clear <id>` for no occupation"));
            return 0;
        }
        try {
            BuildingId workplace = workplace(context).orElse(null);
            Person person = simulation.assignOccupation(personId,
                    new Occupation(kind, java.util.Optional.ofNullable(workplace)));
            activeSave(source);
            return reply(source, assignedOccupationLines(person));
        } catch (IllegalArgumentException | IllegalStateException e) {
            source.sendFailure(Component.literal(e.getMessage()));
            return 0;
        }
    }

    private static int clearOccupation(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        WorldSimulation simulation = simulation(source);
        if (simulation == null) {
            return noSimulation(source);
        }
        PersonId personId = PersonId.of(LongArgumentType.getLong(context, "id"));
        try {
            Person person = simulation.clearOccupation(personId);
            activeSave(source);
            return reply(source, clearedOccupationLines(person));
        } catch (IllegalArgumentException | IllegalStateException e) {
            source.sendFailure(Component.literal(e.getMessage()));
            return 0;
        }
    }

    private static OccupationKind occupationKind(String persistedId) {
        for (OccupationKind kind : OccupationKind.values()) {
            if (kind.persistedId().equals(persistedId)) {
                return kind;
            }
        }
        return null;
    }

    private static String assignedKinds() {
        return java.util.Arrays.stream(OccupationKind.values())
                .filter(OccupationKind::allowsWorkplace)
                .map(OccupationKind::persistedId)
                .collect(java.util.stream.Collectors.joining(", "));
    }

    /**
     * The optional workplace argument, if the operator typed one.
     *
     * <p>This Brigadier version has no map of present arguments to ask, so absence is detected the
     * way the API exposes it: reading an argument the parse never supplied throws. The alternative —
     * making the workplace required — would be a worse command, because a role with no workplace is a
     * legitimate state the model can hold and an operator must be able to assign.
     */
    private static Optional<BuildingId> workplace(CommandContext<CommandSourceStack> context) {
        try {
            return Optional.of(BuildingId.of(LongArgumentType.getLong(context, "workplace")));
        } catch (IllegalArgumentException notSupplied) {
            return Optional.empty();
        }
    }

    /** The lines {@code /citystates person occupation assign} replies with. */
    static List<String> assignedOccupationLines(Person person) {
        return List.of(
                "Person " + person.id().value() + " is now a "
                        + person.occupation().kind().persistedId() + ".",
                "  occupation: " + personOccupationLine(person.occupation()),
                "  workplace: " + (person.occupation().workplace().isPresent()
                        ? "building " + person.occupation().workplace().orElseThrow().value()
                        : "none, which is allowed: the role is the person's, the building is not"
                                + " required to exist in the world"),
                "Nothing physical changed. No entity was created, moved or looked at, and the"
                        + " person's settlement, household, family and location are exactly as they"
                        + " were.");
    }

    /** The lines {@code /citystates person occupation clear} replies with. */
    static List<String> clearedOccupationLines(Person person) {
        return List.of(
                "Person " + person.id().value() + " has no occupation.",
                "  occupation: " + personOccupationLine(person.occupation()),
                "A person with no occupation is still one of the settlement's people; they are"
                        + " simply not counted as available labor.");
    }

    private static String personOccupationLine(Occupation occupation) {
        return switch (occupation.kind()) {
            case OccupationKind.UNASSIGNED -> "unassigned";
            case OccupationKind.LABORER, OccupationKind.CRAFTSMAN -> occupation.kind().persistedId() + (
                    occupation.workplace().isPresent()
                            ? " (workplace: building " + occupation.workplace().orElseThrow().value() + ")"
                            : " (no workplace)");
        };
    }

    /**
     * The lines {@code /citystates person place work} replies with.
     *
     * <p>The reply names the building the workplace resolves to, because that is the one thing an
     * operator placing a person at work wants to confirm, and it names no coordinate: the anchor
     * comes from the building the occupation already names.
     */
    static List<String> placedAtWorkLines(Person person) {
        return List.of(
                "Person " + person.id().value() + " is at work.",
                "semantic location: " + personLocationLine(person.location()),
                "workplace: building " + person.occupation().workplace().orElseThrow().value()
                        + ", the one their occupation already names; the location stores no building id"
                        + " of its own.",
                "The daily routine will bring them back to their household home when the work phase"
                        + " ends, and their projection resolves at that building's logical anchor"
                        + " whenever it is observed and loaded.");
    }

    /** The lines {@code /citystates person place settlement} replies with. */
    static List<String> placedAtSettlementLines(Person person) {
        return List.of(
                "Person " + person.id().value() + " is at settlement "
                        + person.settlementId().value() + ".",
                "semantic location: " + personLocationLine(person.location()),
                "The location names no coordinates. A projection derives its placement from that"
                        + " settlement's anchor, and the location is the same whether the anchor's"
                        + " chunk is loaded or not.");
    }

    /** The lines {@code /citystates person place home} replies with. */
    static List<String> placedAtHomeLines(Person person) {
        return List.of(
                "Person " + person.id().value() + " is at the home of household "
                        + person.location().householdReference().orElseThrow().value() + ".",
                "semantic location: " + personLocationLine(person.location()),
                "The household owns the home building, so the location stores no building id and no"
                        + " coordinates. A projection resolves the chain person, household, building,"
                        + " anchor when it next needs a place to stand.");
    }

    private static int diePerson(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        WorldSimulation simulation = simulation(source);
        if (simulation == null) {
            return noSimulation(source);
        }
        PersonId id = PersonId.of(LongArgumentType.getLong(context, "id"));
        boolean recorded;
        try {
            recorded = simulation.recordLogicalDeath(id);
        } catch (IllegalArgumentException e) {
            source.sendFailure(Component.literal(e.getMessage()));
            return 0;
        }
        if (!recorded) {
            return reply(source, List.of("Person " + id.value()
                    + " is already dead; no second death fact was recorded."));
        }
        Person dead = simulation.persons().find(id).orElseThrow();
        activeSave(source);
        return reply(source, List.of(
                "Person " + dead.id().value() + " " + nameOrIdReference(dead) + " died at tick "
                        + simulation.tickCount() + ".",
                "The death was logical: no entity, chunk or player was involved, and exactly one death"
                        + " fact was recorded at the current tick.",
                "The identity, its birth time, its kinship and its household membership remain; any"
                        + " physical projection is stale now and discards itself."));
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
                    + " " + nameOrIdReference(result.person()) + ", projection epoch "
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

    private static int createBuilding(CommandContext<CommandSourceStack> context, String dimensionId) {
        CommandSourceStack source = context.getSource();
        WorldSimulation simulation = simulation(source);
        if (simulation == null) {
            return noSimulation(source);
        }
        BuildingType type;
        try {
            type = BuildingType.byPersistedId(StringArgumentType.getString(context, "type"));
        } catch (IllegalArgumentException e) {
            source.sendFailure(Component.literal(e.getMessage()));
            return 0;
        }
        SettlementId settlementId = SettlementId.of(LongArgumentType.getLong(context, "settlement"));
        int x = IntegerArgumentType.getInteger(context, "x");
        int y = IntegerArgumentType.getInteger(context, "y");
        int z = IntegerArgumentType.getInteger(context, "z");
        try {
            WorldPosition anchor = WorldPosition.of(WorldDimension.of(dimensionId), x, z);
            Building building = simulation.createBuilding(type, settlementId, anchor, y);
            activeSave(source);
            return reply(source, List.of(
                    "Created building " + building.id().value() + " (" + building.type() + ") in settlement "
                            + settlementId.value() + ", anchored at " + building.anchor() + " base y "
                            + building.baseY() + ".",
                    "It exists logically with no blocks placed, and it is already constructing. Its "
                            + "construction needs " + building.construction().required() + " unit(s) of work"
                            + " and no observation of the world at all.",
                    "Request its physical projection with `/citystates building project "
                            + building.id().value() + "`; nothing is placed before the construction"
                            + " is complete."));
        } catch (IllegalArgumentException e) {
            source.sendFailure(Component.literal(e.getMessage()));
            return 0;
        }
    }

    private static int inspectBuilding(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        WorldSimulation simulation = simulation(source);
        if (simulation == null) {
            return noSimulation(source);
        }
        BuildingId id = BuildingId.of(LongArgumentType.getLong(context, "id"));
        List<String> lines = buildingInfoLines(simulation, id);
        if (lines == null) {
            source.sendFailure(Component.literal("No building with id " + id.value() + "."));
            return 0;
        }
        return reply(source, lines);
    }

    private static int projectBuilding(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        WorldSimulation simulation = simulation(source);
        if (simulation == null) {
            return noSimulation(source);
        }
        BuildingId id = BuildingId.of(LongArgumentType.getLong(context, "id"));
        try {
            Building building = simulation.requestBuildingProjection(id);
            // Requesting is itself a state change -- a projection in an unloaded chunk can sit
            // here for a long while before the poll saves anything -- so the request is saved with
            // the reply that reports it, exactly as creating the building is.
            activeSave(source);
            return reply(source, projectionStatusLines(building));
        } catch (IllegalArgumentException e) {
            source.sendFailure(Component.literal(e.getMessage()));
            return 0;
        }
    }

    private static int createHousehold(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        WorldSimulation simulation = simulation(source);
        if (simulation == null) {
            return noSimulation(source);
        }
        SettlementId settlementId = SettlementId.of(LongArgumentType.getLong(context, "settlement"));
        try {
            Household household = simulation.createHousehold(settlementId);
            activeSave(source);
            return reply(source, createdHouseholdLines(household));
        } catch (IllegalArgumentException e) {
            source.sendFailure(Component.literal(e.getMessage()));
            return 0;
        }
    }

    private static int addHouseholdMember(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        WorldSimulation simulation = simulation(source);
        if (simulation == null) {
            return noSimulation(source);
        }
        HouseholdId householdId = HouseholdId.of(LongArgumentType.getLong(context, "household"));
        PersonId personId = PersonId.of(LongArgumentType.getLong(context, "person"));
        try {
            Household household = simulation.addHouseholdMember(householdId, personId);
            activeSave(source);
            return reply(source, List.of(
                    "Person " + personId.value() + " joined household " + householdId.value() + ".",
                    householdStateLine(household)));
        } catch (IllegalArgumentException e) {
            source.sendFailure(Component.literal(e.getMessage()));
            return 0;
        }
    }

    private static int assignHouseholdHome(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        WorldSimulation simulation = simulation(source);
        if (simulation == null) {
            return noSimulation(source);
        }
        HouseholdId householdId = HouseholdId.of(LongArgumentType.getLong(context, "household"));
        BuildingId buildingId = BuildingId.of(LongArgumentType.getLong(context, "building"));
        try {
            Household household = simulation.assignHouseholdHome(householdId, buildingId);
            activeSave(source);
            return reply(source, List.of(
                    "Household " + householdId.value() + " lives in building " + buildingId.value() + ".",
                    householdStateLine(household),
                    "The building needs no blocks for this: residence is logical state, so the household"
                            + " lives there whether or not the construction has finished and whether or"
                            + " not its chunk has ever been loaded."));
        } catch (IllegalArgumentException e) {
            source.sendFailure(Component.literal(e.getMessage()));
            return 0;
        }
    }

    private static int clearHouseholdHome(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        WorldSimulation simulation = simulation(source);
        if (simulation == null) {
            return noSimulation(source);
        }
        HouseholdId householdId = HouseholdId.of(LongArgumentType.getLong(context, "household"));
        try {
            Household household = simulation.clearHouseholdHome(householdId);
            activeSave(source);
            return reply(source, List.of(
                    "Household " + householdId.value() + " has no home.",
                    householdStateLine(household),
                    "The building is untouched: it keeps existing, constructing and projecting on its own."));
        } catch (IllegalArgumentException e) {
            source.sendFailure(Component.literal(e.getMessage()));
            return 0;
        }
    }

    private static int inspectHousehold(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        WorldSimulation simulation = simulation(source);
        if (simulation == null) {
            return noSimulation(source);
        }
        HouseholdId id = HouseholdId.of(LongArgumentType.getLong(context, "id"));
        List<String> lines = householdInfoLines(simulation, id);
        if (lines == null) {
            source.sendFailure(Component.literal("No household with id " + id.value() + "."));
            return 0;
        }
        return reply(source, lines);
    }

    private static int inspectResources(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        WorldSimulation simulation = simulation(source);
        if (simulation == null) {
            return noSimulation(source);
        }
        SettlementId id = SettlementId.of(LongArgumentType.getLong(context, "settlement"));
        List<String> lines = resourceLines(simulation, id);
        if (lines == null) {
            source.sendFailure(Component.literal("No settlement with id " + id.value() + "."));
            return 0;
        }
        return reply(source, lines);
    }

    private static int creditResource(CommandContext<CommandSourceStack> context) {
        return changeResource(context, true);
    }

    private static int debitResource(CommandContext<CommandSourceStack> context) {
        return changeResource(context, false);
    }

    /**
     * One credit or debit, by way of {@link WorldSimulation}.
     *
     * <p>A refusal is reported as the model's own message, exactly as {@code found} does: the reason
     * a ledger is not being changed comes from the ledger's rules rather than from a second copy of
     * them here, and — because the model's arithmetic is finished before the settlement record is
     * replaced — a refusal has provably changed nothing. There is no partial success to clean up.
     */
    private static int changeResource(CommandContext<CommandSourceStack> context, boolean credit) {
        CommandSourceStack source = context.getSource();
        WorldSimulation simulation = simulation(source);
        if (simulation == null) {
            return noSimulation(source);
        }
        SettlementId id = SettlementId.of(LongArgumentType.getLong(context, "settlement"));
        String kindId = StringArgumentType.getString(context, "kind");
        long amount = LongArgumentType.getLong(context, "amount");
        try {
            ResourceKind kind = ResourceKind.byPersistedId(kindId);
            Settlement settlement = credit
                    ? simulation.creditResource(id, kind, amount)
                    : simulation.debitResource(id, kind, amount);
            activeSave(source);
            return reply(source, resourceChangeLines(settlement, kind, amount, credit));
        } catch (IllegalArgumentException e) {
            source.sendFailure(Component.literal(e.getMessage()));
            return 0;
        }
    }

    // ------------------------------------------------------------------------------------------
    // Formatting: pure, server-free, and the part worth testing
    // ------------------------------------------------------------------------------------------

    /** The lines {@code /citystates status} prints. */
    static List<String> statusLines(WorldSimulation simulation, int dataVersion, boolean readOnly,
            SimulationPersistenceService.State persistence) {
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
        lines.add("  buildings: " + simulation.buildings().size() + " ("
                + BuildingSummary.projections(simulation.buildings().all()) + ")");
        lines.add("  construction: " + BuildingSummary.constructions(simulation.buildings().all()));
        // Households are reported because nothing in the game shows them: no block, no entity and no
        // chunk depends on them, so a world whose households came back looks identical from inside
        // to one whose did not.
        lines.add("  households: " + simulation.households().size() + " ("
                + HouseholdSummary.describe(simulation.households().all()) + ")");
        lines.add("  historical facts: " + simulation.history().size());
        // A load corrects any settlement whose stored population disagreed with its living identities
        // (docs/adr/0035-demographic-authority.md). The correction leaves no other trace — the gap it
        // closed reads zero afterwards — so without this line an operator could not tell that a save
        // arrived with a count that was not the number of people in it.
        List<Settlements.PopulationCorrection> corrections = simulation.populationCorrections();
        if (!corrections.isEmpty()) {
            lines.add("  population corrections at load: " + corrections.size()
                    + " settlement(s) stored a population that disagreed with their living identities");
            for (Settlements.PopulationCorrection correction : corrections) {
                lines.add("    settlement " + correction.settlementId().value() + " "
                        + correction.settlementName().map(name -> "(\"" + name + "\")")
                                .orElse("(name unknown)")
                        + ": " + correction.storedPopulation()
                        + " stored -> " + correction.livingIdentities() + " living identities");
            }
        }
        // The seed is here so an operator reproducing a surprising world can read it off the status
        // line and reproduce it. Read-only: there is no command that changes it.
        lines.add("  random seed: " + simulation.randomSeed());
        lines.add("  persistence: " + (readOnly
                ? "READ-ONLY this session - the save could not be read, so nothing will be written"
                : "normal - prepared in the background and committed at each flush"));
        if (persistence != null) {
            // The generation counters are here because they are the only visible answer to "is a save
            // keeping up?": prepared behind requested means the worker is behind, and committed behind
            // requested means the file is knowingly older than the world.
            lines.add(String.format("  persistence generations: %d requested, %d preparing, "
                    + "%d prepared, %d committed", persistence.requested(), persistence.preparing(),
                    persistence.prepared(), persistence.committed()));
            lines.add("  persistence writes: " + persistence.promotions() + " promoted, "
                    + persistence.fallbacks() + " prepared on the flushing thread, "
                    + persistence.failures() + " failed"
                    + (persistence.lastFailure().isEmpty()
                            ? ""
                            : " (last: " + persistence.lastFailure() + ")"));
        }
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
                    settlement.id().value(), nameOrUnknown(settlement), settlement.population(),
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
        lines.add("  name: " + nameOrUnknown(settlement));
        lines.add("  location: " + settlement.location().dimension()
                + " (" + settlement.location().x() + ", " + settlement.location().z() + ")");
        lines.add("  founded at: tick " + settlement.foundedAt().tick()
                + " (day " + settlement.foundedAt().day() + ")");
        lines.add("  population: " + settlement.population()
                + " of " + settlement.subsistenceCapacity() + " supported");
        lines.addAll(demographicCoverageLines(simulation.demographicCoverageOf(settlement.id())));
        lines.add("  resources: " + describeResources(settlement.resources()));

        List<HistoricalFact> relevant = factsAbout(simulation, settlement.id());
        lines.add("  history: " + relevant.size() + " fact(s)");
        for (HistoricalFact fact : relevant) {
            lines.add("    tick " + fact.at().tick() + " - " + describe(fact));
        }
        return lines;
    }

    /**
     * The lines {@code /citystates labor <id>} prints, or {@code null} for an unknown settlement.
     *
     * <p>Every number here is derived from the people on demand — the kind lines partition the
     * worker list, and the workplace lines are the workplace query itself — so the summary cannot
     * report a total the model does not hold. Dead people are excluded and the line says so,
     * because a settlement whose late members are still counted is a settlement whose labor means
     * something other than what an operator reads.
     */
    static List<String> laborLines(WorldSimulation simulation, SettlementId id) {
        return simulation.settlements().find(id).map(settlement -> {
            List<String> lines = new ArrayList<>();
            List<Person> workers = simulation.workersIn(id);
            lines.add("Labor in settlement " + settlement.id().value() + " ("
                    + nameOrUnknown(settlement) + ")");
            lines.add("  living workers: " + workers.size());
            for (OccupationKind kind : OccupationKind.values()) {
                if (kind.allowsWorkplace()) {
                    lines.add("  " + kind.persistedId() + ": "
                            + simulation.workersOfKind(id, kind).size());
                }
            }
            List<BuildingId> workplaces = new ArrayList<>();
            for (Person worker : workers) {
                worker.occupation().workplace().ifPresent(workplaces::add);
            }
            lines.add("  with a workplace: " + workplaces.size() + " of " + workers.size());
            for (BuildingId workplace : distinctInOrder(workplaces)) {
                lines.add("    building " + workplace.value() + ": "
                        + simulation.workersAtWorkplace(workplace).size() + " worker(s)");
            }
            lines.add("  dead people are not labor; their last occupation is kept on the person.");
            return lines;
        }).orElse(null);
    }

    /** Distinct values in first-seen order, because enumeration order is carried, never derived. */
    private static List<BuildingId> distinctInOrder(List<BuildingId> ids) {
        List<BuildingId> distinct = new ArrayList<>();
        for (BuildingId id : ids) {
            if (!distinct.contains(id)) {
                distinct.add(id);
            }
        }
        return distinct;
    }

    /**
     * The lines {@code /citystates resource info <settlement>} prints, or {@code null} for an
     * unknown settlement.
     *
     * <p>Every kind in the vocabulary is listed, not only the ones with a quantity. A settlement that
     * has never been credited and one that spent everything it had print identically here, and that
     * is correct: both hold nothing, and the model has nothing to distinguish them with yet. The
     * zero rows are what make the difference visible later, when a real system credits something.
     *
     * <p>The order is the vocabulary's declaration order, not the order anything was credited in, so
     * a restored settlement and a fresh one print the same block.
     */
    static List<String> resourceLines(WorldSimulation simulation, SettlementId id) {
        return simulation.settlements().find(id).map(settlement -> {
            List<String> lines = new ArrayList<>();
            lines.add("Resources of settlement " + settlement.id().value() + " ("
                    + nameOrUnknown(settlement) + ")");
            for (ResourceKind kind : ResourceKind.values()) {
                lines.add("  " + kind.persistedId() + ": "
                        + settlement.resources().quantity(kind));
            }
            lines.add("  " + describeResources(settlement.resources()));
            // The numbers an operator needs to predict the next day: what is stored, what could
            // grow it, what could work at it, what will eat it, and what the balance is. Both the
            // production and the demand figures are the model's own formulas rather than repeats of
            // them, so an operator can check this block against what the next boundary actually does.
            long laborers = simulation.workersOfKind(id, OccupationKind.LABORER).size();
            long produced = FoodProductionSubsystem.producedPerDay(settlement, laborers);
            long demand = simulation.dailyFoodDemandOf(id);
            long stored = settlement.resources().quantity(ResourceKind.FOOD);
            lines.add("Daily food balance (production then consumption, once per in-game day, next at"
                    + " tick " + (simulation.tickCount() / SimulationTime.TICKS_PER_DAY + 1L) + "): "
                    + balanceWords(produced, demand, stored));
            lines.add("  stored now: " + stored);
            lines.add("  production: " + productionLines(settlement, laborers));
            lines.add("  living laborers: " + laborers
                    + " (only the productive occupation counts; craftsmen and the dead do not)");
            lines.add("  subsistence capacity: " + settlement.subsistenceCapacity()
                    + ", which bounds the harvest at "
                    + settlement.subsistenceCapacity() * FoodProductionSubsystem.FOOD_UNITS_PER_CAPACITY
                    + " unit(s) per pass however many workers there are");
            lines.add("  household demand: " + demand
                    + " unit(s) per pass, one for every living member of every household here ("
                    + simulation.livingHouseholdMembersOf(id) + " member(s) in "
                    + householdsOf(simulation, id) + " household(s)); people in no household demand"
                    + " nothing, so this is a lower bound on what is eaten");
            lines.add("  next pass: " + nextPassWords(produced, demand, stored));
            lines.addAll(allocationLines(simulation, id));
            lines.addAll(foodStressLines(simulation, id));
            lines.add("  these are logical units counted by the model. There is no item, chest or"
                    + " container behind them, and no chunk needs to be loaded to read or change"
                    + " them, to grow them or to eat them.");
            lines.add("  a shortage is shared between the settlement's households in proportion to"
                    + " how many living members each has, which is a rule about who absorbs a"
                    + " shortage and not a judgement about who deserves food. A settlement short of"
                    + " food spends what it has, and every household is named above with what it"
                    + " received and what it went without. Subsistence capacity bounds what can be"
                    + " grown and still has nothing to do with eating.");
            lines.add("  a shortfall does nothing yet: no hunger, no health effect and no effect on"
                    + " population, and nothing is recorded as a fact.");
            return List.copyOf(lines);
        }).orElse(null);
    }

    /**
     * The production line's own arithmetic, taken from the subsystem rather than repeated here.
     *
     * <p>The same call the daily pass makes, so the number an operator reads is the number the model
     * will use. A second copy of the formula in the glue is exactly the kind of thing that drifts out
     * of step with the core and is then believed.
     */
    private static String productionLines(Settlement settlement, long livingLaborers) {
        long laborTerm = livingLaborers * FoodProductionSubsystem.LABORERS_PER_FOOD_UNIT;
        long capacityTerm = settlement.subsistenceCapacity() * FoodProductionSubsystem.FOOD_UNITS_PER_CAPACITY;
        String binding = laborTerm <= capacityTerm
                ? "labor is the limit (" + laborTerm + " unit(s) of labor)"
                : "capacity is the limit (" + capacityTerm + " unit(s) of capacity)";
        return FoodProductionSubsystem.producedPerDay(settlement, livingLaborers)
                + " unit(s) per pass - " + binding;
    }

    /**
     * How many households a settlement holds, for the diagnostic.
     *
     * <p>A walk of the world's households rather than an index: this is an inspection path, and an
     * index built for an operator command is a structure the simulation itself has no use for.
     */
    private static long householdsOf(WorldSimulation simulation, SettlementId id) {
        long count = 0L;
        for (Household household : simulation.households().all()) {
            if (household.settlementId().equals(id)) {
                count++;
            }
        }
        return count;
    }

    /**
     * The shape of the next day in one phrase, from the three numbers the model reports.
     *
     * <p>Computed with a saturating add, because a diagnostic that printed a negative available
     * figure for a settlement an operator had just credited to the limit would be worse than no
     * diagnostic: it would be confidently wrong.
     */
    private static String balanceWords(long produced, long demand, long stored) {
        long available = saturatingAdd(stored, produced);
        long consumed = Math.min(demand, available);
        long shortfall = demand - consumed;
        long net = produced - consumed;
        if (shortfall > 0L) {
            return "short " + shortfall + " unit(s) per pass";
        }
        if (net > 0L) {
            return "a surplus of " + net + " unit(s) per pass";
        }
        if (net < 0L) {
            return "drawing " + -net + " unit(s) per pass out of the store";
        }
        return "an exact balance";
    }

    /** The next pass, as the arithmetic it will perform, for checking a prediction against a result. */
    private static String nextPassWords(long produced, long demand, long stored) {
        long available = saturatingAdd(stored, produced);
        long consumed = Math.min(demand, available);
        long shortfall = demand - consumed;
        return "produces " + produced + ", spends " + consumed + " of the " + available
                + " available, leaves " + (available - consumed)
                + (shortfall > 0L ? ", and is short by " + shortfall : "");
    }

    /** An addition that stops at {@code Long.MAX_VALUE} rather than wrapping into a negative. */
    private static long saturatingAdd(long left, long right) {
        if (right > 0L && left > Long.MAX_VALUE - right) {
            return Long.MAX_VALUE;
        }
        return left + right;
    }

    /** The lines a successful credit or debit prints. */
    static List<String> resourceChangeLines(Settlement settlement, ResourceKind kind, long amount,
            boolean credit) {
        return List.of(
                (credit ? "Credited " : "Debited ") + amount + " " + kind.persistedId()
                        + (credit ? " to " : " from ") + "settlement " + settlement.id().value()
                        + "; it now holds " + settlement.resources().quantity(kind) + ".",
                describeResources(settlement.resources()));
    }

    /** One line naming everything a settlement holds, in the vocabulary's own order. */
    private static String describeResources(ResourceLedger resources) {
        if (resources.isEmpty()) {
            return "nothing";
        }
        List<String> held = new ArrayList<>();
        for (var entry : resources.entries()) {
            held.add(entry.getValue() + " " + entry.getKey().persistedId());
        }
        return String.join(", ", held) + " (recorded)";
    }

    /** The lines {@code /citystates person info <id>} prints, or {@code null} for an unknown id. */
    static List<String> personInfoLines(WorldSimulation simulation, PersonId id) {
        return simulation.persons().find(id).map(person -> {
            String parents = simulation.parentsOf(id).orElse(List.of()).stream()
                    .map(parent -> Long.toString(parent.value()))
                    .collect(java.util.stream.Collectors.joining(", "));
            String children = simulation.childrenOf(id).orElse(List.of()).stream()
                    .map(child -> Long.toString(child.value()))
                    .collect(java.util.stream.Collectors.joining(", "));
            String spouse = simulation.spouseOf(id).map(spouseId -> Long.toString(spouseId.value()))
                    .orElse("none");
            String birth = person.birthAt().map(bornAt -> "tick " + bornAt.tick())
                    .orElse("unknown");
            String household = simulation.householdOf(id)
                    .map(householdOf -> Long.toString(householdOf.id().value()))
                    .orElse("none");
            long now = simulation.tickCount();
            String lifetime;
            if (person.birthAt().isEmpty()) {
                // Structural, permanent and distinct from any age: an operator must be able to tell
                // "nobody recorded when this person was born" from "this person is zero days old".
                lifetime = "unknown";
            } else if (person.birthAt().orElseThrow().tick() > now) {
                // A birth after the clock is a contradiction the loader would have refused; reporting
                // it as such beats both a negative age and a crash in an inspection command.
                lifetime = "not yet at tick " + person.birthAt().orElseThrow().tick();
            } else {
                // Ticks are what the model stores, so they stay printed; the parenthesised age is the
                // human reading of the same fact, from the one place that defines it, and the stage is
                // that same age read by the one policy — derived, never stored, and printed only where
                // the birth is known, so an unknown birth invents no stage.
                HumanTime.Age age = simulation.ageOf(id).orElseThrow();
                LifeStage stage = simulation.lifeStageOf(id).orElseThrow();
                lifetime = simulation.lifetimeAt(id, SimulationTime.of(now)).orElseThrow()
                        + " tick(s) (age " + age.years() + " year(s), " + age.days() + " day(s), stage "
                        + stage + ")";
            }
            return List.of(
                    "Person " + person.id().value(),
                    "  name: " + nameOrUnknown(person),
                    "  settlement: " + person.settlementId().value(),
                    "  semantic location: " + personLocationLine(person.location()),
                    "  routine: " + routineLine(simulation, person),
                    "  occupation: " + personOccupationLine(person.occupation()),
                    "  household: " + household,
                    "  parents: " + (parents.isEmpty() ? "none" : parents),
                    "  children: " + (children.isEmpty() ? "none" : children),
                    "  spouse: " + spouse,
                    "  birth: " + birth,
                    "  biological sex: " + biologicalSexLine(person.biologicalSex()),
                    "  elapsed lifetime: " + lifetime,
                    "  life: " + (person.alive() ? "alive" : "dead"),
                    "  projection epoch: " + person.projectionEpoch(),
                    "  projection: " + (person.projectionActive() ? "active" : "none"));
        }).orElse(null);
    }

    /**
     * The routine line: which phase the clock is in, and whether this person follows it.
     *
     * <p>Both halves are derived — the phase from the tick modulo the day, eligibility from the
     * person's own records — because neither is stored. Reporting them together is the point: a
     * person who is not eligible is not a bug to be discovered at the next boundary, and a world
     * that says "work phase" is saying what the next routine pass will do, not what a person did.
     */
    private static String routineLine(WorldSimulation simulation, Person person) {
        String phase = WorkRoutineSubsystem.phaseAt(SimulationTime.of(simulation.tickCount())) == Phase.WORK
                ? "work phase" : "home phase";
        return simulation.followsWorkRoutine(person.id()) ? phase : phase + " (not eligible: needs a job at a"
                + " workplace and a household with a home)";
    }

    private static String personLocationLine(PersonLocation location) {
        return switch (location) {
            case PersonLocation.AtSettlement ignored -> "at settlement";
            case PersonLocation.AtHome atHome -> "at home (household " + atHome.householdId().value() + ")";
            case PersonLocation.AtWork ignored -> "at work";
        };
    }

    /**
     * The lines {@code /citystates building info <id>} prints, or {@code null} for an unknown id.
     *
     * <p>Construction and projection are reported separately because they are two different
     * questions, and the interesting case is the one where they disagree: a finished building with
     * no confirmed cells is a building the model has finished and the world has not looked at, which
     * is the normal state of a city far from anybody. When a projection is stopped, the conflict
     * line names the cell and what was found there, which is the difference between "the projection
     * is not finishing" and "somebody's block is in the way".
     */
    static List<String> buildingInfoLines(WorldSimulation simulation, BuildingId id) {
        return simulation.buildings().find(id).map(building -> {
            List<String> lines = new ArrayList<>();
            lines.add("Building " + building.id().value());
            lines.add("  type: " + building.type());
            lines.add("  settlement: " + building.settlementId().value());
            lines.add("  anchor: " + building.anchor() + ", base y " + building.baseY());
            lines.add("  blueprint: " + building.cellCount() + " cell(s)");
            lines.add("  construction: " + building.construction().work() + " of "
                    + building.construction().required() + " unit(s) ("
                    + building.construction().status().label() + ")");
            lines.add("  projection: " + building.projection().status().persistedId() + " ("
                    + building.projection().confirmedCount() + " of " + building.cellCount()
                    + " cell(s) confirmed)");
            lines.add("  conflict: " + building.projection().conflict()
                    .map(BuildingProjection.Conflict::toString)
                    .orElse("none"));
            return List.copyOf(lines);
        }).orElse(null);
    }

    /**
     * The lines {@code /citystates building project <id>} prints.
     *
     * <p>States the three bounds an operator would otherwise have to take on trust: that nothing is
     * placed before the construction is complete, the per-cycle cell budget, and that no chunk is
     * ever force-loaded. All three are the reason requesting a projection cannot spike the server,
     * build a building early, or drag in unloaded terrain.
     */
    static List<String> projectionStatusLines(Building building) {
        return List.of(
                "Building " + building.id().value() + " projection: "
                        + building.projection().status().persistedId() + " ("
                        + building.projection().confirmedCount() + " of " + building.cellCount()
                        + " cell(s) confirmed), construction "
                        + building.construction().work() + " of " + building.construction().required()
                        + " unit(s) (" + building.construction().status().label() + ").",
                building.construction().isComplete()
                        ? "The construction is complete, so the projection may place blocks as soon "
                                + "as the chunk is loaded."
                        : "The construction is not complete, so nothing will be placed until it is;"
                                + " the request stands and the projection begins by itself afterwards.",
                "Physical work is bounded to " + BuildingProjection.MAX_CELLS_PER_CYCLE
                        + " cell(s) per cycle and never force-loads a chunk; a cell that is already"
                        + " correct is not rewritten.",
                "A projection stops at a cell that already holds something unexpected, preserving it."
                        + " Clear that block and run this command again to resume from the cells"
                        + " already confirmed.");
    }

    /** The lines {@code /citystates household create <settlement>} prints. */
    static List<String> createdHouseholdLines(Household household) {
        return List.of(
                "Created household " + household.id().value() + " in settlement "
                        + household.settlementId().value() + ".",
                "It exists with no members and no home, and it is already persistent. Members and a home"
                        + " are separate steps: `/citystates household member add " + household.id().value()
                        + " <person>` and `/citystates household home assign " + household.id().value()
                        + " <building>`.");
    }

    /** One line stating a household's membership and home, in the same shape everywhere it appears. */
    static String householdStateLine(Household household) {
        return "Household " + household.id().value() + " (settlement "
                + household.settlementId().value() + ") has " + household.memberCount() + " member(s) and "
                + (household.hasHome()
                        ? "lives in building " + household.home().orElseThrow().value()
                        : "no home")
                + ".";
    }

    /**
     * The lines {@code /citystates household info <id>} prints, or {@code null} for an unknown id.
     *
     * <p>Members are listed in membership order with their names, because an id is what the model
     * stores and a name is what an operator recognises. A dead member is listed as dead rather than
     * hidden: a household keeps the identity of somebody who has died, and reporting a dead member
     * as a missing person would be the wrong kind of reassuring.
     *
     */
    /**
     * A person's name for a diagnostic that has a field for one.
     *
     * <p>An unknown name prints as {@code unknown}, honestly and in the same place a name would
     * have been. It is never blank, never a placeholder and never the word the person is actually
     * called — a person called "Unknown" is indistinguishable here, which is the price of a
     * human-readable diagnostic line and not a reason to write a fabricated name into the record.
     */
    static String nameOrUnknown(Person person) {
        return person.name().orElse(UNKNOWN_NAME_LABEL);
    }

    /**
     * A settlement's display name for a diagnostic that has a field for one.
     *
     * <p>The same convention as {@link #nameOrUnknown(Person)}, and for the same reason: an unknown
     * name prints as {@code unknown}, honestly and in the same place a name would have been. See
     * {@code docs/adr/0048-fresh-world-bootstrap.md}.
     */
    static String nameOrUnknown(Settlement settlement) {
        return settlement.name().orElse(UNKNOWN_NAME_LABEL);
    }

    /**
     * A settlement's name, or an id-derived reference when the model has none.
     *
     * <p><b>The {@code Settlement #3 (name unknown)} form is derived from {@link SettlementId} here,
     * at render time, and written nowhere.</b> It is not a name, not persisted, not in any history fact
     * and not the settlement's identity: it exists so a reply about a place the model cannot name is
     * still unambiguous. A surface that stored what this returns would be creating the second label
     * {@code docs/adr/0041-name-and-identity-label-semantics.md} refuses, and a world may perfectly
     * well begin with no name for the place it begins in — see
     * {@code docs/adr/0048-fresh-world-bootstrap.md}.
     */
    static String nameOrIdReference(Settlement settlement) {
        return settlement.name()
                .map(name -> "\"" + name + "\"")
                .orElse("Settlement #" + settlement.id().value() + " (name unknown)");
    }

    /**
     * A person's name, or an id-derived reference when they have none.
     *
     * <p><b>The {@code Person #186} form is derived from {@link PersonId} here, at render time, and
     * written nowhere.</b> It is not a name, it is not persisted, it is not in any history fact and
     * it is not the person's identity: it exists so that a reply about somebody the model cannot
     * name is still unambiguous, and a surface that stores what this returns would be creating the
     * second representation
     * {@code docs/adr/0041-name-and-identity-label-semantics.md} refuses. The id is already in
     * every reply this is embedded in, so the label adds the one thing missing: it says the absence
     * is an absence rather than a blank.
     */
    static String nameOrIdReference(Person person) {
        return person.name()
                .map(name -> "\"" + name + "\"")
                .orElse("Person #" + person.id().value() + " (name unknown)");
    }

    /**
     * The residence chain of a household, in the order an operator reads it.
     *
     * <p>Members are listed in membership order with their names, because an id is what the model
     * stores and a name is what an operator recognises — and with {@code unknown} where the model has
     * none, which is the same word the rest of the diagnostics use. A dead member is listed as dead
     * rather than hidden: a household keeps the identity of somebody who has died, and reporting a
     * dead member as a missing person would be the wrong kind of reassuring.
     *
     * <p>The home is reported with the building's type and, if it still exists, nothing else — the
     * household knows a building id and the building knows where it is, which is the whole of the
     * residence chain. A home that the world no longer holds is reported as missing rather than
     * quietly dropped, because that is a state an operator should see.
     */
    static List<String> householdInfoLines(WorldSimulation simulation, HouseholdId id) {
        return simulation.households().find(id).map(household -> {
            List<String> lines = new ArrayList<>();
            lines.add("Household " + household.id().value());
            lines.add("  settlement: " + household.settlementId().value());
            lines.add("  members: " + household.memberCount());
            for (PersonId member : household.members()) {
                lines.add("    person " + member.value() + " "
                        + simulation.persons().find(member)
                                .map(person -> nameOrUnknown(person) + " ("
                                        + (person.alive() ? "alive" : "dead") + ")")
                                .orElse("missing"));
            }
            lines.add("  home: " + household.home()
                    .map(home -> "building " + home.value() + " ("
                            + simulation.buildings().find(home).map(building -> building.type().toString())
                                    .orElse("missing")
                            + ")")
                    .orElse("none"));
            lines.addAll(foodSecurityLines(household.foodSecurity()));
            lines.addAll(householdFoodLines(simulation, household.settlementId(), id));
            return List.copyOf(lines);
        }).orElse(null);
    }

    /**
     * What this household was actually given, as its own last completed daily allocation.
     *
     * <p>This is history rather than a prediction, and it is worth keeping visibly distinct from
     * the block below it: one is what happened, the other is what would happen if the day ended now.
     * An operator asking "how has this household been doing" wants the first and must not be given
     * the second.
     *
     * <p>The streak is reported in the only terms it has: consecutive days on which this household
     * was allocated less than it asked for. It is not days without food, not days of malnutrition
     * and not days of damage, because nothing in the model counts those. The line says so, in the
     * same breath as the number, so a hundred-day streak is not read as a hundred days of suffering
     * that the model has silently chosen not to simulate.
     */
    private static List<String> foodSecurityLines(FoodSecurity security) {
        if (!security.observed()) {
            return List.of("  food security: no daily observation yet"
                    + " (a household has no food history until its first day boundary)");
        }
        DailyAllocation day = security.lastDay().orElseThrow();
        List<String> lines = new ArrayList<>();
        lines.add("  food security: " + day.fulfillment().description()
                + " - " + day.allocated() + " / " + day.demand()
                + (day.shortfall() > 0L ? ", short " + day.shortfall() : "")
                + ", shortage streak " + security.consecutiveShortageDays() + " day(s)"
                + episodeClause(security));
        lines.add("    the streak counts consecutive days allocated less than demanded. It is not"
                + " days without food and it currently means nothing at all: no hunger, no health,"
                + " no mortality, no effect on population.");
        return lines;
    }

    /**
     * The current shortage episode, appended to a food-security line, or nothing at all.
     *
     * <p>Printed only while a shortage is running, because an ended episode is not kept and there
     * is therefore nothing to print. The two totals are printed as the whole numbers they are, with
     * the shortfall between them, and the ratio last and in parentheses — the ratio is a formatted
     * reading of two integers and is not stored anywhere.
     *
     * <p>A household loaded from a save file written before the episode existed has a real, known
     * streak and an unknown depth, and the line says exactly that rather than printing a number it
     * would have to invent. "Unknown" is a fact about the file, and an operator deciding whether it
     * matters needs to be able to see it is there.
     */
    private static String episodeClause(FoodSecurity security) {
        if (!security.inShortageEpisode()) {
            return "";
        }
        if (!security.episodeSeverityKnown()) {
            return ", earlier episode severity unknown (this save file never recorded it)";
        }
        return ", episode " + security.episodeAllocated() + " / " + security.episodeDemand()
                + " supplied, short " + security.episodeShortfall()
                + " (" + percent(security.episodeFulfillmentRatio()) + ")";
    }

    /**
     * This household's share of its settlement's daily food allocation.
     *
     * <p>The figures are the core's own
     * {@link com.citystates.simulation.settlement.HouseholdFoodAllocation}, recomputed rather than
     * remembered, so what an operator reads here is exactly what the next day boundary will divide.
     * The fulfillment percentage is formatted from the ratio and is not stored anywhere.
     *
     * <p>The last line is the one that matters most: a household that is short is named as short,
     * and it is said that this currently means nothing at all. An operator looking at a percentage
     * and finding no consequence recorded for it deserves to be told so in the same breath.
     */
    private static List<String> householdFoodLines(WorldSimulation simulation, SettlementId settlementId,
            HouseholdId householdId) {
        HouseholdFoodAllocation allocation = simulation.foodAllocationOf(settlementId);
        HouseholdFoodAllocation.HouseholdShare share = allocation.shareOf(householdId).orElse(null);
        if (share == null) {
            return List.of();
        }
        List<String> lines = new ArrayList<>();
        lines.add("  daily food (if the day ended now, from settlement " + settlementId.value() + ")");
        lines.add("    demand: " + share.demand() + " unit(s), one per living member");
        lines.add("    allocated: " + share.allocated() + " unit(s)");
        lines.add("    shortfall: " + share.shortfall() + " unit(s), "
                + percent(share.fulfillmentRatio()) + " of what it asked for");
        lines.add("    a shortfall is computed and reported but has no effect yet: no hunger, no"
                + " health, no change to population, and no fact recorded. It is the one number here"
                + " that does not do anything.");
        return lines;
    }

    /**
     * The per-household breakdown of a settlement's daily food allocation, for
     * {@code /citystates resource info}.
     *
     * <p>Listed whenever the settlement has households, including when nobody is short, because
     * "every household was made whole" is the answer to "is my settlement in trouble" and an
     * operator should not have to infer it from a total.
     */
    private static List<String> allocationLines(WorldSimulation simulation, SettlementId id) {
        HouseholdFoodAllocation allocation = simulation.foodAllocationOf(id);
        if (allocation.households().isEmpty()) {
            return List.of();
        }
        List<String> lines = new ArrayList<>();
        lines.add("  allocation of that food, in proportion to each household's living members ("
                + allocation.households().size() + " household(s), " + allocation.totalDemand()
                + " unit(s) demanded, " + allocation.consumable() + " available to give):");
        for (HouseholdFoodAllocation.HouseholdShare share : allocation.households()) {
            lines.add("    household " + share.householdId().value() + ": "
                    + share.allocated() + " of " + share.demand() + " ("
                    + percent(share.fulfillmentRatio()) + ")"
                    + (share.fullyFulfilled() ? "" : ", short " + share.shortfall()));
        }
        lines.addAll(recordedShortageLines(simulation, id));
        return lines;
    }

    /**
     * What this settlement's households were actually given on their last completed day, for
     * {@code /citystates resource info}.
     *
     * <p>Separate from the block above, and after it, because the two answer different questions.
     * The allocation above is what <i>would</i> happen if the day ended now; this is what
     * <i>has</i> happened, one record per household. Only households with a shortage streak are
     * listed, because "how many households here have been short, and for how long" is the question
     * an operator asks next and the answer is otherwise buried in a per-household dump.
     *
     * <p>Households with no daily observation yet are counted and not listed: they have no history,
     * which is a real and common state, and saying "0 short" over a settlement where nothing has
     * happened yet would read as an all-clear.
     */
    private static List<String> recordedShortageLines(WorldSimulation simulation, SettlementId id) {
        long observed = 0L;
        long shortHouseholds = 0L;
        long longestStreak = 0L;
        List<String> worst = new ArrayList<>();
        for (Household household : simulation.households().all()) {
            if (!household.settlementId().equals(id)) {
                continue;
            }
            FoodSecurity security = household.foodSecurity();
            if (!security.observed()) {
                continue;
            }
            observed++;
            long streak = security.consecutiveShortageDays();
            if (streak > 0L) {
                shortHouseholds++;
                if (streak > longestStreak) {
                    longestStreak = streak;
                }
                worst.add("    household " + household.id().value() + ": streak " + streak
                        + " day(s), last day "
                        + security.lastDay().orElseThrow().fulfillment().description()
                        + " - " + security.lastDay().orElseThrow().allocated() + " / "
                        + security.lastDay().orElseThrow().demand()
                        + episodeClause(security));
            }
        }
        if (observed == 0L) {
            return List.of("  recorded food security: no household here has completed a daily"
                    + " allocation yet");
        }
        List<String> lines = new ArrayList<>();
        lines.add("  last completed day, recorded: " + observed + " household(s) observed, "
                + shortHouseholds + " currently short"
                + (shortHouseholds == 0L ? "" : ", longest streak " + longestStreak + " day(s)"));
        lines.addAll(worst);
        lines.add("    a streak counts consecutive days allocated less than demanded. It is not"
                + " days without food and it currently means nothing at all: no hunger, no health,"
                + " no mortality, no effect on population.");
        return lines;
    }

    /**
     * A ratio as a whole-number percentage, or as a fraction for something smaller than one part in
     * a hundred so that a household receiving one unit of two hundred does not print as "0%".
     *
     * <p>Formatting only. The model holds no percentage, and nothing is persisted.
     */
    private static String percent(double ratio) {
        long hundredths = Math.round(ratio * 100.0d);
        if (hundredths < 1L && ratio > 0.0d) {
            return String.format("%.4f%%", ratio * 100.0d);
        }
        return hundredths + "%";
    }

    /**
     * The facts concerning one settlement.
     *
     * <p>A linear scan, deliberately: history has no per-settlement index yet, and this is an
     * operator command rather than a hot path. The exhaustive switch is the point — the fact type
     * is sealed, so a second kind of fact will not compile until someone decides, here and in one
     * visible place, whether it can even be about a settlement.
     */
    /**
     * One settlement's food stress, for {@code /citystates resource info}.
     *
     * <p>The whole section is one call into the core's {@link SettlementFoodStress}, so what an
     * operator reads is the view's own numbers and not a second opinion about them. The section is
     * printed even when nothing is short, because "no household here is short" is the answer to
     * "is this settlement in trouble" and an operator should not have to infer an all-clear from an
     * absence.
     *
     * <p>The wording is the accountability, and it is chosen as carefully as the numbers. "Short"
     * means the household's own record; "living people in short households" is deliberately not
     * "people who went without", because the allocation never decided which member of a household
     * ate and which did not. The episode depth names the households it covers, and where a legacy
     * episode's depth was never recorded the line says so rather than printing a total that quietly
     * excludes it. There is no famine word anywhere in this section, because nothing here has the
     * authority to declare one.
     */
    private static List<String> foodStressLines(WorldSimulation simulation, SettlementId id) {
        SettlementFoodStress stress = simulation.foodStressOf(id);
        // The demographic coverage is printed beside the food numbers on purpose: it is what stops
        // "living people in short households" being read as a count of the settlement's people.
        // The food rule reaches only the living householded identities, and saying so is the
        // difference between an incomplete model and a misleading one.
        List<String> representation = demographicRepresentationLines(
                simulation.demographicCoverageOf(id));
        if (!stress.anyShortage()) {
            List<String> lines = new ArrayList<>();
            lines.add("  food stress: 0 of " + stress.households()
                    + " household(s) short - no household here is in a shortage episode right now"
                    + ", and that is an observation, not a judgement");
            lines.addAll(representation);
            return List.copyOf(lines);
        }
        List<String> lines = new ArrayList<>();
        lines.add("  food stress: " + stress.shortHouseholds() + " of " + stress.households()
                + " household(s) short; " + stress.affectedPeople()
                + " living people in short households (not necessarily without food themselves -"
                + " the model has never decided which member of a household eats)");
        lines.add("  today: " + stress.currentAllocated() + " / " + stress.currentDemand()
                + " supplied, short " + stress.currentShortfall());
        lines.add("  longest shortage: " + stress.longestShortageStreak() + " day(s)");
        lines.add("    drill-down: household " + joinIds(stress.shortHouseholdIds()));
        Optional<SettlementFoodStress.EpisodeTotals> known = stress.knownEpisode();
        if (known.isPresent() && stress.unknownEpisodeHouseholds() == 0L) {
            SettlementFoodStress.EpisodeTotals totals = known.orElseThrow();
            lines.add("  episode depth (all " + totals.households()
                    + " short household(s) known): " + totals.allocated() + " / "
                    + totals.demand() + " supplied, short " + totals.shortfall()
                    + " (" + percent(totals.fulfillmentRatio()) + ")");
        } else if (known.isPresent()) {
            SettlementFoodStress.EpisodeTotals totals = known.orElseThrow();
            lines.add("  episode depth: known for " + totals.households() + " / "
                    + stress.shortHouseholds() + " short household(s); "
                    + stress.unknownEpisodeHouseholds() + " legacy episode(s) have unknown earlier"
                    + " severity, so the known total " + totals.allocated() + " / "
                    + totals.demand() + " covers known episodes only and is not the settlement's"
                    + " whole depth");
        } else {
            lines.add("  episode depth: unknown for all " + stress.shortHouseholds()
                    + " short household(s) - this save file predates episode totals, and no total"
                    + " is invented for them");
        }
        lines.addAll(representation);
        lines.add("  these are measurements, not a famine: nothing in the model reads them, and a"
                + " settlement in this state loses no one and records no fact.");
        return lines;
    }

    /**
     * The two lines that place a settlement's food numbers beside its demographic coverage.
     *
     * <p>The wording distinguishes three things an operator could otherwise conflate: the aggregate
     * population, the persistent identities that represent it, and the living householded identities
     * the V0 food rule actually counts. The second line names the two kinds of people that create no
     * FOOD demand yet rather than leaving an incomplete model to read as a complete one. It
     * returns no lines only for a missing settlement, which this path cannot be called with.
     */
    private static List<String> demographicRepresentationLines(
            Optional<DemographicCoverage> coverage) {
        if (coverage.isEmpty()) {
            return List.of();
        }
        DemographicCoverage counts = coverage.orElseThrow();
        String unhouseholded = counts.unhouseholdedLiving() == 1L
                ? counts.unhouseholdedLiving() + " unhouseholded living identity"
                : counts.unhouseholdedLiving() + " unhouseholded living identities";
        return List.of(
                "  demographic representation: " + counts.householdedLiving()
                        + " householded living identities / aggregate population "
                        + counts.aggregatePopulation() + " (representation gap "
                        + signed(counts.representationGap())
                        + "; the count is a projection of the living identities, so a nonzero gap is a"
                        + " stale count)",
                "    the food numbers above reach only those " + counts.householdedLiving()
                        + " living householded identities. Beyond them, the " + unhouseholded
                        + " and any aggregate population the living identities do not represent are"
                        + " outside the FOOD model, so this is not whole-settlement coverage");
    }

    /**
     * The demographic coverage block for {@code /citystates info}: aggregate population beside the
     * persistent identities it projects, and the signed gap between the two.
     *
     * <p>The identities are the population ({@code docs/adr/0035-demographic-authority.md}), so the
     * block is a diagnostic of staleness rather than a comparison of two rival counts: the gap is zero
     * in a world whose own operations ran, and it is nonzero only in a file written by an older build
     * that has not been loaded yet — the load recomputes it away. The block still refuses both readings
     * the numbers do not support: the difference is never called a defect,
     * and neither side is called a measured census. A missing settlement answers no lines, matching
     * {@code demographicCoverageOf}'s empty answer for one.
     */
    private static List<String> demographicCoverageLines(Optional<DemographicCoverage> coverage) {
        if (coverage.isEmpty()) {
            return List.of();
        }
        DemographicCoverage counts = coverage.orElseThrow();
        return List.of(
                "  demographic coverage:",
                "    aggregate population: " + counts.aggregatePopulation(),
                "    living identities: " + counts.livingPersonRecords(),
                "    householded living: " + counts.householdedLiving(),
                "    unhouseholded living: " + counts.unhouseholdedLiving(),
                "    dead identities retained: " + counts.deadPersonRecords(),
                "    representation gap: " + signed(counts.representationGap())
                        + " (aggregate population minus living identities; positive means the count"
                        + " claims people no living identity represents, negative means more living"
                        + " identities than it claims, and it is never clamped)",
                "    household FOOD-demand coverage: " + counts.householdFoodConsumers()
                        + " represented consumers (the living householded identities the food rule"
                        + " counts; unhouseholded identities and unrepresented aggregate population"
                        + " demand nothing yet)",
                "    the count is a projection of the living identities: every operation that creates"
                        + " or kills a person keeps the two equal, and the load recomputes it, so a"
                        + " nonzero gap can only be a stale count in a file that has not been loaded"
                        + " yet; no rule decides anything from either number, and neither is a"
                        + " measured census.");
    }

    /** A signed count as {@code +3}, {@code 0} or {@code -3}, because the gap's sign is the answer. */
    private static String signed(long value) {
        return value > 0L ? "+" + value : Long.toString(value);
    }

    /** Drill-down ids as "1, 4, 7", so a long list still reads as one line. */
    private static String joinIds(List<HouseholdId> ids) {
        StringBuilder joined = new StringBuilder();
        for (HouseholdId id : ids) {
            if (joined.length() > 0) {
                joined.append(", ");
            }
            joined.append(id.value());
        }
        return joined.toString();
    }

    private static List<HistoricalFact> factsAbout(WorldSimulation simulation, SettlementId id) {
        return simulation.history().all().stream()
                .filter(fact -> isAbout(fact, id))
                .toList();
    }

    private static boolean isAbout(HistoricalFact fact, SettlementId id) {
        return switch (fact) {
            case SettlementFounded founded -> founded.settlement().id().equals(id);
            case PersonDied died -> died.person().settlementId().equals(id);
            case PersonBorn born -> born.newborn().settlementId().equals(id);
        };
    }

    private static String describe(HistoricalFact fact) {
        return switch (fact) {
            case SettlementFounded founded -> "founded at tick " + founded.at().tick()
                    + " with population " + founded.settlement().population();
            case PersonDied died -> "person " + died.person().id().value() + " died at tick "
                    + died.at().tick();
            case PersonBorn born -> "person " + born.newborn().id().value() + " born at tick "
                    + born.at().tick();
        };
    }

    // ------------------------------------------------------------------------------------------
    // Plumbing
    // ------------------------------------------------------------------------------------------

    private static WorldSimulation simulation(CommandSourceStack source) {
        ServerSimulation active = ServerSimulation.of(source.getServer());
        return active == null ? null : active.simulation();
    }

    /**
     * Marks the current world as the generation the next durability flush must commit.
     *
     * <p>Called after every command that changes canonical state, so an operator's change is never
     * waiting on the periodic interval to be worth persisting. It returns immediately: the file is
     * written at the next flush, which is the cadence this project has always had, and the expensive
     * half of it now happens on the persistence worker rather than on this thread.
     */
    private static void activeSave(CommandSourceStack source) {
        ServerSimulation active = ServerSimulation.of(source.getServer());
        if (active != null) {
            active.requestSave();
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
