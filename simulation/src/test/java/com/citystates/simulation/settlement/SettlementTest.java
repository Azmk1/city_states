package com.citystates.simulation.settlement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldDimension;
import com.citystates.simulation.WorldPosition;
import org.junit.jupiter.api.Test;

/**
 * A domain object validates itself, so "invalid state" is unrepresentable rather than merely
 * unlikely. These are the edges of that guarantee.
 */
class SettlementTest {

    private static final SettlementId ID = SettlementId.of(1L);
    private static final SimulationTime FOUNDED_AT = SimulationTime.of(1200L);
    private static final WorldPosition LOCATION = WorldPosition.overworld(64, -32);

    @Test
    void stripsSurroundingWhitespaceFromNames() {
        Settlement settlement = new Settlement(ID, "  Aquileia\t", FOUNDED_AT, LOCATION);

        assertEquals("Aquileia", settlement.name());
    }

    @Test
    void acceptsANameAtExactlyTheLengthLimit() {
        String name = "x".repeat(Settlement.MAX_NAME_LENGTH);

        assertEquals(name, new Settlement(ID, name, FOUNDED_AT, LOCATION).name());
    }

    @Test
    void rejectsBlankNames() {
        assertThrows(IllegalArgumentException.class, () -> new Settlement(ID, "", FOUNDED_AT, LOCATION));
        assertThrows(IllegalArgumentException.class, () -> new Settlement(ID, "   \t ", FOUNDED_AT, LOCATION));
        assertThrows(NullPointerException.class, () -> new Settlement(ID, null, FOUNDED_AT, LOCATION));
    }

    @Test
    void rejectsOverlongNames() {
        String tooLong = "x".repeat(Settlement.MAX_NAME_LENGTH + 1);

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> new Settlement(ID, tooLong, FOUNDED_AT, LOCATION));

        assertTrue(thrown.getMessage().contains("at most " + Settlement.MAX_NAME_LENGTH));
    }

    @Test
    void rejectsControlCharacters() {
        assertThrows(IllegalArgumentException.class,
                () -> new Settlement(ID, "Aqui\u0000leia", FOUNDED_AT, LOCATION));
        assertThrows(IllegalArgumentException.class,
                () -> new Settlement(ID, "Aqui\nleia", FOUNDED_AT, LOCATION));
    }

    @Test
    void rejectsMissingArguments() {
        assertThrows(NullPointerException.class, () -> new Settlement(null, "Aquileia", FOUNDED_AT, LOCATION));
        assertThrows(NullPointerException.class, () -> new Settlement(ID, "Aquileia", null, LOCATION));
        assertThrows(NullPointerException.class, () -> new Settlement(ID, "Aquileia", FOUNDED_AT, null));
    }

    @Test
    void rejectsNonPositiveIds() {
        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class, () -> SettlementId.of(0L));

        assertTrue(thrown.getMessage().contains("must be >= 1"));
    }

    /** The dimension is part of the identity of a settlement's place, and of the settlement. */
    @Test
    void aSettlementInAnotherDimensionIsADifferentSettlement() {
        Settlement overworld = new Settlement(ID, "Aquileia", FOUNDED_AT, WorldPosition.overworld(0, 0));
        Settlement nether = new Settlement(ID, "Aquileia", FOUNDED_AT,
                WorldPosition.of(WorldDimension.of("minecraft:the_nether"), 0, 0));

        assertNotEquals(overworld, nether);
    }

    @Test
    void identityAndStateAreBothPartOfEquality() {
        Settlement settlement = new Settlement(ID, "Aquileia", FOUNDED_AT, LOCATION);

        assertEquals(settlement, new Settlement(ID, "Aquileia", FOUNDED_AT, LOCATION));
        assertNotEquals(settlement, new Settlement(SettlementId.of(2L), "Aquileia", FOUNDED_AT, LOCATION));
        assertNotEquals(settlement, new Settlement(ID, "Ravenna", FOUNDED_AT, LOCATION));
    }

    /**
     * Population is state, not a label, so it is part of the value. If it were not, a save could
     * write one population and restore a different one and every equality assertion would still pass.
     */
    @Test
    void populationIsPartOfTheValue() {
        Settlement founded = new Settlement(ID, "Aquileia", FOUNDED_AT, LOCATION);
        Settlement grown = new Settlement(ID, "Aquileia", FOUNDED_AT, LOCATION, 137L);

        assertEquals(Settlement.INITIAL_POPULATION, founded.population());
        assertEquals(137L, grown.population());
        assertNotEquals(founded, grown);
    }

    @Test
    void acceptsAZeroPopulationButNeverANegativeOne() {
        assertEquals(0L, new Settlement(ID, "Aquileia", FOUNDED_AT, LOCATION, 0L).population());

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> new Settlement(ID, "Aquileia", FOUNDED_AT, LOCATION, -1L));
        assertTrue(thrown.getMessage().contains("must not be negative"));
    }
}
