package com.citystates.simulation;

import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.demography.FertilityV1Policy;
import com.citystates.simulation.person.HumanTime;
import com.citystates.simulation.settlement.Settlement;
import java.util.Objects;
import java.util.Optional;

/**
 * How a world begins: the epoch a genuinely new simulation starts at, the discriminator that says
 * whether a world is genuinely new, and the one operation that gives it its initial state.
 *
 * <p>This is deliberately three members and not a framework. There is no initializer registry, no
 * bootstrap stage list, no hook and no plugin point: a world begins in exactly one way, on one path,
 * and the whole of it is a clock and one settlement. Anything more would be the generalized
 * infrastructure {@code AGENTS.md} refuses without a second caller, and no second caller exists.
 *
 * <h2>Founders predate the record, so the clock must be able to hold them</h2>
 *
 * <p>A founder is an identity that existed before the world's recorded history began
 * ({@code docs/adr/0046-founding-population-research.md}), which means their {@code birthAt} lies
 * <i>before</i> the first tick the simulation ever processes. {@link SimulationTime} refuses a
 * negative tick — a load-bearing invariant of the persistence format, the codec and every cadence
 * modulus — so the only way to represent a life that predates the record is for the record to begin
 * later than it does today. A genuinely new world therefore starts at {@link #EPOCH_TICKS} rather
 * than at zero; nothing about how an age is derived changes, and no second age representation is
 * introduced ({@code docs/adr/0036-human-time.md}).
 *
 * <p><b>The epoch is derived, and the derivation is the point.</b> It is the smallest whole number of
 * demographic windows that still contains the oldest age A6.1 authorised — so it is non-negative,
 * an exact multiple of the window both demographic rules fire on, and large enough that no authorised
 * founder needs a birth before the world. All three are asserted as relationships to
 * {@link HumanTime#DAYS_PER_YEAR}, {@link SimulationTime#TICKS_PER_DAY} and
 * {@link FertilityV1Policy#EVALUATION_WINDOW_DAYS} rather than as a literal.
 *
 * <p><b>Legacy worlds are not moved.</b> The epoch is applied by {@link #bootstrap}, which runs only
 * for a genuinely new world. A migration stamps a version and carries the payload forward; it never
 * touches the clock, and a world that already has a tick keeps it.
 *
 * <h2>Once, and only for a world that has no record</h2>
 *
 * <p>The law is that a legacy empty world must never become a fresh world merely by being migrated
 * and restarted. Nothing in a document's <i>contents</i> can distinguish those two worlds — a
 * schema-22 world with a settlement and nobody in it is byte-for-byte a fresh empty one — and neither
 * can its schema version, because a migrated world is stamped with the current version exactly as a
 * bootstrapped one is. What can distinguish them is whether this world has ever been
 * <i>recorded</i>, and that is a fact the world's save directory holds: {@link #isGenuinelyNew} is
 * asked with whether a simulation document exists on disk, and answers yes only when it does not.
 *
 * <p>The durable marker is therefore the world's own file. It is not a new persisted field, it is not
 * a stamp, and it cannot go stale: the first flush after bootstrap writes it, and from then on every
 * restart reads a world that has been recorded and refuses to bootstrap it again. If the process dies
 * before that first flush, nothing was persisted, the document is still absent, and the bootstrap
 * re-runs and produces the identical world — which is a retry, not a second beginning.
 * See {@code docs/adr/0048-fresh-world-bootstrap.md}.
 *
 * <p><b>What it does not do.</b> It creates no people, calls no founding commit, records no history,
 * registers no subsystem, reads no player, chunk or entity, and invents no name or position: the
 * settlement it creates is host to whoever A6.4 decides the world should begin with, and carries
 * whatever location and name its caller truthfully has. See
 * {@code docs/adr/0047-batched-founding-commit.md} for the population mechanism this deliberately
 * leaves untouched.
 */
public final class FreshWorld {

    /**
     * The oldest founding age A6.1 authorised, in logical years.
     *
     * <p>A6.1's founding distribution is stratified into bands whose oldest is {@code 75+}, and the
     * research fixed eighty years as the bound the epoch must cover. It is restated here rather than
     * read from a policy because no founding policy exists yet — A6.4 owns it — and this constant is
     * the epoch's own requirement, not a claim about who a world begins with.
     */
    public static final long MAX_FOUNDING_AGE_YEARS = 80L;

    /**
     * The demographic window the epoch must be a whole multiple of.
     *
     * <p>Fertility's window, referenced rather than restated, because it is the cadence rule both
     * demographic subsystems already fire on ({@code currentTick % intervalTicks() == 0}) and a
     * second copy of the number is exactly how an epoch would silently stop landing on a boundary.
     * Mortality's window is the same thirty days today, and a test asserts the two agree: if they ever
     * diverge, the epoch must be revisited rather than quietly satisfying one rule and straddling the
     * other.
     */
    public static final long DEMOGRAPHIC_WINDOW_DAYS = FertilityV1Policy.EVALUATION_WINDOW_DAYS;

    /** The days of history the epoch must contain: the oldest authorised founder's whole life. */
    private static final long REQUIRED_EPOCH_DAYS = HumanTime.DAYS_PER_YEAR * MAX_FOUNDING_AGE_YEARS;

    /**
     * How many whole demographic windows that is, rounded <b>up</b>.
     *
     * <p>Rounded up and not down, because rounding down would leave an eighty-year-old founder
     * requiring a birth before the world began — the exact impossibility the epoch exists to remove.
     */
    public static final long EPOCH_WINDOWS =
            (REQUIRED_EPOCH_DAYS + DEMOGRAPHIC_WINDOW_DAYS - 1L) / DEMOGRAPHIC_WINDOW_DAYS;

    /**
     * The tick a genuinely new world begins at: {@code 974 × 30 days = 701,280,000}.
     *
     * <p>Because it is an exact multiple of the demographic window, the first tick a fresh world
     * processes is the boundary <i>plus one</i> ({@code WorldSimulation.tick()} advances the clock
     * first and then dispatches on the new value), so no demographic rule fires on a world's first
     * tick and its people get one full window before their first opportunity. That is a consequence
     * of the arithmetic and not a special case in either subsystem; it is pinned by a test.
     */
    public static final long EPOCH_TICKS =
            EPOCH_WINDOWS * DEMOGRAPHIC_WINDOW_DAYS * SimulationTime.TICKS_PER_DAY;

    private FreshWorld() {
    }

    /**
     * The clock position a genuinely new world begins at.
     *
     * <p>A fresh {@link SimulationTime} rather than a shared instance, so nothing can hand out a
     * mutable or identity-shared clock: {@code SimulationTime} is immutable, and building one here
     * keeps the epoch a value rather than a variable.
     */
    public static SimulationTime epoch() {
        return SimulationTime.of(EPOCH_TICKS);
    }

    /**
     * Whether this is a genuinely new world, as opposed to an existing one that merely contains
     * nothing.
     *
     * <p><b>Both arguments are required, and neither is sufficient.</b> Whether a document exists on
     * disk is what separates a world that has never been recorded from one that has, whatever its
     * contents and whatever schema version it carries. The document's own emptiness is what stops the
     * other direction being wrong: a read that failed, or a state that somehow holds content without a
     * recorded document, is refused rather than bootstrapped, so the answer can only be yes for a
     * world that is both unrecorded <i>and</i> empty.
     *
     * <p>The two cases this repository cares about answer as they must. A schema-22 world that is
     * migrated, saved and restarted has a document on disk and answers no on every boot after the
     * first — the law that a legacy empty world never becomes a fresh one. A world with no document
     * answers yes exactly once, because the first flush writes one.
     *
     * <p>It is deliberately not a content test on people: an empty {@code Persons} would also be true
     * of a world that has never had anyone, and of a world whose every person has died, and it cannot
     * tell either from a legacy world holding a settlement and nobody — {@code docs/adr/0047}'s
     * guard is a safety invariant of the founding transaction and not an activation rule, which is
     * why this question is asked about the record instead.
     *
     * @param documentOnDisk whether this world's simulation document exists on disk
     * @param loaded the document the load path produced, whether read or created
     */
    public static boolean isGenuinelyNew(boolean documentOnDisk, SimulationData loaded) {
        Objects.requireNonNull(loaded, "loaded");
        return !documentOnDisk
                && loaded.isCurrent()
                && loaded.tick() == 0L
                && loaded.settlements().isEmpty()
                && loaded.people().isEmpty()
                && loaded.buildings().isEmpty()
                && loaded.households().isEmpty()
                && loaded.history().isEmpty();
    }

    /**
     * Gives a genuinely new world its initial state: the epoch, and the settlement that will host
     * whoever the world begins with.
     *
     * <p><b>This is initial state, not an event.</b> It writes <b>no history</b>: no
     * {@code SettlementFounded} fact, because the world's own beginning is not something the world
     * recorded happening, exactly as a founder is not a birth it witnessed
     * ({@code docs/adr/0046-founding-population-research.md},
     * {@code docs/adr/0047-batched-founding-commit.md}). {@code WorldSimulation.foundSettlement} is
     * the <i>observed</i> founding transaction and still records what it does; this path is not it,
     * and a caller that wants a recorded founding should call that one.
     *
     * <p>The settlement is created through the ordinary allocator, so it is id 1 in a world that has
     * none — not because {@code 1} is hardcoded, but because {@code max(existing) + 1} of an empty
     * world is 1 and there is one identity mechanism, not two.
     *
     * <p><b>It invents neither a name nor a location.</b> The name is absent, because the model has
     * no name for a place it has just begun in and a generated label would be canonical truth about
     * culture that no rule decided — the same refusal ADR-0041 made for people, now available to
     * settlements (schema 23). The location is the caller's, and the caller's only truthful source for
     * a new world is the world itself.
     *
     * <p><b>It refuses a world that has begun.</b> Any settlement, any person, or any clock that is
     * not at the origin is a world this is not allowed to initialize: bootstrap is not a repair, and
     * refusing is what makes a mistake here a loud failure rather than a second beginning grafted onto
     * a living world.
     *
     * @param simulation the world to initialize; it must be empty and at tick zero
     * @param location where the initial settlement is; never invented by this method
     * @return the settlement that was created, already present in the world
     * @throws IllegalStateException if the world already holds a settlement or a person, or its clock
     *     has already moved
     */
    public static Settlement bootstrap(WorldSimulation simulation, WorldPosition location) {
        Objects.requireNonNull(simulation, "simulation");
        Objects.requireNonNull(location, "location");
        if (!simulation.settlements().isEmpty() || !simulation.persons().isEmpty()) {
            throw new IllegalStateException("a fresh world bootstrap creates a world's initial"
                    + " settlement, but this world already holds " + simulation.settlements().size()
                    + " settlement(s) and " + simulation.persons().size() + " person(s); a world that"
                    + " exists is not initialized");
        }
        if (simulation.tickCount() != 0L) {
            throw new IllegalStateException("a fresh world bootstrap begins a world at tick 0, but this"
                    + " world's clock is already at tick " + simulation.tickCount()
                    + ", so it has begun and is not being bootstrapped");
        }
        simulation.restoreTick(EPOCH_TICKS);
        return simulation.settlements().create(Optional.empty(), epoch(), location);
    }
}
