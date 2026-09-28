package com.citystates.simulation.person;

import com.citystates.simulation.SimulationTime;

/**
 * What the simulation clock means for a person: the human calendar, defined once.
 *
 * <p>{@link SimulationTime} is the only clock and the only unit the simulation stores. What it does not
 * say is how a <i>human</i> reads elapsed time — how many days and years somebody has lived — and every
 * future life rule (coming of age, fertility, mortality, education, retirement) needs that reading
 * defined in exactly one place rather than recomputed with its own constant.
 *
 * <p><b>Two units, two owners.</b> The world's day length is a fact about the world and already lives on
 * the clock: {@link SimulationTime#TICKS_PER_DAY}. This class does not redefine it — it reuses it, so a
 * human day and a simulation day cannot drift apart. What is added here is the <i>human year</i>, which
 * is not a fact about the world but a unit of account for a life, and belongs to the domain that has
 * lives.
 *
 * <p><b>A year is 365 days, and it is not a calendar.</b> There are no months, weeks, weekdays, seasons,
 * leap rules, named dates or time zones anywhere in this model, and adding one is not contemplated: a
 * civil calendar would be a second way to name a time, which is what the one-clock rule exists to
 * prevent. 365 is the unambiguous length of a year and needs no rule to explain. The consequence is
 * stated rather than hidden: this year does not track the solar year over centuries, and nothing in the
 * model can observe that, because nothing reads a season, a solstice or a position in an orbit. A future
 * era that needs an astronomical year owns the leap rule, and it changes no persisted record — nothing
 * derived here is stored.
 *
 * <p><b>Nothing here ages anybody.</b> This class is pure arithmetic over ticks a caller already has, so
 * time passing costs nothing per person at any population size: there is no sweep to run, no birthday
 * queue, no cached age and no subsystem. A person becomes older because the clock moved and for no other
 * reason — see {@code docs/adr/0016-temporal-identity.md} for the stored birth tick and
 * {@code docs/adr/0036-human-time.md} for this reading of it.
 *
 * <p><b>Nothing here decides policy.</b> An age is a count of days and years. What any age <i>means</i> —
 * childhood, dependency, adulthood, fertility, working age, elderhood, mortality — is deliberately
 * absent, and belongs to the slices that need it rather than to the definition of time.
 */
public final class HumanTime {

    /**
     * Days in one human year.
     *
     * <p>An integer, because an age must be exact and reproducible rather than floating point, and
     * because a fractional age is a quantity nobody could interpret. 365 rather than an average or a
     * rounded astronomical value, because the simpler number is the one that needs no rule to explain.
     */
    public static final long DAYS_PER_YEAR = 365L;

    /** Ticks in one human year: the clock's own day length, times the days in a year. */
    public static final long TICKS_PER_YEAR = SimulationTime.TICKS_PER_DAY * DAYS_PER_YEAR;

    private HumanTime() {
    }

    /**
     * Completed human days in the given elapsed ticks.
     *
     * <p>A partial day is not a day: {@code TICKS_PER_DAY - 1} ticks is zero days lived. This is the
     * same floor convention the clock's own {@link SimulationTime#day()} uses, applied to a life rather
     * than to the world.
     *
     * @throws IllegalArgumentException if {@code elapsedTicks} is negative
     */
    public static long daysLived(long elapsedTicks) {
        requireNotNegative(elapsedTicks);
        return elapsedTicks / SimulationTime.TICKS_PER_DAY;
    }

    /**
     * Completed human years in the given elapsed ticks.
     *
     * <p>Age in whole years, and the boundary is exact: somebody is {@code 0} until the instant they have
     * lived a full year, and {@code 1} at that instant rather than a tick later.
     *
     * @throws IllegalArgumentException if {@code elapsedTicks} is negative
     */
    public static long yearsLived(long elapsedTicks) {
        requireNotNegative(elapsedTicks);
        return elapsedTicks / TICKS_PER_YEAR;
    }

    /**
     * The age somebody born {@code elapsedTicks} ago has lived.
     *
     * <p>The one place elapsed time becomes a human age. A caller holding a person asks
     * {@code Persons.ageAt}, which resolves the birth time, refuses a time before it and keeps an
     * unknown birth unknown; this is the conversion that path ends in, and the path a caller that
     * already holds elapsed ticks takes.
     *
     * @throws IllegalArgumentException if {@code elapsedTicks} is negative, which is not a duration
     *     anybody has lived and would otherwise become an age that reads as plausible
     */
    public static Age ageIn(long elapsedTicks) {
        return new Age(daysLived(elapsedTicks), yearsLived(elapsedTicks));
    }

    private static void requireNotNegative(long elapsedTicks) {
        if (elapsedTicks < 0L) {
            throw new IllegalArgumentException("elapsed time must not be negative but was " + elapsedTicks);
        }
    }

    /**
     * How long somebody has lived, in the two human units the model has.
     *
     * <p>Deliberately not an age in years alone: whether a person is a few days old or nearly a year old
     * is a distinction any life rule will need, and a bare year count would throw it away and make every
     * caller ask for the ticks a second time.
     *
     * <p>The record refuses to exist in a self-contradictory shape — {@code years} must be exactly the
     * whole years in {@code days} — so an {@code Age} that does not describe one real duration cannot be
     * constructed by a mistaken caller.
     */
    public record Age(long days, long years) {

        public Age {
            if (days < 0L) {
                throw new IllegalArgumentException("days lived must not be negative but was " + days);
            }
            if (years < 0L) {
                throw new IllegalArgumentException("years lived must not be negative but was " + years);
            }
            if (years != days / DAYS_PER_YEAR) {
                throw new IllegalArgumentException("age " + years + " year(s) and " + days
                        + " day(s) do not describe one duration: " + days + " days is "
                        + (days / DAYS_PER_YEAR) + " year(s)");
            }
        }
    }
}
