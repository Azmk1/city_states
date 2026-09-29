package com.citystates.simulation.person;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.FreshWorld;
import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.Subsystem;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.building.ConstructionSubsystem;
import com.citystates.simulation.demography.FertilitySubsystem;
import com.citystates.simulation.demography.MortalitySubsystem;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.person.PairingV1Policy.NotEligible;
import com.citystates.simulation.person.RelationshipLifecycleResearch.EndedPair;
import com.citystates.simulation.person.RelationshipLifecycleResearch.EndedPairs;
import com.citystates.simulation.person.RelationshipLifecycleResearch.Migration;
import com.citystates.simulation.person.RelationshipLifecycleResearch.Projection;
import com.citystates.simulation.settlement.FoodProductionSubsystem;
import com.citystates.simulation.settlement.HouseholdConsumptionSubsystem;
import com.citystates.simulation.settlement.Settlements;
import com.citystates.simulation.settlement.SubsistenceDriftSubsystem;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

/**
 * What must stay true about a relationship lifecycle, asserted on the research model rather than
 * assumed by it.
 *
 * <p><b>These are the falsification targets, written down as tests.</b> A relationship lifecycle is the
 * first change in this project that can make a canonical fact stop being true without anyone
 * contradicting it, so the shapes that would be wrong in a quiet way are the ones worth pinning: a
 * migrated save that invents a time, a pair recorded twice because it is symmetric, an ended pair that
 * becomes an ancestry edge, a projection that gives one person two chances in a window, and — the one
 * everything else exists for — a widow who is freed by the representation and not by a change to the
 * rule.
 *
 * <p><b>It lives in the performance source set because the model does.</b>
 * {@link RelationshipLifecycleResearch} is research: nothing in {@code src/main} mentions it, the
 * correctness build does not compile against it, and its assertions run where its measurements do.
 * The day a production operation ends a pair, these become correctness tests in {@code src/test} and
 * this file moves with them.
 */
class RelationshipLifecycleResearchTest {

    private static final WorldPosition POSITION = WorldPosition.overworld(-64, 96);

    /**
     * The clock the fixture's ages are stated against.
     *
     * <p>Its own document tick is a document tick, not an age anchor: the demographic mixture reaches
     * eighty years, and eighty years is 700,800,000 ticks, so an anchor of twenty million would date an
     * elder before the epoch. A billion ticks is a hundred and fourteen years, which holds every bucket.
     */
    private static final long ANCHOR_TICK = 1_000_000_000L;

    private static final WorldView NO_WORLD = new WorldView() {

        @Override
        public long worldGameTime() {
            throw new AssertionError("the simulation core must not read the Minecraft clock");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("the simulation core must not inspect or load chunks");
        }
    };

    /**
     * The payoff, and the whole reason the representation is the thing that changes: a widow is
     * refused by the rule today and accepted by the same rule with the ended link cleared, with
     * <b>no policy edit anywhere</b>.
     *
     * <p>The world is an ordinary founded one, so the pair is established by the canonical transaction
     * and the death by the canonical death transaction — the same operations a server runs. Nothing
     * here touches a person's fields directly except the one clear a committed end would perform, and
     * that is done on a copy through {@code Persons.restore} precisely so the research model cannot be
     * mistaken for a production mutation.
     */
    @Test
    void theSameRuleAcceptsAWidowOnceTheEndedLinkIsGone() {
        WorldSimulation world = freshWorld(1L);
        List<PersonId> adults = unpairedAdults(world, 3);
        PersonId first = adults.get(0);
        PersonId second = adults.get(1);
        PersonId stranger = adults.get(2);
        world.establishSpouse(first, second);
        assertTrue(world.recordLogicalDeath(second), "the partner must have been alive");

        Person survivor = world.persons().find(first).orElseThrow();
        Person third = world.persons().find(stranger).orElseThrow();
        assertFalse(PairingV1Policy.available(survivor, world.persons(), world.tickCount()),
                "a survivor whose spouse has died must not be available under the current ontology");
        assertEquals(Optional.of(NotEligible.ALREADY_PAIRED),
                PairingV1Policy.whyNotEligible(survivor, third, world.persons(), world.tickCount()),
                "the refusal is the pair clause and not an age, a settlement or a biology");
        assertTrue(RelationshipLifecycleResearch.pairHasEnded(survivor, world.persons()));
        assertTrue(RelationshipLifecycleResearch.availableUnderLifecycle(survivor, world.persons(),
                world.tickCount()), "the same person is available once the ended link is gone");

        // The state a committed end would leave: the record no longer holds the link, and nothing else
        // about the survivor changed.
        List<Person> cleared = new ArrayList<>(world.persons().size());
        for (Person person : world.persons().all()) {
            boolean namesADeadPartner = person.canonicalSpouse()
                    .flatMap(world.persons()::find)
                    .filter(stored -> !stored.alive())
                    .isPresent();
            cleared.add(namesADeadPartner
                    ? RelationshipLifecycleResearch.withoutCurrentPair(person)
                    : person);
        }
        Persons after = Persons.restore(cleared);
        Person survivorAfter = after.find(first).orElseThrow();
        assertEquals(survivor.parents(), survivorAfter.parents());
        assertEquals(survivor.settlementId(), survivorAfter.settlementId());
        assertEquals(survivor.birthAt(), survivorAfter.birthAt());
        assertTrue(after.spouseOf(first).isEmpty(), "an ended pair leaves no current link");
        assertTrue(PairingV1Policy.available(survivorAfter, after, world.tickCount()),
                "the registered rule's own availability test now answers yes, with no policy change");
    }

    /**
     * The lifecycle predicate is production's own predicate with <b>one</b> clause reinterpreted, and
     * this asserts it: over a world where nobody holds a link the two agree exactly, and where somebody
     * does, the reinterpretation can only ever <i>add</i> eligibility for an endpoint whose link names a
     * dead partner.
     */
    @Test
    void theProjectedPredicateIsProductionWithOneClauseReinterpreted() {
        // The fixture's own demographic mixture, whose ages are measured back from this tick: an
        // unaged fixture dates everybody at their id, so every one of them would be a child here and
        // the sample would be a test of the age clause rather than of the pair predicate.
        long boundaryTick = ANCHOR_TICK;
        Persons persons = Persons.restore(
                IdentityScaleFixture.demographic(10_000, boundaryTick).people());
        List<Person> sample = new ArrayList<>(persons.all());
        int checked = 0;
        for (int index = 0; index + 1 < sample.size(); index++) {
            Person first = sample.get(index);
            Person second = sample.get(index + 1);
            if (first.canonicalSpouse().isPresent() || second.canonicalSpouse().isPresent()) {
                continue;
            }
            boolean production = PairingV1Policy.whyNotEligible(first, second, persons, boundaryTick)
                    .isEmpty();
            boolean projected = RelationshipLifecycleResearch.eligibleUnderLifecycle(first, second,
                    persons, boundaryTick);
            assertEquals(production, projected,
                    "with no link involved the two predicates must be the same predicate");
            checked++;
        }
        assertTrue(checked > 1_000, "the sample must be large enough to mean anything: " + checked);

        // And with a link involved, the only difference is the clause that was reinterpreted: an owner
        // whose partner has died is refused by production and admitted by the projection, while an
        // owner whose partner is alive is refused by both.
        List<Person> raw = IdentityScaleFixture.demographic(1_000, boundaryTick).people();
        Person owner = raw.stream()
                .filter(person -> person.canonicalSpouse().isPresent() && person.alive()
                        && PairingV1Policy.completedYearsAt(person, boundaryTick)
                                .stream().anyMatch(age ->
                                        age >= PairingV1Policy.MINIMUM_PAIRING_AGE_YEARS))
                .findFirst().orElseThrow();
        Persons liveLive = Persons.restore(raw);
        assertFalse(RelationshipLifecycleResearch.availableUnderLifecycle(
                liveLive.find(owner.id()).orElseThrow(), liveLive, boundaryTick),
                "an owner whose partner is alive is unavailable in both worlds");

        PersonId deadPartner = owner.canonicalSpouse().orElseThrow();
        List<Person> bereaved = new ArrayList<>(raw.size());
        for (Person person : raw) {
            bereaved.add(person.id().equals(deadPartner) ? person.die() : person);
        }
        Persons withLinks = Persons.restore(bereaved);
        Person widow = withLinks.find(owner.id()).orElseThrow();
        Person other = withLinks.all().stream()
                .filter(person -> person.alive() && !person.id().equals(widow.id())
                        && person.settlementId().equals(widow.settlementId()))
                .findFirst().orElseThrow();
        assertEquals(Optional.of(NotEligible.ALREADY_PAIRED),
                PairingV1Policy.whyNotEligible(widow, other, withLinks, boundaryTick),
                "the production predicate refuses a pair that is already canonical");
        assertFalse(PairingV1Policy.available(widow, withLinks, boundaryTick));
        assertTrue(RelationshipLifecycleResearch.availableUnderLifecycle(widow, withLinks, boundaryTick),
                "and the projected one admits the same person only because the projection clears links");
    }

    /** An ended pair is one canonical record: oriented, unique, and readable from either endpoint. */
    @Test
    void anEndedRecordIsCanonicalUniqueAndSymmetric() {
        PersonId low = PersonId.of(10L);
        PersonId high = PersonId.of(20L);
        EndedPair stated = new EndedPair(high, low, Optional.empty());
        assertEquals(low, stated.first(), "the lower id is first however the caller stated it");
        assertEquals(high, stated.second());
        assertThrows(IllegalArgumentException.class,
                () -> new EndedPair(low, low, Optional.empty()),
                "a pair of one person is a defect, not an ended relationship");

        EndedPairs store = new EndedPairs();
        store.record(high, low, Optional.of(SimulationTime.of(1_000L)));
        store.validate();
        assertEquals(1, store.size());
        assertEquals(1, store.involving(low).size());
        assertEquals(1, store.involving(high).size());
        assertEquals(Optional.of(high), store.involving(low).get(0).otherThan(low));
        assertEquals(Optional.of(low), store.involving(high).get(0).otherThan(high));
        assertEquals(0L, store.undated(), "a witnessed end carries the tick it was witnessed at");

        // A second record of the same pair is a defect the store refuses — but by the whole-store
        // check rather than by a scan before every append: the append path is O(1), and a measurement
        // showed a scanning guard making it quadratic (5.6 us per end at a hundred, 26.9 at a thousand).
        store.record(low, high, Optional.empty());
        assertEquals(2, store.size(), "the append itself must not pay a scan to refuse this");
        assertThrows(IllegalArgumentException.class, store::validate,
                "the same pair is one record, not two; a re-recorded pair is a caller defect");
    }

    /**
     * The migration leaves what is still current exactly as it is, archives what a dead endpoint has
     * ended, and <b>dates nothing</b>: a save holds no relationship time, so the model says it does not
     * know rather than picking the current tick.
     */
    @Test
    void theMigrationLeavesWhatIsCurrentAndInventsNoTime() {
        List<Person> people = IdentityScaleFixture.detailed(10_000, 0L).people();
        long liveLive = 0L;
        long withDeadEndpoint = 0L;
        for (Person person : people) {
            if (person.canonicalSpouse().isEmpty()) {
                continue;
            }
            Person partner = find(people, person.canonicalSpouse().orElseThrow());
            if (person.alive() && partner.alive()) {
                liveLive++;
            } else {
                withDeadEndpoint++;
            }
        }
        assertTrue(liveLive > 0L, "the fixture must hold current pairs");
        List<Person> before = List.copyOf(people);
        Migration migration = RelationshipLifecycleResearch.migrate(people);
        assertEquals(before, people, "a migration reads the people and writes none of them");
        assertEquals(liveLive, migration.current(),
                "a link whose two endpoints are alive is left exactly as it is");
        assertEquals(withDeadEndpoint, migration.cleared(),
                "every link with a dead endpoint is archived, and none is left current");
        assertEquals(migration.cleared(), migration.undated(),
                "the migration witnessed no end, so it dates none");
        for (EndedPair record : migration.records()) {
            Person first = find(people, record.first());
            Person second = find(people, record.second());
            assertTrue(!first.alive() || !second.alive(),
                    "an archived pair must be one the model can no longer call current");
            assertTrue(record.endedAt().isEmpty(), "no end tick may be invented");
            assertTrue(record.first().value() < record.second().value(),
                    "an archived record is canonically oriented");
        }
    }

    /** A projected window gives nobody two chances, which is what keeps a pair's address unique. */
    @Test
    void aProjectedWindowGivesNobodyTwoChances() {
        WorldSimulation world = freshWorld(3L);
        // A founded world's clock is already at its own positive epoch, and every founder is dated
        // before it; a boundary of zero would be a boundary no stored birth precedes.
        long tick = world.tickCount();
        Projection projection = RelationshipLifecycleResearch.project(world.persons(), world.households(),
                new SimulationRandom(3L), tick, PairingV1Policy.PAIRING_HAZARD_NUMERATOR);
        assertEquals(2 * projection.draws(), projection.drawnEndpoints(),
                "a person drawn once in a window cannot be drawn again in it");
        assertTrue(projection.visited() >= world.persons().size() - 1,
                "the projection walks the living, and this world's founders are all alive");
    }

    /**
     * An ended pair is a relationship and not a lineage: recording one changes no ancestry answer, so a
     * "was married to" edge can never become an incest inference.
     */
    @Test
    void anEndedPairIsNotAnAncestryEdge() {
        Persons persons = Persons.restore(IdentityScaleFixture.detailed(1_000, 0L).people());
        Person first = persons.all().get(3);
        Person second = persons.all().get(7);
        boolean before = PairingV1Policy.knownKin(first, second, persons);
        EndedPairs store = new EndedPairs();
        store.record(first.id(), second.id(), Optional.empty());
        assertEquals(before, PairingV1Policy.knownKin(first, second, persons),
                "an ended pair must not enter the ancestor walk");
        assertEquals(1, store.size());
    }

    /**
     * The first {@code count} living, unpaired adults of a founded world, in creation order.
     *
     * <p>Unpaired because the founding policy pairs most of its reproductive-age people, and this test
     * needs two people it may actually pair: an already-paired founder is refused by the canonical
     * transaction, which is a fact about the founding plan rather than about this slice.
     */
    private static List<PersonId> unpairedAdults(WorldSimulation world, int count) {
        List<PersonId> adults = new ArrayList<>(count);
        for (Person person : world.persons().all()) {
            if (adults.size() == count) {
                break;
            }
            OptionalLong age = PairingV1Policy.completedYearsAt(person, world.tickCount());
            if (person.alive() && world.spouseOf(person.id()).isEmpty() && age.isPresent()
                    && age.getAsLong() >= PairingV1Policy.MINIMUM_PAIRING_AGE_YEARS) {
                adults.add(person.id());
            }
        }
        assertEquals(count, adults.size(), "a founded world must hold this many unpaired adults");
        return adults;
    }

    private static Person find(List<Person> people, PersonId id) {
        for (Person person : people) {
            if (person.id().equals(id)) {
                return person;
            }
        }
        throw new IllegalArgumentException("no person " + id.value());
    }

    /** A genuinely new world's beginning, on the composition a server runs. */
    private static WorldSimulation freshWorld(long seed) {
        SimulationContext context = new SimulationContext(SimulationTime.ZERO, NO_WORLD,
                Settlements.empty(), WorldHistory.empty(), new SimulationRandom(seed), Persons.empty(),
                Buildings.empty(), Households.empty());
        List<Subsystem> composition = List.of(new SubsistenceDriftSubsystem(),
                new ConstructionSubsystem(), new WorkRoutineSubsystem(), new FoodProductionSubsystem(),
                new HouseholdConsumptionSubsystem(), new PairingSubsystem(), new FertilitySubsystem(),
                new MortalitySubsystem());
        WorldSimulation world = new WorldSimulation(context, composition);
        FreshWorld.begin(world, POSITION);
        return world;
    }
}
