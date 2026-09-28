package com.citystates.simulation.settlement;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.person.Occupation;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.person.PersonLocation;
import com.citystates.simulation.person.Persons;
import com.citystates.simulation.resource.ResourceLedger;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * What the demographic-coverage view costs, and whether it needs an index.
 *
 * <p>The question this harness exists to answer is specific: the shipped query filters the world's
 * whole person list and then the world's whole household list to find one settlement's people and
 * households, and two "obvious" indexes could remove those filters — a settlement-to-person index
 * and a settlement-to-household index. An index is only worth its invalidation cost if the filter is
 * not cheap, so the shapes are timed separately rather than assumed.
 *
 * <p>The figures, and why each is separate:
 *
 * <ul>
 * <li><b>shipped query</b> — {@code demographicCoverageOf}, what an operator command pays today.
 * Walks every person and every household in the world, keeps one settlement's, derives the view.
 * <li><b>person filter alone</b> — the world-wide person scan filtered to one settlement and
 * counted by liveness, with nothing else derived. This is the part a person index would remove.
 * <li><b>household filter alone</b> — the world-wide household scan filtered to one settlement with
 * its member ids collected into the membership set. This is the classification input, and the part
 * a household index would remove.
 * <li><b>settlement-local derivation</b> — the same derivation handed only the settlement's own
 * people and households, as an index or a per-settlement collection would. This is the number an
 * index would buy.
 * </ul>
 *
 * <p>The caller set matters: no whole-world caller exists — no subsystem reads the view, no daily
 * pass aggregates every settlement — so a whole-world figure would measure a caller nobody has
 * written and is not printed. An operator command asks one settlement. If a future demographic
 * subsystem needs every settlement's coverage every day, <i>that</i> caller is what would earn a
 * batched derivation, and the settlement-local figure below is what it would be compared against.
 *
 * <p>Records are restored rather than created through the API, and the person and household records
 * are shuffled first, so their ids do not follow iteration order. Each settlement carries a mixture
 * that exercises every bucket: two householded living members plus a householded dead one in the
 * first household, one householded living member in the second, an unhouseholded living identity
 * and an unhouseholded dead one — four living and two dead records, three of the living ones
 * householded.
 */
class MeasureDemographicCoverageCostTest {

    private static final int[] SCALES = {1_000, 10_000, 100_000};

    /** Six identities per settlement: four living (three householded, one not) and two dead. */
    private static final int PEOPLE_PER_SETTLEMENT = 6;

    /**
     * What each settlement record in the fixture claims, which is deliberately **not** the four living
     * identities it holds: it is the stale-count shape a file has before it is loaded, and the load
     * recomputes it. The harness reads the count from the world everywhere, which is what keeps the two
     * derivation shapes comparable after the transition ({@code docs/adr/0035-demographic-authority.md}).
     */
    private static final long STALE_STORED_POPULATION = 100L;

    /** The four living identities the fixture gives every settlement, and so what its count becomes. */
    private static final long LIVING_PER_SETTLEMENT = 4L;

    private static final int ROUNDS = 9;

    @Test
    void theOneSettlementQueryAtScale() {
        for (int settlements : SCALES) {
            Fixture fixture = restoredWorld(settlements);
            // Warm-up, so the first timed call does not absorb class loading and JIT: an operator
            // command runs in a server that has been up for hours, and the honest figure is the
            // warm one.
            warmUp(fixture);

            long bestShipped = Long.MAX_VALUE;
            long bestPersonWalk = Long.MAX_VALUE;
            long bestHouseholdWalk = Long.MAX_VALUE;
            long bestLocal = Long.MAX_VALUE;
            long bestAllocated = Long.MAX_VALUE;
            SettlementId probe = SettlementId.of(1L);
            List<Person> localPeople = localPeople(fixture, probe);
            List<Household> localHouseholds = localHouseholds(fixture, probe);
            for (int round = 0; round < ROUNDS; round++) {
                bestShipped = Math.min(bestShipped, timeOf(() ->
                        fixture.world().demographicCoverageOf(probe)));
                bestPersonWalk = Math.min(bestPersonWalk, timeOf(() ->
                        livingPeopleOf(fixture, probe)));
                bestHouseholdWalk = Math.min(bestHouseholdWalk, timeOf(() ->
                        memberSetOf(fixture, probe)));
                bestLocal = Math.min(bestLocal, timeOf(() ->
                        DemographicCoverage.of(probe, storedPopulation(fixture, probe), localPeople,
                                localHouseholds)));
                bestAllocated = Math.min(bestAllocated, allocatedBy(() ->
                        fixture.world().demographicCoverageOf(probe)));
            }

            // Sanity, not a threshold: every shape must produce the same view, or the comparison is
            // of different amounts of work.
            DemographicCoverage shipped = fixture.world().demographicCoverageOf(probe).orElseThrow();
            DemographicCoverage local = DemographicCoverage.of(probe, storedPopulation(fixture, probe),
                    localPeople, localHouseholds);
            assertEquals(shipped, local, "both shapes derive the same view");
            assertEquals(3L, shipped.householdedLiving());
            assertEquals(1L, shipped.unhouseholdedLiving());
            assertEquals(4L, shipped.livingPersonRecords());
            assertEquals(2L, shipped.deadPersonRecords());

            System.out.println("demographic-coverage n=" + settlements
                    + " people=" + fixture.world().persons().size()
                    + " households=" + fixture.world().households().size()
                    + " shippedQuery=" + micros(bestShipped)
                    + " personFilterAlone=" + micros(bestPersonWalk)
                    + " householdWalkAlone=" + micros(bestHouseholdWalk)
                    + " settlementLocal=" + micros(bestLocal)
                    + " allocated=" + (bestAllocated == Long.MAX_VALUE
                            ? "n/a" : bestAllocated + " B")
                    + " gap=" + shipped.representationGap());
        }
    }

    @Test
    void theViewIsWhatItClaimsToBe() {
        Fixture fixture = restoredWorld(1_000);
        DemographicCoverage coverage = fixture.world()
                .demographicCoverageOf(SettlementId.of(1L)).orElseThrow();
        // The fixture's exact shape must come back out, or the timing above was a timing of
        // something else. The aggregate is the identity count and not the file's stale hundred: the
        // world reconciled it as it loaded, which is the behaviour the query is being measured
        // against rather than something the harness may assume away.
        assertEquals(LIVING_PER_SETTLEMENT, coverage.aggregatePopulation());
        assertEquals(0L, coverage.representationGap());
        assertEquals(6L, coverage.personRecords());
        assertEquals(4L, coverage.livingPersonRecords());
        assertEquals(2L, coverage.deadPersonRecords());
        assertEquals(3L, coverage.householdedLiving());
        assertEquals(1L, coverage.unhouseholdedLiving());
        assertEquals(3L, coverage.householdFoodConsumers());
        assertEquals(6L * 1_000L, fixture.world().persons().size());
        assertEquals(2L * 1_000L, fixture.world().households().size());
        assertEquals(0, fixture.world().history().size(),
                "restoring a fixture must not record facts for the view to read");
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
     * The world-wide person scan, filtered to the probe's living identities.
     *
     * <p>Deliberately the same stream shape {@code demographicCoverageOf} uses, so the figure is
     * the share the shipped query pays for that half rather than a faster loop nobody ships.
     */
    private static long livingPeopleOf(Fixture fixture, SettlementId id) {
        long living = 0L;
        java.util.Iterator<Person> people = fixture.persons().all().stream()
                .filter(person -> person.settlementId().equals(id)).iterator();
        while (people.hasNext()) {
            if (people.next().alive()) {
                living++;
            }
        }
        return living;
    }

    /**
     * The world-wide household scan, filtered to the probe, with its member ids collected: the
     * membership classification's input, in the same stream shape the shipped query uses.
     */
    private static Set<PersonId> memberSetOf(Fixture fixture, SettlementId id) {
        Set<PersonId> members = new HashSet<>();
        java.util.Iterator<Household> households = fixture.households().all().stream()
                .filter(household -> household.settlementId().equals(id)).iterator();
        while (households.hasNext()) {
            members.addAll(households.next().members());
        }
        return members;
    }

    private static List<Person> localPeople(Fixture fixture, SettlementId id) {
        List<Person> local = new ArrayList<>();
        for (Person person : fixture.persons().all()) {
            if (person.settlementId().equals(id)) {
                local.add(person);
            }
        }
        return local;
    }

    private static List<Household> localHouseholds(Fixture fixture, SettlementId id) {
        List<Household> local = new ArrayList<>();
        for (Household household : fixture.households().all()) {
            if (household.settlementId().equals(id)) {
                local.add(household);
            }
        }
        return local;
    }

    /**
     * The fixture: per settlement, one household with two living members and a dead one, one
     * household with a living member, an unhouseholded living identity and an unhouseholded dead
     * one. Every bucket of the view is non-empty, and the two dead records test that a retained
     * identity is classified once whether or not it is in a household.
     */
    private static Fixture restoredWorld(int settlements) {
        List<Settlement> settlementRecords = new ArrayList<>(settlements);
        for (int index = 1; index <= settlements; index++) {
            settlementRecords.add(new Settlement(SettlementId.of(index), "S" + index,
                    SimulationTime.ZERO, WorldPosition.overworld(index % 4_096, index / 4_096),
                    STALE_STORED_POPULATION, Settlement.MAX_CAPACITY, ResourceLedger.EMPTY));
        }

        List<Household> householdRecords = new ArrayList<>(settlements * 2);
        List<Person> personRecords = new ArrayList<>(settlements * PEOPLE_PER_SETTLEMENT);
        long nextHouseholdId = 1L;
        long nextPersonId = 1L;
        for (int index = 1; index <= settlements; index++) {
            SettlementId settlementId = SettlementId.of(index);
            PersonId firstLiving = personRecord(personRecords, nextPersonId++, settlementId, true);
            PersonId secondLiving = personRecord(personRecords, nextPersonId++, settlementId, true);
            PersonId deadMember = personRecord(personRecords, nextPersonId++, settlementId, false);
            PersonId secondHouseholdLiving = personRecord(personRecords, nextPersonId++,
                    settlementId, true);
            personRecord(personRecords, nextPersonId++, settlementId, true);
            personRecord(personRecords, nextPersonId++, settlementId, false);
            householdRecords.add(new Household(HouseholdId.of(nextHouseholdId++), settlementId,
                    List.of(firstLiving, secondLiving, deadMember), Optional.empty()));
            householdRecords.add(new Household(HouseholdId.of(nextHouseholdId++), settlementId,
                    List.of(secondHouseholdLiving), Optional.empty()));
        }
        Collections.shuffle(householdRecords, new Random(20260926L));
        Collections.shuffle(personRecords, new Random(20260927L));

        Households households = Households.restore(householdRecords);
        Settlements restoredSettlements = Settlements.restore(settlementRecords);
        Persons persons = Persons.restore(personRecords);
        WorldSimulation world = new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, unreadableWorld(), restoredSettlements,
                        WorldHistory.empty(), new SimulationRandom(424242L), persons,
                        Buildings.empty(), households),
                List.of());
        return new Fixture(restoredSettlements, households, persons, world);
    }

    private static PersonId personRecord(List<Person> records, long id, SettlementId settlementId,
            boolean alive) {
        Person person = new Person(PersonId.of(id), "P" + id, settlementId, alive, 0L, false,
                List.of(), Optional.empty(), Optional.empty(), PersonLocation.atSettlement(),
                Occupation.unassigned());
        records.add(person);
        return person.id();
    }

    /** The count the query's own settlement record holds, as every reader after a load must use it. */
    private static long storedPopulation(Fixture fixture, SettlementId id) {
        return fixture.world().settlements().find(id).orElseThrow().population();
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
            fixture.world().demographicCoverageOf(SettlementId.of(1L));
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
