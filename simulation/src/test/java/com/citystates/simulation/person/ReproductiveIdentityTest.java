package com.citystates.simulation.person;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
import com.citystates.simulation.history.PersonBorn;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.person.Persons;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * The coarse biological classification a person carries, and the rules about when it is known.
 *
 * <p>The decision under test is {@code docs/adr/0040-reproductive-identity.md}. This class is
 * deliberately written as a list of <i>refusals</i> — of inference, of defaulting, of a capability
 * reading and of a fertility rule leaking into the birth transaction — because every one of those
 * is a way this fact could quietly become something the model has not decided.
 */
class ReproductiveIdentityTest {

    private static final SettlementId AQUILEIA = SettlementId.of(1L);

    // --- creation: every recorded value, and the honest unknown -------------------------------

    @Test
    void aCreatedPersonCarriesExactlyTheClassificationTheyWereCreatedWith() {
        for (BiologicalSex sex : BiologicalSex.values()) {
            WorldSimulation simulation = worldWithSettlement();
            Person person = simulation.createPerson("Aulus", AQUILEIA, Optional.of(sex));
            assertEquals(Optional.of(sex), person.biologicalSex());
        }
    }

    @Test
    void aDeliberateUnknownIsAnAbsentValueAndNotAValue() {
        WorldSimulation simulation = worldWithSettlement();

        Person person = simulation.createPerson("Aulus", AQUILEIA, Optional.empty());

        assertTrue(person.biologicalSex().isEmpty(),
                "a caller who does not know produces an absent value, never a default class");
        for (BiologicalSex sex : BiologicalSex.values()) {
            assertFalse(person.biologicalSex().orElse(null) == sex);
        }
        assertEquals(BiologicalSex.values().length, 3,
                "the vocabulary is the three coarse developmental classes and nothing else: no"
                        + " UNKNOWN constant, because unknown is the absence of the value");
    }

    @Test
    void aCohortCarriesKnownAndUnknownValuesWithoutInventingADistribution() {
        WorldSimulation simulation = worldWithSettlement();
        List<PersonDraft> drafts = List.of(
                new PersonDraft(Optional.of("Aulus"), AQUILEIA, Optional.of(BiologicalSex.MALE)),
                new PersonDraft(Optional.of("Lucia"), AQUILEIA, Optional.empty()),
                new PersonDraft(Optional.of("Mira"), AQUILEIA, Optional.of(BiologicalSex.INTERSEX)),
                new PersonDraft(Optional.of("Rhea"), AQUILEIA, Optional.empty()));

        List<Person> created = simulation.createPeople(drafts);

        assertEquals(4, created.size());
        assertEquals(Optional.of(BiologicalSex.MALE), created.get(0).biologicalSex());
        assertTrue(created.get(1).biologicalSex().isEmpty());
        assertEquals(Optional.of(BiologicalSex.INTERSEX), created.get(2).biologicalSex());
        assertTrue(created.get(3).biologicalSex().isEmpty(),
                "the cohort does not fill an absent value from its neighbours: two unknowns in one"
                        + " batch stay two unknowns");
    }

    // --- nothing may be inferred --------------------------------------------------------------

    @Test
    void noCreationPathInfersAClassificationFromANameOrARelationship() {
        WorldSimulation simulation = worldWithSettlement();
        Household household = simulation.createHousehold(AQUILEIA);
        Person father = simulation.createPerson("Marcus", AQUILEIA, Optional.empty());
        Person mother = simulation.createPerson("Livia", AQUILEIA, Optional.empty());
        simulation.establishSpouse(father.id(), mother.id());
        simulation.addHouseholdMember(household.id(), father.id());
        simulation.addHouseholdMember(household.id(), mother.id());
        simulation.assignOccupation(father.id(), Occupation.laborer());

        Person child = simulation.birthPerson("Romulus", Optional.empty(), father.id(), mother.id(),
                household.id());

        // A spouse, a parent slot, a household role, an occupation, a name and a settlement are all
        // evidence of who somebody is and of nothing about their body.
        assertTrue(child.biologicalSex().isEmpty(),
                "the newborn's classification was invented from a name, two parents and a household");
        assertTrue(father.biologicalSex().isEmpty());
        assertTrue(mother.biologicalSex().isEmpty());
    }

    // --- the birth transaction ----------------------------------------------------------------

    @Test
    void aBirthRecordsEachConcreteValueAndTheDeliberateUnknown() {
        for (Optional<BiologicalSex> stated : List.of(Optional.of(BiologicalSex.MALE),
                Optional.of(BiologicalSex.FEMALE), Optional.of(BiologicalSex.INTERSEX),
                Optional.<BiologicalSex>empty())) {
            Fixture fixture = fixture();
            Person born = fixture.simulation().birthPerson("Giulia", stated, fixture.first().id(),
                    fixture.second().id(), fixture.household().id());
            assertEquals(stated, born.biologicalSex(),
                    "a birth records exactly what the caller stated, including nothing");
            assertEquals(3, fixture.simulation().persons().all().size(),
                    "the newborn is a third identity, the two parents are the other two");
        }
    }

    @Test
    void aBirthCommitsTheNewbornWithItsParentsHouseholdCountAndFactTogether() {
        Fixture fixture = fixture();

        Person born = fixture.simulation().birthPerson("Giulia", Optional.of(BiologicalSex.FEMALE),
                fixture.first().id(), fixture.second().id(), fixture.household().id());

        assertEquals(Optional.of(BiologicalSex.FEMALE), born.biologicalSex());
        assertEquals(List.of(fixture.first().id(), fixture.second().id()),
                fixture.simulation().parentsOf(born.id()).orElseThrow());
        assertEquals(fixture.household().id(),
                fixture.simulation().householdOf(born.id()).orElseThrow().id());
        assertEquals(3L, fixture.simulation().livingPopulationOf(AQUILEIA),
                "the count is the three living identities this world holds, the two parents and the"
                        + " newborn, and it moved with the birth rather than beside it");
        assertEquals(1, birthFacts(fixture.simulation()), "one birth, one fact");
    }

    @Test
    void theBirthTransactionDoesNotDecideWhetherTheParentsCouldProduceThisChild() {
        // Both endpoints hold the same class, so any compatibility rule at all would refuse this.
        // It must be committed anyway: the transaction serves a founding population, an import and
        // operator tooling, none of which is a conception, and the predicate belongs to the
        // fertility policy that would propose such a birth.
        Fixture fixture = fixture(BiologicalSex.FEMALE, BiologicalSex.FEMALE);

        Person born = fixture.simulation().birthPerson("Giulia", Optional.of(BiologicalSex.MALE),
                fixture.first().id(), fixture.second().id(), fixture.household().id());

        assertEquals(Optional.of(BiologicalSex.MALE), born.biologicalSex());
        assertTrue(born.alive());
        assertEquals(1, birthFacts(fixture.simulation()),
                "the birth is recorded like any other, whatever the two parents' classifications");
    }

    @Test
    void aRefusedBirthConsumesNoIdentityAndNoClassificationAssignment() {
        Fixture fixture = fixture();
        long idsBefore = fixture.simulation().persons().all().size();
        long nextIdBefore = fixture.lastCreatedId() + 1L;

        assertThrows(IllegalArgumentException.class, () -> fixture.simulation().birthPerson("Nope",
                Optional.of(BiologicalSex.MALE), fixture.first().id(), fixture.first().id(),
                fixture.household().id()), "naming one parent twice is refused");
        assertThrows(IllegalArgumentException.class, () -> fixture.simulation().birthPerson("Nope",
                Optional.of(BiologicalSex.FEMALE), PersonId.of(999L), fixture.second().id(),
                fixture.household().id()), "an unknown parent is refused");
        assertThrows(IllegalArgumentException.class, () -> fixture.simulation().birthPerson("Nope",
                Optional.of(BiologicalSex.INTERSEX), fixture.first().id(), fixture.second().id(),
                HouseholdId.of(999L)), "an unknown household is refused");

        assertEquals(idsBefore, fixture.simulation().persons().all().size());
        assertEquals(nextIdBefore, fixture.nextIdentityId(),
                "a refused birth consumes no identity, so the next birth gets the id the refusals"
                        + " did not take");
        assertEquals(0, birthFacts(fixture.simulation()), "and no birth fact was appended");
        assertEquals(2L, fixture.simulation().livingPopulationOf(AQUILEIA),
                "and the settlement's count never moved off the two parents");
        assertEquals(2, fixture.simulation().persons().all().stream()
                .filter(person -> person.biologicalSex().isPresent()).count(),
                "and no classification was recorded for anybody who does not exist");
    }

    // --- immutability ---------------------------------------------------------------------------

    @Test
    void theValueSurvivesEveryOtherOperationOnAPerson() {
        Fixture fixture = fixture(BiologicalSex.INTERSEX, BiologicalSex.FEMALE);
        PersonId id = fixture.first().id();

        simulation(fixture).assignOccupation(id, Occupation.craftsman());
        simulation(fixture).placePersonAtSettlement(id);
        simulation(fixture).recordLogicalDeath(id);

        Person afterDeath = simulation(fixture).persons().find(id).orElseThrow();
        assertEquals(Optional.of(BiologicalSex.INTERSEX), afterDeath.biologicalSex(),
                "a job, a move, a return to the settlement and a death are not a revision of what"
                        + " somebody's body is, and no operation revises it");
    }

    @Test
    void thereIsNoOperationThatRevisesTheValue() {
        // Stated as a test because the absence is the decision: if a setter were ever added, this
        // fails to compile or the reflection check below trips, and the reviewer sees the reason.
        for (java.lang.reflect.Method method : Persons.class.getMethods()) {
            assertFalse(method.getName().toLowerCase(java.util.Locale.ROOT).contains("sex"),
                    "Persons must not expose a biological-classification operation: " + method.getName());
        }
    }

    // --- history ---------------------------------------------------------------------------------

    @Test
    void theBirthFactSnapshotsTheNewbornsRecordAndDuplicatesNothing() {
        Fixture fixture = fixture();

        Person born = fixture.simulation().birthPerson("Giulia", Optional.of(BiologicalSex.FEMALE),
                fixture.first().id(), fixture.second().id(), fixture.household().id());
        PersonBorn fact = fixture.simulation().history().all().stream()
                .filter(PersonBorn.class::isInstance).map(PersonBorn.class::cast).findFirst().orElseThrow();

        assertEquals(born, fact.newborn(),
                "the fact carries the newborn as the transaction left them, and that snapshot now"
                        + " includes the classification");
        assertEquals(Optional.of(BiologicalSex.FEMALE), fact.newborn().biologicalSex());
        assertEquals(2, PersonBorn.class.getRecordComponents().length,
                "the fact is its time and the person, and nothing else: the classification is not a"
                        + " second field competing to say what the snapshot already says");
    }

    // --- restore ---------------------------------------------------------------------------------

    @Test
    void aShuffledRestoreOrderChangesNobodysClassification() {
        List<Person> people = List.of(
                person(PersonId.of(1L), Optional.of(BiologicalSex.MALE)),
                person(PersonId.of(2L), Optional.empty()),
                person(PersonId.of(3L), Optional.of(BiologicalSex.INTERSEX)));
        Persons forwards = Persons.restore(people);
        List<Person> shuffled = new java.util.ArrayList<>(people);
        Collections.reverse(shuffled);
        Persons backwards = Persons.restore(shuffled);

        for (PersonId id : List.of(PersonId.of(1L), PersonId.of(2L), PersonId.of(3L))) {
            assertEquals(forwards.find(id).orElseThrow().biologicalSex(),
                    backwards.find(id).orElseThrow().biologicalSex());
        }
        assertEquals(Optional.empty(), backwards.find(PersonId.of(2L)).orElseThrow().biologicalSex());
    }

    // --- the seam a future policy proposes through -----------------------------------------------

    @Test
    void aProposedBirthCarriesTheCallersStatedValueToTheTransaction() {
        Fixture fixture = fixture();

        List<DemographicOutcome> outcomes = fixture.simulation().commitDemographicTransitions(List.of(
                new DemographicTransition.Birth(Optional.of("Giulia"), Optional.of(BiologicalSex.MALE),
                        fixture.first().id(), fixture.second().id(), fixture.household().id())));

        assertEquals(1, outcomes.size());
        assertTrue(outcomes.get(0) instanceof DemographicOutcome.Committed,
                "a valid proposal commits, and the value a rule stated is the value the canonical"
                        + " transaction records, so the seam cannot produce an unstated one");
        Person newborn = fixture.simulation().persons().all().get(2);
        assertEquals(Optional.of(BiologicalSex.MALE), newborn.biologicalSex());
    }

    @Test
    void aProposalThatStatesNothingCommitsAnUnknownNewborn() {
        Fixture fixture = fixture();

        fixture.simulation().commitDemographicTransitions(List.of(
                new DemographicTransition.Birth(Optional.of("Giulia"), Optional.empty(), fixture.first().id(),
                        fixture.second().id(), fixture.household().id())));

        assertTrue(fixture.simulation().persons().all().get(2).biologicalSex().isEmpty());
    }

    // --- the vocabulary itself ---------------------------------------------------------------------

    @Test
    void theVocabularyIsThreeNamedValuesAndNothingElse() {
        assertEquals(3, BiologicalSex.values().length);
        for (BiologicalSex sex : BiologicalSex.values()) {
            assertSame(sex, BiologicalSex.byPersistedId(sex.persistedId()),
                    "a value's persisted name round-trips to that same value");
        }
        assertThrows(IllegalArgumentException.class, () -> BiologicalSex.byPersistedId("unknown"),
                "the word that means 'not known' is not a class, and no other name is accepted"
                        + " either: a file carrying one is unreadable rather than misread");
        assertThrows(IllegalArgumentException.class, () -> BiologicalSex.byPersistedId("MALE"),
                "the persisted name is the lower-case one and the lookup does not guess");
    }

    @Test
    void theVocabularyExposesNoCapability() {
        for (java.lang.reflect.Method method : BiologicalSex.class.getMethods()) {
            String name = method.getName().toLowerCase(java.util.Locale.ROOT);
            assertFalse(name.contains("pregnan") || name.contains("fertil") || name.contains("gestat")
                            || name.contains("capable") || name.contains("capability"),
                    "a capability is derived by the rule that needs it, not stored on the value: "
                            + method.getName());
        }
    }

    // --- fixtures ---------------------------------------------------------------------------------

    /**
     * The world is never consulted by anything here, so every read of it throws rather than quietly
     * costing time — a classification is logical state and must not depend on a loaded chunk.
     */
    private static final WorldView NO_WORLD = new WorldView() {
        @Override
        public long worldGameTime() {
            throw new AssertionError("the simulation must not read the Minecraft clock");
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

    private static WorldSimulation simulation(Fixture fixture) {
        return fixture.simulation();
    }

    private static Person person(PersonId id, Optional<BiologicalSex> sex) {
        return new Person(id, Optional.of("P" + id.value()), AQUILEIA, true, 0L, false, List.of(), Optional.empty(),
                Optional.of(SimulationTime.of(0L)), PersonLocation.atSettlement(), Occupation.UNASSIGNED,
                sex);
    }

    /** A settlement, a household and two living parents, all without a recorded classification. */
    private record Fixture(WorldSimulation simulation, Person first, Person second, Household household,
            long lastCreatedId) {

        long nextIdentityId() {
            return simulation.persons().all().stream()
                    .mapToLong(person -> person.id().value()).max().orElse(0L) + 1L;
        }
    }

    private static Fixture fixture() {
        return fixture(BiologicalSex.MALE, BiologicalSex.FEMALE);
    }

    private static Fixture fixture(BiologicalSex firstSex, BiologicalSex secondSex) {
        WorldSimulation simulation = worldWithSettlement();
        Household household = simulation.createHousehold(AQUILEIA);
        Person first = simulation.createPerson("Marcus", AQUILEIA, Optional.of(firstSex));
        Person second = simulation.createPerson("Livia", AQUILEIA, Optional.of(secondSex));
        simulation.establishSpouse(first.id(), second.id());
        simulation.addHouseholdMember(household.id(), first.id());
        simulation.addHouseholdMember(household.id(), second.id());
        return new Fixture(simulation, first, second, household, second.id().value());
    }
}
