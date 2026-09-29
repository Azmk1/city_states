package com.citystates.simulation.person;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.data.SimulationDataMigrations;
import com.citystates.simulation.demography.DemographicSeam;
import com.citystates.simulation.demography.FertilitySubsystem;
import com.citystates.simulation.demography.MortalitySubsystem;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.settlement.FoodProductionSubsystem;
import com.citystates.simulation.settlement.HouseholdConsumptionSubsystem;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import com.citystates.simulation.settlement.SubsistenceDriftSubsystem;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Pairing V1 composed with the world it runs in, rather than on its own.
 *
 * <p>{@code PairingV1Test} proves the policy; this file proves the three things a rule can only get
 * wrong once it is registered. <b>Cadence</b>: it runs on its annual boundary and on no ordinary
 * window. <b>Side effects</b>: it forms relationships and touches nothing else — no history, no
 * household, no population, no identity. And <b>restart</b>: a world interrupted beside a boundary
 * continues into the same future, because the draws are addressed rather than sequential and the
 * matching order is creation order.
 *
 * <p>The worlds here are <b>genuinely new</b> worlds, produced by the same {@code FreshWorld.begin}
 * the server's startup path calls, so the founders, their recorded ages and biology, their households
 * and their initial pairs are the production ones rather than a fixture's.
 */
class PairingV1CompositionTest {

    private static final long SEED = SimulationData.DEFAULT_SEED;
    private static final long WINDOW_TICKS = PairingV1Policy.WINDOW_TICKS;
    private static final WorldPosition POSITION = WorldPosition.overworld(-64, 96);

    /**
     * How many pairs a founded world begins with: the founding policy's initial relationships, which are
     * initial state rather than anything this rule formed. A run that never exceeded this number never
     * crossed a pairing boundary, and the restart test asserts it did.
     */
    private static final long FOUNDING_PAIRS = 17L;

    private static final WorldView UNREADABLE_WORLD = new WorldView() {

        @Override
        public long worldGameTime() {
            throw new AssertionError("no simulation subsystem may read the Minecraft clock");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("no simulation subsystem may inspect or load a chunk");
        }
    };

    // --- cadence --------------------------------------------------------------------------------------

    @Test
    void theRuleRunsOnItsAnnualBoundaryAndOnNoOrdinaryWindow() {
        WorldSimulation world = freshWorld(List.of(new PairingSubsystem()));
        long founded = links(world);
        long boundary = nextPairingBoundary(world);

        // Every window strictly before the boundary is an ordinary tick for this rule.
        while (world.tickCount() + WINDOW_TICKS < boundary) {
            stepWindow(world);
        }
        assertEquals(founded, links(world),
                "no ordinary window forms anything: the rule is due once a logical year");
        assertEquals(0L, boundary % WINDOW_TICKS,
                "and the annual boundary is on the same grid every window is on");

        stepWindow(world);

        assertEquals(boundary, world.tickCount());
        assertEquals(0L, world.tickCount() % PairingV1Policy.EVALUATION_WINDOW_TICKS,
                "the annual boundary this rule fires on is an exact multiple of its cadence");
        assertEquals(0L, world.tickCount() % WINDOW_TICKS,
                "and it is therefore also a boundary fertility and mortality fire on");
    }

    // --- side effects ---------------------------------------------------------------------------------

    @Test
    void aWindowOfPairsWritesNoHistoryNoPopulationNoHouseholdAndNoIdentity() {
        WorldSimulation world = freshWorld(List.of(new PairingSubsystem()));
        SettlementId settlement = world.settlements().all().get(0).id();
        // A probe identity before the windows: an identity with no birth time is never a candidate, so
        // it changes nothing the rule reads, and the next allocated id tells us whether anything else
        // consumed one.
        long probe = world.createPerson("ProbeBefore", settlement, Optional.empty()).id().value();
        int facts = world.history().size();
        Map<HouseholdId, List<PersonId>> households = householdMembership(world);
        long founded = links(world);

        for (int year = 0; year < 50; year++) {
            stepWindow(world);
        }

        assertTrue(links(world) > founded,
                "fifty annual windows of a founded world must form at least one pair, or this test is"
                        + " not observing the rule it is about");
        assertEquals(facts, world.history().size(),
                "a pair formation is state, not history: no PairFormed, no Marriage and no"
                        + " RelationshipStarted fact exists, and B1.4 owns the question of whether one"
                        + " ever should");
        assertEquals(households, householdMembership(world),
                "pairing moves nobody and creates no household: co-residence is Campaign B's B2");
        assertEquals(world.livingPopulationOf(settlement),
                world.settlements().find(settlement).orElseThrow().population(),
                "a relationship changes no population, and the count is still the living identities");
        assertEquals(probe + 1L, world.createPerson("ProbeAfter", settlement, Optional.empty())
                        .id().value(),
                "a relationship allocates no identity, so the only id consumed is the probe's own");
    }

    @Test
    void aPairFormedAtABoundaryIsVisibleToTheRuleThatReadsPairs() {
        SettlementId settlement = SettlementId.of(1L);
        HouseholdId home = HouseholdId.of(1L);
        Persons persons = Persons.restore(List.of(
                person(1L, settlement, 30L, BiologicalSex.FEMALE),
                person(2L, settlement, 30L, BiologicalSex.MALE)));
        Households households = Households.restore(List.of(new Household(home, settlement,
                List.of(PersonId.of(1L), PersonId.of(2L)), Optional.empty())));
        SimulationRandom random = new SimulationRandom(SEED);

        // The draw is addressed, so the boundary at which this fixture's pair forms can be found
        // without a seed search and without touching the world on the attempts that fail.
        long boundary = PairingV1Policy.EVALUATION_WINDOW_TICKS * 1_200L;
        int attempts = 0;
        while (PairingSubsystem.evaluate(persons, random, boundary).committed() == 0) {
            boundary += PairingV1Policy.EVALUATION_WINDOW_TICKS;
            if (++attempts > 10_000) {
                throw new AssertionError("this fixture's draw never formed a pair");
            }
        }

        // The rule that reads pairs is evaluated at the same boundary, over the same people, and it
        // must see the pair the relationship transaction just committed. This is the coupling the
        // subsystem order exists for.
        List<com.citystates.simulation.demography.DemographicTransition> proposals = new ArrayList<>();
        SimulationContext context = new SimulationContext(SimulationTime.of(boundary), UNREADABLE_WORLD,
                Settlements.empty(), WorldHistory.empty(), random, persons, Buildings.empty(), households);
        FertilitySubsystem.Evaluation fertility =
                FertilitySubsystem.evaluate(new DemographicSeam(context, proposals::add));

        assertEquals(1, fertility.pairs(), "the pair is part of the world the fertility rule reads");
        assertEquals(0, fertility.skippedFor(
                        com.citystates.simulation.demography.FertilityV1Policy.NotEligible
                                .NO_SHARED_HOUSEHOLD),
                "and it is a pair this rule and the household agree about");
    }

    // --- the demographic chain ------------------------------------------------------------------------

    @Test
    void theDemographicChainRunsPairingBeforeFertilityAndMortalityLast() {
        assertTrue(PairingSubsystem.ORDER > HouseholdConsumptionSubsystem.ORDER,
                "pairing is registered after the daily rules, because it reads none of them");
        assertTrue(PairingSubsystem.ORDER < FertilitySubsystem.ORDER,
                "and before fertility, so a pair formed at a shared boundary is a pair fertility can"
                        + " see at that boundary rather than one window later");
        assertTrue(FertilitySubsystem.ORDER < MortalitySubsystem.ORDER,
                "mortality stays last, exactly as Campaign A froze it: its tie-break is a refusal, so"
                        + " it must not run before the births it could refuse");

        List<String> ids = productionComposition().stream().map(Subsystem::id).toList();
        assertEquals(List.of("subsistence-drift", "building-construction", "work-routine",
                        "food-production", "household-consumption", "pairing", "fertility", "mortality"),
                ids,
                "the production composition, in dispatch order: a subsystem added to the server and not"
                        + " to the harnesses, or the other way round, fails here rather than quietly"
                        + " changing what a recorded figure describes");
    }

    // --- restart --------------------------------------------------------------------------------------

    @Test
    void aRestartBesideTheBoundaryContinuesIntoTheSameFuture() {
        // The whole production composition on both sides, not the pairing rule alone: a restart is
        // equivalent for the world or it is not equivalent, and a slice that tested it with one rule
        // registered would be asserting the property of a world the server does not run.
        WorldSimulation uninterrupted = freshWorld(productionComposition());
        while (uninterrupted.tickCount() + WINDOW_TICKS < nextPairingBoundary(uninterrupted)) {
            stepWindow(uninterrupted);
        }

        // The document a save would write, read back through the real load path with the same
        // composition, exactly as a server restart does.
        WorldSimulation reloaded = reload(uninterrupted.captureSnapshot().document());
        assertEquals(uninterrupted.captureSnapshot().document(), reloaded.captureSnapshot().document(),
                "a reload changes nothing at all while the clock stands still");

        // Now both worlds cross the annual boundary, and then another whole year.
        for (int window = 0; window < 13; window++) {
            stepWindow(uninterrupted);
            stepWindow(reloaded);
            assertEquals(uninterrupted.captureSnapshot().document(),
                    reloaded.captureSnapshot().document(),
                    "the same window of logical time must produce the same world after window "
                            + (window + 1) + ": the draws are addressed and the matching order is"
                            + " creation order, which the document carries");
        }
        // The dimensions the request names, each asserted on its own as well as through the document:
        // people record for record (which carries liveness, birth times, parents and pair links),
        // pair links on their own, household membership, settlements, history, and the clock.
        assertEquals(uninterrupted.persons().all(), reloaded.persons().all(),
                "the same people, record for record, after a race across an annual pairing boundary");
        assertEquals(links(uninterrupted), links(reloaded),
                "and the two worlds hold the same pairs, so the restart cost the run nothing");
        assertEquals(householdMembership(uninterrupted), householdMembership(reloaded),
                "the same households with the same members in the same order, so pairing moved nobody");
        assertEquals(uninterrupted.settlements().all(), reloaded.settlements().all(),
                "the same settlements, count and population field included");
        assertEquals(uninterrupted.history().all(), reloaded.history().all(),
                "the same history, fact for fact, appended in the same order");
        assertEquals(uninterrupted.tickCount(), reloaded.tickCount(), "and the same clock");
        assertTrue(links(uninterrupted) > FOUNDING_PAIRS,
                "the run really did cross an annual pairing boundary and form pairs beyond the"
                        + " founding ones, or this test would be asserting the restart of a world nothing"
                        + " had happened to");
    }

    // --- fixtures -------------------------------------------------------------------------------------

    private static List<Subsystem> productionComposition() {
        return List.of(new SubsistenceDriftSubsystem(), new ConstructionSubsystem(),
                new WorkRoutineSubsystem(), new FoodProductionSubsystem(),
                new HouseholdConsumptionSubsystem(), new PairingSubsystem(), new FertilitySubsystem(),
                new MortalitySubsystem());
    }

    private static WorldSimulation freshWorld(List<Subsystem> composition) {
        SimulationContext context = new SimulationContext(SimulationTime.ZERO, UNREADABLE_WORLD,
                Settlements.empty(), WorldHistory.empty(), new SimulationRandom(SEED), Persons.empty(),
                Buildings.empty(), Households.empty());
        WorldSimulation world = new WorldSimulation(context, composition);
        FreshWorld.begin(world, POSITION);
        return world;
    }

    private static WorldSimulation reload(SimulationData document) {
        SimulationData migrated = SimulationDataMigrations.migrate(document);
        SimulationContext context = new SimulationContext(SimulationTime.of(migrated.tick()),
                UNREADABLE_WORLD, Settlements.restore(migrated.settlements()),
                WorldHistory.restore(migrated.history()), new SimulationRandom(migrated.seed()),
                Persons.restore(migrated.people()), Buildings.restore(migrated.buildings()),
                Households.restore(migrated.households()),
                EndedPairs.restore(migrated.endedPairs()));
        return new WorldSimulation(context, productionComposition());
    }

    /** The server's own clock reaching the next window boundary, without ticking it 720,000 times. */
    private static void stepWindow(WorldSimulation world) {
        world.restoreTick(world.tickCount() + WINDOW_TICKS - 1L);
        world.tick();
    }

    private static long nextPairingBoundary(WorldSimulation world) {
        long cadence = PairingV1Policy.EVALUATION_WINDOW_TICKS;
        return (world.tickCount() / cadence + 1L) * cadence;
    }

    /** Canonical links, which is one per pair: the link lives on the lower id and nowhere else. */
    private static long links(WorldSimulation world) {
        return world.persons().all().stream()
                .filter(person -> person.canonicalSpouse().isPresent())
                .count();
    }

    private static Map<HouseholdId, List<PersonId>> householdMembership(WorldSimulation world) {
        Map<HouseholdId, List<PersonId>> membership = new LinkedHashMap<>();
        for (Household household : world.households().all()) {
            membership.put(household.id(), List.copyOf(household.members()));
        }
        return membership;
    }

    private static Person person(long id, SettlementId settlement, long ageYears,
            BiologicalSex sex) {
        long boundary = PairingV1Policy.EVALUATION_WINDOW_TICKS * 1_200L;
        return new Person(PersonId.of(id), Optional.of("P" + id), settlement, true, 0L, false, List.of(),
                Optional.empty(),
                Optional.of(SimulationTime.of(boundary - ageYears * HumanTime.TICKS_PER_YEAR)),
                PersonLocation.atSettlement(), Occupation.UNASSIGNED, Optional.of(sex));
    }

}
