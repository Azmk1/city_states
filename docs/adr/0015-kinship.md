# ADR-0015: Kinship is one canonical link per relation, owned by the lower id

Date: 2026-09-25
Status: accepted

## Context

[ADR-0007](0007-population.md) gave the model a persistent person, and
[ADR-0014](0014-households.md) gave it a persistent group of people with a home. Neither says who
is whose parent or who is whose spouse, and the household slice deliberately refused to guess: two
people in one household are not thereby related, and two people in the same settlement are not
thereby living together.

The gap is a relation *between people*, and it is the last kind of fact that can be established with
nothing but ids. The tempting representations are all ones this project has already ruled out
elsewhere. An entity UUID, a bed, a shared chunk or a position would make a family a fact about the
physical world, which is exactly what the projection slices exist to avoid: a family has to be able
to exist in a chunk nobody has ever loaded, while both people are abstract. A household is not a
family: a spouse does not have to live in the household, a parent and child do not have to share one,
and nothing about membership implies either relation.

The remaining question is how to hold the relation itself, and both shapes that look obvious are
wrong in a way the project already has a rule about. Storing the relation on **both** endpoints
(a parent's child list and a child's parent list, or a spouse on each of the two) is two copies of
one fact, free to disagree after a crash, a hand-edited file or a partial domain operation. Storing
the same relation twice inside one record invites exactly the failure `AGENTS.md` names: an
outcome-affecting dependence on which copy was consulted. What is wanted is one canonical field, and
a derived answer for the other direction — the same choice `Household` makes, with the cost written
down rather than assumed.

## Decision

**Parentage is stored once, on the child; a spouse pair is stored once, on the lower-id endpoint. The
other direction is derived.**

1. **A person carries up to two parent ids, in assignment order.**
   `Person(..., List<PersonId> parents, Optional<PersonId> canonicalSpouse)`. `MAX_PARENTS = 2` is the
   whole model: two parents is the smallest number that can represent both facts a person can have,
   and there is no third-parent, adoption or guardianship concept. The order is assignment order and
   is carried explicitly, so it can never be rebuilt from a hash map's iteration. There is
   deliberately **no persisted child list**: `childrenOf` scans the creation-ordered people, and a
   reverse field would be a second copy of the same edge.

2. **A spouse pair is one canonical link on the lower id.**
   `establishSpouse(a, b)` stores `b` on `a` exactly when `a.id() < b.id()`, and the record itself
   refuses a canonical spouse whose id is not greater than its own. `spouseOf` answers `O(1)` for
   the owning endpoint and returns the stored link for the other. A person therefore has **at most
   one current spouse by construction**, not by checking a collection for conflicts: there is one
   field, and it can hold one id.

3. **The reverse direction is a derived in-memory index, rebuilt on restore and never persisted.**
   `Persons` keeps a `spouseOwnerById` map from the upper id to the lower id, built by
   `Persons.restore` from the canonical field alone. It is derived state, not a second source of
   truth: it is rebuilt from scratch on every load, nothing mutates it except the one operation that
   writes the canonical field, and it cannot disagree with what was written because it is computed
   from it. This is the first derived index in the project, and it exists because a measurement
   found a real bottleneck: answering `spouseOf` on the upper endpoint by scanning the
   creation-ordered list cost **1.88 ms at 100,000 people** — the one number in this slice that was
   a problem rather than an observation. Both figures are in
   [PERFORMANCE.md](../PERFORMANCE.md).

4. **Kinship is validated where it can be seen, in three layers.**
   `Person`'s record constructor owns the child-local invariants: not your own parent, no duplicate
   parent, no third parent, not your own spouse, and a canonical spouse id strictly greater than your
   own. `Persons` owns the cross-person ones, because it holds the identity index: both people must
   exist, and **an assignment may not create an ancestry cycle**. `SimulationData` re-validates the
   whole assembled document — every parent and spouse reference exists, no person is claimed by two
   spouse pairs, exactly one persisted link per pair, no ancestry cycle — and refuses to write a
   document that fails, so the check cannot be skipped by a future writer that bypasses the domain
   operation.

5. **Cycle protection is the smallest rule that covers what this slice can create.**
   `assignParent` walks upward from the candidate parent through stored parent ids with an explicit
   visited set and rejects the assignment when it reaches the child. A create-time cycle is therefore
   impossible. Restore does not rely on that history: it runs one iterative depth-first traversal
   over the stored edges with visiting/complete marks and rejects a file whose parent links contain a
   cycle at all, because a hand-edited or truncated file is exactly where one could exist. The
   traversal is iterative on purpose — a deep but valid lineage must not depend on the call stack —
   and it is deliberately **not** a genealogy engine: no lowest-common-ancestor queries, no
   transitive-closure cache, no descendant index.

6. **Death retains kinship, and nothing removes it.**
   `die()` carries both parents and the canonical spouse forward; a dead person may remain a parent
   or a spouse, and no operation removes a relationship. There is deliberately **no divorce, no
   estrangement and no parent removal** in V0: removal means deciding what happens to a surviving
   spouse, a shared child and the history of the pair, and no feature needs those decisions yet.

7. **Households and kinship are independent, and neither implies the other.**
   Kinship operations do not require spouses or parents and children to share a household, do not
   create, move or empty households, and do not require a home, a projection or a loaded chunk. A
   kinship operation and a household operation leave each other's state object-identical, which is
   asserted rather than implied.

8. **Persistence is schema 12, and the migration invents nothing.** `parents` is an always-written
   list (so an empty list is a stated fact, not an absence); `spouse` is written only on the
   canonical endpoint and is **absent** when there is no spouse, because absence is what one
   canonical link means. A file with neither field predates kinship and decodes as no parents and no
   spouse: parentage and marriage cannot be read off a settlement or a household, so no relationship
   may be deduced. The step from 11 to 12 therefore stamps the version and carries the payload
   forward unchanged.

9. **No framework, and no broader model.** No pregnancy, childbirth, fertility, genetics, inherited
   traits, aging, marriage ceremony, divorce, inheritance, surname, dynasty, household
   auto-creation, migration, relationship score, romance AI or social behaviour. Kinship here is
   three deliberate facts and two domain operations, and it changes nothing else about the world.

## Consequences

- **The reverse spouse lookup is O(1) and the persisted state is still one field.** The derived
  index is a cache in the strict sense: it is built from the canonical link at load, it is never
  written, and a world saved by this build decodes to exactly the same canonical links whether the
  index exists or not. Its cost is inside the measured restore (45.5 ms at 100,000 people for the
  whole load-side validation).
- **`childrenOf` stays a scan, and that is recorded rather than hidden.** 1.88 ms at 100,000 people
  was judged too slow for spouse lookup because the domain operation needs the answer on both
  endpoints; a child list is not consulted by any operation and is not on a hot path, so scanning
  creation order remains the honest single-direction shape, consistent with `householdOf` and
  `householdAtHome` ([ADR-0014](0014-households.md)).
- **Validation is linear in the world, not quadratic in the lineage.** One traversal marks each
  person at most once, so the restore check is O(people + edges), which the measurement shows:
  100,000 people validate in the same pass that builds the index.
- **A second spouse is refused, not replaced.** The error names both endpoints and what each already
  holds, because the operation does not accept a "divorce first" argument and the operator should not
  have to guess why. That is a deliberate deferral: replacing a spouse is a change of relationship
  state, and it belongs to the feature that defines what happens to the old pair.
- **Nothing about a person's other state changed.** Life state, settlement, projection epoch and the
  active flag are untouched by kinship operations, and kinship is untouched by them; the invariants
  are asserted as object identity, not as equality.
- **What would make this bigger is a feature, not a shortcut.** A birth rule, an inheritance rule, a
  divorce or widowhood transition, a family-history fact, or a person-interest rule that reads
  kinship — each is a concrete second use case, and each gets its own decision here rather than being
  anticipated now. History in particular records no kinship event: a parent assignment is ordinary
  state movement, and a fact per assignment is exactly the bug
  [ADR-0006](0006-world-history.md) exists to prevent.
  **In part (2026-09-25).** The birth rule now exists as one deliberate transaction that establishes
  both parent links ([ADR-0017](0017-birth-transaction.md)); inheritance, the relationship lifecycle
  and a history fact per assignment are still deferred, and a parent assignment on its own still
  records nothing.
