package com.citystates.simulation.person;

import java.util.Objects;

/**
 * One relocation the daily routine has decided for one person.
 *
 * <p>A move is a decision, not a mutation: it names the person and the location they are to be at,
 * and {@link Persons#relocateForRoutine} decides whether the record has to change at all. The
 * routine computes these from the person's own state, so the person-level rules — alive, and no
 * stale projection left standing at the old location — are enforced once, where the records are.
 *
 * <p>It carries a {@link PersonLocation} rather than a building id, which is the point of the
 * {@link PersonLocation.AtWork} variant: a work move names no workplace at all, because the
 * person's occupation already names the one they go to. A home move names the household, whose home
 * building that household already owns. There is no third place in this design where a workplace or
 * a home building id could be written down.
 *
 * @param personId who moves
 * @param location where they are to be afterwards
 */
public record RoutineMove(PersonId personId, PersonLocation location) {

    public RoutineMove {
        Objects.requireNonNull(personId, "personId");
        Objects.requireNonNull(location, "location");
    }
}
