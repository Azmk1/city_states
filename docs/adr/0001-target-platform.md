# ADR-0001: Target Minecraft 26.2 on NeoForge

- **Status:** accepted
- **Date:** 2026-09-24
- **Deciders:** project owner (loader and version sign-off), implemented in the bootstrap commit

## Context

City States is a simulation-heavy mod: a long-lived world model (settlements, demographics,
economies, politics, conflict, history) that runs server-side and has to stay coherent for
hundreds of in-game years. It is not a content mod: the bulk of the code will be ordinary Java
that knows nothing about rendering, items or blocks.

That shape constrains the platform choice more than the usual "which loader is popular" question
does:

- The codebase lifetime will span multiple Minecraft releases, so the porting cost of each release
  matters more than the feature set of any single one.
- Almost all of our complexity lives in plain logic, which means the loader's value to us is in
  its **server-side and data APIs** (persistence, codecs, lifecycle, testing), not in content APIs.
- We want to study and eventually interoperate with the existing civilisation/AI/claims mods
  (MCA Reborn, MineColonies, Millénaire, Open Parties and Claims, WorldEdit/FAWE), so their loader
  and version choices are evidence, not just trivia.

Minecraft's versioning also changed in 2026, and that change is directly relevant: from 26.1
onwards versions are calendar-based (`year.release.patch`) and Mojang ships **quarterly game
drops** instead of one annual update with patches. The old "wait for the next 1.x and stay there
for two years" strategy no longer describes how the ecosystem behaves; a mod is now always
somewhere in a three-month release train.

## Decision

**Minecraft 26.2, NeoForge 26.2.0.88, Java 25, built with ModDevGradle 2.0.147 on Gradle 9.2.1.**

We pin one exact game version (`minecraft_version_range=[26.2,26.3)`), not a range that spans
drops. Porting is a decision we make and record, never something that happens because a launcher
picked a newer jar.

## Evidence

All figures measured on 2026-09-24 unless stated.

**Minecraft release timeline (Mojang version manifest):**

| Version | Released | Java |
| --- | --- | --- |
| 1.21.1 | 2024-08-08 | 21 |
| 1.21.11 | 2025-12-09 | 21 |
| 26.1 | 2026-03-24 | 25 |
| 26.1.2 | 2026-04-09 | **25** |
| 26.2 | 2026-06-16 | **25** |
| 26.3 | 2026-09-15 | **25** |

**Loader readiness.** NeoForge publishes stable (`X.Y.Z.N`) and pre-release (`X.Y.Z.N-beta`) builds
per game version. On 2026-09-23 the newest artifact in `net/neoforged/neoforge` was
`26.3.0.16-beta`, i.e. **every build for the current game drop is a beta**. The newest stable build
of any game version is `26.2.0.88`. For 26.2 there are 83 builds; for 26.1.2, 153 and still
receiving maintenance updates (`26.1.2.109`); for 1.21.1, still receiving builds (`21.1.251`).

We will not start a multi-year project on a beta loader for a nine-day-old game version.

**Ecosystem size (Modrinth, mods supporting the version):**

| Game version | NeoForge mods | Fabric mods | Modpacks |
| --- | --- | --- | --- |
| 26.3 | 2,589 | 4,753 | 191 |
| 26.2 | 6,147 | 11,991 | 1,303 |
| 26.1.2 | 7,526 | 12,494 | 1,312 |
| 1.21.11 | 7,862 | 17,516 | 2,840 |
| 1.21.1 | 20,786 | 19,203 | 4,926 |
| 1.20.1 | — | — | 7,302 |

Fabric leads on raw mod count at every version. That is expected and, for us, mostly irrelevant:
the difference is dominated by small client-side and utility mods. The evidence that matters for a
civilisation mod is which ecosystem the *large, stateful, server-side* mods and the modpacks that
assemble them live in.

**Where the reference projects are:**

| Project | Game version / loader | Licence |
| --- | --- | --- |
| MCA Reborn (`Luke100000/minecraft-comes-alive`) | 1.21.1, NeoForge 21.1.234 **and** Fabric | GPL-3.0 |
| MineColonies (`ldtteam/minecolonies`) | 1.20.1, Forge 47.1.3 | GPL-3.0 |
| Millénaire (maintained fork, `Leviaria/Millenaire`) | 1.21.1, NeoForge | GPL-3.0 |
| Open Parties and Claims | ships 26.3, 26.2, 26.1.2; Fabric/Forge/NeoForge | — |
| WorldEdit | ships 26.3, 26.2, 26.1.2; Fabric/Forge/NeoForge | GPL-3.0 |
| Create, Alex's Mobs, Farmer's Delight, Epic Fight, Guard Villagers, Sable | Forge/NeoForge only | — |

Two things follow. First, the genre-defining mods in our space are Forge-lineage, and the ones
that also ship Fabric (MCA Reborn) ship NeoForge too. There is no civilisation mod we would want to
learn from that is Fabric-only. Second, the older reference projects are simply parked on old
versions (1.20.1, 1.21.1); that tells us their code is readable, not that we should join them
there.

**Performance and operations tooling — parity is real.** For 26.2/26.3, NeoForge builds exist for
Lithium, Sodium, Iris, Spark, ModernFix, EntityCulling, Cloth Config, Architectury API, Chunky,
Distant Horizons, WorldEdit, Distant Horizons and CC:Tweaked. Fabric's historical advantage in
performance mods no longer decides anything.

**Testing.** NeoForge ships GameTest integration (`neoforge.enabledGameTestNamespaces`, run via a
`gameTestServer` run config) plus a JUnit-based test framework; the core's own tests do not need
any of it. ModDevGradle is the current first-party build plugin (LGPL-2.1), and the NeoForged
project publishes a per-version MDK for it.

**Java 25.** 26.x requires Java 25 at runtime. Gradle's toolchain support (with the Foojay
resolver) provisions it automatically, so this costs contributors nothing beyond a first-run
download, and it means the core can be written in a modern language level instead of being pinned
to the 1.21.1-era Java 21.

## Alternatives considered

**Fabric (on 26.3, or on 26.2).** Rejected. The loader itself is excellent, permissively licensed
(Apache-2.0) and faster to iterate on, and it has more mods. But our interop targets, our genre and
the big kitchen-sink modpacks that would actually play a civilisation mod are NeoForge-dominated,
and NeoForge's server/data APIs (server-scoped `SavedData`, level-sensitive codecs and data
attachments, phase-split tick events) reduce the amount of glue we would otherwise write. Choosing
Fabric would optimise for a metric — total mod count — that does not predict this project's
success, while giving up the ecosystem it will actually live in.

**NeoForge on 26.3 (the current drop).** Rejected for now: no stable loader build exists. Revisit
as soon as one does — see below.

**NeoForge on 1.21.1 (the largest ecosystem).** Rejected, and this was the closest call. 1.21.1 has
roughly three times the NeoForge mods and four times the modpacks of 26.2, every reference project
in our list is there, and NeoForge is still shipping builds for it. Against that: it is two years
old and will not receive content again; it is a Java 21 line; it is now three drops behind, so any
later move is a three-release port rather than a one-release port; and the quantity advantage is
largely irrelevant to us because our dependency surface is deliberately near-zero. Starting a
project intended to run for years on a frozen branch is borrowing against a debt we cannot avoid
paying.

**Forge.** Not seriously considered: NeoForge is its continuation for 1.20.2 and newer, and the
maintained mods in our space that are still Forge are on 1.20.1. Forge 26.3 exists, but its
ecosystem is a fraction of NeoForge's at every recent version.

**Multi-loader from day one.** Rejected for now. The core is already loader-independent by
construction, so a second loader would be a second *glue* module, not a second codebase. Doing it
before the glue has any substance would be unpaid work.

## Consequences

- We are one game drop behind the newest release. That is deliberate and recorded here; upstreaming
  to 26.3 is a planned, evaluated port.
- Contributors need Java 25 available (Gradle provisions it) and a ~1.5 GB first build (Minecraft,
  NeoForge, the patched Minecraft sources).
- The exact-version dependency range means a user cannot load this mod on 26.3 by accident and get
  a confusing crash; FML will refuse it clearly.
- Our mod jar is a plain NeoForge mod, loaded from a single jar with the core's classes folded in.
  If we ever want a second loader, `:simulation` is already the reusable half.

## Revisit triggers

Revisit this decision when any of the following happens, and write a new ADR rather than editing
this one:

1. **NeoForge ships a stable build for the current drop** (currently 26.3). Port on our schedule,
   with the core's tests as the safety net.
2. **The simulation core reaches a second stable release** and we can measure what has actually
   broken across a drop. That is the first real data on our porting cost.
3. **A required interop partner only ships the previous drop.** Since we currently depend on no
   other mod, this is a hypothetical; the moment we add a required dependency, its version becomes
   a hard input to this decision.
4. **Mojang changes the drop cadence again**, or designates a long-term-support version. Our
   "one exact version, deliberate ports" policy survives either, but the choice of *which* version
   would change.

## Sources

- Mojang version manifest: <https://piston-meta.mojang.com/mc/game/version_manifest_v2.json>
- Mojang, new version numbering: <https://www.minecraft.net/en-us/article/minecraft-new-version-numbering-system>
- NeoForge versioning docs: <https://docs.neoforged.net/docs/gettingstarted/versioning>
- NeoForge Maven metadata: <https://maven.neoforged.net/releases/net/neoforged/neoforge/maven-metadata.xml>
- NeoForge MDK (per game version): <https://github.com/NeoForgeMDKs>
- Modrinth API v2 (`/project`, `/search`, `/version`), queried 2026-09-24
- Fabric meta API: <https://meta.fabricmc.net/v2/versions/game>
- Project sources: MCA Reborn, MineColonies, Millénaire fork `gradle.properties` files (licences
  recorded in [../provenance.md](../provenance.md))
