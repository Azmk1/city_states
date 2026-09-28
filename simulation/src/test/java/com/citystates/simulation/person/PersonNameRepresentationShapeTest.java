package com.citystates.simulation.person;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.citystates.simulation.settlement.SettlementId;
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * The A4.4.1 cost harness priced hypothetical record shapes; this pins the one the model adopted.
 *
 * <p>{@code MeasureOptionalPersonNameCostTest} priced three rows against a required-String
 * baseline: a bare reference, a present {@code Optional<String>}, and an absent one. Those figures
 * are only worth carrying forward while the shape they priced is the shape the model actually
 * stores, so this asserts the correspondence instead of assuming it. If a future slice reopens how
 * a person's name is held, this fails and the recorded numbers must be re-measured rather than
 * quoted — which is the whole reason the measurement is committed next to the code.
 */
class PersonNameRepresentationShapeTest {

    private static final RecordComponent NAME = Arrays.stream(Person.class.getRecordComponents())
            .filter(component -> component.getName().equals("name"))
            .findFirst()
            .orElseThrow(() -> new AssertionError("Person declares no name component"));

    @Test
    void theNameComponentIsAnOptionalOfStringExactlyAsTheHarnessPricedIt() {
        assertEquals(Optional.class, NAME.getType(),
                "the measured shape is Optional<String>: a bare String is a different shape with"
                        + " different numbers, and a person the world has no name for cannot exist in"
                        + " it at all");
        assertEquals(String.class.getName(),
                ((java.lang.reflect.ParameterizedType) NAME.getGenericType())
                        .getActualTypeArguments()[0].getTypeName(),
                "the parameter is String, so an absent name retains nothing at all");
    }

    @Test
    void aNullNameIsRefusedTheWayEveryOtherRecordComponentIs() {
        // Optional is not a licence to pass null: Optional.of(null) fails at the call site, and the
        // record itself refuses a null Optional rather than reading it as "no name".
        assertThrows(NullPointerException.class, () -> Optional.of((String) null));
        assertThrows(NullPointerException.class, () -> new Person(PersonId.of(1L), null, SettlementId.of(1L),
                true, 0L, false, List.of(), Optional.empty(), Optional.empty(),
                PersonLocation.atSettlement(), Occupation.UNASSIGNED, Optional.empty()));
    }
}
