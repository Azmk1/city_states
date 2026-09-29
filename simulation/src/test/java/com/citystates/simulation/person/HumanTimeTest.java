package com.citystates.simulation.person;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.data.SimulationDataMigrations;
import com.citystates.simulation.history.HistoricalFact;
import com.citystates.simulation.history.SettlementFounded;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Human time: the one conversion from simulation ticks to the days and years a person has lived, and
 * the age query built on it.
 *
 * <p>The properties defended here are that the conversion is exact at its boundaries, that an unknown
 * birth is never an age, that a time before a known birth is refused rather than answered, and that
 * asking or advancing costs the world nothing — no person is rewritten, no fact is recorded and no
 * cadence makes ageing happen.
 */
class HumanTimeTest {

    private static final SettlementId AQUILEIA = SettlementId.of(1L);

    /** Ticks in one human year, spelled out so the constant cannot drift silently. */
    private static final long A_YEAR = 8_760_000L;

    private static final WorldView NO_WORLD = new WorldView() {
        @Override
        public long worldGameTime() {
            throw new AssertionError("human time must not read game time");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("human time must not inspect or load chunks");
        }
    };

    @Test
    void aYearIsThreeHundredAndSixtyFiveOfTheClockSOwnDays() {
        assertEquals(365L, HumanTime.DAYS_PER_YEAR);
        assertEquals(A_YEAR, HumanTime.TICKS_PER_YEAR,
                "a human year is the clock's day length times the days in a year, and nothing else");
        assertEquals(SimulationTime.TICKS_PER_DAY * HumanTime.DAYS_PER_YEAR, HumanTime.TICKS_PER_YEAR);
        assertEquals(24_000L, SimulationTime.TICKS_PER_DAY,
                "the human day is the world's day; this slice does not define a second one");
    }

    @Test
    void aKnownBirthAtTheCurrentTickIsAgeZero() {
        WorldSimulation simulation = worldWith(List.of(person(1L, 1_000L)), 1_000L);

        assertEquals(Optional.of(new HumanTime.Age(0L, 0L)), simulation.ageOf(PersonId.of(1L)));
        assertEquals(Optional.of(new HumanTime.Age(0L, 0L)),
                simulation.ageAt(PersonId.of(1L), SimulationTime.of(1_000L)));
    }

    @Test
    void theFirstYearBoundaryIsExactAndNothingBeforeItCounts() {
        long birth = 1_000L;
        WorldSimulation simulation = worldWith(List.of(person(1L, birth)), birth + A_YEAR);
        PersonId id = PersonId.of(1L);

        assertEquals(Optional.of(new HumanTime.Age(364L, 0L)),
                simulation.ageAt(id, SimulationTime.of(birth + A_YEAR - 1L)),
                "one tick before the first birthday is still not a year old");
        assertEquals(Optional.of(new HumanTime.Age(365L, 1L)),
                simulation.ageAt(id, SimulationTime.of(birth + A_YEAR)),
                "the birthday itself is the boundary, not the tick after it");
        assertEquals(Optional.of(new HumanTime.Age(365L, 1L)), simulation.ageOf(id),
                "and the world's own clock agrees with the boundary it was built on");
    }

    @Test
    void everyCompletedYearCountsAndNoPartialOneDoes() {
        long birth = 500L;
        WorldSimulation simulation = worldWith(List.of(person(1L, birth)), birth);
        PersonId id = PersonId.of(1L);

        for (long years = 0L; years <= 12L; years++) {
            long boundary = birth + years * A_YEAR;
            assertEquals(Optional.of(new HumanTime.Age(years * 365L, years)),
                    simulation.ageAt(id, SimulationTime.of(boundary)),
                    "age on the " + years + "-year boundary");
            assertEquals(Optional.of(new HumanTime.Age(years * 365L + 364L, years)),
                    simulation.ageAt(id, SimulationTime.of(boundary + A_YEAR - 1L)),
                    "one tick short of the next boundary: still " + years + " year(s), and 364 days in");
        }
    }

    @Test
    void aVeryOldPersonAtALargeTickIsStillExact() {
        long birth = 7L;
        long ageTicks = 120L * A_YEAR;
        WorldSimulation simulation = worldWith(List.of(person(1L, birth)), birth + ageTicks);
        PersonId id = PersonId.of(1L);

        assertEquals(Optional.of(new HumanTime.Age(120L * 365L, 120L)),
                simulation.ageAt(id, SimulationTime.of(birth + ageTicks)));
        assertEquals(Optional.of(new HumanTime.Age(120L * 365L + 364L, 120L)),
                simulation.ageAt(id, SimulationTime.of(birth + ageTicks + 364L * 24_000L)));
    }

    @Test
    void daysAreCompletedHumanDaysAndNotDaysSinceTheWorldBegan() {
        // A person born long after the world started: born on day 400, asked on day 500, so they are
        // 100 days old even though the clock reads 500 days. The two are different questions.
        long birth = 400L * 24_000L;
        WorldSimulation simulation = worldWith(List.of(person(1L, birth)), 500L * 24_000L);
        PersonId id = PersonId.of(1L);

        assertEquals(500L, SimulationTime.of(simulation.tickCount()).day(),
                "the world has seen 500 days");
        assertEquals(Optional.of(new HumanTime.Age(100L, 0L)), simulation.ageOf(id),
                "the person has lived 100 of them");
        assertEquals(Optional.of(new HumanTime.Age(0L, 0L)),
                simulation.ageAt(id, SimulationTime.of(birth + 23_999L)),
                "a partial day is not a day");
        assertEquals(Optional.of(new HumanTime.Age(1L, 0L)),
                simulation.ageAt(id, SimulationTime.of(birth + 24_000L)));
    }

    @Test
    void anUnknownBirthHasNoAgeAndIsNeverZero() {
        WorldSimulation simulation = worldWith(List.of(person(1L, 0L), unknownPerson(2L)), 10_000_000L);

        assertNotEquals(Optional.empty(), simulation.ageOf(PersonId.of(1L)));
        assertEquals(Optional.empty(), simulation.ageOf(PersonId.of(2L)),
                "an unknown birth has no age, not an age of zero");
        assertTrue(simulation.persons().find(PersonId.of(2L)).orElseThrow().birthAt().isEmpty(),
                "and asking did not invent one");
        assertEquals(Optional.empty(), simulation.ageAt(PersonId.of(2L), SimulationTime.ZERO),
                "including at the very start of the world");
        assertEquals(Optional.of(new HumanTime.Age(0L, 0L)),
                simulation.ageAt(PersonId.of(1L), SimulationTime.ZERO),
                "while a known birth at the world's start is a real age of zero");
    }

    @Test
    void aQueryBeforeAKnownBirthIsRefusedThroughEveryEntryPoint() {
        long birth = 5_000L;
        WorldSimulation simulation = worldWith(List.of(person(1L, birth)), 5_000L);
        PersonId id = PersonId.of(1L);

        assertThrows(IllegalArgumentException.class,
                () -> simulation.ageAt(id, SimulationTime.of(4_999L)));
        assertThrows(IllegalArgumentException.class,
                () -> simulation.persons().ageAt(id, SimulationTime.of(4_999L)));
        assertEquals(Optional.of(new HumanTime.Age(0L, 0L)),
                simulation.ageAt(id, SimulationTime.of(birth)),
                "and the boundary itself is answered, not refused");
    }

    @Test
    void aNegativeDurationIsRefusedRatherThanBecomingAPlausibleAge() {
        assertThrows(IllegalArgumentException.class, () -> HumanTime.daysLived(-1L));
        assertThrows(IllegalArgumentException.class, () -> HumanTime.yearsLived(-1L));
        assertThrows(IllegalArgumentException.class, () -> HumanTime.ageIn(-1L));
    }

    @Test
    void anAgeThatDoesNotDescribeOneDurationCannotBeConstructed() {
        assertThrows(IllegalArgumentException.class, () -> new HumanTime.Age(365L, 0L),
                "365 days is one year, so zero years is not a duration that exists");
        assertThrows(IllegalArgumentException.class, () -> new HumanTime.Age(0L, 1L),
                "one year is at least 365 days");
        assertThrows(IllegalArgumentException.class, () -> new HumanTime.Age(-1L, 0L));
        assertThrows(IllegalArgumentException.class, () -> new HumanTime.Age(0L, -1L));
    }

    @Test
    void anAgeIsIdenticalAfterASaveAndAReload() {
        long birth = 900_000L;
        WorldSimulation simulation = worldWith(List.of(person(1L, birth)), birth + A_YEAR + 25_000L);
        WorldSimulation reloaded = reload(simulation);

        assertEquals(simulation.ageOf(PersonId.of(1L)), reloaded.ageOf(PersonId.of(1L)));
        assertEquals(Optional.of(new HumanTime.Age(366L, 1L)), reloaded.ageOf(PersonId.of(1L)),
                "one year and one day, and the reload changed neither");
        assertEquals(simulation.tickCount(), reloaded.tickCount());
    }

    @Test
    void anAgeDoesNotDependOnTheOrderPeopleWereRestoredIn() {
        List<Person> forwards = List.of(person(1L, 1_000L), person(2L, 2_000L), person(3L, 3_000L));
        List<Person> backwards = List.of(forwards.get(2), forwards.get(1), forwards.get(0));

        WorldSimulation forwardWorld = worldWith(forwards, 5_000_000L);
        WorldSimulation backwardWorld = worldWith(backwards, 5_000_000L);

        for (long id = 1L; id <= 3L; id++) {
            assertEquals(forwardWorld.ageOf(PersonId.of(id)), backwardWorld.ageOf(PersonId.of(id)),
                    "the age of person " + id + " is a fact about one person, not about a list");
        }
        assertNotEquals(forwardWorld.persons().ids(), backwardWorld.persons().ids(),
                "the two worlds really are ordered differently");
    }

    @Test
    void timePassingAcrossBirthdaysAndDayBoundariesRewritesNobodyAndRecordsNothing() {
        // The year boundary is a day boundary too, so starting 100 ticks short of it and advancing
        // past it crosses both at once, and the following two days cover the day boundary again.
        WorldSimulation simulation = worldWith(List.of(person(1L, 0L), person(2L, 0L)), A_YEAR - 100L);
        List<Person> before = simulation.persons().all();
        List<HistoricalFact> historyBefore = simulation.history().all();

        advance(simulation, 200L);

        assertEquals(Optional.of(new HumanTime.Age(365L, 1L)), simulation.ageOf(PersonId.of(1L)),
                "the first birthday passed while time moved");
        assertNothingWasRewritten(simulation, before, historyBefore);

        advance(simulation, 2L * 24_000L);

        assertEquals(Optional.of(new HumanTime.Age(367L, 1L)), simulation.ageOf(PersonId.of(1L)),
                "and two more day boundaries passed");
        assertEquals(Optional.of(new HumanTime.Age(367L, 1L)), simulation.ageOf(PersonId.of(2L)));
        assertNothingWasRewritten(simulation, before, historyBefore);
    }

    private static void assertNothingWasRewritten(WorldSimulation simulation, List<Person> before,
            List<HistoricalFact> historyBefore) {
        List<Person> after = simulation.persons().all();
        assertEquals(before.size(), after.size());
        for (int i = 0; i < before.size(); i++) {
            assertSame(before.get(i), after.get(i),
                    "advancing past a birthday must not rewrite a person record");
        }
        assertEquals(before, after, "no field of any person changed");
        assertEquals(historyBefore, simulation.history().all(),
                "a birthday and a day boundary are not historical facts");
        assertTrue(after.stream().noneMatch(Person::projectionActive),
                "and no projection state was touched");
    }

    private static void advance(WorldSimulation simulation, long ticks) {
        for (long i = 0L; i < ticks; i++) {
            simulation.tick();
        }
    }

    private static WorldSimulation worldWith(List<Person> people, long tick) {
        Settlements settlements = Settlements.empty();
        WorldHistory history = WorldHistory.empty();
        Settlement founded = settlements.create("Aquileia", SimulationTime.of(tick),
                WorldPosition.overworld(0, 0));
        history.record(new SettlementFounded(founded.foundedAt(), founded));
        return new WorldSimulation(
                new SimulationContext(SimulationTime.of(tick), NO_WORLD, settlements, history,
                        new SimulationRandom(SimulationData.DEFAULT_SEED), Persons.restore(people),
                        Buildings.empty(), Households.empty()),
                List.of());
    }

    private static WorldSimulation reload(WorldSimulation simulation) {
        // The production source of a document rather than a hand-built one, so a collection added to
        // the model reaches this mirror without an argument being remembered here.
        SimulationData saved = simulation.captureSnapshot().document();
        SimulationData migrated = SimulationDataMigrations.migrate(saved);
        return new WorldSimulation(new SimulationContext(SimulationTime.of(migrated.tick()), NO_WORLD,
                Settlements.restore(migrated.settlements()), WorldHistory.restore(migrated.history()),
                new SimulationRandom(migrated.seed()), Persons.restore(migrated.people()),
                Buildings.restore(migrated.buildings()), Households.restore(migrated.households()),
                EndedPairs.restore(migrated.endedPairs())),
                List.of());
    }

    private static Person person(long id, long birthTick) {
        return new Person(PersonId.of(id), "Person " + id, AQUILEIA, true, 0L, false, List.of(),
                Optional.empty(), Optional.of(SimulationTime.of(birthTick)));
    }

    private static Person unknownPerson(long id) {
        return new Person(PersonId.of(id), "Person " + id, AQUILEIA, true, 0L, false, List.of(),
                Optional.empty(), Optional.empty());
    }
}
