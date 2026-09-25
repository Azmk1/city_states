/**
 * The simulation core: everything about the world model that does not need Minecraft.
 *
 * <p>Rules this package is built on, in order of importance:
 *
 * <ol>
 *   <li><b>No Minecraft, NeoForge or Mojang types.</b> Not on the classpath, not in the
 *       signatures, not in the bytecode. Enforced by {@code :simulation:checkNoMinecraftReferences}.
 *   <li><b>Deterministic and headless.</b> A tick is a function of the previous state plus
 *       the ports passed in; nothing reads a wall clock, a thread-local or a static registry.
 *   <li><b>Fixed step, coarse cadence.</b> The clock advances exactly one tick per
 *       {@link com.citystates.simulation.WorldSimulation#tick()}. Subsystems declare how often
 *       they need to run, so nothing has to be simulated every tick just because it exists.
 *   <li><b>The world is read through ports, never scanned.</b> {@link com.citystates.simulation.WorldView}
 *       deliberately exposes queries, not collections: there is no "give me every chunk" or
 *       "give me every entity" method, because that shape of API is what turns a simulation
 *       into a per-tick full-world scan.
 *   <li><b>State lives on the server.</b> This module holds the authoritative model; the glue
 *       module decides when to advance it, which is server-side only.
 * </ol>
 *
 * <p>See {@code docs/adr/0002-module-boundaries.md} and {@code docs/adr/0003-persistence.md}
 * for the reasoning behind these rules.
 */
package com.citystates.simulation;
