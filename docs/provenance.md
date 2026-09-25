# Third-party provenance

Every piece of third-party code, asset or template in this repository is listed here with its
source, its licence and what we took from it. This is cheap to maintain and impossible to
reconstruct later.

## Policy

1. **No copied code without an entry here.** If a line was not written for this project, it has a
   row in the register below, with the licence verified at the source (not from memory, and not
   from a search result).
2. **Copy-permissive only, by default.** MIT/Apache-2.0/BSD code may be adapted with attribution.
   GPL-family code may be *read* for ideas, algorithms and public API surfaces, but must not be
   copied into this codebase — see the study-only list.
3. **Assets are code.** Textures, models, sounds and translations are licensed material too, and
   "it was on the internet" is not a licence.
4. **Dependencies are not vendored.** Build-time and runtime dependencies stay in the build
   (Gradle/NeoForge), are pinned to exact versions, and are not copied into the repository; their
   licences are recorded so that redistribution of our jar's contents is answerable.
5. **When in doubt, ask before copying.** A twenty-line utility is not worth an ambiguous licence.

## Register

| # | Source | Licence | What we use it for | Added |
| --- | --- | --- | --- | --- |
| 1 | [NeoForge MDK](https://github.com/NeoForged/MDK) (per-version mirror `MDK-26.2-ModDevGradle`) | MIT, © 2023 NeoForged project | Build layout and the `neoforge.mods.toml` template, adapted. Text of the licence reproduced below. | 2026-09-24 |
| 2 | [Gradle wrapper](https://github.com/gradle/gradle) (`gradle-wrapper.jar`, `gradlew`, `gradlew.bat`, taken from the MDK mirror) | Apache-2.0, © Gradle Inc. | Reproducible Gradle 9.2.1 builds. | 2026-09-24 |

### Build and runtime dependencies (resolved by Gradle, not stored in the repository)

| Dependency | Version | Licence | Notes |
| --- | --- | --- | --- |
| NeoForge | 26.2.0.88 | LGPL-2.1 | Loader; not redistributed in our jar. |
| ModDevGradle | 2.0.147 | LGPL-2.1 | Build plugin. |
| Foojay toolchain resolver | 1.0.0 | Apache-2.0 | Provisions the Java 25 toolchain. |
| JUnit (Jupiter + BOM) | 6.1.3 | EPL-2.0 | Test framework for the core. |
| Mojang official mappings | 26.2 | Mojang's own mapping licence | Method and field names used when compiling against Minecraft. See [NeoForm's `Mojang.md`](https://github.com/NeoForged/NeoForm/blob/main/Mojang.md). |
| Minecraft | 26.2 | Mojang EULA / Minecraft Usage Guidelines | Never redistributed by us; users obtain their own copy. |

### The NeoForge MDK licence, as supplied

```
MIT License

Copyright (c) 2023 NeoForged project

This license applies to the template files as supplied by github.com/NeoForged/MDK

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

## Study-only projects

These are the projects we intend to learn from. Licences verified from their repositories on
2026-09-24. **Read, do not copy.** If we ever want to build on one of them, the correct move is to
depend on its published API or write an integration mod, never to lift its source into ours.

| Project | Licence | Why GPL matters here |
| --- | --- | --- |
| [MCA Reborn](https://github.com/Luke100000/minecraft-comes-alive) | GPL-3.0 | Copying any of it would make City States GPL-3.0. |
| [MineColonies](https://github.com/ldtteam/minecolonies) | GPL-3.0 | Same. |
| [Millénaire](https://millenaire.org/) (maintained fork: `Leviaria/Millenaire`) | GPL-3.0 | Same. |
| [WorldEdit](https://github.com/EngineHub/WorldEdit) / [FAWE](https://github.com/IntellectualSites/FastAsyncWorldEdit) | GPL-3.0 | Tooling to study and to use as an *optional* runtime dependency at most; never bundled. |
| [Open Parties and Claims](https://modrinth.com/mod/open-parties-and-claims) | See its own repository | Studied as a claims/parties precedent; if we ever interact, it is through its API. |

Reading GPL code and independently reimplementing an idea is normal engineering. Copying the
expression of it is not. When a design is clearly derived from one of these projects, say so in the
code comment and in this register: attribution costs a line and settles the question.

## This project's own licence

**Undecided.** `mod_license` in `gradle.properties` is currently `All Rights Reserved`, which is
the NeoForge default and the conservative choice until the owner picks one. Note that the answer
also determines what we can copy: a GPL-3.0 project cannot take MIT-licensed code from here, but a
permissively licensed project can take from anywhere compatible.
