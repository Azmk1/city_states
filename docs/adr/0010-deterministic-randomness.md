# ADR-0010: Randomness is a stateless function of a persisted seed, used for coarse subsistence drift

- **Status:** accepted
- **Date:** 2026-09-25
- **Extends:** [ADR-0007](0007-population.md) (cadence, determinism, per-tick cost of zero),
  [ADR-0009](0009-subsistence-capacity.md) (the field this moves)

## Context

Everything so far has been deterministic in the strong sense: given the same starting state and the
same operations, the world arrives at the same place. That was a deliberate constraint from the
first commit, and so far nothing has tested it, because nothing has varied. A world where every
settlement grows by exactly one person every day, forever, is reproducible but it is also inert — it
cannot surprise, and "deterministic" has never been asked to coexist with "interesting".

The obvious next step is randomness, and the obvious way to add it is the obvious way to break
everything this project has been built on.

A first instinct is to reach for `java.util.Random`, give it a seed, and draw numbers in order. It
is a well-tested class, and it would take ten lines. It is also wrong here, for a reason worth
writing down before the first line is written rather than after the first impossible bug report:

**A stateful generator makes reproducibility depend on everything that could possibly go wrong.**
Continue-the-sequence-after-a-restart stops being a property of the seed and becomes a property of
having persisted the generator's exact internal state *and* having drawn exactly as many numbers as
last time. Add a second subsystem that draws, reorder the subsystems, restore a world from a save
written by a build with one extra draw, crash between two draws — and the world silently diverges.
Nothing crashes. Nothing throws. The two runs simply disagree, and there is nothing to compare them
against, because the generator no longer knows where it was supposed to be.

The other failure modes are easier to avoid but just as permanent if they are not avoided *by
construction* rather than by discipline: a `Math.random()`, a system clock, an iteration over a
`HashMap`, a static field shared by every world in the JVM. Each is a one-line mistake that turns a
reproducible world into an unreproducible one, and none of them announces itself.

So the question is not "which random class?" but "what is the smallest thing that makes a wrong
answer impossible rather than merely discouraged?"

## Decision

### A stateless counter-based source

`SimulationRandom` is an immutable value holding one `long` seed, with a single method:

```java
long nextLong(long bound, long stream, long tick, long subjectId)
```

A value is a pure function of the seed and the three coordinates naming it. There is no cursor, no
internal state, and nothing to persist beyond the seed itself. Two runs agree because they evaluate
the same function — not because they replayed the same calls in the same order.

This is the whole design, and it is the answer to the failure mode above:

- **Restart cannot desynchronise the sequence.** There is no position to lose. The same seed and the
  same tick give the same draw on any machine, in any process, before or after a restart. Save and
  reload continue the sequence *by construction* rather than by careful state management.
- **No wall clock, because there is nowhere to put one.** The class has no time source and accepts
  no clock parameter. It positions a draw on the *simulation* tick, which is already the world's
  persisted clock.
- **No global state, because there is no mutable state.** No `static` field, so two simulations in
  one JVM — two test worlds, a client and a server — cannot perturb each other, and no other code
  can perturb this one.
- **No iteration order, because a value is addressed rather than visited.** Asking "for settlement 7"
  does not depend on when or whether settlement 7 was reached in a loop.
- **Streams keep subsystems uncorrelated.** Two systems drawing at the same tick for the same
  subject must not see the same number, and a per-subsystem constant guarantees they do not.

The mixing is the SplitMix64 finalizer: a small, branch-free, arithmetic-only bijection with good
avalanche. It is chosen for being identical on every platform and every JVM, with no library
dependency and no reliance on a generator's internal algorithm staying fixed across versions. The
one concession is modulo bias on the final reduction, which is irrelevant here — bounds are three
outcomes — and reproducibility is worth far more than an unbiased draw at this scale.

### The surface is one method, on purpose

There is no shuffle, no distribution, no Gaussian, no builder, no `nextDouble`. One behaviour needed
one method, and a wider API would be a set of things to specify, test and keep deterministic that
nobody has asked for. The parameter names are the simulation's vocabulary — `stream`, `tick`,
`subjectId` — so a call site reads as a question about the world rather than as generator
incantation. Adding a second method is a decision for whoever needs it.

### One concrete use: subsistence drift

`SubsistenceDriftSubsystem` is the only consumer. Every ten in-game days, each settlement's capacity
moves by at most one, in a direction chosen by the seeded draw, clamped to
`[MIN_CAPACITY, MAX_CAPACITY]`:

```java
delta  = draw(tick, settlementId) - 1;   // -1, 0 or +1
moved  = clamp(capacity + delta, MIN_CAPACITY, MAX_CAPACITY);
```

This is deliberately artificial. A capacity of 200 becoming 201 or 199 is not a model of weather,
soil or harvest; it is a placeholder with just enough structure to be worth having — a world that
can vary without needing a reason yet — until farming, resources, weather and trade exist to give
the number a cause. The bounds are named constants and obviously artificial for the same reason.

Three properties are load-bearing:

- **Coarse cadence.** One run every ten in-game days, not every tick. A settlement receives no
  randomness at all between boundaries, so its per-Minecraft-tick cost remains exactly zero. The
  interval is a whole number of days, so drift lands on day boundaries and both subsystems agree on
  when a day is.
- **Bounded by clamping, not rejection.** A settlement at the ceiling cannot go higher, but that
  must not be an error and must not roll the draw again for a better one — it simply does not move.
  The bound is a wall the drift slides along, not a coin flip that can fail, so a one-step change can
  never carry capacity past either bound however long the world runs.
- **Order-independent.** The pass iterates the creation-ordered list, and each draw is addressed by
  the settlement's id, so the outcome cannot depend on a hash map's iteration order.

### Ownership is unchanged

Capacity is still simulation-owned. The mutation is a package-private
`Settlements.applySubsistenceDrift(...)` and a package-private `Settlement.withSubsistenceCapacity`,
exactly parallel to population. There is **no public setter and no admin command** to set capacity
or the seed. `list` and `info` show the population/capacity pair because an operator needs to see
*that* a settlement is drifting; `status` shows the seed because an operator reproducing a surprising
world needs to know which world it was. Both are read-only, and both are there to make an existing
model legible rather than to add a way to edit it.

Population continues to react only through `PopulationSubsystem`. A capacity change is felt only
because the existing daily rule moves people towards the new number; the drift subsystem never
touches population itself. *(E4.3, 2026-09-27: the daily rule is retired
([ADR-0035](0035-demographic-authority.md)). A capacity change is now felt by nothing at all, and the
drift subsystem still never touches population — the determinism argument above is unaffected.)*

### Ordinary fluctuations are not history

No fact is recorded for a capacity change. History means "this was recorded", and a settlement whose
capacity moved by one is state, not an event. A fact per drift would make history a drift log that
grows for the life of the world, for something that is noise by design.

### Persistence and the legacy seed

Schema 6 adds `seed`, always written. A schema-5 file has no seed, and **the legacy policy is a
single documented constant** (`SimulationData.DEFAULT_SEED`) that every seedless world takes —
upgraded and brand new alike.

The alternatives were rejected for specific reasons. Deriving a seed per world from its tick, its
name or a hash of its contents would be inventing a fact the file never recorded, which
[ADR-0003](0003-persistence.md) forbids; and deriving it from the clock would reintroduce exactly
the wall-clock dependence the seed exists to eliminate, hidden inside a migration where nobody
would look for it. One constant is dull, reproducible, and honest about being a default rather
than a recovered value. The constant's value is pinned by a test, so changing the policy is a
visible, deliberate edit rather than a refactor.

Once written, a seed belongs to its world. It is persisted from then on, and there is no command
that changes it: reseeding a running world would silently fork its history in two.

## Consequences

- **The world can vary and still be reproducible.** Two worlds with the same seed evolve
  identically; two with different seeds diverge; a restarted world continues rather than restarts.
  This is asserted directly, including a save-and-reload-partway test that compares against a world
  run straight through.
- **The per-tick cost of a settlement is still zero.** Drift runs every ten days, and the test for
  that is object identity between boundaries, not merely an unchanged value — a value-only test
  would pass even if settlements were rewritten every tick.
- **The random API is one method.** A second random behaviour will need a decision about whether it
  belongs in this class, which is the point of there being a decision to make.
- **The drift is meaningless on purpose.** It is a number moving for no reason, and it will be
  replaced — or constrained by — real systems. It is worth having only because it is the first thing
  that makes determinism a tested property rather than an untested assumption.
- **`SimulationContext` grew a component.** The random source is world state, so it is rebuilt from
  the seed on load and handed to subsystems through the context, which is what stops a subsystem
  from reaching for a global generator two worlds would share.

## Alternatives considered

**Wrap `java.util.Random` with a persisted seed.** Rejected. Discussed above: it makes
restart-continuity depend on persisting internal state and on every caller having drawn the same
number of times, and a mismatch diverges silently. It is also not reproducible across JDK versions
if the implementation changes.

**Persist the draw count and re-seed on load.** Rejected. Better than nothing, still wrong: it
depends on the count being exactly right, and it cannot recover if a save is restored onto a world
that has already run past that point.

**Derive each settlement's seed from its id, with no world seed at all.** Rejected. It is
deterministic, but every world would then be the *same* world: there would be no way to have two
different worlds, which is the point of a seed. The world-level seed is what makes worlds differ
from each other while staying reproducible individually. The rule that a settlement's own state must
never determine its outcome — it is addressed by id, not derived from its content — is what later
makes spatial locality possible without making results depend on it.

**A general random-event framework — an event bus, a scheduler, an event queue.** Rejected
explicitly, and this ADR is partly a record of that. One consumer does not justify a framework, and
[ADR-0006](0006-world-history.md) already established that history is a record rather than a
mechanism; an event bus would be the same mistake in a new place.

**Clarification added after the research review (2026-09-25).** This remains a rejection of a
general framework for one consumer, not a categorical rejection of a domain-specific sparse event
queue when a concrete feature earns one. Coarse cadence remains the default, and a universal
discrete-event engine remains out of scope. A future queue must define deterministic total ordering
and must not make correctness depend on unspecified priority-queue tie behaviour. Timing wheels
remain profiling-driven options. See
[research/large-scale-simulation.md](../research/large-scale-simulation.md).

**Make capacity a random walk every tick, with smaller steps.** Rejected. It would give a settlement
per-Minecraft-tick work for the first time in the project, which is the exact failure the cadence
model exists to prevent. Coarse and rare is not a compromise here; it is the requirement. Related:
the sparse schedulers and timing wheels that a per-tick model would have wanted are recorded as
candidates, and specifically not current architecture, in
[research/large-scale-simulation.md](../research/large-scale-simulation.md).

**Record a history fact when a settlement crosses a threshold, or drifts for long enough.** Deferred,
and deliberately not now. It is a reasonable thing to want and it needs a second fact type, which
[ADR-0006](0006-world-history.md) says is a schema change. Doing it before the drift has been
observed in a real world would be designing the fact type from a guess.
