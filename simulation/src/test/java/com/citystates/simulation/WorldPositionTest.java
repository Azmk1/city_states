package com.citystates.simulation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class WorldPositionTest {

    @Test
    void carriesTheDimensionItWasGiven() {
        WorldPosition nether = WorldPosition.of(WorldDimension.of("minecraft:the_nether"), 10, 20);

        assertEquals("minecraft:the_nether", nether.dimension().id());
        assertEquals(10, nether.x());
        assertEquals(20, nether.z());
    }

    @Test
    void theOverworldHelperAnchorsInTheOverworld() {
        assertEquals(WorldDimension.OVERWORLD, WorldPosition.overworld(1, 2).dimension());
    }

    /** The point of dimensions: identical coordinates in different dimensions are different places. */
    @Test
    void theSameCoordinatesInDifferentDimensionsAreNotEqual() {
        assertNotEquals(
                WorldPosition.overworld(0, 0),
                WorldPosition.of(WorldDimension.of("minecraft:the_nether"), 0, 0));
    }

    @Test
    void acceptsCoordinatesAtTheWorldLimit() {
        assertEquals(WorldPosition.MAX_HORIZONTAL_COORDINATE, WorldPosition.overworld(30_000_000, -30_000_000).x());
    }

    @Test
    void rejectsCoordinatesOutsideTheWorld() {
        assertThrows(IllegalArgumentException.class, () -> WorldPosition.overworld(30_000_001, 0));
        assertThrows(IllegalArgumentException.class, () -> WorldPosition.overworld(0, -30_000_001));
    }

    @Test
    void rejectsAMissingDimension() {
        assertThrows(NullPointerException.class, () -> new WorldPosition(null, 0, 0));
    }
}
