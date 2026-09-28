package com.citystates.simulation.demography;

import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.person.BiologicalSex;
import com.citystates.simulation.person.HumanTime;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonId;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * Every number Fertility V1 is allowed to decide by, in one place, and the one predicate it decides
 * with.
 *
 * <p>This class is the <b>policy surface</b>, and it is deliberately the only one: a cadence, an age
 * window, a spacing interval, a base hazard, two random streams and one sex split, all named, all in
 * one file, with a comment on each saying what it is a model parameter <i>of</i> rather than a fact
 * about the world. A rule that read a bare {@code 730} or a bare {@code 16} in a loop would be
 * unreadable, and a future slice that has to tune one of these would have to find it first. Nothing
 * here is persisted, and nothing here is derived: every one of these numbers is a decision, and
 * changing one changes every world's future from the day it changed, which is why they are constants
 * and not configuration.
 *
 * <p><b>What the numbers are not.</b> The age window is not a legal majority, a pension age, a
 * biological constant or a historical statistic. The spacing interval is a plausibility floor, not a
 * model of postpartum recovery. The base hazard is a City States model parameter and nothing else —
 * it is <b>not</b> drawn from demographic literature, and no output of this rule may be reported as
 * a demographic finding. What a real population's rate would depend on is exactly the list this rule
 * deliberately does not read: age curve, food, crowding, occupation, health, parity. A slice that
 * adds one of those adds a modifier to this hazard rather than changing what the hazard means.
 *
 * <p><b>Why eligibility is a pure function and not a rule with a loop.</b> The subsystem's traversal
 * is a performance shape; this predicate is the policy. Keeping them apart means the reasons a pair
 * was skipped can be asked directly, by a test or a diagnostic, without running a world-wide pass —
 * and means a future pass shape cannot quietly change what counts as eligible.
 *
 * <p><b>Why {@link NotEligible} is an enum rather than a boolean.</b> "Why did this pair not have a
 * child?" is the first question anyone will ask of a rule that invents people, and a boolean cannot
 * answer it. These reasons are computed on demand and are <b>not persisted, not logged per pair and
 * not exposed as operator output</b>: a window of ordinary lives is not a stream of refusals, and
 * recording why a pair was skipped would make a rule that normally does nothing the loudest thing
 * in the world history.
 *
 * @see FertilitySubsystem
 * @see DemographicSeam
 */
public final class FertilityV1Policy {

    // --- cadence --------------------------------------------------------------------------------

    /**
     * Logical days between fertility evaluations.
     *
     * <p><b>30, and it is arithmetic rather than a date.</b> The model has no calendar, no month and
     * no season, so this is not a month and nothing downstream may read it as one; it is the window
     * length A4.1 chose because a person's reproductive age changes over years rather than days, and
     * because a whole-population discovery pass is cheap once per window and ruinous every day. It is
     * the cadence <i>interval</i>; the boundary tick itself is part of the draw's address, so a
     * different world clock reaches a different decision.
     */
    public static final long EVALUATION_WINDOW_DAYS = 30L;

    /** The cadence in ticks, which is what a {@code Subsystem} declares. */
    public static final long EVALUATION_WINDOW_TICKS =
            EVALUATION_WINDOW_DAYS * SimulationTime.TICKS_PER_DAY;

    // --- age ------------------------------------------------------------------------------------

    /**
     * The lowest completed age at which a person may be a fertility candidate, <b>inclusive</b>.
     *
     * <p>Sixteen. A City States model parameter. It coincides with {@code LifeStage.ADULT}'s boundary
     * by choice and not by reference: this constant is A4's own, the rule reads an age and never
     * reads a stage, and changing either policy cannot silently move the other.
     */
    public static final long MINIMUM_FERTILE_AGE_YEARS = 16L;

    /**
     * The completed age at which a person stops being a candidate, <b>exclusive</b>.
     *
     * <p>Forty-five, so the window is ages 16 through 44 inclusive. Also a model parameter, and
     * emphatically not a retirement age, a life expectancy or a claim about biology.
     */
    public static final long MAXIMUM_FERTILE_AGE_YEARS = 45L;

    // --- spacing --------------------------------------------------------------------------------

    /**
     * Logical days that must have passed since a pair's most recently born child before that pair may
     * draw again.
     *
     * <p>730 days — two years. A plausibility floor and not a model of recovery, but it is also the
     * rule's idempotence: the committed child <i>is</i> the memory, so re-evaluating a window cannot
     * double-apply a birth because the child it produced is the evidence that blocks the next draw.
     * Nothing about a cooldown is stored, and a pair with a dead child still has to wait it out.
     */
    public static final long MINIMUM_SPACING_DAYS = 730L;

    /** The spacing interval in ticks. */
    public static final long MINIMUM_SPACING_TICKS =
            MINIMUM_SPACING_DAYS * SimulationTime.TICKS_PER_DAY;

    // --- the hazard -----------------------------------------------------------------------------

    /**
     * The denominator of the base hazard: the per-window chance is {@code BASE_HAZARD_NUMERATOR} in
     * this many, for one eligible pair in one window.
     *
     * <p>Fixed at a thousand because a draw that names a rate in parts per thousand is a rate a reader
     * can hold in their head, and because it leaves room to express a finer adjustment later without
     * renaming the parameter.
     */
    public static final long BASE_HAZARD_DENOMINATOR = 1_000L;

    /**
     * The base hazard's numerator: how many draws in {@value #BASE_HAZARD_DENOMINATOR} conceive.
     *
     * <p><b>Chosen by a measured sweep, not by taste.</b> {@code MeasureFertilityHazardTest} ran this
     * exact rule — production code, four builds, one per candidate — over 50, 75, 100 and 125 per
     * thousand, and measured what each produced on a world whose pairs stay inside the window for 24
     * modelled years:
     *
     * <pre>
     *   hazard   children per pair   children per pair per year
     *      50            6.77                 0.282
     *      75            7.95                 0.331
     *     100            8.66                 0.361
     *     125            9.25                 0.386
     * </pre>
     *
     * <p><b>The sweep's most important result is how little the hazard moves.</b> A 2.5-fold change
     * in the constant changes the output by 37%, not by anything like 2.5-fold, because
     * {@link #MINIMUM_SPACING_DAYS} is what actually binds: past a point the pair is waiting out two
     * years whatever the draw says, so the hazard stops being the control and becomes a second-order
     * term. That is a fact about the interaction of two constants, it was not obvious in advance,
     * and it is why this one is chosen on headroom rather than on magnitude.
     *
     * <p><b>It is the lowest of the four, and the reasoning is measured rather than asserted.</b>
     * Campaign A has no mortality yet, so this hazard is currently the <i>only</i> thing growing the
     * population, and every modifier a later campaign adds — scarcity consequences in Campaign C,
     * crowding, health — can only reduce it. A baseline chosen high is one already near its ceiling
     * with nothing left for those policies to move: at 125 per thousand a later halving costs about
     * 23% of the per-pair rate, where at 50 it costs about 34%, because a lower baseline spends more
     * of its rate on the draw rather than on the spacing wait. And 50 is not a dead rule — 6.77
     * children per couple across a 24-year span is comfortably visible, which is the other thing a
     * conservative choice must not be.
     *
     * <p>See {@code docs/adr/0043-fertility-v1-policy.md} for the sweep, the fixture and what these
     * numbers are not.
     */
    public static final long BASE_HAZARD_NUMERATOR = 50L;

    // --- randomness -----------------------------------------------------------------------------

    /**
     * The stream for "does this pair conceive in this window".
     *
     * <p>Fixed forever, like every stream constant in this model: changing it would change every
     * world's history from the day it changed, and the value is arbitrary by design rather than
     * derived, so that no two questions about one pair are correlated by accident.
     */
    public static final long FERTILITY_STREAM = 0x66657274_696c6974L;

    /**
     * The stream for "what is this newborn's coarse biological classification".
     *
     * <p><b>A second stream, and it has to be a second stream.</b> A draw is a pure function of the
     * seed, the stream, the tick and the subject, so asking the same coordinates twice returns the
     * same number forever — a rule that asked one question twice with one stream would be reading
     * the same answer twice rather than two answers.
     */
    public static final long NEWBORN_SEX_STREAM = 0x6e657762_6f7274L;

    // --- the newborn's biology ------------------------------------------------------------------

    /**
     * Outcomes of the newborn-biology draw.
     *
     * <p>Two, and the value is expressed as a count of outcomes rather than a boolean so the split
     * below is a real parameter with a real name.
     */
    public static final long SEX_OUTCOMES = 2L;

    /**
     * How many of the {@value #SEX_OUTCOMES} outcomes are male.
     *
     * <p><b>An even split, chosen because the model has no basis for any other.</b> This is not
     * genetics, and it is not a claim about any population: the model records a coarse biological
     * classification and has no inheritance, no variance and no history of developmental variation, so
     * any figure more precise than one half would be invented precision over an invented mechanism.
     *
     * <p><b>{@code INTERSEX} is not an outcome of this draw, and that is a stated limitation rather
     * than a claim that it cannot occur.</b> A person recorded as intersex is a person this model can
     * describe truthfully, and {@link BiologicalSex#INTERSEX} exists from the first schema precisely
     * so such a person is not misfiled. What has never been decided is <i>how often</i> a
     * reproductive development outside the two typical ones occurs, and a rule may not invent a
     * frequency nobody has authorized. A slice that models atypical development must choose that
     * frequency and add it here.
     */
    public static final long MALE_OUTCOMES = 1L;

    private FertilityV1Policy() {
    }

    // --- the eligibility predicate ---------------------------------------------------------------

    /**
     * Why a pair is not a candidate in this window, or empty when it is.
     *
     * <p><b>Every universal condition, and nothing beyond it.</b> Both endpoints alive, both with a
     * known age inside {@link #MINIMUM_FERTILE_AGE_YEARS}..{@link #MAXIMUM_FERTILE_AGE_YEARS},
     * biology the model can read as sufficient for natural conception, and one shared household. Not
     * read: occupation, location, food, capacity, buildings, projection state, chunk loadedness,
     * player proximity, or any other person's opinion. Campaign C owns scarcity consequences and
     * reading food here would smuggle one campaign into another through the back door.
     *
     * <p><b>The biology condition is about what the model knows, not about what a person is.</b> The
     * pair qualifies when the model holds one {@link BiologicalSex#MALE} and one
     * {@link BiologicalSex#FEMALE} between them, in either order. An unknown classification and an
     * {@link BiologicalSex#INTERSEX} one both return {@link NotEligible#BIOLOGY_INSUFFICIENT}, which
     * is deliberately <b>not</b> a claim that either of those people cannot reproduce — it is the
     * statement that <i>Fertility V1 cannot establish natural-conception eligibility from the
     * information this model currently represents</i>. A slice that models reproductive health or
     * pregnancy owns the detail this stand-in declines to guess, and it will have to widen this
     * condition rather than argue with it.
     *
     * <p><b>Both endpoints' ages are read from stored birth ticks and nothing else is consulted.</b>
     * An unknown birth is never a candidate, and is never inferred from a household, an occupation, a
     * child, a spouse, a creation order, a settlement, a name or the clock.
     *
     * @param windowTick the evaluation boundary; ages and spacing are measured against it
     * @param owner the endpoint that carries the canonical spouse link, which is the pair's identity
     * @param partner the endpoint the link names
     * @param sharedHousehold the household both belong to, or empty when they share none or either is
     *     in none
     * @param latestChildBirthTick when the pair's most recently born child was born, or empty when
     *     the pair has no child
     * @return the first reason this pair cannot conceive, or empty when it can
     */
    public static Optional<NotEligible> whyNotEligible(long windowTick, Person owner, Person partner,
            Optional<HouseholdId> sharedHousehold, OptionalLong latestChildBirthTick) {
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(partner, "partner");
        Objects.requireNonNull(sharedHousehold, "sharedHousehold");
        Objects.requireNonNull(latestChildBirthTick, "latestChildBirthTick");

        if (!owner.alive() || !partner.alive()) {
            return Optional.of(NotEligible.DEAD_ENDPOINT);
        }
        if (bornAfter(windowTick, owner) || bornAfter(windowTick, partner)) {
            return Optional.of(NotEligible.NOT_YET_BORN);
        }
        OptionalLong ownerAge = ageInYears(windowTick, owner);
        OptionalLong partnerAge = ageInYears(windowTick, partner);
        if (ownerAge.isEmpty() || partnerAge.isEmpty()) {
            return Optional.of(NotEligible.AGE_UNKNOWN);
        }
        if (!inFertileWindow(ownerAge.getAsLong()) || !inFertileWindow(partnerAge.getAsLong())) {
            return Optional.of(NotEligible.OUTSIDE_FERTILE_AGE);
        }
        if (!conceivableFrom(owner.biologicalSex(), partner.biologicalSex())) {
            return Optional.of(NotEligible.BIOLOGY_INSUFFICIENT);
        }
        if (sharedHousehold.isEmpty()) {
            return Optional.of(NotEligible.NO_SHARED_HOUSEHOLD);
        }
        if (latestChildBirthTick.isPresent()
                && windowTick - latestChildBirthTick.getAsLong() < MINIMUM_SPACING_TICKS) {
            return Optional.of(NotEligible.SPACING_ACTIVE);
        }
        return Optional.empty();
    }

    /**
     * A person's completed age at the window, or empty when the model does not know their birth.
     *
     * <p>Empty is a real answer rather than a missing one: it is the whole of
     * {@link NotEligible#AGE_UNKNOWN}, and every identity created by an operator command has no
     * stored birth and so can never become a fertility candidate. That is a finding about how a
     * world <i>begins</i>, which is a different slice's subject, and it is not a reason to guess.
     *
     * @throws IllegalArgumentException if the person's stored birth is dated after {@code windowTick},
     *     which {@link #whyNotEligible} reports as {@link NotEligible#NOT_YET_BORN} before it ever
     *     reaches this call. A birth time in the future is a contradiction rather than an age: it is
     *     not clamped to a newborn, and it is not allowed to become an arithmetic failure that takes
     *     the whole tick down over one hostile record.
     */
    public static OptionalLong ageInYears(long windowTick, Person person) {
        Objects.requireNonNull(person, "person");
        Optional<SimulationTime> birthAt = person.birthAt();
        if (birthAt.isEmpty()) {
            return OptionalLong.empty();
        }
        long elapsed = windowTick - birthAt.orElseThrow().tick();
        if (elapsed < 0L) {
            throw new IllegalArgumentException("person " + person.id().value()
                    + " is stored as born at tick " + birthAt.orElseThrow().tick()
                    + ", after the evaluation at tick " + windowTick);
        }
        return OptionalLong.of(HumanTime.yearsLived(elapsed));
    }

    /**
     * Whether this person's stored birth is dated after the window.
     *
     * <p>Reachable only from a hand-edited or migrated file, because nothing in the model can create
     * such a person. It is named rather than clamped, so that a corrupt record is refused by this
     * rule and reported as what it is.
     */
    static boolean bornAfter(long windowTick, Person person) {
        return person.birthAt().map(birth -> birth.tick() > windowTick).orElse(false);
    }

    /** Whether a completed age is inside the fertility window. A negative age never is. */
    static boolean inFertileWindow(long ageInYears) {
        return ageInYears >= MINIMUM_FERTILE_AGE_YEARS && ageInYears < MAXIMUM_FERTILE_AGE_YEARS;
    }

    /**
     * Whether the model can read these two classifications as sufficient for natural conception.
     *
     * <p>One male and one female, in either order. See
     * {@link FertilityV1Policy} for why that is a statement about the model's knowledge rather than
     * about anybody's reproductive capability.
     */
    static boolean conceivableFrom(Optional<BiologicalSex> first, Optional<BiologicalSex> second) {
        boolean maleThenFemale = first.orElse(null) == BiologicalSex.MALE
                && second.orElse(null) == BiologicalSex.FEMALE;
        boolean femaleThenMale = first.orElse(null) == BiologicalSex.FEMALE
                && second.orElse(null) == BiologicalSex.MALE;
        return maleThenFemale || femaleThenMale;
    }

    /**
     * The classification a newborn is recorded with, given the draw index this pair received.
     *
     * <p>Split out from the seam so the split itself is testable without a world, and so the draw that
     * produces it is visibly addressed by the pair rather than by anything the newborn does not have
     * yet.
     */
    static BiologicalSex newbornBiologyFor(long drawIndex) {
        return drawIndex < MALE_OUTCOMES ? BiologicalSex.MALE : BiologicalSex.FEMALE;
    }

    /**
     * Why a pair produced no child in this window.
     *
     * <p>Ordered as the predicate checks them, so a diagnostic and a test read in the same sequence
     * the rule applies. {@code DRAW_FAILED} and {@code NO_OPPORTUNITY} are not failures: the first is
     * the overwhelmingly common outcome of an eligible pair, and the second is what a world with no
     * candidates at all looks like. Treating either as a problem would make an ordinary world look
     * broken.
     */
    public enum NotEligible {

        /** One endpoint has already died. A death is a terminal record and nothing revives it here. */
        DEAD_ENDPOINT,

        /** At least one endpoint's birth time is not recorded, so the model cannot read their age. */
        AGE_UNKNOWN,

        /**
         * A stored birth is dated after the evaluation window, which is a contradiction rather than
         * an age. Distinct from {@link #AGE_UNKNOWN} so the two are never confused.
         */
        NOT_YET_BORN,

        /** At least one endpoint is outside the fertility age window. */
        OUTSIDE_FERTILE_AGE,

        /**
         * The model does not hold enough reproductive-biological detail to establish natural
         * conception for this pair — a classification is unknown, or is outside the two typical ones.
         *
         * <p>This is a statement about <b>the model's knowledge</b>. It is not a claim that either
         * person is infertile, incapable, or unable to have a child by any means; a slice modelling
         * reproductive health or pregnancy is what would settle it, and it will widen this rather than
         * reverse it.
         */
        BIOLOGY_INSUFFICIENT,

        /** The endpoints do not share one household, so the model has no household to receive a child. */
        NO_SHARED_HOUSEHOLD,

        /** The pair's most recent child is younger than the spacing interval. */
        SPACING_ACTIVE,

        /** The pair was eligible and its draw did not conceive. The ordinary outcome. */
        DRAW_FAILED,

        /** Nothing in the world was a candidate in this window. */
        NO_OPPORTUNITY
    }
}
