package com.citystates.simulation.person;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.building.Building;
import com.citystates.simulation.building.ConstructionSubsystem;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.demography.FertilitySubsystem;
import com.citystates.simulation.demography.MortalitySubsystem;
import com.citystates.simulation.history.HistoricalFact;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.resource.ResourceKind;
import com.citystates.simulation.settlement.FoodProductionSubsystem;
import com.citystates.simulation.settlement.HouseholdConsumptionSubsystem;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SubsistenceDriftSubsystem;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/**
 * What one autosave interval actually changes, counted by logical ownership, and what the dirtiness
 * check a save runs costs.
 *
 * <p><b>The question this exists to answer.</b> The durability design that scales to millions of
 * identities depends on a fact nobody had measured: how much of a world is logically different
 * between two autosaves. If a save interval changes one person, then a format that rewrites the whole
 * world pays for one person's worth of truth with a million people's worth of bytes, and the
 * amplification is the whole architecture. So this harness registers the same six subsystems the
 * server registers — the five daily ones plus the three registered rules, none of which is due on any
 * tick this harness works on (a 30-day or annual boundary is not among them) and which therefore change
 * no record — restores one realistic fixture per size, and for each
 * workload counts how many <i>records</i> differ by family afterwards — persons, households,
 * buildings, settlements and appended history facts.
 *
 * <p><b>What is counted, and why by index.</b> Every collection is creation-ordered and append-only
 * for new identities, so a workload's before/after lists are compared element by element over their
 * common prefix and the growth is the additions. That is the same comparison a delta format would
 * have to make, and it cannot be satisfied by identifier hashing — record equality is what "logically
 * different" means here. History is asserted to be append-only: a changed fact would mean the
 * append-only rule had been broken, which is a finding rather than a measurement.
 *
 * <p><b>The workloads.</b> The tick numbers are chosen, not incidental. The fixture's birth facts
 * sit at small ticks, so an event that records history needs a clock past them, and 20,000,000 is a
 * multiple of 1000, of 8000 and of 24000 — it is the work-start boundary itself. From there the
 * routine's other boundary is 8,000 ticks later, the day boundary 16,000 later, and a 1,200-tick
 * interval started just after the work boundary crosses only the thousand-tick construction pass,
 * which is the quiet case. Every workload asserts the family it must have dirtied, so a case that
 * silently stops exercising anything fails instead of printing a small number.
 *
 * <p>Nothing here is a production path and nothing is optimized by it: the counts are evidence for
 * {@code docs/adr/0031-persistence-scale.md}, and the harness is in the performance set because it
 * builds million-identity worlds.
 */
class MeasureDirtyStateCostTest {

    private static final int[] SIZES = {10_000, 100_000, 1_000_000};

    /** A tick that is a multiple of the thousand-tick construction pass and of the 8,000-tick routine. */
    private static final long WORK_START_BOUNDARY = 20_000_000L;

    /** The same day's work-end phase boundary. */
    private static final long WORK_END_BOUNDARY = WORK_START_BOUNDARY + 8_000L;

    /** The next day boundary, where population, production and consumption all run. */
    private static final long DAY_BOUNDARY = WORK_START_BOUNDARY + 16_000L;

    /** One save interval as the glue schedules it: {@code SAVE_INTERVAL_TICKS} in {@code ServerSimulation}. */
    private static final int AUTOSAVE_INTERVAL_TICKS = 1_200;

    private static final List<Case> CASES = List.of(
            // No subsystem that touches a person, a household or an economy is due in this interval:
            // the only boundary it crosses is the thousand-tick construction pass, and every building
            // in the fixture is already finished. The assertion below is that it changes nothing, which
            // is what makes it a control rather than a workload.
            new Case("quiet-1200-ticks", WORK_START_BOUNDARY + 1L, AUTOSAVE_INTERVAL_TICKS,
                    simulation -> { }, Family.NONE),
            new Case("routine-start", WORK_START_BOUNDARY - 1L, 1, simulation -> { }, Family.PERSONS),
            new Case("routine-end", WORK_END_BOUNDARY - 1L, 1, simulation -> { }, Family.PERSONS),
            new Case("day-boundary", DAY_BOUNDARY - 1L, 1, simulation -> { }, Family.HOUSEHOLDS),
            new Case("event-birth", WORK_START_BOUNDARY + 1L, 0, MeasureDirtyStateCostTest::birth,
                    Family.FACTS),
            new Case("event-death", WORK_START_BOUNDARY + 1L, 0, MeasureDirtyStateCostTest::death,
                    Family.FACTS),
            new Case("event-occupation", WORK_START_BOUNDARY + 1L, 0,
                    simulation -> simulation.assignOccupation(firstLiving(simulation).id(),
                            Occupation.laborer()),
                    Family.PERSONS),
            new Case("event-location", WORK_START_BOUNDARY + 1L, 0, simulation -> {
                simulation.placePersonAtSettlement(firstLiving(simulation).id());
            }, Family.PERSONS),
            new Case("event-resource", WORK_START_BOUNDARY + 1L, 0, simulation -> simulation
                    .creditResource(simulation.settlements().all().get(0).id(), ResourceKind.FOOD, 10L),
                    Family.SETTLEMENTS));

    @Test
    void measureWhatAnAutosaveIntervalChangesAtScale() {
        for (int size : SIZES) {
            try {
                IdentityScaleFixture.Lists lists = IdentityScaleFixture.detailed(size, 3L);
                System.out.printf(Locale.ROOT, "identity-%d dirty composition %s%n", size,
                        composition(lists));
                for (Case testCase : CASES) {
                    Dirty dirty = run(testCase, lists);
                    testCase.expectation().assertSatisfied(testCase.name(), dirty);
                    System.out.printf(Locale.ROOT,
                            "identity-%d dirty case=%s persons=%d households=%d buildings=%d "
                                    + "settlements=%d factsAdded=%d records=%d changed=%d changedShare=%.4f%n",
                            size, testCase.name(), dirty.persons(), dirty.households(),
                            dirty.buildings(), dirty.settlements(), dirty.factsAdded(),
                            dirty.records(), dirty.changed(), dirty.changedShare());
                }
            } catch (OutOfMemoryError exhausted) {
                // Reported rather than worked around, exactly as the sibling identity harnesses do:
                // the ceiling is evidence, and raising this task's heap to hide it would be measuring
                // a machine instead of the model.
                System.out.println("identity-" + size + " dirty unavailable: " + exhausted);
            }
        }
    }

    /**
     * The deep-equality check the glue runs on every save attempt.
     *
     * <p>{@code ServerSimulation.save} builds a document and hands it to {@code applyData}, which
     * marks the state dirty only when the new document is <i>not</i> equal to the stored one. That
     * comparison is over every record, so it is worth knowing what it costs in the two shapes that
     * occur: nothing committed (the lists are the same instances, so the check is a handful of
     * identity comparisons) and something committed (a rebuilt list, so the scan runs until it finds
     * the first record that differs). The worst placing of one changed record — the last one — is the
     * figure that matters, and it is deliberately the slowest.
     */
    @Test
    void measureTheDirtinessCheckASaveRuns() {
        for (int size : SIZES) {
            try {
                IdentityScaleFixture.Lists lists = IdentityScaleFixture.detailed(size, 3L);
                SimulationData unchanged = IdentityScaleFixture.data(lists);
                SimulationData sameInstances = IdentityScaleFixture.data(lists);
                SimulationData changedFirst = IdentityScaleFixture.data(renamed(lists, 0));
                SimulationData changedLast = IdentityScaleFixture.data(renamed(lists, size - 1));

                assertEquals(unchanged, sameInstances);
                assertTrue(!unchanged.equals(changedFirst) && !unchanged.equals(changedLast),
                        "a changed record must make the document unequal, or the check is not measured");
                System.out.printf(Locale.ROOT,
                        "identity-%d dirtinessCheck clean=%.3fms changedFirst=%.3fms changedLast=%.3fms%n",
                        size, millis(bestOf(5, () -> unchanged.equals(sameInstances))),
                        millis(bestOf(5, () -> unchanged.equals(changedFirst))),
                        millis(bestOf(5, () -> unchanged.equals(changedLast))));
            } catch (OutOfMemoryError exhausted) {
                System.out.println("identity-" + size + " dirtinessCheck unavailable: " + exhausted);
            }
        }
    }

    /** The number of records the canonical snapshot holds, by family, so a count can be read as a share. */
    private static String composition(IdentityScaleFixture.Lists lists) {
        return "settlements=" + lists.settlements().size() + " people=" + lists.people().size()
                + " households=" + lists.households().size() + " buildings=" + lists.buildings().size()
                + " facts=" + lists.history().size();
    }

    private static Dirty run(Case testCase, IdentityScaleFixture.Lists lists) {
        // A fresh restore of the same persisted lists per workload, because a consumed day cannot be
        // measured twice and a world the routine already moved is a different fixture.
        IdentityScaleFixture.World world = IdentityScaleFixture.world(lists);
        WorldSimulation simulation = simulation(world, testCase.restoreTick());
        Snapshot before = snapshot(world);
        for (int tick = 0; tick < testCase.ticks(); tick++) {
            simulation.tick();
        }
        testCase.operation().accept(simulation);
        return Dirty.between(before, snapshot(world));
    }

    private static void birth(WorldSimulation simulation) {
        for (Household household : simulation.households().all()) {
            List<Person> living = household.members().stream()
                    .map(simulation.persons()::find)
                    .flatMap(java.util.Optional::stream)
                    .filter(Person::alive)
                    .toList();
            if (living.size() >= 2) {
                simulation.birthPerson("Newborn", Optional.empty(),  living.get(0).id(), living.get(1).id(),
                        household.id());
                return;
            }
        }
        throw new AssertionError("the fixture must hold a household with two living members");
    }

    private static void death(WorldSimulation simulation) {
        Person person = firstLiving(simulation);
        assertTrue(simulation.recordLogicalDeath(person.id()),
                "the first living person must be able to die exactly once");
    }

    private static Person firstLiving(WorldSimulation simulation) {
        for (Person person : simulation.persons().all()) {
            if (person.alive()) {
                return person;
            }
        }
        throw new AssertionError("the fixture must hold a living person");
    }

    /** The same lists with one person's name changed, so exactly one record differs. */
    private static IdentityScaleFixture.Lists renamed(IdentityScaleFixture.Lists lists, int index) {
        List<Person> people = new ArrayList<>(lists.people());
        Person original = people.get(index);
        people.set(index, new Person(original.id(), original.name().orElseThrow() + " II",
                original.settlementId(), original.alive(), original.projectionEpoch(),
                original.projectionActive(), original.parents(), original.canonicalSpouse(),
                original.birthAt(), original.location(), original.occupation()));
        return new IdentityScaleFixture.Lists(lists.settlements(), List.copyOf(people),
                lists.households(), lists.buildings(), lists.history());
    }

    /**
     * A fresh world beside the persisted lists, with every collection restored through the real load
     * path. The tick is restored rather than replayed, so the workload's boundaries are the only ones
     * the interval crosses.
     */
    private static WorldSimulation simulation(IdentityScaleFixture.World world, long tick) {
        SimulationContext context = new SimulationContext(SimulationTime.of(tick),
                IdentityScaleFixture.NO_WORLD, world.settlements(), world.history(),
                new SimulationRandom(IdentityScaleFixture.SEED), world.persons(), world.buildings(),
                world.households());
        WorldSimulation simulation = new WorldSimulation(context, List.of(
                new SubsistenceDriftSubsystem(), new ConstructionSubsystem(), new WorkRoutineSubsystem(),
                new FoodProductionSubsystem(), new HouseholdConsumptionSubsystem(),
                new PairingSubsystem(), new FertilitySubsystem(), new MortalitySubsystem()));
        simulation.restoreTick(tick);
        return simulation;
    }

    private static Snapshot snapshot(IdentityScaleFixture.World world) {
        return new Snapshot(world.settlements().all(), world.persons().all(), world.households().all(),
                world.buildings().all(), world.history().all());
    }

    /** The fastest of several rounds of the same work, which is the one least disturbed by the JVM. */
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

    /** Which family a workload must have dirtied, so a case cannot silently stop exercising anything. */
    private enum Family {
        NONE, PERSONS, HOUSEHOLDS, SETTLEMENTS, FACTS;

        void assertSatisfied(String name, Dirty dirty) {
            if (this == NONE) {
                assertEquals(0L, dirty.changed(),
                        name + " is the control: nothing may be logically different afterwards");
                return;
            }
            assertTrue(dirty.changed() > 0L, name + " must dirty something, or it measures nothing");
            long inFamily = switch (this) {
                case PERSONS -> dirty.persons();
                case HOUSEHOLDS -> dirty.households();
                case SETTLEMENTS -> dirty.settlements();
                case FACTS -> dirty.factsAdded();
                case NONE -> 0L;
            };
            assertTrue(inFamily > 0L, name + " must dirty at least one " + this.name().toLowerCase(Locale.ROOT)
                    + " record but dirtied none");
        }
    }

    private record Case(String name, long restoreTick, int ticks, Consumer<WorldSimulation> operation,
            Family expectation) {
    }

    /** One canonical collection family, held as the instances the world had at the time. */
    private record Snapshot(List<Settlement> settlements, List<Person> people,
            List<Household> households, List<Building> buildings, List<HistoricalFact> facts) {
    }

    /** How many records of each family are logically different, and how that compares to the world. */
    private record Dirty(long persons, long households, long buildings, long settlements,
            long factsAdded, long records) {

        static Dirty between(Snapshot before, Snapshot after) {
            long persons = total(before.people(), after.people());
            long households = total(before.households(), after.households());
            long buildings = total(before.buildings(), after.buildings());
            long settlements = total(before.settlements(), after.settlements());
            long factsAdded = added(before.facts(), after.facts());
            long shiftedFacts = changedAmongCommon(before.facts(), after.facts());
            assertEquals(0L, shiftedFacts,
                    "history is append-only: a changed fact means the rule was broken, not that a save"
                            + " has work to do; first difference: "
                            + firstDifference(before.facts(), after.facts()));
            assertTrue(factsAdded >= 0L, "history may not shrink");
            long records = after.settlements().size() + after.people().size() + after.households().size()
                    + after.buildings().size() + after.facts().size();
            return new Dirty(persons, households, buildings, settlements, factsAdded, records);
        }

        long changed() {
            return persons + households + buildings + settlements + factsAdded;
        }

        double changedShare() {
            return records == 0L ? 0.0 : (double) changed() / records;
        }

        /**
         * Where two lists first disagree, so an append-only violation says which fact moved.
         */
        private static String firstDifference(List<?> before, List<?> after) {
            int common = Math.min(before.size(), after.size());
            for (int index = 0; index < common; index++) {
                if (!before.get(index).equals(after.get(index))) {
                    return "index " + index + " of " + common + " before=" + before.get(index)
                            + " after=" + after.get(index);
                }
            }
            return "none in the common prefix of " + common + " records";
        }

        /**
         * How many records a delta format would have to write: every existing record whose value
         * changed, plus every record added.
         *
         * <p>Additions are counted exactly as a change is, because a delta format has to encode them
         * just the same and excluding them would flatter the amplification figure.
         */
        private static long total(List<?> before, List<?> after) {
            return changedAmongCommon(before, after) + added(before, after);
        }

        /** Existing records whose value differs, compared element by element over the common prefix. */
        private static long changedAmongCommon(List<?> before, List<?> after) {
            long changed = 0L;
            int common = Math.min(before.size(), after.size());
            for (int index = 0; index < common; index++) {
                if (!before.get(index).equals(after.get(index))) {
                    changed++;
                }
            }
            return changed;
        }

        private static long added(List<?> before, List<?> after) {
            return Math.max(0, after.size() - before.size());
        }
    }
}
