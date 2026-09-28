package com.citystates.simulation.settlement;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.Subsystem;
import com.citystates.simulation.person.OccupationKind;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.resource.ResourceKind;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Autonomous food production: once per simulated in-game day, every settlement harvests a quantity
 * of {@link ResourceKind#FOOD} derived from its subsistence capacity and the living laborers it
 * actually has, and credits it to its own resource ledger.
 *
 * <p>This is the first system in the model that creates anything. It is deliberately the smallest
 * thing that can honestly be called production, and every part of it is chosen to be replaceable
 * later rather than correct now. See {@code docs/adr/0023-food-production.md}.
 *
 * <p><b>What the number is.</b> A count of abstract logical units, credited to a settlement and
 * spendable by nothing. It is not kilograms, meals, calories, bushels or tonnes, and no operation
 * anywhere in the model can convert it into one. What it means operationally is exactly: "on this
 * day, this settlement's conditions and its living laborers yielded this many units." The unit is
 * named rather than dimensionless so that a later system which needs a scale has an obvious place to
 * declare one.
 *
 * <p><b>The rule.</b> Two terms and a minimum:
 *
 * <pre>
 *   laborTerm    = LABORERS_PER_FOOD_UNIT * livingLaborers
 *   capacityTerm = FOOD_UNITS_PER_CAPACITY * subsistenceCapacity
 *   produced     = min(laborTerm, capacityTerm)
 * </pre>
 *
 * <p>Both terms are real constraints and either can bind. A settlement with few workers is limited
 * by {@link #LABORERS_PER_FOOD_UNIT}: nobody farms what nobody farms. A settlement with abundant
 * workers is limited by {@link #FOOD_UNITS_PER_CAPACITY}: conditions cap what can be grown, so
 * hiring a thousandth laborer into a small place changes nothing. Both multipliers are named
 * constants, both are whole numbers, and neither is a claim about real agriculture.
 *
 * <p><b>Population does not appear in the formula.</b> A settlement's population is not a food
 * source, and tying the two together would make the ledger and the demographic step one feedback
 * loop with no input from the world. Labor is counted from <i>people holding the productive
 * occupation</i>, which is persistent state somebody set, not a number the settlement happens to
 * have.
 *
 * <p><b>Only {@link OccupationKind#LABORER} is productive.</b> A craftsman is not a farmer, and this
 * V0 vocabulary does not decide that a craft is unproductive in general — it decides that the model
 * has one productive role and no rule yet for what a craft contributes. A settlement of craftsmen
 * produces no food, and that is a recorded policy rather than an accident of the formula.
 *
 * <p><b>A worker is productive wherever they are.</b> A laborer must exist, be alive, belong to this
 * settlement and hold the occupation. They need not be {@code AT_WORK}, materialized, or standing
 * in a loaded chunk. The daily routine is a <i>location</i> system that moves people between two
 * semantic places on its own boundaries, and making the harvest depend on it would couple the ledger
 * to that schedule: at a tick where a work boundary and this pass coincide, the answer would depend
 * on which subsystem ran first. Occupation is productive membership; the routine is where somebody
 * is; only the first is a precondition for the second.
 *
 * <p><b>No randomness.</b> The whole pass is a function of the settlement records, the people
 * records and the clock. There is no draw, no {@link com.citystates.simulation.SimulationRandom}
 * stream and no per-worker accumulator, so two worlds in the same state produce the same food, and
 * a restart neither replays nor skips a harvest.
 *
 * <p>One O(people) pass buckets living laborers by settlement, one O(settlements) pass computes the
 * day's harvest, and the result is applied in a single batched commit, so the whole day's cost is
 * linear in the world. The apply step is the one place this file had a real choice about how to write
 * to a settlement collection, and the choice was made by measurement: a loop of single-settlement
 * credits costs 64.7 ms at 1,000 settlements and 6.4 s at 10,000, allocating 10.6 GiB at the latter.
 * See {@code Settlements#applyResourceChanges} and {@code docs/PERFORMANCE.md}.
 */
public final class FoodProductionSubsystem implements Subsystem {

    public static final String ID = "food-production";

    /**
     * Runs first on the shared daily boundary, before
     * {@link HouseholdConsumptionSubsystem} spends what this produces.
     *
     * <p>Declared rather than assumed: the ordering is checked by
     * {@link com.citystates.simulation.WorldSimulation} at construction, so a world that registered
     * consumption before production would be refused rather than quietly eating yesterday's harvest.
     */
    public static final int ORDER = 0;

    /**
     * Living laborers needed for one unit of food per day.
     *
     * <p>An obviously artificial division, in the same family as {@link Settlement#MAX_CAPACITY} and
     * {@link com.citystates.simulation.building.Construction#DEFAULT_REQUIRED_WORK}: a named number
     * so the rule is readable and adjustable, not a claim about how many people feed a settlement.
     * Changing it changes every world's history from the day it changed, which is why it is a
     * constant and not a persisted value.
     */
    public static final long LABORERS_PER_FOOD_UNIT = 2L;

    /**
     * Food units per unit of subsistence capacity, per day.
     *
     * <p>The environmental ceiling. It is what stops a settlement with unlimited workers and
     * unlimited capacity from producing unlimited food, and it is the only place capacity is read.
     * A capacity of zero produces nothing however many workers stand idle, which is the honest
     * reading of a place whose conditions sustain nobody.
     */
    public static final long FOOD_UNITS_PER_CAPACITY = 1L;

    @Override
    public String id() {
        return ID;
    }

    /**
     * Once per logical day, on the day boundary.
     *
     * <p>Once per logical day, on the day boundary, and for the same reason household consumption
     * shares it: a harvest is a coarse event, so between boundaries this subsystem performs no work at
     * all and a world's settlement count contributes nothing to an ordinary Minecraft tick.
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

        // One pass over the people, because the per-settlement query is a scan: asking every
        // settlement how many laborers it has would be one scan of the whole population per
        // settlement, and that is a second quadratic before any ledger is touched.
        Map<SettlementId, Integer> laborersBySettlement = countLaborersBySettlement(context);

        // Compute the whole day first, then apply it once. The two loops are linear in the world;
        // the apply step is the part that needed measuring, and it is a single batched commit rather
        // than one call per settlement for the reason recorded on applyResourceChanges.
        List<Settlements.ResourceChange> harvest = new ArrayList<>();
        for (Settlement settlement : settlements.all()) {
            int laborers = laborersBySettlement.getOrDefault(settlement.id(), 0);
            long produced = producedPerDay(settlement, laborers);
            if (produced > 0L) {
                harvest.add(Settlements.ResourceChange.credit(settlement.id(), ResourceKind.FOOD, produced));
            }
        }
        settlements.applyResourceChanges(harvest);
    }

    /**
     * The living productive workers of each settlement, in one pass over the people.
     *
     * <p>Counting is the whole of the labor model: a person contributes if and only if they are
     * alive, they hold {@link OccupationKind#LABORER}, and their settlement is the one asking. A dead
     * laborer keeps their occupation on the record and is absent from the count, exactly as they are
     * absent from {@code workersIn}.
     *
     * <p>The buckets are built here rather than reused from {@code Persons} because {@code
     * workersOfKind} scans every person for every call, and this pass makes one call per
     * settlement. The per-settlement query is still the right answer for a command that asks about
     * one settlement; a whole-world pass is the wrong shape for it.
     */
    private static Map<SettlementId, Integer> countLaborersBySettlement(SimulationContext context) {
        Map<SettlementId, Integer> counts = new HashMap<>();
        for (Person person : context.persons().all()) {
            if (person.alive() && person.occupation().kind() == OccupationKind.LABORER) {
                counts.merge(person.settlementId(), 1, Integer::sum);
            }
        }
        return counts;
    }

    /**
     * What one settlement harvests in one day, and the whole of the V1 rule.
     *
     * <p>Public and static so the formula is testable and inspectable on its own, and so a command
     * can show an operator what the next pass <i>will</i> produce without waiting for it.
     *
     * <p>Integer throughout. Both multiplications are exact-or-refuse: a term that would not fit a
     * {@code long} is a state the model cannot represent rather than a number to wrap, and it is
     * refused here — before any ledger is touched — rather than saturating to something plausible.
     * The {@code min} is a plain comparison, so the result is a term that was already representable.
     */
    public static long producedPerDay(Settlement settlement, long livingLaborers) {
        Objects.requireNonNull(settlement, "settlement");
        if (livingLaborers < 0L) {
            throw new IllegalArgumentException(
                    "livingLaborers must not be negative but was " + livingLaborers);
        }
        long laborTerm = Math.multiplyExact(livingLaborers, LABORERS_PER_FOOD_UNIT);
        long capacityTerm = Math.multiplyExact(settlement.subsistenceCapacity(), FOOD_UNITS_PER_CAPACITY);
        return Math.min(laborTerm, capacityTerm);
    }
}
