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
import com.citystates.simulation.data.SimulationDataMigrations;
import com.citystates.simulation.history.HistoricalFact;
import com.citystates.simulation.history.PersonBorn;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.settlement.DemographicCoverage;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Cohort identity creation: many persistent people in one bounded domain operation, committed all
 * or none.
 *
 * <p>What these tests are guarding is a separation rather than a speed-up. Creating people is
 * quadratic through the single-record path, so a batch is needed; but a batch that filled in a
 * plausible birth, household or occupation would be fabricating history, and the entire later
 * reconciliation of {@code Settlement.population} with persistent identities depends on that not
 * having happened. So the tests below assert the batch's identity semantics <i>and</i> the things it
 * refuses to do, including the explicit non-reconciliation case where a cohort widens the
 * representation gap instead of closing it.
 *
 * <p>There is no game here: the fixture cannot read a clock or a chunk, so a cohort that needed a
 * running world would fail rather than pass.
 */
class PersonCohortTest {

    private static final WorldView NO_WORLD = new WorldView() {
        @Override
        public long worldGameTime() {
            throw new AssertionError("a cohort must not read game time");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("a cohort must not inspect or load chunks");
        }
    };

    private static final SettlementId AQUILEIA = SettlementId.of(1L);
    private static final SettlementId RAVENNA = SettlementId.of(2L);

    // ------------------------------------------------------------------------------------------
    // The batch is an identity allocation, and only that
    // ------------------------------------------------------------------------------------------

    /** An empty request touches nothing, including the identity counter. */
    @Test
    void anEmptyCohortCreatesNothingAndConsumesNoIdentity() {
        WorldSimulation simulation = world();

        List<Person> created = simulation.createPeople(List.of());

        assertTrue(created.isEmpty());
        assertEquals(0, simulation.persons().size());
        assertEquals(PersonId.of(1L), simulation.createPerson("First", AQUILEIA, Optional.empty()).id(),
                "an empty cohort must not have moved the identity counter");
    }

    /**
     * A one-person cohort produces exactly the record the single-creation path produces.
     *
     * <p>The two worlds are separate instances, so the comparison is field by field: a cohort that
     * differed from {@code createPerson} in any stored field would be a second kind of person, which
     * is the one thing this operation must not introduce.
     */
    @Test
    void aOnePersonCohortIsExactlyWhatTheSingleCreationPathProduces() {
        Person single = world().createPerson("Aulus", AQUILEIA, Optional.empty());
        Person batched = world()
                .createPeople(List.of(new PersonDraft(Optional.of("Aulus"), AQUILEIA, Optional.empty())))
                .get(0);

        assertEquals(single, batched, "a cohort of one must produce an identical record");
        assertEquals(PersonId.of(1L), batched.id(), "and the same first identity");
    }

    /** Identities are allocated in request order, contiguously, and enumeration follows that order. */
    @Test
    void manyIdentitiesAreAllocatedInRequestOrder() {
        WorldSimulation simulation = world();
        List<PersonDraft> drafts = drafts("Citizen", AQUILEIA, 250);

        List<Person> created = simulation.createPeople(drafts);

        assertEquals(250, created.size());
        for (int index = 0; index < created.size(); index++) {
            assertEquals(PersonId.of(index + 1L), created.get(index).id(),
                    "the " + index + "th identity must be the " + (index + 1L) + "th allocated");
            assertEquals(Optional.of("Citizen " + (index + 1)), created.get(index).name(),
                    "request order is the order the drafts were given in");
        }
        assertEquals(created, simulation.persons().all(),
                "creation order is the order the cohort holds them in");
        assertEquals(250, simulation.persons().size());
    }

    /** One cohort may name more than one settlement, and each person keeps the one it was given. */
    @Test
    void aCohortMaySpanSeveralSettlements() {
        WorldSimulation simulation = world();
        List<PersonDraft> drafts = new ArrayList<>();
        for (int index = 0; index < 10; index++) {
            drafts.add(new PersonDraft(Optional.of("Aquileian " + index), AQUILEIA, Optional.empty()));
            drafts.add(new PersonDraft(Optional.of("Ravennan " + index), RAVENNA, Optional.empty()));
        }

        List<Person> created = simulation.createPeople(drafts);

        for (int index = 0; index < created.size(); index++) {
            assertEquals(index % 2 == 0 ? AQUILEIA : RAVENNA, created.get(index).settlementId());
        }
        assertEquals(10, simulation.demographicCoverageOf(AQUILEIA).orElseThrow().livingPersonRecords(),
                "each settlement sees its own ten identities and none of the other's");
        assertEquals(10, simulation.demographicCoverageOf(RAVENNA).orElseThrow().livingPersonRecords());
    }

    /**
     * One unknown settlement refuses the whole request, including the members that were valid.
     *
     * <p>The refusal is checked before any identity is allocated, which is asserted the only way it
     * can be: the next person created after the failure still gets the id the cohort would have
     * started at, so the failed batch left no gap and consumed nothing.
     */
    @Test
    void aRefusedCohortCreatesNothingAtAll() {
        WorldSimulation simulation = world();
        simulation.createPerson("Existing", AQUILEIA, Optional.empty());
        List<Person> before = simulation.persons().all();
        List<HistoricalFact> historyBefore = simulation.history().all();

        List<PersonDraft> drafts = List.of(
                new PersonDraft(Optional.of("Valid First"), AQUILEIA, Optional.empty()),
                new PersonDraft(Optional.of("Nowhere"), SettlementId.of(99L), Optional.empty()),
                new PersonDraft(Optional.of("Valid Last"), RAVENNA, Optional.empty()));

        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> simulation.createPeople(drafts));
        assertTrue(refused.getMessage().contains("99"), "the refusal names the missing settlement");

        assertEquals(before, simulation.persons().all(), "no member of the cohort was created");
        assertEquals(historyBefore, simulation.history().all(), "and no fact was recorded");
        assertEquals(PersonId.of(2L), simulation.createPerson("After", AQUILEIA, Optional.empty()).id(),
                "a refused cohort consumes no identity, so nothing is reused and no id is skipped");
    }

    /** A name the model refuses refuses the whole request, even when every other member is valid. */
    @Test
    void anInvalidNameRefusesTheWholeCohort() {
        WorldSimulation simulation = world();
        List<HistoricalFact> historyBefore = simulation.history().all();

        assertThrows(IllegalArgumentException.class, () -> simulation.createPeople(List.of(
                new PersonDraft(Optional.of("Valid First"), AQUILEIA, Optional.empty()),
                new PersonDraft(Optional.of("   "), AQUILEIA, Optional.empty()),
                new PersonDraft(Optional.of("Valid Last"), AQUILEIA, Optional.empty()))));

        assertEquals(0, simulation.persons().size(), "not even the drafts before the invalid one");
        assertEquals(historyBefore, simulation.history().all());
        assertEquals(1, simulation.createPeople(List.of(new PersonDraft(Optional.of("After"), AQUILEIA, Optional.empty()))).get(0)
                .id().value(), "and the identity counter is where it was");
    }

    /** A null member is a programming error and refuses the batch like any other invalid member. */
    @Test
    void aNullDraftRefusesTheWholeCohort() {
        WorldSimulation simulation = world();
        List<PersonDraft> drafts = new ArrayList<>();
        drafts.add(new PersonDraft(Optional.of("Valid"), AQUILEIA, Optional.empty()));
        drafts.add(null);

        assertThrows(NullPointerException.class, () -> simulation.createPeople(drafts));

        assertEquals(0, simulation.persons().size());
    }

    /** The people who already existed are the same records in the same order afterwards. */
    @Test
    void anExistingPopulationIsUnchangedByACohort() {
        WorldSimulation simulation = world();
        simulation.createPerson("First", AQUILEIA, Optional.empty());
        simulation.createPerson("Second", RAVENNA, Optional.empty());
        List<Person> before = simulation.persons().all();

        simulation.createPeople(drafts("Newcomer", AQUILEIA, 5));

        List<Person> after = simulation.persons().all();
        assertEquals(7, after.size());
        assertEquals(before, after.subList(0, before.size()), "the existing people keep their order");
        for (int index = 0; index < before.size(); index++) {
            assertSame(before.get(index), after.get(index),
                    "and they are the same records, not rebuilt copies of themselves");
        }
    }

    /** Ids stay unique and monotonic across any mixture of cohorts and single creations. */
    @Test
    void idsStayUniqueAcrossCohortsAndSingleCreations() {
        WorldSimulation simulation = world();
        simulation.createPeople(drafts("Early", AQUILEIA, 5));
        simulation.createPerson("Single", RAVENNA, Optional.empty());
        simulation.createPeople(drafts("Late", AQUILEIA, 10));

        List<Person> people = simulation.persons().all();
        assertEquals(16, people.size());
        Set<PersonId> ids = new HashSet<>();
        for (Person person : people) {
            assertTrue(ids.add(person.id()), "duplicate id " + person.id().value());
        }
        assertEquals(PersonId.of(17L), simulation.createPerson("Next", AQUILEIA, Optional.empty()).id(),
                "the counter continues from the highest cohort id");
    }

    // ------------------------------------------------------------------------------------------
    // What a cohort deliberately does not do
    // ------------------------------------------------------------------------------------------

    /** No cohort is a birth: no fact is recorded for any identity it creates. */
    @Test
    void aCohortRecordsNoBirthFactForTheIdentitiesItCreated() {
        WorldSimulation simulation = world();
        List<HistoricalFact> historyBefore = simulation.history().all();

        List<Person> created = simulation.createPeople(drafts("Citizen", AQUILEIA, 40));

        List<HistoricalFact> historyAfter = simulation.history().all();
        assertEquals(historyBefore, historyAfter,
                "the only facts a world with two foundings holds are the two foundings");
        Set<PersonId> newcomerIds = new HashSet<>();
        created.forEach(person -> newcomerIds.add(person.id()));
        for (HistoricalFact fact : historyAfter) {
            assertFalse(fact instanceof PersonBorn born && newcomerIds.contains(born.newborn().id()),
                    "no created identity may be the subject of a birth fact it did not earn");
        }
    }

    /**
     * A created person carries no invented detail: unknown birth time, no kinship, no household, no
     * home, no workplace, no occupation.
     *
     * <p>Every one of these is a value the batch could have guessed and did not. An unknown birth
     * time in particular is a legitimate state of this model rather than a hole: it is what
     * {@code createPerson} produces, and it is the honest record of an identity whose history nobody
     * wrote down.
     */
    @Test
    void aCohortFabricatesNoHouseholdOccupationLocationOrKinship() {
        WorldSimulation simulation = world();

        List<Person> created = simulation.createPeople(drafts("Citizen", AQUILEIA, 12));

        for (Person person : created) {
            assertTrue(person.alive(), "a newly created identity is living");
            assertTrue(person.birthAt().isEmpty(), "no birth time is invented");
            assertTrue(person.parents().isEmpty(), "no parent is invented");
            assertTrue(person.canonicalSpouse().isEmpty(), "no spouse is invented");
            assertEquals(Occupation.UNASSIGNED, person.occupation(), "no occupation is invented");
            assertEquals(PersonLocation.atSettlement(), person.location(),
                    "the semantic location is the settlement association, not a home or workplace");
            assertEquals(0L, person.projectionEpoch(), "and no physical projection was opened");
            assertFalse(person.projectionActive());
        }
        assertTrue(simulation.households().all().isEmpty(), "no household was formed");
        assertTrue(simulation.buildings().all().isEmpty(), "no building was created");
    }

    /**
     * A cohort raises the settlement's population count by exactly its own size, and that is the
     * whole of its demographic effect.
     *
     * <p>This is the assertion the authority transition turns on, and it is the deliberate reversal
     * of what this file asserted one slice earlier: the identities <i>are</i> the settlement's
     * population ({@code docs/adr/0035-demographic-authority.md}), so creating twenty living
     * identities creates twenty people, and a count that did not move would be a count that was
     * lying about records sitting beside it. What has not changed is everything else: the settlement's
     * name, capacity and ledger are the same values, no household or home is invented to hold the
     * newcomers, and no history fact is recorded — a cohort is not a birth.
     */
    @Test
    void aCohortRaisesThePopulationCountByExactlyItsSize() {
        WorldSimulation simulation = world();
        for (int index = 0; index < 7; index++) {
            simulation.createPerson("Represented " + index, AQUILEIA, Optional.empty());
        }
        Settlement before = simulation.settlements().find(AQUILEIA).orElseThrow();
        assertEquals(7L, before.population(), "seven identities are seven people");

        simulation.createPeople(drafts("Newcomer", AQUILEIA, 20));

        Settlement after = simulation.settlements().find(AQUILEIA).orElseThrow();
        assertEquals(27L, after.population(), "the cohort is a living identity count, and it moved");
        assertEquals(27L, simulation.livingPopulationOf(AQUILEIA),
                "to exactly what the identities themselves say");
        assertEquals(before.subsistenceCapacity(), after.subsistenceCapacity());
        assertEquals(before.resources(), after.resources());
        assertEquals(before.name(), after.name());
        assertEquals(before.location(), after.location());

        DemographicCoverage coverage = simulation.demographicCoverageOf(AQUILEIA).orElseThrow();
        assertEquals(27L, coverage.aggregatePopulation());
        assertEquals(27L, coverage.livingPersonRecords());
        assertEquals(0L, coverage.representationGap(), "the two statements about who is here agree");
        assertEquals(0L, coverage.householdedLiving(), "and nobody was quietly householded");
        assertEquals(27L, coverage.unhouseholdedLiving());
    }

    // ------------------------------------------------------------------------------------------
    // The cohort survives a save and a load
    // ------------------------------------------------------------------------------------------

    /** Save and reload preserves every created identity, its settlement and the next free id. */
    @Test
    void saveAndReloadPreservesEveryCreatedIdentity() {
        WorldSimulation simulation = world();
        List<Person> created = new ArrayList<>();
        created.addAll(simulation.createPeople(drafts("Aquileian", AQUILEIA, 30)));
        created.addAll(simulation.createPeople(drafts("Ravennan", RAVENNA, 10)));

        WorldSimulation reloaded = reload(simulation);

        assertEquals(created, reloaded.persons().all(), "every identity came back, as it was stored");
        for (Person person : created) {
            assertEquals(Optional.of(person), reloaded.persons().find(person.id()));
        }
        assertEquals(PersonId.of(41L), reloaded.createPerson("After Reload", AQUILEIA, Optional.empty()).id(),
                "the identity counter survives the round trip too");
    }

    /**
     * The persisted order is a storage detail for people, not a semantic one: restoring the same
     * records shuffled gives the same world.
     *
     * <p>Enumeration order is still what the process holds, so it is affected by construction — that
     * is why the shuffled list is only compared as a set. What must not move is anything derived:
     * every id resolves to the same person, and the next identity allocated is the same one.
     */
    @Test
    void shuffledRestoreOrderDoesNotChangeTheSemanticResult() {
        WorldSimulation simulation = world();
        simulation.createPeople(drafts("Citizen", AQUILEIA, 25));
        List<Person> stored = simulation.persons().all();

        List<Person> shuffled = new ArrayList<>(stored);
        Collections.reverse(shuffled);
        shuffled.add(shuffled.remove(0));
        Persons restored = Persons.restore(shuffled);

        assertEquals(stored.size(), restored.size());
        assertEquals(new HashSet<>(stored), new HashSet<>(restored.all()),
                "the same records are held");
        assertEquals(shuffled, restored.all(),
                "restore carries the stored order, which is why only derived state is compared here");
        for (Person person : stored) {
            assertEquals(Optional.of(person), restored.find(person.id()),
                    "identity lookup does not depend on the stored order");
        }

        WorldSimulation reloaded = load(document(simulation, shuffled));
        assertEquals(PersonId.of(26L), reloaded.createPerson("Next", AQUILEIA, Optional.empty()).id(),
                "the next identity is the same one whatever order the records arrived in");
    }

    // ------------------------------------------------------------------------------------------
    // Birth is untouched
    // ------------------------------------------------------------------------------------------

    /**
     * A real birth still records its real time, both real parents, the household membership and the
     * fact, and it can name cohort-created people as its parents.
     *
     * <p>Cohort creation is only safe for future reconciliation if it cannot be mistaken for a
     * birth, and the mirror of that is that birth keeps every one of its own semantics when a cohort
     * is standing beside it.
     */
    @Test
    void aBirthStillRecordsItsRealTimeParentsHouseholdAndFact() {
        WorldSimulation simulation = world();
        List<Person> parents = simulation.createPeople(
                List.of(new PersonDraft(Optional.of("Lucia"), AQUILEIA, Optional.empty()), new PersonDraft(Optional.of("Marco"), AQUILEIA, Optional.empty())));
        Household household = simulation.createHousehold(AQUILEIA);
        simulation.addHouseholdMember(household.id(), parents.get(0).id());
        simulation.restoreTick(1_234L);
        int factsBefore = simulation.history().all().size();

        Person born = simulation.birthPerson("Giulia", Optional.empty(),  parents.get(0).id(), parents.get(1).id(),
                household.id());

        assertEquals(PersonId.of(3L), born.id(), "the birth took the next identity after the cohort");
        assertEquals(Optional.of(SimulationTime.of(1_234L)), born.birthAt(),
                "a birth is recorded at the clock, not at an invented time");
        assertEquals(List.of(parents.get(0).id(), parents.get(1).id()), born.parents(),
                "and it keeps both parents in the order given");
        Household afterBirth = simulation.households().find(household.id()).orElseThrow();
        assertEquals(2, afterBirth.members().size(), "the newborn joined the household");
        assertTrue(afterBirth.members().contains(born.id()));
        assertEquals(factsBefore + 1, simulation.history().all().size(),
                "exactly one fact was recorded");
        HistoricalFact last = simulation.history().all().get(factsBefore);
        assertEquals(new PersonBorn(SimulationTime.of(1_234L), born), last,
                "and it is this birth, at this time, with this newborn");
    }

    /**
     * An identity a cohort created cannot satisfy a birth fact, which is what makes the two paths
     * distinguishable in history.
     *
     * <p>{@code PersonBorn} requires the fact's time to be the newborn's own birth time, so a person
     * with no birth time can never be the subject of one. The assertion here is that the batch left
     * them exactly in that state, which is why no history can be invented for them later either
     * without a real birth transaction.
     */
    @Test
    void aCohortCreatedIdentityCannotCarryABirthFact() {
        WorldSimulation simulation = world();

        List<Person> created = simulation.createPeople(drafts("Citizen", AQUILEIA, 3));

        for (Person person : created) {
            assertThrows(IllegalArgumentException.class,
                    () -> new PersonBorn(SimulationTime.of(0L), person),
                    "an unknown birth time is not a birth fact waiting to be written");
        }
    }

    // ------------------------------------------------------------------------------------------
    // Fixture
    // ------------------------------------------------------------------------------------------

    private static List<PersonDraft> drafts(String prefix, SettlementId settlement, int count) {
        List<PersonDraft> drafts = new ArrayList<>(count);
        for (int index = 1; index <= count; index++) {
            drafts.add(new PersonDraft(Optional.of(prefix + " " + index), settlement, Optional.empty()));
        }
        return drafts;
    }

    private static WorldSimulation world() {
        WorldSimulation simulation = new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, NO_WORLD, Settlements.empty(),
                        WorldHistory.empty(), new SimulationRandom(SimulationData.DEFAULT_SEED),
                        Persons.empty(), Buildings.empty(), Households.empty()),
                List.of());
        simulation.foundSettlement("Aquileia", WorldPosition.overworld(0, 0));
        simulation.foundSettlement("Ravenna", WorldPosition.overworld(200, 200));
        return simulation;
    }

    /** The save/load round trip, through the persisted shape and the real migration chain. */
    private static WorldSimulation reload(WorldSimulation simulation) {
        return load(document(simulation, simulation.persons().all()));
    }

    /** The document a save would hold, with the people list given explicitly. */
    private static SimulationData document(WorldSimulation simulation, List<Person> people) {
        return new SimulationData(SimulationData.CURRENT_VERSION, simulation.tickCount(),
                simulation.randomSeed(), simulation.settlements().all(), people,
                simulation.buildings().all(), simulation.households().all(), simulation.history().all(),
                simulation.endedPairs());
    }

    /** A world rebuilt from a stored document, which is the load path itself. */
    private static WorldSimulation load(SimulationData stored) {
        return restore(SimulationDataMigrations.migrate(stored));
    }

    /** A world rebuilt from a migrated document. */
    private static WorldSimulation restore(SimulationData migrated) {
        return new WorldSimulation(
                new SimulationContext(SimulationTime.of(migrated.tick()), NO_WORLD,
                        Settlements.restore(migrated.settlements()),
                        WorldHistory.restore(migrated.history()),
                        new SimulationRandom(migrated.seed()),
                        Persons.restore(migrated.people()),
                        Buildings.restore(migrated.buildings()),
                        Households.restore(migrated.households()),
                        EndedPairs.restore(migrated.endedPairs())),
                List.of());
    }
}
