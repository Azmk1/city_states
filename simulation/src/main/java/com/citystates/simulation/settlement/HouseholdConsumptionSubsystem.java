package com.citystates.simulation.settlement;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.Subsystem;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.resource.ResourceKind;
import java.util.ArrayList;
import java.util.HashMap;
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
 * definition, and nothing in this pass distinguishes one household's portion from another's, allocates
 * a ration, or reports who went short.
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
 * <p><b>What a shortfall does: nothing yet.</b> It is computed, reported and tested, and then
 * dropped. There is no starvation counter, no hunger state, no health effect, no mortality and no
 * accumulated food debt — none of those is persisted and none is modelled. A settlement that ends the
 * day at zero food is in a genuinely different position from one that did not, and this slice
 * deliberately leaves what follows from that unwritten, because a consequence of hunger is a
 * modelling decision about people, not a detail of an accounting system. See
 * {@code docs/adr/0024-household-consumption.md}.
 *
 * <p>One O(membership) pass derives every settlement's demand, and the affordable debits are applied
 * in a single {@link Settlements#applyResourceChanges} commit. The world is never consulted: the
 * member liveness this needs is already on the person records, so a settlement whose every chunk is
 * unloaded and whose people are all abstract eats exactly as it should. No history fact is recorded,
 * because ordinary daily eating is a state change and not an event worth remembering.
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

        Map<SettlementId, Long> demandBySettlement = demandBySettlement(context);

        // Compute every affordable debit before asking for any of them, so a settlement short of
        // food requests only what it holds and the pass cannot fail for want of stock.
        List<Settlements.ResourceChange> spending = new ArrayList<>();
        for (Settlement settlement : settlements.all()) {
            long demand = demandBySettlement.getOrDefault(settlement.id(), 0L);
            if (demand <= 0L) {
                continue;
            }
            long available = settlement.resources().quantity(ResourceKind.FOOD);
            long consumed = Math.min(demand, available);
            if (consumed > 0L) {
                spending.add(Settlements.ResourceChange.debit(settlement.id(), ResourceKind.FOOD,
                        consumed));
            }
        }
        settlements.applyResourceChanges(spending);
    }

    /**
     * The daily food demand of every settlement that has households, in one pass.
     *
     * <p>Linear in the total membership, and deliberately not the other shape. The obvious
     * alternative — for each settlement, find its households and count their members — is quadratic
     * in a way that is easy to write by accident, because nothing on the settlement record points at
     * its households. Walking the households once instead is linear and needs no index, and the
     * measurement is in {@code docs/PERFORMANCE.md}.
     *
     * <p>Each member costs one map lookup for their current liveness. A member id the world no
     * longer holds is treated as not living, which is the honest reading of a person absent from the
     * people list: this pass asks whether a living person is eating, and a person who is not there is
     * not. The saved document refuses such a household at load, so the case cannot survive a
     * restart.
     */
    private static Map<SettlementId, Long> demandBySettlement(SimulationContext context) {
        Map<SettlementId, Long> demand = new HashMap<>();
        for (Household household : context.households().all()) {
            long living = livingMembers(context, household);
            if (living > 0L) {
                demand.merge(household.settlementId(), living, Long::sum);
            }
        }
        return demand;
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
     * <p>The one place the member rule is written, so the bulk pass and the query above cannot
     * disagree about what counts as an eater.
     */
    private static long livingMembers(SimulationContext context, Household household) {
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
