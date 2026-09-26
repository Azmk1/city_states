package com.citystates.simulation.settlement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.household.HouseholdId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * The proportional allocation, tested as the pure function it is.
 *
 * <p>No world, no clock, no persons, no ledger: the arguments <i>are</i> the situation. That is what
 * makes it possible to test the cases a world cannot be built to produce — a settlement owing more
 * food than a {@code long} can multiply — and to test the same situation a hundred times in
 * different input orders for the price of a list shuffle.
 */
class HouseholdFoodAllocationTest {

    private static final SettlementId SETTLEMENT = SettlementId.of(1L);

    // ----------------------------------------------------------------------------------------
    // The two easy cases
    // ----------------------------------------------------------------------------------------

    @Test
    void aStoreThatCoversTheDemandGivesEveryHouseholdAllOfIt() {
        HouseholdFoodAllocation allocation = allocate(20L, demand(3L, 5L, 2L));

        assertEquals(10L, allocation.totalDemand());
        assertEquals(10L, allocation.consumable());
        assertEquals(0L, allocation.totalShortfall());
        assertEquals(List.of(3L, 5L, 2L), allocatedInOrder(allocation),
                "nobody goes short when the store is deep enough");
        assertTrue(allocation.shortfalls().isEmpty());
    }

    @Test
    void anEmptyStoreGivesEveryHouseholdNothing() {
        HouseholdFoodAllocation allocation = allocate(0L, demand(3L, 5L, 2L));

        assertEquals(10L, allocation.totalDemand(), "the demand is still what the households owe");
        assertEquals(0L, allocation.consumable());
        assertEquals(10L, allocation.totalShortfall(), "so the whole demand is the shortfall");
        assertEquals(List.of(0L, 0L, 0L), allocatedInOrder(allocation));
        assertEquals(3, allocation.shortfalls().size(), "every household is short, and each is named");
    }

    @Test
    void aSingleHouseholdScarcityIsTrivial() {
        // One household has nobody to share with, so the proportional split must be all of it.
        HouseholdFoodAllocation allocation = allocate(3L, demand(9L));

        assertEquals(3L, allocation.allocatedTo(HouseholdId.of(1L)));
        assertEquals(6L, allocation.shortfallOf(HouseholdId.of(1L)));
        assertEquals(3L, allocation.consumable());
    }

    @Test
    void noHouseholdsMeansNothingToAllocate() {
        HouseholdFoodAllocation allocation = allocate(50L, List.of());

        assertEquals(0L, allocation.totalDemand());
        assertEquals(0L, allocation.consumable());
        assertEquals(50L, allocation.available(), "the store is reported as it stood, untouched");
        assertTrue(allocation.households().isEmpty());
    }

    @Test
    void householdsWithNobodyInThemAreListedAndReceiveNothing() {
        // A household whose members have all died is a household: it is owed nothing, it is given
        // nothing, and saying so is different from it not being there. Two such households sit on
        // either side of one with four living members, and neither takes a share from it.
        HouseholdFoodAllocation allocation = allocate(6L, demand(0L, 4L, 0L));

        assertEquals(3, allocation.households().size());
        assertEquals(0L, allocation.allocatedTo(HouseholdId.of(1L)));
        assertEquals(0L, allocation.allocatedTo(HouseholdId.of(3L)));
        assertEquals(4L, allocation.allocatedTo(HouseholdId.of(2L)),
                "and it does not take a share from the household that has people in it");
        assertEquals(4L, allocation.consumable(), "so the store is deeper than the demand and only"
                + " the four owed units are consumed");
        assertEquals(0L, allocation.totalShortfall());
    }

    // ----------------------------------------------------------------------------------------
    // Proportionality
    // ----------------------------------------------------------------------------------------

    @Test
    void aShortageIsSharedInProportionToDemand() {
        // Two households of three and one, three units between them. Three quarters and one quarter
        // of three is 2.25 and 0.75, so the floors are 2 and 0 and the leftover unit goes to the
        // household whose fraction was larger.
        HouseholdFoodAllocation allocation = allocate(3L, demand(3L, 1L));

        assertEquals(2L, allocation.allocatedTo(HouseholdId.of(1L)));
        assertEquals(1L, allocation.allocatedTo(HouseholdId.of(2L)));
        assertEquals(3L, allocation.totalAllocated());
        assertEquals(1L, allocation.totalShortfall());
    }

    @Test
    void theLargestRemainderGetsTheLeftoverUnit() {
        // Four units over demands of 3, 3 and 2, a total demand of 8. The floors are 1, 1 and 1,
        // leaving one unit over, and the remainders are 4, 4 and 0 — so the leftover goes to the
        // first household on the id tie-break, because the first two are exactly tied.
        HouseholdFoodAllocation allocation = allocate(4L, demand(3L, 3L, 2L));

        assertEquals(2L, allocation.allocatedTo(HouseholdId.of(1L)));
        assertEquals(1L, allocation.allocatedTo(HouseholdId.of(2L)));
        assertEquals(1L, allocation.allocatedTo(HouseholdId.of(3L)));
        assertEquals(4L, allocation.totalAllocated());
    }

    @Test
    void theHouseholdWithTheLargestFractionGetsTheLeftoverUnit() {
        // Two units over demands of 4, 1 and 1, a total demand of 6. The floors are 1, 0 and 0,
        // leaving one unit over, and all three remainders are exactly 2 — so this is a three-way tie
        // and the lowest id takes it.
        HouseholdFoodAllocation allocation = allocate(2L, demand(4L, 1L, 1L));

        assertEquals(2L, allocation.allocatedTo(HouseholdId.of(1L)));
        assertEquals(0L, allocation.allocatedTo(HouseholdId.of(2L)));
        assertEquals(0L, allocation.allocatedTo(HouseholdId.of(3L)));
        assertEquals(2L, allocation.totalAllocated());
        assertEquals(4L, allocation.totalShortfall());
    }

    @Test
    void aLargerHouseholdNeverReceivesLessThanASmallerOneInTheSameSettlement() {
        // Proportionality has to hold as a property, not just in the examples: a household with more
        // living members is never given strictly less than one with fewer.
        for (int available = 0; available <= 40; available++) {
            HouseholdFoodAllocation allocation = allocate(available, demand(7L, 3L, 1L));
            long seven = allocation.allocatedTo(HouseholdId.of(1L));
            long three = allocation.allocatedTo(HouseholdId.of(2L));
            long one = allocation.allocatedTo(HouseholdId.of(3L));
            assertTrue(seven >= three,
                    available + ": a household of seven got " + seven + " and one of three got " + three);
            assertTrue(three >= one,
                    available + ": a household of three got " + three + " and one of one got " + one);
        }
    }

    // ----------------------------------------------------------------------------------------
    // Determinism and tie-breaks
    // ----------------------------------------------------------------------------------------

    @Test
    void theTieBreakIsTheHouseholdIdAndNothingElse() {
        // Two households demanding identically and a store of one. Whichever way the inputs are
        // presented, the lower id wins: not the first listed, not the last, not whichever the hash
        // table happened to visit.
        HouseholdFoodAllocation ascending = allocate(1L,
                List.of(new HouseholdFoodAllocation.Demand(HouseholdId.of(7L), 4L),
                        new HouseholdFoodAllocation.Demand(HouseholdId.of(3L), 4L)));
        HouseholdFoodAllocation descending = allocate(1L,
                List.of(new HouseholdFoodAllocation.Demand(HouseholdId.of(3L), 4L),
                        new HouseholdFoodAllocation.Demand(HouseholdId.of(7L), 4L)));

        assertEquals(1L, ascending.allocatedTo(HouseholdId.of(3L)),
                "the lower id takes the unit it won on a tie");
        assertEquals(0L, ascending.allocatedTo(HouseholdId.of(7L)));
        assertEquals(ascending, descending, "and the order they arrived in changes nothing at all");
    }

    @Test
    void theOrderTheDemandsArriveInCannotChangeTheAnswer() {
        // Randomized insertion order, including through a hash map whose iteration order is
        // unrelated to the insertion order, at a size where the two are certainly different.
        Random random = new Random(20260926L);
        for (int trial = 0; trial < 200; trial++) {
            int households = 3 + random.nextInt(40);
            // Distinct ids, assigned in a random order relative to their demands, so neither the
            // id sequence nor the list order is correlated with anything.
            List<Long> ids = new ArrayList<>(households);
            for (int index = 0; index < households; index++) {
                ids.add((long) index + 1L);
            }
            Collections.shuffle(ids, random);
            List<HouseholdFoodAllocation.Demand> demands = new ArrayList<>(households);
            for (int index = 0; index < households; index++) {
                demands.add(new HouseholdFoodAllocation.Demand(HouseholdId.of(ids.get(index)),
                        random.nextInt(12)));
            }
            long available = random.nextInt(80);

            HouseholdFoodAllocation reference = HouseholdFoodAllocation.allocate(SETTLEMENT, available,
                    demands);
            for (int shuffle = 0; shuffle < 5; shuffle++) {
                Collections.shuffle(demands, random);
                assertEquals(reference,
                        HouseholdFoodAllocation.allocate(SETTLEMENT, available, demands),
                        "trial " + trial + ": the allocation is a function of the demands, not of"
                                + " the order they were listed in");
            }

            Map<HouseholdId, Long> asMap = new HashMap<>();
            for (HouseholdFoodAllocation.Demand demand : demands) {
                asMap.put(demand.householdId(), demand.demand());
            }
            List<HouseholdFoodAllocation.Demand> fromMap = new ArrayList<>(asMap.size());
            for (Map.Entry<HouseholdId, Long> entry : asMap.entrySet()) {
                fromMap.add(new HouseholdFoodAllocation.Demand(entry.getKey(), entry.getValue()));
            }
            assertEquals(reference,
                    HouseholdFoodAllocation.allocate(SETTLEMENT, available, fromMap),
                    "trial " + trial + ": hash iteration order has no path to the answer either");
        }
    }

    @Test
    void theResultIsOrderedByHouseholdIdWhateverTheInput() {
        HouseholdFoodAllocation allocation = allocate(1L,
                List.of(new HouseholdFoodAllocation.Demand(HouseholdId.of(9L), 5L),
                        new HouseholdFoodAllocation.Demand(HouseholdId.of(2L), 5L),
                        new HouseholdFoodAllocation.Demand(HouseholdId.of(5L), 5L)));

        assertEquals(List.of(2L, 5L, 9L), idsInOrder(allocation),
                "so two equal allocations are equal records, and a diff of two worlds' allocations"
                        + " reads in the same order");
    }

    // ----------------------------------------------------------------------------------------
    // The invariants, over many shapes rather than a few
    // ----------------------------------------------------------------------------------------

    @Test
    void theInvariantsHoldForEveryShapeOfShortage() {
        Random random = new Random(20260927L);
        for (int trial = 0; trial < 500; trial++) {
            int households = 1 + random.nextInt(12);
            List<HouseholdFoodAllocation.Demand> demands = new ArrayList<>(households);
            for (int index = 0; index < households; index++) {
                demands.add(new HouseholdFoodAllocation.Demand(HouseholdId.of(index + 1L),
                        random.nextInt(10)));
            }
            long totalDemand = demands.stream().mapToLong(HouseholdFoodAllocation.Demand::demand)
                    .sum();
            long available = random.nextInt((int) Math.min(60L, totalDemand + 5L) + 1);

            HouseholdFoodAllocation allocation =
                    HouseholdFoodAllocation.allocate(SETTLEMENT, available, demands);

            long allocated = 0L;
            long shortfall = 0L;
            for (HouseholdFoodAllocation.HouseholdShare share : allocation.households()) {
                assertTrue(share.allocated() >= 0L && share.demand() >= 0L,
                        "no share is negative: " + share);
                assertTrue(share.allocated() <= share.demand(),
                        "nobody is credited more than they asked for: " + share);
                assertEquals(share.demand() - share.allocated(), share.shortfall(),
                        "a share's shortfall is its demand less its allocation: " + share);
                allocated += share.allocated();
                shortfall += share.shortfall();
            }
            assertEquals(Math.min(totalDemand, available), allocation.consumable());
            assertEquals(allocated, allocation.consumable(),
                    "the allocations total exactly what was consumed");
            assertEquals(totalDemand, allocation.totalDemand());
            assertEquals(shortfall, allocation.totalShortfall());
            assertEquals(totalDemand - allocation.consumable(), allocation.totalShortfall(),
                    "so the shortfalls total exactly the settlement's shortfall");
        }
    }

    @Test
    void anAllocationWithAScarcityAlwaysLeavesSomebodyShort() {
        // The other direction: if anything was missing, at least one household must show it. A
        // settlement that consumed less than it owed without anybody being short would be a
        // settlement that lost food. Five units over three households of four: the floors are 1, 1
        // and 1, the two leftover units go to the two lowest ids on an exact tie, and all three
        // households are still short of four.
        HouseholdFoodAllocation allocation = allocate(5L, demand(4L, 4L, 4L));

        assertEquals(5L, allocation.consumable());
        assertEquals(7L, allocation.totalShortfall());
        assertEquals(3, allocation.shortfalls().size(),
                "five units cannot make any household of four whole, so all three go without");
        assertEquals(List.of(2L, 2L, 1L), allocatedInOrder(allocation));
    }

    // ----------------------------------------------------------------------------------------
    // Arithmetic
    // ----------------------------------------------------------------------------------------

    @Test
    void theProductIsExactAtTheLargestDemandTheArithmeticAllows() {
        // The largest total demand the proportional product is exact for, allocated with a store big
        // enough that every household is whole. If the bound were wrong this would wrap, and the
        // constructor's own sum check would refuse the result.
        long total = HouseholdFoodAllocation.MAX_EXACT_TOTAL_DEMAND;
        HouseholdFoodAllocation allocation = HouseholdFoodAllocation.allocate(SETTLEMENT, total,
                List.of(new HouseholdFoodAllocation.Demand(HouseholdId.of(1L), total - 1L),
                        new HouseholdFoodAllocation.Demand(HouseholdId.of(2L), 1L)));

        assertEquals(total - 1L, allocation.allocatedTo(HouseholdId.of(1L)));
        assertEquals(1L, allocation.allocatedTo(HouseholdId.of(2L)));
        assertEquals(total, allocation.consumable());
    }

    @Test
    void aSettlementDemandingMoreThanTheArithmeticAllowsIsRefused() {
        // A wrapping product would silently give food to the wrong household, so the allocation
        // refuses instead. Three billion living members is not a world, and a rule that quietly
        // changed its arithmetic here would give a different answer on a different JVM.
        long impossible = HouseholdFoodAllocation.MAX_EXACT_TOTAL_DEMAND + 1L;
        List<HouseholdFoodAllocation.Demand> demands = List.of(
                new HouseholdFoodAllocation.Demand(HouseholdId.of(1L), impossible - 1L),
                new HouseholdFoodAllocation.Demand(HouseholdId.of(2L), 1L));

        assertThrows(IllegalArgumentException.class,
                () -> HouseholdFoodAllocation.allocate(SETTLEMENT, impossible, demands),
                "refused rather than rounded, saturated or switched to another algorithm");
    }

    @Test
    void aDemandThatCannotBeSummedIsRefusedRatherThanWrapped() {
        assertThrows(ArithmeticException.class,
                () -> HouseholdFoodAllocation.allocate(SETTLEMENT, 0L, List.of(
                        new HouseholdFoodAllocation.Demand(HouseholdId.of(1L), Long.MAX_VALUE),
                        new HouseholdFoodAllocation.Demand(HouseholdId.of(2L), Long.MAX_VALUE))),
                "two households each owing Long.MAX_VALUE cannot be totalled, and a wrapped total"
                        + " would be a negative demand silently treated as no demand at all");
    }

    @Test
    void aNegativeDemandIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> new HouseholdFoodAllocation.Demand(HouseholdId.of(1L), -1L));
    }

    @Test
    void aHouseholdListedTwiceIsRefused() {
        // The one input shape that could make the same household's demand count twice and hand out
        // more food than the store holds.
        assertThrows(IllegalArgumentException.class, () -> HouseholdFoodAllocation.allocate(SETTLEMENT,
                10L, List.of(new HouseholdFoodAllocation.Demand(HouseholdId.of(1L), 5L),
                        new HouseholdFoodAllocation.Demand(HouseholdId.of(1L), 5L))));
    }

    /**
     * The invariants are checked where the record is built, not only here, so a future
     * largest-remainder implementation that is one unit out cannot produce a result claiming a total
     * it does not have — which would show up as food appearing from nowhere in a save file.
     */
    @Test
    void aResultWhoseAllocationsDoNotSumToItsConsumableIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new HouseholdFoodAllocation(SETTLEMENT,
                10L, 5L, 10L,
                List.of(new HouseholdFoodAllocation.HouseholdShare(HouseholdId.of(1L), 10L, 4L, 6L))),
                "one unit of the five the record claims was consumed is missing from the shares");
    }

    @Test
    void aResultThatOvercreditsAHouseholdIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new HouseholdFoodAllocation(SETTLEMENT,
                10L, 10L, 10L,
                List.of(new HouseholdFoodAllocation.HouseholdShare(HouseholdId.of(1L), 3L, 10L, -7L))),
                "a household cannot be given more than it asked for, and 10 against a demand of 3 is"
                        + " the clearest possible violation");
    }

    @Test
    void aResultWhoseShortfallDisagreesWithItsOwnNumbersIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new HouseholdFoodAllocation(SETTLEMENT,
                10L, 6L, 10L,
                List.of(new HouseholdFoodAllocation.HouseholdShare(HouseholdId.of(1L), 10L, 6L, 9L))),
                "the shortfall is not the demand less the allocation");
    }

    // ----------------------------------------------------------------------------------------
    // The derived queries a caller reads
    // ----------------------------------------------------------------------------------------

    @Test
    void theDerivedNumbersAreWhatTheySayTheyAre() {
        HouseholdFoodAllocation allocation = allocate(3L, demand(3L, 1L));

        assertEquals(3L, allocation.totalAllocated());
        assertEquals(1L, allocation.totalShortfall());
        assertEquals(3L, allocation.available(), "the store as it stood when the event happened");
        assertTrue(allocation.shareOf(HouseholdId.of(404L)).isEmpty());
        assertEquals(0L, allocation.allocatedTo(HouseholdId.of(404L)),
                "a household this settlement does not have got nothing, rather than throwing");
        assertEquals(0L, allocation.shortfallOf(HouseholdId.of(404L)));
        assertTrue(allocation.shareOf(HouseholdId.of(2L)).orElseThrow().fullyFulfilled(),
                "the household that asked for one and got one");
        assertTrue(!allocation.shareOf(HouseholdId.of(1L)).orElseThrow().fullyFulfilled(),
                "and the one that asked for three and got two, which is the point of the policy");
        assertEquals(2.0d / 3.0d,
                allocation.shareOf(HouseholdId.of(1L)).orElseThrow().fulfillmentRatio(), 1.0e-9d);
        assertEquals(1.0d,
                allocate(0L, demand(0L)).shareOf(HouseholdId.of(1L)).orElseThrow().fulfillmentRatio(),
                1.0e-9d);
    }

    // ----------------------------------------------------------------------------------------
    // Fixtures
    // ----------------------------------------------------------------------------------------

    private static HouseholdFoodAllocation allocate(long available,
            List<HouseholdFoodAllocation.Demand> demands) {
        return HouseholdFoodAllocation.allocate(SETTLEMENT, available, demands);
    }

    /** One demand per household, ids 1..n, in id order. */
    private static List<HouseholdFoodAllocation.Demand> demand(long... demands) {
        List<HouseholdFoodAllocation.Demand> list = new ArrayList<>(demands.length);
        for (int index = 0; index < demands.length; index++) {
            list.add(new HouseholdFoodAllocation.Demand(HouseholdId.of(index + 1L), demands[index]));
        }
        return list;
    }

    private static List<Long> allocatedInOrder(HouseholdFoodAllocation allocation) {
        List<Long> allocated = new ArrayList<>();
        for (HouseholdFoodAllocation.HouseholdShare share : allocation.households()) {
            allocated.add(share.allocated());
        }
        return allocated;
    }

    private static List<Long> idsInOrder(HouseholdFoodAllocation allocation) {
        List<Long> ids = new ArrayList<>();
        for (HouseholdFoodAllocation.HouseholdShare share : allocation.households()) {
            ids.add(share.householdId().value());
        }
        return ids;
    }
}
