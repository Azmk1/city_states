package com.citystates.simulation.founding;

import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.demography.FertilityV1Policy;
import com.citystates.simulation.person.BiologicalSex;
import com.citystates.simulation.person.HumanTime;
import com.citystates.simulation.person.Persons;
import com.citystates.simulation.settlement.SettlementId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * How many people a world begins with, how old they are, what biology they are recorded with, who is
 * paired with whom and who shares a home — every number the founding of a world decides by, in one
 * place, and the one function that turns them into a {@link Founding} request.
 *
 * <p><b>This is policy over a mechanism, and it is the smallest thing in the repository that can be
 * deleted without breaking the world it describes.</b> {@link Founding} and
 * {@code WorldSimulation.commitFounding} own <i>how</i> a founding population is committed
 * ({@code docs/adr/0047-batched-founding-commit.md}); this class owns only <i>what</i> one contains,
 * and it reimplements no part of the transaction: it builds a request and hands it over. Nothing here
 * mutates a person, a household, a spouse link or a settlement count, and nothing here is persisted —
 * a founded person afterwards carries no trace of having been planned here
 * ({@code docs/adr/0049-founding-population-policy.md}).
 *
 * <p><b>Every number is a City States baseline model parameter and nothing else.</b> The age bands are
 * not a historical age distribution, the household size is not a claim about households, the paired
 * fraction is not a marriage rate and the eight-hundred-odd-day spread between two founders is not a
 * life table. None of these may be reported as a demographic finding. What they are chosen to do is
 * <i>structural</i>: give the frozen fertility and mortality rules a coherent population to act on at
 * the first window — children so the world is recognisably human rather than a cohort of adults, a
 * large reproductive majority so Fertility V1 has candidates immediately, a quarter of the population
 * old enough that Mortality V1 has dated candidates, and enough pairs that the world does not begin
 * empty of opportunities.
 *
 * <h2>Determined by ordinal, with no randomness at all</h2>
 *
 * <p>Every field of every founder is a pure function of the founder's <b>ordinal</b> — their position
 * in the plan's own list, which is also the order identities are allocated in. There is no stream, no
 * cursor and no address: two fresh worlds of the same size are byte-identical, and the comparison
 * between candidate sizes is a comparison of <i>models</i> rather than of seeds. That is a strictly
 * stronger property than seeding, and it costs nothing. Randomness would be needed only if worlds were
 * meant to vary in demographic structure, which nothing requires.
 *
 * <p><b>Nothing here depends on hash iteration order.</b> Every list this class builds is a
 * {@link List} in an order it states — band-major, then member-within-band; sex by ordinal parity;
 * pairs by corresponding position in two age-ordered lists; households by a single ascending pass over
 * ordinals. No {@code Map} participates in a decision.
 *
 * <h2>Why there is no birthday synchronisation</h2>
 *
 * <p>A population in which everyone in a band shares an age moves through every age boundary together:
 * the same window ages them all out of the fertility band, the same window moves them all into the
 * next mortality band. So the ages inside a band are spread across that band's whole width <b>in
 * ticks</b>, one distinct position per member — not in years, which would still put forty founders on
 * forty different New Years, and not in months, which the model does not have ({@code ADR-0036}: a
 * logical year is 365 days and there is no calendar below it). Two founders therefore never share a
 * {@code birthAt}, and no two of them cross a completed-year boundary in the same window.
 */
public final class FoundingPolicy {

    /**
     * How many people a genuinely new world begins with.
     *
     * <p><b>One hundred, and it is a selection from a measured set rather than a preference.</b>
     * {@code MeasureFoundingPopulationPolicyTest} runs the production rules over the candidates
     * ADR-0046 retained — 50, 100 and 200 — and reports what each contains at year 0 and what the
     * frozen loop does to it by years 10, 25 and 50, alongside the capacity headroom each leaves and
     * whether any seed emptied it over the Campaign A horizon.
     *
     * <p>The three candidates it retained, run on this policy through the production rules, sixteen
     * seeds each (living population and eligible pairs, means):
     *
     * <table border="1">
     * <caption>candidate founding populations</caption>
     * <tr><th>founders</th><th>year 0</th><th>year 10</th><th>year 25</th><th>year 50</th>
     *     <th>peak</th><th>seeds over the settlement's own capacity</th></tr>
     * <tr><td>50</td><td>50 · 8 pairs</td><td>63 · 6.3</td><td>68 · 0.9</td><td>46</td>
     *     <td>79</td><td>0 / 16</td></tr>
     * <tr><td><b>100</b></td><td>100 · 17</td><td>128 · 12.8</td><td>136 · 2.5</td><td>92</td>
     *     <td>148</td><td>0 / 16</td></tr>
     * <tr><td>200</td><td>200 · 35</td><td>258 · 26.8</td><td>279 · 5.1</td><td>190</td>
     *     <td>305</td><td><b>16 / 16</b></td></tr>
     * </table>
     *
     * <p><b>Two hundred is ruled out by capacity rather than by taste.</b> A settlement is founded with
     * a capacity of {@code Settlement.INITIAL_CAPACITY}, and the drift rule then moves it within
     * {@code MAX_CAPACITY}; two hundred founders reach about 305 living in every seed, so such a world
     * spends its whole early life past the number its own food term is computed from. One hundred peaks
     * at 148 — inside the founding capacity, with room for the growth the loop then produces.
     *
     * <p><b>Fifty is ruled out on robustness, not on coherence.</b> It is a working world: 22
     * reproductive-age adults and 8 eligible pairs at the first window. But its eligible pairs fall to
     * 0.9 by year twenty-five against this size's 2.5, so a single unlucky window is the difference
     * between a world that grows and one that does not — and Campaign A exists to observe turnover
     * rather than to hope for it.
     *
     * <p><b>One hundred is also the size ADR-0046 measured.</b> The whole generational table in the
     * research — the year-by-year behaviour out to a century, and the point at which the founding pairs
     * age out of the fertility window — is about <i>this</i> world rather than an interpolation of it,
     * so the model a later slice reads about is the model it gets.
     *
     * <p><b>It is not selected on century survival, and no such claim is made.</b> The selection rule
     * is the smallest population that leaves the frozen loop comfortably robust and the settlement
     * comfortably under capacity over the period Campaign A actually verifies; a larger founding
     * population buys more people, not more generations, because no second-generation pairing exists
     * before Campaign B.
     */
    public static final int FOUNDER_COUNT = 100;

    /**
     * The oldest age a founder may have, in completed years, <b>exclusive</b>.
     *
     * <p>Eighty, and it is the number the world epoch is derived from rather than a second bound
     * beside it: {@code FreshWorld} takes its own maximum founding age from here, so the clock a world
     * begins at is always large enough to hold the oldest life this policy will ever ask for. A
     * founder's age is a fact derived from {@code birthAt} and never stored, so the only way to state
     * an age is to state a birth time, and the only way that can be refused is for the birth time to be
     * negative — which this bound is what prevents ({@code docs/adr/0048}).
     */
    public static final long OLDEST_FOUNDER_AGE_YEARS = 80L;

    /**
     * How many founders share one household.
     *
     * <p>Four, a <b>co-residence</b> target and nothing else. A household is not a family here: the
     * members are not recorded as parents, siblings, partners or dependants of each other, and a
     * founding household of four unrelated adults and one child is a correct founding household. This
     * is a target rather than an invariant, because a spouse pair is never split to reach it — see
     * {@link #householdsOf}.
     */
    public static final int HOUSEHOLD_SIZE = 4;

    /**
     * The share of reproductive-age adults who begin in a canonical spouse pair, as a percentage.
     *
     * <p>Eighty, the fraction ADR-0046 froze, and it is stated as a share of the eligible population
     * rounded down to a whole number of pairs — a pair has two endpoints, so an odd count is not a
     * thing that can exist.
     *
     * <p><b>This is initial state, not a pairing rule.</b> It runs once, over a population that did not
     * exist a moment earlier. It forms no new pair, dissolves none, searches for no partner, and has no
     * opinion about courtship, preference, age gaps, kinship or remarriage. A pair that dies is not
     * replaced, and every relationship transition after this is
     * {@code Roadmap II / Campaign B}'s.
     */
    public static final int PAIRED_PERCENT = 80;

    /**
     * The lower edge of each founding age band, in completed years, ascending; the last band's upper
     * edge is {@link #OLDEST_FOUNDER_AGE_YEARS}.
     *
     * <p>The edges are A6.1's, with one deliberate difference: the oldest band ends at eighty rather
     * than at eighty-one. A6.1's fixture could carry whole-year ages up to eighty inside a band whose
     * arithmetic bound was eighty-one; a policy that spreads ages across a band's width <i>in ticks</i>
     * cannot, because a founder one day past eighty would need a birth before the epoch. The band is
     * therefore the epoch's own limit, and {@code FoundingPolicyTest} asserts that relationship rather
     * than the number.
     */
    static final long[] BAND_LOWER_YEARS = {0L, 1L, 15L, 45L, 60L, 75L};

    /**
     * How many founders each band holds, per hundred, in the same order.
     *
     * <p>City States baseline model parameters. They are not an observed age distribution and may not be
     * reported as one. The largest band is the reproductive window because the first demographic
     * window must find candidates; a quarter of the population is old enough that mortality has dated
     * people to act on; and a fifth are children, so the world begins with people who cannot yet work
     * or reproduce rather than as a cohort of adults.
     */
    static final long[] BAND_WEIGHTS = {8L, 22L, 46L, 12L, 8L, 4L};

    private FoundingPolicy() {
    }

    /**
     * The founding plan a genuinely new world begins with, at the selected population size.
     *
     * @param host the settlement the whole population belongs to; it must already exist
     * @param epoch the world's current clock, which is the world epoch a fresh world begins at
     * @return a request for {@code WorldSimulation.commitFounding}; nothing has been written
     * @see #plan(SettlementId, SimulationTime, int)
     */
    public static Founding plan(SettlementId host, SimulationTime epoch) {
        return plan(host, epoch, FOUNDER_COUNT);
    }

    /**
     * The same plan at a stated size, which is what the size study compares.
     *
     * <p>Every candidate is built by this one function, so the comparison between sizes is a
     * comparison of populations produced by the production policy rather than by a second model in a
     * harness. A size the policy would never select is still a valid request: nothing here refuses a
     * population for being larger than {@code Settlement.MAX_CAPACITY}, because capacity is not this
     * class's rule (see {@link #FOUNDER_COUNT} for why the selected size is what it is).
     *
     * @param host the settlement every founder belongs to
     * @param epoch the clock the founders' birth times are stated against
     * @param founderCount how many people the world begins with; zero produces an empty plan
     * @return the plan, in the order identities will be allocated
     * @throws IllegalArgumentException if the count is negative
     * @throws IllegalStateException if the epoch cannot represent a founder's life, which means the
     *     epoch and {@link #OLDEST_FOUNDER_AGE_YEARS} have diverged
     */
    public static Founding plan(SettlementId host, SimulationTime epoch, int founderCount) {
        Objects.requireNonNull(host, "host");
        Objects.requireNonNull(epoch, "epoch");
        if (founderCount < 0) {
            throw new IllegalArgumentException("a founding population cannot be negative but was "
                    + founderCount);
        }
        if (founderCount == 0) {
            return new Founding(List.of(), List.of(), List.of());
        }

        long[] ages = agesInTicks(founderCount);
        BiologicalSex[] sexes = sexesByOrdinal(founderCount);

        List<Persons.Founder> founders = new ArrayList<>(founderCount);
        for (int ordinal = 0; ordinal < founderCount; ordinal++) {
            long birthTick = epoch.tick() - ages[ordinal];
            if (birthTick < 0L) {
                throw new IllegalStateException("founder " + ordinal + " needs a birth at tick "
                        + birthTick + ", before the world's own origin, because the epoch at tick "
                        + epoch.tick() + " is smaller than the largest age this policy states; the"
                        + " epoch is derived from OLDEST_FOUNDER_AGE_YEARS and the two have diverged");
            }
            founders.add(new Persons.Founder(Optional.empty(), host, SimulationTime.of(birthTick),
                    Optional.of(sexes[ordinal])));
        }

        int[] partnerOf = pairsOf(founderCount, ages, sexes);
        List<Founding.SpousePair> pairs = new ArrayList<>();
        for (int ordinal = 0; ordinal < founderCount; ordinal++) {
            int partner = partnerOf[ordinal];
            if (partner > ordinal) {
                pairs.add(new Founding.SpousePair(new Persons.FounderRef(ordinal),
                        new Persons.FounderRef(partner)));
            }
        }

        return new Founding(founders, householdsOf(host, founderCount, partnerOf), pairs);
    }

    /**
     * How many founders each band holds, by largest-remainder apportionment.
     *
     * <p>Percentages rarely divide a population exactly, and the one thing that must not happen is a
     * founder appearing or vanishing in the rounding: the counts sum to the size exactly, always. So
     * each quota is floored, and the seats left over go to the bands with the largest fractional part,
     * ties broken by the lower band — a stable, stated tie-break rather than whichever order a
     * collection happened to hold.
     *
     * <p>The result is exact at the sizes the policy selects and stated at the sizes it does not. At
     * one hundred the weights divide evenly; at twenty the arithmetic gives the oldest band one person,
     * which is the band's whole point — a small world with nobody old enough for mortality to act on
     * would be a property of the rounding rather than of the model.
     *
     * @param founderCount the population size
     * @param weights the per-hundred weight of each band, in band order
     * @return one count per band, summing to {@code founderCount}
     */
    static int[] apportion(int founderCount, long[] weights) {
        Objects.requireNonNull(weights, "weights");
        int bands = weights.length;
        int[] counts = new int[bands];
        long total = 0L;
        for (long weight : weights) {
            if (weight < 0L) {
                throw new IllegalArgumentException("band weights cannot be negative");
            }
            total += weight;
        }
        if (total == 0L) {
            throw new IllegalArgumentException("band weights cannot all be zero");
        }
        long assigned = 0L;
        long[] remainders = new long[bands];
        for (int band = 0; band < bands; band++) {
            long scaled = founderCount * weights[band];
            counts[band] = (int) (scaled / total);
            remainders[band] = scaled % total;
            assigned += counts[band];
        }
        for (int seat = 0; seat < founderCount - (int) assigned; seat++) {
            int best = -1;
            for (int band = 0; band < bands; band++) {
                if (remainders[band] <= 0L) {
                    continue;
                }
                if (best < 0 || remainders[band] > remainders[best]) {
                    best = band;
                }
            }
            if (best < 0) {
                break;
            }
            counts[best]++;
            remainders[best] = 0L;
        }
        return counts;
    }

    /**
     * Every founder's age at the epoch, in ticks, spread across the band the apportionment gave them.
     *
     * <p>Band-major and then member-within-band, so ordinal order is age order up to each band's lower
     * edge and identity allocation follows the same order the plan was built in. Within a band the
     * members are placed at evenly spaced positions across the band's whole width: the first member sits
     * exactly on the lower edge and the last sits one step short of the upper one, which is what makes
     * the spread sub-year and keeps two founders from sharing a birthday.
     */
    private static long[] agesInTicks(int founderCount) {
        int[] counts = apportion(founderCount, BAND_WEIGHTS);
        long[] ages = new long[founderCount];
        int ordinal = 0;
        for (int band = 0; band < counts.length; band++) {
            int inBand = counts[band];
            if (inBand == 0) {
                continue;
            }
            long low = BAND_LOWER_YEARS[band] * HumanTime.TICKS_PER_YEAR;
            long high = upperEdgeYears(band) * HumanTime.TICKS_PER_YEAR;
            long width = high - low;
            for (int member = 0; member < inBand; member++) {
                ages[ordinal] = low + width * member / inBand;
                ordinal++;
            }
        }
        return ages;
    }

    /** The exclusive upper edge of a band, in years: the next band's lower edge, or the oldest age. */
    private static long upperEdgeYears(int band) {
        return band + 1 < BAND_LOWER_YEARS.length
                ? BAND_LOWER_YEARS[band + 1]
                : OLDEST_FOUNDER_AGE_YEARS;
    }

    /**
     * Every founder's recorded coarse biological classification, from their ordinal.
     *
     * <p>Alternating by ordinal, which balances the population without inventing a frequency: any rule
     * more precise than one half over a mechanism this coarse would be invented precision, exactly as
     * the newborn draw's split is ({@code docs/adr/0043-fertility-v1-policy.md}). Because a band's
     * members are consecutive ordinals, the alternation also hands every consecutive pair-of-founders
     * one of each, which is what makes {@link #pairsOf} able to build a compatible pair by position
     * without a search.
     *
     * <p><b>{@code INTERSEX} is not an outcome here, and that is a stated limitation rather than a
     * claim that such a person cannot exist.</b> {@code BiologicalSex.INTERSEX} is representable and
     * persists truthfully; what has never been decided is <i>how often</i> it occurs, and
     * {@code docs/adr/0040-reproductive-identity.md} deliberately refused to invent that frequency. So
     * a founded world contains no intersex person — a property of this slice, not of the model.
     */
    private static BiologicalSex[] sexesByOrdinal(int founderCount) {
        BiologicalSex[] sexes = new BiologicalSex[founderCount];
        for (int ordinal = 0; ordinal < founderCount; ordinal++) {
            sexes[ordinal] = ordinal % 2 == 0 ? BiologicalSex.MALE : BiologicalSex.FEMALE;
        }
        return sexes;
    }

    /**
     * Who is paired with whom, as an ordinal-to-ordinal map that is an array and not a {@link java.util.Map}.
     *
     * <p>The shape is deliberately the simplest one that cannot produce a pairing nobody would
     * recognise: the reproductive-age adults are partitioned by classification, each side is ordered by
     * age (ties by ordinal), the paired count is the smaller of the two sides and
     * {@link #PAIRED_PERCENT} of the eligible population rounded down to whole pairs, and the
     * <i>i</i>-th of one side is paired with the <i>i</i>-th of the other. Corresponding positions in
     * two age-ordered lists is what keeps the age gap small without a single rule about age gaps —
     * pairing the first of one side with the last of the other, or pairing by input order without
     * sorting, is how a founding world ends up systematically marrying its youngest to its oldest.
     *
     * <p>The pairs are compatible by construction because the two sides are one classification each, so
     * there is no search and no preference. The paired founders are the younger ones, and the unpaired
     * tail is older; that is stated rather than hidden, and it is a property of initial state rather
     * than a rule about who may reproduce — every one of the unpaired is still an ordinary eligible
     * person, and Campaign B is what will pair them.
     *
     * @return for each ordinal, its partner's ordinal, or {@code -1}
     */
    private static int[] pairsOf(int founderCount, long[] ages, BiologicalSex[] sexes) {
        List<Integer> eligible = new ArrayList<>();
        for (int ordinal = 0; ordinal < founderCount; ordinal++) {
            long completedAge = HumanTime.yearsLived(ages[ordinal]);
            if (completedAge >= FertilityV1Policy.MINIMUM_FERTILE_AGE_YEARS
                    && completedAge < FertilityV1Policy.MAXIMUM_FERTILE_AGE_YEARS) {
                eligible.add(ordinal);
            }
        }
        // Age order, and ordinal order to break a tie. The list is band-major already, so this is a
        // statement of the rule rather than a correction of the build order.
        eligible.sort(Comparator.<Integer>comparingLong(ordinal -> ages[ordinal])
                .thenComparingInt(ordinal -> ordinal));

        List<Integer> males = new ArrayList<>();
        List<Integer> females = new ArrayList<>();
        for (int ordinal : eligible) {
            (sexes[ordinal] == BiologicalSex.MALE ? males : females).add(ordinal);
        }

        int pairs = Math.min(Math.min(males.size(), females.size()),
                eligible.size() * PAIRED_PERCENT / 100 / 2);
        int[] partnerOf = new int[founderCount];
        Arrays.fill(partnerOf, -1);
        for (int index = 0; index < pairs; index++) {
            int first = males.get(index);
            int second = females.get(index);
            partnerOf[first] = second;
            partnerOf[second] = first;
        }
        return partnerOf;
    }

    /**
     * The initial households, built so that a spouse pair always shares one.
     *
     * <p>One ascending pass over ordinals. A founder is placed in the household being filled, and a
     * paired founder's partner is placed with them in the same step, so a pair is never separated by a
     * household boundary. Before placing a pair that would not fit, the household being filled is
     * closed and a new one is started: <b>the household gives way to the pair and not the other way
     * round</b>, because {@code FertilityV1Policy} refuses a pair that does not share a household, and a
     * founding world whose pairs were split to make the accommodation tidy would be a world whose
     * population could not reproduce for a reason no rule states.
     *
     * <p>So {@link #HOUSEHOLD_SIZE} is a target: households are four people where four fit, three where
     * a pair would otherwise be split, and the last one may be smaller than four. No founder appears
     * twice, no household is empty, and membership means co-residence and nothing else — no parent
     * link, no sibling link and no dependence is recorded or implied.
     */
    private static List<FoundingHousehold> householdsOf(SettlementId host, int founderCount,
            int[] partnerOf) {
        List<FoundingHousehold> households = new ArrayList<>();
        boolean[] placed = new boolean[founderCount];
        List<Persons.FounderRef> filling = new ArrayList<>(HOUSEHOLD_SIZE);
        for (int ordinal = 0; ordinal < founderCount; ordinal++) {
            if (placed[ordinal]) {
                continue;
            }
            int partner = partnerOf[ordinal];
            int needed = partner < 0 ? 1 : 2;
            if (filling.size() + needed > HOUSEHOLD_SIZE) {
                households.add(new FoundingHousehold(host, List.copyOf(filling)));
                filling.clear();
            }
            filling.add(new Persons.FounderRef(ordinal));
            placed[ordinal] = true;
            if (partner >= 0) {
                filling.add(new Persons.FounderRef(partner));
                placed[partner] = true;
            }
        }
        if (!filling.isEmpty()) {
            households.add(new FoundingHousehold(host, List.copyOf(filling)));
        }
        return households;
    }
}
