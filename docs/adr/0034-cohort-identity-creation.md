# 0034 — Cohort identity creation

Status: accepted (engine infrastructure; the demographic policy that will use it is not decided)

## Why this exists

[ADR-0030](0030-identity-scale-and-demographic-authority.md) recommended universal persistent
identity with three non-optional conditions, the first of which is *create identities in cohorts*:
`Persons` is copy-on-write, so `create` rebuilds the lookup map and the creation-ordered list on every
call, and creating people one at a time is quadratic in the population. That is measured again here
on the real path — **10,000 people one at a time cost 5,643 ms in one run and 2,684 ms in another;
one cohort of 10,000 cost 2.4 ms and 1.2 ms in the same two runs** — with the derived element count
differing by a factor of 5,000 at 100,000 and 500,000 at a million. The absolute times moved by 2×
between the runs and the ratio hardly moved (2,351× and 2,237×), which is the honest way to read the
figure: the finding is the number of commits, not the milliseconds.

So a batch is needed before anything can grow a population. But a batch is exactly where a
demographic policy would be smuggled in, and the reconciliation ADR-0030 left open — whether
`Settlement.population` becomes derived from identities — cannot be decided against records whose
history was invented by the mechanism that created them. **The batch therefore does the least it can:
it allocates identities, and nothing else.**

This ADR records the mechanism. It decides no demographic question.

## The operation

| | |
| --- | --- |
| `PersonDraft(name, settlementId)` | one request, not a record; nothing about it is in the world until a commit accepts it |
| `Persons.createCohort(List<PersonDraft>)` | validates every member, allocates identities in request order, commits once |
| `WorldSimulation.createPeople(List<PersonDraft>)` | the domain operation: resolves every draft's settlement, then delegates |
| `citystates person cohort <name> <settlement> <count>` | the adapter's operator surface; it invents names and nothing else |

## Decisions

**One commit, not *n*.** `commitNew` now takes the records to append — one or a cohort — so the single
and batch paths still end in a single commit shape, and the single path delegates to it. The map is
rebuilt once over the existing population plus the cohort, and the creation-ordered list once; the
cost is the resulting population, not its product.

**Identity allocation is unchanged, and stays out of the file.** Ids are `max(stored) + 1` on restore
and a monotonic counter live, both of which already existed; the counter is advanced inside the commit
and nowhere else, so a refused cohort consumes no identity, leaves no gap, and cannot have an id
reused later. Contiguity in request order is a property of the commit, not of a separate allocator, and
the persisted format does not change at all: **no schema version bump, no migration step, and the
prepared persistence path is untouched.**

**Whole-request validation, with no partial cohort and no silent skip.** An unknown settlement fails
the batch before an identity is allocated; a name the model refuses fails it while the records are
being built, before the commit. Both are the exception the single-record path would have thrown, and
both are reached before anything is written — so `createPeople` is all-or-none in the strict sense,
not "the valid prefix and a report".

**A cohort is not a birth, and this is the load-bearing part.** The created people carry exactly what
the single developer creation path gives one person: an unknown birth time, no parents, no spouse, no
household membership, no home, no work location, no occupation and no history fact. Unknown is
preferred to fabricated, because an identity whose history nobody wrote down is a state this model
already has and can describe, while an invented birth tick is a lie that later reconciliation would
have to trust. `PersonBorn` requires the fact's time to equal the person's own birth time, so an
identity created here cannot be the subject of a birth fact at all — which is what keeps the two paths
distinguishable in history.

**Birth V0 is not rewritten to use it.** Birth is one identity plus two parent links, a household
membership and a historical fact, committed together ([ADR-0017](0017-birth-transaction.md)); routing
it through a batch would need a transactional wrapper for a single record and would put the batch in
the position of deciding birth semantics. It is left exactly as it was, and it still records the
clock's time, the real parents, the real household and the real fact.

**Creation does not check settlement capacity, deliberately.** `createPerson` never has, capacity is
moved by `SubsistenceDriftSubsystem` and has a subsistent rule of its own (the legacy
`PopulationSubsystem` that used to read it was retired in E4.3 — see
[ADR-0035](0035-demographic-authority.md)), and a batch
that refused at `MAX_CAPACITY` while the single path did not would be two different operations wearing
one name. Whatever rule capacity needs belongs in the settlement subsystem where the aggregate
population already lives.

**Nothing is reconciled.** `Settlement.population` is not moved, no representation gap is closed and
no identity is quietly householded to make the counts look better. A cohort of *n* widens the gap in
[ADR-0029](0029-demographic-coverage.md)'s view by exactly *n*, and there is a test whose whole purpose
is to fail if that stops being true.

**It is a domain operation, not a framework.** No entity factory, no builder hierarchy, no
transaction engine, no generic collection-level batch API: `Persons.createCohort` is Person-specific
and stays so until a second real caller exists ([AGENTS.md](../../AGENTS.md) scope discipline). The
whole mechanism is one method on the collection, one on `WorldSimulation` and one record.

## What was measured

Full tables, methodology and the derived counting are in
[PERFORMANCE.md](../PERFORMANCE.md#creating-a-cohort-in-one-commit). The headline, from the committed
harness on this machine:

| | 1,000 | 10,000 | 100,000 | 1,000,000 |
| --- | ---: | ---: | ---: | ---: |
| one cohort, total | 0.2 ms | 2.4 ms | — | 383 ms |
| one cohort, per identity | 0.19 µs | 0.24 µs | — | 0.38 µs |
| repeated single creation, total | 71.6 ms | 5,643 ms | **extrapolated** | **extrapolated** |
| canonical `Persons` rebuilds | 1 vs 1,000 | 1 vs 10,000 | 1 vs 100,000 | 1 vs 1,000,000 |

The table is the first run. A second run of the same harness minutes later on the same machine
measured every figure about 2× faster, with the ratio between the two paths essentially unchanged
(348× and 2,237× against 358× and 2,351×), which is why
[PERFORMANCE.md](../PERFORMANCE.md#creating-a-cohort-in-one-commit) records both runs rather than one.

A cohort into a world that already holds the same number of people — the case the quadratic path
cannot survive — is 0.9 ms at 1,000 + 1,000, 4.2 ms at 10,000 + 10,000 and 54.4 ms at
100,000 + 100,000, i.e. per-identity cost flat as the world grows. That flatness is the acceptance
property the harness asserts by construction (one commit, ids contiguous from the existing
population), not a threshold on the clock.

## Real server

Verified on the dev world (`world-coverage`, 2026-09-27): a 25-identity cohort in one settlement
created ids 144–168, moved the
settlement's living identities from 9 to 34 while its aggregate population stayed at 198 (gap +189 →
+164), recorded no historical fact (12 before, 12 after), opened no projection, and survived a
`/save-all` and a full stop/start with the same numbers. Nothing physical appeared.

## What would update this

- **A real demographic caller.** A growth pass that needs per-member detail on the draft — an age, a
  sex, a household — changes the draft's shape. Until one exists, a wider draft is speculation.
- **Reconciliation landing.** If `Settlement.population` becomes derived, the cohort path has to
  answer for the aggregate it currently leaves alone, and this ADR's "nothing is reconciled" decision
  is the one that changes.
- **Compaction.** ADR-0030's second condition — sparse detail rather than default-filled records —
  would change what a created identity carries by default, and the "no invented detail" rule is what
  makes that change safe to make later.
