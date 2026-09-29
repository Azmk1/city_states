package com.citystates.simulation.person;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
import com.citystates.simulation.history.PersonDied;
import com.citystates.simulation.history.SettlementFounded;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

/**
 * The birth transaction: one identity, a known birth time, both parents, a household membership and
 * one historical fact, committed together or not at all.
 *
 * <p>These are the rules that only the transaction can enforce, so they are tested on the
 * transaction: a birth is the one operation that writes five pieces of state and therefore the one
 * that can leave a person the model cannot describe. The world fixture cannot load a chunk and has
 * no game running, which is what makes "a settlement grows with nobody nearby" a property of these
 * tests rather than a claim.
 */
class BirthTest {

    private static final WorldView NO_WORLD = new WorldView() {
        @Override
        public long worldGameTime() {
            throw new AssertionError("a birth must not read game time");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("a birth must not inspect or load chunks");
        }
    };

    private static final SettlementId AQUILEIA = SettlementId.of(1L);
    private static final SettlementId RAVENNA = SettlementId.of(2L);

    // ------------------------------------------------------------------------------------------
    // What one birth is
    // ------------------------------------------------------------------------------------------

    /** One transaction produces one person, at the current tick, with both parents and a home. */
    @Test
    void aBirthCreatesOneIdentityWithTheCurrentTimeBothParentsAndAHousehold() {
        WorldSimulation simulation = world();
        Person lucia = simulation.createPerson("Lucia", AQUILEIA, Optional.empty());
        Person marco = simulation.createPerson("Marco", AQUILEIA, Optional.empty());
        Household household = simulation.createHousehold(AQUILEIA);
        simulation.addHouseholdMember(household.id(), lucia.id());
        simulation.restoreTick(1_234L);

        Person born = simulation.birthPerson("Giulia", Optional.empty(),  lucia.id(), marco.id(), household.id());

        assertEquals(PersonId.of(3L), born.id(), "one identity was allocated");
        assertEquals(3, simulation.persons().size(), "exactly one person was created");
        assertEquals(Optional.of("Giulia"), born.name());
        assertEquals(AQUILEIA, born.settlementId(), "the newborn belongs to the household's settlement");
        assertEquals(Optional.of(SimulationTime.of(1_234L)), born.birthAt(),
                "a birth happens at the current tick, never at a caller's choice");
        assertEquals(OptionalLong.of(0L), simulation.lifetimeAt(born.id(), SimulationTime.of(1_234L)));
        assertEquals(List.of(lucia.id(), marco.id()), simulation.parentsOf(born.id()).orElseThrow(),
                "both parents are recorded, in the order the birth named them");
        assertEquals(List.of(born.id()), simulation.childrenOf(lucia.id()).orElseThrow());
        assertEquals(List.of(born.id()), simulation.childrenOf(marco.id()).orElseThrow());
        assertEquals(Optional.of(household.id()), simulation.householdOf(born.id()).map(Household::id));
        assertTrue(simulation.households().find(household.id()).orElseThrow().isMember(born.id()));
        assertTrue(born.alive());
        assertTrue(!born.projectionActive(), "a birth creates a logical person, not an entity");
    }

    /** One birth appends exactly one fact, and the fact carries the newborn as they were born. */
    @Test
    void aBirthRecordsExactlyOnePersonBornFactCarryingTheNewbornSnapshot() {
        WorldSimulation simulation = world();
        Person lucia = simulation.createPerson("Lucia", AQUILEIA, Optional.empty());
        Person marco = simulation.createPerson("Marco", AQUILEIA, Optional.empty());
        Household household = simulation.createHousehold(AQUILEIA);
        int factsBefore = simulation.history().size();

        simulation.restoreTick(1_234L);
        Person born = simulation.birthPerson("Giulia", Optional.empty(),  lucia.id(), marco.id(), household.id());

        assertEquals(factsBefore + 1, simulation.history().size(), "one fact, not one per record written");
        PersonBorn fact = (PersonBorn) simulation.history().all().get(factsBefore);
        assertEquals(SimulationTime.of(1_234L), fact.at());
        assertEquals(born, fact.newborn(), "the fact is a snapshot of the person the birth created");
        assertEquals(List.of(lucia.id(), marco.id()), fact.newborn().parents());
        assertEquals(Optional.of(SimulationTime.of(1_234L)), simulation.history().latestAt());
        assertEquals(1, simulation.history().all().stream()
                .filter(PersonBorn.class::isInstance).count());
    }

    /**
     * The model records that two ids are the parents and nothing more.
     *
     * <p>The parents are not spouses, do not share a household with each other or with the newborn,
     * and do not even have to live in the newborn's settlement: the household chooses that. A birth
     * that quietly required a marriage or a shared home would be smuggling a family rule in.
     */
    @Test
    void parentsNeedNotBeSpousesNorShareAHouseholdOrSettlement() {
        WorldSimulation simulation = world();
        Person roman = simulation.createPerson("Roman", RAVENNA, Optional.empty());
        Person lucia = simulation.createPerson("Lucia", AQUILEIA, Optional.empty());
        Household household = simulation.createHousehold(AQUILEIA);
        simulation.restoreTick(500L);

        Person born = simulation.birthPerson("Giulia", Optional.empty(),  roman.id(), lucia.id(), household.id());

        assertEquals(AQUILEIA, born.settlementId(), "the household's settlement decides, not a parent's");
        assertEquals(List.of(roman.id(), lucia.id()), born.parents());
        assertTrue(simulation.spouseOf(roman.id()).isEmpty(), "parenthood is not marriage");
        assertTrue(simulation.householdOf(roman.id()).isEmpty(), "a parent need not live with the child");
        assertEquals(Optional.of(household.id()), simulation.householdOf(born.id()).map(Household::id));
    }

    /**
     * The developer path is deliberately different: a person with no birth time and no fact, which is
     * what keeps an abstract adult from pretending a birth happened.
     */
    @Test
    void theDeveloperPathStillCreatesAnUnknownBirthAndRecordsNothing() {
        WorldSimulation simulation = world();
        int factsBefore = simulation.history().size();

        Person marco = simulation.createPerson("Marco", AQUILEIA, Optional.empty());

        assertTrue(marco.birthAt().isEmpty());
        assertEquals(factsBefore, simulation.history().size(), "creating a person is not a birth");
        assertEquals(OptionalLong.empty(), simulation.lifetimeAt(marco.id(), SimulationTime.of(100L)));
    }

    // ------------------------------------------------------------------------------------------
    // What a birth refuses
    // ------------------------------------------------------------------------------------------

    /** A dead person cannot acquire a new relationship as a parent of somebody born later. */
    @Test
    void aDeadPersonCannotBeRecordedAsAParent() {
        WorldSimulation simulation = world();
        Person dead = simulation.createPerson("Roman", AQUILEIA, Optional.empty());
        Person lucia = simulation.createPerson("Lucia", AQUILEIA, Optional.empty());
        Household household = simulation.createHousehold(AQUILEIA);
        Person projection = simulation.materializePerson(dead.id());
        assertTrue(simulation.recordPersonDeath(dead.id(), projection.projectionEpoch()));
        simulation.restoreTick(400L);

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> simulation.birthPerson("Giulia", Optional.empty(),  dead.id(), lucia.id(), household.id()));

        assertTrue(thrown.getMessage().contains(
                "is dead and cannot be recorded as the parent of a person born later"), thrown.getMessage());
        assertEquals(2, simulation.persons().size(), "the refused birth created nobody");
        assertTrue(simulation.households().find(household.id()).orElseThrow().members().isEmpty());
        assertEquals(3, simulation.history().size(), "the refusal appended no fact");
    }

    /** Two distinct parents are required; the same id twice is not two people. */
    @Test
    void aBirthNeedsTwoDistinctParents() {
        WorldSimulation simulation = world();
        Person lucia = simulation.createPerson("Lucia", AQUILEIA, Optional.empty());
        Household household = simulation.createHousehold(AQUILEIA);
        simulation.restoreTick(100L);

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> simulation.birthPerson("Giulia", Optional.empty(),  lucia.id(), lucia.id(), household.id()));

        assertTrue(thrown.getMessage().contains("was named twice"), thrown.getMessage());
        assertEquals(1, simulation.persons().size());
    }

    /** A parent or a household the world does not have is refused, and says which one. */
    @Test
    void unknownParentsAndHouseholdsAreRefused() {
        WorldSimulation simulation = world();
        Person lucia = simulation.createPerson("Lucia", AQUILEIA, Optional.empty());
        Person marco = simulation.createPerson("Marco", AQUILEIA, Optional.empty());
        Household household = simulation.createHousehold(AQUILEIA);
        simulation.restoreTick(100L);

        IllegalArgumentException first = assertThrows(IllegalArgumentException.class,
                () -> simulation.birthPerson("Giulia", Optional.empty(),  PersonId.of(99L), marco.id(), household.id()));
        assertTrue(first.getMessage().contains("no person with id 99"), first.getMessage());

        IllegalArgumentException second = assertThrows(IllegalArgumentException.class,
                () -> simulation.birthPerson("Giulia", Optional.empty(),  lucia.id(), PersonId.of(99L), household.id()));
        assertTrue(second.getMessage().contains("no person with id 99"), second.getMessage());

        IllegalArgumentException missingHousehold = assertThrows(IllegalArgumentException.class,
                () -> simulation.birthPerson("Giulia", Optional.empty(),  lucia.id(), marco.id(), HouseholdId.of(99L)));
        assertTrue(missingHousehold.getMessage().contains("no household with id 99"),
                missingHousehold.getMessage());
    }

    // ------------------------------------------------------------------------------------------
    // Atomicity
    // ------------------------------------------------------------------------------------------

    /**
     * The invariant this slice exists for: a refused birth changes nothing, and the identity it
     * would have consumed is still available to the next person.
     */
    @Test
    void aRefusedBirthChangesNothingAtAllAndConsumesNoIdentity() {
        WorldSimulation simulation = world();
        Person lucia = simulation.createPerson("Lucia", AQUILEIA, Optional.empty());
        Person marco = simulation.createPerson("Marco", AQUILEIA, Optional.empty());
        Household household = simulation.createHousehold(AQUILEIA);
        simulation.addHouseholdMember(household.id(), lucia.id());
        Person dead = simulation.createPerson("Roman", AQUILEIA, Optional.empty());
        Person projection = simulation.materializePerson(dead.id());
        simulation.recordPersonDeath(dead.id(), projection.projectionEpoch());
        simulation.restoreTick(700L);
        List<Person> peopleBefore = simulation.persons().all();
        List<Household> householdsBefore = simulation.households().all();
        List<HistoricalFact> historyBefore = simulation.history().all();

        assertThrows(IllegalArgumentException.class,
                () -> simulation.birthPerson("A", Optional.empty(),  lucia.id(), lucia.id(), household.id()));
        assertThrows(IllegalArgumentException.class,
                () -> simulation.birthPerson("B", Optional.empty(),  lucia.id(), PersonId.of(99L), household.id()));
        assertThrows(IllegalArgumentException.class,
                () -> simulation.birthPerson("C", Optional.empty(),  dead.id(), marco.id(), household.id()));

        assertEquals(peopleBefore, simulation.persons().all(),
                "no identity, no parent link and no birth time was written");
        assertEquals(householdsBefore, simulation.households().all(), "no membership was moved");
        assertEquals(historyBefore, simulation.history().all(), "no fact was appended");

        Person born = simulation.birthPerson("Giulia", Optional.empty(),  lucia.id(), marco.id(), household.id());
        assertEquals(PersonId.of(4L), born.id(), "the failed attempts consumed no ids");
        assertEquals(Optional.of(SimulationTime.of(700L)), born.birthAt());
    }

    /**
     * History is checked before anything is written, so a world whose clock is behind its newest
     * recorded fact refuses the birth without leaving a half-born person behind.
     *
     * <p>Such a world is not one the load path produces; the check is here because the transaction is
     * the only place that can look at the clock and history together, and because the alternative —
     * write the person, then let {@code WorldHistory} refuse the fact — would commit four fifths of a
     * birth.
     */
    @Test
    void aBirthAtATimeHistoryCannotAcceptIsRefusedBeforeAnythingIsWritten() {
        Settlement founded = new Settlement(AQUILEIA, "Aquileia", SimulationTime.of(5_000L),
                WorldPosition.overworld(0, 0));
        Person lucia = new Person(PersonId.of(1L), "Lucia", AQUILEIA, true, 0L, false);
        Person marco = new Person(PersonId.of(2L), "Marco", AQUILEIA, true, 0L, false);
        Household household = new Household(HouseholdId.of(1L), AQUILEIA, List.of(), Optional.empty());
        WorldSimulation simulation = new WorldSimulation(
                new SimulationContext(SimulationTime.of(1_000L), NO_WORLD,
                        Settlements.restore(List.of(founded)),
                        WorldHistory.restore(List.of(
                                new SettlementFounded(SimulationTime.of(5_000L), founded))),
                        new SimulationRandom(SimulationData.DEFAULT_SEED),
                        Persons.restore(List.of(lucia, marco)), Buildings.empty(),
                        Households.restore(List.of(household))),
                List.of());

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> simulation.birthPerson("Giulia", Optional.empty(),  lucia.id(), marco.id(), household.id()));

        assertTrue(thrown.getMessage().contains("history already holds a fact at tick 5000"),
                thrown.getMessage());
        assertEquals(List.of(lucia, marco), simulation.persons().all(),
                "the person must not exist after the transaction refused");
        assertEquals(List.of(household), simulation.households().all());
        assertEquals(1, simulation.history().size());
    }

    // ------------------------------------------------------------------------------------------
    // Equivalence with the composition the focused commit replaced
    // ------------------------------------------------------------------------------------------

    /**
     * The optimization removing intermediate states must be behaviorally invisible.
     *
     * <p>Two identical worlds: one born through {@code birthPerson}, one built by the operations the
     * transaction used before the focused commit — create, assign one parent at a time, join the
     * household, record the fact. Every canonical list, the final person and the next allocated id
     * must be equal, because the focused path is allowed to commit the same result in fewer
     * rebuilds and nothing else.
     */
    @Test
    void theBirthTransactionCommitsExactlyWhatTheComposedOperationsCommit() {
        WorldSimulation focused = world();
        WorldSimulation composed = world();
        for (WorldSimulation simulation : List.of(focused, composed)) {
            simulation.createPerson("Lucia", AQUILEIA, Optional.empty());
            simulation.createPerson("Marco", AQUILEIA, Optional.empty());
            Household household = simulation.createHousehold(AQUILEIA);
            simulation.addHouseholdMember(household.id(), PersonId.of(1L));
            simulation.restoreTick(900L);
        }

        Person born = focused.birthPerson("Giulia", Optional.empty(),  PersonId.of(1L), PersonId.of(2L), HouseholdId.of(1L));

        Person stepwise = composed.persons().create("Giulia", AQUILEIA, SimulationTime.of(900L), Optional.empty());
        composed.persons().assignParent(stepwise.id(), PersonId.of(1L));
        stepwise = composed.persons().assignParent(stepwise.id(), PersonId.of(2L));
        composed.households().addMember(HouseholdId.of(1L), stepwise.id());
        composed.history().record(new PersonBorn(SimulationTime.of(900L), stepwise));
        // The demographic half of the birth, through the same raw primitive the composition reaches
        // for everywhere else. It is not on WorldSimulation because the model exposes no way to move a
        // settlement's count without an identity moving with it — only the collection does, which is
        // exactly what a composition that bypasses the domain operation has to reach for.
        composed.settlements().applyLivingPopulationChanges(Map.of(AQUILEIA, 1L));

        assertEquals(stepwise, born, "the focused commit must produce the same final person");
        assertEquals(composed.persons().all(), focused.persons().all());
        assertEquals(composed.households().all(), focused.households().all());
        assertEquals(composed.history().all(), focused.history().all());
        assertEquals(composed.settlements().all(), focused.settlements().all());
        assertEquals(composed.persons().create("Next", AQUILEIA, Optional.empty()).id(),
                focused.persons().create("Next", AQUILEIA, Optional.empty()).id(),
                "the next allocation is the same in both worlds");
    }

    /**
     * The record is constructed and every parent checked before either the identity counter or a
     * collection snapshot moves, so a refused person-side commit consumes no identity at all.
     */
    @Test
    void aRefusedPersonSideCommitConsumesNoIdentityAndChangesNothing() {
        WorldSimulation simulation = world();
        Person lucia = simulation.createPerson("Lucia", AQUILEIA, Optional.empty());
        List<Person> before = simulation.persons().all();

        assertThrows(IllegalArgumentException.class, () -> simulation.persons().createBorn(
                Optional.of("Giulia"), AQUILEIA, SimulationTime.of(10L), List.of(lucia.id(), PersonId.of(99L)), Optional.empty()));
        assertThrows(IllegalArgumentException.class, () -> simulation.persons().createBorn(
                Optional.of("  "), AQUILEIA, SimulationTime.of(10L), List.of(lucia.id()), Optional.empty()));

        assertEquals(before, simulation.persons().all(), "a refused commit writes no person");
        assertEquals(PersonId.of(2L), simulation.createPerson("Marco", AQUILEIA, Optional.empty()).id(),
                "the refused commits consumed no identity");
    }

    /**
     * The transaction's one-commit shape, pinned by instance identity rather than by a counter.
     *
     * <p>A counter inside the production collections would answer "how many rebuilds" exactly, and
     * it is exactly what this project refuses: production code carries no test instrumentation. What
     * identity can still prove is the shape a regression would break. The transaction must return the
     * record it committed — the composed version returned the pre-assignment record and stored a
     * different one — the fact must carry that same instance, and exactly one identity, one
     * membership and one fact must have moved. A silent extra commit could hide behind an equal
     * result, but a second commit of the person, or a fact appended before a relation was written,
     * breaks one of these assertions rather than passing quietly.
     */
    @Test
    void theBirthTransactionReturnsTheOneRecordItCommitted() {
        WorldSimulation simulation = world();
        Person lucia = simulation.createPerson("Lucia", AQUILEIA, Optional.empty());
        Person marco = simulation.createPerson("Marco", AQUILEIA, Optional.empty());
        Household household = simulation.createHousehold(AQUILEIA);
        simulation.addHouseholdMember(household.id(), lucia.id());
        simulation.restoreTick(1_234L);
        int factsBefore = simulation.history().size();

        Person returned = simulation.birthPerson("Giulia", Optional.empty(),  lucia.id(), marco.id(), household.id());

        Person stored = simulation.persons().find(returned.id()).orElseThrow();
        assertSame(returned, stored,
                "the transaction must return the record it committed, not an intermediate one");
        PersonBorn fact = (PersonBorn) simulation.history().all().get(factsBefore);
        assertSame(returned, fact.newborn(), "the fact must carry the committed record itself");
        assertEquals(List.of(lucia.id(), marco.id()), stored.parents(),
                "both parent links were present before the one commit");
        assertEquals(List.of(lucia.id(), returned.id()),
                simulation.households().find(household.id()).orElseThrow().members(),
                "exactly one membership was added");
        assertEquals(factsBefore + 1, simulation.history().size(), "exactly one fact was appended");
        assertEquals(PersonId.of(4L), simulation.createPerson("Next", AQUILEIA, Optional.empty()).id(),
                "exactly one identity was allocated");
    }

    // ------------------------------------------------------------------------------------------
    // Persistence and the document's own rules
    // ------------------------------------------------------------------------------------------

    /** Everything a birth wrote comes back, and the fact still agrees with the person. */
    @Test
    void aBirthSurvivesSaveAndReload() {
        WorldSimulation simulation = world();
        Person lucia = simulation.createPerson("Lucia", AQUILEIA, Optional.empty());
        Person marco = simulation.createPerson("Marco", AQUILEIA, Optional.empty());
        Household household = simulation.createHousehold(AQUILEIA);
        simulation.addHouseholdMember(household.id(), lucia.id());
        simulation.restoreTick(900L);
        Person born = simulation.birthPerson("Giulia", Optional.empty(),  lucia.id(), marco.id(), household.id());

        WorldSimulation reloaded = reload(simulation);

        assertEquals(simulation.persons().all(), reloaded.persons().all());
        assertEquals(simulation.households().all(), reloaded.households().all());
        assertEquals(simulation.history().all(), reloaded.history().all(),
                "the birth fact must survive exactly, snapshots included");
        Person restored = reloaded.persons().find(born.id()).orElseThrow();
        assertEquals(Optional.of(SimulationTime.of(900L)), restored.birthAt());
        assertEquals(List.of(lucia.id(), marco.id()), restored.parents());
        assertEquals(Optional.of(household.id()), reloaded.householdOf(born.id()).map(Household::id));
        PersonBorn fact = (PersonBorn) reloaded.history().all().get(reloaded.history().size() - 1);
        assertEquals(restored, fact.newborn());
    }

    /** The fact's own record rejects a person who is not what the fact claims. */
    @Test
    void aBirthFactMustDescribeALivingPersonBornAtItsOwnTime() {
        Person born = person(1L, Optional.of(SimulationTime.of(400L)), true);
        SimulationTime at = SimulationTime.of(400L);

        assertEquals(born, new PersonBorn(at, born).newborn());

        IllegalArgumentException wrongTime = assertThrows(IllegalArgumentException.class,
                () -> new PersonBorn(SimulationTime.of(401L), born));
        assertTrue(wrongTime.getMessage().contains("must carry a person born then"), wrongTime.getMessage());

        IllegalArgumentException dead = assertThrows(IllegalArgumentException.class,
                () -> new PersonBorn(at, person(1L, Optional.of(SimulationTime.of(400L)), false)));
        assertTrue(dead.getMessage().contains("must carry a living person"), dead.getMessage());

        IllegalArgumentException unknown = assertThrows(IllegalArgumentException.class,
                () -> new PersonBorn(at, person(1L, Optional.empty(), true)));
        assertTrue(unknown.getMessage().contains("unknown"), unknown.getMessage());
    }

    /** A document whose history cannot describe its people is unreadable, not repairable. */
    @Test
    void persistedDataRefusesHistoryThatCannotDescribeTheWorld() {
        List<Settlement> settlements = List.of(settlement());
        Person lucia = person(1L, Optional.of(SimulationTime.of(400L)), true);
        Person marco = person(2L, Optional.empty(), true);
        Person anonymous = person(3L, Optional.of(SimulationTime.of(400L)), true);

        // A birth fact for somebody the document does not hold.
        IllegalArgumentException missing = assertThrows(IllegalArgumentException.class,
                () -> data(settlements, List.of(lucia, marco),
                        List.of(new PersonBorn(SimulationTime.of(400L), anonymous))));
        assertTrue(missing.getMessage().contains("history records a birth for missing person 3"),
                missing.getMessage());

        // A birth fact whose time disagrees with the person's stored birth time. The fact itself is
        // internally consistent — its own snapshot is born at its own time — and the document's live
        // person is the one that says otherwise.
        Person carla = person(3L, Optional.of(SimulationTime.of(500L)), true);
        Person carlaSnapshot = person(3L, Optional.of(SimulationTime.of(400L)), true);
        IllegalArgumentException disagree = assertThrows(IllegalArgumentException.class,
                () -> data(settlements, List.of(lucia, marco, carla),
                        List.of(new PersonBorn(SimulationTime.of(400L), carlaSnapshot))));
        assertTrue(disagree.getMessage().contains("was born at tick 500"), disagree.getMessage());

        SimulationData consistent = data(settlements, List.of(lucia, marco),
                List.of(new PersonBorn(SimulationTime.of(400L), lucia)));
        assertEquals(1, consistent.history().size(), "one person, one birth fact is a readable document");

        // A person is born once: two birth facts for one identity cannot be produced by the model.
        PersonBorn first = new PersonBorn(SimulationTime.of(400L), lucia);
        PersonBorn second = new PersonBorn(SimulationTime.of(400L), lucia);
        IllegalArgumentException twice = assertThrows(IllegalArgumentException.class,
                () -> data(settlements, List.of(lucia, marco), List.of(first, second)));
        assertTrue(twice.getMessage().contains("has more than one birth fact"), twice.getMessage());

        // The same rule that keeps history pointing at somebody: a death fact's person must exist.
        IllegalArgumentException deathMissing = assertThrows(IllegalArgumentException.class,
                () -> data(settlements, List.of(lucia, marco),
                        List.of(new PersonDied(SimulationTime.of(500L), deadAnonymous()))));
        assertTrue(deathMissing.getMessage().contains("history records a death for missing person 3"),
                deathMissing.getMessage());
    }

    /** A schema 13 world gains no birth facts: a known timestamp is not a recorded birth. */
    @Test
    void migratingFromSchemaThirteenInventsNoBirthFacts() {
        List<Settlement> settlements = List.of(settlement());
        Person lucia = person(1L, Optional.of(SimulationTime.of(400L)), true);
        SimulationData versionThirteen = new SimulationData(13, 800L, SimulationData.DEFAULT_SEED,
                settlements, List.of(lucia), List.of(), List.of(), List.of());

        SimulationData migrated = SimulationDataMigrations.migrate(versionThirteen);

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertEquals(List.of(lucia), migrated.people(), "the known birth time is carried, not re-recorded");
        assertTrue(migrated.history().isEmpty(),
                "a birth time that predates the fact type is a timestamp, not a recorded birth");
    }

    // ------------------------------------------------------------------------------------------
    // Neighbours are untouched
    // ------------------------------------------------------------------------------------------

    /**
     * A birth writes five things and changes nothing else in the world.
     *
     * <p>The fifth is the settlement's population count, which is a projection of the living
     * identities that belong to it: one more living person exists, so the count says one more and
     * nothing else about the settlement moves. Everything else — capacity, ledger, name, location —
     * is the same value it was, and no parent's record is rewritten. See
     * {@code docs/adr/0035-demographic-authority.md}.
     */
    @Test
    void aBirthRaisesTheSettlementsCountByOneAndLeavesEverythingElseAlone() {
        WorldSimulation simulation = world();
        Person lucia = simulation.createPerson("Lucia", AQUILEIA, Optional.empty());
        Person marco = simulation.createPerson("Marco", AQUILEIA, Optional.empty());
        Household household = simulation.createHousehold(AQUILEIA);
        Settlement before = simulation.settlements().find(AQUILEIA).orElseThrow();
        Person luciaBefore = simulation.persons().find(lucia.id()).orElseThrow();
        Person marcoBefore = simulation.persons().find(marco.id()).orElseThrow();
        simulation.restoreTick(300L);

        simulation.birthPerson("Giulia", Optional.empty(),  lucia.id(), marco.id(), household.id());

        Settlement after = simulation.settlements().find(AQUILEIA).orElseThrow();
        assertEquals(before.population() + 1L, after.population(),
                "the newborn is a living identity, so the projection of living identities rose by one");
        assertEquals(3L, after.population(), "two created identities and the born one");
        assertEquals(3L, simulation.livingPopulationOf(AQUILEIA),
                "and the identities themselves say the same number");
        assertEquals(before.subsistenceCapacity(), after.subsistenceCapacity());
        assertEquals(before.resources(), after.resources());
        assertEquals(before.name(), after.name());
        assertEquals(before.location(), after.location());
        assertEquals(luciaBefore, simulation.persons().find(lucia.id()).orElseThrow(),
                "a parent's record is not rewritten by their child's birth");
        assertEquals(marcoBefore, simulation.persons().find(marco.id()).orElseThrow());
        assertTrue(simulation.buildings().all().isEmpty());
    }

    // ------------------------------------------------------------------------------------------
    // Harness
    // ------------------------------------------------------------------------------------------

    /** A world with two settlements, no people, no buildings and no households. */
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

    private static SimulationData data(List<Settlement> settlements, List<Person> people,
            List<HistoricalFact> history) {
        return new SimulationData(SimulationData.CURRENT_VERSION, 800L, SimulationData.DEFAULT_SEED,
                settlements, people, List.of(), List.of(), history);
    }

    /** The save/load round trip, through the persisted shape and the real migration chain. */
    private static WorldSimulation reload(WorldSimulation simulation) {
        // The production source of a document rather than a hand-built one, so a collection added to
        // the model reaches this mirror without an argument being remembered here.
        SimulationData saved = simulation.captureSnapshot().document();
        SimulationData migrated = SimulationDataMigrations.migrate(saved);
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

    private static Person person(long id, Optional<SimulationTime> birthAt, boolean alive) {
        return new Person(PersonId.of(id), "Person " + id, AQUILEIA, alive, 0L, false, List.of(),
                Optional.empty(), birthAt);
    }

    private static Person deadAnonymous() {
        return person(3L, Optional.of(SimulationTime.of(400L)), false);
    }

    private static Settlement settlement() {
        return new Settlement(AQUILEIA, "Aquileia", SimulationTime.ZERO, WorldPosition.overworld(0, 0));
    }
}
