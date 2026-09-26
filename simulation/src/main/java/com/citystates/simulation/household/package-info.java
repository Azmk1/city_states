/**
 * Logical households: who lives with whom, and which building is their home.
 *
 * <p>A household is a persistent fact about the world that depends on nothing physical. It exists
 * whether or not any of its people are materialized as entities, whether or not its home has been
 * projected into blocks, and whether or not any chunk is loaded. Nothing in this package knows about
 * Minecraft: a home is a {@link com.citystates.simulation.building.BuildingId}, never a position.
 *
 * <p>The relationship is stored in one direction only — a household names its members and its home —
 * and every other question ("which household is this person in", "who lives here") is derived by
 * scanning the collection. A person's semantic location may name a household id when at home, but
 * it does not duplicate this record's building reference. There is deliberately no household system
 * that ticks: this package exists to prove that the relationship can be modelled and persisted
 * without a physical world, not to simulate family life.
 */
package com.citystates.simulation.household;
