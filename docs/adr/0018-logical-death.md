# ADR-0018: Logical death is a domain operation with nothing to fence

Date: 2026-09-25
Status: accepted

## Context

Terminal death arrived with the projection slice: [`recordPersonDeath(id, projectionEpoch)`](../SIMULATION.md#person)
accepts an entity's death only when it names the exact current projection generation, changes the
retained person to dead/inactive and appends one `PersonDied` fact. That authority is deliberately
narrow, and the narrowness is right: a physical notification has to prove it is about the generation
the model is currently projecting, or a stale entity could kill somebody twice.

It also means the model cannot kill anybody. A person dies today only if an entity dies — so a
settlement nobody is looking at cannot lose anybody, and the mortality features the project will
eventually want (a lifespan, a famine, a war) have no operation to call. Writing a second terminal
transition for them would be worse than not having one: two paths to "dead" with two sets of history
semantics is how a model ends up with two meanings of death.

What is missing is smaller than any of those features and it is the one thing they all need: **a
person can die because the simulation decided so, with the same terminal record and the same one
fact, and no entity, chunk, player, projection or household required anywhere.**

## Decision

**`WorldSimulation.recordLogicalDeath(PersonId)` is the logical authority for death, and both
authorities commit the same terminal state through the same mutation.**

1. **One terminal state, two authorities, and one shared mutation.**
   `Persons.markDead(id, candidateEpoch)` keeps its exact-epoch fence;
   `Persons.markDead(id)` takes no epoch because there is nothing to prove. Both delegate to one
   private transition that replaces the record `Person.die()` produces, so the meaning of dead — a
   retained identity with `alive = false` and no active projection — is defined once. The difference
   between the paths is authority, not outcome.

2. **Logical death requires nothing physical.** It works with the person completely abstract, with no
   household, no home, no chunk loaded and nobody nearby, which is the point: a settlement that
   nobody is watching can lose a person. It is an ordinary domain operation like founding a
   settlement, not an observation.

3. **Exactly one fact, at exactly the current tick, and a refusal is not an event.** A successful
   call appends one `PersonDied` at `context.time()`, carrying the dead person as its snapshot. A
   person who is already dead is returned unchanged and the call answers `false`: a repeated request,
   a command or a stale notification appends nothing. An unknown id is refused like every other
   operation on an unknown person, and history's own chronology check still applies.

4. **An active projection is invalidated by the same commit.** A dead person cannot have an active
   projection, so the fencing field is cleared in the same record. The adapter's existing reconcile
   path discards the now-stale entity on its next tick, and the `LivingDeathEvent` it may still
   deliver in that window fails the alive check and cannot append a second fact. There is no new
   cross-layer event, no kill command and no entity mutation from the core.

5. **Death keeps everything that was true about the person.** Parents, children, spouse, household
   membership and the home claim are untouched, and the immigration of a dead member is not undone;
   a household keeps the identity of somebody who died, which the household slice already decided.
   Death is the terminal transition, and widowhood, household restructuring, dependent care,
   inheritance and succession are *effects* nobody has decided — not part of it.

6. **A known birth survives, and an unknown birth stays unknown.** The death snapshot carries
   `birthAt`, so the lifetime at death is derivable as the fact's tick minus the birth tick and is
   never stored; a person with no birth time is not given one by dying. Nothing here reads the
   person's age, because no rule depends on it.

7. **One fact type, no cause of death.** `PersonDied` is reused: for V0, "this person died at this
   logical time" is the whole meaning and the cause is not modelled. There is no `NaturalDeath`
   versus `PhysicalDeath` split, no cause field and no taxonomy, because a distinction nobody can act
   on is data the model would have to migrate later.

8. **No schema change.** A logical death writes the person's existing `life_state` and one existing
   `person_died` fact, both of which the file already holds, so the version stays 14. A schema update
   is for a change in canonical persisted state; this slice changes none.

9. **The operator surface is one command that calls the operation.**
   `/citystates person die <id>` goes through `recordLogicalDeath`; it does not damage an entity,
   call `/kill`, or look for a projection. A materialized person dies through the operation like
   anybody else, and the physical path stays independently testable and unchanged.

10. **No mortality.** Nothing calls the operation on a cadence. Lifespan distributions, aging
    thresholds, disease, injury, starvation, accidents, childbirth mortality, a cause-of-death
    taxonomy, graves, funerals, widowhood, inheritance, succession, household restructuring,
    cohort/batch death and every other shape of mortality are deferred to the feature that needs one,
    with its own decision. One death is one command and one commit, and its cost is measured rather
    than guessed ([PERFORMANCE.md](../PERFORMANCE.md)).

## Consequences

- **The model can now lose a person without a world.** The operation is exercised in core tests that
  run with no game on the classpath and a world fixture that throws when asked anything, and on the
  real server over RCON: three people died logically, the materialized one's entity disappeared
  within a tick and its stale death could not add a second fact, all three stayed dead across
  `save-all flush` and a restart, and the household kept them as members.
- **Death is bounded and inspectable.** One commit, one fact, one command; `person info` reports
  `life: dead` with the birth time still shown, and the settlement's history shows `person N died at
  tick T`. Both authorities produce lines the command layer already knew how to print, because they
  produce the same fact.
- **Convergence is asserted, not assumed.** An equivalence test runs a physical death and a logical
  death in identical worlds and compares the canonical people, history and household lists field for
  field; the only difference it can find is the projection epoch of a person who was never
  materialized, which is exactly the fencing metadata that legitimately differs.
- **The remaining cost is one copy-on-write person commit.** A logical death at 100,000 people
  measures 7.9 ms and 12.30 MiB, of which the fact append is constant-time noise and the refused
  repeat is about 5.6 µs — the same shape as every other operation that touches `Persons`, recorded
  in
  [PERFORMANCE.md](../PERFORMANCE.md#measured-a-logical-death-is-one-person-commit-and-one-fact)
  rather than optimised ahead of a feature that needs bulk death.
- **What would make this bigger is a feature, not a shortcut.** A lifespan rule, a famine, a war, a
  disease model, a cause taxonomy, widowhood or inheritance each get their own decision here, with
  the operation they would call already existing and its measured cost on record.
