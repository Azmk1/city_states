# ADR-0036: A human year is 365 days, and an age is still a subtraction

Date: 2026-09-28
Status: accepted (Roadmap II / Campaign A / A1; implemented)

## Context

[ADR-0016](0016-temporal-identity.md) gave a person an optional `birthAt`, a point on the one logical
clock, and made an age a subtraction: `Persons.lifetimeAt` returns the elapsed ticks, empty when the
birth is unknown, refused when the time asked about precedes it. It also refused, deliberately and in
writing, to say what those ticks *meant*: "there is deliberately no human-year, calendar, era, age
category or adult/child vocabulary anywhere, because that is a policy the model has not adopted." Its
own consequences section named the reason that refusal could not last: "a rule that creates people with
a real birth time, a calendar, age categories, fertility, education or mortality each get their own
decision here rather than being anticipated now."

Roadmap II / Campaign A is that decision arriving. It exists to make birth and death *rules* rather than
operator acts, and every rule it will build needs the same missing thing: an age a rule can read. A
fertility rule asks whether two people are old enough. A mortality rule asks how long somebody has
lived. Ageing, dependency and coming of age are all comparisons against an age. None of them can be
written yet, because "eight thousand seven hundred and sixty thousand ticks" is not an answer any of
them can use.

There is exactly one way to get this wrong, and it is the way that looks cheapest: let each rule define
its own constant. A fertility rule that decides a year is 300 days, a mortality rule that decides it is
360, and an operator display that decides it is 365 are three different models of how long a life is,
in one build, disagreeing silently and compounding over centuries of simulated time. What is missing is
therefore not a feature. It is **one definition, in one place, that every caller reads.**

Two smaller questions come with it, and both are answered by what is already stored rather than by
anything new. What an unknown birth means for an age (ADR-0016 already decided: permanence), and
whether a human year should be a civil calendar (no — the model has one clock, and a second way to name
a time is the failure the clock rule exists to prevent).

## Decision

**The simulation clock stays the only clock. A human day is the clock's own day, a human year is 365 of
those days, and an age is derived from a stored birth tick on demand and stored nowhere.**

1. **A human day is `SimulationTime.TICKS_PER_DAY`, reused rather than restated.** The world's day
   length is a fact about the world and already lives on the clock, where every daily subsystem already
   reads it. `HumanTime` does not define a second one, so a human day and a simulation day cannot
   drift apart; a slice that changed the day length would move both together or neither.

2. **A human year is 365 days, and it is not a calendar.** `HumanTime.DAYS_PER_YEAR = 365`,
   `TICKS_PER_YEAR = TICKS_PER_DAY × 365`. An integer, because an age must be exact and reproducible and
   a fractional age is a quantity nobody could interpret; 365 rather than an average or a rounded
   astronomical value, because the simpler number is the one that needs no rule to explain. There are
   **no** months, weeks, weekdays, seasons, leap rules, named dates, eras or time zones, and none is
   contemplated: a civil calendar would be a second way to say when something happened. The measured
   consequence is stated rather than hidden — this year does not track the solar year over centuries —
   and nothing in the model can observe that, because nothing reads a season, a solstice or a position
   in an orbit. An era that ever needs an astronomical year owns the leap rule, and it changes no
   persisted record, because nothing derived here is stored.

3. **An age is completed days and completed years, derived on demand.** `HumanTime.ageIn(elapsedTicks)`
   floors both: a partial day is not a day and a partial year is not a year. The boundaries are exact —
   one tick before the first birthday is `0` years, the instant of it is `1`, and both are answered
   rather than rounded. Days and years are both carried, as `HumanTime.Age(days, years)`, because
   whether a person is a few days old or nearly a year old is a distinction any life rule will need, and
   a bare year count would throw it away and make every caller ask for the ticks again.

4. **`Age` refuses to exist in a shape that describes no duration.** `years` must be exactly the whole
   years in `days`, and neither may be negative, so an `Age` assembled by a mistaken caller cannot
   claim four years for ten days. A negative elapsed time is refused at the conversion for the same
   reason: it would otherwise become an age that reads as plausible.

5. **An unknown birth has no age, and it is never zero.** `Persons.ageAt` returns empty when `birthAt`
   is, permanently and for the same reason ADR-0016 gave: no world start, settlement founding or
   creation tick is a birth. The API makes the distinction structural rather than documentary — the
   answer is `Optional<Age>`, so `Optional.empty()` and `Optional.of(Age(0, 0))` are different values a
   caller cannot accidentally collapse, and the operator line prints `unknown` rather than `0`.

6. **A time before a known birth is refused, through every entry point.** The refusal is ADR-0016's
   rule and its implementation is reused, not restated: `Persons.ageAt` derives from `lifetimeAt`, which
   compares before it subtracts and throws `IllegalArgumentException` rather than answering with a
   negative age. A lifetime at an impossible time is not a fact about anybody, and neither is an age
   built from one.

7. **There is no aging subsystem, and this is a design commitment rather than an omission.** Nothing
   ticks people, no cadence makes anybody older, no birthday is queued and no age is cached. A person
   becomes older because the clock moved; the query is a lookup and a division and costs the same at
   one identity as at a million. Time passing executes no per-person work at all, and the properties
   that could break that are the ones `HumanTimeTest` and `TemporalIdentityTest` assert: advancing across
   year *and* day boundaries replaces no person record, every record is still the *same object*, and a
   birthday records no historical fact.

8. **The conversion lives in the person domain, not on the clock.** `HumanTime` is in
   `com.citystates.simulation.person`, beside the `birthAt` it reads. The world's day length already
   belongs to the clock because it is a fact about the world; the human year is not — it is a unit of
   account for a life, so it belongs to the domain that has lives. Ownership is recorded in
   [OWNERSHIP.md](../OWNERSHIP.md).

9. **Nothing is persisted, and the schema does not move.** `birthAt` and the clock already contain the
   information, so current age, days lived and years lived are all derivable and none is written. A
   world saved before this decision loads and reports identical ages, because the interpretation was
   never in the file.

10. **No policy is decided here, only time.** This record defines an age; it does not say what any age
    means. Infancy, childhood, adolescence, adulthood, elderhood, dependency, reproductive age, working
    age, maturity, retirement and age-based mortality are all deliberately absent and belong to the
    slices that need them — chiefly `Roadmap II / Campaign A` A2, whose subject is exactly that. The
    same applies to an "age at death" convenience: a dead person's lifetime at any past tick is already
    answerable from their preserved birth time, and **the tick somebody died at is not on the person** —
    it is in the `PersonDied` fact, where the death transaction recorded it — so an "age at death" is a
    second query shape over state that already exists rather than a missing field, and no death field,
    age field or duration is added to make that shape convenient.

11. **The operator surface shows it.** `person info` keeps printing the stored tick and the elapsed
    ticks — what the model actually holds — and now prints the derived age beside them. Ticks stay
    visible because an operator debugging a birth tick needs the number the file contains; the age is
    what a person would say.

## Consequences

- **Every life rule from here reads one definition.** A fertility threshold, a mortality curve, a
  dependency rule and an operator display all mean the same thing by "a year", and changing that meaning
  is one edit in one file rather than an audit of every rule.
- **Ageing remains free at any population size, and the argument is unchanged.** The measurement that
  established it is the existing one — advancing 100,000 people through 4,000 ticks does no per-person
  work ([PERFORMANCE.md](../PERFORMANCE.md#measured-temporal-identity-is-one-subtraction)) — and this
  slice adds two integer divisions to a query path already measured in tens of nanoseconds. No new
  measurement was taken, because the shape it would measure is the shape that was already measured, and
  a benchmark of a division would be noise presented as evidence.
- **A runtime future birth is characterized, not repaired.** A file cannot contain a known birth later
  than the tick it was written at: the load path refuses it (ADR-0016 §5). At runtime the only way to
  build one is `Persons.create` / `createBorn` with a caller-supplied time, which are record-construction
  seams that deliberately know nothing about the clock; every production path that creates a birth uses
  the current time (`WorldSimulation.birthPerson`). The query refuses a time before a birth, and the operator
  display reports a future birth as the contradiction it is rather than as a negative age. That is the
  whole of the exposure, it is not reachable from gameplay, and A1 does not add a validation for it: a
  storage layer that knew the clock would be the real defect.
- **The interpretation can still change without a migration.** Elapsed ticks are canonical, so a
  different year length, an age band or a civil calendar would be a change to this file's constants and
  to nothing that is stored. That is what ADR-0016 bought by storing a tick rather than a duration.
- **What would make this bigger is a feature, not a shortcut.** Life stages and their thresholds (A2),
  fertility (A4) and mortality (A5) each get their own decision, and the number each one needs — an age
  in days and years — now exists to be read.
