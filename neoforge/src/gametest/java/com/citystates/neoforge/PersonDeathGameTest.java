package com.citystates.neoforge;

import java.util.Optional;
import com.citystates.simulation.WorldDimension;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.history.PersonDied;
import com.citystates.simulation.person.Person;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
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
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;

/** One in-game test for the physical person-death to logical-death boundary. */
@EventBusSubscriber(modid = CityStatesMod.MOD_ID)
final class PersonDeathGameTest {

    private static final Identifier ENVIRONMENT =
            Identifier.fromNamespaceAndPath(CityStatesMod.MOD_ID, "person_projection_death_environment");
    private static final Identifier STRUCTURE =
            Identifier.fromNamespaceAndPath(CityStatesMod.MOD_ID, "person_projection_death");
    private static final Identifier TEST =
            Identifier.fromNamespaceAndPath(CityStatesMod.MOD_ID, "person_projection_death");

    private PersonDeathGameTest() {
    }

    @SubscribeEvent
    static void register(RegisterGameTestsEvent event) {
        Holder<TestEnvironmentDefinition<?>> environment = event.registerEnvironment(ENVIRONMENT);
        event.registerTest(TEST, new PersonDeathInstance(new TestData<Holder<TestEnvironmentDefinition<?>>>(
                environment, STRUCTURE, 40, 0, true)));
    }

    private static final class PersonDeathInstance extends GameTestInstance {
        private static final MapCodec<PersonDeathInstance> CODEC = RecordCodecBuilder.mapCodec(instance ->
                instance.group(TestData.CODEC.forGetter(PersonDeathInstance::info))
                        .apply(instance, PersonDeathInstance::new));

        private PersonDeathInstance(TestData<Holder<TestEnvironmentDefinition<?>>> info) {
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
            BlockPos position = helper.absolutePos(new BlockPos(1, 2, 3));
            WorldPosition anchor = new WorldPosition(
                    WorldDimension.of(level.dimension().identifier().toString()), position.getX(), position.getZ());
            var settlement = simulation.foundSettlement("GameTest Aquileia", anchor);
            Person target = simulation.createPerson("Lucia", settlement.id(), Optional.empty());
            Person bystander = simulation.createPerson("Ravenna", settlement.id(), Optional.empty());
            PersonProjector.MaterializationResult projection =
                    active.personProjector().materialize(active, level, position, target.id());

            projection.entity().kill(level);

            helper.succeedWhen(() -> {
                Person dead = simulation.persons().find(target.id()).orElseThrow();
                if (dead.alive() || dead.projectionActive()) {
                    throw new IllegalStateException("physical death did not close the logical projection");
                }
                if (!simulation.persons().find(bystander.id()).orElseThrow().alive()) {
                    throw new IllegalStateException("death affected the wrong logical person");
                }
                if (simulation.history().all().stream().filter(PersonDied.class::isInstance).count() != 1L) {
                    throw new IllegalStateException("the physical death did not record exactly one logical fact");
                }
                if (simulation.recordPersonDeath(target.id(), projection.person().projectionEpoch())) {
                    throw new IllegalStateException("a duplicate logical death notification was not harmless");
                }
                try {
                    simulation.materializePerson(target.id());
                    throw new IllegalStateException("a dead logical person rematerialized");
                } catch (IllegalStateException expected) {
                    // Expected: the retained historical identity can never project again.
                }
            });
        }

        @Override
        public MapCodec<PersonDeathInstance> codec() {
            return CODEC;
        }

        @Override
        protected MutableComponent typeDescription() {
            return Component.literal("person projection death");
        }
    }
}
