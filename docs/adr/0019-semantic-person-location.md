# ADR-0019: A person's semantic location is one closed logical reference

Date: 2026-09-26
Status: accepted

## Context

[ADR-0014](0014-households.md) deliberately stopped one step short of putting a location on a person.
It persisted the relation `person → household → home building → anchor`, but membership and a home
were separate facts: the model could not say that any particular member was currently at home.
Meanwhile person-interest V1 used the associated settlement's anchor for every person. The rule was
safe and physical-neutral, but it could not represent even the smallest distinction the existing
records could support: one person is at the settlement, another is at their household's home.

Adding x/z, a `BlockPos`, an entity UUID or a physical Y to `Person` would copy somebody else's
canonical state, make logical truth depend on the world, and give migration no honest value for the
new field. Inferring residence from membership and a household home would be worse: neither fact
says where a person is now. But leaving the model without an explicit residence state means the
adapter cannot use a person's already-recorded home as its semantic interest and placement anchor.

The smallest useful addition is a closed choice between the existing settlement association and one
existing household reference. It can be persisted honestly, resolved without world access, and used
by the existing person projection without creating a travel or scheduling framework.

## Decision

**A `Person` carries exactly one semantic location: `AT_SETTLEMENT`, or `AT_HOME(householdId)`.**
It remains a logical reference, not a physical position.

1. **Do not duplicate canonical identities.** `AT_SETTLEMENT` carries no settlement id because the
   person already owns `settlementId`. `AT_HOME` carries only a `HouseholdId`; the household alone
   owns its optional `BuildingId`, and the building alone owns its logical `WorldPosition` anchor.
   The resolved chain is `person → household → home building → anchor`.

2. **The state is a closed, immutable core value.** `PersonLocation` is a sealed pure-Java type with
   only the two variants. There is no coordinate, dimension, height, loaded flag, Minecraft type,
   entity or chunk state. Location is part of canonical `Person` state, survives death and
   materialize/dematerialize, and records no history fact. It is not travel: nothing moves a person
   on a cadence or observes entity movement back into the model.

3. **One domain operation validates a move home.** `WorldSimulation.placePersonAtHome(personId,
   householdId)` requires an existing living person, an existing household that contains that person,
   a matching settlement, an existing home building in that settlement, and a building type that may
   serve as a home. Logical construction, projection progress, chunk loadedness and physical blocks
   are irrelevant to the semantic operation. A dead person's final location is retained. Changing a
   location while a projection is active is refused until it is dematerialized.

   **That retention is unconditional, and the check is ordered before idempotence.** A dead person
   may not perform *any* placement, including one that asks for the location they already hold:
   `placePersonAtSettlement` on a dead `AT_SETTLEMENT` person and `placePersonAtHome` on a dead
   `AT_HOME` person are both refused. Whether a corpse's record may be rewritten must not be a
   function of the value being written, so the liveness test runs first and the idempotent
   no-op return is only reachable by a living person. Death itself changes nothing but liveness, so
   the retained location is the one the person died with, and it stays that way through a save and a
   reload. This was wrong in the first implementation — the idempotence test ran first, so a dead
   person asking for the location they already had was answered with success — and a dev-server run
   found it through the occupation path, which had the same defect in the same shape. Both now test
   liveness first; the fix is a reordering, not a redesign.

4. **A home in use cannot be invalidated out from under its residents.** Clearing or replacing a
   household home is refused while any member's semantic location is `AT_HOME` for that household.
   No implicit move or history fact is manufactured.

5. **Separate logical resolution from physical readiness.** `locationAnchor` resolves
   `AT_SETTLEMENT` through the settlement location and `AT_HOME` through the current person,
   household-membership, household-home and building records. It neither reads `WorldView` nor asks
   whether a chunk is loaded. The automatic `materializationAnchor` uses that same settlement anchor,
   but for a home additionally waits for completed logical construction and a projection that is
   neither partial nor conflicted. A home whose blocks have never been projected is still eligible
   at its logical anchor. The adapter alone resolves a surface height, and only from an already
   loaded, entity-ticking chunk; an unloaded, obstructed or otherwise unready location defers
   physical representation without changing the semantic location.

6. **Player interest follows the semantic anchor, not entity coordinates.** The existing bounded
   server-side interest poll uses the resolved location anchor for distance relevance, even while a
   home is not physically ready. If it is relevant and physically ready, the existing projector
   materializes at the home anchor. No new chunk query, scan, scheduler, index or physical writeback
   is introduced.

7. **Persistence is schema 15, and old residence is not guessed.** Each person has an explicit
   `location` discriminator (`at_settlement` or `at_home`); `location_household` is present only for
   `at_home`. The codec's historical default for missing location fields is `at_settlement`, so a
   schema 14 or older person receives only the association the old record already contained. Even a
   pre-existing household with a home is not evidence that an individual member was at home. The
   data boundary rejects an at-home reference to a missing household, non-member household,
   household without a home, missing building or cross-settlement chain. No coordinate or physical
   readiness is persisted.

8. **No general movement model.** There is no travel, schedule, player-position tracking, per-tick
   location update, arbitrary state editor, departure/arrival history, or generic location
   hierarchy. A future location state or transition needs its own concrete use case and versioned
   decision. The operator surface is two placement commands and nothing else — `person place
   settlement <id>` and `person place home <id> <household-id>` — because a location that no command
   and no subsystem can set would be a field no world could ever leave `at_settlement`. The commands
   call the same domain operation and add no placement of their own; there is no command to move,
   remove or edit a location as free-form state.

## Consequences

- **The model distinguishes residence without pretending to know a physical position.** An at-home
  person resolves through existing records, while a household member who was never explicitly
  located at home remains at their settlement. The home may be incomplete, unprojected, unloaded or
  obstructed without making the logical claim disappear.
- **The semantic reference survives a restart.** Schema v14 and older people migrate to
  `AT_SETTLEMENT`; schema v15 writes the closed location explicitly. The migration never infers
  residence from a household or from the physical world.
- **Materialization remains optional and bounded.** At-home interest is measured against the home
  anchor, and physical placement continues to require an already-ready chunk. A failed physical
  attempt leaves the person abstract at the same semantic location.
- **There is no measured reason to add a reverse household index.** The added resolver follows direct
  id lookups from the current person to one household and one building; it does not scan membership
  or households. The scan comparison and save/restore costs are recorded in
  [PERFORMANCE.md](../PERFORMANCE.md). No new collection or dependency is justified by the
  measurement.
- **The initial cost is explicit and recorded.** `MeasureSemanticLocationCostTest` reports direct
  semantic-location lookup, at-home resolution, relevance scans, save validation and restore at
  1,000, 10,000 and 100,000 people. It is an observation, not a target or CI threshold.
- **The location is observable where a person is observed.** `person info` reports the semantic
  location next to the household, and a placement replies with the new value and with what it does
  not contain. A state nobody can see is a state nobody can debug, and the reply is also the place
  that says the location holds no coordinates.
