package com.citystates.simulation.settlement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldPosition;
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
import java.lang.management.ThreadMXBean;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * What the daily allocation actually costs, on a fixture shaped like real small households.
 *
 * <p>Three phases are timed separately, because they are three different shapes and the interesting
 * question is which one dominates: the linear demand walk, the proportional arithmetic plus — when a
 * settlement is short — a sort of that settlement's households, and the immutable-rebuild batch that
 * has now earned its own measurement twice.
 *
 * <p>Records are restored rather than created through the API, so the fixture is not what is being
 * timed. The store is deliberately <b>scarce</b>: measuring the abundant case would flatter the
 * largest-remainder ranking and hide the cost that actually happens in a famine, because with a
 * full store every remainder is zero and the sort never runs.
 *
 * <p>The households are restored in a shuffled order with ids that do not follow it, so a result
 * that leaked iteration order into the allocation could not pass the assertions by accident.
 */
class MeasureHouseholdFoodAllocationCostTest {

    private static final int[] SCALES = {1_000, 10_000, 100_000};

    /** Few enough that 100,000 settlements still finishes, enough that the small scale means something. */
    private static final int ROUNDS = 5;

    /** Every household has this many living members, so two households demand four. */
    private static final long DEMAND_PER_HOUSEHOLD = 2L;

    /**
     * Scarce on purpose: three units against a demand of four means every settlement is short, every
     * household has a nonzero remainder, and the ranking genuinely runs.
     */
    private static final long FOOD_PER_SETTLEMENT = 3L;

    @Test
    void theDailyAllocationPassAtScale() {
        for (int settlements : SCALES) {
            int householdsPerSettlement = 2;
            // Two fixtures, because the batch mutates and the other two phases must not be. The
            // demand walk and the allocation are pure reads, so they are timed repeatedly against
            // the same world; the batch spends the world's food, so it gets a world of its own and a
            // single round. That world holds settlements and nothing else — the batch's cost is a
            // function of the settlement records alone, and carrying 400,000 people through it as
            // well is heap the measurement does not need.
            Fixture readOnly = restoredWorld(settlements, householdsPerSettlement);
            Settlements forBatch = restoredSettlements(settlements);

            long derive = Long.MAX_VALUE;
            long allocate = Long.MAX_VALUE;
            long allocatedHere = 0L;
            long householdsHere = 0L;

            for (int round = 0; round < ROUNDS; round++) {
                long start = System.nanoTime();
                Map<SettlementId, List<HouseholdFoodAllocation.Demand>> demands =
                        demandPass(readOnly);
                long afterDerive = System.nanoTime();

                long allocatedRound = 0L;
                long householdsRound = 0L;
                for (Settlement settlement : readOnly.settlements.all()) {
                    HouseholdFoodAllocation allocation = HouseholdFoodAllocation.allocate(
                            settlement.id(), FOOD_PER_SETTLEMENT, demands.get(settlement.id()));
                    allocatedRound += allocation.totalAllocated();
                    householdsRound += allocation.households().size();
                }
                long afterAllocate = System.nanoTime();
                derive = Math.min(derive, afterDerive - start);
                allocate = Math.min(allocate, afterAllocate - afterDerive);
                allocatedHere = allocatedRound;
                householdsHere = householdsRound;
            }

            // The batch, once, against a world that has not yet been spent.
            List<Settlements.ResourceChange> changes = new ArrayList<>(settlements);
            for (Settlement settlement : forBatch.all()) {
                HouseholdFoodAllocation allocation = HouseholdFoodAllocation.allocate(
                        settlement.id(), FOOD_PER_SETTLEMENT,
                        List.of(new HouseholdFoodAllocation.Demand(HouseholdId.of(1L),
                                DEMAND_PER_HOUSEHOLD * householdsPerSettlement)));
                if (allocation.consumable() > 0L) {
                    changes.add(Settlements.ResourceChange.debit(settlement.id(),
                            ResourceKind.FOOD, allocation.consumable()));
                }
            }
            long batchStart = System.nanoTime();
            long bytes = allocatedBy(() -> forBatch.applyResourceChanges(changes));
            long batch = System.nanoTime() - batchStart;

            System.out.println("allocation n=" + settlements
                    + " households=" + householdsHere
                    + " deriveDemand=" + millis(derive)
                    + " allocate=" + millis(allocate)
                    + " batch=" + millis(batch)
                    + " total=" + millis(derive + allocate + batch)
                    + " allocCount=" + householdsHere
                    + " consumed=" + allocatedHere
                    + " batchAlloc=" + mib(bytes)
                    + " nsPerHousehold=" + fixed(allocate / Math.max(1L, householdsHere)));

            assertEquals((long) settlements * householdsPerSettlement, householdsHere,
                    "the fixture holds one demand row per household");
            assertEquals(Math.min(DEMAND_PER_HOUSEHOLD * householdsPerSettlement, FOOD_PER_SETTLEMENT)
                    * settlements, allocatedHere,
                    "each settlement consumes exactly its store against a demand of "
                            + (DEMAND_PER_HOUSEHOLD * householdsPerSettlement)
                            + ", and no unit is lost or invented");
            assertEquals(0L, forBatch.all().get(0).resources().quantity(ResourceKind.FOOD),
                    "and the batch actually spent the store");
        }
    }

    /**
     * What the largest-remainder ranking costs as a settlement's household count grows.
     *
     * <p>The brief's question is whether the sort's {@code O(H log H)} matters. The interesting axis
     * is <i>households per settlement</i>, not households in the world, because the ranking is
     * settlement-local: it never sorts across settlements. So this holds the world's total
     * households fixed at 200,000 and varies {@code h} from 2 to 128, which makes the per-household
     * cost directly comparable across the four sizes and shows the sort factor as it actually
     * applies.
     *
     * <p>Every settlement is short by one unit, so no settlement's remainders are all zero and the
     * ranking genuinely runs rather than being skipped.
     */
    @Test
    void theRemainderRankingAsASettlementGrows() {
        int totalHouseholds = 200_000;
        for (int householdsPerSettlement : new int[] {2, 8, 32, 128}) {
            int settlements = totalHouseholds / householdsPerSettlement;
            Fixture fixture = restoredWorld(settlements, householdsPerSettlement);
            Map<SettlementId, List<HouseholdFoodAllocation.Demand>> demands = demandPass(fixture);
            long demandPerSettlement = DEMAND_PER_HOUSEHOLD * householdsPerSettlement;
            long households = (long) settlements * householdsPerSettlement;

            long derive = Long.MAX_VALUE;
            long allocate = Long.MAX_VALUE;
            long allocated = 0L;
            for (int round = 0; round < ROUNDS; round++) {
                long start = System.nanoTime();
                demandPass(fixture);
                long afterDerive = System.nanoTime();
                long consumed = 0L;
                for (Settlement settlement : fixture.settlements.all()) {
                    // One short of the full demand, so no settlement's remainders are all zero.
                    consumed += HouseholdFoodAllocation.allocate(settlement.id(),
                            demandPerSettlement - 1L, demands.get(settlement.id())).consumable();
                }
                long afterAllocate = System.nanoTime();
                derive = Math.min(derive, afterDerive - start);
                allocate = Math.min(allocate, afterAllocate - afterDerive);
                allocated = consumed;
            }

            System.out.println("ranking settlements=" + settlements
                    + " householdsPerSettlement=" + householdsPerSettlement
                    + " totalHouseholds=" + households
                    + " deriveDemand=" + millis(derive)
                    + " allocateWithRanking=" + millis(allocate)
                    + " nsPerHousehold=" + fixed(allocate / households));

            assertEquals((demandPerSettlement - 1L) * settlements, allocated,
                    "a settlement one short consumes all but one of what it owes");
        }
    }

    /**
     * What an uncontested settlement costs, against one that is one unit short.
     *
     * <p>When the store covers the demand every remainder is zero, so there is nothing to rank and
     * the sort is skipped — which is why the abundant case is cheap and the scarce case is not. The
     * two are printed for the record and the <i>correctness</i> is asserted; the timings are
     * deliberately not compared, because a threshold on wall-clock time is exactly the kind of
     * assertion that turns a slow CI machine into a red build and stops meaning anything.
     */
    @Test
    void anUncontestedSettlementSkipsTheRanking() {
        Fixture fixture = restoredWorld(10_000, 4);
        Map<SettlementId, List<HouseholdFoodAllocation.Demand>> demands = demandPass(fixture);
        long perSettlement = DEMAND_PER_HOUSEHOLD * 4L;

        long abundant = Long.MAX_VALUE;
        long scarce = Long.MAX_VALUE;
        HouseholdFoodAllocation abundantSample = null;
        HouseholdFoodAllocation scarceSample = null;
        for (int round = 0; round < ROUNDS; round++) {
            long start = System.nanoTime();
            for (Settlement settlement : fixture.settlements.all()) {
                abundantSample = HouseholdFoodAllocation.allocate(settlement.id(), perSettlement,
                        demands.get(settlement.id()));
            }
            abundant = Math.min(abundant, System.nanoTime() - start);

            start = System.nanoTime();
            for (Settlement settlement : fixture.settlements.all()) {
                scarceSample = HouseholdFoodAllocation.allocate(settlement.id(), perSettlement - 1L,
                        demands.get(settlement.id()));
            }
            scarce = Math.min(scarce, System.nanoTime() - start);
        }

        System.out.println("uncontested n=10000 abundant=" + millis(abundant)
                + " oneShort=" + millis(scarce));

        assertEquals(perSettlement, abundantSample.consumable(),
                "a store that covers the demand is consumed whole");
        assertEquals(0L, abundantSample.totalShortfall(),
                "so nothing goes short and every household gets everything it asked for");
        assertTrue(abundantSample.shortfalls().isEmpty(), "which is the same statement per household");
        assertEquals(perSettlement - 1L, scarceSample.consumable(),
                "one unit short, one unit less is consumed");
        assertEquals(1L, scarceSample.totalShortfall(),
                "and the whole shortfall falls on exactly one household");
        assertEquals(1, scarceSample.shortfalls().size(),
                "so three of the four households are unaffected and one is short by a single unit");
    }

    // ------------------------------------------------------------------------------------------
    // Harness
    // ------------------------------------------------------------------------------------------

    /**
     * The demand walk, measured on its own and with the liveness lookups the real pass makes.
     *
     * <p>Each member costs a {@code Persons.find}, so this is the same work the daily pass does and
     * the figure is comparable with the consumption measurement rather than flattering it with a
     * fixed demand that skips the lookup.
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
     * <p>The same probe the harvest and ledger harnesses use, so the allocation columns in
     * PERFORMANCE.md are measured the same way and comparable.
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

    private static String fixed(long nanos) {
        return String.format("%.1f ns", (double) nanos);
    }

    private record Fixture(Settlements settlements, Households households, Persons persons) {
    }

    /** Settlements alone, each holding a store of {@link #FOOD_PER_SETTLEMENT}, for the batch. */
    private static Settlements restoredSettlements(int settlements) {
        List<Settlement> records = new ArrayList<>(settlements);
        for (int index = 1; index <= settlements; index++) {
            records.add(new Settlement(SettlementId.of(index), "S" + index, SimulationTime.ZERO,
                    WorldPosition.overworld(index % 4_096, index / 4_096), 100L, 200L,
                    ResourceLedger.of(ResourceKind.FOOD, FOOD_PER_SETTLEMENT)));
        }
        return Settlements.restore(records);
    }

    /**
     * A world of restored records: households shuffled, and ids that do not follow that order.
     *
     * <p>Every household gets two <b>living</b> members, so the demand walk does the lookups a real
     * world does rather than finding nobody.
     */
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
        Collections.shuffle(householdRecords, new Random(20260926L));
        Collections.shuffle(personRecords, new Random(20260927L));

        return new Fixture(Settlements.restore(settlementRecords),
                Households.restore(householdRecords), Persons.restore(personRecords));
    }
}
