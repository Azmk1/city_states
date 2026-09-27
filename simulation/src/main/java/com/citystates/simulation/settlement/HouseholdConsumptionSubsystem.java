package com.citystates.simulation.settlement;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.Subsystem;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.resource.ResourceKind;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Autonomous household food consumption: once per simulated in-game day, every settlement's
 * households demand food, and the settlement's ledger pays for as much of that demand as it can
 * afford.
 *
 * <p>This is the other half of the resource ledger's daily cycle.
 * {@link FoodProductionSubsystem} fills the store and this empties it, and the two run on the same
 * logical boundary with production first, so a day's harvest is available to eat that same day. See
 * {@code docs/adr/0024-household-consumption.md}.
 *
 * <p><b>What the demand rule is.</b> One unit per living household member per logical day. That is
 * the whole rule:
 *
 * <pre>
 *   householdDemand = number of the household's members who are alive
 *   settlementDemand = sum of householdDemand over the settlement's households
 * </pre>
 *
 * <p>A unit is an abstract simulation unit. It is not a meal, a kilogram, a calorie, a ration or a
 * day's real-world nutrition, and nothing in the model can convert it into one. What it means is
 * exactly: <i>one living modeled household member contributes one unit of daily food demand.</i> The
 * unit is named rather than dimensionless so that a later system needing a scale has an obvious
 * place to declare one.
 *
 * <p><b>Households are the source of demand, and membership is the whole criterion.</b> A member
 * counts if and only if they are alive. Nothing else changes a person's demand: not their
 * occupation, not their semantic location, not whether they are materialized, not their age, their
 * kinship role or their workplace. A laborer at work, the same laborer at home and the same laborer
 * at the settlement all demand one unit, which keeps consumption independent of the daily routine's
 * phase boundaries for the same reason production is
 * ({@link FoodProductionSubsystem}).
 *
 * <p><b>A dead member demands nothing but stays a member.</b> A death is a retained identity, not a
 * deletion, so the household keeps them on its member list forever; this pass consults each member's
 * current liveness rather than editing the household. Nothing here removes anybody from anything.
 *
 * <p><b><u>People with no household are excluded, and that is a stated limitation.</u></b> A living
 * person who belongs to no household generates <i>no</i> demand. That is not an oversight and it is
 * not a claim that hungry people do not need to eat: the V0 rule counts household members because
 * households are the only membership structure the model has that is meant to describe who lives
 * with whom, and counting unhouseholded people through some other path would be inventing a second
 * definition of who counts. It means a settlement's demand is a <i>lower bound</i>, and
 * {@code /citystates resource info} says so. Household formation — who gets a household, and when —
 * is a human-structure decision that belongs to its own task, and closing this gap deliberately is
 * how that task would start.
 *
 * <p><b>The ledger is pooled at the settlement, not owned by households.</b> There is deliberately
 * no household food inventory, no household pantry and no private share. A household derives a
 * demand; the settlement's single ledger pays for it. So the settlement's food is shared by
 * definition, and no household ends up owning what it was given.
 *
 * <p><b>Scarcity is ordinary world state, not an error.</b> For each settlement:
 *
 * <pre>
 *   consumed  = min(demand, available)
 *   shortfall = demand - consumed
 * </pre>
 *
 * <p>The affordable amount is computed <i>here</i>, before anything is requested, and exactly that
 * amount is debited. The ledger is therefore never asked for money it does not have, never goes
 * negative, and a settlement with an empty store simply consumes nothing — the pass still succeeds.
 * This is why {@link Settlements#debitResource}'s strict overdraft refusal is not used directly here:
 * a shortage is a fact about the world, and turning one into a failed simulation pass would make
 * hunger crash the simulation. A zero store is not a zero-order pass either; it is a pass that
 * consumed nothing and is short by its whole demand.
 *
 * <p><b>A shortage is divided between households, proportionally.</b> The settlement total above is
 * not just a number: it is divided, and
 * {@link HouseholdFoodAllocation#allocate} is the whole of how. Every household is given
 * {@code floor(demand * consumable / totalDemand)}, and the leftover single units go to the largest
 * remainders, ties broken on {@link com.citystates.simulation.household.HouseholdId}. So the units go
 * to households in proportion to how many living people each has, no household is credited more
 * than it asked for, and the allocations sum to exactly the number debited.
 *
 * <p>That is the <i>only</i> distinction this pass makes, and the proportional policy is a statement
 * about who absorbs a shortage — not about who deserves food. There is no household that is
 * prioritised, no ration policy, no eligibility test and no social ordering. Proportionality is
 * chosen precisely because it is the one rule that needs no judgement about who to favour: a
 * settlement whose people are not all in households is simply short by more, which is true and
 * visible rather than hidden behind a queue. See
 * {@code docs/adr/0025-household-food-allocation.md}.
 *
 * <p><b>What a shortfall does: nothing yet.</b> It is computed, reported and tested, and then
 * dropped. There is no starvation counter, no hunger state, no health effect, no mortality and no
 * accumulated food debt — none of those is persisted and none is modelled. A household that receives
 * less than it asked for is now a <i>named, per-household</i> fact for the length of one pass, and
 * the slice still deliberately leaves what follows from that unwritten, because a consequence of
 * hunger is a modelling decision about people, not a detail of an accounting system. See
 * {@code docs/adr/0024-household-consumption.md}.
 *
 * <p><b>The allocation is also what each household remembers.</b> From the same one result, each
 * household records its last demand, its last allocation, and how many consecutive days it has been
 * short — see {@link com.citystates.simulation.household.FoodSecurity}. It is a memory of food-security
 * <i>experience</i> and nothing more: no rule reads it, so a household short for a hundred days is in
 * no worse a position than one fed yesterday, and the slice that decides what follows from a shortage
 * is the one that will have to earn it.
 *
 * <p>One O(membership) pass derives every settlement's household demands, each settlement's demands
 * are allocated, and the two commits — the affordable debits and the households' records — are applied
 * from that single result. The world is never consulted: the member liveness this needs is already on
 * the person records, so a settlement whose every chunk is unloaded and whose people are all abstract
 * eats exactly as it should. No history fact is recorded, because ordinary daily eating is a state
 * change and not an event worth remembering.
 */
public final class HouseholdConsumptionSubsystem implements Subsystem {

    public static final String ID = "household-consumption";

    /**
     * Runs after {@link FoodProductionSubsystem} and before anything else, on the shared daily
     * boundary.
     *
     * <p>Production claims {@code FoodProductionSubsystem.ORDER} and this claims
     * {@link #ORDER}, and {@link com.citystates.simulation.WorldSimulation} refuses to construct a
     * simulation whose subsystem list is not non-decreasing in it. So "a day's harvest is available
     * to eat that same day" is enforced at construction rather than resting on the order two names
     * happen to be written in.
     */
    public static final int ORDER = FoodProductionSubsystem.ORDER + 1;

    @Override
    public String id() {
        return ID;
    }

    /**
     * Once per logical day, on the same boundary as the production pass.
     *
     * <p>Sharing a boundary is the point: production then consumption is one daily balance, and
     * between them this subsystem performs no work at all, so settlement count still contributes
     * nothing to an ordinary Minecraft tick.
     */
    @Override
    public long intervalTicks() {
        return SimulationTime.TICKS_PER_DAY;
    }

    @Override
    public int order() {
        return ORDER;
    }

    @Override
    public void tick(SimulationContext context) {
        Objects.requireNonNull(context, "context");
        Settlements settlements = context.settlements();
        Households households = context.households();

        Map<SettlementId, List<HouseholdFoodAllocation.Demand>> demandsBySettlement =
                demandsBySettlement(context);

        // One allocation per settlement, and the two things it decides are both read out of that one
        // result: the units leaving the store, and the experience each household is about to record.
        // Nothing recomputes the allocation, so the number debited and the number remembered cannot
        // come from two different calculations.
        List<Settlements.ResourceChange> spending = new ArrayList<>();
        List<Households.DailyFoodResult> experienced = new ArrayList<>();
        for (Settlement settlement : settlements.all()) {
            List<HouseholdFoodAllocation.Demand> demands = demandsBySettlement.get(settlement.id());
            if (demands == null || demands.isEmpty()) {
                continue;
            }
            long available = settlement.resources().quantity(ResourceKind.FOOD);
            HouseholdFoodAllocation allocation = HouseholdFoodAllocation.allocate(settlement.id(),
                    available, demands);
            if (allocation.consumable() > 0L) {
                spending.add(Settlements.ResourceChange.debit(settlement.id(), ResourceKind.FOOD,
                        allocation.consumable()));
            }
            for (HouseholdFoodAllocation.HouseholdShare share : allocation.households()) {
                experienced.add(new Households.DailyFoodResult(share.householdId(), share.demand(),
                        share.allocated()));
            }
        }

        // Both commits are the same daily event, and they are ordered deliberately. The food-security
        // records are all built — and all validated — by the loop above, before either collection is
        // touched, so this second commit cannot refuse. That is what makes the pair whole-event
        // atomic for every failure that can actually occur: the debit either commits with every
        // household's record behind it, or neither happens. A refusal from the resource batch leaves
        // the households untouched, because no household commit has run yet.
        //
        // The one thing this cannot promise is atomicity across a hard process death between the two
        // commits. Two collections are one event and there is no transaction framework here; adding
        // one is not worth it for a window that costs a single day of food-security memory on a
        // crash, and the next day's result is re-derived from the households regardless.
        settlements.applyResourceChanges(spending);
        households.recordDailyFoodResults(experienced);
    }

    /**
     * Each settlement's households and what each of them demands, in one pass over the world.
     *
     * <p>Linear in the total membership, and deliberately not the other shape. The obvious
     * alternative — for each settlement, find its households and count their members — is quadratic
     * in a way that is easy to write by accident, because nothing on the settlement record points at
     * its households. Walking the households once and bucketing them by settlement is linear and
     * needs no index, and the measurement is in {@code docs/PERFORMANCE.md}.
     *
     * <p><b>A household with no living members is still listed, with a demand of zero.</b> That is
     * what makes "owed nothing and received nothing" an observable outcome rather than an absence,
     * and it costs one map entry. Zero-demand households cannot win a leftover unit either, because
     * a zero demand has a zero remainder.
     *
     * <p>Each member costs one map lookup for their current liveness. A member id the world no
     * longer holds is treated as not living, which is the honest reading of a person absent from the
     * people list: this pass asks whether a living person is eating, and a person who is not there is
     * not. The saved document refuses such a household at load, so the case cannot survive a
     * restart.
     */
    private static Map<SettlementId, List<HouseholdFoodAllocation.Demand>> demandsBySettlement(
            SimulationContext context) {
        Map<SettlementId, List<HouseholdFoodAllocation.Demand>> demands = new LinkedHashMap<>();
        for (Household household : context.households().all()) {
            demands.computeIfAbsent(household.settlementId(), key -> new ArrayList<>())
                    .add(new HouseholdFoodAllocation.Demand(household.id(),
                            livingMembers(context, household)));
        }
        return demands;
    }

    /**
     * One settlement's daily food allocation against its store as it stands now.
     *
     * <p>The same pure function the boundary calls, asked as a question. It is a diagnostic and a
     * test surface, and deliberately a <i>recomputation</i> rather than a remembered result: an
     * allocation is a function of the households, the people and the ledger, so there is nothing to
     * remember and nothing that could go stale. After a boundary has run, the store has already been
     * debited, so this answers "what would the next pass do from here" — which is what an operator
     * asking about a settlement wants, and what the command says it is.
     *
     * <p>It allocates nothing and debits nothing. The single daily pass is the only thing that
     * spends food.
     */
    public static HouseholdFoodAllocation allocationOf(SimulationContext context,
            SettlementId settlementId) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(settlementId, "settlementId");
        List<HouseholdFoodAllocation.Demand> demands = new ArrayList<>();
        for (Household household : context.households().all()) {
            if (household.settlementId().equals(settlementId)) {
                demands.add(new HouseholdFoodAllocation.Demand(household.id(),
                        livingMembers(context, household)));
            }
        }
        long available = context.settlements().resourcesOf(settlementId)
                .map(resources -> resources.quantity(ResourceKind.FOOD))
                .orElse(0L);
        return HouseholdFoodAllocation.allocate(settlementId, available, demands);
    }

    /**
     * One settlement's daily food demand: the living members of its households, summed.
     *
     * <p>A linear scan of the world's households, deliberately, and the reason is the same as
     * {@code SimulationCommands.factsAbout}: this exists for an operator's inspection command and for
     * tests, neither of which is a hot path, and a per-settlement household index would be a data
     * structure in service of a diagnostic. The daily pass does not call this — it derives every
     * settlement's demand in one walk — so the scan costs nothing at any settlement or household
     * count during ordinary simulation.
     */
    public static long dailyDemandOf(SimulationContext context, SettlementId settlementId) {
        return livingMemberCountOf(context, settlementId);
    }

    /**
     * How many living members the settlement's households have between them.
     *
     * <p>Identical to {@link #dailyDemandOf} because the V0 rate is exactly one unit per living
     * member, and the two are the same method so that a diagnostic printing both the member count
     * and the demand cannot show two numbers that disagree. They would begin to differ the moment
     * the rate is anything other than one, and at that point this becomes the second half of the
     * rule rather than an alias for it.
     */
    public static long livingMemberCountOf(SimulationContext context, SettlementId settlementId) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(settlementId, "settlementId");
        long demand = 0L;
        for (Household household : context.households().all()) {
            if (household.settlementId().equals(settlementId)) {
                demand += livingMembers(context, household);
            }
        }
        return demand;
    }

    /**
     * How many of one household's members are alive.
     *
     * <p>The one place the member rule is written, so the bulk pass, the query above and the
     * settlement food-stress view cannot disagree about what counts as an eater.
     */
    public static long livingMembers(SimulationContext context, Household household) {
        long living = 0L;
        for (PersonId member : household.members()) {
            Person person = context.persons().find(member).orElse(null);
            if (person != null && person.alive()) {
                living++;
            }
        }
        return living;
    }
}
