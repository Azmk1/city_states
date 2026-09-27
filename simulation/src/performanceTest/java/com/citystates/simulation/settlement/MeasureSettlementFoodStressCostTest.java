package com.citystates.simulation.settlement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.FoodSecurity;
import com.citystates.simulation.household.FoodSecurity.DailyAllocation;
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
import java.util.List;
import java.util.Optional;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * What the settlement food-stress view costs, and whether it needs an index.
 *
 * <p>The question this harness exists to answer is specific: the shipped query filters the whole
 * world's household list to find one settlement's households before it derives anything, and the
 * obvious "improvement" is a maintained settlement-to-household index so the filter disappears. That
 * is only worth its invalidation cost if the filter is not cheap, so both shapes are timed.
 *
 * <p>The three figures, and why there are three:
 *
 * <ul>
 * <li><b>shipped query</b> — {@code foodStressOf}, what an operator command pays today. Walks every
 * household in the world, keeps one settlement's, derives the view. This is the number as shipped.
 * <li><b>settlement-local</b> — the same derivation handed only the settlement's own households, as
 * an index or a per-settlement collection would. This is the number an index would buy.
 * <li><b>filter walk alone</b> — the household filter with nothing derived, the part an index would
 * remove outright.
 * </ul>
 *
 * <p>One figure is deliberately <b>not</b> printed: the liveness share. It was measured as the gap
 * between two derivations differing only in their liveness function, and it is not stable at min-of-
 * rounds — a single query against a 200,000-household list is smaller than the run-to-run cache
 * noise, so the two derivations traded places between rounds and the "share" came out negative as
 * often as positive. The honest statement is that liveness is inside the walk and is not separately
 * measurable at this scale, rather than a number that changes sign.
 *
 * <p>The caller set matters: no whole-world caller exists — no subsystem reads the view, no daily
 * pass aggregates every settlement — so a whole-world figure would measure a caller nobody has
 * written and is not printed. An operator command asks one settlement. If a future consequence
 * subsystem needs every settlement's stress every day, <i>that</i> caller is what would earn a
 * batched derivation, and the settlement-local figure below is what it would be compared against.
 *
 * <p>Records are restored rather than created through the API, and the household and person records
 * are shuffled first, so their ids do not follow iteration order. One household of each settlement's
 * two is short and one is fed, so the walk takes both branches of the membership rule.
 */
class MeasureSettlementFoodStressCostTest {

    private static final int[] SCALES = {1_000, 10_000, 100_000};

    /** Two households per settlement, two living members each, so a settlement holds four people. */
    private static final int HOUSEHOLDS_PER_SETTLEMENT = 2;

    private static final int ROUNDS = 9;

    @Test
    void theOneSettlementQueryAtScale() {
        for (int settlements : SCALES) {
            Fixture fixture = restoredWorld(settlements, HOUSEHOLDS_PER_SETTLEMENT);
            // Warm-up, so the first timed call does not absorb class loading and JIT: an operator
            // command runs in a server that has been up for hours, and the honest figure is the
            // warm one.
            warmUp(fixture);

            long bestShipped = Long.MAX_VALUE;
            long bestLocal = Long.MAX_VALUE;
            long bestFilter = Long.MAX_VALUE;
            long bestAllocated = Long.MAX_VALUE;
            SettlementId probe = SettlementId.of(1L);
            List<Household> localList = localHouseholds(fixture, probe);
            for (int round = 0; round < ROUNDS; round++) {
                bestShipped = Math.min(bestShipped, timeOf(() ->
                        fixture.world().foodStressOf(probe)));
                bestLocal = Math.min(bestLocal, timeOf(() ->
                        SettlementFoodStress.of(probe, localList,
                                household -> livingMembers(fixture, household))));
                bestFilter = Math.min(bestFilter, timeOf(() ->
                        localHouseholds(fixture, probe)));
                bestAllocated = Math.min(bestAllocated, allocatedBy(() ->
                        fixture.world().foodStressOf(probe)));
            }

            // Sanity, not a threshold: every shape must produce the same view, or the comparison is
            // of three different amounts of work.
            SettlementFoodStress shipped = fixture.world().foodStressOf(probe);
            SettlementFoodStress local = SettlementFoodStress.of(probe, localList,
                    household -> livingMembers(fixture, household));
            assertEquals(shipped, local, "both shapes derive the same view");
            assertEquals(1L, shipped.shortHouseholds(), "one short household of the pair");
            assertEquals(2L, shipped.affectedPeople(), "its two living members");
            assertEquals(2L * settlements, fixture.world().households().size());

            System.out.println("foodstress n=" + settlements
                    + " households=" + (settlements * HOUSEHOLDS_PER_SETTLEMENT)
                    + " shippedQuery=" + micros(bestShipped)
                    + " settlementLocal=" + micros(bestLocal)
                    + " filterWalkAlone=" + micros(bestFilter)
                    + " allocated=" + (bestAllocated == Long.MAX_VALUE
                            ? "n/a" : bestAllocated + " B")
                    + " drillDown=" + shipped.shortHouseholdIds().size());
        }
    }

    @Test
    void theViewIsWhatItClaimsToBe() {
        Fixture fixture = restoredWorld(1_000, HOUSEHOLDS_PER_SETTLEMENT);
        SettlementFoodStress stress = fixture.world().foodStressOf(SettlementId.of(1L));
        // Two households, one short one fed, two living members each: the numbers must add up to the
        // fixture, or the timing above was a timing of something else.
        assertEquals(2L, stress.households());
        assertEquals(1L, stress.shortHouseholds());
        assertEquals(2L, stress.affectedPeople());
        assertEquals(4L, stress.currentDemand());
        assertEquals(3L, stress.currentAllocated());
        assertEquals(1L, stress.currentShortfall());
        assertEquals(0L, stress.unknownEpisodeHouseholds());
        assertTrue(stress.knownEpisode().isPresent());
        assertEquals(1L, stress.knownEpisode().orElseThrow().households());
        assertEquals(3L, stress.longestShortageStreak(), "the fixture's built-in episode");
    }

    // ----------------------------------------------------------------------------------------
    // Harness
    // ----------------------------------------------------------------------------------------

    private record Fixture(Settlements settlements, Households households, Persons persons,
            WorldSimulation world) {
    }

    private static long timeOf(java.util.function.Supplier<?> action) {
        long start = System.nanoTime();
        action.get();
        return System.nanoTime() - start;
    }

    private static long allocatedBy(java.util.function.Supplier<?> action) {
        com.sun.management.ThreadMXBean bean = allocationBean();
        if (bean == null) {
            return Long.MAX_VALUE;
        }
        long threadId = Thread.currentThread().threadId();
        long before = bean.getThreadAllocatedBytes(threadId);
        action.get();
        return bean.getThreadAllocatedBytes(threadId) - before;
    }

    /**
     * The households of one settlement, materialized: the input an index or a per-settlement
     * collection would hand the derivation without a world-wide walk.
     */
    private static List<Household> localHouseholds(Fixture fixture, SettlementId id) {
        List<Household> local = new ArrayList<>();
        for (Household household : fixture.world().households().all()) {
            if (household.settlementId().equals(id)) {
                local.add(household);
            }
        }
        return local;
    }

    /**
     * The liveness count for the derivation, read from the harness's own restored person store.
     *
     * <p>Deliberately the same walk the core's {@code HouseholdConsumptionSubsystem.livingMembers}
     * makes — find each member, count the alive ones — rather than a call through the world, so the
     * settlement-local timing measures the derivation and not a second query on top of it.
     */
    private static long livingMembers(Fixture fixture, Household household) {
        long living = 0L;
        for (PersonId member : household.members()) {
            Person person = fixture.persons().find(member).orElse(null);
            if (person != null && person.alive()) {
                living++;
            }
        }
        return living;
    }

    /** Two living members per household; the first of the pair is short, the second is fed. */
    private static Fixture restoredWorld(int settlements, int householdsPerSettlement) {
        List<Settlement> settlementRecords = new ArrayList<>(settlements);
        for (int index = 1; index <= settlements; index++) {
            settlementRecords.add(new Settlement(SettlementId.of(index), "S" + index,
                    SimulationTime.ZERO,
                    WorldPosition.overworld(index % 4_096, index / 4_096),
                    100L, 200L, ResourceLedger.of(ResourceKind.FOOD, 10L)));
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
                // One household of the pair short, one fed: both branches of the membership rule,
                // in every settlement, so the walk never degenerates into a single case.
                boolean shortHousehold = within == 0;
                FoodSecurity security = shortHousehold
                        ? new FoodSecurity(Optional.of(new DailyAllocation(2L, 1L)), 3L,
                                Optional.of(new FoodSecurity.ShortageEpisode(6L, 3L)))
                        : new FoodSecurity(Optional.of(new DailyAllocation(2L, 2L)), 0L,
                                Optional.empty());
                householdRecords.add(new Household(HouseholdId.of(nextHouseholdId++),
                        SettlementId.of(index), members, Optional.empty(), security));
            }
        }
        Collections.shuffle(householdRecords, new Random(20260926L));
        Collections.shuffle(personRecords, new Random(20260927L));

        Households households = Households.restore(householdRecords);
        Settlements restoredSettlements = Settlements.restore(settlementRecords);
        Persons persons = Persons.restore(personRecords);
        WorldSimulation world = new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, unreadableWorld(), restoredSettlements,
                        WorldHistory.empty(), new SimulationRandom(424242L), persons,
                        com.citystates.simulation.building.Buildings.empty(), households),
                List.of());
        return new Fixture(restoredSettlements, households, persons, world);
    }

    private static WorldView unreadableWorld() {
        return new WorldView() {
            @Override
            public long worldGameTime() {
                throw new AssertionError("a query must not read the Minecraft clock");
            }

            @Override
            public boolean isChunkLoaded(int chunkX, int chunkZ) {
                throw new AssertionError("a query must not inspect or load chunks");
            }
        };
    }

    private static void warmUp(Fixture fixture) {
        for (int round = 0; round < 50; round++) {
            fixture.world().foodStressOf(SettlementId.of(1L));
        }
    }

    private static String micros(long nanos) {
        return String.format("%.3f us", nanos / 1_000.0d);
    }

    private static com.sun.management.ThreadMXBean allocationBean() {
        java.lang.management.ThreadMXBean bean = ManagementFactory.getThreadMXBean();
        return bean instanceof com.sun.management.ThreadMXBean sun
                && sun.isThreadAllocatedMemorySupported() ? sun : null;
    }
}
