package com.citystates.neoforge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.neoforge.persistence.SimulationPersistenceService;
import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldDimension;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.building.BlockKind;
import com.citystates.simulation.building.BuildingBlueprint;
import com.citystates.simulation.building.BuildingId;
import com.citystates.simulation.building.BuildingType;
import com.citystates.simulation.building.CellObservation;
import com.citystates.simulation.building.Construction;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.building.ConstructionSubsystem;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.FoodSecurity;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.person.HumanTime;
import com.citystates.simulation.person.Occupation;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.person.PersonLocation;
import com.citystates.simulation.person.Persons;
import com.citystates.simulation.resource.ResourceKind;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.tree.LiteralCommandNode;
import java.util.List;
import java.util.Optional;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.server.permissions.PermissionLevel;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

/**
 * The two parts of the command surface that can break silently, tested with no server running.
 *
 * <p>Everything a command prints is formatting, so it is exercised here as plain strings: the
 * permission boundary (is this tree actually gated?) and the inspection output (does it show the
 * right numbers, and does it show the right history?). The Brigadier plumbing itself is left to the
 * dev server, because the interesting failure modes here are "reports the wrong thing", not "throws".
 */
class SimulationCommandsTest {

    private static final WorldView NO_WORLD = new WorldView() {
        @Override
        public long worldGameTime() {
            return 0L;
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            return false;
        }
    };

    // ------------------------------------------------------------------------------------------
    // The permission boundary
    // ------------------------------------------------------------------------------------------

    /**
     * A non-operator must not be able to see or run the tree at all. Brigadier applies the
     * requirement before parsing arguments, so this is the whole of the access control: a command
     * whose {@code requires} predicate is wrong is still a command anyone can run.
     */
    @Test
    void theCommandTreeIsClosedToNonOperators() {
        LiteralCommandNode<CommandSourceStack> root = SimulationCommands.root().build();

        assertFalse(root.canUse(sourceWith(LevelBasedPermissionSet.forLevel(PermissionLevel.ALL))),
                "a player with no permissions must not be able to use the commands");
        assertFalse(root.canUse(sourceWith(LevelBasedPermissionSet.forLevel(PermissionLevel.MODERATORS))),
                "a moderator is below the gamemaster boundary");
        assertTrue(root.canUse(sourceWith(LevelBasedPermissionSet.forLevel(PermissionLevel.GAMEMASTERS))),
                "a gamemaster is the documented boundary and must be allowed");
        assertTrue(root.canUse(sourceWith(LevelBasedPermissionSet.forLevel(PermissionLevel.OWNERS))),
                "an owner is above the boundary and must be allowed");
    }

    /** The subcommands an operator is meant to get, and nothing beyond them. */
    @Test
    void theTreeContainsExactlyTheIntendedSubcommands() {
        LiteralCommandNode<CommandSourceStack> root = SimulationCommands.root().build();

        assertNotNull(root.getChild("status"));
        assertNotNull(root.getChild("list"));
        assertNotNull(root.getChild("info"));
        assertNotNull(root.getChild("found"));
        assertNotNull(root.getChild("labor"));
        var person = root.getChild("person");
        assertNotNull(person);
        assertNotNull(person.getChild("create"));
        assertNotNull(person.getChild("cohort"));
        assertNotNull(person.getChild("info"));
        assertNotNull(person.getChild("materialize"));
        assertNotNull(person.getChild("dematerialize"));
        assertNotNull(person.getChild("parent"));
        assertNotNull(person.getChild("spouse"));
        assertNotNull(person.getChild("birth"));
        assertNotNull(person.getChild("die"));
        assertNotNull(person.getChild("place"));
        assertNotNull(person.getChild("occupation"));
        var building = root.getChild("building");
        assertNotNull(building);
        assertNotNull(building.getChild("create"));
        assertNotNull(building.getChild("info"));
        assertNotNull(building.getChild("project"));
        var household = root.getChild("household");
        assertNotNull(household);
        assertNotNull(household.getChild("create"));
        assertNotNull(household.getChild("member"));
        assertNotNull(household.getChild("home"));
        assertNotNull(household.getChild("info"));
        var resource = root.getChild("resource");
        assertNotNull(resource);
        assertNotNull(resource.getChild("info"));
        assertNotNull(resource.getChild("credit"));
        assertNotNull(resource.getChild("debit"));
        assertEquals(9, root.getChildren().size());
        assertEquals(11, person.getChildren().size());
        // Deliberately small: a building may be declared, inspected and asked to be built, and
        // there is no way to edit blocks or set projection progress from a command.
        assertEquals(3, building.getChildren().size());
        // And a household may be created, added to, given somewhere to live and inspected. Nothing
        // removes a member, because no operation does.
        assertEquals(4, household.getChildren().size());
        // A ledger may be read, credited and debited, and that is all: no set, no item conversion.
        assertEquals(3, resource.getChildren().size());
    }

    /**
     * The building command line an operator types has to parse.
     *
     * <p>Same reasoning as {@code found}: the obvious "simplification" back to a shorter argument
     * list, or a change to the names and order, has to fail here rather than in someone's hands.
     */
    @Test
    void theBuildingCommandsParse() {
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        dispatcher.register(SimulationCommands.root());
        CommandSourceStack source = sourceWith(LevelBasedPermissionSet.forLevel(PermissionLevel.GAMEMASTERS));

        for (String command : List.of(
                "citystates building create hall 1 64 70 64",
                "citystates building create hall 1 8 70 8 minecraft:the_nether",
                "citystates building info 1",
                "citystates building project 1")) {
            ParseResults<CommandSourceStack> parsed = dispatcher.parse(command, source);
            assertTrue(parsed.getExceptions().isEmpty(), command + ": " + parsed.getExceptions());
        }

        ParseResults<CommandSourceStack> detailed = dispatcher.parse(
                "citystates building create hall 2 8 70 8 minecraft:the_nether", source);
        CommandContext<CommandSourceStack> context =
                detailed.getContext().build("citystates building create");
        assertEquals("hall", StringArgumentType.getString(context, "type"));
        assertEquals(2L, LongArgumentType.getLong(context, "settlement"));
        assertEquals(8, IntegerArgumentType.getInteger(context, "x"));
        assertEquals(70, IntegerArgumentType.getInteger(context, "y"));
        assertEquals(8, IntegerArgumentType.getInteger(context, "z"));
        assertEquals("minecraft:the_nether", StringArgumentType.getString(context, "dimension"));
    }

    /**
     * The household command line an operator types has to parse.
     *
     * <p>Same reasoning as the building commands: the argument names and order are the surface, so a
     * change to them fails here rather than in someone's hands. The tree is deliberately small — a
     * household can be created, added to, given somewhere to live, moved out of and inspected, and
     * no command removes a member, because no operation does.
     */
    @Test
    void theHouseholdCommandsParse() {
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        dispatcher.register(SimulationCommands.root());
        CommandSourceStack source = sourceWith(LevelBasedPermissionSet.forLevel(PermissionLevel.GAMEMASTERS));

        for (String command : List.of(
                "citystates household create 1",
                "citystates household member add 1 2",
                "citystates household home assign 1 3",
                "citystates household home clear 1",
                "citystates household info 1")) {
            ParseResults<CommandSourceStack> parsed = dispatcher.parse(command, source);
            assertTrue(parsed.getExceptions().isEmpty(), command + ": " + parsed.getExceptions());
        }

        CommandContext<CommandSourceStack> context =
                dispatcher.parse("citystates household member add 4 5", source)
                        .getContext().build("citystates household member add");
        assertEquals(4L, LongArgumentType.getLong(context, "household"));
        assertEquals(5L, LongArgumentType.getLong(context, "person"));
    }

    /**
     * The exact line an operator types has to parse.
     *
     * <p>Found by typing it on a dev server: Brigadier's {@code word()} argument type stops at a
     * colon, so {@code minecraft:the_nether} was rejected as trailing data — the dimension argument
     * was unusable for every real dimension unless quoted. The argument is greedy for that reason.
     * This test parses the literal command string, so the obvious "simplification" back to
     * {@code word()} cannot come back unnoticed, and so a change to the argument names or order
     * fails here rather than in someone's hands.
     */
    @Test
    void theCommandLineAnOperatorTypesActuallyParses() {
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        dispatcher.register(SimulationCommands.root());

        ParseResults<CommandSourceStack> parsed = dispatcher.parse(
                "citystates found Ravenna -40 200 minecraft:the_nether",
                sourceWith(LevelBasedPermissionSet.forLevel(PermissionLevel.GAMEMASTERS)));

        assertTrue(parsed.getExceptions().isEmpty(),
                () -> "parse failed: " + parsed.getExceptions());
        CommandContext<CommandSourceStack> context = parsed.getContext().build("citystates found");
        assertEquals("Ravenna", StringArgumentType.getString(context, "name"));
        assertEquals(-40, IntegerArgumentType.getInteger(context, "x"));
        assertEquals(200, IntegerArgumentType.getInteger(context, "z"));
        assertEquals("minecraft:the_nether", StringArgumentType.getString(context, "dimension"));
    }

    /** The dimension is optional, and omitting it means the overworld rather than a parse error. */
    @Test
    void thePersonLifecycleCommandsParse() {
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        dispatcher.register(SimulationCommands.root());
        CommandSourceStack source = sourceWith(LevelBasedPermissionSet.forLevel(PermissionLevel.GAMEMASTERS));

        for (String command : List.of(
                "citystates person create Lucia 1 female",
                "citystates person create Lucia 1 intersex",
                "citystates person create Lucia 1 unknown",
                "citystates person cohort Citizen 1 50 unknown",
                "citystates person info 1",
                "citystates person parent 3 1",
                "citystates person spouse 1 2",
                "citystates person birth Giulia female 1 2 1",
                "citystates person birth Giulia unknown 1 2 1",
                "citystates person die 1",
                "citystates person materialize 1 8 64 8",
                "citystates person dematerialize 1")) {
            ParseResults<CommandSourceStack> parsed = dispatcher.parse(command, source);
            assertTrue(parsed.getExceptions().isEmpty(), command + ": " + parsed.getExceptions());
        }

        CommandContext<CommandSourceStack> context = dispatcher
                .parse("citystates person birth Giulia male 1 2 3", source)
                .getContext().build("citystates person birth");
        assertEquals("Giulia", StringArgumentType.getString(context, "name"));
        assertEquals("male", StringArgumentType.getString(context, "sex"));
        assertEquals(1L, LongArgumentType.getLong(context, "firstParent"));
        assertEquals(2L, LongArgumentType.getLong(context, "secondParent"));
        assertEquals(3L, LongArgumentType.getLong(context, "household"));
    }

    /**
     * The biological classification is a required argument on every person-creating command, and
     * omitting it is a parse error rather than a silent default.
     *
     * <p>The alternative - an omitted argument meaning unknown - reads as though the model had
     * decided, and a decision this model must not make on a caller behalf is exactly what the field
     * exists to prevent. An operator who does not know says `unknown`, which is a word the parser
     * accepts and the model records as an absent fact.
     */
    @Test
    void aCreationCommandWithoutABiologicalClassificationDoesNotParse() {
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        dispatcher.register(SimulationCommands.root());
        CommandSourceStack source = sourceWith(LevelBasedPermissionSet.forLevel(PermissionLevel.GAMEMASTERS));

        for (String command : List.of(
                "citystates person create Lucia 1",
                "citystates person cohort Citizen 1 50",
                "citystates person birth Giulia 1 2 3")) {
            // Executing an unparseable command is what raises the syntax error, and a command that
            // does not parse never runs, so this creates nothing.
            assertThrows(CommandSyntaxException.class, () -> dispatcher.execute(command, source),
                    command + " must not parse without a stated biological classification");
        }
    }

    @Test
    void theDimensionArgumentIsOptional() {
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        dispatcher.register(SimulationCommands.root());

        ParseResults<CommandSourceStack> parsed = dispatcher.parse("citystates found Aquileia 64 -32",
                sourceWith(LevelBasedPermissionSet.forLevel(PermissionLevel.GAMEMASTERS)));

        assertTrue(parsed.getExceptions().isEmpty(), () -> "parse failed: " + parsed.getExceptions());
        assertEquals(64,
                IntegerArgumentType.getInteger(parsed.getContext().build("citystates found"), "x"));
    }

    // ------------------------------------------------------------------------------------------
    // What the commands report
    // ------------------------------------------------------------------------------------------

    @Test
    void statusReportsTheClockTheSchemaTheSubsystemsAndWhetherTheWorldWillBeSaved() {
        WorldSimulation simulation = grownWorld();

        List<String> normal = status(simulation, false);
        String normalText = String.join("\n", normal);

        assertTrue(normalText.contains("tick 120000 (day 5)"), normalText);
        assertTrue(normalText.contains("schema: v" + SimulationData.CURRENT_VERSION), normalText);
        assertTrue(normalText.contains("subsystems: building-construction"), normalText);
        assertTrue(normalText.contains("settlements: 2"), normalText);
        assertTrue(normalText.contains("people: 5"), normalText);
        assertTrue(normalText.contains("buildings: 0"), normalText);
        assertTrue(normalText.contains("historical facts: 2"), normalText);
        assertTrue(normalText.contains("persistence: normal"), normalText);

        // The one line an administrator most needs: this session will not write anything.
        String readOnlyText = String.join("\n", status(simulation, true));
        assertTrue(readOnlyText.contains("READ-ONLY"), readOnlyText);
    }

    /**
     * The persistence lines exist so an operator can see whether a save is keeping up: prepared behind
     * requested means the worker is behind, and committed behind requested means the file is knowingly
     * older than the world. A read-only session has no service at all and must print neither.
     */
    @Test
    void statusReportsThePersistenceGenerationsAndWrites() {
        WorldSimulation simulation = grownWorld();

        String text = String.join("\n", SimulationCommands.statusLines(simulation,
                SimulationData.CURRENT_VERSION, false,
                new SimulationPersistenceService.State(9L, 8L, 8L, 7L, true, 3L, 1L, 0L, 0L, "")));

        assertTrue(text.contains("persistence generations: 9 requested, 8 preparing, 8 prepared, "
                + "7 committed"), text);
        assertTrue(text.contains("persistence writes: 3 promoted, 1 prepared on the flushing thread, "
                + "0 failed"), text);

        String failure = String.join("\n", SimulationCommands.statusLines(simulation,
                SimulationData.CURRENT_VERSION, false,
                new SimulationPersistenceService.State(9L, 0L, 8L, 7L, true, 3L, 1L, 2L, 0L,
                        "could not prepare simulation generation 9: disk full")));
        assertTrue(failure.contains("2 failed"), failure);
        assertTrue(failure.contains("last: could not prepare simulation generation 9"), failure);
    }

    /**
     * A load that corrected a population count says so, because the correction leaves no other trace:
     * the gap it closed reads zero afterwards, so without this line an operator could not tell that a
     * save arrived with a count that was not the number of people in it.
     */
    @Test
    void statusReportsThePopulationCorrectionsALoadMade() {
        SettlementId id = SettlementId.of(1L);
        WorldSimulation mismatched = new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, NO_WORLD,
                        Settlements.restore(List.of(new Settlement(id, "Aquileia", SimulationTime.ZERO,
                                WorldPosition.overworld(64, -32), 198L, Settlement.INITIAL_CAPACITY))),
                        WorldHistory.empty(), new SimulationRandom(7L), Persons.empty(),
                        Buildings.empty(), Households.empty()),
                List.of());

        String text = statusOf(mismatched);

        assertTrue(text.contains("population corrections at load: 1 settlement(s)"), text);
        assertTrue(text.contains("settlement 1 (\"Aquileia\"): 198 stored -> 0 living identities"), text);
        assertFalse(statusOf(grownWorld()).contains("population corrections"),
                "a load that found nothing to correct says nothing");
    }

    /**
     * The seed is on the status line so an operator reproducing a surprising world can read it off
     * and rebuild it. Read-only: there is deliberately no command that changes it, and the tree
     * still contains exactly the four subcommands it did before.
     */
    @Test
    void statusReportsTheRandomSeedAndThereIsNoCommandToChangeIt() {
        WorldSimulation simulation = grownWorld();

        String text = String.join("\n", status(simulation, false));

        assertTrue(text.contains("random seed: " + simulation.randomSeed()), text);
        assertEquals(SimulationData.DEFAULT_SEED, simulation.randomSeed(),
                "the fixture uses the default seed, so the assertion above is a real check");
    }

    /** The drift subsystem carries a stable id, which the registration and status line depend on. */
    @Test
    void theDriftSubsystemHasAStableId() {
        assertEquals("subsistence-drift",
                new com.citystates.simulation.settlement.SubsistenceDriftSubsystem().id(),
                "the drift subsystem must be a first-class subsystem with a stable id");
    }

    /**
     * The production subsystem set, in dispatch order, read from the registration itself.
     *
     * <p><b>This test exists because of a measurement that lied.</b> Registering fertility in A4.6
     * silently falsified three harnesses and a composition test, each of which had written down what
     * it believed the production set was, and the one assertion guarding them compared that list with
     * itself — so every measurement went on describing a world the server does not run and nothing
     * failed. The copies were corrected there; this is the check that would have caught the next one,
     * because it reads {@code ServerSimulation.productionSubsystems()} rather than repeating it.
     *
     * <p>It still cannot compare the core harnesses against the server — they live in another module
     * and a shared registry was considered and rejected as generalized infrastructure for one list.
     * What it does is pin the side that is reachable, so a future subsystem cannot be added to a
     * server without someone meeting this assertion.
     */
    @Test
    void theServerRegistersTheProductionSubsystemSetInOrder() {
        List<com.citystates.simulation.Subsystem> registered =
                ServerSimulation.productionSubsystems();

        assertEquals(List.of("subsistence-drift", "building-construction", "work-routine",
                "food-production", "household-consumption", "pairing", "fertility", "mortality"),
                registered.stream().map(com.citystates.simulation.Subsystem::id).toList(),
                "the set a server runs, in dispatch order");

        int previous = Integer.MIN_VALUE;
        for (com.citystates.simulation.Subsystem subsystem : registered) {
            assertTrue(subsystem.order() >= previous,
                    subsystem.id() + " has order " + subsystem.order()
                            + ", which is below the one before it; WorldSimulation refuses to start"
                            + " on a decreasing list, so this would be a server that cannot boot");
            previous = subsystem.order();
        }
    }

    /**
     * Mortality runs after fertility, and the reason is a refusal rather than a chronology.
     *
     * <p>Both rules are due on the same thirty-day boundary, both evaluate against the same
     * pre-commit state, and the seam drains proposals only after every subsystem has run, so the
     * order decides one thing and decides it by refusal: {@code birthPerson} refuses a dead parent.
     * Mortality first would silently lose a birth to a tie-break; mortality second lets the child be
     * born to a parent who dies in the same window, which is a true statement about a coarse
     * interval. This is a V1 deterministic tie-break, not a claim about exact chronology.
     */
    @Test
    void mortalityIsRegisteredAfterFertilityBecauseTheTieBreakIsARefusal() {
        List<com.citystates.simulation.Subsystem> registered =
                ServerSimulation.productionSubsystems();

        int fertility = -1;
        int mortality = -1;
        for (int index = 0; index < registered.size(); index++) {
            String id = registered.get(index).id();
            if ("fertility".equals(id)) {
                fertility = index;
            } else if ("mortality".equals(id)) {
                mortality = index;
            }
        }
        assertTrue(fertility >= 0 && mortality > fertility,
                "fertility is at " + fertility + " and mortality at " + mortality
                        + "; a birth in the same window must be judged before the parent's death");
        assertEquals(com.citystates.simulation.demography.FertilitySubsystem.ORDER + 1,
                com.citystates.simulation.demography.MortalitySubsystem.ORDER,
                "mortality's order is stated as the one after fertility rather than as a literal, so"
                        + " moving fertility moves mortality with it");
    }

    /** The two demographic rules share one cadence, and it is a derived relationship. */
    @Test
    void bothDemographicRulesRunEveryThirtyLogicalDays() {
        long expected = 30L * com.citystates.simulation.SimulationTime.TICKS_PER_DAY;

        assertEquals(expected, new com.citystates.simulation.demography.FertilitySubsystem()
                .intervalTicks(), "fertility's window");
        assertEquals(expected, new com.citystates.simulation.demography.MortalitySubsystem()
                .intervalTicks(), "mortality's window, deliberately the same boundary");
        assertEquals(720_000L, expected,
                "the literal both derive to, so a reader can check the arithmetic without running it");
    }

    @Test
    void listReportsEverySettlementWithItsIdentityStateAndPlace() {
        List<String> lines = SimulationCommands.listLines(grownWorld());

        assertEquals(3, lines.size(), String.join("\n", lines));
        assertTrue(lines.get(0).contains("2 settlement(s)"), lines.get(0));
        assertTrue(lines.get(1).contains("[1] Aquileia"), lines.get(1));
        // Five identities in Aquileia, and the count is their projection.
        assertTrue(lines.get(1).contains("population 5 of " + Settlement.INITIAL_CAPACITY), lines.get(1));
        assertTrue(lines.get(1).contains("minecraft:overworld (64, -32)"), lines.get(1));
        assertTrue(lines.get(2).contains("[2] Ravenna"), lines.get(2));
        assertTrue(lines.get(2).contains("minecraft:the_nether (-40, 200)"), lines.get(2));
    }

    @Test
    void listSaysSoWhenThereIsNothingToList() {
        WorldSimulation empty = new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, NO_WORLD,
                        com.citystates.simulation.settlement.Settlements.empty(), WorldHistory.empty()),
                List.of());

        assertEquals(List.of("No settlements have been founded yet."), SimulationCommands.listLines(empty));
    }

    /**
     * The reason {@code info} exists: one settlement's identity, state, place, and its own history.
     *
     * <p>Two things are easy to get wrong and are asserted separately below: showing the current
     * population instead of the one it was founded with, and showing another settlement's facts.
     * The population line shows the capacity beside it, because an operator looking at a number
     * that does not move needs to be able to see that the target moved too — or did not.
     */
    @Test
    void inspectReportsOneSettlementIncludingItsOwnHistory() {
        String text = String.join("\n", SimulationCommands.inspectLines(grownWorld(), SettlementId.of(1L)));

        assertTrue(text.contains("Settlement 1"), text);
        assertTrue(text.contains("name: Aquileia"), text);
        assertTrue(text.contains("location: minecraft:overworld (64, -32)"), text);
        assertTrue(text.contains("founded at: tick 0 (day 0)"), text);
        assertTrue(text.contains("population: 5 of " + Settlement.INITIAL_CAPACITY + " supported"), text);
        assertTrue(text.contains("history: 1 fact(s)"), text);
        // The founding population, not the current one: the same number twice would hide the
        // difference between what a settlement is and what it was. Founding is not a demographic
        // act, so the fact records a settlement with nobody in it.
        assertTrue(text.contains("tick 0 - founded at tick 0 with population 0"), text);
    }

    /** A settlement's history is its own, not the world's. */
    @Test
    void inspectShowsOnlyTheFactsAboutTheSettlementBeingInspected() {
        WorldSimulation simulation = grownWorld();

        String first = String.join("\n", SimulationCommands.inspectLines(simulation, SettlementId.of(1L)));
        String second = String.join("\n", SimulationCommands.inspectLines(simulation, SettlementId.of(2L)));

        assertTrue(first.contains("Aquileia"), first);
        assertFalse(first.contains("Ravenna"), "settlement 1's inspection must not show settlement 2's name");
        assertTrue(second.contains("Ravenna"), second);
        assertFalse(second.contains("Aquileia"), "settlement 2's inspection must not show settlement 1's name");
        assertTrue(second.contains("minecraft:the_nether"), second);
    }

    /** An unknown id is a failure, not an empty success. */
    @Test
    void inspectReturnsNothingForAnUnknownId() {
        assertNull(SimulationCommands.inspectLines(grownWorld(), SettlementId.of(404L)));
    }

    /**
     * The demographic coverage block shows the aggregate population beside the identities that
     * represent it and the gap between the two, so an operator cannot read the older count as though
     * the shown people were all of it. Under the single authority the two agree, and the block says so.
     */
    @Test
    void inspectShowsTheDemographicCoverageWithTheCountMatchingTheIdentities() {
        WorldSimulation simulation = grownWorld();
        SettlementId id = SettlementId.of(1L);
        Person member = simulation.createPerson("Aulus", id, Optional.empty());
        Household household = simulation.createHousehold(id);
        simulation.addHouseholdMember(household.id(), member.id());
        simulation.createPerson("Berta", id, Optional.empty());
        PersonId dead = simulation.createPerson("Corvus", id, Optional.empty()).id();
        simulation.recordLogicalDeath(dead);

        String text = String.join("\n", SimulationCommands.inspectLines(simulation, id));

        // The fixture's five identities plus the three created here, less the one death: the count
        // follows the identities exactly, and the gap reads zero.
        long living = 5L + 3L - 1L;
        assertTrue(text.contains("demographic coverage:"), text);
        assertTrue(text.contains("aggregate population: " + living), text);
        assertTrue(text.contains("living identities: 7"), text);
        assertTrue(text.contains("householded living: 1"), text);
        assertTrue(text.contains("unhouseholded living: 6"), text);
        assertTrue(text.contains("dead identities retained: 1"), text);
        assertTrue(text.contains("representation gap: 0"), text);
        assertTrue(text.contains("household FOOD-demand coverage: 1 represented consumers"), text);
        assertTrue(text.contains("nonzero gap can only be a stale count"), text);
        assertTrue(text.contains("the load recomputes it"), text);
    }

    /**
     * The coverage block reports the count and the identities as the same number after every
     * demographic operation, because a running world can no longer disagree with itself: the legacy
     * daily step is retired and a decrement with nobody behind it is refused. Time passing moves
     * neither, so the signed line is still printed and it reads zero.
     */
    @Test
    void inspectReportsTheCountMatchingTheIdentitiesAfterEveryOperation() {
        SettlementId id = SettlementId.of(1L);
        WorldSimulation simulation = new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, NO_WORLD,
                        Settlements.restore(List.of(new Settlement(id, "Small", SimulationTime.ZERO,
                                WorldPosition.overworld(8, 8), 0L, 2L))),
                        WorldHistory.empty(), new SimulationRandom(7L), Persons.empty(),
                        Buildings.empty(), Households.empty()),
                List.of());
        for (int index = 1; index <= 5; index++) {
            simulation.createPerson("P" + index, id, Optional.empty());
        }
        advanceDays(simulation, 3L);

        String text = String.join("\n", SimulationCommands.inspectLines(simulation, id));

        assertTrue(text.contains("aggregate population: 5"), text);
        assertTrue(text.contains("living identities: 5"), text);
        assertTrue(text.contains("representation gap: 0"), text);
        assertTrue(text.contains("household FOOD-demand coverage: 0 represented consumers"), text);
    }

    /**
     * The food-stress section names the demographic coverage its numbers can reach, so "living
     * people in short households" cannot be read as whole-settlement coverage.
     */
    @Test
    void theFoodStressSectionShowsTheDemographicCoverageItReaches() {
        WorldSimulation simulation = grownWorld();
        SettlementId id = SettlementId.of(1L);
        Household shortHousehold = simulation.createHousehold(id);
        simulation.addHouseholdMember(shortHousehold.id(), simulation.createPerson("A", id, Optional.empty()).id());
        simulation.addHouseholdMember(shortHousehold.id(), simulation.createPerson("B", id, Optional.empty()).id());
        simulation.createPerson("C", id, Optional.empty());
        simulation.households().recordDailyFoodResults(List.of(
                new Households.DailyFoodResult(shortHousehold.id(), 2L, 1L)));

        String summary = String.join("\n", SimulationCommands.resourceLines(simulation, id));

        // The fixture's five identities plus the three created here.
        long population = 5L + 3L;
        assertTrue(summary.contains("demographic representation: 2 householded living identities /"
                + " aggregate population " + population), summary);
        assertTrue(summary.contains("(representation gap 0"
                + "; the count is a projection of the living identities, so a nonzero gap is a stale"
                + " count)"), summary);
        assertTrue(summary.contains("the food numbers above reach only those 2 living householded"
                + " identities. Beyond them, the 6 unhouseholded living identities and any aggregate"
                + " population the living identities do not represent are outside the FOOD model,"
                + " so this is not whole-settlement coverage"), summary);
    }

    @Test
    void aPersonTheModelCannotNameIsReportedHonestlyRatherThanWithAPlaceholder() {
        WorldSimulation simulation = grownWorld();
        var named = simulation.createPerson("Lucia", SettlementId.of(1L), Optional.empty());
        var unnamed = simulation.createPerson(Optional.empty(), SettlementId.of(1L), Optional.empty());

        String namedInfo = String.join("\n", SimulationCommands.personInfoLines(simulation, named.id()));
        String unnamedInfo = String.join("\n", SimulationCommands.personInfoLines(simulation, unnamed.id()));

        assertTrue(namedInfo.contains("name: Lucia"), namedInfo);
        assertTrue(unnamedInfo.contains("name: unknown"), unnamedInfo);
        assertFalse(unnamedInfo.contains("Person #"),
                "the id-derived reference belongs in a sentence that already carries the id, not in"
                        + " the name field, where it would read as a name somebody has\n" + unnamedInfo);
        assertFalse(unnamedInfo.contains("Optional["),
                "a diagnostic must never print a Java container\n" + unnamedInfo);
        assertTrue(unnamedInfo.contains("Person " + unnamed.id().value()),
                "and the person is still unambiguously referable by the id that identifies them\n"
                        + unnamedInfo);
    }

    @Test
    void anIdDerivedReferenceIsOnlyEverDerivedAtRenderTime() {
        WorldSimulation simulation = grownWorld();
        var unnamed = simulation.createPerson(Optional.empty(), SettlementId.of(1L), Optional.empty());

        String reference = SimulationCommands.nameOrIdReference(unnamed);

        assertEquals("Person #" + unnamed.id().value() + " (name unknown)", reference);
        assertTrue(unnamed.name().isEmpty(),
                "asking how to refer to somebody does not give them a name; the string this returns"
                        + " is a sentence fragment and is stored nowhere");
    }

    @Test
    void personInfoShowsLogicalIdentitySettlementAndProjectionEpoch() {
        WorldSimulation simulation = grownWorld();
        var created = simulation.createPerson("Lucia", SettlementId.of(1L), Optional.empty());
        var materialized = simulation.materializePerson(created.id());

        String active = String.join("\n", SimulationCommands.personInfoLines(simulation, created.id()));
        assertTrue(active.contains("Person " + created.id().value()), active);
        assertTrue(active.contains("name: Lucia"), active);
        assertTrue(active.contains("settlement: 1"), active);
        assertTrue(active.contains("semantic location: at settlement"), active);
        assertTrue(active.contains("parents: none"), active);
        assertTrue(active.contains("children: none"), active);
        assertTrue(active.contains("spouse: none"), active);
        assertTrue(active.contains("household: none"), active);
        assertTrue(active.contains("birth: unknown"), active);
        assertTrue(active.contains("elapsed lifetime: unknown"), active);
        assertTrue(active.contains("life: alive"), active);
        assertTrue(active.contains("projection epoch: " + materialized.projectionEpoch()), active);
        assertTrue(active.contains("projection: active"), active);

        simulation.dematerializePerson(created.id());
        String abstractPerson = String.join("\n", SimulationCommands.personInfoLines(simulation, created.id()));
        assertTrue(abstractPerson.contains("life: alive"), abstractPerson);
        assertTrue(abstractPerson.contains("semantic location: at settlement"), abstractPerson);
        assertTrue(abstractPerson.contains("projection: none"), abstractPerson);

        simulation.materializePerson(created.id());
        simulation.recordPersonDeath(created.id(), materialized.projectionEpoch() + 1L);
        String deadPerson = String.join("\n", SimulationCommands.personInfoLines(simulation, created.id()));
        assertTrue(deadPerson.contains("life: dead"), deadPerson);
        assertTrue(deadPerson.contains("projection: none"), deadPerson);
        assertNull(SimulationCommands.personInfoLines(simulation, com.citystates.simulation.person.PersonId.of(404L)));
    }

    @Test
    void personInfoReportsParentsChildrenAndSymmetricSpouseIds() {
        WorldSimulation simulation = grownWorld();
        var parent = simulation.createPerson("Parent", SettlementId.of(1L), Optional.empty());
        var child = simulation.createPerson("Child", SettlementId.of(1L), Optional.empty());
        var spouse = simulation.createPerson("Spouse", SettlementId.of(1L), Optional.empty());
        simulation.assignParent(child.id(), parent.id());
        simulation.establishSpouse(spouse.id(), parent.id());

        String parentInfo = String.join("\n", SimulationCommands.personInfoLines(simulation, parent.id()));
        String childInfo = String.join("\n", SimulationCommands.personInfoLines(simulation, child.id()));
        String spouseInfo = String.join("\n", SimulationCommands.personInfoLines(simulation, spouse.id()));

        assertTrue(parentInfo.contains("children: " + child.id().value()), parentInfo);
        assertTrue(parentInfo.contains("spouse: " + spouse.id().value()), parentInfo);
        assertTrue(childInfo.contains("parents: " + parent.id().value()), childInfo);
        assertTrue(childInfo.contains("spouse: none"), childInfo);
        assertTrue(spouseInfo.contains("spouse: " + parent.id().value()), spouseInfo);
    }

    /**
     * A known birth is reported as the tick it happened at, and the elapsed lifetime beside it is
     * derived from the clock — never stored, never an age field.
     */
    @Test
    void personInfoReportsAKnownBirthAndElapsedLifetimeDerivedFromTheClock() {
        SettlementId aquileia = SettlementId.of(1L);
        Person born = new Person(PersonId.of(1L), "Lucia", aquileia, true, 0L, false, List.of(),
                Optional.empty(), Optional.of(SimulationTime.of(2_000L)));
        Person unknown = new Person(PersonId.of(2L), "Marco", aquileia, true, 0L, false);
        // The settlement is founded before the world is built rather than through foundSettlement,
        // because a load reconciles each settlement against the identities that name it: an identity
        // whose settlement is not there is a referential defect the load refuses.
        Settlements settlements = Settlements.empty();
        settlements.create("Aquileia", SimulationTime.of(0L), WorldPosition.overworld(64, -32));
        WorldSimulation simulation = new WorldSimulation(
                new SimulationContext(SimulationTime.of(5_000L), NO_WORLD, settlements,
                        WorldHistory.empty(), new SimulationRandom(SimulationData.DEFAULT_SEED),
                        Persons.restore(List.of(born, unknown)), Buildings.empty(), Households.empty()),
                List.of());

        String bornInfo = String.join("\n", SimulationCommands.personInfoLines(simulation, born.id()));
        String unknownInfo = String.join("\n", SimulationCommands.personInfoLines(simulation, unknown.id()));

        assertTrue(bornInfo.contains("birth: tick 2000"), bornInfo);
        assertTrue(bornInfo.contains("elapsed lifetime: 3000 tick(s)"), bornInfo);
        assertTrue(bornInfo.contains("(age 0 year(s), 0 day(s), stage CHILD)"), bornInfo);
        assertTrue(unknownInfo.contains("birth: unknown"), unknownInfo);
        assertTrue(unknownInfo.contains("elapsed lifetime: unknown"), unknownInfo);
        assertFalse(unknownInfo.contains("(age"),
                "an unknown birth has no age at all, not an age of zero: " + unknownInfo);
        assertFalse(unknownInfo.contains("stage"),
                "and an unknown birth has no stage either, never the stage of a child: " + unknownInfo);
    }

    /**
     * The operator sees the human reading of a lifetime, not just the ticks the model stores: one year
     * and two completed days after the birth, from the single conversion the whole model shares.
     */
    @Test
    void personInfoReportsTheHumanAgeFromTheOneSharedConversion() {
        SettlementId aquileia = SettlementId.of(1L);
        Person born = new Person(PersonId.of(1L), "Lucia", aquileia, true, 0L, false, List.of(),
                Optional.empty(), Optional.of(SimulationTime.ZERO));
        Settlements settlements = Settlements.empty();
        settlements.create("Aquileia", SimulationTime.of(0L), WorldPosition.overworld(64, -32));
        // A year is 365 of the clock's own days, and the clock's day is what every daily subsystem
        // already uses; this is the arithmetic the persons line has to agree with.
        long aYearAndTwoDays = 365L * SimulationTime.TICKS_PER_DAY + 2L * SimulationTime.TICKS_PER_DAY;
        long now = aYearAndTwoDays - 1L;
        WorldSimulation simulation = new WorldSimulation(
                new SimulationContext(SimulationTime.of(now), NO_WORLD, settlements,
                        WorldHistory.empty(), new SimulationRandom(SimulationData.DEFAULT_SEED),
                        Persons.restore(List.of(born)), Buildings.empty(), Households.empty()),
                List.of());

        String info = String.join("\n", SimulationCommands.personInfoLines(simulation, born.id()));

        assertTrue(info.contains("elapsed lifetime: " + now + " tick(s) (age 1 year(s), 366 day(s), stage CHILD)"),
                "one tick short of the third day boundary is still 366 completed days: " + info);
        assertEquals(Optional.of(new HumanTime.Age(366L, 1L)),
                simulation.ageOf(born.id()),
                "the command and the model agree, because there is one conversion");
    }

    /**
     * The two command outputs a birth changes: the person shows a known birth time, both parents and
     * the household they joined, and the newborn's settlement reports the birth in its history in
     * the same shape as every other fact.
     */
    @Test
    void aBirthShowsInThePersonsInfoAndInTheSettlementsHistory() {
        WorldSimulation simulation = grownWorld();
        Person first = simulation.createPerson("Lucia", SettlementId.of(1L), Optional.empty());
        Person second = simulation.createPerson("Marco", SettlementId.of(1L), Optional.empty());
        Household household = simulation.createHousehold(SettlementId.of(1L));
        simulation.addHouseholdMember(household.id(), first.id());

        Person born = simulation.birthPerson("Giulia", Optional.empty(),  first.id(), second.id(), household.id());

        String person = String.join("\n", SimulationCommands.personInfoLines(simulation, born.id()));
        assertTrue(person.contains("parents: " + first.id().value() + ", " + second.id().value()), person);
        assertTrue(person.contains("household: " + household.id().value()), person);
        assertTrue(person.contains("birth: tick 120000"), person);
        assertTrue(person.contains("elapsed lifetime: 0 tick(s)"), person);

        String settlement = String.join("\n",
                SimulationCommands.inspectLines(simulation, SettlementId.of(1L)));
        assertTrue(settlement.contains("history: 2 fact(s)"), settlement);
        assertTrue(settlement.contains("tick 120000 - person " + born.id().value()
                + " born at tick 120000"), settlement);

        // A birth is the newborn's settlement's fact, not the other settlement's.
        String other = String.join("\n",
                SimulationCommands.inspectLines(simulation, SettlementId.of(2L)));
        assertFalse(other.contains("born at tick"), other);
    }

    /**
     * A logical death changes the two command outputs the way a physical one does.
     *
     * <p>It reports itself dead with no projection, and the settlement's history gains one `person N
     * died at tick T` line — the same fact type and the same wording as an entity death, because the
     * model has one meaning for death and the command layer is not the place to invent a second.
     * Running the operation again must leave both outputs exactly as they were.
     */
    @Test
    void aLogicalDeathShowsInThePersonsInfoAndTheSettlementsHistory() {
        WorldSimulation simulation = grownWorld();
        Person lucia = simulation.createPerson("Lucia", SettlementId.of(1L), Optional.empty());
        simulation.restoreTick(121_000L);

        assertTrue(simulation.recordLogicalDeath(lucia.id()),
                "an abstract person with no entity must be able to die");
        assertFalse(simulation.recordLogicalDeath(lucia.id()),
                "a repeated request must append nothing");

        String person = String.join("\n", SimulationCommands.personInfoLines(simulation, lucia.id()));
        assertTrue(person.contains("life: dead"), person);
        assertTrue(person.contains("projection: none"), person);

        String settlement = String.join("\n",
                SimulationCommands.inspectLines(simulation, SettlementId.of(1L)));
        assertTrue(settlement.contains("tick 121000 - person " + lucia.id().value()
                + " died at tick 121000"), settlement);
        assertFalse(String.join("\n", SimulationCommands.inspectLines(simulation, SettlementId.of(2L)))
                .contains("died at tick"), "a death belongs to the settlement the person belonged to");
        assertEquals(1, simulation.history().all().stream()
                .filter(com.citystates.simulation.history.PersonDied.class::isInstance).count(),
                "one death fact, however many times the command is run");
    }

    /**
     * The building readout names the anchor, both kinds of progress, and the conflict that stopped
     * it.
     *
     * <p>The conflict line is the whole reason an operator can act on a stopped projection: without
     * the cell and what was found in it, "not finishing" is indistinguishable from "broken". The
     * construction line is what stops a building that has simply not finished being built from
     * looking like one that is stuck.
     */
    @Test
    void buildingInfoShowsProgressAndTheConflictThatStoppedIt() {
        WorldSimulation simulation = grownWorld();
        var building = simulation.createBuilding(BuildingType.HALL, SettlementId.of(1L),
                WorldPosition.overworld(100, 200), 70);

        String declared = String.join("\n", SimulationCommands.buildingInfoLines(simulation, building.id()));
        assertTrue(declared.contains("Building 1"), declared);
        assertTrue(declared.contains("type: hall"), declared);
        assertTrue(declared.contains("settlement: 1"), declared);
        assertTrue(declared.contains("base y 70"), declared);
        assertTrue(declared.contains("blueprint: 17 cell(s)"), declared);
        assertTrue(declared.contains("construction: 0 of 3 unit(s) (not started)"), declared);
        assertTrue(declared.contains("projection: not_started (0 of 17 cell(s) confirmed)"), declared);
        assertTrue(declared.contains("conflict: none"), declared);

        simulation.requestBuildingProjection(building.id());
        String requested = String.join("\n", SimulationCommands.buildingInfoLines(simulation, building.id()));
        assertTrue(requested.contains("projection: in_progress (0 of 17 cell(s) confirmed)"), requested);
        constructFully(simulation, building.id());

        // Drive one cell in by hand, then report a conflict, to check both lines at once.
        var cells = BuildingBlueprint.cells(BuildingType.HALL);
        simulation.applyBuildingWork(building.id(), List.of(
                CellObservation.of(0, cells.get(0).kind()),
                CellObservation.of(1, BlockKind.UNMANAGED)));
        String stopped = String.join("\n", SimulationCommands.buildingInfoLines(simulation, building.id()));
        assertTrue(stopped.contains("projection: conflicted (1 of 17 cell(s) confirmed)"), stopped);
        assertTrue(stopped.contains("conflict: cell (1,0,0) already held unmanaged"), stopped);

        assertNull(SimulationCommands.buildingInfoLines(simulation, BuildingId.of(404L)));
    }

    /** Requesting a projection states the bounds an operator would otherwise take on trust. */
    @Test
    void requestingAProjectionReportsTheBudgetAndTheNoForceLoadRule() {
        WorldSimulation simulation = grownWorld();
        var building = simulation.createBuilding(BuildingType.HALL, SettlementId.of(1L),
                WorldPosition.overworld(0, 0), 64);

        String unfinished = String.join("\n",
                SimulationCommands.projectionStatusLines(simulation.requestBuildingProjection(building.id())));

        assertTrue(unfinished.contains("construction 0 of 3 unit(s) (not started)"), unfinished);
        assertTrue(unfinished.contains("The construction is not complete, so nothing will be placed"),
                unfinished);
        assertTrue(unfinished.contains("bounded to 8 cell(s) per cycle"), unfinished);
        assertTrue(unfinished.contains("never force-loads a chunk"), unfinished);

        constructFully(simulation, building.id());
        String finished = String.join("\n",
                SimulationCommands.projectionStatusLines(simulation.requestBuildingProjection(building.id())));

        assertTrue(finished.contains("construction 3 of 3 unit(s) (complete)"), finished);
        assertTrue(finished.contains("The construction is complete, so the projection may place"),
                finished);
    }

    /**
     * Household inspection reports membership order, the names behind the ids, and the home.
     *
     * <p>A dead member is shown as dead rather than hidden: the household keeps the identity, and an
     * operator looking at the household should see what the model actually holds. The home is named
     * by building id and type, never by a coordinate — where the building stands is the building's
     * own record, which is the whole of the residence chain.
     */
    @Test
    void householdInfoShowsMembershipInOrderAndTheHome() {
        WorldSimulation simulation = grownWorld();
        var lucia = simulation.createPerson("Lucia", SettlementId.of(1L), Optional.empty());
        var marco = simulation.createPerson("Marco", SettlementId.of(1L), Optional.empty());
        var building = simulation.createBuilding(BuildingType.HALL, SettlementId.of(1L),
                WorldPosition.overworld(100, 200), 70);
        var household = simulation.createHousehold(SettlementId.of(1L));
        simulation.addHouseholdMember(household.id(), marco.id());
        simulation.addHouseholdMember(household.id(), lucia.id());
        simulation.assignHouseholdHome(household.id(), building.id());

        String declared = String.join("\n",
                SimulationCommands.householdInfoLines(simulation, household.id()));
        assertTrue(declared.contains("Household 1"), declared);
        assertTrue(declared.contains("settlement: 1"), declared);
        assertTrue(declared.contains("members: 2"), declared);
        assertTrue(declared.indexOf("Marco") < declared.indexOf("Lucia"),
                "members are listed in the order they joined: " + declared);
        assertTrue(declared.contains("alive"), declared);
        assertTrue(declared.contains("home: building " + building.id().value() + " (hall)"), declared);

        // A death is reported, not hidden, and an empty household says so.
        var projection = simulation.materializePerson(lucia.id());
        simulation.recordPersonDeath(lucia.id(), projection.projectionEpoch());
        String afterDeath = String.join("\n",
                SimulationCommands.householdInfoLines(simulation, household.id()));
        assertTrue(afterDeath.contains("Lucia (dead)"), afterDeath);
        assertTrue(afterDeath.contains("members: 2"), "a death does not remove a member");

        simulation.createHousehold(SettlementId.of(1L));
        String homeless = String.join("\n",
                SimulationCommands.householdInfoLines(simulation, HouseholdId.of(2L)));
        assertTrue(homeless.contains("home: none"), homeless);
        assertTrue(homeless.contains("members: 0"), homeless);

        assertNull(SimulationCommands.householdInfoLines(simulation, HouseholdId.of(404L)));
    }

    /** The replies to the mutating household commands state what changed and what it now holds. */
    @Test
    void householdRepliesStateWhatChangedAndWhatTheHouseholdNowHolds() {
        WorldSimulation simulation = grownWorld();
        var lucia = simulation.createPerson("Lucia", SettlementId.of(1L), Optional.empty());

        String created = String.join("\n",
                SimulationCommands.createdHouseholdLines(simulation.createHousehold(SettlementId.of(1L))));
        assertTrue(created.contains("Created household 1 in settlement 1"), created);
        assertTrue(created.contains("no members and no home"), created);

        var household = simulation.addHouseholdMember(HouseholdId.of(1L), lucia.id());
        assertTrue(SimulationCommands.householdStateLine(household)
                .contains("has 1 member(s) and no home"),
                SimulationCommands.householdStateLine(household));

        var building = simulation.createBuilding(BuildingType.HALL, SettlementId.of(1L),
                WorldPosition.overworld(0, 0), 64);
        var housed = simulation.assignHouseholdHome(HouseholdId.of(1L), building.id());
        assertTrue(SimulationCommands.householdStateLine(housed)
                .contains("has 1 member(s) and lives in building 1"),
                SimulationCommands.householdStateLine(housed));
    }

    /**
     * The two placement command lines an operator types have to parse, and the argument shape the
     * handlers read.
     *
     * <p>Found on a dev server: the literals were first written as "at settlement" and "at home",
     * and a Brigadier literal is matched as a single token, so a name containing a space is
     * unreachable from a command line. The parse test is what a typed command has to satisfy, and
     * the nodes are inspected for the argument names the handlers look up.
     */
    @Test
    void thePlacementCommandsParse() {
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        dispatcher.register(SimulationCommands.root());
        CommandSourceStack source = sourceWith(LevelBasedPermissionSet.forLevel(PermissionLevel.GAMEMASTERS));

        for (String command : List.of(
                "citystates person place settlement 1",
                "citystates person place work 1",
                "citystates person place home 1 2")) {
            ParseResults<CommandSourceStack> parsed = dispatcher.parse(command, source);
            assertTrue(parsed.getExceptions().isEmpty(), command + ": " + parsed.getExceptions());
        }

        var place = SimulationCommands.root().build().getChild("person").getChild("place");
        assertNotNull(place.getChild("settlement").getChild("person"));
        assertNotNull(place.getChild("work").getChild("person"),
                "a work placement names the person only: the building comes from their occupation");
        assertNotNull(place.getChild("home").getChild("person").getChild("household"),
                "the household argument is the one after the person");
    }

    /**
     * Placing a person states the new location and what it does not contain.
     *
     * <p>The reply is the only place an operator learns that the location stores no coordinates, so
     * the two lines that say so are asserted rather than assumed: a placement that reports a
     * position would be reporting a physical fact the model does not hold.
     */
    @Test
    void placingAPersonRepliesWithTheLocationAndNoCoordinates() {
        WorldSimulation simulation = grownWorld();
        var lucia = simulation.createPerson("Lucia", SettlementId.of(1L), Optional.empty());
        var building = simulation.createBuilding(BuildingType.HALL, SettlementId.of(1L),
                WorldPosition.overworld(100, 200), 70);
        var household = simulation.createHousehold(SettlementId.of(1L));
        simulation.addHouseholdMember(household.id(), lucia.id());
        simulation.assignHouseholdHome(household.id(), building.id());

        Person atSettlement = simulation.placePersonAtSettlement(lucia.id());
        String settlementReply = String.join("\n",
                SimulationCommands.placedAtSettlementLines(atSettlement));
        assertTrue(settlementReply.contains("Person " + lucia.id().value() + " is at settlement 1"),
                settlementReply);
        assertTrue(settlementReply.contains("semantic location: at settlement"), settlementReply);
        assertTrue(settlementReply.contains("no coordinates"), settlementReply);

        Person atHome = simulation.placePersonAtHome(lucia.id(), household.id());
        String homeReply = String.join("\n", SimulationCommands.placedAtHomeLines(atHome));
        assertTrue(homeReply.contains("Person " + lucia.id().value()
                + " is at the home of household 1"), homeReply);
        assertTrue(homeReply.contains("semantic location: at home (household 1)"), homeReply);
        assertTrue(homeReply.contains("no building id and no"), homeReply);
        // The anchor the chain would resolve to is the building's, and it is not part of the reply's
        // claim about state: the location line mentions the household and nothing else.
        assertFalse(homeReply.contains("building 1 is"), homeReply);
    }

    /**
     * The work placement command, and what it says about the building the workplace resolves to.
     *
     * <p>The reply names the building because that is the one fact an operator placing somebody at
     * work wants to confirm, and it names no coordinate: the anchor belongs to the building the
     * occupation already names, which is why the location itself stores nothing.
     */
    @Test
    void placingAPersonAtWorkNamesTheBuildingTheOccupationAlreadyNames() {
        WorldSimulation simulation = grownWorld();
        var lucia = simulation.createPerson("Lucia", SettlementId.of(1L), Optional.empty());
        var building = simulation.createBuilding(BuildingType.HALL, SettlementId.of(1L),
                WorldPosition.overworld(100, 200), 70);
        var household = simulation.createHousehold(SettlementId.of(1L));
        simulation.addHouseholdMember(household.id(), lucia.id());
        simulation.assignHouseholdHome(household.id(), building.id());
        simulation.assignOccupation(lucia.id(), Occupation.laborer(building.id()));

        Person atWork = simulation.placePersonAtWork(lucia.id());
        assertEquals(PersonLocation.atWork(), atWork.location());

        String reply = String.join("\n", SimulationCommands.placedAtWorkLines(atWork));
        assertTrue(reply.contains("Person " + lucia.id().value() + " is at work"), reply);
        assertTrue(reply.contains("semantic location: at work"), reply);
        assertTrue(reply.contains("workplace: building 1"), reply);
        assertTrue(reply.contains("the location stores no building id"), reply);
        assertFalse(reply.contains("100"), "a work placement quotes no coordinate");

        String info = String.join("\n", SimulationCommands.personInfoLines(simulation, lucia.id()));
        assertTrue(info.contains("semantic location: at work"), info);
        assertTrue(info.contains("routine: "), "and the derived routine phase is reported with it");
    }

    /**
     * The routine line reports the phase and eligibility together, because either half alone would
     * be a question an operator has to ask twice.
     */
    @Test
    void theRoutineLineSaysThePhaseAndWhySomebodyIsNotInIt() {
        WorldSimulation simulation = grownWorld();
        var employed = simulation.createPerson("Employed", SettlementId.of(1L), Optional.empty());
        var jobless = simulation.createPerson("Jobless", SettlementId.of(1L), Optional.empty());
        var building = simulation.createBuilding(BuildingType.HALL, SettlementId.of(1L),
                WorldPosition.overworld(100, 200), 70);
        var household = simulation.createHousehold(SettlementId.of(1L));
        simulation.addHouseholdMember(household.id(), employed.id());
        simulation.assignHouseholdHome(household.id(), building.id());
        simulation.assignOccupation(employed.id(), Occupation.craftsman(building.id()));

        assertTrue(String.join("\n", SimulationCommands.personInfoLines(simulation, employed.id()))
                .contains("routine: home phase\n"), "an eligible person is in the routine as it stands");
        String notEligible = String.join("\n",
                SimulationCommands.personInfoLines(simulation, jobless.id()));
        assertTrue(notEligible.contains("not eligible: needs a job at a workplace"), notEligible);
    }

    /**
     * The placement commands inherit the core's terminal rule instead of carrying one of their own.
     *
     * <p>The reply to a placement is built from whatever the core returned, so a rule the core does
     * not enforce is a rule the command silently does not have. The liveness test in
     * {@code Persons.locate} used to run after the idempotence one, which meant
     * {@code person place settlement} on a dead person already at their settlement reported success.
     * The handlers do nothing about that: they call the same operation and report the refusal.
     */
    @Test
    void thePlacementCommandsRefuseADeadPersonBecauseTheCoreRefusesThem() {
        WorldSimulation simulation = grownWorld();
        var lucia = simulation.createPerson("Lucia", SettlementId.of(1L), Optional.empty());
        var marco = simulation.createPerson("Marco", SettlementId.of(1L), Optional.empty());
        var building = simulation.createBuilding(BuildingType.HALL, SettlementId.of(1L),
                WorldPosition.overworld(100, 200), 70);
        var household = simulation.createHousehold(SettlementId.of(1L));
        simulation.addHouseholdMember(household.id(), lucia.id());
        simulation.addHouseholdMember(household.id(), marco.id());
        simulation.assignHouseholdHome(household.id(), building.id());
        simulation.placePersonAtHome(lucia.id(), household.id());
        simulation.recordLogicalDeath(lucia.id());
        simulation.recordLogicalDeath(marco.id());

        assertThrows(IllegalStateException.class, () -> simulation.placePersonAtSettlement(lucia.id()),
                "a dead AT_HOME person cannot be placed at the settlement again");
        assertThrows(IllegalStateException.class, () -> simulation.placePersonAtHome(lucia.id(), household.id()),
                "nor at the same home");
        assertThrows(IllegalStateException.class, () -> simulation.placePersonAtSettlement(marco.id()),
                "and a dead AT_SETTLEMENT person is refused the identical no-op placement");

        String info = String.join("\n", SimulationCommands.personInfoLines(simulation, lucia.id()));
        assertTrue(info.contains("semantic location: at home (household 1)"), info);
        assertTrue(info.contains("life: dead"), info);
    }

    /** The occupation command lines an operator types have to parse, with and without a workplace. */
    @Test
    void theOccupationCommandsParse() {
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        dispatcher.register(SimulationCommands.root());
        CommandSourceStack source = sourceWith(LevelBasedPermissionSet.forLevel(PermissionLevel.GAMEMASTERS));

        for (String command : List.of(
                "citystates person occupation assign 1 laborer",
                "citystates person occupation assign 1 laborer 2",
                "citystates person occupation assign 1 craftsman 3",
                "citystates person occupation clear 1",
                "citystates labor 1")) {
            ParseResults<CommandSourceStack> parsed = dispatcher.parse(command, source);
            assertTrue(parsed.getExceptions().isEmpty(), command + ": " + parsed.getExceptions());
        }

        var occupation = SimulationCommands.root().build().getChild("person").getChild("occupation");
        assertNotNull(occupation.getChild("assign").getChild("id").getChild("kind")
                .getChild("workplace"), "the optional workplace argument follows the kind");
        assertNotNull(occupation.getChild("clear").getChild("id"));
    }

    /**
     * The reply to an assignment names the role and says that nothing physical happened.
     *
     * <p>An occupation has no representation anyone can see, so the reply is the only place a
     * placeholder becomes observable; it is therefore asserted, not assumed.
     */
    @Test
    void assigningAnOccupationRepliesWithTheRoleAndSaysNothingPhysicalChanged() {
        WorldSimulation simulation = grownWorld();
        var lucia = simulation.createPerson("Lucia", SettlementId.of(1L), Optional.empty());
        var building = simulation.createBuilding(BuildingType.HALL, SettlementId.of(1L),
                WorldPosition.overworld(100, 200), 70);
        simulation.assignOccupation(lucia.id(), Occupation.laborer(building.id()));

        String reply = String.join("\n", SimulationCommands.assignedOccupationLines(
                simulation.persons().find(lucia.id()).orElseThrow()));
        assertTrue(reply.contains("Person " + lucia.id().value() + " is now a laborer"), reply);
        assertTrue(reply.contains("occupation: laborer (workplace: building 1)"), reply);

        simulation.clearOccupation(lucia.id());
        String cleared = String.join("\n", SimulationCommands.clearedOccupationLines(
                simulation.persons().find(lucia.id()).orElseThrow()));
        assertTrue(cleared.contains("Person " + lucia.id().value() + " has no occupation"), cleared);
        assertTrue(cleared.contains("occupation: unassigned"), cleared);
    }

    /**
     * The occupation commands have no opinion of their own about the dead, because the core has
     * none to give them.
     *
     * <p>This is the contract the handlers rely on, pinned where it can be pinned without a server.
     * A dev-server run issued {@code person occupation clear} on a person who had died without
     * working and was told "has no occupation", because the reply is built from whatever the core
     * returned. The core is therefore where the refusal has to live, and it is unconditional: a
     * corpse cannot be given a role, cannot have theirs replaced and cannot have it cleared. Reading
     * is still allowed — {@code person info} must show what somebody died with.
     */
    @Test
    void theOccupationCommandsRefuseADeadPersonBecauseTheCoreRefusesThem() {
        WorldSimulation simulation = grownWorld();
        var worker = simulation.createPerson("Worker", SettlementId.of(1L), Optional.empty());
        var neverWorked = simulation.createPerson("Widow", SettlementId.of(1L), Optional.empty());
        var building = simulation.createBuilding(BuildingType.HALL, SettlementId.of(1L),
                WorldPosition.overworld(100, 200), 70);
        simulation.assignOccupation(worker.id(), Occupation.laborer(building.id()));
        simulation.recordLogicalDeath(worker.id());
        simulation.recordLogicalDeath(neverWorked.id());

        assertThrows(IllegalStateException.class, () -> simulation.clearOccupation(neverWorked.id()),
                "clearing a dead person who never worked is refused, not reported as a no-op");
        assertThrows(IllegalStateException.class, () -> simulation.clearOccupation(worker.id()),
                "and so is clearing a dead person's last occupation");
        assertThrows(IllegalStateException.class,
                () -> simulation.assignOccupation(worker.id(), Occupation.craftsman(building.id())),
                "a dead person's occupation cannot be replaced either");

        String info = String.join("\n", SimulationCommands.personInfoLines(simulation, worker.id()));
        assertTrue(info.contains("life: dead"), info);
        assertTrue(info.contains("occupation: laborer (workplace: building 1)"), info);
        String summary = String.join("\n", SimulationCommands.laborLines(simulation, SettlementId.of(1L)));
        assertTrue(summary.contains("living workers: 0"), summary);
    }

    /**
     * The settlement labor summary is derived, and says the thing an operator has to know: the dead
     * are not counted even though their record keeps the occupation.
     */
    @Test
    void theLaborSummaryCountsLivingPeopleAndSaysSo() {
        WorldSimulation simulation = grownWorld();
        var lucia = simulation.createPerson("Lucia", SettlementId.of(1L), Optional.empty());
        var marco = simulation.createPerson("Marco", SettlementId.of(1L), Optional.empty());
        var giulia = simulation.createPerson("Giulia", SettlementId.of(1L), Optional.empty());
        var building = simulation.createBuilding(BuildingType.HALL, SettlementId.of(1L),
                WorldPosition.overworld(100, 200), 70);
        simulation.assignOccupation(lucia.id(), Occupation.laborer(building.id()));
        simulation.assignOccupation(marco.id(), Occupation.craftsman(building.id()));
        simulation.assignOccupation(giulia.id(), Occupation.laborer());
        simulation.recordLogicalDeath(marco.id());

        String summary = String.join("\n", SimulationCommands.laborLines(simulation, SettlementId.of(1L)));

        assertTrue(summary.contains("Labor in settlement 1"), summary);
        assertTrue(summary.contains("living workers: 2"), summary);
        assertTrue(summary.contains("laborer: 2"), summary);
        assertTrue(summary.contains("craftsman: 0"), summary);
        assertTrue(summary.contains("with a workplace: 1 of 2"), summary);
        assertTrue(summary.contains("building 1: 1 worker(s)"), summary);
        assertTrue(summary.contains("dead people are not labor"), summary);
        assertNull(SimulationCommands.laborLines(simulation, SettlementId.of(404L)));
    }

    /**
     * Status reports households even though nothing in the world can show them.
     *
     * <p>This is the same argument as the buildings' construction line, for a state that is even
     * more invisible: a world whose households failed to load is indistinguishable from a working
     * one by looking at it, so the count and the breakdown have to appear together.
     */
    @Test
    void statusReportsHouseholds() {
        WorldSimulation simulation = grownWorld();

        assertTrue(statusOf(simulation).contains("households: 0 (none)"), statusOf(simulation));

        var lucia = simulation.createPerson("Lucia", SettlementId.of(1L), Optional.empty());
        var building = simulation.createBuilding(BuildingType.HALL, SettlementId.of(1L),
                WorldPosition.overworld(0, 0), 64);
        var household = simulation.createHousehold(SettlementId.of(1L));
        simulation.addHouseholdMember(household.id(), lucia.id());
        simulation.assignHouseholdHome(household.id(), building.id());

        assertTrue(statusOf(simulation).contains("households: 1 (1 with a home, 0 without, 1 member(s))"),
                statusOf(simulation));
    }

    private static String statusOf(WorldSimulation simulation) {
        return String.join("\n", status(simulation, false));
    }

    /** The lines {@code /citystates status} prints for a writable session, at this build's schema. */
    private static List<String> status(WorldSimulation simulation, boolean readOnly) {
        return SimulationCommands.statusLines(simulation, SimulationData.CURRENT_VERSION, readOnly,
                new SimulationPersistenceService.State(0L, 0L, 0L, 0L, true, 0L, 0L, 0L, 0L, ""));
    }

    /**
     * A world with more settlements than {@code list} prints says so, rather than silently
     * truncating — an operator cannot otherwise tell a small world from a clipped one.
     */
    @Test
    void listSaysHowManySettlementsItDidNotPrint() {
        WorldSimulation simulation = new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, NO_WORLD,
                        com.citystates.simulation.settlement.Settlements.empty(), WorldHistory.empty()),
                List.of());
        for (int i = 0; i < 25; i++) {
            simulation.foundSettlement("Settlement " + i, WorldPosition.overworld(i, i));
        }

        List<String> lines = SimulationCommands.listLines(simulation);

        assertEquals(22, lines.size(), "a header, twenty settlements and one summary");
        assertTrue(lines.get(21).contains("and 5 more"), lines.get(21));
    }

    // ------------------------------------------------------------------------------------------
    // Fixtures
    // ------------------------------------------------------------------------------------------

    /**
     * Two settlements in different dimensions, founded five simulated days ago, with five identities
     * in the first and none in the second — so the current population and the population at founding
     * are different numbers and a test that confuses them fails. The five arrive through the identity
     * operation that owns them: no cadence grows a settlement.
     */
    private static WorldSimulation grownWorld() {
        WorldSimulation simulation = new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, NO_WORLD,
                        com.citystates.simulation.settlement.Settlements.empty(), WorldHistory.empty()),
                List.of(new com.citystates.simulation.building.ConstructionSubsystem()));
        simulation.restoreTick(0L);
        simulation.foundSettlement("Aquileia", WorldPosition.overworld(64, -32));
        advanceDays(simulation, 2L);
        simulation.foundSettlement("Ravenna",
                WorldPosition.of(WorldDimension.of("minecraft:the_nether"), -40, 200));
        advanceDays(simulation, 3L);
        for (int index = 1; index <= 5; index++) {
            simulation.createPerson("Aquileian " + index, SettlementId.of(1L), Optional.empty());
        }
        return simulation;
    }

    private static void advanceDays(WorldSimulation simulation, long days) {
        long ticks = days * SimulationTime.TICKS_PER_DAY;
        for (long i = 0L; i < ticks; i++) {
            simulation.tick();
        }
    }

    /**
     * Drives one building's construction to completion on the real hourly cadence, because a
     * projection may not do anything before that. Uses the real subsystem rather than poking the
     * counters, so the command output is read from the same state a running server would hold.
     */
    private static void constructFully(WorldSimulation simulation, BuildingId id) {
        long limit = ConstructionSubsystem.INTERVAL_TICKS * (Construction.DEFAULT_REQUIRED_WORK + 1L);
        long guard = 0L;
        while (!simulation.buildings().find(id).orElseThrow().construction().isComplete()
                && guard <= limit) {
            simulation.tick();
            guard++;
        }
        assertTrue(simulation.buildings().find(id).orElseThrow().construction().isComplete(),
                "the building's construction did not finish within " + limit + " ticks");
    }

    // ------------------------------------------------------------------------------------------
    // Resource accounting commands
    // ------------------------------------------------------------------------------------------

    /**
     * The resource surface is three commands and nothing else, and there is no way to set a
     * quantity outright.
     *
     * <p>Checked as a tree rather than left to inspection because a fourth subcommand appearing here
     * is the first step towards a "give this settlement 5000 food" edit command, which is exactly
     * the thing that would make quantities unreachable as a sum of movements.
     */
    @Test
    void theResourceCommandsAreExactlyAReadAndTwoMovements() {
        LiteralCommandNode<CommandSourceStack> root = SimulationCommands.root().build();
        var resource = root.getChild("resource");
        assertNotNull(resource);
        assertNotNull(resource.getChild("info"));
        assertNotNull(resource.getChild("credit"));
        assertNotNull(resource.getChild("debit"));
        assertNull(resource.getChild("set"),
                "a settlement's quantity is reachable only as the sum of credits and debits");
        assertNull(resource.getChild("give"), "and there is no item conversion of any kind");
    }

    /**
     * The credit and debit lines have to parse as typed, and the suggestions have to offer the
     * vocabulary rather than nothing.
     *
     * <p>Same reasoning as every other command line in this file: the interesting failure is an
     * operator discovering the syntax is different from what the documentation says.
     */
    @Test
    void theResourceCommandLinesParse() {
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        dispatcher.register(SimulationCommands.root());
        CommandSourceStack source = sourceWith(LevelBasedPermissionSet.forLevel(PermissionLevel.GAMEMASTERS));

        for (String command : List.of(
                "citystates resource info 1",
                "citystates resource credit 1 food 100",
                "citystates resource debit 1 food 40",
                // A negative amount is deliberately parseable, so the model refuses it with a reason
                // about resources rather than brigadier rejecting the syntax with a generic message.
                "citystates resource credit 1 food -5")) {
            ParseResults<CommandSourceStack> parsed = dispatcher.parse(command, source);
            assertTrue(parsed.getExceptions().isEmpty(), command + ": " + parsed.getExceptions());
        }

        ParseResults<CommandSourceStack> detailed = dispatcher.parse(
                "citystates resource credit 7 timber 12", source);
        CommandContext<CommandSourceStack> context =
                detailed.getContext().build("citystates resource credit");
        assertEquals(7L, LongArgumentType.getLong(context, "settlement"));
        assertEquals("timber", StringArgumentType.getString(context, "kind"));
        assertEquals(12L, LongArgumentType.getLong(context, "amount"));
    }

    /**
     * The summary lists every kind in the vocabulary, not only the ones holding something, and says
     * plainly that none of it needs a chunk.
     */
    @Test
    void theResourceSummaryShowsEveryKindAndTheChunkIndependence() {
        WorldSimulation simulation = grownWorld();
        simulation.creditResource(SettlementId.of(1L), ResourceKind.FOOD, 900L);
        simulation.creditResource(SettlementId.of(1L), ResourceKind.TIMBER, 5L);

        String summary = String.join("\n",
                SimulationCommands.resourceLines(simulation, SettlementId.of(1L)));

        assertTrue(summary.contains("Resources of settlement 1"), summary);
        assertTrue(summary.contains("food: 900"), summary);
        assertTrue(summary.contains("timber: 5"), summary);
        assertTrue(summary.contains("900 food, 5 timber (recorded)"), summary);
        assertTrue(summary.contains("no chunk needs to be loaded"), summary);
        assertTrue(summary.contains("household demand"),
                "a full store is not a fed population, so the summary must show what eats it:\n"
                        + summary);
        assertNull(SimulationCommands.resourceLines(simulation, SettlementId.of(404L)));
    }

    /**
     * The production half of the resource view: labor, capacity, what is stored, and what the next
     * pass will add.
     *
     * <p>The four numbers are the ones an operator needs to predict a harvest, and the expected
     * figure comes from the subsystem's own formula rather than a second copy of it in the glue.
     */
    @Test
    void theResourceSummaryExplainsTheNextHarvest() {
        WorldSimulation simulation = grownWorld();
        SettlementId id = SettlementId.of(1L);
        var first = simulation.createPerson("Aulus", id, Optional.empty());
        var second = simulation.createPerson("Berta", id, Optional.empty());
        var third = simulation.createPerson("Corvus", id, Optional.empty());
        simulation.assignOccupation(first.id(), Occupation.laborer());
        simulation.assignOccupation(second.id(), Occupation.laborer());
        simulation.assignOccupation(third.id(), Occupation.craftsman());

        String summary = String.join("\n", SimulationCommands.resourceLines(simulation, id));

        assertTrue(summary.contains("once per in-game day, next at tick"), summary);
        assertTrue(summary.contains("living laborers: 2"), summary);
        assertTrue(summary.contains("craftsmen and the dead do not"), summary);
        assertTrue(summary.contains("subsistence capacity: "), summary);
        assertTrue(summary.contains("4 unit(s) per pass"), summary);
        assertTrue(summary.contains("labor is the limit"), summary);

        // And the same settlement with a starved workforce says the other thing.
        simulation.recordLogicalDeath(first.id());
        simulation.recordLogicalDeath(second.id());
        String starved = String.join("\n", SimulationCommands.resourceLines(simulation, id));
        assertTrue(starved.contains("living laborers: 0"), starved);
        assertTrue(starved.contains("0 unit(s) per pass"), starved);
        assertTrue(starved.contains("labor is the limit (0 unit(s) of labor)"), starved);
    }

    /**
     * A labor-bound settlement and a capacity-bound one name different limits, so an operator can see
     * which of the two constraints is actually holding their settlement down.
     */
    @Test
    void theResourceSummaryNamesWhicheverBoundIsBinding() {
        WorldSimulation simulation = grownWorld();
        SettlementId id = SettlementId.of(1L);
        // The grown fixture's capacity is well under a hundred; 200 laborers is far more than
        // capacity can absorb, so the capacity term must be the one that binds.
        for (int index = 1; index <= 200; index++) {
            PersonId personId = simulation.createPerson("P" + index, id, Optional.empty()).id();
            simulation.assignOccupation(personId, Occupation.laborer());
        }

        String summary = String.join("\n", SimulationCommands.resourceLines(simulation, id));

        assertTrue(summary.contains("living laborers: 200"), summary);
        assertTrue(summary.contains("capacity is the limit"), summary);
    }

    /**
     * The consumption half of the resource view: who eats, how much, and what the next day leaves.
     *
     * <p>These five numbers are the whole of what an operator needs to predict a boundary, and both
     * the harvest and the demand come from the model's own formulas rather than a second copy in
     * the glue. A diagnostic that predicted a number the pass then produced by different arithmetic
     * would be worse than none.
     */
    @Test
    void theResourceSummaryExplainsTheNextDaysBalance() {
        WorldSimulation simulation = grownWorld();
        SettlementId id = SettlementId.of(1L);
        var household = simulation.createHousehold(id);
        for (int index = 0; index < 3; index++) {
            var person = simulation.createPerson("M" + index, id, Optional.empty());
            simulation.addHouseholdMember(household.id(), person.id());
        }
        simulation.assignOccupation(simulation.createPerson("L", id, Optional.empty()).id(), Occupation.laborer());
        simulation.creditResource(id, ResourceKind.FOOD, 20L);

        String summary = String.join("\n", SimulationCommands.resourceLines(simulation, id));

        assertTrue(summary.contains("household demand: 3 unit(s) per pass"), summary);
        assertTrue(summary.contains("3 member(s) in 1 household(s)"), summary);
        assertTrue(summary.contains("stored now: 20"), summary);
        assertTrue(summary.contains("2 unit(s) per pass"), summary);
        assertTrue(summary.contains("drawing 1 unit(s) per pass out of the store"),
                "1 laborer harvests 2 and 3 members eat 3, so the store is drawn down even though"
                        + " nobody is short — the two are different situations and must read"
                        + " differently:\n" + summary);
        assertTrue(summary.contains("next pass: produces 2, spends 3 of the 22 available, leaves 19"),
                summary);
        assertTrue(summary.contains("a shortfall does nothing yet: no hunger, no health effect and"
                + " no effect on population"),
                "the summary must say the shortfall does nothing yet, or an operator will read a"
                        + " zero store as a consequence:\n" + summary);
    }

    /**
     * A settlement that cannot feed itself is told so in as many words, rather than showing a
     * negative balance the model would never actually produce.
     */
    @Test
    void theResourceSummaryNamesAShortfallWithoutInventingOne() {
        WorldSimulation simulation = grownWorld();
        SettlementId id = SettlementId.of(1L);
        var household = simulation.createHousehold(id);
        for (int index = 0; index < 5; index++) {
            var person = simulation.createPerson("M" + index, id, Optional.empty());
            simulation.addHouseholdMember(household.id(), person.id());
        }
        simulation.creditResource(id, ResourceKind.FOOD, 2L);

        String summary = String.join("\n", SimulationCommands.resourceLines(simulation, id));

        assertTrue(summary.contains("5 member(s) in 1 household(s)"), summary);
        assertTrue(summary.contains("household demand: 5 unit(s) per pass"), summary);
        assertTrue(summary.contains("short 3 unit(s) per pass"), summary);
        assertTrue(summary.contains("next pass: produces 0, spends 2 of the 2 available, leaves 0,"
                + " and is short by 3"), summary);
        assertTrue(summary.contains("shared between the settlement's households in proportion to"),
                summary);
        assertTrue(summary.contains("household 1: 2 of 5 (40%), short 3"),
                "the household is named with what it received and what it went without, so the"
                        + " settlement's total is not the whole story:\n" + summary);
    }

    /**
     * A household's own view of the day: what it will ask for, what it will get, and what it will go
     * without — and the fact that going without currently means nothing.
     */
    @Test
    void aHouseholdWithNoHistorySaysSoRatherThanLookingWellFed() {
        WorldSimulation simulation = grownWorld();
        SettlementId id = SettlementId.of(1L);
        var household = simulation.createHousehold(id);
        simulation.addHouseholdMember(household.id(), simulation.createPerson("M", id, Optional.empty()).id());

        String info = String.join("\n",
                SimulationCommands.householdInfoLines(simulation, household.id()));

        assertTrue(info.contains("food security: no daily observation yet"), info);
        assertFalse(info.contains("food security: full"),
                "a household that has never been allocated food must not read as one that was fed"
                        + " yesterday:\\n" + info);
    }

    @Test
    void aHouseholdViewNamesWhatItWasActuallyGivenAndForHowLongItHasBeenShort() {
        WorldSimulation simulation = grownWorld();
        SettlementId id = SettlementId.of(1L);
        var household = simulation.createHousehold(id);
        for (int index = 0; index < 6; index++) {
            simulation.addHouseholdMember(household.id(),
                    simulation.createPerson("M" + index, id, Optional.empty()).id());
        }
        simulation.creditResource(id, ResourceKind.FOOD, 4L);
        simulation.households().recordDailyFoodResults(List.of(
                new Households.DailyFoodResult(household.id(), 6L, 4L)));
        simulation.households().recordDailyFoodResults(List.of(
                new Households.DailyFoodResult(household.id(), 6L, 4L)));

        String info = String.join("\n",
                SimulationCommands.householdInfoLines(simulation, household.id()));

        assertTrue(info.contains("food security: partial - 4 / 6, short 2, shortage streak 2 day(s)"
                + ", episode 8 / 12 supplied, short 4 (67%)"), info);
        assertTrue(info.contains("consecutive days allocated less than demanded"), info);
        assertTrue(info.contains("it currently means nothing at all"), info);
    }

    @Test
    void aHouseholdViewSaysAnEpisodeDepthIsUnknownRatherThanPrintingAnInventedOne() {
        // A household loaded from a file written before the episode existed: the shortage is known
        // and so is its length, and the cumulative depth was never written. The line has to say
        // that. Printing the last day times the streak would be a number no allocation ever produced.
        WorldSimulation simulation = grownWorld();
        SettlementId id = SettlementId.of(1L);
        var household = simulation.createHousehold(id);
        for (int index = 0; index < 4; index++) {
            simulation.addHouseholdMember(household.id(),
                    simulation.createPerson("M" + index, id, Optional.empty()).id());
        }
        WorldSimulation loaded = withLegacyShortage(simulation, household.id(), 9L);

        String info = String.join("\n",
                SimulationCommands.householdInfoLines(loaded, household.id()));

        assertTrue(info.contains("shortage streak 9 day(s)"), info);
        assertTrue(info.contains("earlier episode severity unknown"), info);
        assertFalse(info.contains("episode 18 / 36"),
                "the tempting repair, and a claim about nine days nobody measured:\\n" + info);
    }

    /**
     * The same world reloaded with one household's food security replaced by a legacy shortage.
     *
     * <p>Built through {@link Households#restore} on purpose: an unknown episode is a property of a
     * loaded file and cannot be reached by running the simulation, because every episode the
     * simulation has ever watched is a known one.
     */
    private static WorldSimulation withLegacyShortage(WorldSimulation simulation, HouseholdId id,
            long streak) {
        Household restored = simulation.households().find(id).orElseThrow();
        Household legacy = new Household(restored.id(), restored.settlementId(),
                restored.members(), restored.home(),
                new FoodSecurity(Optional.of(new FoodSecurity.DailyAllocation(4L, 2L)), streak,
                        Optional.empty()));
        // Replace in place rather than restoring a one-household world, so a caller that built a
        // settlement with several households keeps the others.
        List<Household> replaced = simulation.households().all().stream()
                .map(household -> household.id().equals(id) ? legacy : household)
                .toList();
        return new WorldSimulation(new SimulationContext(SimulationTime.of(simulation.tickCount()),
                NO_WORLD, simulation.settlements(), WorldHistory.empty(),
                new SimulationRandom(0L), simulation.persons(), simulation.buildings(),
                Households.restore(replaced)), List.of());
    }

    @Test
    void aHouseholdViewWithNoShortageRunningSaysNothingAtAllAboutAnEpisode() {
        // An ended episode is not kept, so there is nothing to print. Silence is the honest form:
        // a household that was fully supplied yesterday has no episode, and printing 0/0 would make
        // it indistinguishable from one whose episode had ended today.
        WorldSimulation simulation = grownWorld();
        SettlementId id = SettlementId.of(1L);
        var household = simulation.createHousehold(id);
        simulation.addHouseholdMember(household.id(), simulation.createPerson("M", id, Optional.empty()).id());
        simulation.households().recordDailyFoodResults(List.of(
                new Households.DailyFoodResult(household.id(), 1L, 0L)));
        simulation.households().recordDailyFoodResults(List.of(
                new Households.DailyFoodResult(household.id(), 1L, 1L)));

        String info = String.join("\n",
                SimulationCommands.householdInfoLines(simulation, household.id()));

        assertFalse(info.contains("episode"), info);
    }

    @Test
    void aHouseholdViewReportsAResetStreakAsZeroRatherThanOmittingIt() {
        WorldSimulation simulation = grownWorld();
        SettlementId id = SettlementId.of(1L);
        var household = simulation.createHousehold(id);
        simulation.addHouseholdMember(household.id(), simulation.createPerson("M", id, Optional.empty()).id());
        simulation.households().recordDailyFoodResults(List.of(
                new Households.DailyFoodResult(household.id(), 1L, 0L)));
        simulation.households().recordDailyFoodResults(List.of(
                new Households.DailyFoodResult(household.id(), 1L, 1L)));

        String info = String.join("\n",
                SimulationCommands.householdInfoLines(simulation, household.id()));

        assertTrue(info.contains("food security: full - 1 / 1, shortage streak 0 day(s)"),
                "a household fed yesterday is not short, and saying 'streak 0' is how an operator"
                        + " tells that from a household with no history at all:\\n" + info);
        assertFalse(info.contains("episode"),
                "and there is no episode to report, because an ended one is not kept:\\n" + info);
    }

    @Test
    void aSettlementViewListsOnlyTheHouseholdsCarryingAStreak() {
        WorldSimulation simulation = grownWorld();
        SettlementId id = SettlementId.of(1L);
        var hungry = simulation.createHousehold(id);
        var fed = simulation.createHousehold(id);
        for (int index = 0; index < 2; index++) {
            simulation.addHouseholdMember(hungry.id(),
                    simulation.createPerson("S" + index, id, Optional.empty()).id());
            simulation.addHouseholdMember(fed.id(), simulation.createPerson("F" + index, id, Optional.empty()).id());
        }
        simulation.households().recordDailyFoodResults(List.of(
                new Households.DailyFoodResult(hungry.id(), 2L, 0L),
                new Households.DailyFoodResult(fed.id(), 2L, 2L)));
        simulation.households().recordDailyFoodResults(List.of(
                new Households.DailyFoodResult(hungry.id(), 2L, 1L),
                new Households.DailyFoodResult(fed.id(), 2L, 2L)));

        String summary = String.join("\n", SimulationCommands.resourceLines(simulation, id));

        assertTrue(summary.contains("2 household(s) observed, 1 currently short, longest streak 2"),
                summary);
        assertTrue(summary.contains("household " + hungry.id().value() + ": streak 2 day(s),"
                + " last day partial - 1 / 2"), summary);
        assertFalse(summary.contains("household " + fed.id().value() + ": streak"),
                "a household with no streak is counted in the total and left out of the list, so"
                        + " 'how bad is it here' is answerable without reading every household:\\n"
                        + summary);
    }

    @Test
    void aSettlementThatHasRunNoDaySaysItHasNoObservations() {
        WorldSimulation simulation = grownWorld();
        SettlementId id = SettlementId.of(1L);
        var household = simulation.createHousehold(id);
        simulation.addHouseholdMember(household.id(), simulation.createPerson("M", id, Optional.empty()).id());

        String summary = String.join("\n", SimulationCommands.resourceLines(simulation, id));

        assertTrue(summary.contains("no household here has completed a daily allocation yet"), summary);
        assertFalse(summary.contains("0 currently short"),
                "'nothing has happened' must not print as an all-clear:\\n" + summary);
    }

    @Test
    void aSettlementWithNoShortageSaysSoAsAnObservationRatherThanAnAllClear() {
        WorldSimulation simulation = grownWorld();
        SettlementId id = SettlementId.of(1L);
        var household = simulation.createHousehold(id);
        simulation.addHouseholdMember(household.id(), simulation.createPerson("M", id, Optional.empty()).id());
        simulation.households().recordDailyFoodResults(List.of(
                new Households.DailyFoodResult(household.id(), 1L, 1L)));

        String summary = String.join("\\n",
                SimulationCommands.resourceLines(simulation, id));

        assertTrue(summary.contains("food stress: 0 of 1 household(s) short"), summary);
        assertTrue(summary.contains("no household here is in a shortage episode"), summary);
        assertFalse(summary.contains("famine"),
                "the word must not exist anywhere near these numbers:\\n" + summary);
    }

    @Test
    void aSettlementViewAggregatesItsShortHouseholdsAndNamesTheDrillDown() {
        WorldSimulation simulation = grownWorld();
        SettlementId id = SettlementId.of(1L);
        var shortHousehold = simulation.createHousehold(id);
        for (int index = 0; index < 4; index++) {
            simulation.addHouseholdMember(shortHousehold.id(),
                    simulation.createPerson("S" + index, id, Optional.empty()).id());
        }
        var fedHousehold = simulation.createHousehold(id);
        simulation.addHouseholdMember(fedHousehold.id(), simulation.createPerson("F", id, Optional.empty()).id());
        simulation.households().recordDailyFoodResults(List.of(
                new Households.DailyFoodResult(shortHousehold.id(), 4L, 1L)));
        simulation.households().recordDailyFoodResults(List.of(
                new Households.DailyFoodResult(shortHousehold.id(), 4L, 1L)));
        simulation.households().recordDailyFoodResults(List.of(
                new Households.DailyFoodResult(fedHousehold.id(), 1L, 1L)));

        String summary = String.join("\\n",
                SimulationCommands.resourceLines(simulation, id));

        assertTrue(summary.contains("food stress: 1 of 2 household(s) short; 4 living people in"
                + " short households"), summary);
        assertTrue(summary.contains("today: 2 / 5 supplied, short 3"), summary);
        assertTrue(summary.contains("longest shortage: 2 day(s)"), summary);
        assertTrue(summary.contains("household " + shortHousehold.id().value()),
                "the one short household is named for drill-down:\\n" + summary);
        assertTrue(summary.contains("episode depth (all 1 short household(s) known): 2 / 8 supplied,"
                + " short 6 (25%)"), summary);
        assertTrue(summary.contains("these are measurements, not a famine"), summary);
    }

    @Test
    void aSettlementViewWithLegacyEpisodesSaysTheKnownTotalIsNotTheWholeDepth() {
        // One household with a real, known episode and one restored from a file that never recorded
        // its depth. The line must show the split rather than a whole-settlement total, because a
        // total over one and a half episodes would be a number with a hole in it printed as if it
        // were whole.
        WorldSimulation simulation = grownWorld();
        SettlementId id = SettlementId.of(1L);
        var known = simulation.createHousehold(id);
        simulation.addHouseholdMember(known.id(), simulation.createPerson("K", id, Optional.empty()).id());
        var legacy = simulation.createHousehold(id);
        for (int index = 0; index < 2; index++) {
            simulation.addHouseholdMember(legacy.id(),
                    simulation.createPerson("L" + index, id, Optional.empty()).id());
        }
        simulation.households().recordDailyFoodResults(List.of(
                new Households.DailyFoodResult(known.id(), 1L, 0L)));
        simulation.households().recordDailyFoodResults(List.of(
                new Households.DailyFoodResult(legacy.id(), 2L, 1L)));
        WorldSimulation loaded = withLegacyShortage(simulation, legacy.id(), 7L);

        String summary = String.join("\\n",
                SimulationCommands.resourceLines(loaded, id));

        assertTrue(summary.contains("food stress: 2 of 2 household(s) short; 3 living people in"
                + " short households"), summary);
        assertTrue(summary.contains("episode depth: known for 1 / 2 short household(s); 1 legacy"
                + " episode(s) have unknown earlier severity"), summary);
        assertTrue(summary.contains("covers known episodes only and is not the settlement's whole"
                + " depth"), summary);
        assertFalse(summary.contains("episode depth (all"),
                "the all-known spelling must not appear over a mixed settlement:\\n" + summary);
    }

    @Test
    void aSettlementViewOfOnlyLegacyEpisodesInventsNoTotalAtAll() {
        WorldSimulation simulation = grownWorld();
        SettlementId id = SettlementId.of(1L);
        var legacy = simulation.createHousehold(id);
        simulation.addHouseholdMember(legacy.id(), simulation.createPerson("L", id, Optional.empty()).id());
        WorldSimulation loaded = withLegacyShortage(simulation, legacy.id(), 4L);

        String summary = String.join("\\n",
                SimulationCommands.resourceLines(loaded, id));

        assertTrue(summary.contains("episode depth: unknown for all 1 short household(s)"), summary);
        assertTrue(summary.contains("no total is invented for them"), summary);
    }

    /**
     * A household's own view of the day: what it will ask for, what it will get, and what it will go
     * without — and the fact that going without currently means nothing.
     */
    @Test
    void theHouseholdViewNamesItsShareAndSaysItDoesNothingYet() {
        WorldSimulation simulation = grownWorld();
        SettlementId id = SettlementId.of(1L);
        var household = simulation.createHousehold(id);
        for (int index = 0; index < 5; index++) {
            simulation.addHouseholdMember(household.id(),
                    simulation.createPerson("M" + index, id, Optional.empty()).id());
        }
        simulation.creditResource(id, ResourceKind.FOOD, 2L);

        String info = String.join("\n",
                SimulationCommands.householdInfoLines(simulation, household.id()));

        assertTrue(info.contains("daily food (if the day ended now, from settlement "
                + id.value() + ")"), info);
        assertTrue(info.contains("demand: 5 unit(s), one per living member"), info);
        assertTrue(info.contains("allocated: 2 unit(s)"), info);
        assertTrue(info.contains("shortfall: 3 unit(s), 40% of what it asked for"), info);
        assertTrue(info.contains("has no effect yet: no hunger, no health, no change to population"),
                "an operator reading a shortfall needs to be told in the same breath that nothing"
                        + " happens because of it:\n" + info);
    }

    /**
     * A settlement with plenty of food still prints its per-household breakdown, because "every
     * household was made whole" is the answer to "is my settlement in trouble" and an operator
     * should not have to infer it from a total.
     */
    @Test
    void theResourceSummaryNamesTheHouseholdsThatAreFulfilled() {
        WorldSimulation simulation = grownWorld();
        SettlementId id = SettlementId.of(1L);
        var first = simulation.createHousehold(id);
        for (int index = 0; index < 3; index++) {
            simulation.addHouseholdMember(first.id(),
                    simulation.createPerson("A" + index, id, Optional.empty()).id());
        }
        var second = simulation.createHousehold(id);
        for (int index = 0; index < 2; index++) {
            simulation.addHouseholdMember(second.id(),
                    simulation.createPerson("B" + index, id, Optional.empty()).id());
        }
        simulation.creditResource(id, ResourceKind.FOOD, 100L);

        String summary = String.join("\n", SimulationCommands.resourceLines(simulation, id));

        assertTrue(summary.contains("2 household(s), 5 unit(s) demanded, 5 available to give"),
                summary);
        assertTrue(summary.contains("household " + first.id().value() + ": 3 of 3 (100%)"),
                summary);
        assertTrue(summary.contains("household " + second.id().value() + ": 2 of 2 (100%)"),
                "and no 'short' suffix, which is what a made-whole household looks like:\n" + summary);
    }

    /**
     * A settlement whose store is within reach of the limit must still print a nonnegative balance:
     * a diagnostic that overflows into a negative available figure would be confidently wrong.
     */
    @Test
    void theResourceSummaryDoesNotOverflowAtTheTopOfTheRange() {
        WorldSimulation simulation = grownWorld();
        SettlementId id = SettlementId.of(1L);
        simulation.creditResource(id, ResourceKind.FOOD, Long.MAX_VALUE);

        String summary = String.join("\n", SimulationCommands.resourceLines(simulation, id));

        assertTrue(summary.contains("food: " + Long.MAX_VALUE), summary);
        assertTrue(summary.contains("leaves " + Long.MAX_VALUE),
                "a saturated available figure is honest; a wrapped one is not:\n" + summary);
    }

    /**
     * A settlement that has never been credited and one that spent everything both print zeros,
     * because both hold nothing — and the model has nothing to tell them apart with yet.
     */
    @Test
    void anEmptyAndASpentLedgerPrintTheSameZeros() {        WorldSimulation simulation = grownWorld();
        simulation.creditResource(SettlementId.of(1L), ResourceKind.FOOD, 4L);
        simulation.debitResource(SettlementId.of(1L), ResourceKind.FOOD, 4L);

        String summary = String.join("\n",
                SimulationCommands.resourceLines(simulation, SettlementId.of(1L)));

        assertTrue(summary.contains("food: 0"), summary);
        assertTrue(summary.contains("timber: 0"), summary);
        assertTrue(summary.contains("nothing") || summary.contains("0 food"), summary);
        assertTrue(summary.contains("0 unit(s) per pass"),
                "a settlement with no laborers is shown as producing nothing:\n" + summary);
    }

    /**
     * A credit and a debit report the resulting quantity, so the reply is the model's own answer
     * rather than the arithmetic repeated in the glue.
     */
    @Test
    void theCreditAndDebitRepliesNameTheResultingQuantity() {
        WorldSimulation simulation = grownWorld();
        SettlementId id = SettlementId.of(1L);
        simulation.creditResource(id, ResourceKind.FOOD, 250L);

        String credited = String.join("\n", SimulationCommands.resourceChangeLines(
                simulation.creditResource(id, ResourceKind.FOOD, 10L), ResourceKind.FOOD, 10L, true));
        assertTrue(credited.contains("Credited 10 food to settlement 1"), credited);
        assertTrue(credited.contains("it now holds 260"), credited);

        String debited = String.join("\n", SimulationCommands.resourceChangeLines(
                simulation.debitResource(id, ResourceKind.FOOD, 60L), ResourceKind.FOOD, 60L, false));
        assertTrue(debited.contains("Debited 60 food from settlement 1"), debited);
        assertTrue(debited.contains("it now holds 200"), debited);
    }

    /** A settlement's own line in {@code info} carries its resources, so one command shows them. */
    @Test
    void theSettlementInfoLineCarriesTheResourceSummary() {
        WorldSimulation simulation = grownWorld();
        simulation.creditResource(SettlementId.of(1L), ResourceKind.TIMBER, 12L);

        String info = String.join("\n", SimulationCommands.inspectLines(simulation, SettlementId.of(1L)));

        assertTrue(info.contains("resources: 12 timber (recorded)"), info);
    }

    /**
     * A source carrying exactly one permission set and nothing else: no world, no server, no
     * entity. Only {@code permissions()} is ever read, and only by the requirement predicate.
     */
    private static CommandSourceStack sourceWith(PermissionSet permissions) {
        return new CommandSourceStack(null, Vec3.ZERO, Vec2.ZERO, null, permissions,
                "test", Component.literal("test"), null, null);
    }
}
