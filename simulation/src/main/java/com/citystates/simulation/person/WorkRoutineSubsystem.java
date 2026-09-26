package com.citystates.simulation.person;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.Subsystem;
import com.citystates.simulation.building.Building;
import com.citystates.simulation.household.Household;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The daily routine: a person with a job, a workplace and a home is at one of the two for the whole
 * of each phase, and the phase is a function of the clock rather than a timer on the person.
 *
 * <p>Three properties carry the design, and each is the reason the obvious smaller thing was not
 * done:
 *
 * <ul>
 *   <li><b>Coarse cadence.</b> One pass per phase, aligned to the phase boundary, so a person moves
 *       twice per logical day and the simulation pays nothing on the other 23,998 ticks. The pass is
 *       a single scan of the creation-ordered people; there is no per-tick work at any population.
 *       This is the same reason {@code ConstructionSubsystem} is not a tick method.
 *   <li><b>Derived phase, derived destination.</b> Which phase it is comes from the tick modulo the
 *       day, so a person carries no countdown, no schedule and no next-transition time, and a saved
 *       person is complete on its own. Reloading a world mid-phase therefore needs no repair and
 *       cannot produce a different answer for the same tick.
 *   <li><b>One batched commit.</b> Every eligible worker changes on the same tick, which is the
 *       first workload in the model where the per-record copy-on-write rebuild would be quadratic at
 *       a realistic population. The pass decides every move first and commits them in one rebuild.
 * </ul>
 *
 * <p>It asks the world nothing, decides nothing random, and records no history fact: a person
 * walking to work is state, not an event — see {@code docs/adr/0006-world-history.md}. A pass that
 * finds nothing to do is a scan and no mutation.
 */
public final class WorkRoutineSubsystem implements Subsystem {

    public static final String ID = "work-routine";

    /**
     * Ticks into the logical day at which the work phase begins: one third of the day.
     *
     * <p>An explicit fraction of the logical day, not a wall-clock hour. There is no calendar here:
     * the day is {@link SimulationTime#TICKS_PER_DAY} ticks and nothing knows what a real hour is.
     */
    public static final long WORK_START_TICKS_INTO_DAY = SimulationTime.TICKS_PER_DAY / 3L;

    /**
     * Ticks into the logical day at which the work phase ends: two thirds of the day.
     *
     * <p>Leaving the third part of the day free means the two home phases before and after work join
     * across the day rollover, so the rollover is not a boundary and costs no pass. Two boundaries
     * per day, two moves per worker per day.
     */
    public static final long WORK_END_TICKS_INTO_DAY = 2L * SimulationTime.TICKS_PER_DAY / 3L;

    /**
     * Ticks between passes: the length of the work phase, so passes land on the two boundaries.
     *
     * <p>A pass therefore runs at ticks {@code 8000} (work begins) and {@code 16000} (work ends) in
     * every day, plus one at the day rollover that the phase memo in {@link #tick} skips.
     */
    public static final long INTERVAL_TICKS = WORK_END_TICKS_INTO_DAY - WORK_START_TICKS_INTO_DAY;

    /** Which half of the routine the clock is in. Derived from the tick; never stored on a person. */
    public enum Phase {
        /** At home, or wherever a person without a job or a home is. */
        HOME,
        /** At the workplace the person's occupation names. */
        WORK
    }

    private Phase lastDecidedPhase;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public long intervalTicks() {
        return INTERVAL_TICKS;
    }

    /** The phase the given logical time is in, for anything that wants to report it. */
    public static Phase phaseAt(SimulationTime time) {
        long intoDay = Objects.requireNonNull(time, "time").ticksIntoDay();
        return intoDay >= WORK_START_TICKS_INTO_DAY && intoDay < WORK_END_TICKS_INTO_DAY
                ? Phase.WORK
                : Phase.HOME;
    }

    @Override
    public void tick(SimulationContext context) {
        Objects.requireNonNull(context, "context");
        Phase phase = phaseAt(context.time());
        if (phase == lastDecidedPhase) {
            // The phase has not changed since the last pass, so every eligible person is already
            // where this phase puts them. This memo is derived from the tick, not state: losing it
            // costs one scan and changes no result, which is what makes a restart mid-day safe.
            return;
        }
        lastDecidedPhase = phase;
        context.persons().relocateForRoutine(plan(context, phase));
    }

    /**
     * The moves this phase implies, decided from each person's own records.
     *
     * <p>A person missing any prerequisite is not in the plan at all, so they keep whatever location
     * they had: the routine never creates the household, home, job or workplace it needs, and never
     * moves a dead person. The one case where a person without a home <i>is</i> moved is a worker
     * who was at work and has since lost the home they would return to — leaving them at work would
     * keep a location that resolves through a household link which no longer exists — so they fall
     * back to the settlement, which is always a place the model can justify.
     */
    private static List<RoutineMove> plan(SimulationContext context, Phase phase) {
        List<RoutineMove> moves = new ArrayList<>();
        for (Person person : context.persons().all()) {
            if (!person.alive()) {
                continue;
            }
            if (phase == Phase.WORK) {
                if (eligible(context, person) && (person.location() instanceof PersonLocation.AtSettlement
                        || person.location() instanceof PersonLocation.AtHome)) {
                    moves.add(new RoutineMove(person.id(), PersonLocation.atWork()));
                }
                continue;
            }
            if (!(person.location() instanceof PersonLocation.AtWork)) {
                continue;
            }
            moves.add(new RoutineMove(person.id(), returnLocation(context, person)));
        }
        return moves;
    }

    /** Where a worker goes when the work phase ends: home if they still have one, else the settlement. */
    private static PersonLocation returnLocation(SimulationContext context, Person person) {
        return context.households().householdOf(person.id())
                .filter(household -> homeBuildingOf(context, person, household).isPresent())
                .<PersonLocation>map(household -> PersonLocation.atHome(household.id()))
                .orElseGet(PersonLocation::atSettlement);
    }

    /**
     * Whether this person takes part in the routine: alive, holding an occupation with a workplace
     * that exists in their own settlement and may be worked in, and a member of a household of that
     * settlement with a home building that exists there and may be a home.
     *
     * <p>This is the single definition, called by the pass and by the operator placement of a person
     * at work, so the two can never disagree about who may be at work. It asks nothing of the world.
     */
    public static boolean eligible(SimulationContext context, Person person) {
        if (!person.alive() || workplaceOf(context, person).isEmpty()) {
            return false;
        }
        return context.households().householdOf(person.id())
                .filter(household -> homeBuildingOf(context, person, household).isPresent())
                .isPresent();
    }

    /** The workplace building of a person's occupation, if it is one this person may work at. */
    private static Optional<Building> workplaceOf(SimulationContext context, Person person) {
        return person.occupation().workplace()
                .flatMap(context.buildings()::find)
                .filter(building -> building.settlementId().equals(person.settlementId()))
                .filter(building -> building.type().mayServeAsWorkplace());
    }

    /** The household's home building, if the household is this person's own and the home is usable. */
    private static Optional<Building> homeBuildingOf(SimulationContext context, Person person,
            Household household) {
        if (!household.isMember(person.id()) || !household.settlementId().equals(person.settlementId())) {
            return Optional.empty();
        }
        return household.home()
                .flatMap(context.buildings()::find)
                .filter(building -> building.settlementId().equals(person.settlementId()))
                .filter(building -> building.type().mayServeAsHome());
    }
}
