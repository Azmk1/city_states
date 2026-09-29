package com.citystates.simulation.founding;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.FreshWorld;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.demography.FertilityV1Policy;
import com.citystates.simulation.demography.MortalityV1Policy;
import com.citystates.simulation.person.BiologicalSex;
import com.citystates.simulation.person.HumanTime;
import com.citystates.simulation.person.Persons;
import com.citystates.simulation.settlement.SettlementId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * What a founding population is, as relationships rather than as numbers.
 *
 * <p>Every assertion here is a property the policy <i>states</i> — a plan is a pure function of its
 * size and the epoch; no founder's life predates the world; every pair is one of each classification,
 * inside the window Fertility V1 will actually read, sharing a household; no two founders share a
 * birthday; nobody is named, parented or employed. Almost nothing in this file pins a literal, because
 * a literal is how a policy stops being a policy: the ages are asserted against the bands they were
 * built from, the epoch against the oldest authorised age, and the pairing against the predicate the
 * demographic loop will later ask.
 *
 * <p>The numbers behind the selected size are {@code MeasureFoundingPopulationPolicyTest}'s, and the
 * reasoning is {@code docs/adr/0049-founding-population-policy.md}.
 */
class FoundingPolicyTest {

    private static final SettlementId HOST = SettlementId.of(1L);

    @Test
    void aPlanIsAPureFunctionOfItsSizeAndTheEpoch() {
        Founding first = FoundingPolicy.plan(HOST, FreshWorld.epoch());
        Founding second = FoundingPolicy.plan(HOST, FreshWorld.epoch());

        assertEquals(first.founders(), second.founders());
        assertEquals(first.households(), second.households());
        assertEquals(first.spousePairs(), second.spousePairs());

        // Two plans of the same size are equal field by field, which is what "deterministic" means for
        // a policy with no stream: there is nothing to seed and nothing to restore.
        List<Persons.Founder> founders = first.founders();
        for (int ordinal = 0; ordinal < founders.size(); ordinal++) {
            Persons.Founder founder = founders.get(ordinal);
            assertTrue(founder.name().isEmpty(), "a founder is never given a name");
            assertEquals(founder.settlementId(), HOST);
            assertEquals(founder.birthAt(), first.founders().get(ordinal).birthAt());
        }

        // A different epoch moves every birth time by the same amount and changes nothing else, so the
        // plan's structure is not a function of where the clock happened to be.
        SimulationTime later = SimulationTime.of(FreshWorld.EPOCH_TICKS + HumanTime.TICKS_PER_YEAR);
        Founding shifted = FoundingPolicy.plan(HOST, later);
        for (int ordinal = 0; ordinal < founders.size(); ordinal++) {
            long before = founders.get(ordinal).birthAt().tick();
            long after = shifted.founders().get(ordinal).birthAt().tick();
            assertEquals(HumanTime.TICKS_PER_YEAR, after - before);
        }
    }

    @Test
    void everyFounderLivesInsideTheWorldAndNoTwoShareABirthday() {
        Founding plan = FoundingPolicy.plan(HOST, FreshWorld.epoch());
        Set<Long> birthTicks = new HashSet<>();
        long oldestAge = 0L;

        for (Persons.Founder founder : plan.founders()) {
            long birth = founder.birthAt().tick();
            assertTrue(birth >= 0L, "a founder must not need a birth before the world's origin");
            assertTrue(birth <= FreshWorld.EPOCH_TICKS,
                    "a founder must not be born after the world's first tick");
            assertTrue(birthTicks.add(birth),
                    "two founders share a birthday, so they will cross every age boundary together");
            oldestAge = Math.max(oldestAge, FreshWorld.EPOCH_TICKS - birth);
        }

        // The epoch exists to hold the oldest life the policy states, and the policy is bounded by the
        // epoch: this is the contract between the two constants, asserted as a relationship.
        assertTrue(oldestAge < FoundingPolicy.OLDEST_FOUNDER_AGE_YEARS * HumanTime.TICKS_PER_YEAR,
                "no founder's age may reach the oldest authorised age, or a birth would fall before"
                        + " tick zero");
        assertTrue(FoundingPolicy.OLDEST_FOUNDER_AGE_YEARS * HumanTime.TICKS_PER_YEAR
                        <= FreshWorld.EPOCH_TICKS,
                "the epoch must be able to represent the oldest age this policy will ever state");
    }

    @Test
    void everyFounderIsAgedInsideTheBandThatHoldsThem() {
        int[] expected = FoundingPolicy.apportion(FoundingPolicy.FOUNDER_COUNT,
                FoundingPolicy.BAND_WEIGHTS);
        int[] observed = new int[expected.length];
        List<Persons.Founder> founders = FoundingPolicy.plan(HOST, FreshWorld.epoch()).founders();

        assertEquals(FoundingPolicy.FOUNDER_COUNT, founders.size());
        for (Persons.Founder founder : founders) {
            long age = FreshWorld.EPOCH_TICKS - founder.birthAt().tick();
            observed[bandOf(age)]++;
        }
        assertEquals(boxed(expected), boxed(observed),
                "the ages must sit in the bands the apportionment gave them");
        for (int band = 0; band < expected.length; band++) {
            assertTrue(expected[band] > 0, "band " + band + " is empty at the selected size");
        }
    }

    @Test
    void theApportionmentSumsToTheSizeExactlyAtEverySize() {
        for (int size = 1; size <= 300; size++) {
            int[] counts = FoundingPolicy.apportion(size, FoundingPolicy.BAND_WEIGHTS);
            int total = 0;
            for (int count : counts) {
                assertTrue(count >= 0);
                total += count;
            }
            assertEquals(size, total, "a founder was lost or invented in the rounding at size " + size);
        }

        // The selected size divides the weights exactly, so no rounding happens at all in production;
        // these two are pinned because they are the shapes the arithmetic takes when it does.
        assertEquals(List.of(8, 22, 46, 12, 8, 4), boxed(FoundingPolicy.apportion(100,
                FoundingPolicy.BAND_WEIGHTS)));
        assertEquals(List.of(2, 4, 9, 2, 2, 1), boxed(FoundingPolicy.apportion(20,
                FoundingPolicy.BAND_WEIGHTS)));
        assertEquals(List.of(0, 0, 0, 0, 0, 0), boxed(FoundingPolicy.apportion(0,
                FoundingPolicy.BAND_WEIGHTS)));
    }

    @Test
    void everyFounderHasKnownBiologyAndPairedFoundersAreOneOfEach() {
        List<Persons.Founder> founders = FoundingPolicy.plan(HOST, FreshWorld.epoch()).founders();
        List<Founding.SpousePair> pairs = FoundingPolicy.plan(HOST, FreshWorld.epoch()).spousePairs();

        long males = 0L;
        for (Persons.Founder founder : founders) {
            Optional<BiologicalSex> sex = founder.biologicalSex();
            assertTrue(sex.isPresent(),
                    "an unpaired founder may not be left unknown merely because fertility reads pairs");
            assertNotEquals(BiologicalSex.INTERSEX, sex.orElseThrow(),
                    "INTERSEX is representable but its founding frequency was never authorised");
            if (sex.orElseThrow() == BiologicalSex.MALE) {
                males++;
            }
        }
        assertEquals(founders.size(), males * 2L,
                "an alternating assignment must balance the population exactly at an even size");

        Set<Integer> paired = new HashSet<>();
        for (Founding.SpousePair pair : pairs) {
            int first = pair.first().ordinal();
            int second = pair.second().ordinal();
            assertTrue(paired.add(first) && paired.add(second),
                    "a founder cannot be in two pairs");
            assertNotEquals(founders.get(first).biologicalSex(), founders.get(second).biologicalSex(),
                    "a founding pair must be one of each classification, or it is inert");
        }
    }

    @Test
    void pairsAreEligibleByTheRuleThatWillReadThemAndBeginInOneHousehold() {
        Founding plan = FoundingPolicy.plan(HOST, FreshWorld.epoch());
        List<Persons.Founder> founders = plan.founders();
        List<Founding.SpousePair> pairs = plan.spousePairs();

        int eligible = 0;
        for (Persons.Founder founder : founders) {
            long age = HumanTime.yearsLived(FreshWorld.EPOCH_TICKS - founder.birthAt().tick());
            if (age >= FertilityV1Policy.MINIMUM_FERTILE_AGE_YEARS
                    && age < FertilityV1Policy.MAXIMUM_FERTILE_AGE_YEARS) {
                eligible++;
            }
        }
        assertEquals(eligible * FoundingPolicy.PAIRED_PERCENT / 100 / 2, pairs.size(),
                "the paired share must be the stated fraction of the eligible population, rounded to"
                        + " whole pairs");
        assertTrue(pairs.size() > 0, "a founded world must not begin with no eligible pair at all");

        Set<Integer> inAHousehold = new HashSet<>();
        for (FoundingHousehold household : plan.households()) {
            inAHousehold.addAll(household.members().stream().map(Persons.FounderRef::ordinal).toList());
        }
        for (Founding.SpousePair pair : pairs) {
            assertTrue(inAHousehold.contains(pair.first().ordinal())
                            && inAHousehold.contains(pair.second().ordinal()),
                    "every founder lives in a household");
            assertTrue(shareHousehold(plan, pair),
                    "a pair that does not share a household is a pair Fertility V1 will refuse");
        }
    }

    @Test
    void thePairingProducesNoExtremeAgeGapsAndLeavesTheOlderTailUnpaired() {
        Founding plan = FoundingPolicy.plan(HOST, FreshWorld.epoch());
        List<Persons.Founder> founders = plan.founders();
        long minimum = Long.MAX_VALUE;
        long maximum = 0L;

        Set<Integer> pairedOrdinals = new HashSet<>();
        for (Founding.SpousePair pair : plan.spousePairs()) {
            long first = ageTicks(founders.get(pair.first().ordinal()));
            long second = ageTicks(founders.get(pair.second().ordinal()));
            long gap = Math.abs(first - second);
            minimum = Math.min(minimum, gap);
            maximum = Math.max(maximum, gap);
            assertTrue(gap > 0L, "a pair with no age difference would share an age in a way the"
                    + " spread exists to prevent");
            assertTrue(gap < HumanTime.TICKS_PER_YEAR,
                    "corresponding positions in two age-ordered lists must not marry the youngest"
                            + " founder to the oldest");
            pairedOrdinals.add(pair.first().ordinal());
            pairedOrdinals.add(pair.second().ordinal());
        }
        assertTrue(minimum < HumanTime.TICKS_PER_YEAR && maximum < HumanTime.TICKS_PER_YEAR);

        // The paired founders are the younger eligible ones and the unpaired tail is older, which is
        // what "the first positions of two age-ordered lists" means. It is initial state, not a rule
        // about who may reproduce: every unpaired founder is still an ordinary eligible person.
        long oldestPaired = 0L;
        long youngestUnpaired = Long.MAX_VALUE;
        for (int ordinal = 0; ordinal < founders.size(); ordinal++) {
            long age = ageTicks(founders.get(ordinal));
            if (HumanTime.yearsLived(age) < FertilityV1Policy.MINIMUM_FERTILE_AGE_YEARS
                    || HumanTime.yearsLived(age) >= FertilityV1Policy.MAXIMUM_FERTILE_AGE_YEARS) {
                continue;
            }
            if (pairedOrdinals.contains(ordinal)) {
                oldestPaired = Math.max(oldestPaired, age);
            } else {
                youngestUnpaired = Math.min(youngestUnpaired, age);
            }
        }
        assertTrue(youngestUnpaired > oldestPaired);
    }

    @Test
    void householdsAreFourWhereFourFitAndNeverSplitAPair() {
        Founding plan = FoundingPolicy.plan(HOST, FreshWorld.epoch());
        List<FoundingHousehold> households = plan.households();
        Set<Integer> seen = new HashSet<>();

        assertFalse(households.isEmpty(), "a founding population lives somewhere");
        for (FoundingHousehold household : households) {
            assertEquals(HOST, household.settlementId());
            assertFalse(household.members().isEmpty(), "an empty founding household says nothing");
            assertTrue(household.members().size() <= FoundingPolicy.HOUSEHOLD_SIZE,
                    "the household target is four and the pair rule is what may make it three");
            for (Persons.FounderRef member : household.members()) {
                assertTrue(seen.add(member.ordinal()),
                        "a founder cannot live in two households");
            }
        }
        assertEquals(FoundingPolicy.FOUNDER_COUNT, seen.size(),
                "every founder must live in exactly one household");
    }

    @Test
    void anEmptyOrImpossibleRequestIsRefusedRatherThanHalfBuilt() {
        Founding empty = FoundingPolicy.plan(HOST, FreshWorld.epoch(), 0);
        assertTrue(empty.founders().isEmpty());
        assertTrue(empty.households().isEmpty());
        assertTrue(empty.spousePairs().isEmpty());

        assertThrows(IllegalArgumentException.class,
                () -> FoundingPolicy.plan(HOST, FreshWorld.epoch(), -1));

        // A clock that cannot hold the oldest authorised life is a refusal, not a clamped birth time:
        // the policy and the epoch must agree, and a divergence is a bug rather than a small world.
        SimulationTime tooEarly = SimulationTime.of(
                FoundingPolicy.OLDEST_FOUNDER_AGE_YEARS * HumanTime.TICKS_PER_YEAR / 2L);
        assertThrows(IllegalStateException.class, () -> FoundingPolicy.plan(HOST, tooEarly, 200));
    }

    @Test
    void theDemographicWindowsAgreeSoTheEpochLandsOnBoth() {
        assertEquals(FertilityV1Policy.EVALUATION_WINDOW_DAYS, MortalityV1Policy.EVALUATION_WINDOW_DAYS,
                "the epoch is a multiple of one window and must be a multiple of the other");
        assertEquals(0L, FreshWorld.EPOCH_TICKS % FertilityV1Policy.EVALUATION_WINDOW_TICKS);
        assertEquals(0L, FreshWorld.EPOCH_TICKS % MortalityV1Policy.EVALUATION_WINDOW_TICKS);
    }

    // --- helpers ---------------------------------------------------------------------------------------

    private static long ageTicks(Persons.Founder founder) {
        return FreshWorld.EPOCH_TICKS - founder.birthAt().tick();
    }

    private static int bandOf(long ageTicks) {
        for (int band = 0; band < FoundingPolicy.BAND_LOWER_YEARS.length; band++) {
            long low = FoundingPolicy.BAND_LOWER_YEARS[band] * HumanTime.TICKS_PER_YEAR;
            long high = (band + 1 < FoundingPolicy.BAND_LOWER_YEARS.length
                    ? FoundingPolicy.BAND_LOWER_YEARS[band + 1]
                    : FoundingPolicy.OLDEST_FOUNDER_AGE_YEARS) * HumanTime.TICKS_PER_YEAR;
            if (ageTicks >= low && ageTicks < high) {
                return band;
            }
        }
        throw new AssertionError("a founder is older than the oldest band: " + ageTicks);
    }

    private static boolean shareHousehold(Founding plan, Founding.SpousePair pair) {
        for (FoundingHousehold household : plan.households()) {
            List<Integer> members = new ArrayList<>(
                    household.members().stream().map(Persons.FounderRef::ordinal).toList());
            if (members.contains(pair.first().ordinal()) && members.contains(pair.second().ordinal())) {
                return true;
            }
        }
        return false;
    }

    private static List<Integer> boxed(int[] values) {
        List<Integer> boxed = new ArrayList<>(values.length);
        for (int value : values) {
            boxed.add(value);
        }
        return boxed;
    }
}
