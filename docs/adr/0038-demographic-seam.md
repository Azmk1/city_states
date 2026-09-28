# ADR-0038: A demographic rule decides, and the canonical transaction commits

Date: 2026-09-28
Status: accepted (Roadmap II / Campaign A / A3; implemented)

## Context

Campaign A has given the model a time (A1, [ADR-0036](0036-human-time.md)) and a life stage (A2,
[ADR-0037](0037-life-stages.md)). What it does not have is any way for a *rule* to change who exists.
Today a person is created and ended by exactly two operations on `WorldSimulation` —
`birthPerson(...)` and `recordLogicalDeath(...)` — and both are reachable only from outside a pass: an
operator command, a game test, a projection notification. That is what Roadmap I froze them as:
deliberate transactions, each atomic, each writing the identity, the household, the settlement's count
and one historical fact together ([ADR-0017](0017-birth-transaction.md),
[ADR-0018](0018-logical-death.md)), with the count's own contract refusing to move for anything else
([ADR-0035](0035-demographic-authority.md)).

A4 (fertility) and A5 (mortality) are the first rules that will want to *decide* a birth or a death
from inside the simulation, on a cadence, with a deterministic draw, for many people. The question this
slice answers is the one that comes before either policy exists: through what can a rule look at the
world, decide, and have that decision become a real transition without breaking any law above?

The audit that preceded this decision found the answer narrower than the question suggests, because
Roadmap I's execution model already supplies almost all of it. A subsystem declares its own cadence
(`intervalTicks()`), a fixed place in a shared boundary (`order()`), a stable id, and a deterministic
stream address; `SimulationRandom` is a stateless function of the persisted seed, the stream, the tick
and a subject's id; the ordered multi-rate boundary already sequences several subsystems on one tick;
the immutable copy-on-write commit pattern is established; and refusals in the canonical transactions
already check every condition before their first write. Zero demographic policy fits in none of that.
Exactly one thing is missing: **a pass can see the world but cannot ask for a transition**, because a
`SimulationContext` exposes the mutable collections and the transactions live on `WorldSimulation`.

That gap is where the danger is. The cheapest way to close it — hand a demographic rule the
`Persons`, the `Settlements` and the `WorldHistory` and let it write — is precisely the second ontology
ADR-0035 removed, and it is how a "population subsystem" would come back: an aggregate somebody adjusts
directly, with births that are not transactions and a count that can disagree with the people.

## Decision

**A demographic rule observes through a read-only seam, records decisions that change nothing, and the
world commits each decision through the canonical transaction it was always committed by. No rule is
registered yet; the seam is the slice's whole deliverable.**

1. **The seam is `SimulationContext.demography()`, and it is deliberately less than a context.**
   `DemographicSeam` exposes the world as `List<Person>` / `Optional<Person>` / `List<Household>` /
   `List<Settlement>` — records, which a holder cannot mutate — plus the current time, an addressed
   draw, and one method that changes nothing. It exposes no `Persons`, no `Settlements`, no
   `Households`, no `WorldHistory`, no `Buildings`, no `WorldView` and no `WorldSimulation`. A rule
   written against it **cannot** edit a person, a count, a household or the history, because it is not
   given the means; that is a structural guarantee rather than a convention a reviewer has to enforce.
   The mutable collections remain on `SimulationContext` for the five subsystems whose job is to write
   through them, and the residual is stated in the consequences rather than papered over.

2. **Demographic policy is not a new subsystem kind, and no subsystem was registered.** A demographic
   rule, when one exists, is an ordinary `Subsystem` with its own id, its own `intervalTicks()` and its
   own `order()` — the existing contract already answers "when may this run" and "where in the boundary
   does it run", so a `DemographicSubsystem` base class, a demographic registry, a demographic tick and
   a no-op placeholder would each be infrastructure with no caller. **This slice registers nothing**:
   the five production subsystems are unchanged, and a world with no demographic rule does zero
   demographic work per tick, because the commit step returns on an empty list before it allocates.

3. **Two phases: a rule proposes, and only a canonical transaction commits.** Inside a pass a rule
   records `DemographicTransition` values on the seam; `WorldSimulation` drains them at the end of the
   same tick and runs each through `birthPerson` or `recordLogicalDeath`. The phase separation is the
   point: a rule decides while reading one consistent view of the world, and the world's identity
   truth moves only through the transactions that already own it. Proposing writes nothing — no
   identity allocated, no count moved, no membership changed, no fact appended — so a rule that
   proposes and is then refused has changed nothing at all.

4. **The vocabulary is two sealed types, and proposals carry the transaction's own arguments and
   nothing else.** `DemographicTransition` is `Birth(name, firstParentId, secondParentId, householdId)`
   or `Death(personId)` — the same arguments `birthPerson` and `recordLogicalDeath` take, because they
   become those calls. No settlement (the birth transaction derives it from the household), no birth
   time (the transaction dates the birth at the current tick), no cause of death, no age, no lifespan:
   a proposal that carried more would be a second, softer definition of what a birth is.
   `DemographicOutcome` is `Committed(transition, person)` or `Refused(transition, reason)`. Both are
   ephemeral values: a decision nobody committed is not something the world knows, so neither is
   persisted and neither has a codec. A birth proposal carries a **name** because the canonical
   transaction requires one; the seam neither invents nor generates names, and what a rule names a
   person is that rule's decision, owed by the slice that writes one.

5. **A refusal is an outcome, not an exception and not a rollback of the window.** Each transition is
   attempted on its own, and the outcome reports what became of it; one impossible proposal does not
   cancel a dozen legitimate ones. The window is therefore not one transaction — each entry in it is,
   with the atomicity ADR-0017 and ADR-0018 already proved. Only `IllegalArgumentException` is a
   refusal, because that is the shape every canonical transaction refuses in (unknown household,
   unknown or dead parent, identical parents, rejected name, a death that recorded nothing).
   `IllegalStateException` from the population contract deliberately **propagates**: a change that
   would take a count below zero is an invariant violation, not a policy disagreement, and swallowing
   it would hide exactly the divergence ADR-0035 exists to make impossible. A refusal consumes no
   identity, appends no fact, and leaves no half-applied state, because no canonical transaction writes
   before its last check.

6. **Order is proposal order, and that is the only ordering there is.** Proposals are appended by the
   pass that made them and committed in that order; a pass that walks people in creation order produces
   a sequence that is a pure function of canonical state, the rule and the tick. Nothing here reads a
   hash map, a chunk, a thread or a command invocation. Order is also the conflict rule: a death
   proposed before a birth naming the dying parent refuses that birth, and a policy that wants the
   opposite ordering proposes in the opposite order. Two proposals cannot silently double-apply — a
   second death for one person, or a birth naming an already-dead parent, is refused and reported —
   and a rule that needs to see its own refusals calls `commitDemographicTransitions` itself and reads
   the returned list.

7. **Randomness is addressed, never drawn from a cursor.** `DemographicSeam.draw(bound, stream,
   subjectId)` fills in the current tick and returns `SimulationRandom`'s value for the persisted seed,
   that stream, that tick and that subject. No consumer of a sequence, no global RNG, no `Math.random`,
   so two runs of the same world draw the same numbers and the traversal order a rule happens to use
   cannot change any of them. The one convention a rule must know is stated where it is used: the value
   is a function of the stream, so **two questions about one subject in one window need two streams**;
   asking the same coordinates twice returns the same number forever. `SimulationRandom` needed no
   extension — A4 and A5 have no randomness convention to invent.

8. **No batch primitive, and the trigger is recorded rather than guessed.** A window of *k*
   transitions pays *k* canonical transactions — measured at 8.7 ms for a birth and 7.9 ms for a death
   in a hundred-thousand-person world
   ([PERFORMANCE.md](../PERFORMANCE.md#measured-a-birth-is-one-transaction)) — so it is linear in the
   window and linear in the world, and a window of hundreds is a second-scale tick, not a catastrophe.
   That is affordable for the rules A4 and A5 are authorized to be, and it is not affordable for a
   mortality event that kills thousands in one window. **The trigger for a demographic batch commit is
   a policy whose own cadence requires more than a few hundred transitions in one window, with a
   measurement of that run**; until then there is no bulk operation, because the alternative — mutable
   canonical collections — is the layout decision Roadmap I declined to make without a feature that
   needs it.

9. **No index, no cohort, no derived count, and candidate discovery is a rule's own business.**
   `DemographicSeam.people()` is the world's people in creation order and nothing else was added: no
   settlement→person index, no life-stage bucket, no household candidate list, no maintained count. The
   seam introduces no scan of its own; a rule that walks all people pays for walking all people and has
   to justify it at its own cadence, which is the honest place for that cost. **The triggers for
   earning an index are recorded**: a rule whose candidate set is a small fraction of a large
   population and which cannot bound its work any other way earns a settlement-first or
   household-first traversal (an index, or a walk of households instead of people) against a
   measurement at 10k / 100k / 1M identities; a rule whose work is genuinely proportional to the
   living population needs no index and should not get one.

10. **Loadedness cannot reach a demographic decision, structurally.** The seam holds no `WorldView` and
    no `Buildings`, so no rule written against it can ask whether a chunk is loaded, whether an entity
    exists or whether a player is near. A demographic transition happens in an empty world with every
    chunk unloaded, which is what makes a civilization persist while nobody watches. This is the same
    law as Roadmap I's "no logical progression may depend on chunks, players, entities or render
    distance", made structural at the one new boundary this era added.

11. **Evaluation is not history and not state.** A rule evaluating a person emits nothing: no
    `PersonBorn`, no `PersonDied`, no diagnostic fact, no counter, no cache. Only a committed
    transition appends the one fact its canonical transaction always appended, with the snapshot that
    transaction already builds. There is no "demography ran" fact, no per-window record and no fact per
    refusal, because history is an append-only record of what happened to the world, not of what a
    policy considered ([ADR-0006](0006-world-history.md)).

12. **Nothing is persisted, and the schema does not move.** The seam holds a per-tick buffer in memory
    and the proposals in it are values the same tick consumes. `SimulationData` stays at **v20**, no
    migration step was added, and a save and reload sees exactly the transitions that were committed
    before it — a proposal that was proposed and refused, or proposed and never drained, leaves no
    trace because it never became state.

## Consequences

- **A4 and A5 can assume all of this, and owe only policy.** A fertility or mortality rule is a
  `Subsystem`; it observes through `demography()`; it decides who and proposes; the world commits; a
  refusal comes back named; its randomness is `draw` addressed by a stream it declares; its cadence is
  its own `intervalTicks()`; and it does not have to think about atomicity, history, counts, loadedness
  or iteration order at all. What it does have to decide is what it alone owns: who, how often, how
  likely, and what it names a newborn.
- **The operator surface is untouched, so this slice needed no live run.** No command, no diagnostic
  and no registered subsystem changed; a server run would exercise the same five subsystems and print
  the same lines. What the seam needed proving is a property of the model — that a policy-shaped caller
  can decide without mutating, that a refusal writes nothing, that proposing costs nothing, that a
  committed transition is exactly the canonical one — and that is asserted at the fixture layer, in
  `DemographicSeamTest`, against the same canonical transactions the real server calls.
- **The costs are bounded and the expensive one was already measured.** Zero per-tick cost with no rule
  and no proposal; a proposal that is refused costs the transaction's own checks and writes nothing;
  a committed transition costs the recorded 8.7 ms (birth) or 7.9 ms (death) at 100,000 identities;
  no path introduced here is superlinear in people or settlements. There is no new benchmark, because
  nothing new is measured: the seam adds a list and a loop around transactions already on record.
- **The residual, stated plainly.** A subsystem *can* still reach `context.persons()` and write
  through it — that is Roadmap I's contract for the five subsystems that legitimately do, and A3 did
  not reopen it. What A3 did is make the demographic path structurally narrow and give the canonical
  one a name, so "a demographic rule mutated people directly" is visible in a diff as a missing seam
  rather than as a subtle count drift. Closing it entirely would mean either restricting `Persons`'
  public API to the canonical transactions or splitting the context per subsystem kind, and both are
  decisions about the whole subsystem contract that this slice neither needed nor earned.
- **What is deliberately deferred.** Fertility policy, mortality policy, age-specific rates, founding
  composition, household formation, migration, health, a naming policy for rule-created people, a
  cause-of-death vocabulary, an operator diagnostic for refusals, and any registered demographic
  subsystem are all `NOT AUTHORIZED` here. A3 supplied the channel; A4 is the first slice that has a
  rule worth putting through it.
