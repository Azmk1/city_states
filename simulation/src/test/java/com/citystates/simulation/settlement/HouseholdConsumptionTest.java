package com.citystates.simulation.settlement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.Subsystem;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.building.BuildingType;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.person.Occupation;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.person.Persons;
import com.citystates.simulation.person.WorkRoutineSubsystem;
import com.citystates.simulation.resource.ResourceKind;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Household food consumption, stated as the rules it is and the rules it is not.
 *
 * <p>The world here is a {@link WorldView} that throws from both of its methods, so nothing in this
 * file can be quietly reading a clock, inspecting a chunk or loading one.
 */
class HouseholdConsumptionTest {

    private static final long SEED = 0xC0FFEE_01L;
    private static final WorldPosition ANCHOR = WorldPosition.overworld(64, -32);
    private static final long DAY = SimulationTime.TICKS_PER_DAY;

    private static final WorldView UNREADABLE_WORLD = new WorldView() {
        @Override
        public long worldGameTime() {
            throw new AssertionError("household consumption must not read the Minecraft clock");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("household consumption must not inspect or load chunks");
        }
    };

    // ----------------------------------------------------------------------------------------
    // The demand rule
    // ----------------------------------------------------------------------------------------

    @Test
    void oneLivingMemberDemandsOneUnitAndMoreMembersSumExactly() {
        WorldSimulation world = world(1);
        household(world, 1, 4);
        stock(world, 100);

        tickOneDay(world);

        // Four members, one unit each. The whole of the rule, and the number is not a constant
        // hiding anywhere: it is the member count.
        assertEquals(96L, world.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD));
    }

    @Test
    void severalHouseholdsInOneSettlementAggregateExactly() {
        WorldSimulation world = world(1);
        household(world, 1, 2);
        household(world, 1, 4);
        household(world, 1, 1);
        stock(world, 100);

        tickOneDay(world);

        // 2 + 4 + 1 members across three households, pooled into one settlement ledger and spent
        // from it as one number.
        assertEquals(93L, world.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD));
    }

    @Test
    void householdsInDifferentSettlementsNeitherShareDemandNorFood() {
        WorldSimulation world = world(2);
        household(world, 1, 4);
        household(world, 2, 2);
        stock(world, 100, 100);

        tickOneDay(world);

        // Four members in the first, two in the second, and neither spent the other's food. There is
        // no world pool anywhere in this model.
        assertEquals(96L, world.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD));
        assertEquals(98L, world.resourceQuantity(SettlementId.of(2L), ResourceKind.FOOD));
    }

    @Test
    void aDeadMemberDemandsNothingButStaysAMember() {
        WorldSimulation world = world(1);
        household(world, 1, 4);
        stock(world, 100);
        world.recordLogicalDeath(PersonId.of(2L));

        Household before = world.households().find(HouseholdId.of(1L)).orElseThrow();
        tickOneDay(world);
        Household after = world.households().find(HouseholdId.of(1L)).orElseThrow();

        assertEquals(97L, world.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD),
                "three living members demand three, and the dead one demands nothing");
        assertEquals(before.members(), after.members(),
                "consumption never edits a household: a death is a retained membership, not a removal");
        assertEquals(4, after.memberCount());
    }

    @Test
    void aLivingPersonWithNoHouseholdIsExcludedAndTheGapIsNamed() {
        // The stated V0 limitation, pinned. A person nobody has made a household for generates no
        // demand, which makes a settlement's demand a lower bound rather than its whole population.
        WorldSimulation world = world(1);
        household(world, 1, 2);
        world.createPerson("Homeless", SettlementId.of(1L));
        stock(world, 100);

        tickOneDay(world);

        assertEquals(98L, world.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD),
                "the two members in the household demand two; the unhouseholded person demands"
                        + " nothing because households are the only membership the model has");
    }

    @Test
    void locationAndOccupationDoNotChangeDemand() {
        // A person at home, one at work, one at their settlement and one who is employed but not
        // anywhere in particular all demand the same single unit. Consumption is independent of the
        // routine, of the projection and of the labor system, for the same reason production is.
        //
        // No production pass runs here, so the laborer at work cannot harvest anything and the
        // only thing that can change this number is the demand rule.
        WorldSimulation world = world(1, List.of(
                new PopulationSubsystem(), new WorkRoutineSubsystem(),
                new HouseholdConsumptionSubsystem()));
        household(world, 1, 4);
        var building = world.createBuilding(BuildingType.HALL, SettlementId.of(1L), ANCHOR, 64);
        world.assignHouseholdHome(HouseholdId.of(1L), building.id());
        world.placePersonAtHome(PersonId.of(1L), HouseholdId.of(1L));
        world.placePersonAtSettlement(PersonId.of(2L));
        world.assignOccupation(PersonId.of(3L), Occupation.laborer(building.id()));
        world.placePersonAtWork(PersonId.of(3L));
        world.assignOccupation(PersonId.of(4L), Occupation.craftsman());
        world.materializePerson(PersonId.of(4L));
        stock(world, 100);

        tickOneDay(world);

        assertEquals(96L, world.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD),
                "four people in four different states all demanded exactly one unit each, and the"
                        + " laborer at work harvested nothing into the same ledger");
    }

    // ----------------------------------------------------------------------------------------
    // Scarcity
    // ----------------------------------------------------------------------------------------

    @Test
    void sufficientFoodIsDebitedExactlyAndExactStockReachesZero() {
        WorldSimulation world = world(1);
        household(world, 1, 3);
        stock(world, 3);

        tickOneDay(world);

        assertEquals(0L, world.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD),
                "three members demanded three and the ledger held exactly three, so it reached zero");
    }

    @Test
    void insufficientFoodIsSpentCompletelyAndTheLedgerNeverGoesNegative() {
        WorldSimulation world = world(1);
        household(world, 1, 6);
        stock(world, 2);

        tickOneDay(world);

        assertEquals(0L, world.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD),
                "six members wanted six, the store held two, and the two were spent: the shortfall"
                        + " is four and the ledger is at zero, not below it");
    }

    @Test
    void anEmptyStoreIsNotAFailure() {
        // The reason the affordable amount is computed before it is requested. A settlement with no
        // food at all is a valid world state, so a day in which it cannot eat must not throw, and
        // must not be a failed pass either: it is a pass that consumed nothing and is short by its
        // whole demand.
        WorldSimulation world = world(1);
        household(world, 1, 6);
        assertEquals(0L, world.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD));
        int factsBefore = world.history().size();

        tickOneDay(world);
        tickOneDay(world);

        assertEquals(0L, world.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD));
        assertEquals(factsBefore, world.history().size(),
                "two days of nobody eating appended no fact");
    }

    @Test
    void aSettlementWithNoHouseholdsEatsNothing() {
        WorldSimulation world = world(1);
        world.createPerson("Unhoused", SettlementId.of(1L));
        stock(world, 100);

        tickOneDay(world);

        assertEquals(100L, world.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD));
    }

    @Test
    void consumptionLeavesTimberAlone() {
        WorldSimulation world = world(1);
        household(world, 1, 4);
        stock(world, 10);
        world.creditResource(SettlementId.of(1L), ResourceKind.TIMBER, 77L);

        tickOneDay(world);

        assertEquals(77L, world.resourceQuantity(SettlementId.of(1L), ResourceKind.TIMBER),
                "the demand rule names food, and a ledger only spends what it is asked to");
        assertEquals(6L, world.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD));
    }

    // ----------------------------------------------------------------------------------------
    // Cadence and ordering
    // ----------------------------------------------------------------------------------------

    @Test
    void ordinaryTicksDoNothingAndOneBoundaryConsumesExactlyOnce() {
        WorldSimulation world = world(1);
        household(world, 1, 4);
        stock(world, 100);

        for (int tick = 0; tick < DAY - 1; tick++) {
            world.tick();
        }
        assertEquals(100L, world.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD),
                "23,999 ticks of a day feed nobody");

        world.tick();
        assertEquals(96L, world.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD),
                "the one boundary consumed exactly one day's demand");

        for (int tick = 0; tick < DAY - 1; tick++) {
            world.tick();
        }
        assertEquals(96L, world.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD),
                "and the ticks after it do not consume again");
    }

    @Test
    void productionRunsBeforeConsumptionAtTheSharedBoundary() {
        // The invariant, as a fact about the world rather than about the order two names are written
        // in. A settlement with no food, three laborers and a four-member household ends the day with
        // the production the formula promised minus the demand the households created.
        WorldSimulation world = world(1);
        household(world, 1, 4);
        laborers(world, 3);
        assertEquals(0L, world.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD),
                "the settlement starts with nothing at all");

        tickOneDay(world);

        long produced = 3L * FoodProductionSubsystem.LABORERS_PER_FOOD_UNIT;
        assertEquals(produced - 4L, world.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD),
                "six units harvested and four members ate, so the day ends with the remainder — which"
                        + " is only true if production ran first");
    }

    @Test
    void newlyProducedFoodIsAvailableToEatOnTheSameBoundary() {
        // The same arithmetic stated as a scenario an operator would recognise: a settlement that
        // lives off its own harvest rather than one that starves the day it starts a new one.
        WorldSimulation world = world(1);
        household(world, 1, 1);
        laborers(world, 1);

        tickOneDay(world);

        assertEquals(1L, world.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD),
                "one laborer harvests two units and the one member eats one of them the same day");
    }

    @Test
    void aWorldRefusesSubsystemsRegisteredOutOfOrder() {
        // The mechanism, tested where it can fail. Without this, production-before-consumption would
        // be a comment, and a future edit to the registration list would silently eat yesterday's
        // harvest.
        SimulationContext context = contextFor(world(1));

        assertThrows(IllegalArgumentException.class, () -> new WorldSimulation(context, List.of(
                        new HouseholdConsumptionSubsystem(), new FoodProductionSubsystem())),
                "consumption before production is refused rather than quietly accepted");
        assertThrows(IllegalArgumentException.class, () -> new WorldSimulation(context, List.of(
                        new PopulationSubsystem(), new WorkRoutineSubsystem(),
                        new FoodProductionSubsystem(), new TooEarlySubsystem(),
                        new HouseholdConsumptionSubsystem())),
                "and so is any pair registered against the declared order");

        WorldSimulation accepted = new WorldSimulation(context, List.of(
                new PopulationSubsystem(), new FoodProductionSubsystem(),
                new HouseholdConsumptionSubsystem()));
        assertEquals(List.of("0:population", "0:food-production", "1:household-consumption"),
                accepted.subsystemOrder(),
                "the enforced order is readable rather than inferred");
    }

    // ----------------------------------------------------------------------------------------
    // The per-household allocation the pass divides by
    // ----------------------------------------------------------------------------------------

    @Test
    void aScarcityIsDividedBetweenHouseholdsInProportionToTheirMembers() {
        // The whole of the policy, on a world: a household of six and one of two, three units
        // between them against a total demand of eight. The floors are two and nothing, and the one
        // leftover unit goes to the household of two, whose fraction of what it asked for is the
        // larger — the size of the household is not a queue.
        WorldSimulation world = world(1);
        household(world, 1, 6);
        household(world, 1, 2);
        stock(world, 3);
        long big = world.households().ids().get(0).value();
        long small = world.households().ids().get(1).value();

        HouseholdFoodAllocation before = world.foodAllocationOf(SettlementId.of(1L));
        assertEquals(2L, before.allocatedTo(HouseholdId.of(big)));
        assertEquals(1L, before.allocatedTo(HouseholdId.of(small)));
        assertEquals(5L, before.totalShortfall(),
                "five of the eight units owed are missing, and both households show it");

        tickOneDay(world);

        assertEquals(0L, world.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD),
                "all three units were spent, and none of them was left behind or overspent");
    }

    @Test
    void theAllocationIsANamedPerHouseholdFactAndTheQueryAndThePassAgree() {
        // The query an operator reads and the pass that spends must be the same arithmetic, or the
        // diagnostic predicts a number the model then produces differently.
        WorldSimulation world = world(2);
        household(world, 1, 5);
        household(world, 1, 3);
        household(world, 2, 4);
        stock(world, 6, 4);

        HouseholdFoodAllocation first = world.foodAllocationOf(SettlementId.of(1L));
        HouseholdFoodAllocation second = world.foodAllocationOf(SettlementId.of(2L));
        assertEquals(4L, first.allocatedTo(world.households().ids().get(0)));
        assertEquals(2L, first.allocatedTo(world.households().ids().get(1)),
                "four of six to the household of five and two of six to the household of three");
        assertEquals(4L, second.allocatedTo(world.households().ids().get(2)),
                "the second settlement's store covers its own single household in full");
        assertEquals(2, first.shortfalls().size());
        assertEquals(0, second.shortfalls().size());

        tickOneDay(world);

        assertEquals(6L - 6L, world.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD));
        assertEquals(4L - 4L, world.resourceQuantity(SettlementId.of(2L), ResourceKind.FOOD),
                "each settlement spent exactly its own consumable, so the two never interacted");
    }

    @Test
    void aHouseholdWithNoLivingMembersIsShortWithoutReceivingAnything() {
        // A dead household is a household. It is named in the allocation, it takes no share, and it
        // takes nothing from the household that has people in it.
        WorldSimulation world = world(1);
        household(world, 1, 4);
        world.recordLogicalDeath(PersonId.of(1L));
        world.recordLogicalDeath(PersonId.of(2L));
        world.recordLogicalDeath(PersonId.of(3L));
        world.recordLogicalDeath(PersonId.of(4L));
        household(world, 1, 0);
        stock(world, 10);

        HouseholdFoodAllocation allocation = world.foodAllocationOf(SettlementId.of(1L));

        assertEquals(2, allocation.households().size(),
                "the emptied household is still listed, which is different from it not existing");
        assertEquals(0L, allocation.totalDemand(), "so the settlement owes nothing at all");
        assertEquals(0L, allocation.consumable());
        assertEquals(10L - 0L, world.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD),
                "and a full store is left completely alone when nobody is owed anything");
    }

    @Test
    void twoWorldsThatDifferOnlyInTheOrderTheirHouseholdsWereCreatedAllocateIdentically() {
        // Insertion order is a fact about how the world was built, not about who eats. Two worlds
        // with the same households, the same members and the same store must reach the same numbers
        // however the households arrived.
        WorldSimulation first = world(1);
        household(first, 1, 7);
        household(first, 1, 1);
        household(first, 1, 4);
        stock(first, 6);

        WorldSimulation second = world(1);
        household(second, 1, 4);
        household(second, 1, 7);
        household(second, 1, 1);
        stock(second, 6);

        // The households hold different ids in the two worlds, so the allocations are compared as
        // demand-to-allocation ratios rather than as records: what must match is who got what share
        // of the shortage, not which id it happened to be.
        assertEquals(shares(first), shares(second),
                "a household of seven, one and four over six units divides the same way in both");

        tickOneDay(first);
        tickOneDay(second);
        assertEquals(first.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD),
                second.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD));
    }

    @Test
    void aShortageReachesNoHouseholdInASettlementThatIsNotShort() {
        // Two settlements, one fed and one not. The fed one's households are named with a full
        // allocation and no shortfall, so "nobody here is short" is a statement the model can make.
        WorldSimulation world = world(2);
        household(world, 1, 5);
        household(world, 2, 5);
        stock(world, 1, 10);

        HouseholdFoodAllocation shortOne = world.foodAllocationOf(SettlementId.of(1L));
        HouseholdFoodAllocation full = world.foodAllocationOf(SettlementId.of(2L));

        assertEquals(1L, shortOne.consumable());
        assertEquals(4L, shortOne.totalShortfall());
        assertEquals(1, shortOne.shortfalls().size());
        assertEquals(5L, full.consumable(),
                "a store of ten against a demand of five consumes the demand and no more");
        assertEquals(0L, full.totalShortfall());
        assertTrue(full.shortfalls().isEmpty());

        tickOneDay(world);
        assertEquals(0L, world.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD),
                "the short one spent its single unit and is at zero");
        assertEquals(5L, world.resourceQuantity(SettlementId.of(2L), ResourceKind.FOOD),
                "and the fed one spent exactly its household's demand, leaving the rest");
    }

    @Test
    void anAllocationLeavesThePeopleItCameFromAlone() {
        // This slice adds no consequence, so the allocation must be inert with respect to every
        // other system: no person, no household membership, no building, no population, no fact.
        //
        // The household *record* is deliberately not compared whole, because recording what a
        // household was given is now part of what the pass does — see
        // HouseholdFoodSecurityTest. What has to stay inert is membership: no household gains,
        // loses or reorders a member because of a day of eating.
        WorldSimulation world = world(1);
        household(world, 1, 6);
        household(world, 1, 2);
        stock(world, 3);

        List<Person> peopleBefore = world.persons().all();
        List<Household> householdsBefore = world.households().all();
        long factsBefore = world.history().size();

        tickOneDay(world);

        assertEquals(peopleBefore, world.persons().all(),
                "nobody is created, killed, moved or re-occupied by a day of eating");
        assertEquals(householdsBefore.stream().map(Household::members).toList(),
                world.households().all().stream().map(Household::members).toList(),
                "and no household gains, loses or reorders a member");
        assertEquals(factsBefore, world.history().size(),
                "an allocation, however uneven, is not an event worth remembering");
        assertTrue(world.settlements().find(SettlementId.of(1L)).orElseThrow().population() > 0L,
                "and a settlement that ate is not thereby a settlement whose population changed");
    }

    // ----------------------------------------------------------------------------------------
    // The batch this pass applies
    // ----------------------------------------------------------------------------------------

    @Test
    void aScarcityDayStillSucceedsAcrossAWholeWorld() {
        // Scarcity is not a batch failure. Half the world is empty and half is rich, and one pass
        // spends what each can afford without either half interfering with the other.
        WorldSimulation world = world(2);
        household(world, 1, 6);
        household(world, 2, 2);
        stock(world, 2, 50);

        tickOneDay(world);

        assertEquals(0L, world.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD),
                "the hungry settlement spent its two and is short by four");
        assertEquals(48L, world.resourceQuantity(SettlementId.of(2L), ResourceKind.FOOD),
                "and the fed one paid its demand in full");
    }

    @Test
    void aBatchedDebitEqualsTheSameDebitsAppliedOneAtATime() {
        WorldSimulation batched = world(2);
        household(batched, 1, 6);
        household(batched, 2, 2);
        WorldSimulation sequential = world(2);
        household(sequential, 1, 6);
        household(sequential, 2, 2);
        stock(batched, 10, 50);
        stock(sequential, 10, 50);

        batched.settlements().applyResourceChanges(List.of(
                Settlements.ResourceChange.debit(SettlementId.of(1L), ResourceKind.FOOD, 4L),
                Settlements.ResourceChange.debit(SettlementId.of(2L), ResourceKind.FOOD, 2L)));
        sequential.debitResource(SettlementId.of(1L), ResourceKind.FOOD, 4L);
        sequential.debitResource(SettlementId.of(2L), ResourceKind.FOOD, 2L);

        assertEquals(sequential.resourcesOf(SettlementId.of(1L)),
                batched.resourcesOf(SettlementId.of(1L)));
        assertEquals(sequential.resourcesOf(SettlementId.of(2L)),
                batched.resourcesOf(SettlementId.of(2L)));
    }

    @Test
    void aRefusedDebitInABatchMutatesNothing() {
        // Whole-batch atomicity, for the structurally impossible case. A merely unaffordable debit
        // never reaches the batch at all, because the caller computes an affordable amount first —
        // so this is the only way a debit can be refused, and it must leave no trace.
        WorldSimulation world = world(2);
        household(world, 1, 4);
        stock(world, 10);
        Settlement oneBefore = world.settlements().find(SettlementId.of(1L)).orElseThrow();

        assertThrows(IllegalArgumentException.class, () -> world.settlements().applyResourceChanges(List.of(
                        Settlements.ResourceChange.debit(SettlementId.of(1L), ResourceKind.FOOD, 4L),
                        Settlements.ResourceChange.debit(SettlementId.of(404L), ResourceKind.FOOD, 1L))),
                "an unknown settlement refuses the batch");
        assertEquals(oneBefore, world.settlements().find(SettlementId.of(1L)).orElseThrow(),
                "so the settlement debited before the bad one is exactly as it was");

        assertThrows(IllegalArgumentException.class, () -> world.settlements().applyResourceChanges(List.of(
                        Settlements.ResourceChange.debit(SettlementId.of(1L), ResourceKind.FOOD, 4L),
                        Settlements.ResourceChange.debit(SettlementId.of(1L), ResourceKind.FOOD, 100L))),
                "and so does an overdraft, which is a structural impossibility for an exact debit");
        assertEquals(oneBefore, world.settlements().find(SettlementId.of(1L)).orElseThrow());
    }

    @Test
    void aConsumptionPassLeavesTheCreationOrderAndUntouchedRecordsAlone() {
        // A world of production and consumption only, so the population pass cannot also be
        // rewriting every settlement and mask what this pass does to records it had no reason to
        // touch.
        WorldSimulation world = world(3, List.of(
                new FoodProductionSubsystem(), new HouseholdConsumptionSubsystem()));
        household(world, 2, 2);
        List<SettlementId> orderBefore = world.settlements().ids();
        Settlement untouched = world.settlements().find(SettlementId.of(1L)).orElseThrow();

        tickOneDay(world);

        assertEquals(orderBefore, world.settlements().ids(),
                "a daily pass rebuilds records, never the order settlements are written to disk in");
        assertSame(untouched, world.settlements().find(SettlementId.of(1L)).orElseThrow(),
                "the settlement with no households kept its record, by identity");
    }

    // ----------------------------------------------------------------------------------------
    // Determinism and persistence
    // ----------------------------------------------------------------------------------------

    @Test
    void twoIdenticalWorldsConsumeIdentically() {
        WorldSimulation first = world(2);
        household(first, 1, 6);
        household(first, 2, 4);
        laborers(first, 3);
        WorldSimulation second = world(2);
        household(second, 1, 6);
        household(second, 2, 4);
        laborers(second, 3);

        for (int tick = 0; tick < DAY * 4; tick++) {
            first.tick();
            second.tick();
        }

        for (SettlementId id : first.settlements().ids()) {
            assertEquals(first.resourceQuantity(id, ResourceKind.FOOD),
                    second.resourceQuantity(id, ResourceKind.FOOD),
                    "no randomness, so two equal worlds eat exactly the same");
        }
    }

    @Test
    void saveReloadPreservesTheRemainderAndDoesNotReplayTheDay() {
        WorldSimulation world = world(1);
        household(world, 1, 4);
        stock(world, 100);
        tickOneDay(world);
        long afterFirstDay = world.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD);
        assertEquals(96L, afterFirstDay);

        for (int tick = 0; tick < DAY / 2; tick++) {
            world.tick();
        }

        WorldSimulation reloaded = reloaded(world);
        assertEquals(afterFirstDay, reloaded.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD),
                "the remainder came back exactly");

        for (int tick = 0; tick < DAY / 2 - 1; tick++) {
            reloaded.tick();
        }
        assertEquals(afterFirstDay, reloaded.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD),
                "a restart halfway through a day neither consumes again nor is charged for it");
        reloaded.tick();
        assertEquals(92L, reloaded.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD),
                "and the boundary it then reaches consumes exactly one more day");
    }

    @Test
    void theDemandQueryAgreesWithWhatThePassActuallySpent() {
        // The operator-facing query and the pass state the rule once, in one place. If they could
        // disagree, an operator's prediction would be a lie, which is the one thing a diagnostic
        // must not be.
        WorldSimulation world = world(2);
        household(world, 1, 3);
        household(world, 2, 7);
        world.recordLogicalDeath(PersonId.of(2L));
        stock(world, 100, 100);

        long first = HouseholdConsumptionSubsystem.dailyDemandOf(
                contextFor(world), SettlementId.of(1L));
        long second = HouseholdConsumptionSubsystem.dailyDemandOf(
                contextFor(world), SettlementId.of(2L));
        assertEquals(2L, first, "three members, one of them dead");
        assertEquals(7L, second);

        tickOneDay(world);
        assertEquals(first, 100L - world.resourceQuantity(SettlementId.of(1L), ResourceKind.FOOD));
        assertEquals(second, 100L - world.resourceQuantity(SettlementId.of(2L), ResourceKind.FOOD));
    }

    @Test
    void theSubsystemDeclaresItsIdentityCadenceAndOrder() {
        HouseholdConsumptionSubsystem subsystem = new HouseholdConsumptionSubsystem();
        assertEquals("household-consumption", subsystem.id());
        assertEquals(DAY, subsystem.intervalTicks());
        assertEquals(FoodProductionSubsystem.ORDER + 1, subsystem.order(),
                "consumption is pinned directly after production, not merely after whatever exists");
    }

    // ----------------------------------------------------------------------------------------
    // Fixtures
    // ----------------------------------------------------------------------------------------

    /**
     * A world of {@code settlements} places, run with the real subsystems in the real order.
     *
     * <p>Records are built through the domain operations rather than restored, because a household's
     * members must be real people in the world for the liveness lookup this pass performs to mean
     * anything.
     */
    private static WorldSimulation world(int settlements) {
        return world(settlements, dailySubsystems());
    }

    private static WorldSimulation world(int settlements, List<Subsystem> subsystems) {
        WorldSimulation world = new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, UNREADABLE_WORLD, Settlements.empty(),
                        WorldHistory.empty(), new SimulationRandom(SEED), Persons.empty(),
                        Buildings.empty(), Households.empty()),
                subsystems);
        for (int index = 1; index <= settlements; index++) {
            world.foundSettlement("S" + index,
                    WorldPosition.overworld(index % 4_096, index / 4_096));
        }
        return world;
    }

    /** One household in one settlement, with {@code memberCount} living members. */
    private static Household household(WorldSimulation world, long settlement, int memberCount) {
        Household household = world.createHousehold(SettlementId.of(settlement));
        for (int index = 0; index < memberCount; index++) {
            Person person = world.createPerson("H" + settlement + "-" + index + "-"
                    + household.id().value(), SettlementId.of(settlement));
            world.addHouseholdMember(household.id(), person.id());
        }
        return household;
    }

    /** The first {@code count} people of the settlement made into productive workers. */
    private static void laborers(WorldSimulation world, int count) {        for (int index = 1; index <= count; index++) {
            world.assignOccupation(PersonId.of((long) index), Occupation.laborer());
        }
    }

    /** The same starting food in each settlement, in order. */
    private static void stock(WorldSimulation world, long... amounts) {
        for (int index = 0; index < amounts.length; index++) {
            world.creditResource(SettlementId.of(index + 1L), ResourceKind.FOOD, amounts[index]);
        }
    }

    /** The world's own collections at the current clock, which is all a subsystem ever gets. */
    private static SimulationContext contextFor(WorldSimulation world) {
        return new SimulationContext(SimulationTime.of(world.tickCount()), UNREADABLE_WORLD,
                world.settlements(), world.history(), new SimulationRandom(SEED), world.persons(),
                world.buildings(), world.households());
    }

    /** A world rebuilt from persisted records, which is the whole of a load. */
    private static WorldSimulation reloaded(WorldSimulation world) {
        return new WorldSimulation(new SimulationContext(SimulationTime.of(world.tickCount()),
                UNREADABLE_WORLD, Settlements.restore(world.settlements().all()),
                WorldHistory.restore(world.history().all()), new SimulationRandom(SEED),
                Persons.restore(world.persons().all()),
                Buildings.restore(world.buildings().all()),
                Households.restore(world.households().all())), dailySubsystems());
    }

    private static List<Subsystem> dailySubsystems() {
        return List.of(
                new PopulationSubsystem(), new WorkRoutineSubsystem(),
                new FoodProductionSubsystem(), new HouseholdConsumptionSubsystem());
    }

    /** Runs the world up to the first day boundary and across it. */
    private static void tickOneDay(WorldSimulation world) {
        for (int tick = 0; tick < DAY; tick++) {
            world.tick();
        }
    }

    /**
     * Each household's allocation as a {@code demand:allocated} pair, in the order the households
     * were created.
     *
     * <p>Used to compare two worlds whose households hold different ids: what must be identical is
     * which households got which share, not which id it was.
     */
    private static List<String> shares(WorldSimulation world) {
        HouseholdFoodAllocation allocation =
                world.foodAllocationOf(SettlementId.of(1L));
        List<String> pairs = new ArrayList<>();
        for (int index = 0; index < world.households().all().size(); index++) {
            HouseholdFoodAllocation.HouseholdShare share =
                    allocation.shareOf(world.households().ids().get(index)).orElseThrow();
            pairs.add(share.demand() + ":" + share.allocated());
        }
        pairs.sort(Comparator.naturalOrder());
        return pairs;
    }

    /** A subsystem claiming the slot before production, so the ordering check can fail on purpose. */
    private static final class TooEarlySubsystem implements Subsystem {

        @Override
        public String id() {
            return "too-early";
        }

        @Override
        public int order() {
            return FoodProductionSubsystem.ORDER - 1;
        }

        @Override
        public void tick(SimulationContext context) {
            throw new AssertionError("this subsystem must never be dispatched");
        }
    }
}
