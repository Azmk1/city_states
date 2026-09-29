package com.citystates.simulation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.data.SimulationDataMigrations;
import com.citystates.simulation.demography.FertilityV1Policy;
import com.citystates.simulation.demography.MortalityV1Policy;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.person.HumanTime;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * How a world begins, and the one thing that must never happen twice.
 *
 * <p>These are the edges of A6.3's guarantee: the epoch is a derived number rather than a literal, a
 * legacy world that happens to be empty is never mistaken for a new one, and the first tick a fresh
 * world processes is not a demographic boundary. See {@code docs/adr/0048-fresh-world-bootstrap.md}.
 */
class FreshWorldTest {

    private static final WorldPosition ANCHOR = WorldPosition.overworld(64, -32);

    // --- the epoch, as relationships and not as a number -----------------------------------------

    /**
     * The epoch is a whole number of days and a whole number of the windows both demographic rules
     * fire on.
     *
     * <p>This is the property A6.1 chose the number for: both rules dispatch on
     * {@code currentTick % intervalTicks() == 0}, so an epoch that is not a multiple of the window
     * would leave a new world's first mortality window part-way through a month, permanently and
     * invisibly.
     */
    @Test
    void theEpochIsAWholeNumberOfDemographicWindows() {
        assertEquals(0L, FreshWorld.EPOCH_TICKS % SimulationTime.TICKS_PER_DAY,
                "an epoch that is not a whole number of days would put a fresh world's first daily "
                        + "boundary part-way through a day");
        assertEquals(0L, FreshWorld.EPOCH_TICKS % FertilityV1Policy.EVALUATION_WINDOW_TICKS,
                "fertility dispatches on a modulus, so the epoch must be a multiple of its window");
        assertEquals(0L, FreshWorld.EPOCH_TICKS % MortalityV1Policy.EVALUATION_WINDOW_TICKS,
                "and mortality must agree, or the two rules would reach their first boundary at "
                        + "different ticks forever");
    }

    /**
     * The two demographic rules share one window length, which is what makes deriving the epoch from
     * either of them honest.
     *
     * <p>This is asserted rather than assumed. If the two ever diverge, the epoch silently satisfies
     * one rule and straddles the other, and the right answer is to revisit the epoch — not to keep a
     * derivation that only one half of the code agrees with.
     */
    @Test
    void bothDemographicRulesFireOnTheWindowTheEpochIsDerivedFrom() {
        assertEquals(FertilityV1Policy.EVALUATION_WINDOW_TICKS,
                MortalityV1Policy.EVALUATION_WINDOW_TICKS,
                "the epoch is derived from fertility's window and asserted against mortality's; the "
                        + "derivation is only sound while they are the same cadence rule");
        assertEquals(FreshWorld.DEMOGRAPHIC_WINDOW_DAYS, FertilityV1Policy.EVALUATION_WINDOW_DAYS);
    }

    /**
     * The epoch is the smallest whole window that contains the oldest age A6.1 authorised — large
     * enough and not larger.
     */
    @Test
    void theEpochIsTheSmallestWholeWindowThatHoldsTheOldestFounder() {
        long required = HumanTime.TICKS_PER_YEAR * FreshWorld.MAX_FOUNDING_AGE_YEARS;

        assertTrue(FreshWorld.EPOCH_TICKS >= required,
                "an epoch shorter than the oldest founder's life would need a birth before the world");
        assertTrue(FreshWorld.EPOCH_TICKS - FertilityV1Policy.EVALUATION_WINDOW_TICKS < required,
                "and one whole window less would not, so the epoch is the smallest such value rather "
                        + "than a round number chosen for comfort");
    }

    /** The derived number is the one A6.1 recorded, so the derivation and the document agree. */
    @Test
    void itIsTheDocumentedEpoch() {
        assertEquals(974L, FreshWorld.EPOCH_WINDOWS, "974 whole 30-day windows");
        assertEquals(701_280_000L, FreshWorld.EPOCH_TICKS);
        assertEquals(SimulationTime.of(701_280_000L), FreshWorld.epoch());
        assertTrue(FreshWorld.EPOCH_TICKS > 0L, "the whole point is that it is not zero");
        assertNotEquals(SimulationTime.ZERO, FreshWorld.epoch());
    }

    /**
     * Every age the founding model authorises can be represented as a birth time at the epoch, and
     * the proof is that {@link SimulationTime} accepts each one.
     *
     * <p>A negative tick is refused by the record itself, so constructing these is the assertion:
     * there is no clamp, no second age field and no unknown age here.
     */
    @Test
    void everyAuthorisedFoundingAgeHasANonNegativeBirthTime() {
        for (long age = 0L; age <= FreshWorld.MAX_FOUNDING_AGE_YEARS; age++) {
            long birthAt = FreshWorld.EPOCH_TICKS - age * HumanTime.TICKS_PER_YEAR;

            assertTrue(birthAt >= 0L, "a founder aged " + age + " would need a birth before the world");
            assertEquals(birthAt, SimulationTime.of(birthAt).tick());
        }
    }

    // --- the discriminator, and the law it exists to hold -----------------------------------------

    /** A world with no document at all and nothing in it is genuinely new. */
    @Test
    void anUnrecordedEmptyWorldIsGenuinelyNew() {
        assertTrue(FreshWorld.isGenuinelyNew(false, SimulationData.fresh()));
    }

    /**
     * <b>The mandatory falsification.</b> A legacy schema-22 world holding nobody is not a fresh
     * world, and it is still not one after it has been migrated, saved and restarted.
     *
     * <p>The two restarts are the same call with different arguments, which is the whole finding:
     * after the first migrated save the world is a <i>current-schema</i> empty world, and only the
     * record of its existence — the document — separates it from a world that has never begun. A
     * stamp-only discriminator cannot tell these apart, because both carry the current version.
     */
    @Test
    void aLegacyEmptyWorldIsNeverFreshAndStaysNotFreshAfterMigration() {
        SimulationData legacyEmpty = new SimulationData(22, 0L, SimulationData.DEFAULT_SEED,
                List.of(), List.of(), List.of(), List.of(), List.of());

        assertFalse(FreshWorld.isGenuinelyNew(true, legacyEmpty),
                "a schema 22 world with nobody in it is by content identical to a fresh one, and by "
                        + "record it is a world that exists");

        SimulationData migrated = SimulationDataMigrations.migrate(legacyEmpty);

        assertTrue(migrated.isCurrent(), "the first restart stamps it to the current schema");
        assertFalse(FreshWorld.isGenuinelyNew(true, migrated),
                "and the second restart is a current-schema empty world, which must still not be "
                        + "mistaken for a brand new simulation");
        assertFalse(FreshWorld.isGenuinelyNew(true, SimulationData.fresh()),
                "nor is a fresh document on disk a new world: the document is the record that the "
                        + "world began");
    }

    /**
     * The other direction fails closed: a state that holds content is never new, whatever the answer
     * about a document.
     *
     * <p>This is the guard against bootstrapping a world from a failed read. The read path falls back
     * to an empty fresh document, but nothing here may treat content as absent, and a bootstrap that
     * decided from the contents alone would be exactly the guard A6.1 falsified.
     */
    @Test
    void aStateThatHoldsAnythingIsNeverGenuinelyNew() {
        Settlement town = new Settlement(SettlementId.of(1L), "Aquileia", SimulationTime.of(1200L),
                ANCHOR);
        SimulationData populated = new SimulationData(SimulationData.CURRENT_VERSION, 4800L,
                SimulationData.DEFAULT_SEED, List.of(town), List.of(), List.of(), List.of(), List.of());

        assertFalse(FreshWorld.isGenuinelyNew(false, populated),
                "a settlement and a moved clock are not a new world, however the document question "
                        + "is answered");
    }

    // --- the bootstrap itself ---------------------------------------------------------------------

    /**
     * A bootstrap gives the world the epoch and exactly one settlement, and nothing else at all.
     *
     * <p>Every negative assertion here is load-bearing. No people, so A6.3 does not implement A6.4's
     * population; no history, so a world's initial state is not reported as an event it observed; no
     * name, so the model does not invent canonical truth about a place it has no name for.
     */
    @Test
    void bootstrapGivesANewWorldItsEpochAndItsHostSettlement() {
        WorldSimulation world = emptyWorld();

        Settlement settlement = FreshWorld.bootstrap(world, ANCHOR);

        assertEquals(FreshWorld.EPOCH_TICKS, world.tickCount(),
                "a fresh world begins at the epoch, and the clock is what the bootstrap establishes");
        assertEquals(1, world.settlements().size(),
                "a world begins with the one settlement A6.4 needs to host a founding population");
        assertEquals(settlement, world.settlements().all().get(0));
        assertEquals(SettlementId.of(1L), settlement.id(),
                "allocated by max(existing) + 1 over an empty world, not hardcoded to 1");
        assertEquals(FreshWorld.epoch(), settlement.foundedAt(),
                "the settlement is as old as the record it begins");
        assertEquals(ANCHOR, settlement.location(), "and stands where its caller said it does");
        assertTrue(settlement.name().isEmpty(),
                "the model has no name for the place a world begins in, and does not manufacture one");
        assertEquals(0L, settlement.population(),
                "the population is a projection of identities, and there are none");
        assertTrue(world.persons().isEmpty(), "A6.3 creates no people");
        assertTrue(world.history().all().isEmpty(),
                "and records no fact: an initial state is not an event the world witnessed");
    }

    /** The id comes from the ordinary allocator, so the next settlement follows it. */
    @Test
    void theNextSettlementIsAllocatedByTheOrdinaryLaw() {
        WorldSimulation world = emptyWorld();
        FreshWorld.bootstrap(world, ANCHOR);

        Settlement second = world.foundSettlement("Verona", WorldPosition.overworld(0, 0));

        assertEquals(SettlementId.of(2L), second.id(),
                "there is one settlement identity mechanism and the bootstrap used it");
        assertEquals(2, world.settlements().size());
        assertEquals(1, world.history().all().size(),
                "and the observed founding is the one that recorded a fact, not the bootstrap");
    }

    /** A world that exists is not initialized: bootstrap is not a repair. */
    @Test
    void bootstrapRefusesAWorldThatAlreadyHoldsASettlement() {
        WorldSimulation world = emptyWorld();
        world.foundSettlement("Aquileia", ANCHOR);

        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> FreshWorld.bootstrap(world, ANCHOR));

        assertEquals(1, world.settlements().size(), "and the refusal changed nothing");
        assertEquals(0L, world.tickCount(), "including the clock");
        assertTrue(thrown.getMessage().contains("settlement"), thrown.getMessage());
    }

    /** A world whose clock has moved has begun, whatever else is in it. */
    @Test
    void bootstrapRefusesAWorldWhoseClockHasAlreadyMoved() {
        WorldSimulation world = emptyWorld();
        world.restoreTick(1200L);

        assertThrows(IllegalStateException.class, () -> FreshWorld.bootstrap(world, ANCHOR));

        assertEquals(1200L, world.tickCount(), "and it did not move the clock back to the epoch");
        assertTrue(world.settlements().isEmpty(), "nor did it create anything");
    }

    // --- the cadence a fresh world starts on ------------------------------------------------------

    /**
     * <b>The first tick a fresh world processes is not a demographic boundary.</b>
     *
     * <p>{@code WorldSimulation.tick()} advances the clock and <i>then</i> dispatches on the new
     * value, and the epoch is itself a multiple of the window. So the first processed tick is the
     * boundary plus one, the first boundary a fresh world reaches is one whole window later, and
     * A6.4's founders — whenever it creates them — get a full window before their first fertility or
     * mortality opportunity. Nothing special-cases the subsystems to achieve this: the recorder here
     * declares the same cadence the demographic rules do and observes exactly what they would.
     */
    @Test
    void theFirstTickIsNotADemographicBoundarySoNoRuleFiresImmediately() {
        List<Long> dispatched = new ArrayList<>();
        WorldSimulation world = new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, NO_WORLD, Settlements.empty(),
                        WorldHistory.empty()),
                List.of(windowRecorder(dispatched)));
        FreshWorld.bootstrap(world, ANCHOR);

        world.tick();

        assertEquals(FreshWorld.EPOCH_TICKS + 1L, world.tickCount());
        assertTrue(dispatched.isEmpty(),
                "a rule on the 30-day window must not fire on the tick after the world begins");
        assertEquals(1L, world.tickCount() - FreshWorld.EPOCH_TICKS,
                "and the epoch itself is never processed: the clock advances before a tick is "
                        + "dispatched, so the first tick a fresh world runs is the boundary plus one");

        for (long tick = FreshWorld.EPOCH_TICKS + 1L;
                tick < FreshWorld.EPOCH_TICKS + FertilityV1Policy.EVALUATION_WINDOW_TICKS - 1L;
                tick++) {
            world.tick();
        }
        assertEquals(FreshWorld.EPOCH_TICKS + FertilityV1Policy.EVALUATION_WINDOW_TICKS - 1L,
                world.tickCount());
        assertTrue(dispatched.isEmpty(), "and not on any tick inside the first window either");

        world.tick();

        assertEquals(List.of(FreshWorld.EPOCH_TICKS + FertilityV1Policy.EVALUATION_WINDOW_TICKS),
                dispatched, "the first window boundary is reached one whole window after the epoch");
    }

    // --- fixtures ---------------------------------------------------------------------------------

    private static WorldSimulation emptyWorld() {
        return new WorldSimulation(new SimulationContext(SimulationTime.ZERO, NO_WORLD,
                Settlements.empty(), WorldHistory.empty()), List.of());
    }

    /** A subsystem on the demographic window's cadence, recording the ticks it is dispatched on. */
    private static Subsystem windowRecorder(List<Long> dispatched) {
        return new Subsystem() {
            @Override
            public String id() {
                return "window-recorder";
            }

            @Override
            public long intervalTicks() {
                return FertilityV1Policy.EVALUATION_WINDOW_TICKS;
            }

            @Override
            public void tick(SimulationContext context) {
                dispatched.add(context.time().tick());
            }
        };
    }

    /** A stand-in world. Nothing in the core should need more than this to be tested. */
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
}
