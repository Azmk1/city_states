package com.citystates.simulation.settlement;

import com.citystates.simulation.household.FoodSecurity;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.ToLongFunction;

/**
 * One settlement's current food stress, derived from its households' own food-security records and
 * their living membership.
 *
 * <p>This is the settlement-level reading of the household memory that
 * {@code docs/adr/0026-household-food-security.md} and
 * {@code docs/adr/0027-shortage-episodes.md} introduced. It is a <b>view, not state</b>: a pure
 * function of what the households already record, computed on demand, persisted nowhere, cached
 * nowhere and never written to a save file. Nothing canonical is added, so a save and a reload of
 * unchanged canonical state produce this value identically — there is nothing here to preserve.
 *
 * <h2>What it answers, and what it deliberately does not</h2>
 *
 * <p>One household's record says that household was short. This value answers the question the
 * household records cannot: whether the settlement's shortage is <b>isolated</b> — one household,
 * briefly — or <b>widespread and sustained</b> — most households, deep into an episode. It exists so
 * the eventual decision about what a settlement-wide shortage means can be made against a number
 * rather than a guess.
 *
 * <p>It is <b>not</b> a famine declaration, and it holds nothing from which one follows. There is no
 * {@code NORMAL}/{@code STRESSED}/{@code CRISIS}/{@code FAMINE} label and no 0–100 score, because
 * both of those would be policy about how much deprivation counts as a crisis, and no such policy
 * has been decided. The underlying numbers are the value; the classification is a later decision
 * that has not been made. Like the household record it reads, <b>nothing at all follows from this
 * view</b>: no death, no birth, no health, no migration, no unrest and no history fact.
 *
 * <h2>What "currently short" means</h2>
 *
 * <p>A household counts as currently short exactly when it {@linkplain FoodSecurity#inShortageEpisode()
 * is in an active shortage episode}: a consecutive run of days ending at its most recent observation
 * on which it was allocated less than it asked for, with a demand above zero. A household with no
 * observation does not count; a household with zero demand is not going without and does not count;
 * a household fully supplied yesterday does not count. The household record's own constructor
 * guarantees that a nonzero streak cannot exist without a short, positive-demand last day, so the
 * episode state is the membership rule — this view does not re-derive it with a second guard that
 * could one day disagree.
 *
 * <p>A household short when this state was recorded, but whose earlier episode depth was never
 * written (the schema 19 migration case), still counts as short, because the streak and the last day
 * are known and truthful. Its unknown depth is reported as unknown, not treated as zero — see
 * {@link #knownEpisode()}.
 *
 * <h2>What "affected people" means, and does not mean</h2>
 *
 * <p>{@link #affectedPeople()} is the count of <b>living members of currently-short households</b>,
 * and nothing more. It does <b>not</b> mean those people personally went without food, and no view
 * may claim it does: the household allocation distributes units to households, and no rule has ever
 * distributed a shortage to the individual members of one. A household of four receiving two units
 * could be two members fully fed and two with nothing, or a fifth of each member's need unmet —
 * the record does not know, so this value must not imply it. Dead members are never counted: they
 * are permanent members of the household, but a dead person does not eat.
 *
 * <p>It is also <b>not coverage of the settlement's aggregate population</b>. The only people this
 * view can reach are the living householded identities, because those are the only people the food
 * rule counts so far; the settlement's aggregate population and its living unhouseholded identities
 * are outside the food model entirely. {@link DemographicCoverage} exists to show that incompleteness
 * beside these numbers rather than leave an operator to mistake them for whole-settlement coverage.
 *
 * @param settlementId the settlement this view describes
 * @param households every household in it, however many, whatever their state
 * @param shortHouseholds those currently in an active shortage episode
 * @param affectedPeople living members of the short households; not "people who personally went
 *     without", which no rule has ever decided
 * @param currentDemand what the households asked for on their most recent completed day, summed
 * @param currentAllocated what they received that day, summed
 * @param currentShortfall the difference, derived on read and re-checked here
 * @param longestShortageStreak the longest currently-active streak, or zero when none is short
 * @param knownEpisode the summed episode depth of the short households whose depth is known, or
 *     empty when none is — see {@link EpisodeTotals} for what the totals do and do not cover
 * @param unknownEpisodeHouseholds how many short households carry an episode of unknown depth
 * @param shortHouseholdIds the short households ascending by id, for drill-down; ascending id is a
 *     reporting order and not a priority, because the model has no ration priority
 */
public record SettlementFoodStress(SettlementId settlementId, long households, long shortHouseholds,
        long affectedPeople, long currentDemand, long currentAllocated, long currentShortfall,
        long longestShortageStreak, Optional<EpisodeTotals> knownEpisode,
        long unknownEpisodeHouseholds, List<HouseholdId> shortHouseholdIds) {

    public SettlementFoodStress {
        Objects.requireNonNull(settlementId, "settlementId");
        Objects.requireNonNull(knownEpisode, "knownEpisode");
        Objects.requireNonNull(shortHouseholdIds, "shortHouseholdIds");
        if (households < 0L || shortHouseholds < 0L || affectedPeople < 0L) {
            throw new IllegalArgumentException(
                    "counts must not be negative but were " + households + " households, "
                            + shortHouseholds + " short, " + affectedPeople + " affected");
        }
        if (shortHouseholds > households) {
            throw new IllegalArgumentException(shortHouseholds + " short households cannot exceed "
                    + households + " households in the settlement");
        }
        if (currentDemand < 0L || currentAllocated < 0L) {
            throw new IllegalArgumentException("current-day demand " + currentDemand
                    + " and allocation " + currentAllocated + " must not be negative");
        }
        if (currentAllocated > currentDemand) {
            throw new IllegalArgumentException("current-day allocation " + currentAllocated
                    + " cannot exceed the demand " + currentDemand + " it was part of");
        }
        if (currentShortfall != currentDemand - currentAllocated) {
            throw new IllegalArgumentException("current-day shortfall " + currentShortfall
                    + " is not the demand " + currentDemand + " minus the allocation "
                    + currentAllocated);
        }
        if (longestShortageStreak < 0L) {
            throw new IllegalArgumentException(
                    "longest shortage streak must not be negative but was " + longestShortageStreak);
        }
        if (unknownEpisodeHouseholds < 0L) {
            throw new IllegalArgumentException("unknown episode households must not be negative but"
                    + " was " + unknownEpisodeHouseholds);
        }
        if (shortHouseholdIds.size() != shortHouseholds) {
            throw new IllegalArgumentException(shortHouseholdIds.size()
                    + " drill-down ids cannot describe " + shortHouseholds + " short households");
        }
        // The one consistency rule that is not visible in any single field: every household counted
        // as short contributes either to the known episode totals or to the unknown count, never to
        // neither and never to both. A view that violated this would be quietly double-counting a
        // household's deprivation or losing it, and either way the episode numbers would not mean
        // what they claim to mean.
        long known = knownEpisode.map(EpisodeTotals::households).orElse(0L);
        if (shortHouseholds != known + unknownEpisodeHouseholds) {
            throw new IllegalArgumentException(shortHouseholds + " short households do not split"
                    + " into " + known + " with known episode totals and "
                    + unknownEpisodeHouseholds + " with unknown ones");
        }
        // Ascending id is imposed here, once, rather than trusted from the caller: the factory
        // derives from collections whose order it does not control, and a caller that hands a list
        // in gets the same canonical order out.
        List<HouseholdId> sortedIds = shortHouseholdIds.isEmpty()
                ? List.of()
                : List.copyOf(shortHouseholdIds.stream()
                        .sorted(Comparator.comparingLong(HouseholdId::value))
                        .toList());
        shortHouseholdIds = sortedIds;
    }

    /**
     * The demand, allocation and shortfall of the short households whose episode depth is known.
     *
     * <p>Recorded as a nested record rather than three fields so that "some totals are known" and
     * "the totals" are one question with one answer, and so a caller cannot read the numbers without
     * also being able to ask how many households they cover.
     *
     * <p>These totals cover <b>only the households counted in {@code households}</b> here — that
     * count is part of the value, and a reader must use it. When
     * {@link SettlementFoodStress#unknownEpisodeHouseholds()} is above zero, the settlement's true
     * cumulative severity is bigger than these totals by an amount nobody recorded, and no ratio
     * printed from them is the settlement's ratio.
     *
     * @param households the currently-short households whose episode depth is known
     * @param demand total modelled demand across those households' current episodes
     * @param allocated total food allocated across those same episodes
     */
    public record EpisodeTotals(long households, long demand, long allocated) {

        public EpisodeTotals {
            if (households < 0L) {
                throw new IllegalArgumentException("known episode households must not be negative"
                        + " but was " + households);
            }
            if (demand < 0L || allocated < 0L) {
                throw new IllegalArgumentException("episode demand " + demand + " and allocation "
                        + allocated + " must not be negative");
            }
            if (allocated > demand) {
                throw new IllegalArgumentException("episode allocation " + allocated
                        + " cannot exceed its demand " + demand
                        + ": every day of every episode counted here was itself short");
            }
        }

        /** What the known episodes have gone without, derived and never stored. */
        public long shortfall() {
            return demand - allocated;
        }

        /**
         * The share of demand supplied across the <b>known</b> episodes, for diagnostic formatting.
         *
         * <p>Derived on read, never stored. Deliberately on this nested type rather than on
         * {@code SettlementFoodStress}, so the only episode ratio the type can offer is one that
         * names what it covers: a whole-settlement ratio in the presence of unknown episodes would
         * present a partial sum as a whole, which is the fabrication this view exists to refuse.
         */
        public double fulfillmentRatio() {
            return (double) allocated / (double) demand;
        }
    }

    /**
     * Whether this settlement has any shortage at all right now.
     *
     * <p>False for a settlement where every household is fed, unobserved or empty — the common case,
     * and the one a caller usually wants to skip past.
     */
    public boolean anyShortage() {
        return shortHouseholds > 0L;
    }

    /**
     * Derives one settlement's food stress from its households, their food-security records and the
     * liveness of their members.
     *
     * <p>{@code livingMembersOf} is asked once per household counted as short and must return the
     * number of that household's members that are alive. It is supplied rather than reached for so
     * that this factory is pure and testable without a world: the same derivation answers an
     * operator command, a test fixture and a future whole-world caller without any of them building
     * a {@code SimulationContext}.
     *
     * <p>The derivation walks the households once and adds as it goes, so it is O(households +
     * members of short households) and allocates nothing but the result and the drill-down list.
     * Households are visited in whatever order the caller's collection holds; every accumulated
     * total is order-independent addition, and the only order that survives into the result — the
     * drill-down ids — is imposed afterwards by the constructor's sort on the stable id. Neither
     * the world's insertion order nor a hash table's iteration order can reach the answer.
     *
     * @param settlementId the settlement this view describes
     * @param householdsOfSettlement every household in the settlement, any order
     * @param livingMembersOf the living member count of a household, asked only for short households
     * @return the settlement's current food stress
     */
    public static SettlementFoodStress of(SettlementId settlementId,
            Iterable<Household> householdsOfSettlement, ToLongFunction<Household> livingMembersOf) {
        Objects.requireNonNull(settlementId, "settlementId");
        Objects.requireNonNull(householdsOfSettlement, "householdsOfSettlement");
        Objects.requireNonNull(livingMembersOf, "livingMembersOf");

        long total = 0L;
        long shortTotal = 0L;
        long affected = 0L;
        long demand = 0L;
        long allocated = 0L;
        long longest = 0L;
        long knownHouseholds = 0L;
        long knownDemand = 0L;
        long knownAllocated = 0L;
        long unknownHouseholds = 0L;
        List<HouseholdId> shorts = new ArrayList<>();

        for (Household household : householdsOfSettlement) {
            Objects.requireNonNull(household, "household");
            total++;
            FoodSecurity security = household.foodSecurity();
            if (security.lastDay().isPresent()) {
                FoodSecurity.DailyAllocation day = security.lastDay().orElseThrow();
                demand = Math.addExact(demand, day.demand());
                allocated = Math.addExact(allocated, day.allocated());
            }
            // The membership rule in one question. FoodSecurity's constructor has already refused a
            // streak with no short, positive-demand day to end it on, so this is the whole rule and
            // not a partial copy of it.
            if (!security.inShortageEpisode()) {
                continue;
            }
            shortTotal++;
            shorts.add(household.id());
            affected = Math.addExact(affected, livingMembersOf.applyAsLong(household));
            longest = Math.max(longest, security.consecutiveShortageDays());
            Optional<FoodSecurity.ShortageEpisode> episode = security.shortageEpisode();
            if (episode.isPresent()) {
                knownHouseholds = Math.addExact(knownHouseholds, 1L);
                knownDemand = Math.addExact(knownDemand, episode.orElseThrow().demand());
                knownAllocated = Math.addExact(knownAllocated, episode.orElseThrow().allocated());
            } else {
                // A real shortage whose depth a pre-episode save never recorded. It counts as short
                // and it counts as unknown; it contributes nothing to the totals, because inventing
                // a number for it would put a guess inside a fact.
                unknownHouseholds = Math.addExact(unknownHouseholds, 1L);
            }
        }

        return new SettlementFoodStress(settlementId, total, shortTotal, affected, demand, allocated,
                demand - allocated, longest,
                knownHouseholds == 0L
                        ? Optional.empty()
                        : Optional.of(new EpisodeTotals(knownHouseholds, knownDemand, knownAllocated)),
                unknownHouseholds, shorts);
    }
}
