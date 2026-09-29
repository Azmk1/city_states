package com.citystates.simulation.founding;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
import com.citystates.simulation.demography.FertilityV1Policy;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.person.BiologicalSex;
import com.citystates.simulation.person.HumanTime;
import com.citystates.simulation.person.Occupation;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.person.Persons;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * What a genuinely new world holds the moment it begins, and what it holds if the beginning is
 * interrupted.
 *
 * <p>This is where A6.3's substrate and A6.4's population meet, so it asserts the things neither could
 * assert alone: that the settlement and the people are one unit rather than two states a durable world
 * can be left between; that every founder is dated, so the unknown-age mortality fallback carries none
 * of them; that the world begins with candidates the frozen demographic rules can actually use, asked
 * of the rules themselves; and that a refused founding leaves a world that retries into exactly the
 * world an uninterrupted beginning produces.
 */
class FreshWorldFoundingTest {

    private static final WorldPosition POSITION = WorldPosition.overworld(37, -12);

    private static final WorldView NO_WORLD = new WorldView() {
        @Override
        public long worldGameTime() {
            throw new AssertionError("a fresh world must not read the Minecraft clock");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("a fresh world must not inspect or load chunks");
        }
    };

    @Test
    void aGenuinelyNewWorldBeginsWithOneSettlementAndItsFoundersInOneOperation() {
        WorldSimulation world = emptyWorld();
        FreshWorld.Beginning beginning = FreshWorld.begin(world, POSITION);

        // The settlement is the ordinary allocator's first identity, unnamed, and it does not exist
        // because a name was chosen for it.
        assertEquals(SettlementId.of(1L), beginning.settlement().id());
        assertTrue(beginning.settlement().name().isEmpty());
        assertEquals(POSITION, beginning.settlement().location());
        assertEquals(FreshWorld.EPOCH_TICKS, beginning.settlement().foundedAt().tick());
        assertEquals(FreshWorld.EPOCH_TICKS, world.tickCount());

        // The population is exactly the plan, and every one of them belongs to the settlement that was
        // created for them — the two halves are one state, not two.
        assertEquals(FoundingPolicy.FOUNDER_COUNT, beginning.founders().size());
        assertEquals(FoundingPolicy.FOUNDER_COUNT, world.persons().all().size());
        assertEquals(FoundingPolicy.FOUNDER_COUNT,
                world.livingPopulationOf(beginning.settlement().id()));
        for (Person founder : beginning.founders()) {
            assertEquals(beginning.settlement().id(), founder.settlementId());
            assertTrue(founder.alive());
            assertTrue(founder.name().isEmpty(), "no founder is ever named");
            assertTrue(founder.parents().isEmpty(),
                    "a founder's parentage is unknown, which is not the same as having none");
            assertEquals(Occupation.UNASSIGNED, founder.occupation());
        }
    }

    @Test
    void everyFounderIsDatedSoTheUnknownAgeFallbackCarriesNoneOfThem() {
        WorldSimulation world = emptyWorld();
        FreshWorld.begin(world, POSITION);

        long dated = 0L;
        for (Person person : world.persons().all()) {
            if (person.birthAt().isPresent()) {
                dated++;
            }
        }
        assertEquals(FoundingPolicy.FOUNDER_COUNT, dated,
                "every founder carries a birth time, so no founder is an unknown-age identity");

        // And the birth times are the epoch's, not the clock's: a founder predates the record.
        for (Person person : world.persons().all()) {
            assertTrue(person.birthAt().orElseThrow().tick() <= FreshWorld.EPOCH_TICKS);
            assertTrue(person.birthAt().orElseThrow().tick() >= 0L);
        }
    }

    @Test
    void theWorldBeginsWithCandidatesTheFrozenRulesCanActuallyUse() {
        WorldSimulation world = emptyWorld();
        Settlement settlement = FreshWorld.begin(world, POSITION).settlement();
        List<Person> everyone = world.persons().all();

        long children = 0L;
        long reproductive = 0L;
        long older = 0L;
        for (Person person : everyone) {
            long age = ageOf(world.tickCount(), person);
            if (age < FertilityV1Policy.MINIMUM_FERTILE_AGE_YEARS) {
                children++;
            }
            if (age >= FertilityV1Policy.MINIMUM_FERTILE_AGE_YEARS
                    && age < FertilityV1Policy.MAXIMUM_FERTILE_AGE_YEARS) {
                reproductive++;
            }
            if (age >= 60L) {
                older++;
            }
        }
        assertTrue(children > 0L, "a world of adults is not the shape this policy states");
        assertTrue(reproductive > 0L);
        assertTrue(older > 0L, "mortality needs dated people old enough to be at risk");

        // The number that must not be zero, asked of the predicate rather than restated: a founded
        // world with no eligible pair is a world the demographic loop cannot start in. Getting this
        // wrong is exactly the A6.1 harness failure — a pair split across two households is inert, and
        // a counter that read the canonical link off the wrong endpoint reports zero for a population
        // that is demonstrably conceiving.
        long eligible = 0L;
        long shared = 0L;
        for (Person owner : everyone) {
            Optional<PersonId> spouse = owner.canonicalSpouse();
            if (spouse.isEmpty()) {
                continue;
            }
            Person partner = world.persons().find(spouse.orElseThrow()).orElseThrow();
            Optional<HouseholdId> sharedHousehold = sharedHousehold(world, owner, partner);
            if (sharedHousehold.isPresent()) {
                shared++;
            }
            if (FertilityV1Policy.whyNotEligible(world.tickCount(), owner, partner, sharedHousehold,
                    OptionalLong.empty()).isEmpty()) {
                eligible++;
            }
        }
        assertEquals(reproductive * FoundingPolicy.PAIRED_PERCENT / 100 / 2, shared,
                "the paired share is the stated fraction of the people inside the fertility window,"
                        + " and every one of those pairs must share a household or fertility refuses"
                        + " it");
        assertEquals(shared, eligible,
                "every founding pair must be eligible at the very first window");
        assertTrue(eligible > 0L);

        // Households cover the population exactly once, and membership is co-residence only.
        Set<PersonId> housed = new HashSet<>();
        for (Household household : world.households().all()) {
            assertEquals(settlement.id(), household.settlementId());
            for (PersonId member : household.members()) {
                assertTrue(housed.add(member), "a person cannot live in two households");
            }
        }
        assertEquals(FoundingPolicy.FOUNDER_COUNT, housed.size());
    }

    @Test
    void aFoundedWorldRecordsNoHistoryAtAll() {
        WorldSimulation world = emptyWorld();
        FreshWorld.begin(world, POSITION);

        assertTrue(world.history().isEmpty(),
                "initial state is not an event: no SettlementFounded, no PersonBorn, no marker");
        assertEquals(0, world.history().size());
    }

    @Test
    void theOperationRefusesAWorldThatHasAlreadyBegun() {
        WorldSimulation begun = emptyWorld();
        FreshWorld.begin(begun, POSITION);
        assertThrows(IllegalStateException.class, () -> FreshWorld.begin(begun, POSITION));

        // A world holding a settlement and nobody is not a fresh world either: it is the durable
        // intermediate state this operation exists to make impossible, and it is refused rather than
        // populated by whoever boots next.
        WorldSimulation settlementOnly = emptyWorld();
        FreshWorld.bootstrap(settlementOnly, POSITION);
        assertThrows(IllegalStateException.class, () -> FreshWorld.begin(settlementOnly, POSITION));

        // A world with no document is still not fresh once its clock has moved, because that clock is
        // a world that has been simulated and lost its file.
        WorldSimulation movedClock = emptyWorld();
        movedClock.restoreTick(FreshWorld.EPOCH_TICKS);
        assertThrows(IllegalStateException.class, () -> FreshWorld.begin(movedClock, POSITION));
    }

    @Test
    void anInterruptedBeginningRetriesIntoTheIdenticalWorld() {
        // The interruption this models is the one the save boundary cannot: the session establishes the
        // epoch and the settlement, the founding commit is refused, and nothing has been recorded — so
        // the next boot runs the whole operation again rather than continuing a half-built world.
        WorldSimulation interrupted = emptyWorld();
        Settlement host = FreshWorld.bootstrap(interrupted, POSITION);
        assertThrows(IllegalArgumentException.class,
                () -> interrupted.commitFounding(impossiblePlan(host, interrupted)));
        assertEquals(0, interrupted.persons().all().size(), "a refused founding commits nobody");
        assertEquals(0, interrupted.households().all().size());
        assertTrue(interrupted.history().isEmpty());
        assertEquals(1, interrupted.settlements().all().size(),
                "the bootstrap half is in memory and nowhere else, which is why the retry is safe");

        WorldSimulation retried = emptyWorld();
        Settlement retriedHost = FreshWorld.bootstrap(retried, POSITION);
        retried.commitFounding(FoundingPolicy.plan(retriedHost.id(), FreshWorld.epoch()));

        WorldSimulation uninterrupted = emptyWorld();
        FreshWorld.begin(uninterrupted, POSITION);

        assertEquals(uninterrupted.persons().all(), retried.persons().all(),
                "the retry must produce the identical people, not a second beginning");
        assertEquals(householdShape(uninterrupted), householdShape(retried));
        assertEquals(uninterrupted.settlements().all(), retried.settlements().all());
    }

    @Test
    void aWorldThatHasBeenRecordedIsNeverFreshHoweverEmptyItIs() {
        // The law A6.3 established, restated here because A6.4 is what now runs on the answer: an
        // existing document means this world has begun and no later boot may populate it.
        assertFalse(FreshWorld.isGenuinelyNew(true, SimulationData.fresh()));

        WorldSimulation world = emptyWorld();
        FreshWorld.begin(world, POSITION);
        SimulationData asSaved = new SimulationData(SimulationData.CURRENT_VERSION, world.tickCount(),
                SimulationData.DEFAULT_SEED, world.settlements().all(), world.persons().all(),
                world.buildings().all(), world.households().all(), world.history().all(),
                world.endedPairs());
        assertFalse(FreshWorld.isGenuinelyNew(true, asSaved),
                "a founded world with a document must never be founded a second time");
    }

    // --- helpers ---------------------------------------------------------------------------------------

    /** The world a startup path builds before anything is written: empty, at the origin, no document. */
    private static WorldSimulation emptyWorld() {
        SimulationContext context = new SimulationContext(SimulationTime.ZERO, NO_WORLD,
                Settlements.empty(), WorldHistory.empty(),
                new SimulationRandom(SimulationData.DEFAULT_SEED), Persons.empty(), Buildings.empty(),
                Households.empty());
        return new WorldSimulation(context, List.of());
    }

    /**
     * A plan this world cannot accept: a founder dated after the clock.
     *
     * <p>It is the smallest possible refusal and it is a domain refusal rather than a construction
     * one — the record is well formed and the transaction is what rejects it, which is the shape the
     * save boundary has to survive.
     */
    private static Founding impossiblePlan(Settlement host, WorldSimulation world) {
        Persons.Founder founder = new Persons.Founder(Optional.empty(), host.id(),
                SimulationTime.of(world.tickCount() + 1L), Optional.of(BiologicalSex.MALE));
        return new Founding(List.of(founder),
                List.of(new FoundingHousehold(host.id(),
                        List.of(new Persons.FounderRef(0)))),
                List.of());
    }

    private static Optional<HouseholdId> sharedHousehold(WorldSimulation world, Person first,
            Person second) {
        Optional<Household> homeA = world.households().householdOf(first.id());
        Optional<Household> homeB = world.households().householdOf(second.id());
        return homeA.filter(home -> homeB.map(Household::id).filter(home.id()::equals).isPresent())
                .map(Household::id);
    }

    private static List<String> householdShape(WorldSimulation world) {
        return world.households().all().stream()
                .map(household -> household.settlementId().value() + ":"
                        + household.members().stream().map(member -> member.value()).toList())
                .toList();
    }

    /** The completed age the production rules read, from the stored birth time and nothing else. */
    private static long ageOf(long tick, Person person) {
        return person.birthAt().map(birth -> HumanTime.yearsLived(tick - birth.tick())).orElse(-1L);
    }
}
