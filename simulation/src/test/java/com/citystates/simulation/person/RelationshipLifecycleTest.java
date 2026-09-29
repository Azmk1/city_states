package com.citystates.simulation.person;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.FreshWorld;
import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.data.SimulationDataMigrations;
import com.citystates.simulation.demography.DemographicOutcome;
import com.citystates.simulation.demography.DemographicSeam;
import com.citystates.simulation.demography.DemographicTransition;
import com.citystates.simulation.demography.FertilitySubsystem;
import com.citystates.simulation.demography.FertilityV1Policy;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * What a pair that has ended is, and what ending one must not do.
 *
 * <p><b>{@code docs/adr/0054-relationship-lifecycle.md} is the authority for every claim here.</b>
 * The model has one pair concept in two states: a <i>current</i> pair is the canonical link on the
 * lower-id endpoint, meaning a pair whose two members are both alive, and a pair that is over is one
 * record in {@link EndedPairs}. The transition between the two states has exactly one cause — a
 * partner died — and it happens inside the death's own commit.
 *
 * <p><b>The property under every test is that ending a pair is not deleting it.</b> A survivor must
 * become available again, and the relationship must still be there afterwards, exactly once, dated
 * with the tick it ended at if the model watched it end and undated if it did not. Those are the two
 * halves of the change, and a version that got either half alone would be worse than the overload it
 * replaced.
 *
 * <p><b>And the third property, which is what keeps this small:</b> only a death ends a pair. There
 * is no unpair operation, no divorce, no separation and no operator surface for one, so a test that
 * wants an ended pair kills somebody to get one.
 */
class RelationshipLifecycleTest {

    private static final SettlementId AQUILEIA = SettlementId.of(1L);
    private static final HouseholdId HOME = HouseholdId.of(1L);
    private static final long SEED = SimulationData.DEFAULT_SEED;

    /** The age every adult in these fixtures holds, comfortably inside every policy window. */
    private static final long ADULT_AGE_YEARS = 30L;

    /** A settle clock far enough in that a thirty-year-old has a recorded birth behind them. */
    private static final long NOW = 100L * HumanTime.TICKS_PER_YEAR;

    private static final WorldView NO_WORLD = new WorldView() {

        @Override
        public long worldGameTime() {
            throw new AssertionError("no simulation rule may read the Minecraft clock");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("no simulation rule may inspect or load a chunk");
        }
    };

    // ------------------------------------------------------------------------------------------
    // The record
    // ------------------------------------------------------------------------------------------

    @Test
    void anEndedPairIsStoredInCanonicalOrderWhicheverWayItIsStated() {
        EndedPair lowerFirst = new EndedPair(PersonId.of(1L), PersonId.of(2L), Optional.empty());
        EndedPair higherFirst = new EndedPair(PersonId.of(2L), PersonId.of(1L), Optional.empty());

        assertEquals(lowerFirst, higherFirst,
                "the two ways round of one pair are one record, oriented in the record's own"
                        + " constructor, so nothing downstream can depend on how a caller stated it");
        assertEquals(PersonId.of(1L), lowerFirst.first());
        assertEquals(PersonId.of(2L), lowerFirst.second());
        assertTrue(lowerFirst.involves(PersonId.of(2L)), "and it is about both endpoints");
        assertEquals(Optional.of(PersonId.of(1L)), lowerFirst.otherThan(PersonId.of(2L)));
        assertEquals(Optional.empty(), lowerFirst.otherThan(PersonId.of(9L)),
                "a person this record is not about has no other endpoint in it");
    }

    @Test
    void anEndedPairCannotNameTheSamePersonTwice() {
        assertThrows(IllegalArgumentException.class,
                () -> new EndedPair(PersonId.of(3L), PersonId.of(3L), Optional.empty()),
                "a relationship with oneself is not a pair the model can hold");
    }

    @Test
    void theStoreKeepsOneRecordPerPairInTheOrderTheEndsWereCommitted() {
        EndedPair first = new EndedPair(PersonId.of(1L), PersonId.of(2L),
                Optional.of(SimulationTime.of(10L)));
        EndedPair second = new EndedPair(PersonId.of(1L), PersonId.of(3L),
                Optional.of(SimulationTime.of(20L)));
        EndedPair undated = new EndedPair(PersonId.of(4L), PersonId.of(5L), Optional.empty());

        EndedPairs store = EndedPairs.restore(List.of(first, second, undated));

        assertEquals(List.of(first, second, undated), store.all(),
                "the order is the order the ends were committed in, which is the only order a flat"
                        + " creation-ordered list can honestly have");
        assertEquals(List.of(first, second), store.of(PersonId.of(1L)),
                "one person may hold several ended pairs, in the order they ended, which is what makes"
                        + " a second and third pair in one life representable");
        assertEquals(List.of(second), store.of(PersonId.of(3L)),
                "from the other endpoint too, because both endpoints are stored");
        assertTrue(store.holds(PersonId.of(1L), PersonId.of(2L)));
        assertTrue(store.holds(PersonId.of(2L), PersonId.of(1L)), "asked the other way round");
        assertFalse(store.holds(PersonId.of(2L), PersonId.of(3L)));
        assertEquals(3, store.size());

        EndedPairs appended = EndedPairs.empty();
        assertTrue(appended.isEmpty());
        appended.record(List.of(first, second));
        appended.record(List.of(undated));
        assertEquals(store.all(), appended.all(),
                "a window of ends appended in two calls is the same store as one append: the write"
                        + " path stages a batch and never scans, and uniqueness is a whole-store"
                        + " question asked at restore and with the document");
        assertFalse(appended.isEmpty());
    }

    @Test
    void theStoreRefusesTheSamePairTwiceOverHoweverItIsWritten() {
        assertThrows(IllegalArgumentException.class,
                () -> EndedPairs.restore(List.of(
                        new EndedPair(PersonId.of(1L), PersonId.of(2L), Optional.empty()),
                        new EndedPair(PersonId.of(1L), PersonId.of(2L),
                                Optional.of(SimulationTime.of(9L))))),
                "one pair can end once under this version, because its only end cause is a partner's"
                        + " death and a dead person does not pair again: a second record is a document"
                        + " the model cannot have produced, and it is refused rather than deduplicated");
        assertThrows(IllegalArgumentException.class,
                () -> EndedPairs.restore(List.of(
                        new EndedPair(PersonId.of(1L), PersonId.of(2L), Optional.empty()),
                        new EndedPair(PersonId.of(2L), PersonId.of(1L), Optional.empty()))),
                "and the reverse orientation is the same pair rather than a second one");
    }

    @Test
    void clearingAPairThatIsNotThereHandsBackTheSameRecord() {
        Person unpaired = person(1L, ADULT_AGE_YEARS, BiologicalSex.FEMALE, List.of());

        assertSame(unpaired, unpaired.withoutCurrentPair(),
                "clearing a link that is not there allocates nothing and returns the same record, so"
                        + " nothing can tell a person who was never paired from one whose link was"
                        + " already cleared by looking at the result");

        Person paired = person(1L, ADULT_AGE_YEARS, BiologicalSex.FEMALE, List.of())
                .withCanonicalSpouse(PersonId.of(2L));
        Person cleared = paired.withoutCurrentPair();
        assertEquals(Optional.empty(), cleared.canonicalSpouse());
        assertEquals(paired.id(), cleared.id());
        assertEquals(paired.name(), cleared.name());
        assertEquals(paired.parents(), cleared.parents());
        assertEquals(paired.alive(), cleared.alive());
        assertEquals(paired.biologicalSex(), cleared.biologicalSex());
        assertEquals(paired.birthAt(), cleared.birthAt());
        assertEquals(paired.location(), cleared.location());
        assertEquals(paired.occupation(), cleared.occupation());
        assertEquals(paired.settlementId(), cleared.settlementId());
    }

    // ------------------------------------------------------------------------------------------
    // The death transition
    // ------------------------------------------------------------------------------------------

    @Test
    void theEndpointThatDiesAndTheSurvivorBothLoseThePairAndNothingElseChanges() {
        // Both orientations of one event, because the link lives on the lower id: when the lower
        // endpoint dies the dead record is the one rewritten, and when the higher endpoint dies it is
        // the *survivor's* living record — a shape the death batch did not have before this slice.
        WorldSimulation lowerDies = world(adultCouple(1L, 2L));
        WorldSimulation higherDies = world(adultCouple(1L, 2L));
        Person beforeFirst = lowerDies.persons().find(PersonId.of(1L)).orElseThrow();
        Person beforeSecond = higherDies.persons().find(PersonId.of(2L)).orElseThrow();
        long tick = NOW + 1_000L;
        lowerDies.restoreTick(tick);
        higherDies.restoreTick(tick);

        assertTrue(lowerDies.recordLogicalDeath(PersonId.of(1L)));
        assertTrue(higherDies.recordLogicalDeath(PersonId.of(2L)));

        EndedPair expected = new EndedPair(PersonId.of(1L), PersonId.of(2L),
                Optional.of(SimulationTime.of(tick)));
        assertEquals(List.of(expected), lowerDies.endedPairs(),
                "the death ended the pair, dated at the tick the death was committed at");
        assertEquals(List.of(expected), higherDies.endedPairs(),
                "and the survivor dying produced the same record, byte for byte");
        assertEquals(Optional.empty(), lowerDies.spouseOf(PersonId.of(1L)));
        assertEquals(Optional.empty(), lowerDies.spouseOf(PersonId.of(2L)),
                "the dead endpoint is nobody's current partner, and the survivor is unpaired through"
                        + " the derived index, which is the path the pairing rule walks");
        assertEquals(Optional.empty(), higherDies.spouseOf(PersonId.of(1L)),
                "and the surviving lower owner's own record no longer holds a link");
        assertEquals(Optional.empty(), higherDies.spouseOf(PersonId.of(2L)));

        Person deadCarrier = lowerDies.persons().find(PersonId.of(1L)).orElseThrow();
        assertEquals(beforeFirst.die().withoutCurrentPair(), deadCarrier,
                "the record that died is exactly the death record less the link: same id, name,"
                        + " settlement, projection history, parents, birth time, location, occupation"
                        + " and biology");
        Person survivor = higherDies.persons().find(PersonId.of(1L)).orElseThrow();
        assertTrue(survivor.alive());
        assertEquals(beforeFirst.withoutCurrentPair(), survivor,
                "and the survivor is a rewritten *living* record with only the link removed, which is"
                        + " the rewrite this slice had to add to the death batch rather than a second"
                        + " commit after it");
    }

    @Test
    void aDeathThatEndsNoPairWritesNoRecordAndChangesNothingElse() {
        WorldSimulation alone = world(document(List.of(
                person(1L, ADULT_AGE_YEARS, BiologicalSex.FEMALE, List.of()),
                person(2L, ADULT_AGE_YEARS, BiologicalSex.MALE, List.of())), List.of(), List.of()));
        Person before = alone.persons().find(PersonId.of(2L)).orElseThrow();
        int facts = alone.history().size();
        long population = settlement(alone).population();

        assertTrue(alone.recordLogicalDeath(PersonId.of(2L)));

        assertEquals(List.of(), alone.endedPairs(),
                "an unpaired death ends no relationship, so it appends nothing: a record per death"
                        + " would be a record of a pair that never existed");
        Person after = alone.persons().find(PersonId.of(2L)).orElseThrow();
        assertFalse(after.alive());
        assertEquals(before.die(), after,
                "which was already a record with no link: the death changes liveness and the"
                        + " projection fence, and nothing else");
        assertEquals(before.parents(), after.parents());
        assertEquals(before.occupation(), after.occupation());
        assertEquals(before.location(), after.location());
        assertEquals(before.projectionEpoch(), after.projectionEpoch());
        assertEquals(1, alone.history().size() - facts, "only the existing death fact");
        assertEquals(population - 1L, settlement(alone).population());
    }

    @Test
    void twoPeopleWhoDieTogetherEndOnePairWhicheverOrderTheyAreListed() {
        WorldSimulation first = world(adultCouple(1L, 2L));
        WorldSimulation reversed = world(adultCouple(1L, 2L));
        first.restoreTick(NOW + 7L);
        reversed.restoreTick(NOW + 7L);
        int facts = first.history().size();

        first.commitDeathBatch(List.of(new DemographicTransition.Death(PersonId.of(1L)),
                new DemographicTransition.Death(PersonId.of(2L))));
        reversed.commitDeathBatch(List.of(new DemographicTransition.Death(PersonId.of(2L)),
                new DemographicTransition.Death(PersonId.of(1L))));

        EndedPair expected = new EndedPair(PersonId.of(1L), PersonId.of(2L),
                Optional.of(SimulationTime.of(NOW + 7L)));
        assertEquals(List.of(expected), first.endedPairs(),
                "two people who die in one window end one relationship, and the staged carrier set is"
                        + " what stops the ordered input from archiving it once per corpse");
        assertEquals(List.of(expected), reversed.endedPairs(),
                "and the other input order produces the same record rather than a second one");
        assertFalse(first.persons().find(PersonId.of(1L)).orElseThrow().alive());
        assertFalse(first.persons().find(PersonId.of(2L)).orElseThrow().alive());
        assertEquals(2, first.history().size() - facts, "one death fact each, and no relationship fact");
    }

    @Test
    void twoIndependentPairsEndInOneBatchAndARepeatedDeathArchivesNothingMore() {
        WorldSimulation world = world(document(List.of(
                person(1L, ADULT_AGE_YEARS, BiologicalSex.FEMALE, List.of()),
                person(2L, ADULT_AGE_YEARS, BiologicalSex.MALE, List.of()),
                person(3L, ADULT_AGE_YEARS, BiologicalSex.FEMALE, List.of()),
                person(4L, ADULT_AGE_YEARS, BiologicalSex.MALE, List.of())), List.of(),
                List.of(pair(1L, 2L), pair(3L, 4L))));
        world.restoreTick(NOW + 3L);
        int facts = world.history().size();

        world.commitDeathBatch(List.of(new DemographicTransition.Death(PersonId.of(2L)),
                new DemographicTransition.Death(PersonId.of(4L))));

        assertEquals(List.of(
                        new EndedPair(PersonId.of(1L), PersonId.of(2L), Optional.of(SimulationTime.of(NOW + 3L))),
                        new EndedPair(PersonId.of(3L), PersonId.of(4L), Optional.of(SimulationTime.of(NOW + 3L)))),
                world.endedPairs(),
                "one batch, two relationships ended, one record each: the archive is per pair and not"
                        + " per commit");
        assertEquals(2, world.history().size() - facts, "and two death facts, one per death");

        List<DemographicOutcome> repeated = world.commitDeathBatch(
                List.of(new DemographicTransition.Death(PersonId.of(2L))));

        assertTrue(repeated.get(0) instanceof DemographicOutcome.Refused,
                "a death of somebody already dead is still refused");
        assertEquals(2, world.endedPairs().size(),
                "and it archives nothing: an ended pair is historical state and does not react to a"
                        + " later death of its other endpoint");
        assertEquals(2, world.history().size() - facts);
    }

    @Test
    void aRefusedDeathChangesNoRelationshipAndWritesNothing() {
        WorldSimulation world = world(adultCouple(1L, 2L));
        world.restoreTick(NOW + 11L);
        List<Person> people = world.persons().all();
        List<EndedPair> ended = world.endedPairs();
        List<HistoricalFact> history = world.history().all();
        List<?> settlements = world.settlements().all();

        List<DemographicOutcome> outcomes = world.commitDeathBatch(
                List.of(new DemographicTransition.Death(PersonId.of(99L))));

        assertTrue(outcomes.get(0) instanceof DemographicOutcome.Refused,
                "a death that names nobody is refused rather than thrown");
        assertEquals(people, world.persons().all(), "every identity is exactly where it was");
        assertEquals(ended, world.endedPairs(), "no record was written for a pair nobody ended");
        assertEquals(history, world.history().all(), "and no fact either");
        assertEquals(settlements, world.settlements().all(), "no count moved");
        assertEquals(Optional.of(PersonId.of(2L)), world.spouseOf(PersonId.of(1L)),
                "the pair is still current, which is the only answer a refused transition may leave");
    }

    // ------------------------------------------------------------------------------------------
    // The founder case: an unknown beginning and a known ending
    // ------------------------------------------------------------------------------------------

    @Test
    void aFoundingPairEndsAtTheWitnessedTickEvenThoughItsBeginningWasNeverRecorded() {
        WorldSimulation world = new WorldSimulation(new SimulationContext(SimulationTime.ZERO, NO_WORLD,
                Settlements.empty(), WorldHistory.empty(), new SimulationRandom(SEED), Persons.empty(),
                Buildings.empty(), Households.empty()), List.of());
        FreshWorld.begin(world, WorldPosition.overworld(-64, 96));

        Person carrier = world.persons().all().stream()
                .filter(person -> person.canonicalSpouse().isPresent())
                .findFirst()
                .orElseThrow(() -> new AssertionError("a founded world begins with founding pairs"));
        PersonId survivor = carrier.canonicalSpouse().orElseThrow();
        int facts = world.history().size();
        long tick = world.tickCount() + 12_000L;
        world.restoreTick(tick);

        assertTrue(world.recordLogicalDeath(carrier.id()));

        assertEquals(List.of(new EndedPair(carrier.id(), survivor, Optional.of(SimulationTime.of(tick)))),
                world.endedPairs(),
                "a founding pair has no recorded beginning and this world did not invent one, and it"
                        + " does have a recorded end because this world watched it happen: unknown"
                        + " beginning, known ending, in one record");
        assertEquals(Optional.empty(), world.spouseOf(survivor),
                "and the surviving founder is unpaired, which the schema 23 overload could not express");
        assertEquals(1, world.history().size() - facts,
                "the death is a fact and the relationship is state: no formed fact exists for a pair"
                        + " that began before the record did, and no ended fact is written for one that"
                        + " ends after it");
        assertTrue(world.history().all().stream().noneMatch(PersonBorn.class::isInstance),
                "and no birth may be invented for a founder to give their pair a beginning");
    }

    // ------------------------------------------------------------------------------------------
    // What the two readers see
    // ------------------------------------------------------------------------------------------

    @Test
    void theSurvivorBecomesAvailableThroughTheUnchangedRuleAndNotThroughALivenessCheck() {
        WorldSimulation world = world(adultCouple(1L, 2L, 3L));
        // An age boundary after the births this fixture records, which is what makes these adults"
        // ages readable rather than negative: the policy measures ages against the boundary it is given.
        long boundary = NOW;

        assertEquals(Optional.of(PairingV1Policy.NotEligible.ALREADY_PAIRED),
                PairingV1Policy.whyNotEligible(world.persons().find(PersonId.of(1L)).orElseThrow(),
                        world.persons().find(PersonId.of(3L)).orElseThrow(),
                        world.persons(), boundary),
                "while the pair is current the policy refuses, for the reason it has always refused:"
                        + " somebody already holds a current link");
        assertFalse(PairingV1Policy.available(world.persons().find(PersonId.of(1L)).orElseThrow(),
                world.persons(), boundary));

        assertTrue(world.recordLogicalDeath(PersonId.of(2L)));

        assertEquals(Optional.empty(),
                PairingV1Policy.whyNotEligible(world.persons().find(PersonId.of(1L)).orElseThrow(),
                        world.persons().find(PersonId.of(3L)).orElseThrow(),
                        world.persons(), boundary),
                "after the death the policy has nothing to object to, and it was never told about the"
                        + " death: the ontology answered the question by clearing the link");
        assertTrue(PairingV1Policy.available(world.persons().find(PersonId.of(1L)).orElseThrow(),
                world.persons(), boundary),
                "so the survivor is a candidate through the same predicate every other living adult is"
                        + " asked, with no dead-spouse branch anywhere");
        assertEquals(Optional.of(PairingV1Policy.NotEligible.NOT_LIVING),
                PairingV1Policy.whyNotEligible(world.persons().find(PersonId.of(2L)).orElseThrow(),
                        world.persons().find(PersonId.of(3L)).orElseThrow(),
                        world.persons(), boundary),
                "and the dead endpoint is refused for being dead, which is the rule's own liveness"
                        + " condition rather than a condition about spouses");

        // The decisive form: the rule itself, at a boundary, forms the survivor's next pair with no
        // change to the hazard, the cadence or the matcher — the world it reads simply became true.
        SimulationRandom random = new SimulationRandom(SEED);
        int attempts = 0;
        while (PairingSubsystem.evaluate(world.persons(), random, boundary).committed() == 0) {
            boundary += PairingV1Policy.EVALUATION_WINDOW_TICKS;
            if (++attempts > 10_000) {
                throw new AssertionError("the survivor was never formed into a pair");
            }
        }
        assertEquals(Optional.of(PersonId.of(3L)), world.spouseOf(PersonId.of(1L)),
                "and the pair it formed is the survivor's, so a person whose partner died can hold a"
                        + " second pair in one life");
    }

    @Test
    void fertilityReadsTheCurrentPairAndNeverAnEndedOne() {
        WorldSimulation world = world(adultCouple(1L, 2L, 3L));

        assertEquals(1, fertility(world).pairs(),
                "the current pair is the pair the fertility rule reads");
        assertEquals(0, fertilitySkippedForNoSharedHousehold(world),
                "and it is a pair this rule and the household agree about");

        world.restoreTick(NOW + 21L);
        assertTrue(world.recordLogicalDeath(PersonId.of(2L)));

        assertEquals(0, fertility(world).pairs(),
                "once the pair has ended the rule sees no pair at all: the ended store is never read"
                        + " by it, and the current link that used to make the pair visible is gone");
        assertEquals(0, fertilitySkippedForNoSharedHousehold(world));

        world.establishSpouse(PersonId.of(1L), PersonId.of(3L));
        assertEquals(1, fertility(world).pairs(),
                "and when the survivor holds a new pair that is the only pair visible: a relationship"
                        + " that has ended cannot make a fertility candidate, because it is not a pair");
    }

    @Test
    void anEndedPairIsNotAnAncestorEdgeAndTheChildKeepsBothParents() {
        WorldSimulation world = world(document(List.of(
                person(1L, ADULT_AGE_YEARS, BiologicalSex.FEMALE, List.of()),
                person(2L, ADULT_AGE_YEARS, BiologicalSex.MALE, List.of()),
                person(3L, ADULT_AGE_YEARS, BiologicalSex.MALE, List.of()),
                person(4L, 12L, BiologicalSex.FEMALE, List.of(PersonId.of(1L), PersonId.of(2L)))),
                List.of(), List.of(pair(1L, 2L))));
        world.restoreTick(NOW + 5L);
        world.recordLogicalDeath(PersonId.of(2L));
        world.establishSpouse(PersonId.of(1L), PersonId.of(3L));
        Persons persons = world.persons();

        assertEquals(List.of(PersonId.of(1L), PersonId.of(2L)),
                world.parentsOf(PersonId.of(4L)).orElseThrow(),
                "a child's parents are the parents, and a relationship ending is not a reparenting");
        assertEquals(List.of(PersonId.of(4L)), world.childrenOf(PersonId.of(2L)).orElseThrow(),
                "a dead person is still a parent, so the child is orphaned rather than rewritten");
        assertTrue(PairingV1Policy.knownKin(world.persons().find(PersonId.of(4L)).orElseThrow(),
                        world.persons().find(PersonId.of(1L)).orElseThrow(), persons),
                "a parent is an ancestor, which is what makes a parent-child pair refused");
        assertFalse(PairingV1Policy.knownKin(world.persons().find(PersonId.of(1L)).orElseThrow(),
                        world.persons().find(PersonId.of(2L)).orElseThrow(), persons),
                "and a pair that has ended is not an ancestor edge: being paired to somebody is not"
                        + " being related to them, before or after the pair is over");
        assertFalse(PairingV1Policy.knownKin(world.persons().find(PersonId.of(3L)).orElseThrow(),
                        world.persons().find(PersonId.of(4L)).orElseThrow(), persons),
                "nor does the survivor's new partner become a parent of the first pair's child: the"
                        + " model has no step-parent relation and this slice did not add one");
        assertFalse(PairingV1Policy.knownKin(world.persons().find(PersonId.of(3L)).orElseThrow(),
                        world.persons().find(PersonId.of(2L)).orElseThrow(), persons));
    }

    // ------------------------------------------------------------------------------------------
    // Several pairs in one life
    // ------------------------------------------------------------------------------------------

    @Test
    void oneLifeCanHoldAThirdPairWhileBothEarlierPairsAreStillThere() {
        WorldSimulation world = world(document(List.of(
                person(1L, ADULT_AGE_YEARS, BiologicalSex.FEMALE, List.of()),
                person(2L, ADULT_AGE_YEARS, BiologicalSex.MALE, List.of()),
                person(4L, ADULT_AGE_YEARS, BiologicalSex.MALE, List.of()),
                person(6L, ADULT_AGE_YEARS, BiologicalSex.MALE, List.of())), List.of(),
                List.of(pair(1L, 2L))));
        long first = NOW + 1L;
        long second = NOW + 2L;
        long third = NOW + 3L;

        world.restoreTick(first);
        assertTrue(world.recordLogicalDeath(PersonId.of(2L)), "the first partner dies");
        world.establishSpouse(PersonId.of(1L), PersonId.of(4L));
        world.restoreTick(second);
        assertTrue(world.recordLogicalDeath(PersonId.of(4L)), "and then the second");
        world.establishSpouse(PersonId.of(1L), PersonId.of(6L));
        world.restoreTick(third);

        assertEquals(Optional.of(PersonId.of(6L)), world.spouseOf(PersonId.of(1L)),
                "one current pair, and it is the third");
        assertEquals(List.of(
                        new EndedPair(PersonId.of(1L), PersonId.of(2L), Optional.of(SimulationTime.of(first))),
                        new EndedPair(PersonId.of(1L), PersonId.of(4L), Optional.of(SimulationTime.of(second)))),
                world.endedPairsOf(PersonId.of(1L)),
                "both earlier relationships are still there, in the order they ended, dated at the"
                        + " death that ended each, which is the whole of what this ontology was for");
        assertEquals(2, world.endedPairs().size(), "one record per ended pair, none stored twice");
        assertFalse(world.persons().find(PersonId.of(2L)).orElseThrow().alive());
        assertFalse(world.persons().find(PersonId.of(4L)).orElseThrow().alive());

        // The document-level proof, because "a life may hold three pairs" is only true if the persisted
        // shape can carry it: the save validates, and a restart restores it unchanged.
        WorldSimulation restarted = world(world.captureSnapshot().document());
        assertEquals(world.endedPairs(), restarted.endedPairs());
        assertEquals(Optional.of(PersonId.of(6L)), restarted.spouseOf(PersonId.of(1L)));
        assertEquals(world.persons().all(), restarted.persons().all());
        assertEquals(world.history().all(), restarted.history().all());
    }

    // ------------------------------------------------------------------------------------------
    // Persistence
    // ------------------------------------------------------------------------------------------

    @Test
    void everyLifetimeOfPairsSurvivesSaveAndRestart() {
        WorldSimulation world = world(adultCouple(1L, 2L, 3L));
        world.restoreTick(NOW + 1L);
        world = world(world.captureSnapshot().document());
        assertEquals(Optional.of(PersonId.of(2L)), world.spouseOf(PersonId.of(1L)),
                "the current pair survives a restart while it is current");

        world.restoreTick(NOW + 2L);
        assertTrue(world.recordLogicalDeath(PersonId.of(2L)));
        world = world(world.captureSnapshot().document());
        assertEquals(List.of(new EndedPair(PersonId.of(1L), PersonId.of(2L),
                        Optional.of(SimulationTime.of(NOW + 2L)))), world.endedPairs(),
                "the end survives, with the tick the world witnessed it at");
        assertEquals(Optional.empty(), world.spouseOf(PersonId.of(1L)));
        assertFalse(world.persons().find(PersonId.of(2L)).orElseThrow().alive());
        assertEquals(1, deaths(world), "and the death fact is still exactly one fact");

        world.establishSpouse(PersonId.of(1L), PersonId.of(3L));
        world = world(world.captureSnapshot().document());
        assertEquals(Optional.of(PersonId.of(3L)), world.spouseOf(PersonId.of(1L)),
                "a second pair survives as the current one");
        assertEquals(List.of(new EndedPair(PersonId.of(1L), PersonId.of(2L),
                        Optional.of(SimulationTime.of(NOW + 2L)))), world.endedPairs(),
                "while the first is still the record it was: a restart cannot resurrect it as current"
                        + " and cannot lose it either");
        assertEquals(Optional.of(PersonId.of(3L)), world(world.captureSnapshot().document())
                        .spouseOf(PersonId.of(1L)),
                "and a second restart changes nothing again");
    }

    // ------------------------------------------------------------------------------------------
    // What a document may not say
    // ------------------------------------------------------------------------------------------

    @Test
    void aDocumentCannotHoldOnePairBothCurrentAndEnded() {
        List<Person> people = List.of(
                person(1L, ADULT_AGE_YEARS, BiologicalSex.FEMALE, List.of()),
                person(2L, ADULT_AGE_YEARS, BiologicalSex.MALE, List.of()));

        assertThrows(IllegalArgumentException.class,
                () -> document(people, List.of(new EndedPair(PersonId.of(1L), PersonId.of(2L),
                        Optional.empty())), List.of(pair(1L, 2L))),
                "a file holding the link and its own ended record has no answer to \"is A paired to"
                        + " B\", which is the overload schema 24 exists to remove, so it is refused"
                        + " rather than resolved in one direction");
    }

    @Test
    void aDocumentCannotEndTheSamePairTwiceOrNameSomebodyItDoesNotHold() {
        List<Person> people = List.of(
                person(1L, ADULT_AGE_YEARS, BiologicalSex.FEMALE, List.of()),
                person(2L, ADULT_AGE_YEARS, BiologicalSex.MALE, List.of()));

        assertThrows(IllegalArgumentException.class,
                () -> document(people, List.of(
                        new EndedPair(PersonId.of(1L), PersonId.of(2L), Optional.empty()),
                        new EndedPair(PersonId.of(2L), PersonId.of(1L), Optional.empty())), List.of()),
                "one pair ends once under this version, so the same pair written twice — either way"
                        + " round — is a document the model cannot have produced");
        assertThrows(IllegalArgumentException.class,
                () -> document(people, List.of(new EndedPair(PersonId.of(1L), PersonId.of(99L),
                        Optional.empty())), List.of()),
                "and an ended pair naming somebody the file does not hold is a contradiction rather"
                        + " than a state to repair");
    }

    @Test
    void aDocumentCannotDateAnEndAfterItsOwnClock() {
        List<Person> people = List.of(
                person(1L, ADULT_AGE_YEARS, BiologicalSex.FEMALE, List.of()),
                person(2L, ADULT_AGE_YEARS, BiologicalSex.MALE, List.of()));

        assertThrows(IllegalArgumentException.class,
                () -> document(people, List.of(new EndedPair(PersonId.of(1L), PersonId.of(2L),
                        Optional.of(SimulationTime.of(NOW + 1L)))), List.of()),
                "an end the world has not reached yet is a contradiction about time, and the document"
                        + " knows the one thing about time it needs to refuse it");

        // The two real shapes, constructed rather than asserted on: validation lives in the record's
        // own constructor, so a construction that returns is the statement that the shape is legal.
        document(people, List.of(new EndedPair(PersonId.of(1L), PersonId.of(2L), Optional.empty())),
                List.of());
        document(people, List.of(new EndedPair(PersonId.of(1L), PersonId.of(2L),
                Optional.of(SimulationTime.of(NOW)))), List.of());
    }

    @Test
    void aSchemaTwentyFourDocumentCannotHoldACurrentLinkToADeadPersonAndASchemaTwentyThreeOneMay() {
        Person dead = new Person(PersonId.of(2L), Optional.of("Marco"), AQUILEIA, false, 0L, false,
                List.of(), Optional.empty(), Optional.of(SimulationTime.of(0L)),
                PersonLocation.atSettlement(), Occupation.UNASSIGNED, Optional.of(BiologicalSex.MALE));
        List<Person> people = List.of(
                person(1L, ADULT_AGE_YEARS, BiologicalSex.FEMALE, List.of())
                        .withCanonicalSpouse(PersonId.of(2L)),
                dead);

        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> new SimulationData(24, NOW, SEED, List.of(settlement(people)), people, List.of(),
                        List.of(household(people)), List.of(), List.of()),
                "at 24 a current link means a pair whose members are both alive, so a file holding a"
                        + " link to a dead person is refused: without that rule the overload could grow"
                        + " back through a writer that forgot to archive the end");

        assertTrue(refused.getMessage().contains("archived"),
                "and the refusal says what should have happened instead");

        SimulationData legacy = new SimulationData(23, NOW, SEED, List.of(settlement(people)), people,
                List.of(), List.of(household(people)), List.of(), List.of());
        assertEquals(Optional.of(PersonId.of(2L)), legacy.people().get(0).canonicalSpouse(),
                "at 23 the same field meant the wider thing this schema is replacing, so a legacy file"
                        + " is read with the old meaning and then migrated: holding it to the new rule"
                        + " while it is still in the old vocabulary would refuse the very files the"
                        + " migration exists to carry forward");
    }

    // ------------------------------------------------------------------------------------------
    // Fixtures
    // ------------------------------------------------------------------------------------------

    /** One pair and nothing else: the fixture the death-orientation tests start from. */
    private static SimulationData adultCouple(long first, long second) {
        return document(List.of(
                person(first, ADULT_AGE_YEARS, BiologicalSex.FEMALE, List.of()),
                person(second, ADULT_AGE_YEARS, BiologicalSex.MALE, List.of())), List.of(),
                List.of(pair(first, second)));
    }

    /** The same, plus one further adult of the opposite sex for the survivor to pair with. */
    private static SimulationData adultCouple(long first, long second, long third) {
        return document(List.of(
                person(first, ADULT_AGE_YEARS, BiologicalSex.FEMALE, List.of()),
                person(second, ADULT_AGE_YEARS, BiologicalSex.MALE, List.of()),
                person(third, ADULT_AGE_YEARS, BiologicalSex.MALE, List.of())), List.of(),
                List.of(pair(first, second)));
    }

    private static Persons.PairFormation pair(long first, long second) {
        return new Persons.PairFormation(PersonId.of(first), PersonId.of(second));
    }

    /**
     * The document a save would hold, in the shape the codec writes: one settlement whose count is its
     * living identities, one household holding everybody — because the fertility rule reads a shared
     * household and these fixtures must not be skipped for the wrong reason — and the pairs given
     * separately as current links and as ends.
     */
    private static SimulationData document(List<Person> people, List<EndedPair> ended,
            List<Persons.PairFormation> pairs) {
        List<Person> linked = new ArrayList<>(people);
        for (Persons.PairFormation formation : pairs) {
            int index = indexOf(linked, formation.first());
            linked.set(index, linked.get(index).withCanonicalSpouse(formation.second()));
        }
        return new SimulationData(SimulationData.CURRENT_VERSION, NOW, SEED,
                List.of(settlement(linked)), linked, List.of(), List.of(household(linked)), List.of(),
                ended);
    }

    private static int indexOf(List<Person> people, PersonId id) {
        for (int index = 0; index < people.size(); index++) {
            if (people.get(index).id().equals(id)) {
                return index;
            }
        }
        throw new IllegalArgumentException("no person " + id.value() + " in this fixture");
    }

    private static Person person(long id, long ageYears, BiologicalSex sex, List<PersonId> parents) {
        return new Person(PersonId.of(id), Optional.of("P" + id), AQUILEIA, true, 0L, false, parents,
                Optional.empty(),
                Optional.of(SimulationTime.of(NOW - ageYears * HumanTime.TICKS_PER_YEAR)),
                PersonLocation.atSettlement(), Occupation.UNASSIGNED, Optional.of(sex));
    }

    private static Settlement settlement(List<Person> people) {
        long living = people.stream().filter(Person::alive).count();
        return new Settlement(AQUILEIA, "Aquileia", SimulationTime.ZERO,
                WorldPosition.overworld(0, 0), living, 200L);
    }

    private static Household household(List<Person> people) {
        return new Household(HOME, AQUILEIA, people.stream().map(Person::id).toList(), Optional.empty());
    }

    /** The world a load produces: the real restore path, with the ended store carried through it. */
    private static WorldSimulation world(SimulationData document) {
        SimulationData migrated = SimulationDataMigrations.migrate(document);
        SimulationContext context = new SimulationContext(SimulationTime.of(migrated.tick()), NO_WORLD,
                Settlements.restore(migrated.settlements()), WorldHistory.restore(migrated.history()),
                new SimulationRandom(migrated.seed()), Persons.restore(migrated.people()),
                Buildings.restore(migrated.buildings()), Households.restore(migrated.households()),
                EndedPairs.restore(migrated.endedPairs()));
        return new WorldSimulation(context, List.of());
    }

    private static Settlement settlement(WorldSimulation world) {
        return world.settlements().find(AQUILEIA).orElseThrow();
    }

    private static long deaths(WorldSimulation world) {
        return world.history().all().stream().filter(PersonDied.class::isInstance).count();
    }

    private static int fertilitySkippedForNoSharedHousehold(WorldSimulation world) {
        return fertility(world).skippedFor(FertilityV1Policy.NotEligible.NO_SHARED_HOUSEHOLD);
    }

    /**
     * The fertility rule evaluated over the world's own people and households, with the world's own
     * ended store passed in, so "fertility cannot see an ended pair" is asked of a context that holds
     * one rather than of one that never had the chance.
     */
    private static FertilitySubsystem.Evaluation fertility(WorldSimulation world) {
        List<DemographicTransition> proposals = new ArrayList<>();
        SimulationContext probe = new SimulationContext(SimulationTime.of(world.tickCount()), NO_WORLD,
                world.settlements(), world.history(), new SimulationRandom(SEED), world.persons(),
                world.buildings(), world.households(), EndedPairs.restore(world.endedPairs()));
        return FertilitySubsystem.evaluate(new DemographicSeam(probe, proposals::add));
    }
}
