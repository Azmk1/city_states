package com.citystates.simulation.history;

import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.person.Person;
import java.util.Objects;

/**
 * A person died.
 *
 * <p>The fact carries the immutable person as it was at death, including its stable logical id and
 * historical settlement association. It contains no entity UUID or projection-generation detail as
 * identity; the nested snapshot merely preserves what was true when the fact was recorded.
 *
 * @param at when the logical death was recorded
 * @param person the retained person as it was at death
 */
public record PersonDied(SimulationTime at, Person person) implements HistoricalFact {

    public PersonDied {
        Objects.requireNonNull(at, "at");
        Objects.requireNonNull(person, "person");
        if (person.alive()) {
            throw new IllegalArgumentException("a death fact must carry a dead person: " + person.id());
        }
    }
}
