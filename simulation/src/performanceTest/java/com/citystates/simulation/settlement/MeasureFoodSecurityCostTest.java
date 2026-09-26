package com.citystates.simulation.settlement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.household.FoodSecurity;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.person.Occupation;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.person.PersonLocation;
import com.citystates.simulation.person.Persons;
import com.citystates.simulation.resource.ResourceKind;
import com.citystates.simulation.resource.ResourceLedger;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * What the daily food-security write actually costs, and whether the batch it uses is earned.
 *
 * <p>The question this harness exists to answer is specific: the daily allocation pass writes a
 * result for <b>every household in the world</b>, so if each write rebuilt the household collection
 * the pass would be the same copy-on-write quadratic the resource batch already removed from
 * settlements. So it measures both — a loop of the single-record operation against the batch commit
 * — and asserts they leave the same households behind, so the comparison is like-for-like rather
 * than a difference in what was computed.
 *
 * <p>Records are restored rather than created through the API, and the household and person records
 * are shuffled first, so their ids do not follow iteration order. The store is deliberately short of
 * the demand, because a world where every household is fed takes a different branch through the
 * streak rule than one where none is.
 */
class MeasureFoodSecurityCostTest {

    private static final int[] SCALES = {1_000, 10_000, 100_000};

    /**
     * The largest scale at which the naive per-household loop is attempted at all.
     *
     * <p>It is 143 s and 99 GiB at 10,000, and it is quadratic, so at 100,000 it is on the order of
     * hours and a terabyte — which does not fit in a test run's heap or its patience. The figure is
     * therefore extrapolated and labelled as such rather than measured, exactly as the harvest and
     * consumption harnesses treat the same shape at the same size. The batched figure at 100,000
     * <i>is</i> measured, which is the one that matters.
     */
    private static final int NAIVE_LIMIT = 10_000;

    private static final int ROUNDS = 5;

    /** Two living members per household, so two households per settlement demand four. */
    private static final long DEMAND_PER_HOUSEHOLD = 2L;

    /** Three against a demand of four: short, so the streak rule takes its incrementing branch. */
    private static final long FOOD_PER_SETTLEMENT = 3L;

    @Test
    void theDailyFoodSecurityWriteAtScale() {
        for (int settlements : SCALES) {
            int householdsPerSettlement = 2;

            // One world at a time, deliberately. A 100,000-settlement fixture is 200,000 households
            // and 400,000 people, and holding two of them at once is what pushes a full test run
            // into the heap limit — the neighbouring harnesses build a world per phase for the same
            // reason. The read-only phases are timed in their own scope so that world is collectable
            // before the commit world is built.
            long derive = Long.MAX_VALUE;
            long allocate = Long.MAX_VALUE;
            long updateArithmetic = Long.MAX_VALUE;
            long results = 0L;
            long householdsHere;
            {
                Fixture readOnly = restoredWorld(settlements, householdsPerSettlement);
                householdsHere = readOnly.households.all().size();
                for (int round = 0; round < ROUNDS; round++) {
                    long start = System.nanoTime();
                    Map<SettlementId, List<HouseholdFoodAllocation.Demand>> demands =
                            demandPass(readOnly);
                    long afterDerive = System.nanoTime();

                    List<Settlements.ResourceChange> changes = new ArrayList<>(settlements);
                    List<Households.DailyFoodResult> foodResults = new ArrayList<>();
                    for (Settlement settlement : readOnly.settlements.all()) {
                        HouseholdFoodAllocation allocation = HouseholdFoodAllocation.allocate(
                                settlement.id(), FOOD_PER_SETTLEMENT, demands.get(settlement.id()));
                        if (allocation.consumable() > 0L) {
                            changes.add(Settlements.ResourceChange.debit(settlement.id(),
                                    ResourceKind.FOOD, allocation.consumable()));
                        }
                        for (HouseholdFoodAllocation.HouseholdShare share : allocation.households()) {
                            foodResults.add(new Households.DailyFoodResult(share.householdId(),
                                    share.demand(), share.allocated()));
                        }
                    }
                    long afterAllocate = System.nanoTime();

                    // The update rule on its own, with no collection involved at all.
                    for (Households.DailyFoodResult result : foodResults) {
                        FoodSecurity.UNOBSERVED.afterDay(result.demand(), result.allocated());
                    }
                    long afterArithmetic = System.nanoTime();

                    derive = Math.min(derive, afterDerive - start);
                    allocate = Math.min(allocate, afterAllocate - afterDerive);
                    updateArithmetic = Math.min(updateArithmetic, afterArithmetic - afterAllocate);
                    results = foodResults.size();
                }
            }

            // The commit, once, against a world that has not been written yet.
            Fixture forBatch = restoredWorld(settlements, householdsPerSettlement);
            Commits batched = commitOnce(forBatch, true);
            String naiveColumns;
            if (settlements <= NAIVE_LIMIT) {
                Fixture forNaive = restoredWorld(settlements, householdsPerSettlement);
                Commits naive = commitOnce(forNaive, false);
                naiveColumns = " naiveCommit=" + millis(naive.nanos)
                        + " naiveAlloc=" + mib(naive.bytes)
                        + " speedup=" + (naive.nanos / Math.max(1L, batched.nanos)) + "x";
                // The comparison is only meaningful if both wrote the same thing.
                assertEquals(forNaive.households.all(), forBatch.households.all(),
                        "the batch and the single-record loop leave identical households behind");
                assertEquals(forNaive.settlements.all(), forBatch.settlements.all(),
                        "and identical settlements, so the speedup is not a difference in the work");
            } else {
                naiveColumns = " naiveCommit=not measured (quadratic)"
                        + " naiveAlloc=not measured (quadratic)"
                        + " speedup=not measured";
            }

            System.out.println("foodsecurity n=" + settlements
                    + " households=" + householdsHere
                    + " deriveDemand=" + millis(derive)
                    + " buildResults=" + millis(allocate)
                    + " updateArithmetic=" + millis(updateArithmetic)
                    + " resultCount=" + results
                    + " batchedCommit=" + millis(batched.nanos)
                    + " batchedAlloc=" + mib(batched.bytes)
                    + naiveColumns
                    + " totalPass=" + millis(derive + allocate + updateArithmetic + batched.nanos));

            assertEquals((long) settlements * householdsPerSettlement, householdsHere,
                    "the fixture holds one household per pair of settlements");
            assertEquals(householdsHere, results,
                    "a result is written for every household, fed or not");
        }
    }

    /**
     * That a household's streak actually advanced, so the timing above is a timing of real work.
     */
    @Test
    void theFoodSecurityWriteIsWhatItClaimsToBe() {
        Fixture fixture = restoredWorld(1_000, 2);
        for (Household household : fixture.households.all()) {
            assertTrue(!household.foodSecurity().observed(),
                    "a restored household has no observation, which is the legacy state");
        }

        commitOnce(fixture, true);

        long shortHouseholds = 0L;
        long fedHouseholds = 0L;
        for (Household household : fixture.households.all()) {
            FoodSecurity security = household.foodSecurity();
            assertTrue(security.observed(), "every household was written a result");
            if (security.shortYesterday()) {
                shortHouseholds++;
                assertEquals(1L, security.consecutiveShortageDays(),
                        "a first short day starts a streak at one, not zero");
            } else {
                fedHouseholds++;
                assertEquals(0L, security.consecutiveShortageDays());
            }
        }
        // Three food against a demand of four: each settlement's two households of two tie on
        // remainder, so one is made whole and one gets a single unit, and both branches of the streak
        // rule are exercised across the world. Two thousand households, one short per settlement.
        assertEquals(1_000L, shortHouseholds, "one household per settlement went short");
        assertEquals(1_000L, fedHouseholds, "and the other was made whole, both branches of the rule");
        assertEquals(0L, fixture.settlements.all().get(0).resources().quantity(ResourceKind.FOOD),
                "and the food left the ledger");
    }

    // ------------------------------------------------------------------------------------------
    // Harness
    // ------------------------------------------------------------------------------------------

    private record Commits(long nanos, long bytes) {
    }

    /**
     * One full daily commit, timed, in one of the two shapes.
     *
     * <p>The resource debit is committed first in both, because the food-security records are built
     * from the same allocation and so cannot fail once they exist. The only difference is whether the
     * household records go in one batch or one at a time.
     */
    private static Commits commitOnce(Fixture fixture, boolean batched) {
        Map<SettlementId, List<HouseholdFoodAllocation.Demand>> demands = demandPass(fixture);
        List<Settlements.ResourceChange> changes = new ArrayList<>(fixture.settlements.all().size());
        List<Households.DailyFoodResult> foodResults = new ArrayList<>();
        for (Settlement settlement : fixture.settlements.all()) {
            HouseholdFoodAllocation allocation = HouseholdFoodAllocation.allocate(
                    settlement.id(), FOOD_PER_SETTLEMENT, demands.get(settlement.id()));
            if (allocation.consumable() > 0L) {
                changes.add(Settlements.ResourceChange.debit(settlement.id(), ResourceKind.FOOD,
                        allocation.consumable()));
            }
            for (HouseholdFoodAllocation.HouseholdShare share : allocation.households()) {
                foodResults.add(new Households.DailyFoodResult(share.householdId(),
                        share.demand(), share.allocated()));
            }
        }

        long bytes;
        long nanos;
        if (batched) {
            long start = System.nanoTime();
            bytes = allocatedBy(() -> {
                fixture.settlements.applyResourceChanges(changes);
                fixture.households.recordDailyFoodResults(foodResults);
            });
            nanos = System.nanoTime() - start;
        } else {
            long start = System.nanoTime();
            bytes = allocatedBy(() -> {
                fixture.settlements.applyResourceChanges(changes);
                for (Households.DailyFoodResult result : foodResults) {
                    fixture.households.recordDailyFoodResult(result);
                }
            });
            nanos = System.nanoTime() - start;
        }
        return new Commits(nanos, bytes);
    }

    /**
     * The demand walk, with the per-member liveness lookup the real pass makes, so this is the same
     * work and not a flattering stand-in.
     */
    private static Map<SettlementId, List<HouseholdFoodAllocation.Demand>> demandPass(
            Fixture fixture) {
        Map<SettlementId, List<HouseholdFoodAllocation.Demand>> demands = new LinkedHashMap<>();
        for (Household household : fixture.households.all()) {
            long living = 0L;
            for (PersonId member : household.members()) {
                Person person = fixture.persons.find(member).orElse(null);
                if (person != null && person.alive()) {
                    living++;
                }
            }
            demands.computeIfAbsent(household.settlementId(), key -> new ArrayList<>())
                    .add(new HouseholdFoodAllocation.Demand(household.id(), living));
        }
        return demands;
    }

    private static String millis(long nanos) {
        return String.format("%.3f ms", nanos / 1_000_000.0d);
    }

    private static String mib(long bytes) {
        return bytes < 0L ? "n/a" : String.format("%.2f MiB", bytes / 1_048_576.0d);
    }

    /**
     * Bytes one action allocated on this thread, or {@code -1} where the JVM does not support it.
     *
     * <p>The same probe the other harnesses use, so the allocation columns in PERFORMANCE.md are
     * measured the same way and comparable.
     */
    private static long allocatedBy(Runnable action) {
        if (ALLOCATIONS == null) {
            return -1L;
        }
        long before = ALLOCATIONS.getThreadAllocatedBytes(Thread.currentThread().threadId());
        action.run();
        return ALLOCATIONS.getThreadAllocatedBytes(Thread.currentThread().threadId()) - before;
    }

    private static final com.sun.management.ThreadMXBean ALLOCATIONS = allocationBean();

    private static com.sun.management.ThreadMXBean allocationBean() {
        java.lang.management.ThreadMXBean bean = ManagementFactory.getThreadMXBean();
        return bean instanceof com.sun.management.ThreadMXBean sun && sun.isThreadAllocatedMemorySupported()
                ? sun
                : null;
    }

    private record Fixture(Settlements settlements, Households households, Persons persons) {
    }

    /** A world of restored records: households and people shuffled, so ids do not follow order. */
    private static Fixture restoredWorld(int settlements, int householdsPerSettlement) {
        List<Settlement> settlementRecords = new ArrayList<>(settlements);
        for (int index = 1; index <= settlements; index++) {
            settlementRecords.add(new Settlement(SettlementId.of(index), "S" + index,
                    SimulationTime.ZERO,
                    WorldPosition.overworld(index % 4_096, index / 4_096),
                    100L, 200L, ResourceLedger.of(ResourceKind.FOOD, FOOD_PER_SETTLEMENT)));
        }

        int householdCount = settlements * householdsPerSettlement;
        List<Household> householdRecords = new ArrayList<>(householdCount);
        List<Person> personRecords = new ArrayList<>(householdCount * 2);
        long nextHouseholdId = 1L;
        long nextPersonId = 1L;
        for (int index = 1; index <= settlements; index++) {
            for (int within = 0; within < householdsPerSettlement; within++) {
                List<PersonId> members = new ArrayList<>(2);
                for (int member = 0; member < 2; member++) {
                    PersonId id = PersonId.of(nextPersonId++);
                    members.add(id);
                    personRecords.add(new Person(id, "P" + id.value(), SettlementId.of(index), true,
                            0L, false, List.of(), Optional.empty(), Optional.empty(),
                            PersonLocation.atSettlement(), Occupation.unassigned()));
                }
                householdRecords.add(new Household(HouseholdId.of(nextHouseholdId++),
                        SettlementId.of(index), members, Optional.empty()));
            }
        }
        Collections.shuffle(householdRecords, new Random(20260928L));
        Collections.shuffle(personRecords, new Random(20260929L));

        return new Fixture(Settlements.restore(settlementRecords),
                Households.restore(householdRecords), Persons.restore(personRecords));
    }
}
