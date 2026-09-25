package com.citystates.neoforge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.settlement.SettlementId;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

class PersonProjectionMetadataTest {

    @Test
    void metadataRoundTripsThroughNeoForgePersistentNbt() {
        PersonProjectionMetadata metadata = new PersonProjectionMetadata(PersonId.of(7L), 3L);
        CompoundTag tag = new CompoundTag();

        metadata.writeTo(tag);
        PersonProjectionMetadata decoded = PersonProjectionMetadata.from(tag).orElseThrow();

        assertEquals(metadata, decoded);
        assertEquals(7L, tag.getLong(PersonProjector.PERSON_ID_KEY).orElseThrow());
        assertEquals(3L, tag.getLong(PersonProjector.PROJECTION_EPOCH_KEY).orElseThrow());
    }

    @Test
    void staleMetadataCannotMatchTheCurrentLogicalProjection() {
        Person current = new Person(PersonId.of(7L), "Lucia", SettlementId.of(1L), 3L, true);
        PersonProjectionMetadata stale = new PersonProjectionMetadata(PersonId.of(7L), 2L);
        PersonProjectionMetadata currentMetadata = new PersonProjectionMetadata(PersonId.of(7L), 3L);

        assertFalse(current.acceptsProjection(stale.projectionEpoch()));
        assertTrue(current.acceptsProjection(currentMetadata.projectionEpoch()));
    }

    @Test
    void malformedOrAbsentMetadataIsRejected() {
        assertTrue(PersonProjectionMetadata.from(new CompoundTag()).isEmpty());

        CompoundTag malformed = new CompoundTag();
        malformed.putLong(PersonProjector.PERSON_ID_KEY, 0L);
        malformed.putLong(PersonProjector.PROJECTION_EPOCH_KEY, 1L);
        assertTrue(PersonProjectionMetadata.from(malformed).isEmpty());
    }
}
