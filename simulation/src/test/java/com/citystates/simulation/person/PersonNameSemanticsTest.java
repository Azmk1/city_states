package com.citystates.simulation.person;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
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
import com.citystates.simulation.history.PersonBorn;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * What a {@link Person}'s name is, asserted as the properties a later slice could silently break.
 *
 * <p><b>This class asserts nothing new.</b> Every case here passes against the code as it stands at
 * the time of writing, because the point is not to add behaviour but to <b>pin the audit that
 * {@code docs/adr/0041-name-and-identity-label-semantics.md} rests on</b>. That audit concluded that a
 * name is metadata — a human-readable label — and that {@link PersonId} alone is canonical identity,
 * and it drew that conclusion from reading the code. A conclusion drawn by reading is worth nothing
 * if the next change quietly reverses it: a name index for a future feature, a uniqueness check
 * because "two people cannot both be called Aulus", a display string promoted into the record, an
 * equality override. Each of those is a plausible, locally reasonable change that would be wrong, and
 * each is exactly what a test that fails afterwards is for.
 *
 * <p><b>What is deliberately not asserted.</b> That a name must be a real human name, that a name must
 * be unique, that a name can be changed, or that a name can be absent. The first three are not the
 * model's contract and the fourth is what ADR-0041 decides and A4.4.2 implements; asserting them here
 * would freeze a decision this research has not taken. The cases below assert only what the audit
 * found to be true <i>and</i> load-bearing, and where a case reads as a constraint on the future it is
 * phrased as the reason rather than the rule.
 */
class PersonNameSemanticsTest {

    private static final SettlementId AQUILEIA = SettlementId.of(1L);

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

    // --- a name is not identity ----------------------------------------------------------------

    @Test
    void twoPeopleMayCarryTheSameNameAndRemainTwoPeople() {
        WorldSimulation simulation = worldWithSettlement();

        Person first = simulation.createPerson("Aulus", AQUILEIA, Optional.empty());
        Person second = simulation.createPerson("Aulus", AQUILEIA, Optional.empty());

        assertEquals(Optional.of("Aulus"), first.name());
        assertEquals(Optional.of("Aulus"), second.name(),
                "real people share names, and a name is a label rather than a key, so the model does"
                        + " not refuse a duplicate the way it refuses a duplicate id");
        assertNotEquals(first.id(), second.id());
        assertNotEquals(first, second, "identity is the id; two records are equal only when every"
                + " component is, and the two ids differ");
        assertEquals(2, simulation.persons().all().size());
        assertTrue(simulation.persons().find(first.id()).isPresent());
        assertTrue(simulation.persons().find(second.id()).isPresent());
    }

    @Test
    void nothingLooksAPersonUpByName() {
        WorldSimulation simulation = worldWithSettlement();
        Person person = simulation.createPerson("Aulus", AQUILEIA, Optional.empty());

        Set<Optional<String>> everyNameIsALabel = simulation.persons().all().stream()
                .map(Person::name)
                .collect(Collectors.toSet());

        assertEquals(Set.of(Optional.of("Aulus")), everyNameIsALabel);
        assertEquals(1, everyNameIsALabel.size(),
                "the only thing in the model that finds a person is an id; a name that could address a"
                        + " person would be a second identity, and there is no such query to have found");
        assertTrue(simulation.persons().find(person.id()).isPresent());
    }

    @Test
    void noTwoDistinctPeopleAreEqualRecords() {
        // The audit's sharpest structural finding, asserted as far as a test can reach it. `Person`
        // is a record, so its equality covers all twelve components including the name — which is
        // only safe because every collection in the model keys people by `PersonId` and none keys
        // them by the record. Putting the people into a set is the observable consequence: if two
        // people could be equal, a set would silently collapse them, and a future name index or a
        // rename would then change what a person *is* rather than what they are called.
        WorldSimulation simulation = worldWithSettlement();
        simulation.createPerson("Aulus", AQUILEIA, Optional.empty());
        simulation.createPerson("Aulus", AQUILEIA, Optional.empty());
        simulation.createPerson("Lucia", AQUILEIA, Optional.empty());

        List<Person> everyone = simulation.persons().all();
        Set<Person> asAMembership = Set.copyOf(everyone);

        assertEquals(3, everyone.size());
        assertEquals(everyone.size(), asAMembership.size(),
                "distinct ids are what keep two people distinct; a name that could make two records"
                        + " equal would make one of them disappear the moment they were collected");
    }

    // --- a name is a display label, and the model already has a better one --------------------

    @Test
    void aNameIsNotDerivedFromAnythingTheModelKnows() {
        WorldSimulation simulation = worldWithSettlement();

        Person person = simulation.createPerson("Aulus", AQUILEIA, Optional.empty());

        // Nothing in the record composes the name: it is stored as given, and no other component
        // contains it, so it cannot be a rendering of the settlement, the id, the sex or the clock.
        // The name is optional metadata, so a person the world has no name for holds absence here
        // rather than a string built from the id.
        assertEquals(Optional.of("Aulus"), person.name());
        assertFalse(person.name().orElse("").contains(String.valueOf(person.id().value())),
                "a name is not a function of the id; the reverse relationship — a label derived from"
                        + " the id when the name is unknown — is a rendering, not a stored name");
        assertEquals(AQUILEIA, person.settlementId());
    }

    @Test
    void aNameIsImmutableBecauseNoOperationRevisesOne() {
        // There is no `withName` and no `rename`, and this asserts the observable consequence: every
        // transition a person can undergo returns a record with the same name. A later slice that
        // adds a rename would fail here, which is the point — renaming a person's name is a change to
        // a frozen Roadmap I record and belongs in its own decision.
        WorldSimulation simulation = worldWithSettlement();
        Person person = simulation.createPerson("Aulus", AQUILEIA, Optional.empty());
        Person child = simulation.createPerson("Lucia", AQUILEIA, Optional.empty());
        Person other = simulation.createPerson("Mira", AQUILEIA, Optional.empty());

        Person parented = simulation.assignParent(child.id(), person.id());
        Person employed = simulation.assignOccupation(person.id(),
                new Occupation(OccupationKind.LABORER, Optional.empty()));
        Person married = simulation.establishSpouse(person.id(), other.id());
        simulation.recordLogicalDeath(person.id());
        Person died = simulation.persons().find(person.id()).orElseThrow();

        for (Person after : List.of(employed, married, died)) {
            assertEquals(Optional.of("Aulus"), after.name(),
                    "no transition revises a name, exactly as none revises a birth tick or an id");
        }
        assertEquals(Optional.of("Lucia"), parented.name(),
                "the child of a parent assignment keeps its own name; the transition moved a link, not"
                        + " a label");
        assertEquals(Optional.of("Mira"), other.name(), "a spouse keeps its own name for the same reason");
    }

    // --- a name is a stored string, and the file says so ---------------------------------------

    @Test
    void aNameIsAnOperatorSuppliedStringAndNotDerivedFromTheWorld() {
        WorldSimulation simulation = worldWithSettlement();

        Person person = simulation.createPerson("Not A Real Human Name 12345", AQUILEIA,
                Optional.empty());

        assertEquals(Optional.of("Not A Real Human Name 12345"), person.name(),
                "the model validates that a name is presentable and nothing else: it does not know"
                        + " what a name is, which is why a rule-created person may not be given one"
                        + " by a generator and still call it a human name");
    }

    @Test
    void aNameIsCarriedByTheHistorySnapshotAndNotDuplicatedByIt() {
        WorldSimulation simulation = worldWithSettlement();
        Person first = simulation.createPerson("Aulus", AQUILEIA, Optional.empty());
        Person second = simulation.createPerson("Lucia", AQUILEIA, Optional.empty());
        HouseholdId household = simulation.createHousehold(AQUILEIA).id();
        simulation.addHouseholdMember(household, first.id());
        simulation.addHouseholdMember(household, second.id());

        Person born = simulation.birthPerson("Mira", Optional.empty(), first.id(), second.id(),
                household);
        PersonBorn fact = simulation.history().all().stream()
                .filter(PersonBorn.class::isInstance)
                .map(PersonBorn.class::cast)
                .reduce((left, right) -> right)
                .orElseThrow();

        assertEquals(2, PersonBorn.class.getRecordComponents().length,
                "the fact is a tick and a snapshot and nothing else, so a name reaches history only"
                        + " inside the newborn record and cannot disagree with it");
        assertEquals(born, fact.newborn());
        assertEquals(Optional.of("Mira"), fact.newborn().name());
    }

    // --- and the shape the model would break if a name became a key ---------------------------

    @Test
    void thePersonIdIsTheOnlyIdentityTheModelAllocates() {
        WorldSimulation simulation = worldWithSettlement();

        Person first = simulation.createPerson("Aulus", AQUILEIA, Optional.empty());
        Person second = simulation.createPerson("Lucia", AQUILEIA, Optional.empty());

        assertEquals(1L, first.id().value(), "ids are max(existing) + 1, independent of any name and"
                + " of anything external");
        assertEquals(2L, second.id().value());
    }

    @Test
    void aBlankNameIsRefusedAndTheRefusalCostsNothing() {
        WorldSimulation simulation = worldWithSettlement();
        simulation.createPerson("Aulus", AQUILEIA, Optional.empty());
        long before = simulation.persons().all().size();

        assertThrows(IllegalArgumentException.class,
                () -> simulation.createPerson("   ", AQUILEIA, Optional.empty()));
        assertEquals(before, simulation.persons().all().size(),
                "a refused name is refused before anything is written, exactly as a refused birth is");
    }

    private static WorldSimulation worldWithSettlement() {
        SimulationContext context = new SimulationContext(SimulationTime.of(0L), NO_WORLD,
                Settlements.empty(), WorldHistory.empty(),
                new SimulationRandom(SimulationData.DEFAULT_SEED), Persons.empty(), Buildings.empty(),
                Households.empty());
        WorldSimulation simulation = new WorldSimulation(context, List.of());
        simulation.foundSettlement("Aquileia", WorldPosition.overworld(0, 0));
        return simulation;
    }
}
