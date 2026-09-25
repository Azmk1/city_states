package com.citystates.neoforge;

import com.citystates.simulation.building.Building;
import com.citystates.simulation.building.BuildingProjection;
import com.citystates.simulation.building.Construction;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Two sentences describing how a world's buildings stand: what has been built, and how much of it
 * has reached the world.
 *
 * <p>Buildings are the only subsystem whose state can be interesting precisely when nothing is
 * happening: a finished construction is silent, and a finished projection is silent in a way that
 * looks identical to a paused one. So the startup log and the status command both report the same
 * two breakdowns, and there is one place that decides what they look like — a second copy would be
 * one more place to keep in step.
 *
 * <p>Statuses are listed in the core's own declaration order rather than in the order they happen,
 * and a status with no buildings is left out, so a world of finished buildings reads
 * {@code 3 complete} and a mixed one reads {@code 2 complete, 1 in progress}. The counts always sum
 * to the number of buildings, which is the property that makes the line trustworthy.
 *
 * <p>Two near-identical loops rather than one generic one, on purpose: there are two statuses to
 * count, and a helper that takes a type parameter, an array and a function to satisfy them is a
 * small framework for the sake of removing six lines. When a third kind of building state exists,
 * that is the moment to look again.
 */
final class BuildingSummary {

    private BuildingSummary() {
    }

    /**
     * The construction states of the given buildings, as a short phrase.
     *
     * @param buildings the world's buildings, in creation order
     * @return a phrase such as {@code 2 complete, 1 in progress}, or {@code none} for no buildings
     */
    static String constructions(List<Building> buildings) {
        Objects.requireNonNull(buildings, "buildings");
        if (buildings.isEmpty()) {
            return "none";
        }
        Map<Construction.Status, Integer> counts = new EnumMap<>(Construction.Status.class);
        for (Building building : buildings) {
            counts.merge(building.construction().status(), 1, Integer::sum);
        }
        StringBuilder phrase = new StringBuilder();
        for (Construction.Status status : Construction.Status.values()) {
            append(phrase, counts.get(status), status.label());
        }
        return phrase.toString();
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
            append(phrase, counts.get(status), status.persistedId());
        }
        return phrase.toString();
    }

    /** Appends one {@code "n label"} term, or nothing at all for a status no building is in. */
    private static void append(StringBuilder phrase, Integer count, String label) {
        if (count == null) {
            return;
        }
        if (phrase.length() > 0) {
            phrase.append(", ");
        }
        phrase.append(count).append(' ').append(label);
    }
}
