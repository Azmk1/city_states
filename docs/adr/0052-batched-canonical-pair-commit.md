# ADR-0052: A window of pairs is one canonical commit, and the single pair is a batch of one

Status: accepted (B1.2 — implemented, tested and measured; `Persons.establishSpousesBatch` is canonical
mechanism and **nothing calls it but the operator command's own single-pair path and the harnesses**,
because the rule that will is B1.3 and it is not authorized yet).

## 1. Why this exists

[ADR-0051](0051-pairing-from-a-cause.md) measured the shape before anyone wrote the mechanism: a pair is
one canonical link on the lower-id endpoint, so forming one replaces the people lookup map, the
creation-ordered list and the derived spouse index. At a million identities that is **224 ms for one
pair**, which makes a window of a hundred pairs **22.4 seconds** one at a time against **322 ms** for the
same links published once — 49× to 617× depending on the size of the window. That is the same
k × N product that canonical birth ([ADR-0042](0042-batched-canonical-birth.md)) and canonical death
([ADR-0045](0045-batched-canonical-death.md)) were batched for, and it is why B1.2 precedes B1.3: a
policy that forms pairs in windows cannot be written against a transaction that pays the world for each
one.

**What this record does not decide.** No rate, no cadence, no candidate pool, no eligibility and no
candidate discovery: those are B1.3's and [ADR-0051](0051-pairing-from-a-cause.md) already holds the
research for them. And no relationship lifecycle: the model still cannot say that a pair has ended,
which is B1.4's.

## 2. One relationship semantics, not two

**The law: there is one implementation of what it means to establish a pair.** A single-pair entry shape
and a window entry shape that each validate independently is two transactions that start agreeing and
stop; this project has already paid for that class of defect elsewhere and does not need a second bill.

So `establishSpouse(first, second)` is now:

```
state one request  →  establishSpousesBatch(list of one)  →  take the outcome  →  unwrap it
```

* committed → return the updated **lower-id endpoint**, exactly the record it always returned;
* refused → throw the same `IllegalArgumentException` with the same wording it always used, naming both
  endpoints and what each already holds;
* a defect (unknown person, a person paired with themselves) → the same exception the batch throws,
  before anything is written.

Behaviour is preserved rather than re-derived, and the tests assert it two ways: the single path and a
one-element batch produce **field-for-field identical** people lists, and the existing `KinshipTest`
expectations (including "throws") still hold.

## 3. What the canonical commit enforces, and what it refuses to know

The two conditions every pair has always been subject to, and nothing else:

1. **both ids name existing people**, and they are not the same person;
2. **neither person already holds a canonical spouse** — including a spouse who has died.

Everything a *policy* would decide is absent by construction, and the tests prove it by pairing people a
V1 policy would never propose: **across settlements**, with **no recorded biological classification**,
with the **same** classification, with **no date of birth at all** (so no age), **a parent and their
child**, and **two people sharing a recorded parent**. All six commit. This is not laxity — it is the
boundary [ADR-0015](0015-kinship.md) drew when it said a spouse pair is one of the model's two family
relations: the transaction stores a stated relationship, and whether a relationship is *appropriate* is
a rule's question, answered by a rule with a policy version of its own. An import, an operator, a
historical reconstruction and a future culture all need to state a pair without inheriting one rule's
candidate conditions.

**Where the line is drawn, precisely.** The transaction owns *storage invariants*: existence, exclusivity,
one link per pair, the link on the lower id, the derived reverse answer, and no identity allocation. The
policy owns *candidate conditions*: age, known age, biological compatibility, settlement, household,
kinship depth, rate and cadence. Refusing to pair a person who is already paired is on the storage side
because it is what makes the field's meaning true; refusing to pair an infant is not.

## 4. Orientation cannot matter

`PairFormation` canonicalises **in its own constructor**: the lower id goes first. So `(10,20)` and
`(20,10)` are the same object, `(A,B)` twice in one window is the same request twice rather than two
requests that have to be compared carefully, and no caller can express a preference about which endpoint
stores the link. The stored link still goes on the lower id, exactly as [ADR-0015](0015-kinship.md) says,
and the higher endpoint is answered from the index rebuilt in the same commit. The test asserts that the
two orientations produce **byte-identical** people lists, not merely equivalent answers.

## 5. Conflicts are sequential, in input order

Each request is judged against the world as it was when the call began **plus the pairs this call has
already accepted**. Order is the caller's — never sorted, never reordered — and the outcomes come back
one per request in that same order, because a rule has to be able to say what happened to each pair it
proposed.

| Requests | Outcomes |
| --- | --- |
| `(A,B)`, `(A,B)` | committed, **refused** — the duplicate is judged against the pair this call formed |
| `(A,B)`, `(B,A)` | committed, **refused** — same request, because orientation is canonical |
| `(A,B)`, `(A,C)` | committed, **refused** — the second wants somebody the first already paired |
| `(A,B)`, `(B,C)`, `(C,D)` | committed, **refused**, **committed** — a refused request consumes nobody, so C is still free |
| `(A,B)`, `(C,D)`, `(E,F)` | committed, committed, committed |
| `(A,B)` with A already paired before the call | **refused**; the existing link is untouched |

**One refusal vocabulary.** `ALREADY_PAIRED` covers "paired before this call" and "paired earlier in
this call" because it is one fact about the world; two constants would be a distinction the model does
not have. The outcome type is `PairOutcome(pair, refusal)` — relationship-shaped, deliberately *not* a
`DemographicOutcome`: a pair allocates no identity, changes no population, and
[ADR-0038](0038-demographic-seam.md)'s seam is about demographic transitions. There is no generic
transaction framework here either.

## 6. A defect is not a conflict, and neither one writes anything

The two are treated differently on purpose:

* **A defect throws and commits nothing.** A request naming a person who does not exist, or naming one
  person twice, is a caller's bug — the policy enumerates people that exist — so it fails the whole call
  with the single-pair path's own exception. Because every check runs before anything is written, a
  window that is 99% valid and 1% defective commits **zero** pairs. The test asserts exactly that.
* **A conflict is reported and the rest commits**, because a window legitimately contains two proposals
  that want the same person.

## 7. One publication, and no identity allocation

Every accepted pair is staged into one copy of the lookup map, one copy of the derived index and one
rebuild of the creation-ordered list, and the records are final before any snapshot is replaced. No
person can appear in two accepted pairs, so each record is replaced at most once however many pairs the
window holds — and the tests assert that people who are in no pair are **the same object** after the
call, not merely equal, which is the strongest available statement that the commit touched nothing else.

`nextId` is never read: a relationship creates no person, so nothing here can consume an identity, and
the test probes it by allocating a person afterwards and checking the id it received.

**No household, no settlement, no history, no projection.** A pair may live together or not; pairing and
co-residence are separate questions and B2 owns the second. Settlement population is not a function of
pairing. `PairFormed` remains unauthorized — a relationship is state, and whether it is ever a fact
belongs beside the lifecycle question in B1.4.

## 8. The measured evidence

`MeasurePairingCostTest`, both columns production code paths, on the same fixtures and machine (4 GB
harness heap, JDK 21, Windows), 2026-09-28:

| Identities | Pairs | One at a time | Batched commit | Speed-up | Allocated: loop → batch |
| --- | --- | --- | --- | --- | --- |
| 10,000 | 1,000 | 1.04–1.12 s | **1.27–1.32 ms** | 787–881× | 1,416.9 MiB → **1.9 MiB** |
| 100,000 | 1,000 | 19.77–22.71 s | **18.48–21.90 ms** | 1,037–1,070× | 14,428.3 MiB → **14.9 MiB** |
| 1,000,000 | 100 | 23.38–24.14 s | **177.22–190.46 ms** | 127–132× | 14,131.4 MiB → **141.4 MiB** |

At k = 1 the two are the same code and the difference is noise in both directions (187.8–342.9 ms for
the loop and 310.4–342.0 ms for the batch at a million identities). **No fast path was kept to win that
row** — one canonical implementation is worth more than a path that could disagree with it.

**One window's envelope at the target scale**, 800,000 living people, batch only: 1 pair 238–274 ms /
141.3 MiB; 10 pairs 180–302 ms; 100 pairs 168–292 ms / 141.4 MiB; 1,000 pairs 175–183 ms / 141.8 MiB;
**10,000 pairs 220–288 ms / 146.5 MiB**. The rebuild is the world and it is paid once per window whatever
the window holds: ten thousand pairs add about 50 ms and 5 MiB, so the marginal cost of a pair is a
staged list entry rather than another world. Every figure is a range across executions, and the
**allocation column is the structural evidence** while the timings are not;
the harness fails if a batch of ten pairs or more ever allocates as much as the loop does, which is the
clock-independent form of "k pairs cost one rebuild, not k".

The harness's B1.1 column that stood in for this commit by staging links through `Persons.restore` has
been replaced by the real operation. The stand-in was a lower bound; the real commit is cheaper than it
(177–190 ms against 322–457 ms for a hundred pairs at the target scale), because `restore` validates the
whole world — duplicate ids, parent limits, ancestry cycles, one pair per person — while this operation
validates only what it touches.

## 9. The real server

A disposable world, twice, over RCON (`:neoforge:runServer` into its own universe):

| Boot 1 — a genuinely new world | Boot 2 — the same world restarted |
| --- | --- |
| fresh bootstrap: **true**; 100 founders, 25 households, 0 facts | fresh bootstrap: **false**; no second founding, no second settlement |
| `citystates person spouse 1 2` → *"Person 1 and person 2 are now spouses."* | person 1 still holds spouse 2 |
| person 1 holds spouse 2; person 2 answers **spouse 1** from the derived side | person 2 still answers spouse 1 |
| `citystates person spouse 1 3` → refused, *"a person in a spouse pair cannot be assigned a second spouse (person 1: 2, person 3: none)"* | the same refusal, so the pair survived the restart as binding truth |
| person 3 unchanged (`spouse: none`) | 0 population corrections on load |
| **0 historical facts** before and after; people 100, households 25 unchanged | **0 historical facts**; no pair fact appeared |
| persistence generation 2 requested and prepared after the command | the first commit of boot 2 is generation 1 of a loaded world |

Fourteen assertions over the three transcripts, all passing, run by a throwaway checker
(`build/b12-verify.js`) rather than by eye.

**One detail worth keeping.** The pair the run formed was between founders 1 and 2, who are both
**children** — the operator command has no policy, so the canonical transaction paired them, which is
exactly the boundary §3 draws: the commit enforces exclusivity, not appropriateness.

## 10. The single-pair path and the operator surface

`citystates person spouse <first> <second>` is unchanged in behaviour and wording, and now goes through
the batch with one element. No batch command, no unpair command, no remarriage command and no
policy command were added: automatic pairing is a rule's business, not an operator's surface. The
refusal message is built from the outcome rather than from a second validation, which is what keeps the
two paths honest about *why* a pair was refused.

## 11. What this does not do, and what comes next

No subsystem, no registration, no cadence, no rate, no candidate discovery, no history fact, no
household moved or created, no settlement write, no projection change, no schema change (the document is
still v23 and a pair is still one persisted field), no `restore` used as a production shortcut, and no
second relationship semantics. Remarriage, widowhood and "this pair has ended" remain exactly where
[ADR-0051](0051-pairing-from-a-cause.md) put them: **B1.4**.

**B1.3 — Pairing V1 policy** is next: the rule that proposes pairs, calling this commit, with its own
cadence, rate and candidate conditions recorded in its own ADR.
