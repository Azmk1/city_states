package com.citystates.simulation.resource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * The arithmetic of one settlement's ledger, stated as invariants rather than as examples.
 *
 * <p>Each test names the rule it defends and the code without it that would fail, because a ledger's
 * value is entirely in what it refuses: an accounting type that rounds, clamps or wraps is worse
 * than no ledger at all, since its answers look right.
 */
class ResourceLedgerTest {

    @Test
    void aNewSettlementHoldsNothingAndAnswersZeroForEveryKind() {
        Settlement founded = new Settlement(SettlementId.of(1L), "Aquileia", SimulationTime.ZERO,
                WorldPosition.overworld(0, 0));

        assertSame(ResourceLedger.EMPTY, founded.resources(),
                "a new settlement is born with no ledger at all, not with rows of zeros");
        assertTrue(founded.resources().isEmpty());
        for (ResourceKind kind : ResourceKind.values()) {
            assertEquals(0L, founded.resources().quantity(kind),
                    "absence of accounting is a quantity of nothing");
        }
        assertEquals(List.of(), founded.resources().entries());
    }

    @Test
    void creditAddsExactly() {
        ResourceLedger ledger = ResourceLedger.EMPTY
                .credited(ResourceKind.FOOD, 120L)
                .credited(ResourceKind.FOOD, 30L);

        assertEquals(150L, ledger.quantity(ResourceKind.FOOD),
                "a credit is an exact addition, not a replacement and not a set");
    }

    @Test
    void debitSubtractsExactly() {
        ResourceLedger ledger = ResourceLedger.of(ResourceKind.FOOD, 100L).debited(ResourceKind.FOOD, 40L);

        assertEquals(60L, ledger.quantity(ResourceKind.FOOD));
    }

    @Test
    void debitingTheExactRemainderReachesZero() {
        ResourceLedger ledger = ResourceLedger.of(ResourceKind.TIMBER, 7L).debited(ResourceKind.TIMBER, 7L);

        assertEquals(0L, ledger.quantity(ResourceKind.TIMBER), "spending exactly what is held is legal");
        assertEquals(Optional.of(0L), ledger.recorded(ResourceKind.TIMBER),
                "a zero that was reached is kept, so 'has run out' is readable rather than inferred");
        assertFalse(ledger.isEmpty());
    }

    @Test
    void overdraftIsRefusedRatherThanClamped() {
        ResourceLedger ledger = ResourceLedger.of(ResourceKind.FOOD, 10L);

        IllegalArgumentException refusal = assertThrows(IllegalArgumentException.class,
                () -> ledger.debited(ResourceKind.FOOD, 11L));
        assertTrue(refusal.getMessage().contains("11") && refusal.getMessage().contains("10"),
                "the refusal states the request and what is actually held: " + refusal.getMessage());

        // The ledger is immutable, so "unchanged" is structural rather than something to restore.
        assertEquals(10L, ledger.quantity(ResourceKind.FOOD));
    }

    @Test
    void aNonPositiveAmountIsRefusedByBothOperations() {
        ResourceLedger ledger = ResourceLedger.of(ResourceKind.FOOD, 10L);

        for (long amount : new long[] {0L, -1L, Long.MIN_VALUE}) {
            assertThrows(IllegalArgumentException.class, () -> ledger.credited(ResourceKind.FOOD, amount),
                    "crediting " + amount + " is not a movement");
            assertThrows(IllegalArgumentException.class, () -> ledger.debited(ResourceKind.FOOD, amount),
                    "debiting " + amount + " is not a movement");
        }
        assertEquals(10L, ledger.quantity(ResourceKind.FOOD));
    }

    @Test
    void overflowIsRefusedAndNothingWraps() {
        ResourceLedger nearlyFull = ResourceLedger.of(ResourceKind.FOOD, Long.MAX_VALUE);

        assertThrows(ArithmeticException.class, () -> nearlyFull.credited(ResourceKind.FOOD, 1L),
                "Math.addExact refuses rather than wrapping to a negative quantity");
        assertEquals(Long.MAX_VALUE, nearlyFull.quantity(ResourceKind.FOOD));

        assertEquals(Long.MAX_VALUE, ResourceLedger.EMPTY
                .credited(ResourceKind.FOOD, Long.MAX_VALUE).quantity(ResourceKind.FOOD),
                "the largest representable quantity is itself legal");
    }

    @Test
    void aNegativeQuantityIsNotRepresentable() {
        assertThrows(IllegalArgumentException.class,
                () -> new ResourceLedger(Map.of(ResourceKind.FOOD, -1L)),
                "the constructor refuses, so no operation can produce one either");
    }

    @Test
    void aKindCanOnlyBeStatedOnceBecauseAMapCannotSayOtherwise() {
        // A test that found dead code: the constructor's duplicate guard is unreachable from a Map,
        // because a Map cannot hold a key twice, so the guard was removed rather than documented.
        // The encoding that <i>can</i> express a duplicate is a list, so the rule lives in the
        // decoder, which refuses a repeated kind before it builds a map — see SimulationDataCodecTest.
        Map<ResourceKind, Long> stated = new LinkedHashMap<>();
        stated.put(ResourceKind.FOOD, 10L);
        stated.put(ResourceKind.FOOD, 20L);

        assertEquals(20L, stated.get(ResourceKind.FOOD),
                "a map keeps the last write, which is why the duplicate check cannot live here");
        assertEquals(20L, new ResourceLedger(stated).quantity(ResourceKind.FOOD));
    }

    @Test
    void entriesFollowTheVocabularyRatherThanTheWriteOrder() {
        ResourceLedger timberFirst = ResourceLedger.EMPTY
                .credited(ResourceKind.TIMBER, 5L)
                .credited(ResourceKind.FOOD, 10L);

        assertEquals(List.of(ResourceKind.FOOD, ResourceKind.TIMBER), kindsOf(timberFirst),
                "enumeration is the declaration order, so a save file's order cannot leak into a report");

        ResourceLedger sameAmountsOtherOrder = ResourceLedger.EMPTY
                .credited(ResourceKind.FOOD, 10L)
                .credited(ResourceKind.TIMBER, 5L);
        assertEquals(kindsOf(timberFirst), kindsOf(sameAmountsOtherOrder));
        assertEquals(timberFirst, sameAmountsOtherOrder,
                "two ledgers holding the same amounts are the same ledger whatever order they were built in");
    }

    @Test
    void onlyRecordedKindsAreListed() {
        ResourceLedger ledger = ResourceLedger.of(ResourceKind.FOOD, 3L);

        assertEquals(List.of(ResourceKind.FOOD), kindsOf(ledger),
                "a kind nobody asked about is not printed as a row of zeros");
        assertEquals(Optional.empty(), ledger.recorded(ResourceKind.TIMBER));
        assertEquals(0L, ledger.quantity(ResourceKind.TIMBER));
    }

    @Test
    void equalityIsAboutAmountsRatherThanAboutRows() {
        ResourceLedger neverCredited = ResourceLedger.EMPTY;
        ResourceLedger spentToZero = ResourceLedger.of(ResourceKind.FOOD, 4L).debited(ResourceKind.FOOD, 4L);

        assertEquals(neverCredited, spentToZero,
                "a settlement holding nothing is the same however it got there");
        assertEquals(neverCredited.hashCode(), spentToZero.hashCode());
    }

    @Test
    void theLedgerCannotBeMutatedThroughTheMapItWasBuiltFrom() {
        Map<ResourceKind, Long> source = new EnumMap<>(ResourceKind.class);
        source.put(ResourceKind.FOOD, 1L);
        ResourceLedger ledger = new ResourceLedger(source);

        source.put(ResourceKind.TIMBER, 99L);

        assertEquals(0L, ledger.quantity(ResourceKind.TIMBER),
                "the constructor copies, so a later change to the caller's map cannot rewrite history");
    }

    @Test
    void kindsAreNamedOnDiskAndUnknownNamesAreRefused() {
        assertEquals("food", ResourceKind.FOOD.persistedId());
        assertEquals("timber", ResourceKind.TIMBER.persistedId());
        for (ResourceKind kind : ResourceKind.values()) {
            assertSame(kind, ResourceKind.byPersistedId(kind.persistedId()),
                    "the persisted name round-trips to the same kind");
        }

        assertThrows(IllegalArgumentException.class, () -> ResourceKind.byPersistedId("grain"),
                "an unknown name in a save file is unreadable, not a different resource");
    }

    @Test
    void everyPersistedNameIsDistinct() {
        // Two kinds sharing a name would make a saved quantity ambiguous in a way nothing would
        // catch, so the closed vocabulary is checked rather than trusted.
        List<String> names = new ArrayList<>();
        for (ResourceKind kind : ResourceKind.values()) {
            names.add(kind.persistedId());
        }
        assertEquals(names.size(), names.stream().distinct().count());
        assertNotNull(ResourceKind.valueOf("FOOD"), "the enum constant name is the model's own vocabulary");
    }

    private static List<ResourceKind> kindsOf(ResourceLedger ledger) {
        return ledger.entries().stream().map(Map.Entry::getKey).toList();
    }
}
