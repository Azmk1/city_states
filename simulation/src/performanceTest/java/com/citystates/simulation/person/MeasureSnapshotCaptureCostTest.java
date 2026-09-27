package com.citystates.simulation.person;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.building.Building;
import com.citystates.simulation.building.ConstructionSubsystem;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.history.HistoricalFact;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.resource.ResourceKind;
import com.citystates.simulation.settlement.FoodProductionSubsystem;
import com.citystates.simulation.settlement.HouseholdConsumptionSubsystem;
import com.citystates.simulation.settlement.PopulationSubsystem;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SubsistenceDriftSubsystem;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/**
 * What it costs to freeze one canonical generation, and whether the frozen generation is really
 * frozen.
 *
 * <p><b>Why this exists.</b> [ADR-0031](../../../../../../../docs/adr/0031-persistence-scale.md)
 * measured the whole server-thread persistence stage and found it is 4.31 µs per identity, all of it
 * spent encoding a document that the server thread has to finish before the write can even start. The
 * obvious question is whether that work can happen somewhere else, and the first half of the answer is
 * whether one complete generation of the world can be captured cheaply and handed over safely. That is
 * what this harness measures — and, more importantly, what it <i>proves</i>, because an asynchronous
 * design built on assumed immutability is a design built on nothing.
 *
 * <p><b>What a capture is.</b> The core's collections are copy-on-write: every commit replaces an
 * internal immutable list with a new one, and {@code all()} returns the list instance the world holds
 * right now. So a generation is a handful of references plus the clock and the seed — no record is
 * copied, and no lock is needed to read them, because the server thread is the only writer and a
 * reference read of an immutable field is not a race. The harness asserts the no-copy property by
 * identity, measures what that costs, and then proves the frozen generation cannot observe anything
 * that happens after it was taken.
 *
 * <p><b>What "prove" means here.</b> A structural fingerprint of the captured generation is taken
 * before the world does anything and recomputed after a full in-game day plus one of every kind of
 * domain change. If any object reachable from the captured lists were mutable and were mutated, the
 * two fingerprints would differ. The harness also asserts that mutating a captured nested list and a
 * captured ledger is refused by the language's own immutable collections, and — because a proof that
 * passes for the wrong reason is worse than no proof — that the world really did move on and that a
 * capture taken afterwards differs.
 *
 * <p>Nothing here changes the simulation: it reads generations and measures them. The retention
 * measurement deliberately holds a captured generation while a day runs, because that is the memory
 * cost an asynchronous encoder would carry.
 */
class MeasureSnapshotCaptureCostTest {

    private static final int[] SIZES = {10_000, 100_000, 1_000_000};

    /** Ticks into the day of a day boundary that also crosses the routine and construction passes. */
    private static final long DAY_BOUNDARY_TICK = 20_016_000L;

    /** One tick past a work-start boundary, so a domain operation is the only thing that happens. */
    private static final long EVENT_TICK = 20_000_001L;

    @Test
    void measureWhatCapturingAGenerationCosts() {
        for (int size : SIZES) {
            try {
                IdentityScaleFixture.Lists lists = IdentityScaleFixture.detailed(size, 3L);
                IdentityScaleFixture.World world = IdentityScaleFixture.world(lists);
                WorldSimulation simulation = simulation(world, DAY_BOUNDARY_TICK);
                Generation warm = Generation.of(simulation);
                assertTrue(warm.records() > 0, "a capture of an empty world would measure nothing");

                long capture = bestOf(5, () -> Generation.of(simulation));
                long settlements = bestOf(5, () -> simulation.settlements().all());
                long people = bestOf(5, () -> simulation.persons().all());
                long buildings = bestOf(5, () -> simulation.buildings().all());
                long households = bestOf(5, () -> simulation.households().all());
                long history = bestOf(5, () -> simulation.history().all());
                long validation = bestOf(3, () -> Generation.of(simulation).document());

                Generation captured = Generation.of(simulation);
                assertSame(simulation.persons().all(), captured.people(),
                        "a capture must hand over the list the world holds, not a copy of it");
                assertSame(simulation.households().all(), captured.households(),
                        "a capture must hand over the household list the world holds");
                assertSame(simulation.settlements().all(), captured.settlements(),
                        "a capture must hand over the settlement list the world holds");
                assertSame(simulation.buildings().all(), captured.buildings(),
                        "a capture must hand over the building list the world holds");
                assertEquals(size, captured.people().size());

                System.out.printf(Locale.ROOT,
                        "capture size=%d records=%d capture=%.1fus perRecord=%.4fus validation=%.1fms "
                                + "all() settlements=%.2fus people=%.2fus buildings=%.2fus "
                                + "households=%.2fus history=%.2fus%n",
                        size, captured.records(), capture / 1_000.0,
                        capture / 1_000.0 / captured.records(), millis(validation),
                        settlements / 1_000.0, people / 1_000.0, buildings / 1_000.0,
                        households / 1_000.0, history / 1_000.0);
            } catch (OutOfMemoryError exhausted) {
                System.out.println("capture size=" + size + " unavailable: " + exhausted);
            }
        }
    }

    /**
     * The freeze proof, and the retention that comes with it.
     *
     * <p>The world runs a whole day (population, food production, food consumption, food security, the
     * work routine) and then takes one of every domain change the model has: a birth, a death, an
     * occupation, a location, a resource credit and a household membership change through the birth.
     * The captured generation must be blind to all of it while a fresh capture must see all of it.
     */
    @Test
    void proveThatACapturedGenerationIsBlindToEverythingAfterIt() {
        IdentityScaleFixture.Lists lists = IdentityScaleFixture.detailed(10_000, 3L);
        IdentityScaleFixture.World world = IdentityScaleFixture.world(lists);
        WorldSimulation simulation = simulation(world, DAY_BOUNDARY_TICK - 1L);
        Generation captured = Generation.of(simulation);
        long before = captured.fingerprint();
        Person first = firstLiving(simulation);
        Person second = firstLivingAfter(simulation, first.id().value());

        for (int tick = 0; tick < SimulationTime.TICKS_PER_DAY; tick++) {
            simulation.tick();
        }
        simulation.birthPerson("Newborn", first.id(), second.id(), householdOf(simulation, first));
        assertTrue(simulation.recordLogicalDeath(second.id()));
        simulation.assignOccupation(first.id(), Occupation.laborer());
        simulation.placePersonAtSettlement(first.id());
        simulation.creditResource(simulation.settlements().all().get(0).id(), ResourceKind.FOOD, 10L);

        Generation after = Generation.of(simulation);
        assertEquals(before, captured.fingerprint(),
                "the captured generation must not observe anything that happened after it was taken");
        assertNotEquals(before, after.fingerprint(), "the world must really have moved on, or the"
                + " freeze proof is passing for the wrong reason");
        assertFalse(captured.people().stream().anyMatch(person -> person.name().equals("Newborn")),
                "a person born after the capture must not appear in it");
        assertTrue(after.people().stream().anyMatch(person -> person.name().equals("Newborn")),
                "the same person must appear in a capture taken afterwards");

        // The immutability the design rests on, asserted rather than assumed: the outer lists, the
        // nested lists a record carries, and the ledger's map are all unmodifiable instances.
        assertThrows(UnsupportedOperationException.class,
                () -> captured.people().add(captured.people().get(0)));
        assertThrows(UnsupportedOperationException.class,
                () -> captured.households().add(captured.households().get(0)));
        assertThrows(UnsupportedOperationException.class,
                () -> captured.settlements().add(captured.settlements().get(0)));
        assertThrows(UnsupportedOperationException.class,
                () -> captured.buildings().add(captured.buildings().get(0)));
        assertThrows(UnsupportedOperationException.class,
                () -> captured.history().add(captured.history().get(0)));
        assertThrows(UnsupportedOperationException.class,
                () -> captured.people().get(0).parents().add(captured.people().get(0).id()));
        assertThrows(UnsupportedOperationException.class,
                () -> captured.households().get(0).members().add(captured.people().get(0).id()));
        assertThrows(UnsupportedOperationException.class,
                () -> captured.settlements().get(0).resources().quantities().put(ResourceKind.FOOD, 1L));
        System.out.printf(Locale.ROOT,
                "capture frozen records=%d fingerprint=%d changedByOneDay=yes%n",
                captured.records(), before);
    }

    /**
     * What holding a generation while the world moves on actually retains.
     *
     * <p>An asynchronous encoder keeps one frozen generation alive while the server thread keeps
     * committing, so the memory it costs is not the generation's lists — those are shared with the
     * world and are the same objects it already holds — but the <i>superseded</i> records: every record
     * a commit replaced stays alive as long as the capture does, because the captured list still points
     * at the record the world has moved past.
     *
     * <p><b>What is measured first is the record count, because that is the figure this method can
     * actually resolve.</b> One in-game day runs with a generation captured before it, and the
     * superseded records are counted by identity: an element of the captured list that is no longer the
     * same instance as the one the world holds. That is deterministic, needs no collector, and it is
     * exactly the set the capture keeps alive.
     *
     * <p><b>The byte figure is measured, and its resolution is measured with it.</b> This is a
     * process-level figure — used heap after settling the collector — and the effect at ten thousand
     * identities turns out to be about the size of that figure's own fluctuation, which the first version
     * of this harness got wrong: it printed a per-record figure with a negative sign and called it a
     * measurement. So the same day is run twice more <i>without</i> a held generation and the spread of
     * those two runs is printed as the band. A delta inside the band is reported as unresolvable rather
     * than as a number, and the byte cost of the deterministic count is left as arithmetic over the
     * per-record sizes measured in {@code MeasureIdentityFootprintCostTest} — which is stated in
     * {@code docs/PERFORMANCE.md} rather than invented here.
     */
    @Test
    void measureWhatHoldingAGenerationWhileTheWorldMovesOnRetains() {
        for (int size : new int[] {10_000, 100_000}) {
            IdentityScaleFixture.Lists lists = IdentityScaleFixture.detailed(size, 3L);
            Held held = heldAfterOneDay(lists);
            long firstBaseline = dayRetainedBytes(lists, false);
            long secondBaseline = dayRetainedBytes(lists, false);
            long withHold = dayRetainedBytes(lists, true);
            long band = Math.abs(firstBaseline - secondBaseline) / 2L;
            long delta = withHold - (firstBaseline + secondBaseline) / 2L;
            // A negative delta is physically impossible here — holding a generation can only keep more
            // alive — so it is not a small measurement but a wrong one, and it is reported as such
            // rather than averaged into a per-record figure.
            String verdict = delta <= band ? "unresolvable at this scale"
                    : String.format(Locale.ROOT, "%.2f bytes per superseded record",
                            (double) delta / held.superseded());
            System.out.printf(Locale.ROOT,
                    "capture retention size=%d liveRecords=%d supersededByOneDay=%d "
                            + "changedFieldCount=%d heapDelta=%dB resolution=+-%dB byteVerdict=%s%n",
                    size, held.live(), held.superseded(), held.changedFields(), delta, band, verdict);
        }
    }

    /**
     * Bytes retained across one in-game day, optionally with one generation captured before it starts.
     *
     * <p>Read after settling the collector, with both the world and the capture still alive, so the
     * figure includes everything the day left behind rather than only what the capture points at. The
     * difference between the two rows is therefore the capture's own retention.
     */
    private static long dayRetainedBytes(IdentityScaleFixture.Lists lists, boolean hold) {
        IdentityScaleFixture.World world = IdentityScaleFixture.world(lists);
        WorldSimulation simulation = simulation(world, DAY_BOUNDARY_TICK - 1L);
        Generation generation = hold ? Generation.of(simulation) : null;
        for (int tick = 0; tick < SimulationTime.TICKS_PER_DAY; tick++) {
            simulation.tick();
        }
        long retained = IdentityScaleFixture.usedHeapAfterGc();
        if (generation != null) {
            assertTrue(generation.records() > 0, "the held generation must be a real one");
        }
        return retained;
    }

    /** What one captured generation and one in-game day leave behind, by identity. */
    private record Held(long live, long superseded, long changedFields) {
    }

    /**
     * One in-game day over a captured generation, counted by identity and by value.
     *
     * <p>Two counts, deliberately. <b>Superseded</b> is the number of records the captured lists still
     * point at that the world has moved past — the set a held generation keeps alive, counted by
     * reference. <b>Changed fields</b> is the number whose value differs, counted by equality. They agree
     * on a day boundary, where every change is a record replaced rather than a list reshaped, and the
     * agreement is worth seeing: it is the same count the dirty-state harness reports for the same
     * workload, arrived at from the other direction.
     */
    private static Held heldAfterOneDay(IdentityScaleFixture.Lists lists) {
        IdentityScaleFixture.World world = IdentityScaleFixture.world(lists);
        WorldSimulation simulation = simulation(world, DAY_BOUNDARY_TICK - 1L);
        Generation captured = Generation.of(simulation);
        for (int tick = 0; tick < SimulationTime.TICKS_PER_DAY; tick++) {
            simulation.tick();
        }
        Generation live = Generation.of(simulation);
        return new Held(captured.records(),
                superseded(captured.settlements(), live.settlements())
                        + superseded(captured.people(), live.people())
                        + superseded(captured.households(), live.households())
                        + superseded(captured.buildings(), live.buildings()),
                changed(captured.settlements(), live.settlements())
                        + changed(captured.people(), live.people())
                        + changed(captured.households(), live.households())
                        + changed(captured.buildings(), live.buildings()));
    }

    /** Records the captured list holds that the live list no longer holds, compared by reference. */
    private static long superseded(List<?> captured, List<?> live) {
        long superseded = 0L;
        for (int index = 0; index < captured.size(); index++) {
            if (index >= live.size() || captured.get(index) != live.get(index)) {
                superseded++;
            }
        }
        return superseded;
    }

    /** Records whose value differs between the captured generation and the live one. */
    private static long changed(List<?> before, List<?> after) {
        long changed = 0L;
        int common = Math.min(before.size(), after.size());
        for (int index = 0; index < common; index++) {
            if (!before.get(index).equals(after.get(index))) {
                changed++;
            }
        }
        return changed + Math.max(0, after.size() - before.size());
    }

    private static Person firstLiving(WorldSimulation simulation) {
        return simulation.persons().all().stream().filter(Person::alive).findFirst()
                .orElseThrow(() -> new AssertionError("the fixture must hold a living person"));
    }

    private static Person firstLivingAfter(WorldSimulation simulation, long id) {
        return simulation.persons().all().stream()
                .filter(person -> person.alive() && person.id().value() > id)
                .findFirst()
                .orElseThrow(() -> new AssertionError("the fixture must hold two living people"));
    }

    private static HouseholdId householdOf(WorldSimulation simulation, Person person) {
        return simulation.households().all().stream()
                .filter(household -> household.isMember(person.id()))
                .map(Household::id)
                .findFirst()
                .orElseGet(() -> {
                    // A person with no household cannot be born into one; the harness moves them into
                    // the first household that has room for somebody before the birth.
                    Household target = simulation.households().all().get(0);
                    simulation.addHouseholdMember(target.id(), person.id());
                    return target.id();
                });
    }

    private static WorldSimulation simulation(IdentityScaleFixture.World world, long tick) {
        SimulationContext context = new SimulationContext(SimulationTime.of(tick),
                IdentityScaleFixture.NO_WORLD, world.settlements(), world.history(),
                new SimulationRandom(IdentityScaleFixture.SEED), world.persons(), world.buildings(),
                world.households());
        WorldSimulation simulation = new WorldSimulation(context, List.of(new PopulationSubsystem(),
                new SubsistenceDriftSubsystem(), new ConstructionSubsystem(), new WorkRoutineSubsystem(),
                new FoodProductionSubsystem(), new HouseholdConsumptionSubsystem()));
        simulation.restoreTick(tick);
        return simulation;
    }

    private static long bestOf(int rounds, Runnable work) {
        long best = Long.MAX_VALUE;
        for (int round = 0; round < rounds; round++) {
            long start = System.nanoTime();
            work.run();
            best = Math.min(best, System.nanoTime() - start);
        }
        return best;
    }

    private static double millis(long nanos) {
        return nanos / 1_000_000.0;
    }

    /**
     * One complete canonical generation: the clock, the seed, and the lists that hold every record.
     *
     * <p>A harness type, not a production one. It exists to be measured and to be proved frozen, and
     * its {@link #document()} is exactly what the save path builds — which is why the same type can
     * answer both "what does capturing cost" and "what does validating cost".
     */
    record Generation(long tick, long seed, List<Settlement> settlements, List<Person> people,
            List<Building> buildings, List<Household> households, List<HistoricalFact> history) {

        static Generation of(WorldSimulation simulation) {
            return new Generation(simulation.tickCount(), simulation.randomSeed(),
                    simulation.settlements().all(), simulation.persons().all(),
                    simulation.buildings().all(), simulation.households().all(),
                    simulation.history().all());
        }

        SimulationData document() {
            return new SimulationData(SimulationData.CURRENT_VERSION, tick, seed, settlements, people,
                    buildings, households, history);
        }

        int records() {
            return settlements.size() + people.size() + buildings.size() + households.size()
                    + history.size();
        }

        /**
         * A structural fingerprint of everything the generation reaches.
         *
         * <p>Every element's own deep {@code hashCode} is mixed in, in list order, family by family.
         * A record's generated hash covers all of its fields including nested lists, and a resource
         * ledger's is order-independent over its map, so this changes if and only if something
         * reachable changed — which is exactly the property the freeze proof needs. Object identity is
         * deliberately not part of it: a rebuild of an equal record is still the same generation.
         */
        long fingerprint() {
            long hash = 0xcbf29ce484222325L;
            hash = mix(hash, tick);
            hash = mix(hash, seed);
            for (List<?> family : List.of(settlements, people, buildings, households, history)) {
                hash = mix(hash, family.size());
                for (Object element : family) {
                    hash = mix(hash, element.hashCode());
                }
            }
            return hash;
        }

        private static long mix(long hash, long value) {
            hash ^= value;
            return hash * 0x100000001b3L;
        }
    }
}
