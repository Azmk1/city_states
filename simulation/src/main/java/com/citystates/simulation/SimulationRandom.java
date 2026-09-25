package com.citystates.simulation;

import java.util.Objects;

/**
 * The simulation's one deterministic source of randomness, seeded by a value the world persists.
 *
 * <p>It exists because the world has a behaviour that should vary, and the first question that
 * behaviour has to answer is not "how random is this?" but "can two people replay the same world and
 * get the same answer?" Everything here is chosen to make that answer yes by construction rather
 * than by discipline.
 *
 * <h2>Stateless on purpose</h2>
 *
 * <p>The obvious design — wrap {@link java.util.Random} and draw numbers in order — is rejected. A
 * stateful generator makes "continue the same sequence after a restart" depend on persisting its
 * internal state exactly, and on every caller having drawn the same number of times. Miss one draw,
 * change one call order, and the world silently diverges with nothing to compare against.
 *
 * <p>Instead this is a <b>counter-based pseudo-random function</b>: a value is a pure function of
 * the seed and of the coordinates naming it — the stream, the tick, and the subject's id. There is
 * no cursor, so there is no position to lose, no sequence to desynchronise, and no state to persist
 * beyond the seed itself. Two runs agree because they evaluate the same function, not because they
 * replayed the same calls in the same order.
 *
 * <h2>What it must never depend on</h2>
 *
 * <ul>
 *   <li><b>No wall clock.</b> There is no time source in this class and no way to pass one. A value
 *       depends on the simulation tick, which is already persisted and already the world's clock.
 *   <li><b>No global or static random state.</b> There is no {@code static} mutable field, so two
 *       simulations in one JVM — two test worlds, a client and a server — cannot perturb each other,
 *       and no other code can perturb this.
 *   <li><b>No JVM collection iteration order.</b> A value is addressed by an explicit id, never by
 *       "the next one I happened to visit".
 *   <li><b>No Minecraft or client state.</b> The core is Minecraft-free and this class is part of
 *       that promise, enforced by the build's boundary check.
 * </ul>
 *
 * <h2>Not a general random library</h2>
 *
 * <p>The surface is one method, because one behaviour needed one method. There is no shuffle, no
 * distribution, no Gaussian, no builder: a wider API would invite uses nobody has asked for, and
 * each one would be a thing to specify, test and keep deterministic. The naming is deliberately
 * about the simulation's vocabulary ({@code stream}, {@code tick}, {@code subjectId}) rather than a
 * generator's, so a call site reads as a question about the world.
 */
public final class SimulationRandom {

    /**
     * Mixes one 64-bit value. The SplitMix64 finalizer: a bijection on {@code long} with good
     * avalanche, so neighbouring inputs produce unrelated outputs. Small, branch-free and
     * arithmetic-only, which is what keeps it identical on every platform and every JVM.
     */
    private static long mix(long value) {
        long z = value + 0x9E3779B97F4A7C15L;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    private final long seed;

    /**
     * @param seed the world's persisted random seed. Any {@code long} is legal, including negative
     *     ones: the value is only ever mixed, never compared or ordered, so the whole space is
     *     usable and no seed is special.
     */
    public SimulationRandom(long seed) {
        this.seed = seed;
    }

    /** The seed this source was built with. Persisted, and shown in the admin status output. */
    public long seed() {
        return seed;
    }

    /**
     * A deterministic non-negative value in {@code [0, bound)}.
     *
     * <p>The value is a pure function of the seed, the stream, the tick and the subject's id, so
     * asking for the same coordinates twice returns the same number forever, in this process or any
     * other, before or after a restart.
     *
     * @param bound exclusive upper bound; must be positive. One means the only possible answer is 0.
     * @param stream which part of the simulation is asking, so two systems drawing at the same tick
     *     for the same subject are uncorrelated. A constant per subsystem; see
     *     {@code docs/adr/0010-deterministic-randomness.md}.
     * @param tick the simulation tick, which positions the draw along the world's timeline
     * @param subjectId the id of the thing being drawn for, which makes the value independent of
     *     iteration order — asking "for settlement 7" does not depend on visiting it
     * @throws IllegalArgumentException if {@code bound} is not positive
     */
    public long nextLong(long bound, long stream, long tick, long subjectId) {
        if (bound < 1L) {
            throw new IllegalArgumentException("bound must be positive but was " + bound);
        }
        // Each coordinate is mixed in separately and the accumulator re-mixed, so the inputs cannot
        // bleed into one another by arithmetic accident. Modulo bias is irrelevant here: bounds are
        // tiny (a handful of outcomes) and reproducibility matters far more than a uniform draw.
        long mixed = mix(seed ^ mix(stream + 0x9E3779B97F4A7C15L));
        mixed = mix(mixed + tick);
        mixed = mix(mixed + subjectId);
        return Math.floorMod(mixed, bound);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof SimulationRandom random && random.seed == seed;
    }

    @Override
    public int hashCode() {
        return Long.hashCode(seed);
    }

    @Override
    public String toString() {
        return "SimulationRandom[seed=" + seed + ']';
    }

    /** Guards against a null seed arriving as a boxed {@link Long} from the persistence layer. */
    public static SimulationRandom of(Long seed) {
        return new SimulationRandom(Objects.requireNonNull(seed, "seed"));
    }
}
