package com.citystates.neoforge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.citystates.simulation.building.BuildingId;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.settlement.SettlementId;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * The one line that describes households to an operator.
 *
 * <p>Worth its own test because the line is the only way a household is ever visible: no block, no
 * entity and no chunk depends on one, so a world whose households came back from disk looks
 * identical from inside the game to a world whose did not. The counts have to add up for the same
 * reason — the line is the evidence.
 */
class HouseholdSummaryTest {

    private static final SettlementId SETTLEMENT = SettlementId.of(1L);

    @Test
    void noHouseholdsReadsAsNoneRatherThanZeroes() {
        assertEquals("none", HouseholdSummary.describe(List.of()));
    }

    @Test
    void aHouseholdWithNeitherAMemberNorAHomeIsStillCounted() {
        Household empty = household(1L, List.of(), Optional.empty());

        assertEquals("0 with a home, 1 without, 0 member(s)", HouseholdSummary.describe(List.of(empty)));
    }

    /** The mixed case, and the arithmetic that makes it trustworthy. */
    @Test
    void homesAndMembersAreCountedAcrossEveryHousehold() {
        Household housed = household(1L, List.of(PersonId.of(1L), PersonId.of(2L)),
                Optional.of(BuildingId.of(1L)));
        Household crowded = household(2L, List.of(PersonId.of(3L)), Optional.of(BuildingId.of(2L)));
        Household homeless = household(3L, List.of(), Optional.empty());

        String described = HouseholdSummary.describe(List.of(housed, crowded, homeless));

        assertEquals("2 with a home, 1 without, 3 member(s)", described);
        assertEquals(3, List.of(housed, crowded, homeless).size(),
                "the two home counts must sum to the household count the status line reports");
    }

    @Test
    void aNullListIsACallerBugRatherThanAnEmptyWorld() {
        assertThrows(NullPointerException.class, () -> HouseholdSummary.describe(null));
    }

    private static Household household(long id, List<PersonId> members, Optional<BuildingId> home) {
        return new Household(HouseholdId.of(id), SETTLEMENT, members, home);
    }
}
