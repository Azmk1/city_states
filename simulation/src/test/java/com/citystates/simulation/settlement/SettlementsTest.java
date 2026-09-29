package com.citystates.simulation.settlement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldPosition;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class SettlementsTest {

    private static final SimulationTime FOUNDED_AT = SimulationTime.of(1200L);
    private static final WorldPosition LOCATION = WorldPosition.overworld(64, -32);

    @Test
    void aNewWorldHasNoSettlements() {
        Settlements settlements = Settlements.empty();

        assertTrue(settlements.isEmpty());
        assertEquals(0, settlements.size());
        assertEquals(List.of(), settlements.all());
        assertEquals(List.of(), settlements.ids());
        assertTrue(settlements.find(SettlementId.of(1L)).isEmpty());
    }

    @Test
    void allocatesIdsDeterministicallyFromOne() {
        Settlements settlements = Settlements.empty();

        assertEquals(1L, settlements.create("Aquileia", FOUNDED_AT, LOCATION).id().value());
        assertEquals(2L, settlements.create("Ravenna", FOUNDED_AT, LOCATION).id().value());
        assertEquals(3L, settlements.create("Verona", FOUNDED_AT, LOCATION).id().value());

        assertEquals(List.of(SettlementId.of(1L), SettlementId.of(2L), SettlementId.of(3L)), settlements.ids());
    }

    /**
     * The reproducibility property the whole design is for: the same settlements created in the
     * same order are indistinguishable across runs, so a test can assert on a simulation.
     */
    @Test
    void twoWorldsBuiltTheSameWayAreIndistinguishable() {
        Settlements first = world();
        Settlements second = world();

        assertEquals(first.all(), second.all());
        // Not just the state: the next allocation is identical too, so a reproduced run stays
        // reproducible as it continues.
        assertEquals(first.create("Mediolanum", FOUNDED_AT, LOCATION),
                second.create("Mediolanum", FOUNDED_AT, LOCATION));
    }

    @Test
    void enumerationIsInCreationOrder() {
        Settlements settlements = world();

        assertEquals(List.of("Aquileia", "Ravenna", "Verona"),
                settlements.all().stream().map(s -> s.name().orElseThrow()).toList());
    }

    /**
     * Enumeration is in creation order for enough settlements that a passing run cannot be a
     * coincidence.
     *
     * <p>This is a regression test for a genuinely intermittent defect: the ordered snapshot used to
     * be rebuilt from the immutable lookup map's values, and {@code Map.copyOf} iteration order is
     * not merely unspecified but randomised per JVM (the immutable collections seed themselves from a
     * random salt). Enumeration order therefore varied between runs, which would have made saved
     * files differ run to run, in a codebase whose central promise is reproducibility. The earlier
     * three-settlement version of this assertion had been passing by luck. Ten is far past the point
     * where a hash table could reproduce insertion order by accident.
     */
    @Test
    void enumerationStaysInCreationOrderAsTheWorldGrows() {
        Settlements settlements = Settlements.empty();
        List<String> names = new ArrayList<>();
        for (int i = 1; i <= 10; i++) {
            String name = "Settlement " + i;
            names.add(name);
            assertEquals(i, settlements.create(name, FOUNDED_AT, LOCATION).id().value());
        }

        assertEquals(names, settlements.all().stream().map(s -> s.name().orElseThrow()).toList());
        assertEquals(10, settlements.ids().size());
        for (int i = 0; i < names.size(); i++) {
            // The index, the ordered list and the ids enumeration must all agree on the order.
            assertEquals(Optional.of(names.get(i)), settlements.all().get(i).name());
            assertEquals(SettlementId.of(i + 1L), settlements.ids().get(i));
            assertEquals(Optional.of(names.get(i)),
                    settlements.find(SettlementId.of(i + 1L)).orElseThrow().name());
        }
    }

    @Test
    void enumerationExposesNoMutableCollection() {
        Settlements settlements = world();
        List<Settlement> all = settlements.all();

        assertThrows(UnsupportedOperationException.class,
                () -> all.add(new Settlement(SettlementId.of(99L), "Nova", FOUNDED_AT, LOCATION)));
        assertThrows(UnsupportedOperationException.class, () -> all.remove(0));
        assertThrows(UnsupportedOperationException.class,
                () -> settlements.ids().add(SettlementId.of(99L)));
    }

    /** A snapshot handed out earlier must not change because the set changed later. */
    @Test
    void previouslyReturnedSnapshotsAreUnaffectedByLaterCreation() {
        Settlements settlements = world();
        List<Settlement> before = settlements.all();
        int sizeBefore = settlements.size();

        settlements.create("Mediolanum", FOUNDED_AT, LOCATION);

        assertEquals(sizeBefore, before.size());
        assertNotSame(before, settlements.all());
        assertEquals(sizeBefore + 1, settlements.all().size());
    }

    @Test
    void findsSettlementsById() {
        Settlements settlements = world();
        Settlement aquileia = settlements.all().get(0);

        assertSame(aquileia, settlements.find(aquileia.id()).orElseThrow());
        assertTrue(settlements.find(SettlementId.of(404L)).isEmpty());
    }

    /** Names are labels, not identity: two settlements may share one, and that is allowed. */
    @Test
    void allowsTwoSettlementsWithTheSameName() {
        Settlements settlements = Settlements.empty();

        Settlement first = settlements.create("Springfield", FOUNDED_AT, LOCATION);
        Settlement second = settlements.create("Springfield", FOUNDED_AT, LOCATION);

        assertEquals(first.name(), second.name());
        assertNotEquals(first.id(), second.id());
        assertEquals(2, settlements.size());
    }

    @Test
    void rejectsDuplicateIdentityOnRestore() {
        Settlement first = new Settlement(SettlementId.of(7L), "Aquileia", FOUNDED_AT, LOCATION);
        Settlement clashing = new Settlement(SettlementId.of(7L), "Ravenna", FOUNDED_AT, LOCATION);

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> Settlements.restore(List.of(first, clashing)));

        assertTrue(thrown.getMessage().contains("duplicate settlement id"));
    }

    @Test
    void rejectsNullRestoreInput() {
        assertThrows(NullPointerException.class, () -> Settlements.restore(null));
        assertThrows(NullPointerException.class, () -> Settlements.restore(Arrays.asList(null, null)));
        assertThrows(NullPointerException.class,
                () -> Settlements.empty().create((String) null, FOUNDED_AT, LOCATION));
    }

    @Test
    void restorePreservesOrderAndKeepsAllocatingAfterTheHighestId() {
        Settlement ten = new Settlement(SettlementId.of(10L), "Aquileia", FOUNDED_AT, LOCATION);
        Settlement twenty = new Settlement(SettlementId.of(20L), "Ravenna", FOUNDED_AT, LOCATION);

        Settlements restored = Settlements.restore(List.of(ten, twenty));

        assertEquals(List.of(ten, twenty), restored.all());
        assertEquals(21L, restored.create("Verona", FOUNDED_AT, LOCATION).id().value());
    }

    /**
     * Allocation must not be recoverable-from-scratch: a restored world continues its id sequence
     * even when the ids are not contiguous (a future world will have holes once settlements can
     * cease to exist).
     */
    @Test
    void restoreContinuesAfterAGapInIds() {
        Settlement five = new Settlement(SettlementId.of(5L), "Aquileia", FOUNDED_AT, LOCATION);
        Settlement nine = new Settlement(SettlementId.of(9L), "Ravenna", FOUNDED_AT, LOCATION);

        assertEquals(10L, Settlements.restore(List.of(five, nine)).create("Verona", FOUNDED_AT, LOCATION).id().value());
    }

    @Test
    void anEmptyRestoreBehavesLikeANewWorld() {
        Settlements restored = Settlements.restore(new ArrayList<>());

        assertTrue(restored.isEmpty());
        assertEquals(1L, restored.create("Aquileia", FOUNDED_AT, LOCATION).id().value());
    }

    /**
     * A restored record keeps the count the file stored until the load reconciles it, and then it is
     * the living identities and nothing else. Population is not accumulated state a save has to carry
     * forward; it is a projection, and recomputing it from the identities beside it is the whole of
     * the load-time transition.
     */
    @Test
    void aRestoredCountIsReplacedByTheLivingIdentities() {
        Settlement founded = new Settlement(SettlementId.of(1L), "Aquileia", FOUNDED_AT, LOCATION, 150L, 500L);

        Settlements restored = Settlements.restore(List.of(founded));
        assertEquals(150L, restored.find(SettlementId.of(1L)).orElseThrow().population(),
                "the file's number is carried across a restore untouched");

        List<Settlements.PopulationCorrection> corrections =
                restored.reconcileLivingPopulations(Map.of(SettlementId.of(1L), 0L));

        assertEquals(0L, restored.find(SettlementId.of(1L)).orElseThrow().population(),
                "a settlement with no identities reads zero, whatever the file stored");
        assertEquals(1, corrections.size());
        assertEquals(150L, corrections.get(0).storedPopulation());
        assertEquals(0L, corrections.get(0).livingIdentities());
    }

    /** Reconciliation rebuilds both snapshots once, in creation order, and touches only the rows that disagree. */
    @Test
    void reconciliationPreservesCreationOrderAndTouchesOnlyDisagreeingSettlements() {
        Settlements settlements = world();

        // A founded settlement holds nobody: its population is a projection of the living identities
        // and founding creates none, so the world already agrees and nothing is rebuilt.
        for (Settlement settlement : settlements.all()) {
            assertEquals(0L, settlement.population());
        }
        List<Settlement> before = settlements.all();
        assertTrue(settlements.reconcileLivingPopulations(Map.of()).isEmpty());
        assertSame(before, settlements.all(), "a world that already agrees keeps its snapshots");

        List<Settlements.PopulationCorrection> corrections =
                settlements.reconcileLivingPopulations(Map.of(SettlementId.of(1L), 7L));

        assertEquals(List.of("Aquileia", "Ravenna", "Verona"),
                settlements.all().stream().map(s -> s.name().orElseThrow()).toList(),
                "reconciliation rebuilds both snapshots in creation order");
        assertEquals(7L, settlements.find(SettlementId.of(1L)).orElseThrow().population());
        assertEquals(0L, settlements.find(SettlementId.of(2L)).orElseThrow().population());
        assertEquals(1, corrections.size());
    }

    private static Settlements world() {
        Settlements settlements = Settlements.empty();
        settlements.create("Aquileia", FOUNDED_AT, LOCATION);
        settlements.create("Ravenna", SimulationTime.of(3600L), WorldPosition.overworld(-40, 200));
        settlements.create("Verona", SimulationTime.of(7200L), WorldPosition.overworld(0, 0));
        return settlements;
    }
}
