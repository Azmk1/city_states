package com.citystates.simulation.history;

import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.person.Person;
import java.util.Objects;
import java.util.Optional;

/**
 * A person began existing.
 *
 * <p>The fact carries the immutable person as it was at birth — its stable logical id, name,
 * settlement, exact birth time and the parent ids the birth recorded — rather than a reference into
 * the live people. A later projection, death or relationship change never rewrites this snapshot, so
 * history keeps saying what was true when somebody was born, exactly as a founding fact keeps the
 * settlement as it was founded.
 *
 * <p>A person is born once. The only thing that records this fact is the birth transaction on
 * {@link com.citystates.simulation.WorldSimulation}, which creates the identity it describes, so a
 * second birth fact for one person is a document the model cannot have produced; the load path
 * rejects it rather than choosing between two births.
 *
 * @param at when the birth was recorded, which is the newborn's own birth time
 * @param newborn the person as they were at birth, including the parent ids recorded by it
 */
public record PersonBorn(SimulationTime at, Person newborn) implements HistoricalFact {

    public PersonBorn {
        Objects.requireNonNull(at, "at");
        Objects.requireNonNull(newborn, "newborn");
        if (!newborn.alive()) {
            throw new IllegalArgumentException("a birth fact must carry a living person: " + newborn.id());
        }
        if (!newborn.birthAt().equals(Optional.of(at))) {
            throw new IllegalArgumentException("a birth fact at " + at + " must carry a person born then,"
                    + " but person " + newborn.id().value() + " says " + newborn.birthAt()
                    .map(born -> "tick " + born.tick()).orElse("unknown"));
        }
    }
}
