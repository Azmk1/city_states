package com.citystates.neoforge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.person.Occupation;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.person.PersonLocation;
import com.citystates.simulation.settlement.SettlementId;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * The label a projected villager wears, and the fact that it is only a label.
 *
 * <p>When a person has a name the entity shows it unchanged. When they do not, the adapter derives a
 * reference from their {@link PersonId} so an operator can tell two unlabelled villagers apart. The
 * whole point of the second case is that it is a <b>rendering</b>: it is computed at materialisation
 * time, it lives on the entity, and nothing reads it back. The decision is
 * {@code docs/adr/0041-name-and-identity-label-semantics.md}.
 */
class PersonProjectorLabelTest {

    private static final SettlementId AQUILEIA = SettlementId.of(1L);

    @Test
    void aNamedPersonIsLabelledWithTheirNameUnchanged() {
        Person person = person(PersonId.of(7L), Optional.of("Amina"));

        assertEquals("Amina", PersonProjector.projectionLabel(person),
                "a name the model knows is shown as it was given; the adapter does not embellish it");
    }

    @Test
    void anUnnamedPersonIsLabelledFromTheirIdAndTheLabelIsNotTheirName() {
        Person person = person(PersonId.of(186L), Optional.empty());

        assertEquals("Person #186", PersonProjector.projectionLabel(person));
        assertTrue(person.name().isEmpty(),
                "the person the label refers to still has no name: deriving a string for the entity"
                        + " is a rendering, and it must not have been written into the record it is"
                        + " rendering");
    }

    @Test
    void theLabelIsDerivedFromTheIdAndNotCarriedByIt() {
        Person person = person(PersonId.of(186L), Optional.empty());

        String label = PersonProjector.projectionLabel(person);
        assertEquals("Person #" + person.id().value(), label,
                "the only input is the id, so the label is reproducible from canonical state alone"
                        + " and there is nothing to keep in sync with it");
        assertFalse(person.toString().contains(label),
                "and it appears nowhere in the record itself, so a save carries the absence rather"
                        + " than the presentation");
    }

    private static Person person(PersonId id, Optional<String> name) {
        return new Person(id, name, AQUILEIA, true, 0L, false, List.of(), Optional.empty(),
                Optional.empty(), PersonLocation.atSettlement(), Occupation.UNASSIGNED, Optional.empty());
    }
}
