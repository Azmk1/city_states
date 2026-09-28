# ADR-0041: A person's name is a human label that may be unknown, and `PersonId` alone is identity

Date: 2026-09-28
Status: accepted (R&D — the semantics are decided; **no production behaviour, no naming system, no
generated name and no rename operation exist**)

## Context

A4 was decomposed twice by its own research, and the second decomposition left a problem standing
that is not really about names at all. [ADR-0039](0039-fertility-v1.md) decided what a fertility rule
would be and found it blocked behind three prerequisites; [ADR-0040](0040-reproductive-identity.md)
answered one of them, and A4.3 built the answer. The remaining two are a batched birth commit (a
mechanism, unblocked and mechanical) and **a name**.

The name is the interesting one, because the roadmapped framing of it — *A4.4, autonomous person name
provision* — turns out on inspection to be the wrong shape of question. The blocker's literal form is
"the core has no source for a name, and the birth transaction requires one". A small name generator
would clear it in an afternoon. The reason it has not been written is that **City States is a grounded
human-life simulator, and `Person.name` is a field every one of its 186 development identities holds a
real human name in.** Putting `Person-186` into that field would unblock a fertility rule and, in
doing so, make the model assert something about a person's social existence that it does not know. That
is the defect `AGENTS.md` calls a fabricated fact, and it is the same one ADR-0040 refused to commit in
a different vocabulary.

So the research question is not "how do we generate a name" but **"what does this field actually mean,
and may it be absent"**. Everything below answers that by auditing the code rather than by preferring
an answer, and the audit's first finding is that the field's meaning is currently *unstated* — which
is itself the problem, because an unstated contract cannot be extended safely.

### What the audit found

The complete set of production sites that read `Person.name`. There are no others; every one was
located by searching `simulation/src/main` and `neoforge/src/main` for the accessor, and the gametest
source set contains none at all.

| Site | What it does with the name |
| --- | --- |
| `Persons.create` / `createBorn` / `createCohort` | store the caller's string on the record |
| `Persons.restore` | prints `previous.name()` inside a **duplicate-`PersonId`** message |
| `WorldSimulation.commitDemographicTransition` | passes `birth.name()` to `birthPerson` |
| `PersonProjector` | `npc.setCustomName(Component.literal(person.name()))` — written to the entity, never read back |
| `SimulationCommands` (create / birth / die / materialize) | quotes the name in the command's own reply |
| `SimulationCommands.personInfo` | one line, `  name: <name>`, under a heading that already reads `Person <id>` |
| `SimulationCommands.householdInfo` | `person <id> <name> (alive\|dead)` |
| `SimulationDataCodec` | `Codec.STRING.fieldOf("name")` — mandatory in the file |

Six further facts, each of which the decision below turns on:

- **Nothing looks anybody up by name.** There is no name index, no `findByName`, no name-keyed map, and
  the only `Map<String, …>` in production is a set of subsystem ids. Every collection holding people
  is `Map<PersonId, Person>`, and `Person` is never a `Set` member or a map key.
- **Names are not unique, and never were.** `Settlements.restore` and `Persons.restore` both print a
  name in a duplicate-**id** error, which reads at a glance like a uniqueness check and is not one.
  No code path refuses two people for sharing a name.
- **A name is immutable because no operation revises one.** There is no `withName` and no `rename`.
- **A name is validated for presentability and nothing else**: stripped, non-blank, at most 64
  characters, no control characters. `"Not A Real Human Name 12345"` is accepted. The model does not
  know what a name *is*, which is precisely why a generator cannot honestly supply one.
- **The physical layer's entire link back to a person is `(PersonId, projectionEpoch)`.**
  `PersonProjectionMetadata` has exactly those two components, and nothing anywhere reads an entity's
  custom name back.
- **The repository already decided this question — for settlements.**
  [ADR-0004](0004-settlements.md) point 4 reads "**Names are not identity.** Two settlements may share
  a name. Preserving this now means a future rename or a duplicate name is a cosmetic change rather
  than a schema one", and its rejected alternatives record why: "names are player-facing labels that
  people will want to change and duplicate." That reasoning was never generalised to `Person`, which
  has satisfied it by accident rather than by decision.

One document states the origin of the requirement, and it is worth reading exactly.
[`ROADMAP.md` §10a](../ROADMAP.md#10a-the-roadmap-i-freeze-record) criterion 2 reads: "**The invariant
is that the model cannot assert a human it cannot name**." Read closely, that is a claim about
*reference*, not about culture — a human must be something the model can point at — and the pointer
is `PersonId`, allocated by the transaction that creates the person. The name was the human-readable
form of that claim, and it came to stand in for the claim itself. A rule-created person can be pointed
at perfectly well.

### What it costs, measured

`MeasureOptionalPersonNameCostTest`, 2026-09-28, on the same environment and the same committed-harness
rule as the other identity figures ([PERFORMANCE.md](../PERFORMANCE.md#measured-what-a-persons-name-costs-and-what-its-absence-saves)).
Retained heap per identity, at 10,000 / 100,000 / 1,000,000:

| shape | 10k | 100k | 1M |
| --- | ---: | ---: | ---: |
| anchor — `String name`, per record (today) | 116.0 B | 117.4 B | 117.2 B |
| one **shared** string, isolating the string itself | 68.0 B | 68.4 B | 68.4 B |
| `Optional<String>`, **present** | 132.0 B | 134.1 B | 133.3 B |
| `Optional<String>`, **empty** — the unnamed world | 68.0 B | 67.4 B | 68.4 B |

Increments against the anchor at a million identities: **present `Optional` +16.1 B (+15.32 MiB)**,
**empty `Optional` −48.9 B (−46.60 MiB)**. Per-record construction allocation agrees on the wrapper
(936 B → 952 B, **+16 B**).

**The arithmetic that decides it.** The worst case — every person named — is **3.8% of the recorded
≈420 B per identity and 1.2% of the 1,271 MiB prepared candidate at a million identities.** The
unnamed case is **11.6% and 3.7% *smaller* than today.** So the objection that killed the obvious
answer — "making the name optional costs storage" — **does not survive measurement**: absence is
cheaper than a string, and the wrapper the known case pays is the same 16 B ADR-0040 already measured
and accepted for a different optional field. ADR-0030's sparse-storage trigger does not fire here
either, and for the opposite reason it did not fire there: a name is not sparse *detail*, it is one
field every person either has or honestly lacks.

One methodological note, because it is the difference between a measurement and a guess: this harness
deliberately gives **every record its own name**, where
`MeasureReproductiveIdentityCostTest` shares one. A settlement id really is shared between people; a
name is not, and a decoder produces a distinct `String` per person. A fourth row is kept and asserted
precisely so the difference is a number in the record — if names ever did become shared, the 48.9 B
saving this decision is partly justified by would disappear, and the run would say so.

## Decision

**`Person.name` is a human-readable label about a person, and it may be unknown. `PersonId` is the
whole of machine identity. No technical label is ever stored, and canonical birth therefore accepts a
person whose name nobody knows.**

1. **A name is metadata and `PersonId` is identity, and this is now stated rather than accidental.**
   The audit found no index, no lookup, no uniqueness rule, no hash key and no read-back, and one
   projection metadata record holding only an id and an epoch. Every one of those is a consequence of
   the decision, and none of them is an accident the next slice can rely on being preserved by
   accident. `PersonNameSemanticsTest` pins them: two people may share a name, no two people are equal
   records, nothing addresses a person by name, and `PersonId` is the only identity the model
   allocates.

2. **Direction A — a deterministic technical label written into `name` — is rejected, and its own
   advantages are what condemn it.** It is the smallest change and it unblocks fertility
   immediately, which is exactly why it is dangerous: it puts a fabricated human name into the same
   field that 186 real people hold real names in, it does so in `PersonBorn` snapshots that outlive
   the era, and — with no rename operation and no decision that one is needed — nothing can ever
   correct it. A4.1 proposed exactly this and the proposal is withdrawn: it assumed a label could be
   derived from an already-allocated `PersonId`, which is the allocation problem point 6 dissolves.
   **`Person-186` is not a person's name, and writing it into a field whose contract says "name"
   makes the model assert a social fact it does not have.**

3. **Direction B — `Optional<String> name`, where absence means unknown — is the decision.** It is the
   only option that keeps a stored value from ever being a fabrication: a person whose name the model
   does not know carries an absent name, permanently, exactly as an unknown birth tick is an absent
   tick and an unknown biological classification is an absent value. It matches the two optional fields
   already in the record and the third that A4.3 added, and it is measured in point 12.

4. **Direction C is rejected as a *field* and kept as a *rendering*, and the difference is the whole
   reason the design is cheap.** A stable technical display label does not need to be stored, because
   it can be derived from `PersonId` at the moment it is displayed. Persisting one would create a
   second value competing to say the same thing — the defect this repository already refuses twice, for
   a settlement's id inside an `Occupation` and for a derived settlement count beside the identities
   ([ADR-0035](0035-demographic-authority.md)) — and it would be a second value that a million
   unknown-name people would all share the meaning of. **So: no `label` field. A renderer that has no
   name shows `Person #186`, derives that from the id, and does not write it anywhere.** What that
   buys is recorded rather than assumed: when a culture slice eventually gives someone a real name,
   nothing has to be reinterpreted, because no derived label was ever persisted as if it were one.

5. **Direction D — a provisional name plus a later rename — is rejected as direction A plus debt.** It
   is the option that looks most careful and is least truthful: the file would *temporarily* hold a
   fabricated human name, `PersonBorn` would capture it, and a reader of that history could not tell a
   placeholder from a name. Undoing it requires a rename operation on a frozen Roadmap I record,
   which is a second reopening to buy a worse version of direction B. **Unknown is both cheaper and
   more honest than a placeholder**, which is the same conclusion [ADR-0040](0040-reproductive-identity.md)
   reached for biology and for the same reason.

6. **The identity-allocation circularity dissolves, and no id is reserved.** A4.1's blocker was that a
   rule must state a newborn's data *before* the transaction commits, while a label derived from
   `PersonId` needs an id that does not exist until the commit, and a refused birth must consume
   none. Under this decision that problem **does not arise**, because no label is stored and therefore
   none has to be built before the commit: the caller states a name or states that there is none, and
   the display fallback is derived *after* the commit from the id the transaction allocated. **No id
   reservation, no prospective id, and no second allocation authority.** This is a strictly better
   answer than A4.3 had to reach for the same class of problem, and it is worth recording why: there,
   the value had to be *drawn* and a draw needs an address; here, the value is either *known* or
   *absent*, and absence needs no address.

7. **Canonical birth's name argument becomes `Optional<String>`, and this is a reopening recorded as
   one — `ROADMAP I SURFACE REOPENED BY EVIDENCE`.** The smallest required change is **the argument's
   type**, and nothing else: `birthPerson` still checks the household, both parents, their distinctness
   and their liveness before it writes, still allocates the identity, still sets the birth time to its
   own tick, still joins the household, still appends exactly one fact, and still changes nothing at
   all on a refusal. **The invariant the requirement was protecting is preserved by a different
   mechanism**: "the model cannot assert a human it cannot refer to" is satisfied by the `PersonId` the
   transaction allocates, and [ADR-0017](0017-birth-transaction.md) point 1 never listed a name among
   the birth's conditions — the name was a first *argument* that happened to be non-nullable, not a
   checked rule. Nothing broader is reopened: not identity, not kinship, not liveness, not the fact,
   not the count, not the operator command.

8. **Names are not unique, and no unique-name generation is introduced.** Real people share names, the
   model has never refused a duplicate, `PersonId` is the canonical identity, and a uniqueness rule
   would be a new invariant invented to solve a problem no caller has. [ADR-0004](0004-settlements.md)
   decided this for settlements; it is now recorded for people too, in the same words.

9. **Immutability is preserved, and the reservation is recorded rather than acted on.** No operation
   revises a name, exactly as none revises a birth tick, a name's subject's id, or a parent link. A
   future naming slice may well need a rename — a name received later in life, a marriage, a
   transliteration — and this decision does not forbid one. What it records is that **a rename would be
   a change to a frozen record and needs its own decision**, and that it would be *safe by
   construction*: `Person` is never a `Set` member and never a map key, so record equality — which
   includes the name — cannot make a rename change what a person *is*. That is the reason the
   `Set.copyOf` assertion in `PersonNameSemanticsTest` exists.

10. **History carries a name only inside the snapshot, and a rendering never enters it.**
    `PersonBorn` stays a tick and a `Person` and nothing else. An old fact keeps the name it recorded,
    because the snapshot holds it; a new unnamed birth stays honestly unnamed; and no `Person #186`
    is ever written into history, exactly as ADR-0006 requires a fact to record what happened rather
    than what a renderer would show.

11. **The operator surface does not change, because an operator and a rule are different callers.**
    `person create`, `person cohort` and `person birth` keep a **required** `<name>`: an operator is
    explicitly asserting a human name and is entitled to be asked for one. What changes is that the
    *core* API accepts an absent name, and only the core — no command grows an `unknown` keyword for a
    person's name, because there is no operator use for it and adding one would be a second way to
    write a person who is deliberately nameless. `person info` keeps printing a `name:` line, and
    prints `unknown` for it, beside the `Person <id>` heading it already has — the fallback this
    decision needs is **already in the surface**, which is the audit's most convenient finding.

12. **The cost is measured, and it is not the objection it looked like.** Bare reference and
    `Optional` retained, at 10,000 / 100,000 / 1,000,000 identities: an always-present per-record
    `String` is the anchor at 116.0 / 117.4 / 117.2 B; a **present** `Optional<String>` adds
    **15.9 / 18.8 / 16.1 B**, and an **empty** one **removes 48.1 / 47.9 / 48.9 B** — the string
    itself, which a person without a name does not carry. Against the recorded ≈420 B per identity
    and the 1,271 MiB prepared candidate, the named case is **3.8% and 1.2%** and the unnamed case is
    **−11.6% and −3.7%**. **A world where nobody has a name is cheaper than today's world.** The
    decision is therefore not "is absence affordable" but "is a fabricated name affordable", and it is
    not, at any price, because the thing being bought is not bytes. The on-disk cost is **not**
    measured — the file is written compressed, so the uncompressed arithmetic is not the number that
    reaches a disk, and a guess is recorded as a guess.

13. **Nothing is implemented by this record.** No field, no codec, no schema bump, no migration, no
    command change, no birth change, no generator, no name list, no rename, no render change. The
    artefacts are one measurement harness and one characterization test, and the second asserts only
    what was already true.

## Consequences

- **A4.6 can write fertility, and a child it creates is truthful.** The rule draws the newborn's
  biology from the addressed pair it already has ([ADR-0040](0040-reproductive-identity.md)) and passes
  `Optional.empty()` for the name, because a fertility window knows that two people had a child and
  knows nothing about what anybody is called. The child exists, has a `PersonId`, a birth time, two
  parents, a household, a settlement count and a `PersonBorn` fact, and **no name** — which is the
  honest state, not a gap to be filled later by a generator. **No cultural naming system is required
  for A4.6, and none is authorized by this record.**
- **The slice this decision was authorized to ask about is reframed, because "name provision" named
  the wrong problem.** A4.4 was *a name for a person a rule creates*; the decision it was heading for
  is that **a person a rule creates may have no name at all**. The decomposition is recorded in
  [`ROADMAP-II.md`](../ROADMAP-II.md) as A4.4.1 (this research) and A4.4.2 (the implementation), and
  the implementation is a schema change and a type change, not a generator. The authorization
  ADR-0039 point 11 asked for — a model-owned *provision* of a name — is **not taken, and is recorded
  as not needed**: the non-goals forbid a naming policy, and this decision reaches the goal by not
  requiring a name.
- **What future culture compatibility costs, and what it does not.** Given names, family or lineage
  names, patronymics, matronymics, clan names, titles, aliases, renaming, transliteration, unnamed
  newborns and names received later in life are all **not implemented and not decided here**, and none
  is blocked. An `Optional<String>` is one optional social fact; widening it to a structured name is a
  later schema change on a later record, and **no such change has to reinterpret an existing value**,
  because a stored value will only ever be a real name a real caller supplied. The one thing this
  decision forecloses is the thing that would have been worst: a million persisted `Person-186` labels
  that a culture slice would have to overwrite, and history that could no longer distinguish a name
  from a placeholder.
- **The reopening is narrow and is recorded rather than implied.** Two things change on a frozen
  Roadmap I surface — `Person.name` becomes optional, and `birthPerson`'s first argument becomes
  `Optional<String>` — and the re-verification is the four boundaries a reopening has to earn back.
  **Identity**: `PersonId` is still `max(existing) + 1`, still independent of anything external, still
  what every collection keys on. **Persistence**: schema 21 loads unchanged and every existing name
  stays known; the new step is a stamp; a legacy name is **never** converted into a label, because a
  migration that rewrites 186 real names to make them look uniform has invented a history. **Birth
  semantics**: the transaction's conditions, atomicity, fact and refusal behaviour are untouched.
  **Demographic authority**: the count remains a projection of the identities, and a name is not an
  identity, so a person with no name counts exactly like any other.
- **The cost paid immediately, and it is call-site churn again.** Every `Person` construction and every
  creation path has to say what the name is or that there is none — the same shape of cost A4.3
  recorded, and the same reason it is the right shape: a caller that is not asked stops being
  responsible for the answer.
- **What stays undecided, on purpose.** Whether a name can ever be revised, and by whom. Whether an
  unnamed person is ever given a name and by what mechanism. Any given/family/lineage structure, any
  title, alias or transliteration, and any language, culture, religion or ethnicity — all of which
  belong to a cultural system with its own caller, and none of which is smuggled in by a
  plausible-looking constant. A person whose name is unknown today may be named tomorrow, and nothing
  in this decision forecloses it.

## A4.4.2 as built

`COMPLETE / FROZEN`, Roadmap II / Campaign A. **This ADR remains governing** — the implementation went no
further than the research above specified, so there is no second ADR. This section records what the code
actually does, and exists so a later reader does not have to re-derive it from the diff.

- **The field is `Optional<String> name` and there is no second field.** Not a technical label, not a
  display label, not a placeholder, not an `UNKNOWN` constant. The `Person #<id>` form a surface shows for
  somebody it cannot name is derived from `PersonId` at render time and stored nowhere.
- **Validation is unchanged for a name that is present, and the presence/absence distinction is
  load-bearing.** `Person.validateName` strips, refuses blank, refuses more than 64 characters and refuses
  control characters — all exactly as before. `Optional.of("")` is **refused**, not read as unknown: a
  caller that says "this person is called the empty string" has made a mistake, and silently converting that
  mistake into a truthful-looking absence would hide it. Unknown is stated structurally. A null `Optional`
  is refused like any other record component.
- **Schema 22, and the step from 21 is a stamp and nothing else.** `people[].name` is written only when
  there is one, because the absence *is* the meaning. The 21 → 22 step hands back the same people list
  untouched: a schema-21 world was one in which no person was ever unnamed, so every name stays known and
  exactly as written, and nothing is invented, completed or normalised. A name that is present but blank,
  over-long or control-bearing still fails to build a `Person`.
- **The `String` overloads on the creation methods are the operator-assertion path, not a second
  representation.** `Persons.create`, `Persons.createBorn`, `WorldSimulation.createPerson` and
  `birthPerson` each keep a form taking a `String` and each have the `Optional` form beside it. The
  `String` form wraps what the caller supplied and invents nothing; it exists so that an operator
  command that requires a name does not have to wrap it by hand. **`PersonDraft` and
  `DemographicTransition.Birth` have no such form** — a draft is a rule's assertion, and a rule that has
  nothing to say passes an explicit absence.
- **The birth transaction is unchanged but for the argument's type, and no condition requires a name.** An
  unnamed birth commits identity, biological sex, parents, household, population and `PersonBorn` in the
  same atomic transaction a named one does; a refused one consumes no id, no membership, no count and no
  fact; and a blank present name is refused rather than quietly becoming an unnamed birth.
- **`PersonBorn` is unchanged at `(at, newborn)`.** The name rides inside the newborn snapshot that was
  always there, so there is no second copy for history to disagree with, and an unnamed birth is recorded
  as unnamed. No derived label reaches a record or a fact.
- **The projection stays one-way.** `PersonProjector` shows a named person their name and an unnamed one a
  label derived from their id. Nothing anywhere reads an entity's custom name back, and
  `PersonProjectionMetadata` still carries only `(PersonId, projectionEpoch)`, so a label cannot become
  canonical truth.
- **The operator surface is deliberately unchanged in ergonomics.** `person create`, `person cohort` and
  `person birth` still require a `<name>`; no `unknown` keyword was added to a command, because no operator
  workflow needed one. `person info` prints `name: unknown` in the same place a name would be, and a
  sentence that needs to refer to somebody prints `Person #<id> (name unknown)`.
- **Uniqueness was not introduced and is not wanted.** The A4.4.1 audit found no index, no lookup, no
  uniqueness rule and no reader; the dev world finishes this slice with 99 people called `Settler` and
  `PersonId` is the identity.
- **No rename exists and none was added.** There is still no `withName`, no `rename` and no `assignName`,
  and a known name is as immutable as it was before. A4.4.1 left revision undecided on purpose, and
  nothing here pre-empts it.
- **The cost, carried forward from the A4.4.1 measurement rather than re-measured:** the present
  `Optional` wrapper costs about **16 B** per person against the required-`String` shape, and an unnamed
  person retains about **48.9 B less** than today's world because no `String` is kept alive. At a million
  identities that is a net saving for any world where a meaningful share of people are unnamed, and
  **ADR-0030's sparse-storage trigger does not fire** either way.
