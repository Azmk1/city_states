# ADR-0008: Operator commands are glue over the simulation, and nothing else

- **Status:** accepted
- **Date:** 2026-09-25

## Context

The simulation can now found settlements and grow them on its own, but the only way to get a
settlement into a world is to hand-write an NBT file. That is a poor way to develop a simulation:
every question about the world — is population moving, what does a settlement look like, does
something survive a restart — costs a fixture file and a restart, and the fixture has to be written
in the exact schema the current build happens to read.

A second consideration argues for care rather than enthusiasm. A command surface is a place where
domain invariants quietly get bypassed, because a command is an entry point that can do things a
domain object would refuse: set a population, point a settlement at an impossible location, or write
straight into storage and leave the history disagreeing with the state. The command layer is where a
simulation core stops being authoritative and starts being a suggestion.

So the question is not "should we have commands" — they should have existed before the first domain
object — it is what the command layer is allowed to be.

## Decision

**One Brigadier tree, registered in the glue, whose every mutation is an existing
`WorldSimulation` operation.**

```java
/citystates status                      tick, schema version, subsystem ids, counts, persistence
/citystates list                        one line per settlement
/citystates info <id>                   one settlement, including the history about it
/citystates found <name> <x> <z> [dimension]
```

**Additive scope update (2026-09-25).** The four-command surface above records the original
checkpoint. The first earned person projection adds one focused `person` subtree with `create`,
`info`, `materialize` and `dematerialize`; it does not add arbitrary state editing. Logical changes
still call `WorldSimulation` first, and only the explicit materialization operation then reaches the
feature-specific Minecraft adapter. The permission boundary, model-first rule and rejection of a
general command framework are unchanged.

**Player-interest scope update (2026-09-25).** V1 automatic person interest is deliberately not a new
command surface. The bounded server-side poller calls the same `WorldSimulation` projection
operations and the same feature-specific adapter as the commands. An explicit materialization takes
adapter ownership from the automatic policy, while explicit dematerialization still invalidates the
projection. Thus the debugging commands retain their V0 behaviour, no arbitrary state-edit verb is
added, and the model-first boundary is unchanged.

Supporting decisions:

1. **Minecraft types stop at `SimulationCommands`.** Brigadier, `CommandSourceStack`, `Component` and
   the permission types appear in the glue module and nowhere else; the core is still free of them
   and the build still proves it. Consistent with
   [ADR-0002](0002-module-boundaries.md).
2. **`found` calls `WorldSimulation.foundSettlement`, and that is the only way a command changes the
   world.** It cannot bypass the "settlement and its founding fact are created together" invariant,
   because the invariant lives in the method it calls. There is no delete, no rename, no move and no
   population setter, because the simulation has no such operations to call — the absence is a
   consequence of the model, not a restriction written in the command.
3. **The permission boundary is one constant, `Commands.LEVEL_GAMEMASTERS`**, applied through
   Brigadier's `requires`, which is evaluated before arguments are parsed. It is the level vanilla
   uses for administrative commands, and an operator — or RCON — can use it while a player cannot
   even see the subcommands.
4. **Read-only commands format, they do not decide.** All of the output is built by static methods
   that take a `WorldSimulation` and return lines of text, which is why the interesting behaviour is
   testable with no server, no Brigadier and no game.
5. **Domain validation is reported, not thrown at the operator.** An impossible coordinate, a
   malformed dimension id or a blank name is answered with the core's own message as a command
   failure. This was not the first implementation: a blank name initially surfaced as "an unexpected
   error occurred", which is both wrong and alarming in a log, and is the kind of thing only a real
   server run finds.
6. **Output is plain ASCII.** These lines are read in the server console and over RCON, where a
   non-ASCII separator arrives mangled. Also found by running it.
7. **The dimension argument is greedy, not `word()`.** Brigadier's word type stops at a colon, so
   `minecraft:the_nether` — the argument most likely to be typed — was unparseable without quoting.
   Found by typing the command; now pinned by a test that parses the literal command line.
8. **"History about a settlement" is a linear scan, written as an exhaustive switch.** History has no
   per-settlement index (see [ADR-0006](0006-world-history.md)), and this is an operator command
   rather than a hot path. The switch is the point: the fact type is sealed, so the second kind of
   fact will not compile until someone decides here, in one visible place, whether it can be about a
   settlement at all.
9. **It is not a framework.** No command registry, no permission framework, no client command, no
   completion of world content beyond the three vanilla dimension ids, and no per-entity
   subcommands. Each subcommand exists because a real question needed answering.

## Consequences

- **The world can be developed without touching a save file**, which is what the whole command layer
  is for. Found a settlement, watch population move, restart, see it again — no fixtures.
- **The simulation stays the only writer of simulation state.** A future command that wants to do
  something the model cannot do will fail to compile, and the answer will be a new model operation
  rather than a command that reaches around it.
- **The permission boundary is testable without a server**, because Brigadier applies the predicate
  to a real `CommandSourceStack` carrying a real `PermissionSet`; the tests build one and assert
  that a player, a moderator, a gamemaster and an owner get the four answers they should.
- **The command surface is now the second place that knows a fact type exists** (the first being the
  codec). That is two places, which is the point at which to start watching for a third.
- **`list` caps at twenty settlements and says how many it did not print**, so a clipped list cannot
  be mistaken for a small world.
- **`status` reports whether the session is read-only**, because the alternative — an administrator
  wondering why their changes keep vanishing — is a bad afternoon.

## Alternatives considered

**A general command framework, or a command per feature with its own registration.** Rejected. One
literal with four children is the entire surface; the point is that it stays small enough to read in
one sitting.

**Client-side commands.** Rejected: the simulation is server-authoritative, and a client command that
found a settlement would be a client asking the server to change authoritative state, which is the
same problem as client-side simulation with an extra step.

**A permission level of our own (for example, "may use citystates commands").** Rejected for now. The
gamemaster level is the boundary vanilla already defines, and inventing a parallel permission system
before there is a non-operator who needs a subset of these commands is a framework with no user.

**Commands that bypass the model for convenience (set population, teleport a settlement).** Rejected.
They are the reason this decision exists.

**Reading and writing files from a command (a debug dump, a load).** Rejected: the file format is
versioned and migrated by the loader, and a command that wrote it directly would be a second writer
to a format the loader validates. The dev-server NBT dump in the verification recipe reads the file;
nothing writes it but the simulation.
