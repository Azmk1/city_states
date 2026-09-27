package com.citystates.simulation.settlement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
 *
 * <p>The episode's arithmetic is measured as the gap between two loops of the <i>same</i> shape run
 * in the <i>same</i> phase: one applying each day's result to a household that is short for the
 * first time and therefore <i>starts</i> an episode, the other applying the same results to
 * households already carrying one and therefore <i>adds</i> two exact sums to it. Both are walked
 * once untimed before either is measured, because measured in the order written the first came out
 * about five times slower than the second and swapping the loops swapped the numbers with them —
 * at this size the result list is several megabytes and whichever loop walks it first pays for it.
 * The second commit is printed as the whole accumulating write but is deliberately <b>not</b>
 * differenced against the first commit, which pays for a fresh collection's growth and its garbage.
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

    /** How long an episode the accumulating loop is carrying, so its arithmetic is the real one. */
    private static final int EPISODE_DAYS_CARRIED = 5;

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
            long accumulateArithmetic = Long.MAX_VALUE;
            long results = 0L;
            long householdsHere;
            {
                Fixture readOnly = restoredWorld(settlements, householdsPerSettlement);
                householdsHere = readOnly.households.all().size();
                // Before either loop is timed, and on a small scratch fixture. The update rule's
                // compilation otherwise lands on whichever loop runs first, and min-of-rounds does
                // not fix that: it happens in round zero, so every round inherits it.
                warmUpUpdateRule();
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

                    // The update rule on its own, with no collection involved at all, in the two
                    // branches that are not the same amount of work. The first loop is a household's
                    // first shortage day, which *starts* an episode; the second is the sixth, which
                    // *adds* two exact sums to one.
                    //
                    // Each loop is walked once untimed before either is measured. That is not
                    // decoration: measured in the order written, the first loop came out around five
                    // times slower than the second, and swapping the two loops swapped the numbers
                    // with them. The cause is the result list, not the arithmetic — at 100,000
                    // settlements it is 200,000 records, several megabytes, and whichever loop walks
                    // it first pays for pulling it in while the second finds it already warm. With
                    // both walked first, neither figure is measuring the other's cache misses.
                    FoodSecurity[] running = withEpisode(foodResults, EPISODE_DAYS_CARRIED);
                    for (int index = 0; index < foodResults.size(); index++) {
                        Households.DailyFoodResult result = foodResults.get(index);
                        running[index].afterDay(result.demand(), result.allocated());
                    }
                    for (Households.DailyFoodResult result : foodResults) {
                        FoodSecurity.UNOBSERVED.afterDay(result.demand(), result.allocated());
                    }
                    long afterFirstDay = System.nanoTime();
                    for (Households.DailyFoodResult result : foodResults) {
                        FoodSecurity.UNOBSERVED.afterDay(result.demand(), result.allocated());
                    }
                    long afterArithmetic = System.nanoTime();
                    for (int index = 0; index < foodResults.size(); index++) {
                        Households.DailyFoodResult result = foodResults.get(index);
                        running[index].afterDay(result.demand(), result.allocated());
                    }
                    long afterAccumulate = System.nanoTime();

                    derive = Math.min(derive, afterDerive - start);
                    allocate = Math.min(allocate, afterAllocate - afterDerive);
                    updateArithmetic = Math.min(updateArithmetic, afterArithmetic - afterFirstDay);
                    accumulateArithmetic = Math.min(accumulateArithmetic,
                            afterAccumulate - afterArithmetic);
                    results = foodResults.size();
                }
            }

            // The commit, once, against a world that has not been written yet, and then a second
            // commit on the same world after restocking it.
            //
            // The two are the measurement this harness now exists for. On the first day a household
            // that goes short *starts* an episode, and on the second it *adds* to one — the two
            // `addExact` calls and the extra record are the whole of the new arithmetic, and a
            // first-day-only figure would never execute them. Same world, same data, same code path,
            // one day apart, so the pair is a like-for-like reading of what accumulating an episode
            // costs rather than a difference between two different pieces of work.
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

            // Only after the like-for-like comparison above, which needs the batch world to still
            // be holding day one.
            restock(forBatch);
            Commits accumulating = commitOnce(forBatch, true);

            System.out.println("foodsecurity n=" + settlements
                    + " households=" + householdsHere
                    + " deriveDemand=" + millis(derive)
                    + " buildResults=" + millis(allocate)
                    + " updateArithmetic=" + millis(updateArithmetic)
                    + " accumulateArithmetic=" + millis(accumulateArithmetic)
                    + " episodeArithmetic=" + millis(accumulateArithmetic - updateArithmetic)
                    + " resultCount=" + results
                    + " batchedCommit=" + millis(batched.nanos)
                    + " batchedAlloc=" + mib(batched.bytes)
                    + " secondDayCommit=" + millis(accumulating.nanos)
                    + naiveColumns
                    + " totalPass=" + millis(derive + allocate + updateArithmetic
                            + batched.nanos + accumulating.nanos));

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
                // One day of an episode, so the totals are that day's own numbers and nothing else.
                assertTrue(security.episodeSeverityKnown(),
                        "an episode the simulation watched from its first day is a known one");
                assertEquals(security.lastDay().orElseThrow().demand(), security.episodeDemand());
                assertEquals(security.lastDay().orElseThrow().allocated(),
                        security.episodeAllocated());
            } else {
                fedHouseholds++;
                assertEquals(0L, security.consecutiveShortageDays());
                assertFalse(security.episodeSeverityKnown(),
                        "a household made whole has no episode, and an ended one is not kept");
            }
        }
        // Three food against a demand of four: each settlement's two households of two tie on
        // remainder, so one is made whole and one gets a single unit, and both branches of the streak
        // rule are exercised across the world. Two thousand households, one short per settlement.
        assertEquals(1_000L, shortHouseholds, "one household per settlement went short");
        assertEquals(1_000L, fedHouseholds, "and the other was made whole, both branches of the rule");
        assertEquals(0L, fixture.settlements.all().get(0).resources().quantity(ResourceKind.FOOD),
                "and the food left the ledger");

        // A second day on the same world is the accumulating branch, and the totals must now be the
        // sum of two days rather than the last one. This is what the second timing above measures.
        restock(fixture);
        commitOnce(fixture, true);

        long twoDayEpisodes = 0L;
        for (Household household : fixture.households.all()) {
            FoodSecurity security = household.foodSecurity();
            if (security.consecutiveShortageDays() == 2L) {
                twoDayEpisodes++;
                assertEquals(2L * security.lastDay().orElseThrow().demand(), security.episodeDemand(),
                        "a household of the same size on both days accumulates twice its demand");
                assertEquals(2L * security.lastDay().orElseThrow().allocated(),
                        security.episodeAllocated());
            }
        }
        assertEquals(1_000L, twoDayEpisodes,
                "and a household made whole on the second day starts over rather than accumulating");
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

    /**
     * Runs both branches of the update rule until they stop being compiled, and discards the answer.
     *
     * <p>Deliberately the same two loops in the same order as the timed ones, on a fixture far
     * smaller than either scale, so the only thing the timed loops then differ on is the branch.
     */
    private static void warmUpUpdateRule() {
        List<Households.DailyFoodResult> scratch = new ArrayList<>();
        for (int index = 0; index < 4_096; index++) {
            scratch.add(new Households.DailyFoodResult(HouseholdId.of(index + 1L), 2L, 1L));
        }
        FoodSecurity[] running = withEpisode(scratch, EPISODE_DAYS_CARRIED);
        for (int round = 0; round < 50; round++) {
            for (Households.DailyFoodResult result : scratch) {
                FoodSecurity.UNOBSERVED.afterDay(result.demand(), result.allocated());
            }
            for (int index = 0; index < scratch.size(); index++) {
                Households.DailyFoodResult result = scratch.get(index);
                running[index].afterDay(result.demand(), result.allocated());
            }
        }
    }

    /**
     * One household record per result, each already carrying a five-day shortage episode.
     *
     * <p>Built by running the real update rule, not by constructing records by hand, so the loop
     * being timed is adding to records of exactly the shape the daily pass produces.
     */
    private static FoodSecurity[] withEpisode(List<Households.DailyFoodResult> results, int days) {
        FoodSecurity[] running = new FoodSecurity[results.size()];
        for (int index = 0; index < results.size(); index++) {
            Households.DailyFoodResult result = results.get(index);
            FoodSecurity security = FoodSecurity.UNOBSERVED;
            for (int day = 0; day < days; day++) {
                security = security.afterDay(result.demand(), result.allocated());
            }
            running[index] = security;
        }
        return running;
    }

    /**
     * Puts the store back to {@link #FOOD_PER_SETTLEMENT} everywhere, outside any timed region.
     *
     * <p>Without it the second day would allocate nothing at all, every household would go short
     * rather than splitting as it does now, and the second timing would be measuring a different
     * distribution of work from the first instead of the same work one episode further along.
     */
    private static void restock(Fixture fixture) {
        List<Settlements.ResourceChange> restock = new ArrayList<>(
                fixture.settlements.all().size());
        for (Settlement settlement : fixture.settlements.all()) {
            restock.add(Settlements.ResourceChange.credit(settlement.id(), ResourceKind.FOOD,
                    FOOD_PER_SETTLEMENT));
        }
        fixture.settlements.applyResourceChanges(restock);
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
