package com.citystates.simulation.settlement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldDimension;
import com.citystates.simulation.WorldPosition;
import java.util.Optional;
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

        assertEquals(Optional.of("Aquileia"), settlement.name());
    }

    @Test
    void acceptsANameAtExactlyTheLengthLimit() {
        String name = "x".repeat(Settlement.MAX_NAME_LENGTH);

        assertEquals(Optional.of(name), new Settlement(ID, name, FOUNDED_AT, LOCATION).name());
    }

    @Test
    void rejectsBlankNames() {
        assertThrows(IllegalArgumentException.class, () -> new Settlement(ID, "", FOUNDED_AT, LOCATION));
        assertThrows(IllegalArgumentException.class, () -> new Settlement(ID, "   \t ", FOUNDED_AT, LOCATION));
        assertThrows(NullPointerException.class,
                () -> new Settlement(ID, (String) null, FOUNDED_AT, LOCATION));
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
        Settlement grown = new Settlement(ID, "Aquileia", FOUNDED_AT, LOCATION, 137L, 200L);

        assertEquals(0L, founded.population(), "a founded settlement holds no identities yet");
        assertEquals(137L, grown.population());
        assertNotEquals(founded, grown);
    }

    @Test
    void acceptsAZeroPopulationButNeverANegativeOne() {
        assertEquals(0L, new Settlement(ID, "Aquileia", FOUNDED_AT, LOCATION, 0L, 10L).population());

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> new Settlement(ID, "Aquileia", FOUNDED_AT, LOCATION, -1L, 10L));
        assertTrue(thrown.getMessage().contains("must not be negative"));
    }

    /**
     * A newly founded settlement has nobody in it, and room for the people who will arrive.
     *
     * <p>It used to be handed {@link Settlement#INITIAL_POPULATION} people it had no records for. That
     * number is now only what a legacy file with no population field decodes to: under the
     * identity-authoritative model a settlement's population is a projection of the identities that
     * belong to it, and there are none yet, so founding is not a demographic act at all. See
     * {@code docs/adr/0035-demographic-authority.md}.
     */
    @Test
    void aNewSettlementStartsEmptyAndBelowItsCapacity() {
        Settlement founded = new Settlement(ID, "Aquileia", FOUNDED_AT, LOCATION);

        assertEquals(0L, founded.population(), "founding manufactures nobody");
        assertEquals(Settlement.INITIAL_CAPACITY, founded.subsistenceCapacity());
        assertEquals(founded.subsistenceCapacity(), founded.capacity());
        assertTrue(founded.population() < founded.subsistenceCapacity(),
                "the founding capacity must leave room for people to arrive");
    }

    @Test
    void capacityIsStateAndSoIsPartOfEquality() {
        Settlement roomy = new Settlement(ID, "Aquileia", FOUNDED_AT, LOCATION, 100L, 200L);
        Settlement cramped = new Settlement(ID, "Aquileia", FOUNDED_AT, LOCATION, 100L, 150L);

        assertEquals(200L, roomy.capacity());
        assertEquals(150L, cramped.capacity());
        assertNotEquals(roomy, cramped, "two settlements with different capacity are different states");
    }

    @Test
    void acceptsAZeroCapacityButNeverANegativeOne() {
        assertEquals(0L, new Settlement(ID, "Aquileia", FOUNDED_AT, LOCATION, 0L, 0L).capacity());

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> new Settlement(ID, "Aquileia", FOUNDED_AT, LOCATION, 0L, -1L));
        assertTrue(thrown.getMessage().contains("subsistence capacity must not be negative"));
    }
}
