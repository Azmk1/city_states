package com.citystates.neoforge;

import com.citystates.simulation.WorldDimension;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.building.Building;
import com.citystates.simulation.building.BuildingType;
import com.citystates.simulation.building.Construction;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonLocation;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestInstance;
import net.minecraft.gametest.framework.TestData;
import net.minecraft.gametest.framework.TestEnvironmentDefinition;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;

/** The live adapter seam from persistent AT_HOME location to a real entity position. */
@EventBusSubscriber(modid = CityStatesMod.MOD_ID)
final class PersonLocationGameTest {

    private static final Identifier ENVIRONMENT = Identifier.fromNamespaceAndPath(
            CityStatesMod.MOD_ID, "person_location_environment");
    private static final Identifier STRUCTURE =
            Identifier.fromNamespaceAndPath(CityStatesMod.MOD_ID, "person_location");
    private static final Identifier TEST =
            Identifier.fromNamespaceAndPath(CityStatesMod.MOD_ID, "person_home_anchor_materialization");
    private static final BlockPos LOCAL_HOME = new BlockPos(8, 2, 8);
    private static final BlockPos LOCAL_SETTLEMENT = new BlockPos(0, 2, 0);
    private static final int UNLOADED_OFFSET = 100_000;

    private PersonLocationGameTest() {
    }

    @SubscribeEvent
    static void register(RegisterGameTestsEvent event) {
        Holder<TestEnvironmentDefinition<?>> environment = event.registerEnvironment(ENVIRONMENT);
        event.registerTest(TEST, new PersonLocationInstance(
                new TestData<Holder<TestEnvironmentDefinition<?>>>(environment, STRUCTURE, 40, 0, true)));
    }

    private static final class PersonLocationInstance extends GameTestInstance {
        private static final MapCodec<PersonLocationInstance> CODEC = RecordCodecBuilder.mapCodec(instance ->
                instance.group(TestData.CODEC.forGetter(PersonLocationInstance::info))
                        .apply(instance, PersonLocationInstance::new));

        private PersonLocationInstance(TestData<Holder<TestEnvironmentDefinition<?>>> info) {
            super(info);
        }

        @Override
        public void run(GameTestHelper helper) {
            ServerLevel level = helper.getLevel();
            ServerSimulation active = ServerSimulation.of(level.getServer());
            if (active == null) {
                throw new IllegalStateException("City States simulation is not running");
            }
            WorldSimulation simulation = active.simulation();
            BlockPos settlementPosition = helper.absolutePos(LOCAL_SETTLEMENT);
            BlockPos homePosition = helper.absolutePos(LOCAL_HOME);
            WorldDimension dimension = WorldDimension.of(level.dimension().identifier().toString());
            WorldPosition settlementAnchor = new WorldPosition(dimension,
                    settlementPosition.getX(), settlementPosition.getZ());
            WorldPosition homeAnchor = new WorldPosition(dimension,
                    homePosition.getX(), homePosition.getZ());

            var settlement = simulation.foundSettlement("Semantic Location GameTest", settlementAnchor);
            Person person = simulation.createPerson("Home Resident", settlement.id());
            Household household = simulation.createHousehold(settlement.id());
            simulation.addHouseholdMember(household.id(), person.id());
            Building home = simulation.createBuilding(BuildingType.HALL, settlement.id(), homeAnchor,
                    homePosition.getY());
            simulation.assignHouseholdHome(household.id(), home.id());
            simulation.buildings().advanceConstruction(Construction.DEFAULT_REQUIRED_WORK);
            simulation.placePersonAtHome(person.id(), household.id());
            // The place operation committed a new record, and the adapter seam is given the
            // current ordered-person snapshot rather than the copy createPerson returned.
            Person resident = simulation.persons().find(person.id()).orElseThrow();

            if (!simulation.locationAnchor(person.id()).orElseThrow().equals(homeAnchor)) {
                throw new IllegalStateException("AT_HOME did not resolve to the home's logical anchor");
            }
            if (!simulation.materializationAnchor(person.id()).orElseThrow().equals(homeAnchor)) {
                throw new IllegalStateException("a complete unprojected home was not materializable by anchor");
            }
            if (simulation.locationAnchor(person.id()).orElseThrow().equals(settlementAnchor)) {
                throw new IllegalStateException("the person's anchor incorrectly remained the settlement anchor");
            }

            Optional<BlockPos> readyHomePosition = PersonInterest.readySurfacePosition(level, homeAnchor);
            if (readyHomePosition.isEmpty()) {
                throw new IllegalStateException("the loaded home anchor did not resolve to a safe surface");
            }
            if (!active.personInterest().materializeAtSemanticAnchor(active, level.getServer(), resident)) {
                throw new IllegalStateException("the person-interest adapter did not materialize the ready home");
            }
            PersonProjector.MaterializationResult projection = active.personProjector()
                    .loadedProjection(level.getServer(), person.id())
                    .map(entity -> new PersonProjector.MaterializationResult(
                            simulation.persons().find(person.id()).orElseThrow(), entity, false))
                    .orElseThrow(() -> new IllegalStateException("semantic anchor produced no person entity"));
            assertClose(projection.entity().getX(), homePosition.getX() + 0.5,
                    "the entity X coordinate must derive from the home anchor");
            assertClose(projection.entity().getY(), readyHomePosition.orElseThrow().getY(),
                    "the entity Y coordinate must come from the adapter's loaded heightmap");
            assertClose(projection.entity().getZ(), homePosition.getZ() + 0.5,
                    "the entity Z coordinate must derive from the home anchor");
            PersonLocation semanticLocation = simulation.locationOf(person.id()).orElseThrow();
            if (!projection.person().location().equals(semanticLocation)) {
                throw new IllegalStateException("materialization rewrote semantic location");
            }

            active.personProjector().dematerialize(active, level.getServer(), person.id());
            Person abstractAgain = simulation.persons().find(person.id()).orElseThrow();
            if (!abstractAgain.location().equals(semanticLocation)) {
                throw new IllegalStateException("dematerialization rewrote semantic location");
            }

            WorldPosition farHomeAnchor = new WorldPosition(dimension,
                    homeAnchor.x() + UNLOADED_OFFSET, homeAnchor.z());
            Person farResident = simulation.createPerson("Far Resident", settlement.id());
            Household farHousehold = simulation.createHousehold(settlement.id());
            simulation.addHouseholdMember(farHousehold.id(), farResident.id());
            Building farHome = simulation.createBuilding(BuildingType.HALL, settlement.id(), farHomeAnchor,
                    homePosition.getY());
            simulation.assignHouseholdHome(farHousehold.id(), farHome.id());
            simulation.buildings().advanceConstruction(Construction.DEFAULT_REQUIRED_WORK);
            simulation.placePersonAtHome(farResident.id(), farHousehold.id());
            BlockPos farPhysicalAnchor = new BlockPos(farHomeAnchor.x(), homePosition.getY(), farHomeAnchor.z());
            if (level.isLoaded(farPhysicalAnchor)) {
                throw new IllegalStateException("the far home test chunk unexpectedly started loaded");
            }
            if (PersonInterest.readySurfacePosition(level, farHomeAnchor).isPresent()) {
                throw new IllegalStateException("an unloaded semantic home unexpectedly resolved physically");
            }
            if (level.isLoaded(farPhysicalAnchor)) {
                throw new IllegalStateException("resolving an unloaded home force-loaded its chunk");
            }
            if (!simulation.locationOf(farResident.id()).orElseThrow()
                    .equals(PersonLocation.atHome(farHousehold.id()))) {
                throw new IllegalStateException("an unloaded projection changed the far resident's location");
            }

            BlockPos obstructedAnchor = new BlockPos(homePosition.getX() + 4,
                    homePosition.getY(), homePosition.getZ());
            WorldPosition obstructedWorldAnchor = new WorldPosition(dimension,
                    obstructedAnchor.getX(), obstructedAnchor.getZ());
            Person obstructedResident = simulation.createPerson("Obstructed Resident", settlement.id());
            Household obstructedHousehold = simulation.createHousehold(settlement.id());
            simulation.addHouseholdMember(obstructedHousehold.id(), obstructedResident.id());
            Building obstructedHome = simulation.createBuilding(BuildingType.HALL, settlement.id(),
                    obstructedWorldAnchor, obstructedAnchor.getY());
            simulation.assignHouseholdHome(obstructedHousehold.id(), obstructedHome.id());
            simulation.buildings().advanceConstruction(Construction.DEFAULT_REQUIRED_WORK);
            simulation.placePersonAtHome(obstructedResident.id(), obstructedHousehold.id());
            BlockPos blockedPosition = PersonInterest.readySurfacePosition(level, obstructedWorldAnchor)
                    .orElseThrow(() -> new IllegalStateException("the obstruction test anchor is not loaded"));
            level.setBlock(blockedPosition, Blocks.STONE.defaultBlockState(), 3);
            PersonLocation obstructedLocation = simulation.locationOf(obstructedResident.id()).orElseThrow();
            try {
                active.personProjector().materialize(active, level, blockedPosition, obstructedResident.id());
                throw new IllegalStateException("an obstructed physical placement unexpectedly succeeded");
            } catch (IllegalStateException expected) {
                if (!expected.getMessage().contains("obstructed")) {
                    throw expected;
                }
            }
            Person remainsAbstract = simulation.persons().find(obstructedResident.id()).orElseThrow();
            if (!remainsAbstract.alive() || remainsAbstract.projectionActive()
                    || !remainsAbstract.location().equals(obstructedLocation)) {
                throw new IllegalStateException("obstructed placement changed semantic or life state");
            }
            helper.succeed();
        }

        private static void assertClose(double actual, double expected, String message) {
            if (Math.abs(actual - expected) > 0.01) {
                throw new IllegalStateException(message + ": expected " + expected + " but was " + actual);
            }
        }

        @Override
        public MapCodec<PersonLocationInstance> codec() {
            return CODEC;
        }

        @Override
        protected MutableComponent typeDescription() {
            return Component.literal("person materializes at semantic home anchor");
        }
    }
}
