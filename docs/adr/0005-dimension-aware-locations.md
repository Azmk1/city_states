# ADR-0005: A location carries its dimension, from the first schema that had one

- **Status:** accepted
- **Date:** 2026-09-24

## Context

[ADR-0004](0004-settlements.md) modelled a settlement's location as an `(x, z)` pair and recorded the
omission of a dimension explicitly, as a decision rather than an oversight:

> Dimension handling belongs with the first system that cares (portals, trade routes, nether
> colonies), and it will be an additive schema change when it arrives.

It arrived with history. A historical fact is only meaningful if it says *where* it happened, and a
world with two settlements at `(64, -32)` — one in the overworld, one in the nether — has two
different worlds. More concretely: any later lookup of "which settlement is at this chunk" would have
to compare two coordinates that cannot be compared, and every dimension-aware system added after that
would have to work around a location type that cannot express one.

So the choice was to fix the location now, while there is one settlement and one schema to migrate,
or to keep building on an (x, z) pair and fix it when there were thousands of settlements, several
subsystems and a history format keyed on it.

## Decision

1. **A logical location is a dimension plus an anchor.** `WorldPosition(dimension, x, z)`.
2. **The dimension is a core value type, `WorldDimension`**, identified by the game's dimension id
   as a string (`minecraft:overworld`). The core never holds a `ResourceLocation`, a `Level`, a
   `ServerLevel` or a registry handle: the id is opaque data that the glue translates. This is the
   same boundary rule as everywhere else — a dimension is a world fact, so it belongs in the model
   as a value, and only its *resolution* belongs to the glue (see
   [0002-module-boundaries.md](0002-module-boundaries.md)).
3. **The overworld is a real value, not an absent field.** `WorldDimension.OVERWORLD` is a constant
   and `WorldPosition.overworld(x, z)` is a convenience, but a location always carries a dimension.
4. **The schema is bumped to 3 for this**, even though a dimension is additive and could have been
   defaulted in the codec. Two reasons: a v2 file's locations *mean* the overworld for a reason
   (there was no other dimension), and recording the version is how that reasoning stays available to
   whoever reads the file in three years. See [../PERSISTENCE.md](../PERSISTENCE.md) for the standing
   rule about when an additive change earns a version bump.

## Consequences

- **A missing dimension decodes as the overworld.** Schemas 1 and 2 wrote locations without one, and
  those locations can only have meant the overworld. This is the one default in the schema that a
  reader cannot distinguish from genuine data loss, and it is accepted: the alternative is one
  decoder per schema version, i.e. schema knowledge duplicated into the codec and multiplied with
  every future version. It is documented on the codec field and pinned by a test
  (`readsADocumentWithoutADimensionAsTheOverworld`).
- **The default is never used on the write path.** The dimension is always written, including when it
  is the overworld, so a file written today does not depend on a default that a later version might
  want to reinterpret. This is not what DFU's `optionalFieldOf(name, default)` does — that overload
  omits the field when the value equals the default — which is why the codec uses the
  `Optional`-returning form and maps the default in itself. The same trap silently dropped an empty
  history from every file this build wrote; see [ADR-0006](0006-world-history.md).
- **The migration is a stamp, not a transformation** (v2 → v3 adds the field's historical meaning
  while decoding and carries the payload forward). Nothing is invented: a v2 settlement whose
  location is read as overworld is not "corrected", because reading it as anything else would be
  fabricating a place.
- Height is still not modelled. `y` arrives when something needs it (buildings, terrain interaction),
  and it will be an additive field with a documented historical meaning — most likely the surface
  height at the anchor, which is *not* recoverable from an old file and would have to be left
  absent rather than defaulted.
- The glue's translation cost grows by one line per direction
  (`MinecraftWorldView` ↔ `WorldPosition`), which is the friction the boundary is supposed to have.

## Alternatives considered

**Keep `(x, z)` and add dimension later.** Rejected: the first dimension-aware system would have to
be written against the wrong type, and the history format would then be migrated as well.

**Model the dimension as an enum of the three vanilla dimensions.** Rejected: modded and datapack
dimensions exist, and an enum would turn "a dimension we do not know" into a decode failure for a
world that is otherwise perfectly readable.

**A `BlockPos`.** Rejected: it is a Minecraft type, and the core may not reference one — which is the
whole point of the module split.

**Store a dimension index or hash instead of the id string.** Rejected: unreadable in a save file,
undefined across registries, and the file is meant to be inspectable.
