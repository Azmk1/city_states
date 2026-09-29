package com.citystates.simulation.demography;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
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
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.building.ConstructionSubsystem;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.data.SimulationDataMigrations;
import com.citystates.simulation.history.HistoricalFact;
import com.citystates.simulation.history.PersonBorn;
import com.citystates.simulation.history.PersonDied;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.person.EndedPairs;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.person.Persons;
import com.citystates.simulation.person.WorkRoutineSubsystem;
import com.citystates.simulation.settlement.FoodProductionSubsystem;
import com.citystates.simulation.settlement.HouseholdConsumptionSubsystem;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import com.citystates.simulation.settlement.SubsistenceDriftSubsystem;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * The demographic seam: a rule decides, the world commits, and nothing in between touches canonical
 * truth.
 *
 * <p>The properties defended here are the ones the seam exists for. A proposal changes nothing until it
 * is committed; a committed transition is the canonical transaction and nothing else, down to the
 * settlement's count and its one historical fact; a refused transition leaves no trace and consumes no
 * identity; ordering is proposal order and never a hash map's; randomness is addressed, so the order a
 * rule visits people in cannot change an outcome; evaluation records no history; the population count
 * never moves without an identity behind it; and the seam is given no way to reach the mutable
 * collections, no way to ask about a chunk or a player, and no way to commit at all.
 *
 * <p><b>Nothing here reads the world.</b> Every fixture uses a {@link WorldView} that throws from both
 * methods, so a demographic decision that suddenly needed a chunk or the game clock would fail this
 * file rather than quietly pass it, and one test counts the calls to prove the view is never touched.
 *
 * <p>The fixture rules are test-only. This slice registers no demographic rule in production, so there
 * is also no production policy here to test: what is proven is the mechanism a later rule will use.
 */
class DemographicSeamTest {

    private static final SettlementId AQUILEIA = SettlementId.of(1L);

    /** Ticks in one logical day, spelled out so the cadence claim cannot drift silently. */
    private static final long A_DAY = 24_000L;

    /** A stream constant for the fixtures, standing in for a rule's own. */
    private static final long STREAM = 0x64656d6f_5f737472L;

    private static final WorldView UNREADABLE_WORLD = new WorldView() {
        @Override
        public long worldGameTime() {
            throw new AssertionError("a demographic decision must not read game time");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("a demographic decision must not inspect or load chunks");
        }
    };

    @Test
    void aWorldWithNoDemographicRuleChangesNobodyOnItsOwn() {
        Fixture fixture = fixture(noDemographicRules());
        List<Person> peopleBefore = fixture.world().persons().all();
        List<HistoricalFact> historyBefore = fixture.world().history().all();
        long populationBefore = fixture.populationOf(AQUILEIA);

        advance(fixture.world(), A_DAY + 1L);

        List<Person> peopleAfter = fixture.world().persons().all();
        assertEquals(peopleBefore.size(), peopleAfter.size());
        for (int i = 0; i < peopleBefore.size(); i++) {
            assertSame(peopleBefore.get(i), peopleAfter.get(i),
                    "a day passing with no demographic rule must not rewrite a person");
        }
        assertEquals(historyBefore, fixture.world().history().all(),
                "and must record no fact");
        assertEquals(populationBefore, fixture.populationOf(AQUILEIA));
        assertEquals(List.of("subsistence-drift", "building-construction", "work-routine",
                "food-production", "household-consumption"), fixture.world().subsystemIds(),
                "and the registered set is still exactly the five that existed before this slice");
    }

    @Test
    void aProposalChangesNothingUntilATickCommitsIt() {
        Fixture fixture = fixture(List.of());
        List<Person> peopleBefore = fixture.world().persons().all();
        List<HistoricalFact> historyBefore = fixture.world().history().all();
        long populationBefore = fixture.populationOf(AQUILEIA);

        fixture.context().demography().propose(
                new DemographicTransition.Birth(Optional.of("Giulia"), Optional.empty(),  fixture.first().id(), fixture.second().id(),
                        fixture.household().id()));

        List<Person> peopleAfterProposal = fixture.world().persons().all();
        assertEquals(peopleBefore.size(), peopleAfterProposal.size(),
                "deciding that somebody should be born creates nobody");
        for (int i = 0; i < peopleBefore.size(); i++) {
            assertSame(peopleBefore.get(i), peopleAfterProposal.get(i));
        }
        assertEquals(historyBefore, fixture.world().history().all(),
                "and evaluation is not history");
        assertEquals(populationBefore, fixture.populationOf(AQUILEIA),
                "and moves no count");

        fixture.world().tick();

        assertEquals(peopleBefore.size() + 1, fixture.world().persons().all().size(),
                "the tick is where the decision becomes a person");
    }

    @Test
    void aProposedBirthCommitsThroughTheCanonicalBirthTransactionAndNothingElse() {
        Fixture fixture = fixture(List.of());
        long tick = fixture.context().time().tick();
        List<HistoricalFact> historyBefore = fixture.world().history().all();

        List<DemographicOutcome> outcomes = fixture.world().commitDemographicTransitions(
                List.of(new DemographicTransition.Birth(Optional.of("Giulia"), Optional.empty(),  fixture.first().id(),
                        fixture.second().id(), fixture.household().id())));

        DemographicOutcome.Committed committed = assertInstanceOf(DemographicOutcome.Committed.class,
                outcomes.get(0));
        Person born = committed.person();
        assertEquals(Optional.of("Giulia"), born.name());
        assertEquals(Optional.of(SimulationTime.of(tick)), born.birthAt(),
                "a birth is dated at the tick the transaction ran, never at a time a proposal chose");
        assertEquals(List.of(fixture.first().id(), fixture.second().id()), born.parents(),
                "both parents, in the order the proposal named them");
        assertEquals(Optional.of(fixture.household().id()), fixture.world().householdOf(born.id()).map(Household::id),
                "the newborn joined the household the proposal named");
        assertEquals(3L, fixture.populationOf(AQUILEIA),
                "the settlement's count moved by exactly one identity");
        assertEquals(historyBefore.size() + 1, fixture.world().history().all().size(),
                "and exactly one historical fact was appended");
        HistoricalFact appended = fixture.world().history().all().get(historyBefore.size());
        PersonBorn fact = assertInstanceOf(PersonBorn.class, appended);
        assertEquals(SimulationTime.of(tick), fact.at());
        assertEquals(born, fact.newborn());
    }

    @Test
    void aProposedDeathCommitsThroughTheCanonicalLogicalDeathTransactionAndNothingElse() {
        Fixture fixture = fixture(List.of());
        long tick = fixture.context().time().tick();
        List<HistoricalFact> historyBefore = fixture.world().history().all();

        List<DemographicOutcome> outcomes = fixture.world().commitDemographicTransitions(
                List.of(new DemographicTransition.Death(fixture.first().id())));

        DemographicOutcome.Committed committed = assertInstanceOf(DemographicOutcome.Committed.class,
                outcomes.get(0));
        assertFalse(committed.person().alive(), "the committed person is the retained dead record");
        assertFalse(fixture.world().persons().find(fixture.first().id()).orElseThrow().alive());
        assertEquals(1L, fixture.populationOf(AQUILEIA), "one identity fewer");
        PersonDied fact = assertInstanceOf(PersonDied.class,
                fixture.world().history().all().get(historyBefore.size()));
        assertEquals(SimulationTime.of(tick), fact.at());
        assertEquals(fixture.first().id(), fact.person().id());
    }

    @Test
    void aRefusedBirthLeavesCanonicalStateUnchangedAndConsumesNoIdentity() {
        Fixture fixture = fixture(List.of());
        List<Person> peopleBefore = fixture.world().persons().all();
        List<HistoricalFact> historyBefore = fixture.world().history().all();

        List<DemographicOutcome> outcomes = fixture.world().commitDemographicTransitions(
                List.of(new DemographicTransition.Birth(Optional.of("Nobody"), Optional.empty(),  fixture.first().id(), fixture.second().id(),
                        HouseholdId.of(999L))));

        DemographicOutcome.Refused refused = assertInstanceOf(DemographicOutcome.Refused.class, outcomes.get(0));
        assertTrue(refused.reason().contains("999"), "the refusal names what was wrong: " + refused.reason());
        assertEquals(peopleBefore, fixture.world().persons().all(),
                "a refused birth creates no person, not even a dead one");
        assertEquals(historyBefore, fixture.world().history().all(), "and appends no fact");
        assertEquals(2L, fixture.populationOf(AQUILEIA));

        Person next = fixture.world().createPerson("After", AQUILEIA, Optional.empty());
        assertEquals(fixture.second().id().value() + 1L, next.id().value(),
                "and consumed no identity, so the next person gets the id the refusal did not");
    }

    @Test
    void conflictingProposalsInOneWindowAreSettledByProposalOrderAndNeverDoubleApplied() {
        Fixture fixture = fixture(List.of());
        PersonId dying = fixture.first().id();

        List<DemographicOutcome> deathFirst = fixture.world().commitDemographicTransitions(List.of(
                new DemographicTransition.Death(dying),
                new DemographicTransition.Birth(Optional.of("Orphan"), Optional.empty(),  dying, fixture.second().id(), fixture.household().id())));

        assertInstanceOf(DemographicOutcome.Committed.class, deathFirst.get(0));
        DemographicOutcome.Refused refusedBirth = assertInstanceOf(DemographicOutcome.Refused.class,
                deathFirst.get(1));
        assertEquals(1L, fixture.populationOf(AQUILEIA),
                "the birth was refused, so exactly one identity left the world");
        assertTrue(refusedBirth.reason().toLowerCase().contains("dead"), refusedBirth.reason());

        List<DemographicOutcome> secondDeath = fixture.world().commitDemographicTransitions(
                List.of(new DemographicTransition.Death(dying)));
        assertInstanceOf(DemographicOutcome.Refused.class, secondDeath.get(0),
                "a second death for a person who is already dead is refused rather than applied twice");
        assertEquals(1L, fixture.populationOf(AQUILEIA));
        assertEquals(1, fixture.world().history().all().stream()
                .filter(fact -> fact instanceof PersonDied).count(),
                "and appends no second fact");
    }

    @Test
    void theSameWindowWithTheOppositeOrderCommitsBothProposals() {
        Fixture fixture = fixture(List.of());
        PersonId dying = fixture.first().id();

        List<DemographicOutcome> birthFirst = fixture.world().commitDemographicTransitions(List.of(
                new DemographicTransition.Birth(Optional.of("Orphan"), Optional.empty(),  dying, fixture.second().id(), fixture.household().id()),
                new DemographicTransition.Death(dying)));

        assertInstanceOf(DemographicOutcome.Committed.class, birthFirst.get(0));
        assertInstanceOf(DemographicOutcome.Committed.class, birthFirst.get(1));
        assertEquals(2L, fixture.populationOf(AQUILEIA), "one born, one dead, from two live parents");
        assertEquals(1, fixture.world().history().all().stream()
                .filter(fact -> fact instanceof PersonBorn).count(), "one birth fact");
        assertEquals(1, fixture.world().history().all().stream()
                .filter(fact -> fact instanceof PersonDied).count(), "and one death fact");
    }

    @Test
    void proposalsAreCommittedInProposalOrderAndNotInAnyHashOrder() {
        Fixture fixture = fixture(List.of());

        List<DemographicOutcome> outcomes = fixture.world().commitDemographicTransitions(List.of(
                new DemographicTransition.Birth(Optional.of("First"), Optional.empty(),  fixture.first().id(), fixture.second().id(),
                        fixture.household().id()),
                new DemographicTransition.Birth(Optional.of("Second"), Optional.empty(),  fixture.first().id(), fixture.second().id(),
                        fixture.household().id()),
                new DemographicTransition.Birth(Optional.of("Third"), Optional.empty(),  fixture.first().id(), fixture.second().id(),
                        fixture.household().id())));

        Person first = ((DemographicOutcome.Committed) outcomes.get(0)).person();
        Person second = ((DemographicOutcome.Committed) outcomes.get(1)).person();
        Person third = ((DemographicOutcome.Committed) outcomes.get(2)).person();
        assertEquals(first.id().value() + 1L, second.id().value(),
                "identities are allocated in proposal order");
        assertEquals(second.id().value() + 1L, third.id().value());
        List<Person> people = fixture.world().persons().all();
        assertEquals(List.of(Optional.of("First"), Optional.of("Second"), Optional.of("Third")),
                people.subList(people.size() - 3, people.size()).stream().map(Person::name).toList(),
                "and the creation-ordered list holds them in that order");
    }

    @Test
    void theDrawIsAddressedBySubjectSoVisitOrderCannotChangeIt() {
        Fixture forwards = fixture(List.of());
        long forOne = forwards.context().demography().draw(100L, STREAM, 1L);
        long forTwo = forwards.context().demography().draw(100L, STREAM, 2L);

        Fixture backwards = fixture(List.of());
        long twoFirst = backwards.context().demography().draw(100L, STREAM, 2L);
        long oneSecond = backwards.context().demography().draw(100L, STREAM, 1L);

        assertEquals(forOne, oneSecond, "a draw is a function of the subject, not of when it was asked");
        assertEquals(forTwo, twoFirst);
        assertEquals(forwards.context().random().nextLong(100L, STREAM, forwards.context().time().tick(), 1L),
                forOne,
                "and the seam fills in the current tick rather than letting a rule choose one");
    }

    @Test
    void randomnessIsReproducibleFromTheSameSeedAndDoesNotRestartOnAReload() {
        Fixture fixture = fixture(List.of());
        fixture.world().commitDemographicTransitions(
                List.of(new DemographicTransition.Death(fixture.first().id())));
        long drawnBefore = fixture.context().demography().draw(1_000L, STREAM, fixture.second().id().value());

        Restored reloaded = reload(fixture.world());

        assertEquals(drawnBefore,
                reloaded.context().demography().draw(1_000L, STREAM, fixture.second().id().value()),
                "the same seed and the same tick return the same value after a restart, because no "
                        + "cursor is persisted and none was ever advanced");
    }

    @Test
    void historyIsAppendedOnlyForCommittedTransitions() {
        Fixture fixture = fixture(List.of());
        List<HistoricalFact> before = fixture.world().history().all();

        fixture.world().commitDemographicTransitions(
                List.of(new DemographicTransition.Death(PersonId.of(9_999L))));

        assertEquals(before, fixture.world().history().all(),
                "a refused transition is not history");

        fixture.context().demography().propose(new DemographicTransition.Death(fixture.first().id()));
        assertEquals(before, fixture.world().history().all(), "nor is a decision");
        fixture.world().tick();
        assertEquals(before.size() + 1, fixture.world().history().all().size(),
                "only the committed one is");
    }

    @Test
    void thePopulationCountNeverMovesWithoutAnIdentityBehindIt() {
        Fixture fixture = fixture(List.of());
        fixture.world().commitDemographicTransitions(List.of(
                new DemographicTransition.Birth(Optional.of("Giulia"), Optional.empty(),  fixture.first().id(), fixture.second().id(),
                        fixture.household().id()),
                new DemographicTransition.Death(fixture.second().id())));

        for (Settlement settlement : fixture.world().settlements().all()) {
            long identities = fixture.world().persons().all().stream()
                    .filter(person -> person.alive() && person.settlementId().equals(settlement.id()))
                    .count();
            assertEquals(identities, settlement.population(),
                    "settlement " + settlement.id().value() + " counts exactly its living identities");
        }
        assertEquals(2L, fixture.populationOf(AQUILEIA), "two parents, one born, one dead");
    }

    @Test
    void theSeamOffersNoMutableHandleOnTheWorld() {
        for (Method method : DemographicSeam.class.getDeclaredMethods()) {
            if (!java.lang.reflect.Modifier.isPublic(method.getModifiers())) {
                continue;
            }
            String returned = method.getReturnType().getSimpleName();
            for (String forbidden : List.of("Persons", "Settlements", "Households", "WorldHistory",
                    "Buildings", "WorldSimulation", "WorldView")) {
                assertNotEquals(forbidden, returned,
                        "a demographic rule must not be handed " + forbidden + " (via " + method.getName() + ")");
            }
        }
        assertTrue(DemographicSeam.class.getDeclaredMethods().length > 0);
    }

    @Test
    void theWorldCommitsWithNoSubsystemRegisteredAtAll() {
        Fixture fixture = fixture(List.of());

        assertEquals(List.of(), fixture.world().subsystemIds(),
                "nothing is registered, so no subsystem can be doing the committing");
        fixture.context().demography().propose(new DemographicTransition.Birth(Optional.of("Giulia"), Optional.empty(), 
                fixture.first().id(), fixture.second().id(), fixture.household().id()));
        fixture.world().tick();

        assertEquals(3L, fixture.populationOf(AQUILEIA),
                "the tick committed the proposal because the world commits, not a subsystem");
    }

    @Test
    void aDemographicDecisionNeverAsksThePhysicalWorldAnything() {
        CountingWorldView counter = new CountingWorldView();
        SimulationContext context = new SimulationContext(SimulationTime.of(5_000L), counter,
                Settlements.empty(), WorldHistory.empty(), new SimulationRandom(SimulationData.DEFAULT_SEED),
                Persons.empty(), Buildings.empty(), Households.empty());
        WorldSimulation simulation = new WorldSimulation(context, List.of());
        simulation.foundSettlement("Aquileia", WorldPosition.overworld(64, -32));
        Person first = simulation.createPerson("Lucia", AQUILEIA, Optional.empty());
        Person second = simulation.createPerson("Marco", AQUILEIA, Optional.empty());
        Household household = simulation.createHousehold(AQUILEIA);
        simulation.addHouseholdMember(household.id(), first.id());
        simulation.addHouseholdMember(household.id(), second.id());
        int before = counter.calls;

        context.demography().propose(new DemographicTransition.Birth(Optional.of("Giulia"), Optional.empty(),  first.id(), second.id(),
                household.id()));
        simulation.tick();

        assertEquals(before, counter.calls,
                "a birth of a person with nothing loaded asks about no chunk and no game time");
    }

    @Test
    void aCommittedTransitionSurvivesASaveAndARestart() {
        Fixture fixture = fixture(List.of());
        fixture.world().commitDemographicTransitions(List.of(
                new DemographicTransition.Birth(Optional.of("Giulia"), Optional.empty(),  fixture.first().id(), fixture.second().id(),
                        fixture.household().id()),
                new DemographicTransition.Death(fixture.first().id())));
        SimulationData document = fixture.world().captureSnapshot().document();

        WorldSimulation restored = reload(fixture.world()).world();

        assertEquals(document.people(), restored.persons().all());
        assertEquals(document.history(), restored.history().all());
        assertEquals(fixture.populationOf(AQUILEIA),
                restored.settlements().find(AQUILEIA).orElseThrow().population(),
                "the count a demographic transaction moved comes back with the identities it describes");
        Person born = restored.persons().all().stream()
                .filter(person -> person.name().equals(Optional.of("Giulia"))).findFirst().orElseThrow();
        assertEquals(Optional.of(SimulationTime.of(0L)), born.birthAt(),
                "and a born person's birth time is their own, not the reload's");
    }

    @Test
    void aBareContextProposesIntoABufferNobodyCommits() {
        SimulationContext context = new SimulationContext(SimulationTime.ZERO, UNREADABLE_WORLD,
                Settlements.empty(), WorldHistory.empty(), new SimulationRandom(SimulationData.DEFAULT_SEED),
                Persons.empty(), Buildings.empty(), Households.empty());

        context.demography().propose(new DemographicTransition.Death(PersonId.of(1L)));

        assertSame(context.demography(), context.demography(),
                "one seam per context, and proposing into a world nobody is ticking changes nothing");
        assertEquals(Optional.empty(), context.demography().person(PersonId.of(1L)));
    }

    @Test
    void anUnknownPersonIsRefusedRatherThanThrownAtTheCaller() {
        Fixture fixture = fixture(List.of());

        DemographicOutcome.Refused refused = assertInstanceOf(DemographicOutcome.Refused.class,
                fixture.world().commitDemographicTransitions(
                        List.of(new DemographicTransition.Death(PersonId.of(4_242L)))).get(0));

        assertTrue(refused.reason().contains("4242"), refused.reason());
        assertThrows(NullPointerException.class, () -> fixture.context().demography().propose(null));
        assertThrows(NullPointerException.class,
                () -> fixture.world().commitDemographicTransitions(null));
    }

    // ---------------------------------------------------------------------------------------------
    // Fixture
    // ---------------------------------------------------------------------------------------------

    /** One settlement, two parents who belong to one household, and no subsystem unless a test asks. */
    private static Fixture fixture(List<Subsystem> subsystems) {
        SimulationContext context = new SimulationContext(SimulationTime.ZERO, UNREADABLE_WORLD,
                Settlements.empty(), WorldHistory.empty(), new SimulationRandom(SimulationData.DEFAULT_SEED),
                Persons.empty(), Buildings.empty(), Households.empty());
        WorldSimulation world = new WorldSimulation(context, subsystems);
        world.foundSettlement("Aquileia", WorldPosition.overworld(64, -32));
        Person first = world.createPerson("Lucia", AQUILEIA, Optional.empty());
        Person second = world.createPerson("Marco", AQUILEIA, Optional.empty());
        Household household = world.createHousehold(AQUILEIA);
        world.addHouseholdMember(household.id(), first.id());
        world.addHouseholdMember(household.id(), second.id());
        return new Fixture(context, world, first, second, household);
    }

    private record Fixture(SimulationContext context, WorldSimulation world, Person first, Person second,
            Household household) {

        long populationOf(SettlementId settlementId) {
            return world.settlements().find(settlementId).orElseThrow().population();
        }
    }

    /**
     * Every subsystem that existed before the demographic seam — and, deliberately, none of the two
     * that go through it.
     *
     * <p><b>Named for what it is rather than for what production is.</b> This method used to be called
     * {@code productionSubsystems}, which was true when the seam was written and stopped being true
     * the moment fertility and mortality were registered; the name outlived the fact, which is the
     * A4.6 composition-drift bug in its purest form. Production composition is claimed by exactly one
     * place per module — {@code ServerSimulation} in the glue, {@code WorldCompositionTest} in the
     * core — so that adding a subsystem has one obvious home to update rather than several copies
     * that each have to be remembered.
     */
    private static List<Subsystem> noDemographicRules() {
        return List.of(new SubsistenceDriftSubsystem(), new ConstructionSubsystem(),
                new WorkRoutineSubsystem(), new FoodProductionSubsystem(),
                new HouseholdConsumptionSubsystem());
    }

    private static void advance(WorldSimulation simulation, long ticks) {
        for (long i = 0L; i < ticks; i++) {
            simulation.tick();
        }
    }

    private record Restored(SimulationContext context, WorldSimulation world) {
    }

    /** What a load does: rebuild every family from the document, and register the same subsystems. */
    private static Restored reload(WorldSimulation simulation) {
        // The production source of a document rather than a hand-built one: one call, and every
        // collection this build persists is in it.
        SimulationData saved = simulation.captureSnapshot().document();
        SimulationData migrated = SimulationDataMigrations.migrate(saved);
        SimulationContext context = new SimulationContext(SimulationTime.of(migrated.tick()),
                UNREADABLE_WORLD, Settlements.restore(migrated.settlements()),
                WorldHistory.restore(migrated.history()), new SimulationRandom(migrated.seed()),
                Persons.restore(migrated.people()), Buildings.restore(migrated.buildings()),
                Households.restore(migrated.households()),
                EndedPairs.restore(migrated.endedPairs()));
        return new Restored(context, new WorldSimulation(context, List.of()));
    }

    /** A world view that counts how often anything asks it about the physical world. */
    private static final class CountingWorldView implements WorldView {

        private int calls;

        @Override
        public long worldGameTime() {
            calls++;
            return 0L;
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            calls++;
            return false;
        }
    }
}
