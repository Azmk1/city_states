# Research: large-scale simulation

> **This is not policy.** Nothing described here is built, required, or approved for construction.
> It is a record of techniques that plausibly matter at large settlement counts, the reason each
> might, and the evidence that would have to exist before anyone adopts one. The current rules are
> in [AGENTS.md](../../AGENTS.md) and [ARCHITECTURE.md](../ARCHITECTURE.md); the current measured
> results are in [PERFORMANCE.md](../PERFORMANCE.md).
>
> This document exists so that a candidate is *written down* before someone reaches for it in a
> hurry — and, equally, so that reaching for one in a hurry is visibly a departure from the recorded
> plan rather than an obvious next step.

## Status vocabulary

| Label | Means |
| --- | --- |
| **Adopted** | In the project, with tests. The only such entry is the cadence model, below. |
| **Candidate** | A technique with a plausible story. Needs a measurement on this workload, or a concrete feature that makes it necessary, before adoption. |
| **Deferred** | A question noticed, with the reasoning recorded and no answer chosen. |

A concrete feature can earn future architecture; a performance treatment waits for profiling to identify
a bottleneck. Neither is current policy merely because it appears here. Adopting anything on this
page is a decision with an ADR, not a consequence of it existing here.

## The current position, so the candidates have a baseline

From [PERFORMANCE.md](../PERFORMANCE.md), measured on 100,000 settlements:

- ticking a full in-game day with no boundary crossing costs about **1 ms in total**;
- the daily population pass costs about **28 ms** at 100,000 settlements, of which roughly a
  quarter is the settlement snapshot rebuild;
- the ten-day drift pass adds about a third again;
- the cost of all of it is **linear in settlement count**, with a superlinear tail at 100,000 that
  tracks allocation.

So the honest summary is: at 100,000 settlements, the simulation's coarse passes are comfortably
affordable and linear. **The techniques below are not needed for that.** They are here because the
trajectory is steepening — the next domain objects will not be one integer per settlement — and
because a plan written before the pressure arrives is worth more than a guess made after.

That framing matters: the risk being managed here is not present slowness, it is a future where
someone optimises the wrong thing confidently, as happened once already. See
[TESTING.md](../TESTING.md#scale-measurements) — the first drift benchmark reported 2.4× overhead
and was measuring the wrong variable entirely.

## Adopted: the cadence model

The one performance decision that needs no further evidence, because it is a structural property
rather than an optimisation.

- **State is not a system.** A settlement does not tick. Nothing iterates settlements per tick
  ([ADR-0004](../adr/0004-settlements.md)).
- **Cadence is declared, not assumed.** `Subsystem.intervalTicks()` makes each system's cost per
  tick zero and its cost per interval explicit ([ADR-0002](../adr/0002-module-boundaries.md)).
- **The world is read through narrow ports.** `WorldView` exposes two query methods and no
  collections, so a global scan is not expressible and chunks are never force-loaded
  ([ADR-0002](../adr/0002-module-boundaries.md)).
- **Writes follow the game's schedule.** The simulation marks data dirty; the game decides when to
  flush. No I/O in the tick loop ([ADR-0003](../adr/0003-persistence.md)).

Together these make the per-tick cost of a settlement zero, which is a stronger property than any
micro-optimisation available below.

## Candidate: data layout

**Primitive collections (fastutil or similar).** Would reduce allocation and boxing in settlement
paths once settlements carry many numeric fields. *Would need:* a measured allocation bottleneck, and
a dependency with a provenance entry in [provenance.md](../provenance.md). *Risk:* adds a library
and a second numeric type hierarchy to a codebase whose determinism argument currently rests on
plain Java values being obviously correct.

**Structure-of-arrays.** Would improve cache locality over tens of thousands of homogeneous
entities. *Would need:* an entity population large enough for locality to dominate, and evidence
that the object layout is the problem rather than the passes. *Risk:* the highest of anything here.
It would make every read a scattered gather, break the `all()` snapshot that snapshot immutability
depends on, and make the domain types substantially harder to read. The settlement model is
currently correct and cheap; this is a large change against an unmeasured problem.

**Field growth as a simpler alternative.** When a domain object starts needing many fields, a record
is the first thing to reach for, not a layout change. A field that is never read should be deleted,
which is cheaper than any representation change.

## Candidate: spatial access

**Chunk-bucketed or quadtree index.** Would accelerate the V1 adapter query "which people are near
this player?" from its current O(players × people) once-per-second comparison pass. *Would need:* that
measured server-thread pass becoming a noticeable fraction of the tick budget, or a second feature
issuing the same near-player query. *Risk:* it is a standing invitation to the forbidden core shape
of API — the temptation is to widen `WorldView` to return "all things near here". The correct shape,
if needed, is a feature/adapter-owned index that answers a narrow question and removes the scan it
replaces in the same change.

**The full-world or core-global scan this would prevent** is the failure the narrow port already
rules out. V1 is deliberately not that failure: it is bounded to once per 20 simulation ticks and
has a measured 100,000-person/16-player relevance cost of 6.688 ms on the recorded machine. The
candidate remains deferred, but it is now insurance against a measured future pressure rather than a
feature with no consumer.

## Candidate: scheduling

The **default remains the existing coarse absolute cadence**: a settlement does not need a timer
merely because it exists. A universal discrete-event engine is not the intended replacement.

**Sparse deterministic scheduled events are an earned future architecture, not a categorically
rejected direction.** Introduce a queue only for a concrete sparse feature that benefits from it —
for example, a caravan arrival, project completion, treaty expiry, or a life transition. The queue
must have a deterministic total order, including an explicit tie-breaker, and correctness must not
depend on unspecified priority-queue tie behaviour. If the rule is actually shared, a coarser
absolute cadence remains the simpler answer.

**Timing wheels / hierarchical buckets** are a more sophisticated scheduler and remain
profiling-driven: consider one only after a real queue exists and measurement shows that its
ordering or scan cost is a bottleneck.

## Candidate: persistence

**Persistence sharding** — per-subsystem files, or per-region files, to cut save/load time and the
blast radius of a schema change. *Would need:* a second subsystem with genuinely independent
persisted state, or save/load time measured as a problem.
[ADR-0003](../adr/0003-persistence.md) already defers per-subsystem files for exactly this reason:
it multiplies the load/save surface and the version fields before there is a second subsystem to
justify it. *Risk:* multiple version fields means multiple partial-failure states, and the current
"unreadable means never overwrite" policy is much easier to reason about with one file.

**Incremental or dirty-tracked saves.** Would avoid rewriting everything each flush. *Would need:*
a measured save cost, and — more importantly — a precise answer to what "dirty" means, which is
easy to get subtly wrong in a way that loses data. The current policy (mark dirty, let the game
flush, lose at most a few minutes on a crash) is cheap and understood.

**Async or background persistence.** *Would need:* I/O measured in the tick. There is none today:
the core never touches a file and the glue hands data to the game's `SavedData`.

**Alternative formats.** Bigger NBT, compression settings, or a custom binary encoding. *Would need:*
file size or load time measured as a problem. Vanilla-compatible, inspectable NBT in the world folder
is a deliberate choice ([ADR-0003](../adr/0003-persistence.md)) and the numbers at 100,000
settlements do not argue against it.

## Candidate: concurrency

**Parallel coarse passes**, **deterministic work sharding** (for example, static partitioning by
settlement id), **worker pools**, and **alternative garbage collectors** are all candidates and
none is current policy.

*Would need:* a measurement showing a coarse pass becoming the tick's bottleneck — and, for
parallelism specifically, a plan that preserves determinism. Deterministic work sharding or an
ordered reduction could work. Racing threads and taking whatever finished first cannot: it would
make the result depend on scheduling, which is the property
[ADR-0010](../adr/0010-deterministic-randomness.md) exists to protect.

*Current position:* the simulation is single-threaded and server-thread-only by design. `Settlements`
is documented as not synchronised, and that is a decision rather than an oversight. This is
**deferred**, not rejected — but a concurrency change is an architectural decision with an ADR, not
a performance tweak, and it would have to be the last thing tried.

## Candidate: measurement infrastructure

**JFR custom events, allocation profiling, a proper benchmark harness.** *Would need:* a concrete
profiling question. This is **profiling-driven** measurement infrastructure, not an optimisation to
adopt on contact. It is still the first thing to add when a bottleneck needs investigating, because
it is the thing that makes every other decision on this page well-founded rather than speculative.

*Current position:* the measurements so far came from throwaway `main` programs compiled against
the built core, run from a scratch directory, deliberately not committed. That was cheap and it has
a real cost: the harness is gone, so re-deriving a number means rewriting it. There is also no
guard against the specific failure that already occurred — a benchmark that confidently measures
the wrong variable. The status quo is *deferred*, and the trigger for changing it is the next time
someone needs a number they cannot get from a scratch directory, not a general ambition to be
rigorous.

## What would trigger revisiting this page

Concrete events, not elapsed time:

- a measured coarse pass exceeding a noticeable fraction of a tick budget;
- a new domain object type whose count grows fast enough that linear passes stop being affordable;
- the V1 interest query, or a second feature issuing the same spatial query, becoming a measured
  server-thread bottleneck;
- a concrete sparse delayed feature, such as a caravan arrival, project completion, treaty expiry, or
  life transition;
- a second subsystem with genuinely independent persisted state, which is the condition
  [ADR-0003](../adr/0003-persistence.md) names for sharding;
- save or load time becoming a player-visible cost.

Until one of those happens, the correct action on this page is to leave it alone.
