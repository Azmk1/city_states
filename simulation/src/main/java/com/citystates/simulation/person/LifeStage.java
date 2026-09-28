package com.citystates.simulation.person;

import java.util.Objects;

/**
 * The coarse stage of a person's life, derived from their age on demand and stored nowhere.
 *
 * <p>{@link HumanTime} says how long somebody has lived; it deliberately does not say what any age
 * <i>means</i>. This is that one meaning, and it is one meaning deliberately: a fertility rule, a
 * mortality curve, a household-provisioning rule and an operator display all have to be able to agree
 * on who is a child without each inventing its own year count. There is exactly one path from a stored
 * birth tick to a stage — {@code birthAt → Persons.ageAt → HumanTime.Age → LifeStage} — and this class
 * is its end, so a stage cannot disagree with the age it came from.
 *
 * <p><b>These boundaries are City States model thresholds.</b> {@link #ADULTHOOD_YEARS} and
 * {@link #ELDERHOOD_YEARS} are not claims of universal biological, legal or historical truth, and they
 * are not a policy any culture owns. They are the smallest round, whole-year convention this model can
 * defend while the words {@code CHILD}, {@code ADULT} and {@code ELDER} still mean what they say, and
 * they are deliberately not the numbers of legal majority or state pension age, because those import a
 * legal or retirement meaning this slice does not have. A later era that wants a different policy changes
 * two constants here, changes no persisted record — nothing here is stored — and needs no migration; a
 * later era that wants <i>many</i> policies earns that with a caller, not with configurability now.
 *
 * <p><b>A stage is descriptive. It is not a permission.</b> Nothing below says a person may reproduce,
 * marry, work, fight, own, govern, learn, be healthy, be strong, be independent, retire or die. Those are
 * separate policies that future slices own, and each of them reads an age or a stage and applies its own
 * rule. In particular {@link #ADULT} is not an eligibility flag: a rule that means "may take this action"
 * owns its own threshold and must not read adult-hood off this type. {@link #CHILD} is the one narrow
 * meaning this model currently gives to <i>age dependency</i> (see {@link #isAgeDependent()}), and
 * {@link #ELDER} is not a synonym for dependent — old age is not, by itself, a dependency, and a later
 * slice that wants one says so explicitly.
 *
 * <p><b>An unknown birth has no stage, and it is never {@link #CHILD}.</b> A person whose birth time is
 * unknown answers {@code Optional.empty()} from every stage query, which is structurally distinct from
 * {@code Optional.of(CHILD)} — the same distinction {@link HumanTime.Age} keeps between no age and age
 * zero. It is never inferred from a household, an occupation, a parent link, a spouse, creation order, a
 * settlement, a name or the current tick. A query at a time before a known birth is refused by
 * {@code Persons.ageAt} rather than answered, because known information contradicting the requested time
 * is a different failure from absent information.
 *
 * <p><b>Nothing here runs.</b> There is no stage subsystem, no birthday queue, no age bucket, no cached
 * stage and no per-person work when the clock moves: a person's stage changes because the clock moved,
 * and asking for it costs a lookup and two integer comparisons at any population size. That is why
 * crossing {@code CHILD → ADULT} or {@code ADULT → ELDER} rewrites nobody, dirties no persisted state,
 * records no history fact and schedules nothing — see {@code docs/adr/0037-life-stages.md}.
 */
public enum LifeStage {

    /** Has not yet reached the model's demographic adulthood. */
    CHILD,

    /** Has reached adulthood and not yet elderhood. */
    ADULT,

    /** Has reached the model's elderhood. */
    ELDER;

    /**
     * Completed years at which the model's childhood ends and its adulthood begins.
     *
     * <p>A City States model threshold, not a claim of truth, and a boundary that is exact in the same
     * way {@link HumanTime} makes every boundary exact: one tick before the sixteenth birthday is still
     * {@link #CHILD}, and the sixteenth birthday itself is {@link #ADULT}.
     */
    public static final long ADULTHOOD_YEARS = 16L;

    /**
     * Completed years at which the model's adulthood ends and its elderhood begins.
     *
     * <p>A City States model threshold, not a claim of truth, and exact like every other boundary here.
     */
    public static final long ELDERHOOD_YEARS = 60L;

    /**
     * The stage an age falls in.
     *
     * <p>The only way a stage is produced: an age is already a derived value with one definition, so a
     * caller that starts from a birth time goes {@code birthAt → Persons.ageAt → LifeStage.at} and never
     * subtracts anything itself. The comparison is on completed years, so it agrees exactly with the
     * boundary arithmetic {@link HumanTime#ageIn(long)} already performs.
     */
    public static LifeStage at(HumanTime.Age age) {
        Objects.requireNonNull(age, "age");
        if (age.years() < ADULTHOOD_YEARS) {
            return CHILD;
        }
        if (age.years() < ELDERHOOD_YEARS) {
            return ADULT;
        }
        return ELDER;
    }

    /**
     * Whether this stage is age-dependent under the model's current coarse demographic meaning.
     *
     * <p>Deliberately narrow: the model currently has exactly one age-derived dependency, and it is "has
     * not reached demographic adulthood". {@link #ELDER} is <b>not</b> dependent, and neither is
     * {@link #ADULT}: old age is not a synonym for dependency, and no disability, sickness, pregnancy,
     * unemployment, poverty or caregiving is modelled here. A later slice that wants any of those to
     * affect dependency must earn it in the system that owns that subject, and must record the decision.
     */
    public boolean isAgeDependent() {
        return this == CHILD;
    }
}
