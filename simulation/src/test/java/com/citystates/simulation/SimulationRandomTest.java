package com.citystates.simulation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * The properties the rest of the simulation's determinism rests on.
 *
 * <p>These are cheap to test and impossible to retrofit, because every later guarantee — two worlds
 * evolving identically, a restart continuing a sequence — is this class's behaviour seen from
 * further away. A regression here would not fail one world; it would make every world quietly
 * irreproducible while every other test still passed.
 */
class SimulationRandomTest {

    private static final long SEED = 12345L;
    private static final long STREAM = 7L;

    /**
     * The defining property: the same coordinates give the same value, forever, in any instance.
     * Not merely "in this run" — a second source built from the same seed is indistinguishable from
     * the first, which is what a restart actually does.
     */
    @Test
    void theSameCoordinatesAlwaysGiveTheSameValue() {
        SimulationRandom first = new SimulationRandom(SEED);
        SimulationRandom second = new SimulationRandom(SEED);

        for (long tick = 0L; tick < 100L; tick++) {
            for (long subject = 1L; subject <= 10L; subject++) {
                assertEquals(first.nextLong(3L, STREAM, tick, subject),
                        second.nextLong(3L, STREAM, tick, subject),
                        "a draw is a pure function of its coordinates, not of call order");
            }
        }
    }

    /**
     * Drawing the same coordinates repeatedly returns the same answer, because there is no cursor.
     * A stateful generator would answer differently every time, and this is the property that makes
     * a restart safe: there is no position that could be lost or replayed incorrectly.
     */
    @Test
    void drawingTheSameCoordinatesTwiceIsIdempotent() {
        SimulationRandom random = new SimulationRandom(SEED);

        long first = random.nextLong(5L, STREAM, 42L, 9L);

        for (int repeat = 0; repeat < 100; repeat++) {
            assertEquals(first, random.nextLong(5L, STREAM, 42L, 9L),
                    "the source is stateless, so repeated draws cannot drift");
        }
    }

    /** Different seeds must actually produce different worlds, or the seed is decoration. */
    @Test
    void differentSeedsProduceDifferentSequences() {
        SimulationRandom first = new SimulationRandom(1L);
        SimulationRandom second = new SimulationRandom(2L);

        int differences = 0;
        for (long tick = 0L; tick < 500L; tick++) {
            if (first.nextLong(3L, STREAM, tick, 1L) != second.nextLong(3L, STREAM, tick, 1L)) {
                differences++;
            }
        }

        // With three outcomes over 500 draws, two identical seeds would agree on all of them; any
        // real difference shows up many times over, so a loose bound is the honest assertion.
        assertTrue(differences > 100,
                "two seeds diverged on only " + differences + " of 500 draws, which is not enough "
                        + "to call them different seeds");
    }

    /** A different seed changes the outcome, not just the equality. Asserted on a single draw too. */
    @Test
    void aDifferentSeedCanChangeASingleDraw() {
        SimulationRandom first = new SimulationRandom(1L);
        SimulationRandom second = new SimulationRandom(99L);

        boolean anyDifference = false;
        for (long tick = 0L; tick < 100L && !anyDifference; tick++) {
            anyDifference |= first.nextLong(3L, STREAM, tick, 4L) != second.nextLong(3L, STREAM, tick, 4L);
        }

        assertTrue(anyDifference, "two different seeds must be able to produce a different draw");
    }

    /**
     * Every coordinate participates. If tick, stream or subject were ignored, two subsystems asking
     * at the same moment would see the same number, and "which settlement" would stop mattering.
     */
    @Test
    void everyCoordinateAffectsTheResult() {
        SimulationRandom random = new SimulationRandom(SEED);

        assertNotEquals(random.nextLong(3L, STREAM, 1L, 1L), random.nextLong(3L, STREAM, 2L, 1L),
                "the tick positions a draw along the timeline");
        assertNotEquals(random.nextLong(3L, STREAM, 1L, 1L), random.nextLong(3L, STREAM, 1L, 2L),
                "the subject id separates one subject from another");
        assertNotEquals(random.nextLong(3L, 1L, 1L, 1L), random.nextLong(3L, 2L, 1L, 1L),
                "the stream separates one subsystem from another");
    }

    /**
     * Two subsystems drawing at the same tick for the same settlement must not be correlated. This
     * is the reason a stream exists, and it is what stops a future random system from accidentally
     * agreeing with this one.
     */
    @Test
    void differentStreamsAreUncorrelated() {
        SimulationRandom random = new SimulationRandom(SEED);

        Set<Long> pairs = new HashSet<>();
        for (long tick = 0L; tick < 200L; tick++) {
            pairs.add(random.nextLong(3L, 1L, tick, 1L) * 3L + random.nextLong(3L, 2L, tick, 1L));
        }

        // Nine possible (a, b) pairs; 200 draws should hit essentially all of them if the streams
        // are independent rather than the same number in two clothes.
        assertTrue(pairs.size() >= 8,
                "the two streams produced only " + pairs.size() + " of 9 outcome pairs, so they are correlated");
    }

    /**
     * The value depends on the id, not on the order ids are visited. This is what lets the drift
     * pass iterate a collection without the result depending on how that collection is ordered.
     */
    @Test
    void aSubjectsValueDoesNotDependOnVisitOrder() {
        SimulationRandom random = new SimulationRandom(SEED);
        List<Long> ascending = List.of(1L, 2L, 3L, 4L, 5L);
        List<Long> descending = List.of(5L, 4L, 3L, 2L, 1L);

        List<Long> ascendingDraws = new ArrayList<>();
        for (long subject : ascending) {
            ascendingDraws.add(random.nextLong(3L, STREAM, 500L, subject));
        }
        List<Long> descendingDraws = new ArrayList<>();
        for (long subject : descending) {
            descendingDraws.add(random.nextLong(3L, STREAM, 500L, subject));
        }

        // Each subject must give the same number whichever order it was asked in.
        for (int i = 0; i < ascending.size(); i++) {
            long subject = ascending.get(i);
            long inDescendingOrder = descendingDraws.get(descending.indexOf(subject));
            assertEquals(random.nextLong(3L, STREAM, 500L, subject), inDescendingOrder,
                    "subject " + subject + " changed with the order it was visited in");
        }
        assertEquals(5, ascendingDraws.size());
    }

    /** The result is always inside the requested range, which is the only contract callers rely on. */
    @Test
    void everyValueIsWithinTheRequestedBound() {
        SimulationRandom random = new SimulationRandom(SEED);

        for (long bound = 1L; bound <= 8L; bound++) {
            for (long tick = 0L; tick < 200L; tick++) {
                long value = random.nextLong(bound, STREAM, tick, 3L);
                assertTrue(value >= 0L && value < bound,
                        "value " + value + " escaped the bound " + bound);
            }
        }
    }

    /** All three outcomes of a three-way draw actually occur, or the drift is not really random. */
    @Test
    void aThreeWayDrawReachesAllThreeOutcomes() {
        SimulationRandom random = new SimulationRandom(SEED);

        Set<Long> seen = new HashSet<>();
        for (long tick = 0L; tick < 200L; tick++) {
            seen.add(random.nextLong(3L, STREAM, tick, 1L));
        }

        assertEquals(Set.of(0L, 1L, 2L), seen, "a three-way draw should reach all three outcomes");
    }

    /** A non-positive bound is a programming error, not a silent zero. */
    @Test
    void rejectsANonPositiveBound() {
        SimulationRandom random = new SimulationRandom(SEED);

        assertThrows(IllegalArgumentException.class, () -> random.nextLong(0L, STREAM, 1L, 1L));
        assertThrows(IllegalArgumentException.class, () -> random.nextLong(-1L, STREAM, 1L, 1L));
    }

    /** A bound of one has exactly one answer, and that answer is zero. */
    @Test
    void aBoundOfOneAlwaysGivesZero() {
        SimulationRandom random = new SimulationRandom(SEED);

        for (long tick = 0L; tick < 50L; tick++) {
            assertEquals(0L, random.nextLong(1L, STREAM, tick, 1L));
        }
    }

    /**
     * The whole 64-bit seed space is usable, including negatives, so no seed is special and a
     * migration cannot accidentally pick a value the model treats differently.
     */
    @Test
    void everySeedIsUsableIncludingNegativesAndZero() {
        for (long seed : List.of(0L, 1L, -1L, Long.MIN_VALUE, Long.MAX_VALUE)) {
            SimulationRandom random = new SimulationRandom(seed);
            long value = random.nextLong(3L, STREAM, 1L, 1L);
            assertTrue(value >= 0L && value < 3L, "seed " + seed + " produced an out-of-range value");
        }
    }

    /**
     * Neighbouring inputs must not produce correlated outputs. The finalizer's whole job is
     * avalanche, and without it a settlement one id above another would drift in lockstep.
     */
    @Test
    void neighbouringSeedsDoNotProduceCorrelatedDraws() {
        Set<Long> first = new HashSet<>();
        Set<Long> second = new HashSet<>();
        SimulationRandom low = new SimulationRandom(1000L);
        SimulationRandom high = new SimulationRandom(1001L);

        for (long tick = 0L; tick < 500L; tick++) {
            first.add(low.nextLong(3L, STREAM, tick, 1L));
            second.add(high.nextLong(3L, STREAM, tick, 1L));
        }

        // If the mix were weak, adjacent seeds would agree most of the time. Require the
        // distributions to overlap no more than chance allows.
        long agreement = 0L;
        for (long tick = 0L; tick < 500L; tick++) {
            if (low.nextLong(3L, STREAM, tick, 1L) == high.nextLong(3L, STREAM, tick, 1L)) {
                agreement++;
            }
        }
        assertTrue(agreement < 300L,
                "adjacent seeds agreed on " + agreement + " of 500 draws, which is correlated");
        assertEquals(3, first.size());
        assertEquals(3, second.size());
    }

    /**
     * A source carries no per-instance state, so two of them cannot interfere. Two simulations
     * running in one JVM — two test worlds, or a client and a server — must stay independent.
     */
    @Test
    void twoSourcesDoNotShareState() {
        SimulationRandom first = new SimulationRandom(SEED);
        SimulationRandom second = new SimulationRandom(SEED);

        for (long i = 0L; i < 10L; i++) {
            first.nextLong(3L, STREAM, i, i + 1L);
        }

        // Drawing heavily on one must not change what the other returns.
        assertEquals(new SimulationRandom(SEED).nextLong(3L, STREAM, 0L, 1L),
                second.nextLong(3L, STREAM, 0L, 1L));
    }

    /** The seed is readable, because persistence and the status line both need it. */
    @Test
    void theSeedIsReadable() {
        assertEquals(SEED, new SimulationRandom(SEED).seed());
    }

    /** Two sources with the same seed are equal, so a test or a projection can compare them. */
    @Test
    void sourcesWithTheSameSeedAreEqualAndDifferentOnesAreNot() {
        assertEquals(new SimulationRandom(SEED), new SimulationRandom(SEED));
        assertEquals(new SimulationRandom(SEED).hashCode(), new SimulationRandom(SEED).hashCode());
        assertNotEquals(new SimulationRandom(SEED), new SimulationRandom(SEED + 1L));
    }

    /** A boxed seed from the persistence layer cannot be null. */
    @Test
    void rejectsANullBoxedSeed() {
        assertThrows(NullPointerException.class, () -> SimulationRandom.of(null));
        assertEquals(SEED, SimulationRandom.of(Long.valueOf(SEED)).seed());
    }
}
