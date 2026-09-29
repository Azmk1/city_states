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
import com.citystates.simulation.building.BuildingType;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.data.SimulationDataMigrations;
import com.citystates.simulation.history.HistoricalFact;
import com.citystates.simulation.history.PersonBorn;
import com.citystates.simulation.history.PersonDied;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

/**
 * Logical death: a person can die because the simulation decided so, with no entity, chunk, player,
 * household or projection involved anywhere.
 *
 * <p>The physical death path is fenced because a notification has to prove which projection
 * generation it is about. This path has nothing to fence, and the property worth defending is that
 * it commits the *same* terminal state and the *same* fact: one meaning of death, one terminal
 * record, one {@code PersonDied}. A second death request changes nothing, a death keeps every
 * kinship and household fact the person had, a known birth time survives it, and an unknown birth is
 * not filled in because the person now has a death time. All of this runs with no game on the
 * classpath, and the world fixture throws if anything reads it — which is the argument, not a
 * convenience.
 */
class LogicalDeathTest {

    private static final WorldView NO_WORLD = new WorldView() {
        @Override
        public long worldGameTime() {
            throw new AssertionError("a logical death must not read game time");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("a logical death must not inspect or load chunks");
        }
    };

    private static final SettlementId AQUILEIA = SettlementId.of(1L);
    private static final SettlementId RAVENNA = SettlementId.of(2L);

    // ------------------------------------------------------------------------------------------
    // What one logical death is
    // ------------------------------------------------------------------------------------------

    /** The claim of the slice: an abstract person, with nothing physical anywhere, becomes dead. */
    @Test
    void anAbstractPersonDiesWithNoEntityChunkOrHousehold() {
        WorldSimulation simulation = world();
        Person lucia = simulation.createPerson("Lucia", AQUILEIA, Optional.empty());
        simulation.restoreTick(500L);
        int factsBefore = simulation.history().size();

        assertTrue(simulation.recordLogicalDeath(lucia.id()));

        Person dead = simulation.persons().find(lucia.id()).orElseThrow();
        assertEquals(lucia.id(), dead.id());
        assertEquals(Optional.of("Lucia"), dead.name());
        assertEquals(AQUILEIA, dead.settlementId());
        assertFalse(dead.alive(), "death is terminal");
        assertFalse(dead.projectionActive());
        assertEquals(0L, dead.projectionEpoch(), "no projection ever existed");
        assertEquals(1, simulation.persons().size(), "death is not deletion");
        assertTrue(simulation.householdOf(lucia.id()).isEmpty());

        assertEquals(factsBefore + 1, simulation.history().size(), "exactly one fact");
        PersonDied fact = (PersonDied) simulation.history().all().get(factsBefore);
        assertEquals(SimulationTime.of(500L), fact.at(), "the death time is the current tick");
        assertSame(dead, fact.person(), "the fact carries the committed record itself");

        assertThrows(IllegalStateException.class, () -> simulation.materializePerson(lucia.id()),
                "a dead person cannot materialize");
    }

    /** Repeating the request is refused without a second fact, and an unknown id is refused too. */
    @Test
    void repeatedLogicalDeathAppendsNoSecondFact() {
        WorldSimulation simulation = world();
        Person lucia = simulation.createPerson("Lucia", AQUILEIA, Optional.empty());
        simulation.restoreTick(700L);

        assertTrue(simulation.recordLogicalDeath(lucia.id()));
        int factsAfter = simulation.history().size();
        Person dead = simulation.persons().find(lucia.id()).orElseThrow();

        assertFalse(simulation.recordLogicalDeath(lucia.id()), "a second death is not an event");
        assertFalse(simulation.recordLogicalDeath(lucia.id()));
        assertEquals(factsAfter, simulation.history().size(), "no second fact, ever");
        assertEquals(dead, simulation.persons().find(lucia.id()).orElseThrow(),
                "the retained identity is untouched by a repeated request");

        IllegalArgumentException unknown = assertThrows(IllegalArgumentException.class,
                () -> simulation.recordLogicalDeath(PersonId.of(99L)));
        assertTrue(unknown.getMessage().contains("no person with id 99"), unknown.getMessage());
        assertEquals(factsAfter, simulation.history().size());

        // The collection-level operation has the same rule, since it owns the terminal state.
        assertTrue(simulation.persons()
                .markDead(lucia.id(), SimulationTime.of(simulation.tickCount())).isEmpty());
        assertEquals(dead, simulation.persons().find(lucia.id()).orElseThrow());
    }

    // ------------------------------------------------------------------------------------------
    // Birth and temporal interaction
    // ------------------------------------------------------------------------------------------

    /** A known birth survives death, and the lifetime at death is derivable rather than stored. */
    @Test
    void aKnownBirthSurvivesDeathAndTheLifetimeAtDeathIsDerivable() {
        WorldSimulation simulation = world();
        Person lucia = simulation.createPerson("Lucia", AQUILEIA, Optional.empty());
        Person marco = simulation.createPerson("Marco", AQUILEIA, Optional.empty());
        Household household = simulation.createHousehold(AQUILEIA);
        simulation.restoreTick(900L);
        Person giulia = simulation.birthPerson("Giulia", Optional.empty(),  lucia.id(), marco.id(), household.id());

        simulation.restoreTick(1_900L);
        assertTrue(simulation.recordLogicalDeath(giulia.id()));

        Person dead = simulation.persons().find(giulia.id()).orElseThrow();
        assertFalse(dead.alive());
        assertEquals(Optional.of(SimulationTime.of(900L)), dead.birthAt(),
                "the birth time is a point in time, not a mutable age");
        assertEquals(OptionalLong.of(1_000L), simulation.lifetimeAt(giulia.id(), SimulationTime.of(1_900L)),
                "lifetime at death is deathTime - birthTime, computed on demand");
        assertEquals(OptionalLong.of(600L), simulation.lifetimeAt(giulia.id(), SimulationTime.of(1_500L)),
                "a dead person still has an answer for a time before they died");
        assertThrows(IllegalArgumentException.class,
                () -> simulation.lifetimeAt(giulia.id(), SimulationTime.of(899L)),
                "a lifetime before birth is still not a fact about them");

        PersonDied fact = (PersonDied) simulation.history().all().get(simulation.history().size() - 1);
        assertEquals(Optional.of(SimulationTime.of(900L)), fact.person().birthAt(),
                "the death snapshot keeps the birth time it had");
    }

    /** An unknown birth stays unknown; having a death time does not manufacture a birth. */
    @Test
    void anUnknownBirthIsNotFabricatedByDeath() {
        WorldSimulation simulation = world();
        Person marco = simulation.createPerson("Marco", AQUILEIA, Optional.empty());
        simulation.restoreTick(200L);

        assertTrue(simulation.recordLogicalDeath(marco.id()));

        Person dead = simulation.persons().find(marco.id()).orElseThrow();
        assertTrue(dead.birthAt().isEmpty(), "an unknown birth is structural, and death does not fill it");
        assertEquals(OptionalLong.empty(), simulation.lifetimeAt(marco.id(), SimulationTime.of(1_000L)));
        assertEquals(0, simulation.history().all().stream()
                .filter(PersonBorn.class::isInstance).count(),
                "no birth was recorded merely because the person died");
        assertEquals(1, simulation.history().all().stream()
                .filter(PersonDied.class::isInstance).count());
    }

    // ------------------------------------------------------------------------------------------
    // Kinship and households
    // ------------------------------------------------------------------------------------------

    /**
     * Death ends the pair its subject is in and keeps everything else: the retained identity's
     * parentage, children, membership and home are exactly as they were.
     *
     * <p>The pair is the one thing a death now changes twice over — the surviving partner loses the
     * current link and the relationship becomes a record of one that has ended — and both halves are
     * asserted here together, because "unpaired" and "the pair is still to be found" are one statement
     * and a death that produced only the first would have destroyed a relationship nobody asked it to
     * destroy ({@code docs/adr/0054-relationship-lifecycle.md}).
     */
    @Test
    void deathEndsThePairAndKeepsParentsChildrenMembershipAndHome() {
        WorldSimulation simulation = world();
        Person lucia = simulation.createPerson("Lucia", AQUILEIA, Optional.empty());
        Person marco = simulation.createPerson("Marco", AQUILEIA, Optional.empty());
        Household household = simulation.createHousehold(AQUILEIA);
        simulation.addHouseholdMember(household.id(), lucia.id());
        simulation.addHouseholdMember(household.id(), marco.id());
        var home = simulation.createBuilding(BuildingType.HALL, AQUILEIA, WorldPosition.overworld(0, 0), 64);
        simulation.assignHouseholdHome(household.id(), home.id());
        simulation.establishSpouse(lucia.id(), marco.id());
        simulation.restoreTick(1_000L);
        Person giulia = simulation.birthPerson("Giulia", Optional.empty(),  lucia.id(), marco.id(), household.id());
        Household before = simulation.households().find(household.id()).orElseThrow();

        assertTrue(simulation.recordLogicalDeath(lucia.id()));

        assertEquals(Optional.empty(), simulation.spouseOf(lucia.id()),
                "a current link on a dead person is the overload schema 24 removes");
        assertEquals(Optional.empty(), simulation.spouseOf(marco.id()),
                "and the survivor is structurally unpaired, which is what lets the pairing rule see"
                        + " them again at a later boundary");
        assertEquals(List.of(new EndedPair(lucia.id(), marco.id(), Optional.of(SimulationTime.of(1_000L)))),
                simulation.endedPairs(),
                "the relationship is not deleted: it is one record, dated at the tick the death was"
                        + " witnessed at, which is the whole point of the change");
        assertFalse(simulation.persons().all().stream()
                        .anyMatch(person -> person.canonicalSpouse().isPresent()),
                "and no current link anywhere in the world points at the dead");
        assertEquals(List.of(lucia.id(), marco.id()), simulation.parentsOf(giulia.id()).orElseThrow(),
                "a dead person remains a parent");
        assertEquals(List.of(giulia.id()), simulation.childrenOf(lucia.id()).orElseThrow(),
                "a child can still reference the dead parent");
        assertEquals(Optional.of(household.id()), simulation.householdOf(lucia.id()).map(Household::id));
        Household after = simulation.households().find(household.id()).orElseThrow();
        assertEquals(before, after, "membership order and the home claim are exactly as they were");
        assertTrue(after.isMember(lucia.id()));
        assertEquals(Optional.of(home.id()), after.home());
    }

    // ------------------------------------------------------------------------------------------
    // Projection fencing
    // ------------------------------------------------------------------------------------------

    /**
     * Logical death of a materialized person invalidates the projection in the same commit, and the
     * stale notification the adapter would deliver afterwards cannot append a second fact.
     */
    @Test
    void logicalDeathInvalidatesAnActiveProjectionWithoutASecondFact() {
        WorldSimulation simulation = world();
        Person lucia = simulation.createPerson("Lucia", AQUILEIA, Optional.empty());
        Person projection = simulation.materializePerson(lucia.id());
        simulation.restoreTick(700L);
        int factsBefore = simulation.history().size();

        assertTrue(simulation.recordLogicalDeath(lucia.id()));

        Person dead = simulation.persons().find(lucia.id()).orElseThrow();
        assertFalse(dead.projectionActive(), "the active generation is invalidated by the death commit");
        assertFalse(dead.acceptsProjection(projection.projectionEpoch()),
                "the entity the adapter still holds is stale now");
        assertEquals(projection.projectionEpoch(), dead.projectionEpoch(),
                "the fencing token is retained as history, not reused");

        assertFalse(simulation.recordPersonDeath(lucia.id(), projection.projectionEpoch()),
                "the stale physical notification the adapter may still deliver must be a no-op");
        assertFalse(simulation.recordLogicalDeath(lucia.id()));
        assertEquals(factsBefore + 1, simulation.history().size(), "one death, one fact");
        assertEquals(dead, simulation.persons().find(lucia.id()).orElseThrow(),
                "no notification may rewrite the terminal record");
        assertThrows(IllegalStateException.class, () -> simulation.materializePerson(lucia.id()));
    }

    // ------------------------------------------------------------------------------------------
    // Convergence with the physical path
    // ------------------------------------------------------------------------------------------

    /**
     * The two authorities commit the same canonical result: same terminal person, same fact, same
     * world. Only the projection fence's own metadata can legitimately differ, and the test states
     * exactly where.
     */
    @Test
    void physicalAndLogicalDeathConvergeOnTheSameTerminalState() {
        WorldSimulation physical = world();
        WorldSimulation logical = world();
        WorldSimulation abstractPerson = world();
        for (WorldSimulation simulation : List.of(physical, logical, abstractPerson)) {
            simulation.createPerson("Lucia", AQUILEIA, Optional.empty());
            simulation.restoreTick(1_000L);
        }
        Person physicalProjection = physical.materializePerson(PersonId.of(1L));
        logical.materializePerson(PersonId.of(1L));

        assertTrue(physical.recordPersonDeath(PersonId.of(1L), physicalProjection.projectionEpoch()));
        assertTrue(logical.recordLogicalDeath(PersonId.of(1L)));
        assertTrue(abstractPerson.recordLogicalDeath(PersonId.of(1L)));

        assertEquals(physical.persons().all(), logical.persons().all(),
                "the same terminal person, field for field, including the fencing token");
        assertEquals(physical.history().all(), logical.history().all(),
                "the same fact type, tick and snapshot");
        assertEquals(physical.settlements().all(), logical.settlements().all());
        assertEquals(physical.households().all(), logical.households().all());
        assertEquals(physical.persons().create("Next", AQUILEIA, Optional.empty()).id(),
                logical.persons().create("Next", AQUILEIA, Optional.empty()).id(),
                "the same next allocation after either kind of death");

        // A person who was never materialized can only be killed logically, and the one legitimate
        // difference from a materialized death is the projection epoch that was never allocated.
        Person neverProjected = abstractPerson.persons().find(PersonId.of(1L)).orElseThrow();
        Person materializedDeath = physical.persons().find(PersonId.of(1L)).orElseThrow();
        assertEquals(0L, neverProjected.projectionEpoch());
        assertEquals(new Person(materializedDeath.id(), materializedDeath.name(),
                        materializedDeath.settlementId(), false, 0L, false, materializedDeath.parents(),
                        materializedDeath.canonicalSpouse(), materializedDeath.birthAt(), PersonLocation.atSettlement(), Occupation.UNASSIGNED, materializedDeath.biologicalSex()),
                neverProjected, "everything but the fencing token is the same terminal state");
    }

    // ------------------------------------------------------------------------------------------
    // Persistence
    // ------------------------------------------------------------------------------------------

    /** A logically dead person comes back dead, with kinship, membership and history intact. */
    @Test
    void aLogicallyDeadPersonSurvivesSaveReloadAndStaysDead() {
        WorldSimulation simulation = world();
        Person lucia = simulation.createPerson("Lucia", AQUILEIA, Optional.empty());
        Person marco = simulation.createPerson("Marco", AQUILEIA, Optional.empty());
        Household household = simulation.createHousehold(AQUILEIA);
        simulation.addHouseholdMember(household.id(), marco.id());
        simulation.establishSpouse(lucia.id(), marco.id());
        simulation.restoreTick(2_000L);
        Person giulia = simulation.birthPerson("Giulia", Optional.empty(),  lucia.id(), marco.id(), household.id());
        assertTrue(simulation.recordLogicalDeath(giulia.id()));

        WorldSimulation reloaded = reload(simulation);

        assertEquals(simulation.persons().all(), reloaded.persons().all());
        assertEquals(simulation.households().all(), reloaded.households().all());
        assertEquals(simulation.history().all(), reloaded.history().all(),
                "the death fact survives exactly, snapshot included");
        Person dead = reloaded.persons().find(giulia.id()).orElseThrow();
        assertFalse(dead.alive());
        assertEquals(Optional.of(SimulationTime.of(2_000L)), dead.birthAt());
        assertEquals(List.of(lucia.id(), marco.id()), reloaded.parentsOf(giulia.id()).orElseThrow());
        assertEquals(Optional.of(household.id()), reloaded.householdOf(giulia.id()).map(Household::id));
        assertThrows(IllegalStateException.class, () -> reloaded.materializePerson(giulia.id()),
                "a reload must never resurrect anybody");
        assertFalse(reloaded.recordLogicalDeath(giulia.id()),
                "a reloaded dead person is still dead, and still appends nothing");
        assertEquals(simulation.history().size(), reloaded.history().size());
    }

    // ------------------------------------------------------------------------------------------
    // Neighbours
    // ------------------------------------------------------------------------------------------

    /**
     * A logical death changes one person, lowers its settlement's count by one, and appends one fact;
     * nothing else in the world moves.
     *
     * <p>The count falls because it is a projection of the living identities, and one of them stopped
     * being living: a death is a demographic change in exactly the way a birth is, and the identity is
     * retained rather than removed. The <i>other</i> settlement is untouched, which is what makes this
     * a statement about the settlement the person belonged to rather than about settlements in general.
     */
    @Test
    void aLogicalDeathLowersItsOwnSettlementsCountAndLeavesTheRestAlone() {
        WorldSimulation simulation = world();
        Person lucia = simulation.createPerson("Lucia", AQUILEIA, Optional.empty());
        Person marco = simulation.createPerson("Marco", RAVENNA, Optional.empty());
        Household household = simulation.createHousehold(RAVENNA);
        simulation.addHouseholdMember(household.id(), marco.id());
        Settlement aquileiaBefore = simulation.settlements().find(AQUILEIA).orElseThrow();
        Settlement ravennaBefore = simulation.settlements().find(RAVENNA).orElseThrow();
        List<Household> householdsBefore = simulation.households().all();
        List<HistoricalFact> historyBefore = simulation.history().all();
        simulation.restoreTick(300L);

        assertTrue(simulation.recordLogicalDeath(lucia.id()));

        Settlement aquileiaAfter = simulation.settlements().find(AQUILEIA).orElseThrow();
        assertEquals(aquileiaBefore.population() - 1L, aquileiaAfter.population(),
                "the dead person stops being living population");
        assertEquals(0L, aquileiaAfter.population());
        assertEquals(0L, simulation.livingPopulationOf(AQUILEIA),
                "and the identities themselves agree, with the corpse still retained");
        assertEquals(2, simulation.persons().size(), "the dead identity is retained, not deleted");
        assertEquals(ravennaBefore, simulation.settlements().find(RAVENNA).orElseThrow(),
                "a death in one settlement does not touch another");
        assertEquals(1L, simulation.settlements().find(RAVENNA).orElseThrow().population());
        assertEquals(aquileiaBefore.subsistenceCapacity(), aquileiaAfter.subsistenceCapacity());
        assertEquals(aquileiaBefore.resources(), aquileiaAfter.resources());
        assertEquals(marco, simulation.persons().find(marco.id()).orElseThrow(),
                "an unrelated person is not rewritten");
        assertEquals(householdsBefore, simulation.households().all());
        assertEquals(historyBefore.size() + 1, simulation.history().size());
        assertEquals(historyBefore, simulation.history().all().subList(0, historyBefore.size()),
                "the new fact is appended, and older facts are untouched");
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

    /** The save/load round trip, through the persisted shape and the real migration chain. */
    private static WorldSimulation reload(WorldSimulation simulation) {
        // The production source of a document rather than a hand-built one, so a pair this world's
        // deaths ended travels through the round trip with everything else.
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
}
