# ADR-0017: A birth is one transaction that writes a person, two parents, a household and one fact

Date: 2026-09-25
Status: accepted

## Context

[ADR-0015](0015-kinship.md) gave a person parents and a spouse, and
[ADR-0016](0016-temporal-identity.md) gave them a birth time. Neither creates anybody: a person with
a known birth arrives only through a test constructor or by hand-editing a file, and nothing in the
model connects a birth time to the event of being born. `createPerson` deliberately makes an abstract
adult with an unknown birth, which is the right developer path and the wrong population-growth path.

The tempting next step is a pregnancy slice — conception, a duration, a due date — and that would be
building a rule before the thing the rule produces exists. What is missing is smaller and it is the
one operation the later stories need: **create one person with a known birth time, record both
parents, put them in a household, and record that the birth happened, all or none**.

The reason it needs a decision rather than five calls is that five calls can half-happen. A person
created and then a parent link refused is an identity nobody can describe; a person and both parent
links without a household leaves the residence question unanswerable; a person, parents and a
household without a fact is a world whose history has a hole where a person began. The model's
existing transactions — founding, death, household membership — each already commit state and fact
together for this reason.

## Decision

**`WorldSimulation.birthPerson(name, firstParentId, secondParentId, householdId)` is the whole of
Birth V0: it returns the newborn and commits the identity, the birth time, both parent links, the
household membership and exactly one historical fact together, or writes nothing at all.**

1. **Every condition is checked before anything is written.**
   The household exists; both parents exist; the parents are distinct people; both are alive; and
   history can accept a fact dated now. Only then is the person created. A refusal throws
   `IllegalArgumentException` with the reason and changes nothing: no identity is consumed, no
   parent link is written, no membership moves and no fact is appended. This is asserted as an
   invariant, not just described: after three different refused births, the people, households and
   history lists are equal to what they were and the next successful birth gets the id the failures
   did not consume.

2. **The birth time is the operation's tick, never a caller's choice.**
   The newborn's `birthAt` is the current `SimulationTime`, and the fact's `at` is the same tick.
   `Persons.create(name, settlementId, birthAt)` is the one identity allocator, with the
   unknown-birth `create` delegating to it, so there is one id source rather than two; the domain
   operation is what decides that the time must be now, not storage.

3. **The newborn's settlement is the household's, and a parent needs no other relationship.**
   The household decides which settlement the identity belongs to. Parents need not be spouses,
   need not be members of that household, and need not even live in that settlement: the model
   records that two ids are the parents of a third and nothing else. A birth that quietly required a
   marriage, a shared home or a shared settlement would be smuggling in a family rule nobody decided.

4. **The dead-parent rule, stated rather than implied: a dead person cannot be recorded as a parent
   of somebody born later.** A death is final, and the model already will not let a dead person join
   a household; this points the same way. It is about *acquiring* a relationship, not keeping one —
   a dead person keeps every parent and child they had.

5. **`PersonBorn(SimulationTime at, Person newborn)` is the third fact type, and it carries a
   snapshot.**
   The newborn as they were at birth — id, name, settlement, exact birth time and the parent ids the
   birth recorded — for the same reason a founding fact nests its settlement: history says what was
   true when it happened, and a later death, projection or relationship change never rewrites it. The
   record itself requires the person to be alive and to be born at the fact's own time, so an
   internally contradictory birth fact cannot be constructed anywhere, including by the codec.

6. **History gains a read-only question, not a new mechanism.**
   `WorldHistory.latestAt()` returns the newest recorded tick without copying the log. It exists so
   the transaction can ask whether a fact dated now is acceptable *before* the first write, which is
   what removes the need for rollback: the pre-check is stronger than a best-effort undo, because
   there is nothing to undo.

7. **`createPerson` keeps making a birth-unknown person and records nothing.**
   The developer path stays exactly what it was, and its javadoc now says so explicitly: an abstract
   adult must not pretend a birth happened, which is also why a `PersonBorn` fact can never point at
   one of those.

8. **Persistence is schema 14, and the migration invents no births.**
   `person_born` joins `settlement_founded` and `person_died` in the closed `history[].type` union.
   A v13 world gains no birth facts even for people whose birth time is known: a known timestamp is
   not evidence that the system recorded the birth, exactly as a settlement's founding time is not
   evidence that history recorded a founding. The load path rejects any birth fact that cannot
   describe its world — a missing person, a person whose stored birth time disagrees with the fact's
   tick, and two birth facts for one person, which the model cannot produce because the only writer
   creates the identity it describes. The death check that history's person exists is tightened in
   the same place, since it is the same question.

9. **The operator surface is one command and one line of inspection.**
   `person birth <name> <firstParent> <secondParent> <household>` goes through the transaction, so a
   command cannot create half a birth either. `person info` prints the household a person is in,
   `settlement info` describes birth facts in its history, and the fact switches in the command layer
   were made exhaustive by the sealed union before any of this compiled, which is the mechanism
   working as intended.

10. **No pregnancy, no fertility and no population growth.** There is no conception, no duration, no
    due date, no fertility, no genetics, no maternal or infant mortality, no age stages, no naming or
    surname rule, no marriage requirement and no sex or gender rule. There is no bulk birth API and
    no batching: one birth is one command and one transaction, and the copy-on-write cost of that
    transaction is measured rather than guessed
    ([PERFORMANCE.md](../PERFORMANCE.md)). A feature that needed to bring a settlement's children
    into the world in one pass would be the second use case that earns a bulk operation.

## Consequences

- **A birth is atomic, durable and inspectable.** The identity, the birth time, both parent links,
  the membership and the fact survive save/reload as one consistent set, and the echoed ids —
  parents, children, household, history — agree with each other afterwards. A refused birth leaves a
  world that is byte-for-byte the world it was, which is verified headlessly and on a real server
  (a duplicate-parent birth was refused over RCON with the population, household membership and fact
  count unchanged).
- **The population path now exists without a growth policy.** `birthPerson` creates one person when
  a deliberate caller asks for one; nothing calls it on a cadence, and the legacy `PopulationSubsystem`
  it once coexisted with has since been retired, so nothing else moves the count at all
  ([ADR-0035](0035-demographic-authority.md)). Automatic reproduction is a decision about who may have
  children, how often and when, and it is not made here.
- **History has three fact types and the compiler says so.** Every exhaustive switch over
  `HistoricalFact` had to decide what a birth means to it — settlement history includes it, the
  description names it — and an unrecognised `type` on disk is still an unreadable document rather
  than a silently ignored fact.
- **One birth is O(N) in people and households, and it is recorded.** The collections are
  copy-on-write, so a single birth measures 1.381 ms, 7.376 ms and 54.205 ms in worlds of 1,000,
  10,000 and 100,000 people, of which identity allocation, parent assignment and household
  membership are the components and the fact append is constant-time noise. This is the same shape
  founding and household creation already have, current operations are one per command, and nothing
  is optimised ahead of a second use case that would make it matter.
- **The transaction's person side was then made one commit instead of three, because the measurement
  said so.** The first version composed `create` plus one `assignParent` per parent, and each of
  those rebuilt the immutable people index and creation-ordered list; the composed path measured
  24.069 ms and 37.28 MiB at 100,000 people against 7.181 ms and 12.68 MiB for a birth-specific
  commit that constructs the newborn's record once with both parents already present. The whole
  birth is 8.667 ms there (13.84 MiB), the baseline single-shot figures above stay on record, and
  the remaining cost is the one unavoidable copy per collection — see
  [PERFORMANCE.md](../PERFORMANCE.md#the-birth-paths-focused-fix-one-person-rebuild-instead-of-three).
  The semantics did not move: an equivalence test asserts the same canonical result, and the
  parent-existence check still runs before any mutation.
- **What would make this bigger is a feature, not a shortcut.** Pregnancy as a duration before a
  birth, fertility and inheritance rules, age categories, education, surnames, or a story that
  populates a new settlement's households in one pass each get their own decision here, with the
  numbers to compare against already on record.
