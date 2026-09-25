# ADR-0003: Versioned, forward-only persistence from the first schema

- **Status:** accepted
- **Date:** 2026-09-24

## Context

A living-world mod accumulates state that players will not forgive us for losing: hundreds of
settlements, tens of thousands of individual histories, the political map of a world people have
played in for a year. That state will outlive many releases of this mod, and its shape will change
much more often than it is saved. Retrofitting a version field onto a save format after shipping is
possible, but it means every future migration has to handle both "versioned" and "unversioned" data
forever.

The temptation at this stage is to write a `CompoundTag` blob and move on. That works until the
first refactor, at which point the only migration tool is "hope the fields are still there".

## Decision

1. **There is exactly one persisted projection of simulation state**, `SimulationData`, and it
   carries a `data_version` as its first field. The live model is projected into it on save and
   rebuilt from it on load; the two are deliberately not the same type.
2. **The schema lives in the core, the I/O lives in the glue.** `SimulationData` and
   `SimulationDataMigrations` are plain Java in `:simulation` and are unit tested with no game
   running. `neoforge` owns only the codec, the file location and the dirty flag.
3. **Migrations are forward-only and one version at a time.** A save three versions old is upgraded
   by three small steps, each individually testable, rather than one step that must understand every
   historical layout.
4. **Unreadable data is never overwritten.** If the version cannot be upgraded (unknown older
   schema, corrupt version field, or data written by a newer build), the loader logs the problem,
   starts a fresh in-memory simulation, and **suppresses all writes for that session** so the file
   survives for inspection. Refusing to simulate for one session is recoverable; destroying a
   player's world is not.
5. **We do not use Minecraft's data fixers.** NeoForge does not support them meaningfully, and our
   schema is our own problem; the version field and the migration chain are the whole mechanism.
6. **State is attached to the server, not to a level**, because the simulation is a property of the
   world rather than of a dimension.

## Consequences

- Any schema change costs: bump `SimulationData.CURRENT_VERSION`, add a `Step`, add a test. That
  cost is intentionally visible and is the reason the payload should stay small and be changed in
  deliberate steps.
- **Two additive changes have already been recorded as migrations**, and both for the same reason.
  Settlements (v1 → v2) and dimension-aware locations plus history (v2 → v3) are each readable as
  absent, so a codec default would have been enough. The version was bumped anyway so that "saved
  before this existed" stays distinguishable from "this exists and is empty", so that a reader can
tell what a file's shape means from the file, and so the chain has exercised members before the first
migration that has to transform data. The reasoning and the rule for future additive changes are in
  [../persistence.md](../persistence.md).
- **A migration never manufactures data.** Steps stamp the version and carry the payload forward;
  absent fields take their *historical* meaning while decoding. So a v2 world with settlements gains
  no history when it becomes v3, even though every founding time is known and a fact could be
  reconstructed from it. This is the rule that keeps "upgrade" and "invent" distinguishable, and it
  is cheap to keep only because it was decided here — see
  [0006-world-history.md](0006-world-history.md).
- **The codec must write defaultable fields even when they hold the default.** This is a real hazard
  rather than a style note: DFU's `optionalFieldOf(name, default)` omits a field whose value equals
  the default, so the natural spelling silently dropped the empty `history` from every file this
  build wrote. Round-trip tests cannot catch it — absent and empty decode identically — so it was
  found by migrating a real world and inspecting the file. The `Optional`-returning overload is now
  used for those fields and there is a test that pins it.
- Because the core cannot use Mojang's `Codec` (it is a Minecraft-side type), the codec that reads
  and writes `SimulationData` lives in the glue module. The schema itself stays testable; only the
  byte-level mapping is not.
- New fields must be readable as absent (see the "adding a field" recipe in
  [../persistence.md](../persistence.md)), so that a file predating a field never becomes unreadable
  merely because of that. Whether an additive change also earns a version bump is a separate
  judgement, made per field: bump when the *absence* carries meaning (a settlement with no dimension
  was in the overworld because there was nowhere else to be), don't when it carries none. That
  judgement should be made out loud rather than by default, which is why it is written down.
- Writes are deliberately *not* every tick: the simulation marks its data dirty and lets the game's
  normal save path flush it (vanilla autosave is every 6000 ticks, plus world saves and shutdown).
  Losing at most a few minutes of simulation on a hard crash is an acceptable trade for not forcing a
  world save every minute.

## Alternatives considered

**A single unversioned `CompoundTag`.** Rejected: it makes the first schema change the moment we lose
the ability to distinguish old data from new.

**Serialising the live model directly with a codec.** Rejected: it couples the on-disk format to
internal refactors, so every internal change becomes a data-format change for players.

**Per-subsystem files.** Deferred. One file per subsystem would reduce the blast radius of a schema
change, but it also multiplies the load/save surface and the version fields before there is a second
subsystem to justify it. This is worth revisiting when subsystems own genuinely independent state.

**Nested jars / an external database.** Rejected. Plain vanilla-compatible NBT in the world folder
keeps world files portable and inspectable, and needs no runtime dependency.
