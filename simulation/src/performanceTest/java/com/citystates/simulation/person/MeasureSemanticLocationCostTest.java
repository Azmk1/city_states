package com.citystates.simulation.person;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.building.Building;
import com.citystates.simulation.building.BuildingProjection;
import com.citystates.simulation.building.BuildingType;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.building.Construction;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import com.citystates.simulation.person.PersonId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Prints machine observations only; no hardware-specific threshold is asserted. */
class MeasureSemanticLocationCostTest {

    private static final SettlementId AQUILEIA = SettlementId.of(1L);
    private static final WorldPosition SETTLEMENT_ANCHOR = WorldPosition.overworld(16, 16);
    private static final WorldPosition HOME_ANCHOR = WorldPosition.overworld(96, 112);
    private static final int ROUNDS = 5;
    private static final int LOOKUPS = 100_000;
    private static final long SEED = 0x51ECA710L;
    private static final List<PlayerProbe> INTEREST_PLAYERS = interestPlayers();
    private static final com.sun.management.ThreadMXBean ALLOCATIONS = allocationBean();
    private static final WorldView NO_WORLD = new WorldView() {
        @Override
        public long worldGameTime() {
            throw new AssertionError("location measurement must not read game time");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("location measurement must not inspect or load chunks");
        }
    };

    @Test
    void measureSemanticLocationAtRepresentativeWorldSizes() {
        for (int size : List.of(1_000, 10_000, 100_000)) {
            Fixture fixture = fixture(size);
            WorldSimulation simulation = fixture.simulation();
            PersonId locationTarget = PersonId.of(size);
            PersonId homeTarget = PersonId.of((size / 10L - 1L) * 10L + 1L);

            simulation.locationOf(locationTarget).orElseThrow();
            simulation.materializationAnchor(homeTarget).orElseThrow();
            lookupLocation(simulation, locationTarget);
            resolveHome(simulation, homeTarget);
            scanLegacyInterest(simulation);
            scanSemanticInterest(simulation);
            save(simulation);

            long locationNanos = Long.MAX_VALUE;
            for (int round = 0; round < ROUNDS; round++) {
                long checksum = 0L;
                long start = System.nanoTime();
                for (int i = 0; i < LOOKUPS; i++) {
                    checksum += simulation.persons().find(locationTarget).orElseThrow().location().hashCode();
                }
                long elapsed = System.nanoTime() - start;
                assertEquals(PersonLocation.atSettlement().hashCode() * (long) LOOKUPS, checksum);
                locationNanos = Math.min(locationNanos, elapsed);
            }

            long homeNanos = Long.MAX_VALUE;
            for (int round = 0; round < ROUNDS; round++) {
                long checksum = 0L;
                long start = System.nanoTime();
                Person homePerson = simulation.persons().find(homeTarget).orElseThrow();
                for (int i = 0; i < LOOKUPS; i++) {
                    checksum += simulation.materializationAnchor(homePerson).orElseThrow().hashCode();
                }
                long elapsed = System.nanoTime() - start;
                assertEquals(HOME_ANCHOR.hashCode() * (long) LOOKUPS, checksum);
                homeNanos = Math.min(homeNanos, elapsed);
            }

            long legacyInterestNanos = Long.MAX_VALUE;
            long semanticInterestNanos = Long.MAX_VALUE;
            for (int round = 0; round < ROUNDS; round++) {
                long start = System.nanoTime();
                int legacyAcquisitions = scanLegacyInterest(simulation);
                long elapsed = System.nanoTime() - start;
                assertEquals(0, legacyAcquisitions);
                legacyInterestNanos = Math.min(legacyInterestNanos, elapsed);

                start = System.nanoTime();
                int semanticAcquisitions = scanSemanticInterest(simulation);
                elapsed = System.nanoTime() - start;
                assertEquals(0, semanticAcquisitions);
                semanticInterestNanos = Math.min(semanticInterestNanos, elapsed);
            }

            SimulationData data = save(simulation);
            long validateNanos = Long.MAX_VALUE;
            long validateAlloc = -1L;
            long restoreNanos = Long.MAX_VALUE;
            long restoreAlloc = -1L;
            for (int round = 0; round < ROUNDS; round++) {
                long beforeValidateAlloc = allocatedBytes();
                long validateStart = System.nanoTime();
                new SimulationData(SimulationData.CURRENT_VERSION, data.tick(), data.seed(),
                        data.settlements(), data.people(), data.buildings(), data.households(), data.history());
                long validateElapsed = System.nanoTime() - validateStart;
                long validationAllocation = allocatedSince(beforeValidateAlloc);
                if (validateElapsed < validateNanos) {
                    validateNanos = validateElapsed;
                    validateAlloc = validationAllocation;
                }

                long beforeAlloc = allocatedBytes();
                long restoreStart = System.nanoTime();
                Persons people = Persons.restore(data.people());
                Households households = Households.restore(data.households());
                Buildings buildings = Buildings.restore(data.buildings());
                Settlements settlements = Settlements.restore(data.settlements());
                WorldHistory history = WorldHistory.restore(data.history());
                long elapsed = System.nanoTime() - restoreStart;
                long allocation = allocatedSince(beforeAlloc);
                if (elapsed < restoreNanos) {
                    restoreNanos = elapsed;
                    restoreAlloc = allocation;
                }
                assertEquals(size, people.size());
                assertEquals(PersonLocation.atHome(HouseholdId.of(size / 10L)),
                        people.locationOf(homeTarget).orElseThrow(),
                        "the home location survives the abstract restore path");
                assertEquals(HOME_ANCHOR, simulation.materializationAnchor(
                        people.find(homeTarget).orElseThrow()).orElseThrow());
                assertEquals(size / 10, households.size());
                assertEquals(size / 10, buildings.size());
                assertEquals(1, settlements.size());
                assertTrue(history.isEmpty());
            }

            assertEquals(PersonLocation.atSettlement(),
                    simulation.locationOf(locationTarget).orElseThrow());
            assertEquals(HOME_ANCHOR, simulation.materializationAnchor(homeTarget).orElseThrow());
            System.out.printf("semantic-location n=%d lookup=%.1fns atHomeResolve=%.1fns "
                            + "legacyInterestScan=%.3fms semanticInterestScan=%.3fms "
                            + "saveValidate=%.3fms saveAlloc=%s restore=%.3fms restoreAlloc=%s%n",
                    size, locationNanos / (double) LOOKUPS, homeNanos / (double) LOOKUPS,
                    legacyInterestNanos / 1_000_000.0, semanticInterestNanos / 1_000_000.0,
                    validateNanos / 1_000_000.0, mebibytes(validateAlloc),
                    restoreNanos / 1_000_000.0, mebibytes(restoreAlloc));
        }
    }

    private static void lookupLocation(WorldSimulation simulation, PersonId id) {
        for (int i = 0; i < 10; i++) {
            simulation.locationOf(id).orElseThrow();
        }
    }

    private static void resolveHome(WorldSimulation simulation, PersonId id) {
        Person person = simulation.persons().find(id).orElseThrow();
        for (int i = 0; i < 10; i++) {
            simulation.materializationAnchor(person).orElseThrow();
        }
    }

    /** Previous Person V1 path: settlement lookup and the same player-distance comparisons. */
    private static int scanLegacyInterest(WorldSimulation simulation) {
        int acquisitions = 0;
        for (Person person : simulation.persons().all()) {
            WorldPosition anchor = simulation.settlements().find(person.settlementId())
                    .orElseThrow().location();
            if (withinMaterializeRadius(anchor)) {
                acquisitions++;
            }
        }
        return acquisitions;
    }

    /** New adapter path: resolve semantic placement anchor from its ordered-person snapshot. */
    private static int scanSemanticInterest(WorldSimulation simulation) {
        int acquisitions = 0;
        for (Person person : simulation.persons().all()) {
            WorldPosition anchor = simulation.materializationAnchor(person)
                    .or(() -> simulation.locationAnchor(person)).orElseThrow();
            if (withinMaterializeRadius(anchor)) {
                acquisitions++;
            }
        }
        return acquisitions;
    }

    private static boolean withinMaterializeRadius(WorldPosition anchor) {
        boolean within = false;
        for (PlayerProbe player : INTEREST_PLAYERS) {
            if (!player.dimensionId().equals(anchor.dimension().id())) {
                continue;
            }
            double dx = player.x() - anchor.x();
            double dz = player.z() - anchor.z();
            within |= dx * dx + dz * dz <= 32.0 * 32.0;
        }
        return within;
    }

    private static List<PlayerProbe> interestPlayers() {
        List<PlayerProbe> players = new ArrayList<>(16);
        for (int index = 0; index < 16; index++) {
            players.add(new PlayerProbe("minecraft:overworld", 10_000.0 + index * 64.0, 10_000.0));
        }
        return List.copyOf(players);
    }

    private static SimulationData save(WorldSimulation simulation) {
        return new SimulationData(SimulationData.CURRENT_VERSION, simulation.tickCount(), simulation.randomSeed(),
                simulation.settlements().all(), simulation.persons().all(), simulation.buildings().all(),
                simulation.households().all(), simulation.history().all());
    }

    private static Fixture fixture(int size) {
        Settlement settlement = new Settlement(AQUILEIA, "A", SimulationTime.ZERO, SETTLEMENT_ANCHOR);
        List<Person> people = new ArrayList<>(size);
        List<Household> households = new ArrayList<>(size / 10);
        List<Building> buildings = new ArrayList<>(size);
        for (long id = 1; id <= size; id++) {
            people.add(new Person(PersonId.of(id), "P" + id, AQUILEIA, true, 0L, false));
            long householdId = ((id - 1L) / 10L) + 1L;
            if (id % 10L == 1L) {
                long x = 100L + householdId * 16L;
                WorldPosition anchor = WorldPosition.overworld((int) x, 112);
                buildings.add(new Building(com.citystates.simulation.building.BuildingId.of(householdId),
                        BuildingType.HALL, AQUILEIA, anchor, 64,
                        new Construction(Construction.DEFAULT_REQUIRED_WORK, Construction.DEFAULT_REQUIRED_WORK),
                        BuildingProjection.notStarted()));
                List<PersonId> members = new ArrayList<>(10);
                for (long member = id; member < id + 10L; member++) {
                    members.add(PersonId.of(member));
                }
                households.add(new Household(HouseholdId.of(householdId), AQUILEIA, List.copyOf(members),
                        Optional.of(com.citystates.simulation.building.BuildingId.of(householdId))));
            }
        }
        // Ten percent of the people exercise the complete household → home building chain during
        // the semantic interest scan; the last household's first member is the repeated resolution
        // target at every scale.
        long targetHousehold = size / 10L;
        Building lastHome = buildings.get(buildings.size() - 1);
        List<Person> located = new ArrayList<>(people);
        for (long householdId = 1L; householdId <= targetHousehold; householdId++) {
            int memberIndex = Math.toIntExact((householdId - 1L) * 10L);
            Person base = located.get(memberIndex);
            located.set(memberIndex, new Person(base.id(), base.name(), base.settlementId(), base.alive(),
                    base.projectionEpoch(), base.projectionActive(), base.parents(), base.canonicalSpouse(),
                    base.birthAt(), PersonLocation.atHome(HouseholdId.of(householdId)), Occupation.UNASSIGNED, base.biologicalSex()));
        }
        // One shared home anchor in the measured fixture makes relevance comparisons cheap and stable.
        buildings.set(buildings.size() - 1, new Building(lastHome.id(), lastHome.type(), lastHome.settlementId(),
                HOME_ANCHOR, lastHome.baseY(), lastHome.construction(), lastHome.projection()));

        Settlements settlements = Settlements.restore(List.of(settlement));
        Persons restoredPeople = Persons.restore(List.copyOf(located));
        Households restoredHouseholds = Households.restore(List.copyOf(households));
        Buildings restoredBuildings = Buildings.restore(List.copyOf(buildings));
        WorldSimulation simulation = new WorldSimulation(new SimulationContext(SimulationTime.ZERO, NO_WORLD,
                settlements, WorldHistory.empty(), new SimulationRandom(SEED), restoredPeople,
                restoredBuildings, restoredHouseholds), List.of());
        return new Fixture(simulation);
    }

    private static String mebibytes(long bytes) {
        return bytes < 0 ? "n/a" : String.format("%.2fMiB", bytes / (1024.0 * 1024.0));
    }

    private static long allocatedBytes() {
        return ALLOCATIONS == null ? -1L
                : ALLOCATIONS.getThreadAllocatedBytes(Thread.currentThread().threadId());
    }

    private static long allocatedSince(long before) {
        long after = allocatedBytes();
        return before < 0 || after < 0 ? -1L : after - before;
    }

    private static com.sun.management.ThreadMXBean allocationBean() {
        try {
            java.lang.management.ThreadMXBean bean = java.lang.management.ManagementFactory.getThreadMXBean();
            if (bean instanceof com.sun.management.ThreadMXBean allocated) {
                if (!allocated.isThreadAllocatedMemoryEnabled()) {
                    allocated.setThreadAllocatedMemoryEnabled(true);
                }
                return allocated.isThreadAllocatedMemoryEnabled() ? allocated : null;
            }
        } catch (UnsupportedOperationException | SecurityException unavailable) {
            return null;
        }
        return null;
    }

    private record PlayerProbe(String dimensionId, double x, double z) {
    }

    private record Fixture(WorldSimulation simulation) {
    }
}
