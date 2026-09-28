# ADR-0022: A settlement owns a resource ledger of integral quantities

Date: 2026-09-26
Status: accepted

## Context

The model has people, households, buildings, occupations, a daily routine, and a settlement
population that moves once a day towards a subsistence capacity which drifts. It has no account of
anything a settlement *holds*. That is not yet a bug — nothing consumes a resource and nothing
produces one — but it means the first system to need a stockpile has nowhere to put it, and the two
places it could go are both wrong:

- **A chest.** A resource then lives in a container, which lives in a chunk, which is loaded or not
  according to where a player is standing. Logical progression would depend on render distance, and
  `WorldView.isChunkLoaded` would stop being a question the simulation declines to ask
  ([ADR-0002](0002-module-boundaries.md); the law itself is [AGENTS.md §Relationship to the
  Minecraft world](../../AGENTS.md#relationship-to-the-minecraft-world)).
- **The settlement record**, which is where it belongs and has never been tried.

This ADR is the smallest slice that settles the question without settling any of the ones that
follow. It proves one thing: a settlement can own a persistent logical quantity, move it through
domain operations, read it back after a reload, and do all of that with every chunk in the world
unloaded and no entity in existence. It deliberately does not decide what a resource is, where one
comes from, or what it is for.

The design questions that had to be answered, because the feature is only as small as its answers:

1. What is the quantity — a number, and of what?
2. Where does the ledger live, and who may write it?
3. What does a ledger do when the arithmetic does not fit, or when there is not enough?
4. What happens to a settlement that predates the ledger?
5. How does a ledger coexist with subsistence capacity, which is also a number about a settlement?
6. What does this cost at 100,000 settlements, and is the existing per-record commit usable?
7. Which history facts does a ledger record?

## Decision

**1. A quantity is a `long` of whole logical units, and never a fraction.**

`ResourceLedger` is an immutable map from a closed `ResourceKind` to a `long`. Nothing in the model
divides a resource, and a fraction would import three questions nobody has asked: a scale, a
rounding rule, and a way for two settlements to hold "nearly" the same amount. `0.5` food is a
question about kilograms, and this model has no kilograms. Floating-point economics are not a
smaller version of this feature; they are a different one.

**2. The vocabulary is two kinds, which is a proof rather than a taxonomy.**

`ResourceKind` is `FOOD` and `TIMBER`. One kind would demonstrate the claim with a single number;
the second exists so that "a settlement's resources" is a *set* — so two kinds are credited
independently, so the ordered answer to "what does it hold" is not one column, and so restoring a
file cannot silently merge two quantities. A third would be a commodity list nobody has earned: what
a place can produce depends on buildings, terrain and labour that do not exist yet.

The enum is the extension point and it is deliberately a *closed* one. A kind is an identity, never
an item: there is no stack size, no quality, no durability, no container and no Minecraft identifier
in it. Adding those would turn this into an item system wearing a settlement's name, which is a
different feature with different rules and a different answer to "where does the truth live".

**3. The ledger belongs to the logical `Settlement`, as a trailing record component.**

`Settlement` gains `ResourceLedger resources`. The settlement is the only thing in the model that
owns things, it is allocated an id by the core, and it exists with no chunk, no entity and no
physical presence whatsoever — so putting a stockpile on it is what makes chunk-independence
structural rather than a promise. A world's people live in a settlement; a settlement's resources
live in the settlement.

The component is written only by the ledger's own arithmetic. `withResourceLedger` is
package-private like `withPopulation` and `withSubsistenceCapacity`, and `Settlements.creditResource`
and `Settlements.debitResource` are the only paths to it. There is no public setter and no
"set a settlement's food to 5000" operation, so no quantity in the world is ever reachable except as
the sum of movements that somebody asked for. `WorldSimulation` exposes `resourceQuantity`,
`creditResource` and `debitResource`; the operators go through it, like every other command
([ADR-0008](0008-admin-commands.md)).

**4. The arithmetic is total, and it refuses rather than clamps.**

Four rules, each of which exists to make a wrong number impossible rather than merely unlikely:

- **A negative quantity is not representable.** The constructor refuses it, so no operation can
  produce one and none has to defend against one.
- **A credit is `Math.addExact`.** A quantity that would pass `Long.MAX_VALUE` is an error — not a
  wrap, not a saturation, and not a silently smaller number.
- **A debit larger than the quantity held is refused.** Not clamped to zero, not partially filled.
  A settlement that silently spends what it does not have is the one accounting bug worth designing
  the type against, and the refusal is more useful than a wrong answer.
- **Zero is valid, and a movement of zero or less is not a movement.** A quantity of nothing is a
  state; adding or removing nothing is a no-op an operator has mistyped. Spending *exactly* what is
  held is legal and leaves a zero, which is a state that can be read rather than inferred.

Every one of those refusals is decided by the ledger *before* the settlement record is replaced, so a
refused operation leaves the world byte for byte as it was. This is the whole of the atomicity
claim, and it is structural rather than transactional: there is no rollback because there is nothing
to roll back. A missing settlement is refused too, and `resourceQuantity` — a question, not an
operation — answers zero for one, because a report about a stale id must not crash while no
operation can be tricked by that answer into writing.

**5. Enumeration is the vocabulary's order, and never the write order.**

`ResourceLedger.entries()` walks `ResourceKind.values()`, so a ledger credited timber first and food
second reports food first, and a restored ledger reports the same list as a fresh one. The stored
map is keyed by an enum and is never iterated for anything that reaches a result, so no hash order
can leak into a save file or a report ([AGENTS.md §Determinism](../../AGENTS.md#determinism)). Two ledgers
holding the same amounts compare equal whatever order they were built in, and a ledger that recorded
a zero equals one that recorded nothing — otherwise a save/reload round trip would look like a
change every time a settlement was emptied.

**6. Persistence is schema 18, and a legacy settlement is given an empty ledger.**

`Settlement` gains a `resources` field, always written and tolerated as absent, holding a list of
`{kind, quantity}` entries. A file without it can only ever have meant "this settlement held
nothing", which is the same family of reading as an absent people list or an absent household list
and emphatically *not* the same family as an absent population (see decision 7). The list is a list
rather than a map on purpose: a map would have to pick an iteration order to write, which is exactly
what `entries()` refuses to depend on, and it would make a duplicate kind structurally impossible, so
the encoding would never exercise the rule that a duplicate is rejected.

Four encodings are refused rather than absorbed, all of them making the file unreadable so the
loader leaves it alone: an unknown resource name (substituting food for grain would be a world
quietly lying about its own stocks), a negative quantity, a kind stated twice (ten food and then
five food is not a file with an ordering problem — it is a file whose meaning is not knowable), and
anything the ledger's constructor refuses.

**7. Nothing is inferred for a settlement that predates the ledger.**

A legacy settlement is given `ResourceLedger.EMPTY` and nothing else. This is the whole migration
step, and the list of things deliberately *not* consulted is the point: not its population, not its
subsistence capacity, not its buildings, not its people's occupations, not its age, not the tick it
was founded at, not a hash of its contents.

The reasoning is the same one that governs every other absence in this schema
([ADR-0006](0006-world-history.md), [ADR-0016](0016-temporal-identity.md)): a stockpile is a count
that somebody took, and knowledge that a count was *possible* is not a count. A settlement of 137
people with capacity 200 and a finished hall has food in it in the same way a river has water in it
— certainly, and in no quantity this model can honestly state. The honest reading of a file that
records no resources is that the settlement holds none *now*, and that is a statement about the
present rather than a claim that it never had any.

**8. Subsistence capacity is a different number, and the two are not reconciled.**

This is the most important thing to write down, because the two look related and are not:

| | Subsistence capacity ([ADR-0009](0009-subsistence-capacity.md)) | Resource ledger |
| --- | --- | --- |
| Question | How many people can these conditions sustain? | How much of each kind is held? |
| Shape | One `long` per settlement, bounded 0..500 | A set of quantities per settlement |
| Who writes it | `SubsistenceDriftSubsystem`, on a coarse cadence, clamped to bounds | An operator or a later resource system, by exact amounts |
| What it affects | Population moves one person per day towards it | Nothing yet |
| Unit | People | Whole logical units of an unnamed commodity |

Capacity is an *abstract limit on a rate of support* — a placeholder for climate, terrain and
agriculture, drifting because conditions change. A ledger is an *account of stock*. They will meet:
a city's growth should eventually depend on what it has actually harvested, and capacity will
probably turn out to be a function of more than a number. That reconciliation is **Food / Subsistence
V1**, and it is a different decision with a different argument, made by somebody who has a production
system in hand.

Until then, **population growth does not depend on `FOOD`**. A settlement with a million food and one
with none grow at exactly the same rate, and a settlement's food is spent by nothing. This is not an
oversight to be tidied up later; it is the state the two decisions leave the world in, and
`ResourceAccountingTest.populationGrowthDoesNotDependOnFood` pins it so that a later change to it has
to be a deliberate one that also revisits this ADR.

**9. The commit is the existing copy-on-write rebuild, and the measurement is reported rather than
optimised.**

Replacing one settlement rebuilds the two immutable snapshots, O(n) in the number of settlements.
That is the shape every single-record change in this model already has — `Persons` pays it for every
placement, occupation and death — and this slice did not make it worse. It is reported in
[PERFORMANCE.md](../PERFORMANCE.md) at 1,000, 10,000 and 100,000 settlements, together with the
consequence: a whole-world accounting pass through the per-record path is quadratic, measured at
31 seconds for 10,000 settlements.

That quadratic pass is **not** fixed here, deliberately. Nothing in this slice sweeps settlements: a
credit or a debit is one request against one place, and a single credit at 100,000 settlements is
27 ms. The fix for a sweep is not new — it is the pattern `applySubsistenceDrift` uses, rebuilding the
snapshots once for the whole pass (`applyDailyPopulationStep`, which shared it, was retired in E4.3;
see [ADR-0035](0035-demographic-authority.md)) — and it will be
written when a workload that needs it exists, against the measurement in this ADR rather than in
advance of it. Adding a batch API with no caller but a benchmark is the speculative infrastructure
[AGENTS.md](../../AGENTS.md) warns about, and it would be a second way to move resources long before
there were two callers who disagreed about how.

**10. A ledger movement records no history fact.**

Crediting and debiting are accounting movements, like a population update or a construction
completion. A fact per credit would make the history a ledger log, which is exactly what
[ADR-0006](0006-world-history.md) says history is not for. History means "this was recorded as
significant", and no resource movement has yet earned that.

## What is deliberately not here

Production, worker productivity, food consumption, household inventories, starvation, storage
buildings, spoilage, market prices, trade, transport, resource quality, crafting, equipment, taxes,
wealth, currency, and physical item reconciliation. None of them has a rule in this model, and this
ADR adds the store none of them would have had. It adds no subsystem, so a tick costs nothing and no
settlement is visited merely because it exists.

## Consequences

- A later production system has a canonical store to write to, and a consumption system has one to
  spend from, without either of them needing a chunk, a container or a Minecraft item.
- A Minecraft inventory may later *project* onto a ledger quantity, and the ledger remains the
  source of truth. That direction is stated here so the first inventory integration does not quietly
  reverse it.
- Reconciliation with subsistence capacity is deferred and named, and the two numbers are visibly
  different in `/citystates resource info`.
- The `Settlement` record grew by one component and `SimulationData.CURRENT_VERSION` is now 18. Any
  build that decodes a settlement must supply the new component; the compatibility constructor takes
  the empty ledger, which is the only defensible default.
