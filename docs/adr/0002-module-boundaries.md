# ADR-0002: A Minecraft-free simulation core with a thin glue module

- **Status:** accepted
- **Date:** 2026-09-24

## Context

Simulation mods of this size tend to rot in a specific way: the world model, the game hooks and the
serialisation format all grow into each other until nothing can be tested, reasoned about or
changed without a running game. The failure is gradual and invisible until the mod is too large to
fix. It is much cheaper to prevent with two directories and a build check than to undo later.

The project also has a stated invariant — simulation logic must be separable from Minecraft-specific
code — which only means something if something enforces it.

## Decision

Two Gradle modules with a one-way dependency, and the boundary enforced by the build:

```
:simulation   pure Java. Minecraft, NeoForge and Mojang types are forbidden.
     ^
     | implementation dependency
:neoforge     NeoForge glue. The only module that knows Minecraft exists.
```

### Rules

1. **`:simulation` never references a Minecraft, NeoForge or Mojang type** — not in signatures, not
   in the bytecode. Enforced by `:simulation:checkNoMinecraftReferences`, which scans the compiled
   classes and fails `check`. Note the practical consequence: no `Codec`, no `ResourceLocation`,
   no `BlockPos` in the core. Value types it needs (ids, positions) it defines itself.
2. **`:neoforge` contains no simulation rules.** It holds adapters and wiring only: the mod entry
   point, the ports' implementations, the server lifecycle, persistence I/O, and later networking
   and rendering. The working test is: *if a piece of logic could be tested without launching a
   game and it isn't in `:simulation`, it is in the wrong module.*
3. **The core owns the state; the glue owns the lifecycle.** `:neoforge` decides *when* a tick
   happens and *when* data is written; `:simulation` decides what a tick means.
4. **Ports are narrow, read-only and collection-free.** `WorldView` exposes `worldGameTime()` and
   `isChunkLoaded(x, z)`, and is documented to keep it that way. It deliberately has no "all chunks"
   or "all entities" method: that shape of API is how a simulation acquires a per-tick global scan,
   and once such a method exists somebody will call it every tick. Systems that need to know about
   many positions maintain their own incrementally updated index.
5. **Cadence is declared, not assumed.** `Subsystem.intervalTicks()` defaults to 1, and a subsystem
   that really does need every tick should say why in a comment. A settlement-growth pass that runs
   once per in-game day declares 24000 and costs nothing in between.
6. **Persistence shapes live in the core too.** `SimulationData` and its migration chain are plain
   Java in `:simulation`; the glue only maps them onto the loader's serialisation. This is what keeps
   the schema testable (see [0003-persistence.md](0003-persistence.md)).

### The seam, concretely

| Core type | Role | Implemented by |
| --- | --- | --- |
| `WorldSimulation` | owns the clock and the ordered subsystem list | core |
| `Subsystem` | a unit of simulation with a declared cadence | core, later |
| `SimulationContext` | the only thing a subsystem may see while ticking | core |
| `WorldView` | read-only port onto the game world | `MinecraftWorldView` |
| `Settlement` / `Settlements` | the world's settlements: state, never ticked | core |
| `WorldPosition` / `WorldDimension` | a logical world location, not a `BlockPos` | core |
| `HistoricalFact` / `WorldHistory` | what happened, in time order: recorded, never replayed | core |
| `SimulationData` | versioned persisted projection | `SavedSimulationState` |
| `PersistedFields` | the on-disk field vocabulary | `SimulationDataCodec` |

Domain types obey the same boundary as the engine: `Settlement` is a core record because it is a
world fact, not a Minecraft one, and the glue's only contribution is translating it to and from
the game's serialisation format. `WorldDimension` is the sharpest case of the rule, because it is
Minecraft's own concept: the core holds the dimension *id as a string* and never a `ResourceLocation`
or a level, so the game's registry is something the glue resolves rather than something the model
depends on.

## Consequences

- Crossing the boundary requires deliberately mapping types (a core position into a Minecraft one,
  and back). That friction is the point: it keeps Minecraft out of the model, and it is the same
  work a second loader would need.
- The core cannot use Mojang's serialisation or registry machinery, which is why the core has its
  own `data` package and the glue has the codec.
- A second loader later would be a second glue module, not a second codebase.
- The build is slightly more elaborate (multi-module, `evaluationDependsOn`, a jar that folds the
  core's classes in) and the mod jar is assembled from two modules. Accepted: the invariant is worth
  more than the simplified build.
- **The narrowness of `WorldView` is also what keeps the north-star architecture open.** Because
  there is no way to ask the core for "everything near here", a future system that needs spatial
  locality has to build and own an index rather than widen the port into a global scan. The
  candidate index is recorded, as a candidate, in
  [research/large-scale-simulation.md](../research/large-scale-simulation.md).

**Player-interest scope note (2026-09-25).** V1 person interest is glue lifecycle, not a core
subsystem: it observes Minecraft's online-player list and ready chunks, then invokes the existing
`WorldSimulation` projection operations. Its bounded O(players × people) scan does not widen
`WorldView` or enter the core. The measurement and conditional index trigger are recorded in
[PERFORMANCE.md](../PERFORMANCE.md); the original architectural direction is unchanged.

## Alternatives considered

**One module, disciplined by convention.** Rejected. "We will keep the model separate" is exactly
the intention every mod with this problem had; a build check is the only version of this rule that
survives contact with a deadline.

**A separate published library artifact for the core.** Rejected for now. It adds publishing and
versioning overhead before there is a second consumer; folding the core into the mod jar is enough
while the loader count is one.

**Depending on the core at runtime (separate jar in the mods folder or a nested jar).** Rejected.
It makes installation harder for players and gains nothing today; `jarJar`/nested jars remain an
option if the core ever needs to be shared between mods.
