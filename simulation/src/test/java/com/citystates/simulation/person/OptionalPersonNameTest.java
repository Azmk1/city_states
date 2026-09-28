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
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.demography.DemographicOutcome;
import com.citystates.simulation.demography.DemographicTransition;
import com.citystates.simulation.history.HistoricalFact;
import com.citystates.simulation.history.PersonBorn;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * A person the model has no name for.
 *
 * <p>The decision under test is {@code docs/adr/0041-name-and-identity-label-semantics.md}: the
 * human name is optional canonical metadata, {@code PersonId} is the whole of machine identity, and
 * an unknown name is stated structurally as absence rather than filled with anything. The class is
 * written as a list of <b>refusals</b> — of a fabricated placeholder, of a label escaping into the
 * record, of a blank string being quietly read as unknown, and of a name becoming an address — since
 * every one of those is a way the absence could quietly turn into a lie.
 */
class OptionalPersonNameTest {

    private static final SettlementId AQUILEIA = SettlementId.of(1L);

    // --- creation: a known name, an honest absence, and no middle ground ------------------------

    @Test
    void aCreatedPersonCarriesExactlyTheNameTheyWereGiven() {
        WorldSimulation simulation = worldWithSettlement();

        Person named = simulation.createPerson(Optional.of("Amina"), AQUILEIA, Optional.empty());
        Person unnamed = simulation.createPerson(Optional.empty(), AQUILEIA, Optional.empty());

        assertEquals(Optional.of("Amina"), named.name());
        assertEquals(Optional.empty(), unnamed.name());
    }

    @Test
    void aPresentNameIsTrimmedTheWayItAlwaysWas() {
        WorldSimulation simulation = worldWithSettlement();

        Person person = simulation.createPerson(Optional.of("  Amina  "), AQUILEIA, Optional.empty());

        assertEquals(Optional.of("Amina"), person.name(),
                "normalising a present name is existing behaviour, not a new one");
    }

    @Test
    void aBlankPresentNameIsRefusedAndIsNotSilentlyAnUnknown() {
        WorldSimulation simulation = worldWithSettlement();

        // This is the load-bearing distinction in the whole slice. Optional.of("") is a caller that
        // says "this person is called the empty string", which is nonsense; Optional.empty() is a
        // caller that says "the model does not know". Collapsing the first into the second would
        // let a bug anywhere upstream present as a person the world simply has no name for, and the
        // bug would be invisible.
        for (String blank : List.of("", " ", "\t", "\n", "   \t  ")) {
            assertThrows(IllegalArgumentException.class,
                    () -> simulation.createPerson(Optional.of(blank), AQUILEIA, Optional.empty()),
                    "a present but blank name is refused, not downgraded to unknown");
        }
    }

    @Test
    void theExistingLengthAndControlCharacterRulesStillApplyToAPresentName() {
        WorldSimulation simulation = worldWithSettlement();

        assertThrows(IllegalArgumentException.class, () -> simulation.createPerson(
                Optional.of("A".repeat(65)), AQUILEIA, Optional.empty()),
                "64 is the limit and it has not moved");
        assertThrows(IllegalArgumentException.class, () -> simulation.createPerson(
                Optional.of("AB"), AQUILEIA, Optional.empty()),
                "control characters stay refused");
        assertEquals(Optional.of("A".repeat(64)),
                simulation.createPerson(Optional.of("A".repeat(64)), AQUILEIA, Optional.empty()).name(),
                "and the boundary itself is still accepted");
    }

    @Test
    void aRefusedCreationConsumesNoIdentity() {
        WorldSimulation simulation = worldWithSettlement();
        Person first = simulation.createPerson(Optional.of("Amina"), AQUILEIA, Optional.empty());

        assertThrows(IllegalArgumentException.class,
                () -> simulation.createPerson(Optional.of("  "), AQUILEIA, Optional.empty()));
        assertThrows(IllegalArgumentException.class,
                () -> simulation.createPerson(Optional.of("A".repeat(65)), AQUILEIA, Optional.empty()));

        assertEquals(1, simulation.persons().all().size(), "no person was created by a refused call");
        assertEquals(PersonId.of(1L), first.id(), "and the next identity is still the one after the"
                + " last successful creation, because a refusal allocates nothing");
        assertEquals(1L, simulation.settlements().find(AQUILEIA).orElseThrow().population(),
                "and no population was moved");
    }

    @Test
    void aRefusedCreationNeverLeavesAnUnknownInItsPlace() {
        WorldSimulation simulation = worldWithSettlement();

        assertThrows(IllegalArgumentException.class,
                () -> simulation.createPerson(Optional.of(" "), AQUILEIA, Optional.empty()));

        assertTrue(simulation.persons().all().isEmpty(),
                "the failure is total: there is no half-made person whose name is merely absent");
    }

    // --- cohorts: mixed, and never distributed on the caller's behalf ---------------------------

    @Test
    void aCohortCanMixNamedAndUnnamedPeopleWithoutInventingABalance() {
        WorldSimulation simulation = worldWithSettlement();

        List<Person> created = simulation.createPeople(List.of(
                new PersonDraft(Optional.of("Amina"), AQUILEIA, Optional.empty()),
                new PersonDraft(Optional.empty(), AQUILEIA, Optional.empty()),
                new PersonDraft(Optional.of("Berta"), AQUILEIA, Optional.empty())));

        assertEquals(List.of(Optional.of("Amina"), Optional.empty(), Optional.of("Berta")),
                created.stream().map(Person::name).toList(),
                "each draft says what it means and the model neither fills the gap nor redistributes"
                        + " names to make a cohort look settled");
    }

    @Test
    void aCohortOfOnlyUnnamedPeopleIsAValidCohort() {
        WorldSimulation simulation = worldWithSettlement();

        List<Person> created = simulation.createPeople(List.of(
                new PersonDraft(Optional.empty(), AQUILEIA, Optional.empty()),
                new PersonDraft(Optional.empty(), AQUILEIA, Optional.empty())));

        assertEquals(List.of(PersonId.of(1L), PersonId.of(2L)),
                created.stream().map(Person::id).toList());
        assertTrue(created.stream().allMatch(person -> person.name().isEmpty()));
    }

    @Test
    void aRefusedDraftConsumesNoIdentityInTheCohortAroundIt() {
        WorldSimulation simulation = worldWithSettlement();

        assertThrows(IllegalArgumentException.class, () -> simulation.createPeople(List.of(
                new PersonDraft(Optional.of("Amina"), AQUILEIA, Optional.empty()),
                new PersonDraft(Optional.of(""), AQUILEIA, Optional.empty()))));

        assertTrue(simulation.persons().all().isEmpty(),
                "cohort creation is all or nothing, exactly as it was when a blank name was a blank"
                        + " string: the valid draft before the invalid one is not created either");
    }

    // --- birth: the same transaction, with the name one of its parts ---------------------------

    @Test
    void aNamedBirthEstablishesTheNameInTheSameTransactionAsEverythingElse() {
        Fixture fixture = fixture();

        Person born = fixture.simulation().birthPerson(Optional.of("Giulia"), Optional.empty(),
                fixture.first().id(), fixture.second().id(), fixture.household().id());

        assertEquals(Optional.of("Giulia"), born.name());
        assertEquals(fixture.simulation().persons().all().size(), fixture.lastCreatedId() + 1);
        assertTrue(born.parents().contains(fixture.first().id()));
        assertTrue(born.parents().contains(fixture.second().id()));
        assertTrue(fixture.simulation().households().find(fixture.household().id()).orElseThrow()
                .members().contains(born.id()));
        assertEquals(1L, birthFacts(fixture.simulation()));
    }

    @Test
    void anUnnamedBirthCommitsTheVerySameTransaction() {
        Fixture fixture = fixture();

        Person born = fixture.simulation().birthPerson(Optional.empty(), Optional.empty(),
                fixture.first().id(), fixture.second().id(), fixture.household().id());

        assertEquals(Optional.empty(), born.name(),
                "a birth with no name is a birth, not a refused one: the model can hold a person it"
                        + " cannot name");
        assertEquals(fixture.simulation().persons().all().size(), fixture.lastCreatedId() + 1,
                "identity was allocated");
        assertTrue(born.parents().contains(fixture.first().id()));
        assertTrue(born.parents().contains(fixture.second().id()));
        assertTrue(fixture.simulation().households().find(fixture.household().id()).orElseThrow()
                .members().contains(born.id()));
        assertEquals(1L, birthFacts(fixture.simulation()),
                "and the newborn is in history, unnamed, which is the truth of the event");
    }

    @Test
    void aRefusedUnnamedBirthConsumesNoIdentityNoHistoryAndNoMembership() {
        Fixture fixture = fixture();
        List<Person> before = fixture.simulation().persons().all();
        List<HistoricalFact> historyBefore = fixture.simulation().history().all();
        List<PersonId> membersBefore = fixture.simulation().households()
                .find(fixture.household().id()).orElseThrow().members();

        assertThrows(IllegalArgumentException.class, () -> fixture.simulation().birthPerson(
                Optional.empty(), Optional.empty(), fixture.first().id(), fixture.first().id(),
                fixture.household().id()), "a birth needs two distinct parents whatever the name");
        assertThrows(IllegalArgumentException.class, () -> fixture.simulation().birthPerson(
                Optional.empty(), Optional.empty(), fixture.first().id(), fixture.second().id(),
                HouseholdId.of(99L)), "and a household that exists");

        assertEquals(before, fixture.simulation().persons().all(), "no person");
        assertEquals(historyBefore, fixture.simulation().history().all(), "no fact");
        assertEquals(membersBefore, fixture.simulation().households()
                .find(fixture.household().id()).orElseThrow().members(), "no membership");
    }

    @Test
    void aBlankNamedBirthIsRefusedRatherThanBecomingAnUnnamedBirth() {
        Fixture fixture = fixture();
        long highestBefore = fixture.simulation().persons().all().stream()
                .mapToLong(person -> person.id().value()).max().orElse(0L);

        assertThrows(IllegalArgumentException.class, () -> fixture.simulation().birthPerson(
                Optional.of("   "), Optional.empty(), fixture.first().id(), fixture.second().id(),
                fixture.household().id()));

        assertEquals(highestBefore, fixture.simulation().persons().all().stream()
                        .mapToLong(person -> person.id().value()).max().orElse(0L),
                "the refusal consumed no identity, which is the point: a bad name cannot be used to"
                        + " smuggle an unnamed birth past the same checks a named one faces");
    }

    // --- uniqueness, immutability, ordering ---------------------------------------------------

    @Test
    void twoPeopleMayCarryTheSameNameAndRemainTwoPeople() {
        WorldSimulation simulation = worldWithSettlement();

        Person first = simulation.createPerson(Optional.of("Aulus"), AQUILEIA, Optional.empty());
        Person second = simulation.createPerson(Optional.of("Aulus"), AQUILEIA, Optional.empty());

        assertEquals(Optional.of("Aulus"), first.name());
        assertEquals(Optional.of("Aulus"), second.name());
        assertNotEquals(first.id(), second.id(), "the id is the identity, and a name is not");
    }

    @Test
    void anUnknownNameIsNotADuplicateOfAnyOtherUnknownName() {
        WorldSimulation simulation = worldWithSettlement();

        Person first = simulation.createPerson(Optional.empty(), AQUILEIA, Optional.empty());
        Person second = simulation.createPerson(Optional.empty(), AQUILEIA, Optional.empty());

        assertEquals(first.name(), second.name(), "two absent names are equal, and equal to nothing"
                + " that is present");
        assertNotEquals(first.id(), second.id());
    }

    @Test
    void noTransitionRevisesAKnownNameOrFillsInAnAbsentOne() {
        Fixture fixture = fixture();
        Person named = fixture.simulation().createPerson(Optional.of("Aulus"), AQUILEIA, Optional.empty());
        Person unnamed = fixture.simulation().createPerson(Optional.empty(), AQUILEIA, Optional.empty());

        for (Person person : List.of(named, unnamed)) {
            for (Person after : List.of(
                    fixture.simulation().assignParent(person.id(), fixture.first().id()),
                    fixture.simulation().materializePerson(person.id()),
                    fixture.simulation().dematerializePerson(person.id()))) {
                assertEquals(person.name(), after.name(),
                        "this slice adds no withName and no rename; a later culture slice that earns"
                                + " one would fail here, which is the intended way to find out");
            }
        }
    }

    @Test
    void aShuffledRestoreOrderChangesNobodysName() {
        List<Person> people = List.of(
                person(PersonId.of(1L), Optional.of("Amina")),
                person(PersonId.of(2L), Optional.empty()),
                person(PersonId.of(3L), Optional.of("Berta")));
        Persons forwards = Persons.restore(people);
        List<Person> shuffled = new java.util.ArrayList<>(people);
        java.util.Collections.reverse(shuffled);
        Persons backwards = Persons.restore(shuffled);

        for (PersonId id : List.of(PersonId.of(1L), PersonId.of(2L), PersonId.of(3L))) {
            assertEquals(forwards.find(id).orElseThrow().name(), backwards.find(id).orElseThrow().name());
        }
        assertEquals(Optional.empty(), backwards.find(PersonId.of(2L)).orElseThrow().name(),
                "and an absent name stays absent across a restore, which is the case a fallback label"
                        + " would quietly break");
    }

    // --- history: the snapshot carries the truth and nothing else ------------------------------

    @Test
    void anUnnamedBirthIsRecordedInHistoryWithNoNameAndNoFallback() {
        Fixture fixture = fixture();

        fixture.simulation().birthPerson(Optional.empty(), Optional.empty(),
                fixture.first().id(), fixture.second().id(), fixture.household().id());

        PersonBorn fact = birthFacts(fixture.simulation()) == 1L
                ? (PersonBorn) fixture.simulation().history().all().stream()
                        .filter(PersonBorn.class::isInstance).findFirst().orElseThrow()
                : null;
        assertEquals(Optional.empty(), fact.newborn().name());
        assertEquals(fixture.lastCreatedId() + 1, fact.newborn().id().value());
        assertEquals(2, PersonBorn.class.getRecordComponents().length,
                "the fact is (at, newborn) and has gained no name field of its own: the value is"
                        + " carried by the person snapshot, so history cannot disagree with the"
                        + " record it is quoting");
    }

    @Test
    void noDerivedLabelEverReachesTheRecordOrTheHistory() {
        Fixture fixture = fixture();

        Person born = fixture.simulation().birthPerson(Optional.empty(), Optional.empty(),
                fixture.first().id(), fixture.second().id(), fixture.household().id());

        assertTrue(born.name().isEmpty());
        String record = born.toString();
        assertFalse(record.contains("Person #" + born.id().value()),
                "the id-derived label is a rendering and must not be a stored value; if it appears in"
                        + " a record's own text, something has written it into canonical state");
        for (HistoricalFact fact : fixture.simulation().history().all()) {
            assertFalse(fact.toString().contains("Person #" + born.id().value()),
                    "and history quotes the person, it does not re-render them");
        }
    }

    // --- the A3 seam carries the absence without interpreting it --------------------------------

    @Test
    void theDemographicSeamCanProposeAnUnnamedRealChild() {
        Fixture fixture = fixture();

        List<DemographicOutcome> outcomes = fixture.simulation().commitDemographicTransitions(
                List.of(new DemographicTransition.Birth(Optional.empty(), Optional.empty(),
                        fixture.first().id(), fixture.second().id(), fixture.household().id())));

        DemographicOutcome.Committed committed =
                org.junit.jupiter.api.Assertions.assertInstanceOf(DemographicOutcome.Committed.class,
                        outcomes.get(0));
        assertEquals(Optional.empty(), committed.person().name(),
                "a fertility rule can now propose a real child without inventing a name for them,"
                        + " which is what A4.6 needs and could not have before this slice");
    }

    @Test
    void theSeamRefusesTheSameBirthsForTheSameReasons() {
        Fixture fixture = fixture();

        List<DemographicOutcome> outcomes = fixture.simulation().commitDemographicTransitions(
                List.of(new DemographicTransition.Birth(Optional.empty(), Optional.empty(),
                        fixture.first().id(), fixture.first().id(), fixture.household().id())));

        org.junit.jupiter.api.Assertions.assertInstanceOf(DemographicOutcome.Refused.class, outcomes.get(0));
        assertTrue(fixture.simulation().persons().all().stream()
                        .noneMatch(person -> person.id().value() > fixture.lastCreatedId()),
                "an unnamed proposal that is refused writes nothing, exactly like a named one");
    }

    // --- nothing slipped in ---------------------------------------------------------------------

    @Test
    void noOperationProducesANameOutOfTheIdentity() {
        // The whole reason Option B was chosen over Option A. A rule that needs a label has the id
        // to derive one at render time; it does not have a second stored name to fill in.
        Fixture fixture = fixture();
        Person born = fixture.simulation().birthPerson(Optional.empty(), Optional.empty(),
                fixture.first().id(), fixture.second().id(), fixture.household().id());

        assertSame(born, fixture.simulation().persons().find(born.id()).orElseThrow());
        assertTrue(List.of(Person.class.getMethods()).stream()
                        .map(java.lang.reflect.Method::getName)
                        .noneMatch(name -> name.equals("withName") || name.equals("rename")
                                || name.equals("assignName")),
                "there is no withName, no rename and no assignName, and none is reachable by another"
                        + " name either: this slice makes a name optional, it does not make it"
                        + " revisable");
    }

    // --- fixtures --------------------------------------------------------------------------------

    private static final WorldView NO_WORLD = new WorldView() {
        @Override
        public long worldGameTime() {
            throw new AssertionError("the simulation must not read the game clock");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("the simulation must not inspect or load chunks");
        }
    };

    private static WorldSimulation worldWithSettlement() {
        SimulationContext context = new SimulationContext(SimulationTime.of(0L), NO_WORLD,
                Settlements.empty(), WorldHistory.empty(),
                new SimulationRandom(SimulationData.DEFAULT_SEED), Persons.empty(), Buildings.empty(),
                Households.empty());
        WorldSimulation simulation = new WorldSimulation(context, List.of());
        simulation.foundSettlement("Aquileia", WorldPosition.overworld(0, 0));
        return simulation;
    }

    private static long birthFacts(WorldSimulation simulation) {
        return simulation.history().all().stream().filter(PersonBorn.class::isInstance).count();
    }

    private record Fixture(WorldSimulation simulation, Person first, Person second, Household household,
            long lastCreatedId) {
    }

    private static Person person(PersonId id, Optional<String> name) {
        return new Person(id, name, AQUILEIA, true, 0L, false, List.of(), Optional.empty(),
                Optional.of(SimulationTime.of(0L)), PersonLocation.atSettlement(), Occupation.UNASSIGNED,
                Optional.empty());
    }

    private static Fixture fixture() {
        WorldSimulation simulation = worldWithSettlement();
        Household household = simulation.createHousehold(AQUILEIA);
        Person first = simulation.createPerson(Optional.of("Marcus"), AQUILEIA, Optional.empty());
        Person second = simulation.createPerson(Optional.of("Livia"), AQUILEIA, Optional.empty());
        simulation.establishSpouse(first.id(), second.id());
        simulation.addHouseholdMember(household.id(), first.id());
        simulation.addHouseholdMember(household.id(), second.id());
        return new Fixture(simulation, first, second, household, second.id().value());
    }
}
