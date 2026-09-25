/**
 * Logical buildings: identity, ownership, anchor, how far the construction has got, and the small
 * amount of projection progress a conservative block projection needs in order to resume safely.
 *
 * <p>Nothing in this package knows about Minecraft. A building is declared to exist by the
 * simulation and is only ever <i>projected</i> into blocks by the glue module. The blueprint here
 * is a fixed, hand-written shape expressed in local offsets and this package's own
 * {@link com.citystates.simulation.building.BlockKind} vocabulary, which is deliberately not a game
 * type: the core has to be able to say what it wants a cell to hold without naming a Minecraft
 * block.
 *
 * <p>A building's identity is a {@link com.citystates.simulation.building.BuildingId} allocated by
 * {@link com.citystates.simulation.building.Buildings} in creation order. No block, chunk or entity
 * participates in it, so a building that has never been projected — or whose projection was paused,
 * completed, or interrupted by a restart — is still the same building with the same id.
 *
 * <p>The projection is one-way and additive. Progress is one bit per blueprint cell rather than a
 * copy of the structure, so resume and restart are bounded and idempotent, and a cell already
 * confirmed is never examined or rewritten again. See {@code docs/adr/0011-building-projection.md}.
 *
 * <p>Construction comes before projection and is entirely logical. {@link
 * com.citystates.simulation.building.Construction} is a counter advanced on a coarse simulated
 * cadence by {@link com.citystates.simulation.building.ConstructionSubsystem}, so a building
 * finishes whether or not its chunk is loaded, and a finished building whose projection has not
 * begun — or whose chunk is still unloaded — is a normal state of the world. See
 * {@code docs/adr/0012-logical-construction.md}.
 */
package com.citystates.simulation.building;
