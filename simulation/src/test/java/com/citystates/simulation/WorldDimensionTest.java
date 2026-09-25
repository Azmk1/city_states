package com.citystates.simulation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class WorldDimensionTest {

    @Test
    void theOverworldConstantUsesTheGamesIdentifier() {
        assertEquals("minecraft:overworld", WorldDimension.OVERWORLD.id());
    }

    @Test
    void acceptsNamespacedIdentifiersIncludingModdedAndNestedOnes() {
        assertEquals("minecraft:the_nether", WorldDimension.of("minecraft:the_nether").id());
        assertEquals("minecraft:the_end", WorldDimension.of("minecraft:the_end").id());
        assertEquals("example:mining/level_1", WorldDimension.of("example:mining/level_1").id());
        assertEquals("my.mod-pack:deep.dark", WorldDimension.of("my.mod-pack:deep.dark").id());
    }

    @Test
    void rejectsIdentifiersThatAreNotNamespaced() {
        assertThrows(IllegalArgumentException.class, () -> WorldDimension.of("overworld"));
        assertThrows(IllegalArgumentException.class, () -> WorldDimension.of(":overworld"));
        assertThrows(IllegalArgumentException.class, () -> WorldDimension.of("minecraft:"));
        assertThrows(IllegalArgumentException.class, () -> WorldDimension.of(""));
    }

    /**
     * Lowercase is enforced rather than canonicalised: two spellings of the same dimension would be
     * two different dimensions to every comparison in the model, and the game only accepts one.
     */
    @Test
    void rejectsUppercaseIdentifiers() {
        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> WorldDimension.of("minecraft:Overworld"));

        assertTrue(thrown.getMessage().contains("lowercase"));
    }

    @Test
    void rejectsOverlongIdentifiers() {
        assertThrows(IllegalArgumentException.class, () -> WorldDimension.of("minecraft:" + "x".repeat(200)));
    }

    @Test
    void rejectsNull() {
        assertThrows(NullPointerException.class, () -> new WorldDimension(null));
    }

    @Test
    void printsAsTheIdentifier() {
        assertEquals("minecraft:overworld", WorldDimension.OVERWORLD.toString());
    }
}
