package com.citystates.neoforge;

import com.citystates.simulation.building.Building;
import com.citystates.simulation.building.BuildingProjection;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * One sentence describing how a world's building projections stand.
 *
 * <p>Buildings are the only subsystem whose state can be interesting precisely when nothing is
 * happening: a finished projection is silent, and a paused one is silent in a way that looks
 * identical to a finished one. So both the startup log and the status command report the same
 * breakdown, and there is one place that decides what it looks like — a second copy would be one
 * more place to keep in step.
 *
 * <p>Statuses are listed in the core's own declaration order rather than in the order they happen,
 * and a status with no buildings is left out, so a world of finished buildings reads
 * {@code 3 complete} and a mixed one reads {@code 2 complete, 1 conflicted}. The counts always sum
 * to the number of buildings, which is the property that makes the line trustworthy.
 */
final class BuildingSummary {

    private BuildingSummary() {
    }

    /**
     * The projection states of the given buildings, as a short phrase.
     *
     * @param buildings the world's buildings, in creation order
     * @return a phrase such as {@code 2 complete, 1 in progress}, or {@code none} for no buildings
     */
    static String projections(List<Building> buildings) {
        Objects.requireNonNull(buildings, "buildings");
        if (buildings.isEmpty()) {
            return "none";
        }
        Map<BuildingProjection.Status, Integer> counts =
                new EnumMap<>(BuildingProjection.Status.class);
        for (Building building : buildings) {
            counts.merge(building.projection().status(), 1, Integer::sum);
        }
        StringBuilder phrase = new StringBuilder();
        for (BuildingProjection.Status status : BuildingProjection.Status.values()) {
            Integer count = counts.get(status);
            if (count == null) {
                continue;
            }
            if (phrase.length() > 0) {
                phrase.append(", ");
            }
            phrase.append(count).append(' ').append(status.persistedId());
        }
        return phrase.toString();
    }
}
