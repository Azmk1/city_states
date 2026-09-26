# ADR-0016: A birth is a stored tick and an age is a subtraction

Date: 2026-09-25
Status: accepted; the "birth is not yet history" consequence superseded in part on 2026-09-25

## Context

[ADR-0007](0007-population.md) gave the model a persistent person,
[ADR-0011](0011-building-projection.md) and [ADR-0012](0012-logical-construction.md) gave it
buildings that finish on simulated time, and [ADR-0015](0015-kinship.md) gave it a spouse and
parents. None of that says **when a person began**, and every later life feature — coming of age,
fertility, mortality, dynasties — needs that one fact first.

The obvious representations are all wrong for this project. A stored `age` field that some subsystem
increments is a per-person write on a cadence, which is exactly the shape every previous slice
refused: an age that can disagree with the clock after a crash, a value that must be corrected after
a save/restore, and work proportional to the population for a fact that is already implied by time.
Deriving a legacy person's birth from the world's start, a settlement's founding, or the person's
creation tick is inventing history: none of those is a birth, and each would put a confidently wrong
age on somebody who never had one recorded. Converting elapsed ticks into "years" now would bake a
time-scale policy into every persisted person, so a later policy change would need a migration.

What is missing is a **point on the existing clock**, plus the smallest derived query that makes it
useful.

## Decision

**A person may carry a `birthAt`, an optional `SimulationTime`. Their lifetime is derived from the
clock; nothing stores an age and nothing ages anybody.**

1. **`Person.birthAt()` is `Optional<SimulationTime>` and absence means unknown, permanently.**
   A known birth is an explicit tick on the same logical clock as everything else. An unknown birth
   is a structural state, not a missing value to be filled in later: it cannot be defaulted from any
   other fact, and every person that predates the field has it.

2. **The age query is a subtraction, and the model has no other age concept.**
   `Persons.lifetimeAt(PersonId, SimulationTime)` returns the elapsed ticks at the time asked about,
   or empty when the birth is unknown. It reads a stored tick and the clock the caller supplied:
   no cache, no index, no stored duration. A query for a time before a known birth is refused rather
   than answered with a negative lifetime — the comparison happens before the subtraction, which is
   what makes the arithmetic monotonic and free of underflow. The answer is monotone in the time
   asked about by construction.

3. **There is no aging subsystem, and that is a design commitment rather than an omission.**
   Nothing in `WorldSimulation.tick()` touches people, and the invariant is asserted where it can be
   broken: advancing tens of thousands of ticks over a large population leaves every person the
   *same object*, and the only thing that changed about their age is the clock.
   `MeasureTemporalCostTest` records the cost of advancing 100,000 people through 4,000 ticks
   (**0.167 ms total**, with the per-person cost flat) beside the query's tens of nanoseconds
   ([PERFORMANCE.md](../PERFORMANCE.md)).

4. **Legacy people are not given a birth, by any of the three tempting derivations.**
   World start, settlement founding and person-creation tick are all knowable for an old file and
   none of them is a birth. A migration therefore stamps the version and leaves `birthAt` empty; the
   same rule the household and kinship migrations follow, for the same reason — recorded, not
   deduced.

5. **Persistence is schema 13, and `birth_tick` is written only when it has a value.**
   Absence is the encoding of "unknown", exactly as an absent `spouse` is the encoding of "no
   spouse"; a default written out would blur the two. The load path rejects the one contradiction
   the document can see — a known birth later than the tick the document was written at — and leaves
   every other case alone. A birth in the past relative to a settlement's founding is *not* invalid
   and is not checked: people can predate settlements, and a rule that refused that would be a
   migration waiting to reject a legitimate world.

6. **The debug `createPerson` keeps creating a birth-unknown person.**
   Turning the operator command into a birth is a semantic change to an existing surface, and the
   feature that actually creates people with a real birth time — Birth V0 — owns that decision. Tests
   reach a known birth through the record constructor and `Persons.restore`, which is the smallest
   pure-core seam that exists and needs no gameplay operation.

7. **Death and every other relation are untouched.** `die()` carries `birthAt` forward, so a dead
   person still has an age at any past tick, and the `PersonDied` snapshot carries the exact birth
   time with it. Kinship, households, projection epochs and settlement membership are not read,
   changed or implied by a birth time.

8. **Inspection is diagnostic and unconverted.** `person info` prints `birth: unknown` or the tick,
   and the elapsed lifetime in ticks. There is deliberately no human-year, calendar, era, age
   category or "adult/child" vocabulary anywhere, because that is a policy the model has not
   adopted.

## Consequences

- **Passive aging is free, and the measurement is the argument.** A person becomes older because the
  clock moved; there is no sweep to run, no subsystem to schedule and no state that can drift out of
  step with time. A world with a hundred thousand people costs the same to tick as one with none,
  which is the same shape settlements, people and buildings already have.
- **The one contradiction that can be detected is refused.** A known birth after the document's tick
  is unrepresentable; a document that contains one is rejected rather than repaired, like every other
  inconsistent file. A birth before a settlement's founding is accepted on purpose, because it is
  true of ordinary people.
- **The query is the API, so the interpretation can change without a migration.** Elapsed ticks are
  canonical; days, years, eras, age bands and mortality curves can all be layered on top later
  without rewriting a single person record, because no interpretation is stored.
- **Birth is not yet history.** No `PersonBorn` fact is recorded, for the same reason ordinary
  population movement records none: history is a record of deliberate, significant events, and
  deciding that a birth is one is Birth V0's decision to make.
  **Superseded in part (2026-09-25).** [ADR-0017](0017-birth-transaction.md) made that decision: a
  birth is one deliberate transaction that records exactly one `PersonBorn` fact. Everything else
  here — an optional stored birth tick, a derived age, no aging pass, no invented birth in a
  migration — is unchanged and is what the transaction builds on.
- **What would make this bigger is a feature, not a shortcut.** A rule that creates people with a
  real birth time, a calendar, age categories, fertility, education or mortality each get their own
  decision here rather than being anticipated now; the numbers to compare against are on record.
