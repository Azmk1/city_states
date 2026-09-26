package com.citystates.simulation.settlement;

import com.citystates.simulation.household.HouseholdId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * One settlement's daily food allocation: what each of its households was owed, what it received,
 * and what it went without.
 *
 * <p>This is the result of a single deterministic accounting event — the daily boundary at which
 * {@code household-consumption} divides a settlement's food between the households that need it. It
 * is a <b>value</b>. It owns no state, is derived entirely from canonical records, and is not
 * persisted: nothing here is canonical that is not already derivable from the households, the people
 * and the ledger. See {@code docs/adr/0025-household-food-allocation.md}.
 *
 * <h2>The policy is proportional, and only proportional</h2>
 *
 * <p>For a settlement with households demanding {@code d_i} and a store of {@code available}:
 *
 * <pre>
 *   totalDemand = sum of d_i
 *   consumable  = min(totalDemand, available)
 *   base_i      = floor(d_i * consumable / totalDemand)
 *   remaining   = consumable - sum of base_i
 * </pre>
 *
 * <p>and then {@code remaining} single units go, one each, to the households with the largest
 * {@code d_i * consumable mod totalDemand}, ties broken by ascending {@link HouseholdId}. So the
 * answer is <b>exactly</b> {@code sum(allocated) == consumable} — the units either go to households or
 * they stay in the store, and none is invented and none is lost. Every share also satisfies
 * {@code 0 <= allocated <= demand}, so a household can never be credited food it did not ask for.
 *
 * <p>Proportional rather than first-come or equal-shares because it is the only one of the three that
 * does not need a judgement about who to prioritise: it is the unique allocation, up to ties, that
 * treats a household of six and a household of two in proportion to the mouths rather than deciding
 * between them. It is not a claim that six people need three times what two people need — under V0
 * every person needs exactly one unit, and proportionality is only about *who absorbs a shortage*,
 * not about what anyone needs.
 *
 * <h2>Arithmetic is exact, or the allocation is refused</h2>
 *
 * <p>No floating point anywhere, and no saturation. The product {@code d_i * consumable} is computed
 * in {@code long} arithmetic and is exact whenever
 * {@code totalDemand <= floor(sqrt(Long.MAX_VALUE))}, which is the bound this class checks. Past
 * that bound the product is not representable, and rather than switch to a different algorithm — or
 * to {@code BigInteger}, or to a double — {@link #allocate} <b>refuses</b>. A settlement with three
 * billion living household members does not exist, and a rule that quietly changes its arithmetic at
 * a threshold is the kind of rule that produces a different answer on a different JVM.
 *
 * <p>Both total accumulations use {@link Math#addExact}, so even the demand total refuses to wrap,
 * and the constructor re-checks the allocation's own invariants — which is what makes a remainder
 * off-by-one a construction failure rather than food appearing from nowhere in a save file.
 */
public record HouseholdFoodAllocation(SettlementId settlementId, long totalDemand, long consumable,
        long available, List<HouseholdShare> households) {

    /**
     * The largest total demand whose proportional product is still exact in {@code long}
     * arithmetic: {@code floor(sqrt(Long.MAX_VALUE))}, the point past which
     * {@code demand * consumable} can exceed {@link Long#MAX_VALUE} even though both factors are
     * individually fine.
     *
     * <p>{@code 3037000499^2 = 9223372030926249001}, which fits; {@code 3037000500^2} does not.
     */
    public static final long MAX_EXACT_TOTAL_DEMAND = 3_037_000_499L;

    public HouseholdFoodAllocation {
        Objects.requireNonNull(settlementId, "settlementId");
        Objects.requireNonNull(households, "households");
        if (totalDemand < 0L) {
            throw new IllegalArgumentException(
                    "total demand must not be negative but was " + totalDemand);
        }
        if (available < 0L) {
            throw new IllegalArgumentException("available food must not be negative but was " + available);
        }
        if (consumable < 0L || consumable > totalDemand || consumable > available) {
            throw new IllegalArgumentException("consumable " + consumable + " is not between 0 and"
                    + " total demand " + totalDemand + " and available " + available);
        }

        // The two invariants that make this a result rather than a claim. Both are O(households) and
        // both are checked here rather than only in a test, because a largest-remainder
        // implementation that is one unit out would otherwise produce a save file whose food
        // disagrees with itself, and that is a far more expensive bug to find later.
        long allocatedTotal = 0L;
        long demandTotal = 0L;
        Set<HouseholdId> seen = new HashSet<>();
        for (HouseholdShare share : households) {
            Objects.requireNonNull(share, "share");
            if (!seen.add(share.householdId())) {
                throw new IllegalArgumentException("household " + share.householdId().value()
                        + " appears twice in one allocation");
            }
            if (share.demand() < 0L || share.allocated() < 0L) {
                throw new IllegalArgumentException("household " + share.householdId().value()
                        + " has a negative demand " + share.demand() + " or allocation "
                        + share.allocated());
            }
            if (share.allocated() > share.demand()) {
                throw new IllegalArgumentException("household " + share.householdId().value()
                        + " was allocated " + share.allocated() + " against a demand of "
                        + share.demand());
            }
            if (share.shortfall() != share.demand() - share.allocated()) {
                throw new IllegalArgumentException("household " + share.householdId().value()
                        + " has a shortfall of " + share.shortfall() + " that is not its demand "
                        + share.demand() + " minus its allocation " + share.allocated());
            }
            allocatedTotal = Math.addExact(allocatedTotal, share.allocated());
            demandTotal = Math.addExact(demandTotal, share.demand());
        }
        if (allocatedTotal != consumable) {
            throw new IllegalArgumentException("the households' allocations total " + allocatedTotal
                    + " but " + consumable + " food were consumed");
        }
        if (demandTotal != totalDemand) {
            throw new IllegalArgumentException("the households' demands total " + demandTotal
                    + " but the settlement's total demand is " + totalDemand);
        }
        households = List.copyOf(households);
    }

    /**
     * One household's demand for the day, before anything is allocated.
     *
     * <p>The input to {@link #allocate}, and deliberately nothing else: no settlement, no position,
     * no weight. A demand is a household and a count of living members, and the settlement is passed
     * once to the allocation rather than repeated on every row.
     */
    public record Demand(HouseholdId householdId, long demand) {

        public Demand {
            Objects.requireNonNull(householdId, "householdId");
            if (demand < 0L) {
                throw new IllegalArgumentException("household " + householdId.value()
                        + " cannot demand a negative amount, but " + demand);
            }
        }
    }

    /**
     * One household's outcome: what it asked for, what it got, and what it went without.
     *
     * <p>{@code shortfall} is stored rather than derived so that a reader, a command and a later
     * consequence subsystem all read the same field rather than each re-deriving it — but the
     * constructor refuses any shortfall that is not exactly {@code demand - allocated}, so the three
     * can never disagree.
     */
    public record HouseholdShare(HouseholdId householdId, long demand, long allocated,
            long shortfall) {

        /** Whether this household received everything it asked for. */
        public boolean fullyFulfilled() {
            return allocated == demand;
        }

        /**
         * The share of its demand this household was given, as a fraction in {@code [0, 1]}.
         *
         * <p>A derived, diagnostic-only convenience. There is no unit and no ration: it says how much
         * of what was asked for arrived, and nothing more. A zero-demand household answers
         * {@code 1}, because a household owed nothing and missed nothing.
         */
        public double fulfillmentRatio() {
            return demand == 0L ? 1.0d : (double) allocated / (double) demand;
        }
    }

    /**
     * Divides {@code available} food between {@code demands} in proportion to them.
     *
     * <p>A pure function of its arguments. It reads nothing, mutates nothing, and depends on no
     * clock, which is what lets a command, a test and a later consequence subsystem all call it and
     * be certain they are asking the same question.
     *
     * <p><b>The order of {@code demands} cannot affect the result.</b> The households are sorted by
     * {@link HouseholdId} before the answer is assembled, and the only other ordering — the ranking
     * that hands out the leftover single units — is a total order, because it breaks its ties on
     * {@code HouseholdId} too. So hash order, map order, insertion order and JVM order have no path
     * to the output, and two worlds holding the same households in a different order get an equal
     * allocation. That is a property worth stating rather than a coincidence worth hoping for.
     *
     * @param settlementId whose allocation this is, carried so a result can name its own settlement
     * @param available food the settlement holds now, i.e. after the day's production
     * @param demands one entry per household of the settlement; a household with no living members
     *     contributes a demand of zero and is still listed, so that "owed nothing, received
     *     nothing" is visible rather than absent
     * @return the allocation, in ascending {@link HouseholdId} order
     * @throws IllegalArgumentException if a demand is negative, a household is listed twice, the
     *     demand total would not fit a {@code long}, or the total demand is past
     *     {@link #MAX_EXACT_TOTAL_DEMAND} and the proportional product could not be computed exactly
     * @throws ArithmeticException if the totals cannot be accumulated without wrapping
     */
    public static HouseholdFoodAllocation allocate(SettlementId settlementId, long available,
            List<Demand> demands) {
        Objects.requireNonNull(settlementId, "settlementId");
        Objects.requireNonNull(demands, "demands");
        if (available < 0L) {
            throw new IllegalArgumentException("available food must not be negative but was " + available);
        }

        long totalDemand = 0L;
        for (Demand demand : demands) {
            Objects.requireNonNull(demand, "demand");
            totalDemand = Math.addExact(totalDemand, demand.demand());
        }

        // A settlement whose households ask for more than this cannot be allocated exactly, and this
        // refuses rather than reaching for a different arithmetic. Checked before any canonical
        // state is touched, which is the only place a refusal is cheap.
        if (totalDemand > MAX_EXACT_TOTAL_DEMAND) {
            throw new IllegalArgumentException("settlement " + settlementId.value() + " has a total"
                    + " household food demand of " + totalDemand + ", past the exact-arithmetic bound"
                    + " of " + MAX_EXACT_TOTAL_DEMAND + "; the proportional allocation would not be"
                    + " computable without rounding");
        }

        if (totalDemand == 0L) {
            // Nothing is owed, so nothing moves. The households are still listed, so a command
            // distinguishes "no households" from "households, none of whom has anybody in it".
            List<HouseholdShare> empty = new ArrayList<>(demands.size());
            for (Demand demand : demands) {
                empty.add(new HouseholdShare(demand.householdId(), 0L, 0L, 0L));
            }
            return new HouseholdFoodAllocation(settlementId, 0L, 0L, available, empty);
        }

        long consumable = Math.min(totalDemand, available);

        // Household id order, so the result is a function of the *set* of demands and not of the
        // order they arrived in.
        List<Demand> byId = new ArrayList<>(demands);
        byId.sort(Comparator.comparingLong(demand -> demand.householdId().value()));

        // base_i = floor(d_i * consumable / totalDemand). Exact: both factors are at most
        // totalDemand, which was checked to be at most MAX_EXACT_TOTAL_DEMAND, so the product fits.
        List<HouseholdShare> shares = new ArrayList<>(byId.size());
        List<Candidate> candidates = new ArrayList<>(byId.size());
        long baseTotal = 0L;
        for (int index = 0; index < byId.size(); index++) {
            Demand demand = byId.get(index);
            long product = demand.demand() * consumable;
            long base = product / totalDemand;
            baseTotal = Math.addExact(baseTotal, base);
            shares.add(new HouseholdShare(demand.householdId(), demand.demand(), base, 0L));
            candidates.add(new Candidate(index, product % totalDemand, demand.householdId()));
        }

        // The fractional parts sum to an integer below the number of households, so there are always
        // fewer leftover units than there are households to possibly receive one.
        long remaining = consumable - baseTotal;
        if (remaining > 0L) {
            candidates.sort(Comparator.comparingLong(Candidate::remainder).reversed()
                    .thenComparingLong(candidate -> candidate.id().value()));
            for (int index = 0; index < remaining; index++) {
                Candidate winner = candidates.get(index);
                HouseholdShare share = shares.get(winner.position());
                shares.set(winner.position(), new HouseholdShare(share.householdId(), share.demand(),
                        share.allocated() + 1L, 0L));
            }
        }

        List<HouseholdShare> settled = new ArrayList<>(shares.size());
        for (HouseholdShare share : shares) {
            settled.add(new HouseholdShare(share.householdId(), share.demand(), share.allocated(),
                    share.demand() - share.allocated()));
        }
        return new HouseholdFoodAllocation(settlementId, totalDemand, consumable, available, settled);
    }

    /** One household's claim on a leftover unit, as an ordering key for the ranking above. */
    private record Candidate(int position, long remainder, HouseholdId id) {
    }

    /**
     * The total allocated, which is the number of units that left the settlement's store.
     *
     * <p>Derived rather than stored: it is {@link #consumable} by the invariant, and storing a second
     * copy of a number the record already holds is how two copies come to disagree.
     */
    public long totalAllocated() {
        return consumable;
    }

    /**
     * The total unfulfilled demand across the settlement, which is exactly what a fuller store would
     * have had to buy.
     */
    public long totalShortfall() {
        return totalDemand - consumable;
    }

    /** One household's share, or empty for a household this settlement does not have. */
    public Optional<HouseholdShare> shareOf(HouseholdId householdId) {
        Objects.requireNonNull(householdId, "householdId");
        for (HouseholdShare share : households) {
            if (share.householdId().equals(householdId)) {
                return Optional.of(share);
            }
        }
        return Optional.empty();
    }

    /** What one household was allocated, or zero for a household this settlement does not have. */
    public long allocatedTo(HouseholdId householdId) {
        return shareOf(householdId).map(HouseholdShare::allocated).orElse(0L);
    }

    /** What one household went without, or zero for a household this settlement does not have. */
    public long shortfallOf(HouseholdId householdId) {
        return shareOf(householdId).map(HouseholdShare::shortfall).orElse(0L);
    }

    /** The households that received less than they asked for, in id order. */
    public List<HouseholdShare> shortfalls() {
        List<HouseholdShare> unfilled = new ArrayList<>();
        for (HouseholdShare share : households) {
            if (!share.fullyFulfilled()) {
                unfilled.add(share);
            }
        }
        return List.copyOf(unfilled);
    }
}
