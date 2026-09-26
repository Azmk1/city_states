/**
 * Logical people: deterministic identity, settlement association, semantic location, life state,
 * and projection-fencing state.
 *
 * <p>Location is a closed logical value: the person's settlement association or a household id
 * whose home building and logical anchor are owned by their respective records. It has no world
 * coordinate, chunk, entity or loadedness detail.
 *
 * <p>Nothing in this package knows about Minecraft. A physical entity may carry a {@link
 * com.citystates.simulation.person.PersonId}, but that metadata is never authoritative and an
 * entity UUID is never a person's identity.
 */
package com.citystates.simulation.person;
