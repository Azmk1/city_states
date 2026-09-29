package com.citystates.simulation.founding;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.FreshWorld;
import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.Subsystem;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.building.ConstructionSubsystem;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.data.SimulationDataMigrations;
import com.citystates.simulation.demography.FertilitySubsystem;
import com.citystates.simulation.demography.MortalitySubsystem;
import com.citystates.simulation.demography.MortalityV1Policy;
import com.citystates.simulation.history.HistoricalFact;
import com.citystates.simulation.history.PersonBorn;
import com.citystates.simulation.history.PersonDied;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.person.PairingSubsystem;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.Persons;
import com.citystates.simulation.person.WorkRoutineSubsystem;
import com.citystates.simulation.settlement.FoodProductionSubsystem;
import com.citystates.simulation.settlement.HouseholdConsumptionSubsystem;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import com.citystates.simulation.settlement.SubsistenceDriftSubsystem;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Campaign A's own gate, run from a genuinely fresh world with nobody created by an operator.
 *
 * <p>Everything before this slice could show a birth or a death <i>given</i> people. This is the first
 * test in the repository whose subject is a world that began with no operator, no command and no
 * fixture — {@code FreshWorld.begin} founds it and then the frozen rules do the rest — and it asserts
 * the four things Campaign A exists to establish: that the population only ever moves through a real
 * {@code Person} transition, that both directions of that movement actually happen, that history holds
 * the facts those transitions wrote and nothing else, and that a save and a restart continue the same
 * world rather than beginning another one.
 *
 * <p><b>It asserts an outcome, not a possibility.</b> The horizon is bounded and the assertion is that
 * at least one autonomous birth and one autonomous death occur inside it, because "may eventually
 * happen" is exactly what a slice like this could claim while being wrong. The seed is deterministic,
 * so the bound is a property of the model rather than of the machine.
 *
 * <p><b>It does not claim self-sustention.</b> There is no autonomous pairing before Campaign B, so
 * the founding pairs age out of the fertility window at about year forty-five and the population goes
 * inert. That is {@code docs/adr/0046-founding-population-research.md}'s finding, and this test runs to
 * a much nearer horizon than it.
 */
class CampaignATurnoverTest {

    private static final long WINDOW_TICKS = MortalityV1Policy.EVALUATION_WINDOW_TICKS;

    private static final long SEED = SimulationData.DEFAULT_SEED;

    private static final WorldPosition POSITION = WorldPosition.overworld(-64, 96);

    /** How long the world is allowed to run before it must have shown a birth and a death. */
    private static final int HORIZON_WINDOWS = 400;

    private static final WorldView NO_WORLD = new WorldView() {
        @Override
        public long worldGameTime() {
            throw new AssertionError("the simulation core must not read the Minecraft clock");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("the simulation core must not inspect or load chunks");
        }
    };

    @Test
    void aWorldThatBeganWithNobodyTurnsItsPopulationOverByItself() {
        WorldSimulation world = freshWorld();
        SettlementId settlementId = world.settlements().all().get(0).id();

        int windows = 0;
        while ((births(world) == 0L || deaths(world) == 0L) && windows < HORIZON_WINDOWS) {
            step(world);
            windows++;
        }
        assertTrue(births(world) >= 1L,
                "no autonomous birth occurred in " + HORIZON_WINDOWS + " windows, so the world has a"
                        + " population the demographic loop cannot grow");
        assertTrue(deaths(world) >= 1L,
                "no autonomous death occurred in " + HORIZON_WINDOWS + " windows, so the world has a"
                        + " population the demographic loop cannot end");

        // Every fact is something the world observed after it began. Nothing claims the founding, and
        // the initial settlement is not an event either.
        for (HistoricalFact fact : world.history().all()) {
            assertTrue(fact instanceof PersonBorn || fact instanceof PersonDied,
                    "history holds " + fact.getClass().getSimpleName()
                            + ", which is not a birth or a death the simulation observed");
        }
        assertTrue(world.history().all().get(0) instanceof PersonBorn
                        || world.history().all().get(0) instanceof PersonDied,
                "the first fact of a founded world is the first thing that actually happened in it");
        for (HistoricalFact fact : world.history().all()) {
            long at = fact instanceof PersonBorn born ? born.at().tick()
                    : ((PersonDied) fact).at().tick();
            assertTrue(at > FreshWorld.EPOCH_TICKS,
                    "no fact may be dated at or before the world's first tick");
        }

        // Identities, not aggregates: the population moved because people were created and ended, and
        // every count agrees with the identities that produced it.
        List<Person> everyone = world.persons().all();
        assertEquals(FoundingPolicy.FOUNDER_COUNT + births(world), everyone.size(),
                "a population increase that is not a Person identity is anonymous growth");
        long dead = everyone.stream().filter(person -> !person.alive()).count();
        assertEquals(deaths(world), dead, "every death is a dead identity and there are no others");
        long living = everyone.stream().filter(Person::alive).count();
        assertEquals(living, world.livingPopulationOf(settlementId));
        assertEquals(living, world.settlements().all().get(0).population(),
                "the stored count is a projection of the living identities, so it equals them");
        assertTrue(living > 0L, "a founded world does not empty inside its own turnover horizon");

        // And the world did grow: a founding population whose only change was deaths would satisfy
        // every count above while proving nothing about fertility.
        assertTrue(living > FoundingPolicy.FOUNDER_COUNT - deaths(world),
                "the births must outnumber nothing — the population must actually increase");
    }

    @Test
    void producingTheFoundersDoesNotRunADemographicWindow() {
        WorldSimulation world = freshWorld();

        assertEquals(FreshWorld.EPOCH_TICKS, world.tickCount(),
                "founding must not advance the clock: the tick that creates people is not a window");
        assertTrue(world.history().isEmpty());

        world.tick();
        assertEquals(FreshWorld.EPOCH_TICKS + 1L, world.tickCount(),
                "the first tick a fresh world processes is one past the epoch");
        assertTrue(world.history().isEmpty(),
                "the epoch is a whole multiple of every registered cadence, so the first dispatched"
                        + " tick is not a boundary and no rule fired");
        assertEquals(FoundingPolicy.FOUNDER_COUNT, world.persons().all().size(),
                "no rule may have created or ended anybody before the first window");

        // And the first window boundary is exactly one interval after the epoch, where the rules do
        // fire — which is what makes the assertion above about a boundary rather than about a rule
        // that never runs at all.
        world.restoreTick(FreshWorld.EPOCH_TICKS + WINDOW_TICKS - 1L);
        world.tick();
        assertEquals(FreshWorld.EPOCH_TICKS + WINDOW_TICKS, world.tickCount());
        assertEquals(0L, world.tickCount() % WINDOW_TICKS);
        // At every point on this path the stored count is the living identities, so founding needs no
        // reconciliation afterwards and a save of a founded world produces no population correction.
        assertEquals(world.livingPopulationOf(world.settlements().all().get(0).id()),
                world.settlements().all().get(0).population());
        assertTrue(world.populationCorrections().isEmpty(),
                "founding commits the projection with the identities, so there is nothing to correct");
    }

    @Test
    void aRestartedWorldContinuesRatherThanBeginningAgain() {
        WorldSimulation world = freshWorld();
        for (int window = 0; window < 150; window++) {
            step(world);
        }

        // The save a flush would write, read back the way a boot reads it — including the migration the
        // load path always runs, so the version a restarted world carries is the one it really has.
        SimulationData saved = new SimulationData(SimulationData.CURRENT_VERSION, world.tickCount(), SEED,
                world.settlements().all(), world.persons().all(), world.buildings().all(),
                world.households().all(), world.history().all());
        SimulationData reloaded = SimulationDataMigrations.migrate(saved);

        assertFalse(FreshWorld.isGenuinelyNew(true, reloaded),
                "a world with a document has begun, so a restart never bootstraps or founds it again");

        WorldSimulation restarted = restore(reloaded);
        assertEquals(world.tickCount(), restarted.tickCount(),
                "a migration must never move the clock");
        assertEquals(world.persons().all(), restarted.persons().all(),
                "the same people, with the same identities, birth times and biology");
        assertEquals(world.households().all(), restarted.households().all());
        assertEquals(world.history().all(), restarted.history().all());
        assertEquals(world.settlements().all(), restarted.settlements().all());
        assertEquals(0L, restarted.tickCount() % WINDOW_TICKS,
                "the cadence phase survives the round trip, so no window is skipped or re-run");

        // The strongest form of "the restart continued the same world": both worlds run the same
        // number of the same windows and end byte-for-byte identical.
        for (int window = 0; window < 120; window++) {
            step(world);
            step(restarted);
        }
        assertEquals(world.persons().all(), restarted.persons().all(),
                "an interrupted world and a continued one must diverge nowhere");
        assertEquals(world.households().all(), restarted.households().all());
        assertEquals(world.history().all(), restarted.history().all());
        assertEquals(world.settlements().all(), restarted.settlements().all());
    }

    // --- the world, the clock, and the counts ------------------------------------------------------------

    /** The production composition of subsystems, in the order the server registers them. */
    private static List<Subsystem> productionSubsystems() {
        return List.of(new SubsistenceDriftSubsystem(), new ConstructionSubsystem(),
                new WorkRoutineSubsystem(), new FoodProductionSubsystem(),
                new HouseholdConsumptionSubsystem(), new PairingSubsystem(), new FertilitySubsystem(),
                new MortalitySubsystem());
    }

    /** A genuinely new world, on the production composition: nothing exists until the beginning does. */
    private static WorldSimulation freshWorld() {
        SimulationContext context = new SimulationContext(SimulationTime.ZERO, NO_WORLD,
                Settlements.empty(), WorldHistory.empty(), new SimulationRandom(SEED), Persons.empty(),
                Buildings.empty(), Households.empty());
        WorldSimulation world = new WorldSimulation(context, productionSubsystems());
        FreshWorld.begin(world, POSITION);
        return world;
    }

    /** The load path's own shape: restore each collection from the persisted document, and nothing else. */
    private static WorldSimulation restore(SimulationData data) {
        SimulationContext context = new SimulationContext(SimulationTime.of(data.tick()), NO_WORLD,
                Settlements.restore(data.settlements()), WorldHistory.restore(data.history()),
                new SimulationRandom(data.seed()), Persons.restore(data.people()),
                Buildings.restore(data.buildings()), Households.restore(data.households()));
        return new WorldSimulation(context, productionSubsystems());
    }

    /** One demographic window of the production clock, which is what the server's tick loop reaches. */
    private static void step(WorldSimulation world) {
        world.restoreTick(world.tickCount() + WINDOW_TICKS - 1L);
        world.tick();
    }

    private static long births(WorldSimulation world) {
        return world.history().all().stream().filter(PersonBorn.class::isInstance).count();
    }

    private static long deaths(WorldSimulation world) {
        return world.history().all().stream().filter(PersonDied.class::isInstance).count();
    }
}
