/**
 * Logical resources: what a settlement holds, counted in whole units.
 *
 * <p>A resource quantity is a persistent fact about a settlement that depends on nothing physical. It
 * exists whether or not any chunk is loaded, whether or not any chest has been built, and whether or
 * not any entity exists. Nothing in this package knows about Minecraft: a quantity is a
 * {@code long}, never an item stack, a container, a coordinate or a chunk. That is the whole claim of
 * the package, and it is what a later production or consumption system needs in order to have a
 * canonical store to write to.
 *
 * <p>The vocabulary is closed and the arithmetic is total. There are two kinds, which is a proof
 * that a set of quantities works rather than a commodity taxonomy, and a quantity is a whole number
 * because nothing in the model divides a resource. A credit is overflow-safe; a debit larger than
 * the quantity held is refused rather than clamped; a negative quantity is not representable; and
 * zero is a valid quantity that can be reached and read. Enumeration follows the vocabulary's
 * declaration order rather than the order anything was written in, so a restored world reports the
 * same list as a fresh one.
 *
 * <p>There is deliberately no resource system that ticks. Nothing produces a resource, nothing
 * consumes one, and no settlement is visited merely because it has one. Subsistence capacity
 * ({@code docs/adr/0009-subsistence-capacity.md}) remains a separate number and is not reconciled with
 * any quantity here. See {@code docs/adr/0022-resource-ledger.md}.
 */
package com.citystates.simulation.resource;
