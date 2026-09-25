/**
 * Domain objects for settlements: the first thing the simulation knows about the world.
 *
 * <p>The rules of {@link com.citystates.simulation} apply here unchanged: no Minecraft, no ticking,
 * no hidden global state. Domain types are immutable and validate themselves in their
 * constructors, so an instance that exists is an instance that is valid; the one place ids come
 * from anywhere else is {@link com.citystates.simulation.settlement.Settlements#restore}, which
 * validates hard because that is the only untrusted input the model has.
 */
package com.citystates.simulation.settlement;
