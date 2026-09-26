package com.citystates.neoforge;

import com.citystates.simulation.household.Household;
import java.util.List;
import java.util.Objects;

/**
 * One sentence describing how a world's households stand: how many have a home, and how many people
 * live in any of them.
 *
 * <p>Household state is invisible in the world in a way building state is not. A household has no
 * blocks, no entity and no chunk of its own — a world with five households and a world with none
 * look identical from inside the game — so the startup log and the status command both report the
 * same breakdown, and this is the one place that decides what it looks like. A second copy would be
 * one more place to keep in step, exactly as with {@link BuildingSummary}.
 *
 * <p>The counts always account for every household and every member, which is the property that
 * makes the line worth trusting: {@code 2 with a home} and {@code 3 without} sum to the household
 * count the same line reports.
 */
final class HouseholdSummary {

    private HouseholdSummary() {
    }

    /**
     * The homes and membership of the given households, as a short phrase.
     *
     * @param households the world's households, in creation order
     * @return a phrase such as {@code 2 with a home, 3 without, 5 member(s)}, or {@code none} for no
     *     households
     */
    static String describe(List<Household> households) {
        Objects.requireNonNull(households, "households");
        if (households.isEmpty()) {
            return "none";
        }
        int withHome = 0;
        int members = 0;
        for (Household household : households) {
            if (household.hasHome()) {
                withHome++;
            }
            members += household.memberCount();
        }
        return withHome + " with a home, " + (households.size() - withHome) + " without, "
                + members + " member(s)";
    }
}
