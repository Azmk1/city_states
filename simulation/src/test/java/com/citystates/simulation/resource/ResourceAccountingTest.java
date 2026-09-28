package com.citystates.simulation.resource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.building.Building;
import com.citystates.simulation.building.BuildingType;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.person.Occupation;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.Persons;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import com.citystates.simulation.settlement.SubsistenceDriftSubsystem;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Resource accounting as the world offers it: the three operations, their refusals, and the claim
 * the whole slice exists to make — that a settlement's resources are its own, and that they need
 * nothing from the game to be right.
 *
 * <p>The world here is a {@link WorldView} that throws from both of its methods. Nothing in this
 * file can therefore be quietly reading a clock, inspecting a chunk or loading one: a ledger that
 * did would fail the test rather than pass it on a machine with a world present.
 */
class ResourceAccountingTest {

    private static final long SEED = 0x5EED_0001L;
    private static final WorldPosition ANCHOR = WorldPosition.overworld(120, -40);

    /**
     * A world that cannot be asked anything.
     *
     * <p>Both methods throw, which is the strongest possible statement that a resource operation
     * consults no world at all. There is no "returns false" fallback that a buggy implementation
     * might survive, and no chunk coordinate the model could quietly ask about.
     */
    private static final WorldView UNREADABLE_WORLD = new WorldView() {
        @Override
        public long worldGameTime() {
            throw new AssertionError("resource accounting must not read the Minecraft clock");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("resource accounting must not inspect or load chunks");
        }
    };

    // ----------------------------------------------------------------------------------------
    // The operations
    // ----------------------------------------------------------------------------------------

    @Test
    void aFoundedSettlementHoldsNothing() {
        WorldSimulation world = emptyWorld();
        Settlement founded = world.foundSettlement("Aquileia", ANCHOR);

        assertTrue(founded.resources().isEmpty(), "a settlement is founded with no stockpile");
        assertEquals(0L, world.resourceQuantity(founded.id(), ResourceKind.FOOD));
        assertEquals(0L, world.resourceQuantity(founded.id(), ResourceKind.TIMBER));
        assertEquals(Optional.of(ResourceLedger.EMPTY), world.resourcesOf(founded.id()));
    }

    @Test
    void creditAndDebitMoveTheQuantityByExactlyTheAmount() {
        WorldSimulation world = emptyWorld();
        SettlementId id = world.foundSettlement("Aquileia", ANCHOR).id();

        world.creditResource(id, ResourceKind.FOOD, 250L);
        assertEquals(250L, world.resourceQuantity(id, ResourceKind.FOOD));

        world.debitResource(id, ResourceKind.FOOD, 100L);
        assertEquals(150L, world.resourceQuantity(id, ResourceKind.FOOD));

        // The two kinds are independent: a ledger is a set, not one number.
        world.creditResource(id, ResourceKind.TIMBER, 3L);
        assertEquals(150L, world.resourceQuantity(id, ResourceKind.FOOD));
        assertEquals(3L, world.resourceQuantity(id, ResourceKind.TIMBER));
    }

    @Test
    void anOverdraftIsRefusedAndLeavesTheLedgerExactlyAsItWas() {
        WorldSimulation world = emptyWorld();
        SettlementId id = world.foundSettlement("Aquileia", ANCHOR).id();
        world.creditResource(id, ResourceKind.FOOD, 10L);
        Settlement before = world.settlements().find(id).orElseThrow();

        assertThrows(IllegalArgumentException.class,
                () -> world.debitResource(id, ResourceKind.FOOD, 11L));

        assertEquals(before, world.settlements().find(id).orElseThrow(),
                "a refused operation leaves the whole record identical, not merely the number");
        assertEquals(10L, world.resourceQuantity(id, ResourceKind.FOOD));
    }

    @Test
    void anOverflowIsRefusedAndLeavesTheLedgerExactlyAsItWas() {
        WorldSimulation world = emptyWorld();
        SettlementId id = world.foundSettlement("Aquileia", ANCHOR).id();
        world.creditResource(id, ResourceKind.FOOD, Long.MAX_VALUE);
        Settlement before = world.settlements().find(id).orElseThrow();

        assertThrows(ArithmeticException.class,
                () -> world.creditResource(id, ResourceKind.FOOD, 1L));

        assertEquals(before, world.settlements().find(id).orElseThrow());
        assertEquals(Long.MAX_VALUE, world.resourceQuantity(id, ResourceKind.FOOD),
                "a quantity near the ceiling is still a quantity, never a negative one");
    }

    @Test
    void anUnknownSettlementIsRefusedByEveryOperation() {
        WorldSimulation world = emptyWorld();
        SettlementId missing = SettlementId.of(999L);

        assertThrows(IllegalArgumentException.class,
                () -> world.creditResource(missing, ResourceKind.FOOD, 1L));
        assertThrows(IllegalArgumentException.class,
                () -> world.debitResource(missing, ResourceKind.FOOD, 1L));

        // A question, though, answers zero rather than refusing: an operator's report and a stale
        // id should not crash, and no operation can be tricked by that answer into writing.
        assertEquals(0L, world.resourceQuantity(missing, ResourceKind.FOOD));
        assertEquals(Optional.empty(), world.resourcesOf(missing));
    }

    @Test
    void aMutationOfOneSettlementLeavesEveryOtherOneAlone() {
        WorldSimulation world = emptyWorld();
        Settlement first = world.foundSettlement("Aquileia", ANCHOR);
        Settlement second = world.foundSettlement("Roma", ANCHOR);
        world.creditResource(first.id(), ResourceKind.FOOD, 77L);

        assertEquals(77L, world.resourceQuantity(first.id(), ResourceKind.FOOD));
        assertEquals(0L, world.resourceQuantity(second.id(), ResourceKind.FOOD),
                "a stockpile belongs to one place and is not a world total");
    }

    // ----------------------------------------------------------------------------------------
    // The claim the slice exists to make
    // ----------------------------------------------------------------------------------------

    @Test
    void resourcesAreHeldWithNoChunkLoadedAndNoEntityInExistence() {
        // The world throws from both of its methods, so every line below runs with the strongest
        // possible statement of "nothing is loaded" available: there is nothing to ask.
        WorldSimulation world = emptyWorld();
        SettlementId id = world.foundSettlement("Aquileia", ANCHOR).id();

        world.creditResource(id, ResourceKind.FOOD, 12L);
        world.debitResource(id, ResourceKind.FOOD, 5L);
        assertEquals(7L, world.resourceQuantity(id, ResourceKind.FOOD));

        // Nobody is ever materialized in this world, and no chunk is ever resident: the quantities
        // above came from and went to the logical settlement alone.
        assertEquals(0L, world.persons().size());
    }

    @Test
    void nothingElseInTheModelTouchesResources() {
        // The invariant, stated first: a resource quantity changes when an operator or a future
        // resource system says so, and for no other reason. Every operation below is an existing
        // domain operation that moves people, capacity, membership, residence, work or occupation,
        // and the ledger is read before and after each one.
        WorldSimulation world = emptyWorld();
        SettlementId id = world.foundSettlement("Aquileia", ANCHOR).id();
        world.creditResource(id, ResourceKind.FOOD, 100L);

        Building hall = world.createBuilding(BuildingType.HALL, id, ANCHOR, 64);
        world.requestBuildingProjection(hall.id());
        Household household = world.createHousehold(id);
        Person parent = world.createPerson("Aulus", id, Optional.empty());
        Person other = world.createPerson("Berta", id, Optional.empty());
        world.addHouseholdMember(household.id(), parent.id());
        world.establishSpouse(parent.id(), other.id());
        world.assignHouseholdHome(household.id(), hall.id());
        world.assignOccupation(parent.id(), Occupation.laborer(hall.id()));

        ResourceLedger before = world.resourcesOf(id).orElseThrow();
        int factsBefore = world.history().size();

        // Every kind of change the model has for a settlement and its people, none of which is a
        // resource movement. The order respects the model's own rules: a person leaves the
        // workplace before losing the job that put them there.
        world.placePersonAtSettlement(parent.id());
        world.placePersonAtHome(parent.id(), household.id());
        world.placePersonAtWork(parent.id());
        world.placePersonAtHome(parent.id(), household.id());
        world.clearOccupation(parent.id());
        world.assignOccupation(parent.id(), Occupation.laborer(hall.id()));
        world.recordLogicalDeath(other.id());

        for (int tick = 0; tick < SimulationTime.TICKS_PER_DAY * 3; tick++) {
            world.tick();
        }

        assertEquals(before, world.resourcesOf(id).orElseThrow(),
                "three simulated days of population, drift, routine and work moved no resources");
        assertEquals(100L, world.resourceQuantity(id, ResourceKind.FOOD),
                "and the quantity is still exactly the one that was credited");
        assertEquals(factsBefore + 1, world.history().size(),
                "exactly one fact was appended, the death; a resource movement records none and"
                        + " neither does any other change here");
    }

    @Test
    void routineTransitionsRecordNoResourceFacts() {
        WorldSimulation world = emptyWorld();
        SettlementId id = world.foundSettlement("Aquileia", ANCHOR).id();
        Building hall = world.createBuilding(BuildingType.HALL, id, ANCHOR, 64);
        Household household = world.createHousehold(id);
        Person worker = world.createPerson("Aulus", id, Optional.empty());
        world.addHouseholdMember(household.id(), worker.id());
        world.assignHouseholdHome(household.id(), hall.id());
        world.assignOccupation(worker.id(), Occupation.laborer(hall.id()));
        world.creditResource(id, ResourceKind.FOOD, 5L);

        int factsBefore = world.history().size();
        for (int tick = 0; tick < SimulationTime.TICKS_PER_DAY * 3; tick++) {
            world.tick();
        }

        assertEquals(5L, world.resourceQuantity(id, ResourceKind.FOOD));
        assertEquals(factsBefore, world.history().size(),
                "a person going to work and coming home is not a historical fact about the world");
    }

    @Test
    void foodNeitherFeedsNorGrowsAnybodyAndTimeMovesNoPopulation() {
        // Named explicitly because it is the tempting next step and the one this slice refuses. A
        // settlement with no food at all is the same settlement as one holding a mountain of it:
        // subsistence capacity and the resource ledger are two unreconciled numbers, and since the
        // legacy aggregate writer was retired there is no rule at all that turns either into people.
        WorldSimulation world = emptyWorld();
        Settlement hungry = world.foundSettlement("Hungry", ANCHOR);
        Settlement stocked = world.foundSettlement("Stocked", ANCHOR);
        world.creditResource(stocked.id(), ResourceKind.FOOD, 1_000_000L);

        for (int tick = 0; tick < SimulationTime.TICKS_PER_DAY * 5; tick++) {
            world.tick();
        }

        long hungryPopulation = world.settlements().find(hungry.id()).orElseThrow().population();
        long stockedPopulation = world.settlements().find(stocked.id()).orElseThrow().population();
        assertEquals(0L, hungryPopulation,
                "a founded settlement holds nobody, and five days of food does not change that");
        assertEquals(hungryPopulation, stockedPopulation,
                "food is not a growth condition, and the two settlements stay identical");
        assertEquals(1_000_000L, world.resourceQuantity(stocked.id(), ResourceKind.FOOD),
                "nor is food spent on anything");
    }

    // ----------------------------------------------------------------------------------------
    // Ownership: the settlement record, and nothing above it
    // ----------------------------------------------------------------------------------------

    @Test
    void theLedgerIsPartOfTheSettlementRecordAndSurvivesAReload() {
        WorldSimulation world = emptyWorld();
        SettlementId id = world.foundSettlement("Aquileia", ANCHOR).id();
        world.creditResource(id, ResourceKind.FOOD, 42L);

        // The save path is the model's own: a list of the current records, rebuilt on load. If the
        // ledger were not on the record, this round trip would lose it.
        List<Settlement> saved = world.settlements().all();
        WorldSimulation reloaded = restored(saved);

        assertEquals(42L, reloaded.resourceQuantity(id, ResourceKind.FOOD));
        assertEquals(world.resourcesOf(id).orElseThrow(), reloaded.resourcesOf(id).orElseThrow());
    }

    @Test
    void aLegacySettlementReloadsWithNoResources() {
        // Exactly the shape a schema 17 file holds: a record built before the ledger existed.
        Settlement legacy = new Settlement(SettlementId.of(1L), "Aquileia", SimulationTime.of(400L),
                ANCHOR, 137L, 220L);

        assertTrue(legacy.resources().isEmpty(),
                "the compatibility constructor is the empty ledger and nothing else");
        assertEquals(0L, restored(List.of(legacy)).resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD));
    }

    @Test
    void settlementReplacementCarriesEveryOtherComponentForward() {
        // A record is replaced rather than edited, so a resource change has the opportunity to drop
        // the population, the capacity or the name. It does not, and that is what this asserts.
        WorldSimulation world = emptyWorld();
        Settlement before = world.foundSettlement("Aquileia", ANCHOR);
        // A living identity arrives, so the record the check below compares against is not the value
        // it was created with: a replacement that dropped the projection would show up as a
        // difference against it.
        world.createPerson("Aulus", before.id(), Optional.empty());
        Settlement drifted = world.settlements().find(before.id()).orElseThrow();
        assertTrue(drifted.population() != before.population(),
                "the fixture moved, so a dropped component would show up as a difference below");

        world.creditResource(before.id(), ResourceKind.TIMBER, 1L);
        Settlement after = world.settlements().find(before.id()).orElseThrow();

        assertEquals(drifted.id(), after.id());
        assertEquals(drifted.name(), after.name());
        assertEquals(drifted.foundedAt(), after.foundedAt());
        assertEquals(drifted.location(), after.location());
        assertEquals(drifted.population(), after.population());
        assertEquals(drifted.subsistenceCapacity(), after.subsistenceCapacity());
        assertEquals(1L, after.resources().quantity(ResourceKind.TIMBER));
    }

    @Test
    void enumerationOrderIsUnaffectedByResourceMovement() {
        WorldSimulation world = emptyWorld();
        SettlementId first = world.foundSettlement("Aquileia", ANCHOR).id();
        world.foundSettlement("Roma", ANCHOR);
        SettlementId third = world.foundSettlement("Antium", ANCHOR).id();

        List<SettlementId> before = world.settlements().ids();
        world.creditResource(third, ResourceKind.FOOD, 1L);
        world.creditResource(first, ResourceKind.FOOD, 1L);
        world.debitResource(third, ResourceKind.FOOD, 1L);

        assertEquals(before, world.settlements().ids(),
                "replacing a record must not rebuild the creation order from the lookup index");
    }

    // ----------------------------------------------------------------------------------------
    // Fixtures
    // ----------------------------------------------------------------------------------------

    private static WorldSimulation emptyWorld() {
        return new WorldSimulation(new SimulationContext(SimulationTime.ZERO, UNREADABLE_WORLD,
                Settlements.empty(), WorldHistory.empty(), new SimulationRandom(SEED), Persons.empty(),
                Buildings.empty(), Households.empty()), List.of(
                new SubsistenceDriftSubsystem()));
    }

    /** A world rebuilt from persisted records, which is the whole of a load. */
    private static WorldSimulation restored(List<Settlement> settlements) {
        return new WorldSimulation(new SimulationContext(SimulationTime.ZERO, UNREADABLE_WORLD,
                Settlements.restore(settlements), WorldHistory.empty(), new SimulationRandom(SEED),
                Persons.empty(), Buildings.empty(), Households.empty()), List.of());
    }
}
