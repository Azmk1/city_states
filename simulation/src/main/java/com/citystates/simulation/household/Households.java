package com.citystates.simulation.household;

import com.citystates.simulation.building.BuildingId;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.settlement.SettlementId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The world's households: deterministic creation, lookup, enumeration, membership and residence.
 *
 * <p>One concrete collection for one domain object, not a repository or an index. Households are
 * state, not systems: nothing here ticks, nothing here reads the world, and a household's existence
 * depends on no chunk, entity or block. The ordered list is carried explicitly and is never rebuilt
 * from a hash map's value order, so a household enumerates the same way in every process.
 *
 * <p><b>What this class decides, and what it cannot.</b> It owns the invariants that are about the
 * collection itself: a household's members are distinct, a person is in at most one household, and a
 * building is the home of at most one household. It cannot decide whether a person or a building
 * exists, whether they belong to the household's settlement, or whether a building may serve as a
 * home at all — those are facts about the rest of the world, and they belong to
 * {@link com.citystates.simulation.WorldSimulation}, which is the only thing that can see people,
 * buildings and households at once. Every mutation here is additive or a replacement of one field;
 * nothing removes a person from a household, because V0 has no reason to and inventing that
 * transition would mean deciding what happens to a home and to the record of who lived where.
 *
 * <p><b>Reverse lookups are derived.</b> Membership and home remain canonically stored on ordered
 * household records. Private maps rebuilt atomically beside the list are derived lookup indexes only;
 * they are never persisted and can be discarded and reconstructed from the records on restore.
 *
 * <p><b>Not thread-safe</b>, like the rest of the simulation, and only ever called from the server
 * thread.
 */
public final class Households {

    private Map<HouseholdId, Household> byId;
    private Map<PersonId, HouseholdId> householdOfMember;
    private List<Household> ordered;
    private long nextId;

    private Households(Map<HouseholdId, Household> byId, Map<PersonId, HouseholdId> householdOfMember,
            List<Household> ordered, long nextId) {
        this.byId = byId;
        this.householdOfMember = householdOfMember;
        this.ordered = ordered;
        this.nextId = nextId;
    }

    /** A world with no households yet. */
    public static Households empty() {
        return new Households(Map.of(), Map.of(), List.of(), 1L);
    }

    /**
     * Rebuilds households from persisted data — the load path.
     *
     * <p>Enumeration order is the given, persisted creation order. Duplicate household ids, people
     * claimed by two households and buildings claimed as two homes are rejected rather than
     * silently shadowed. References to the people and buildings themselves, and their settlement
     * ownership, are checked by {@code SimulationData}, which can see every persisted list.
     * Nothing here invents a household for a world that had none, which is what lets a save written
     * before households existed load with an empty list rather than a fabricated history of who
     * lived with whom.
     */
    public static Households restore(List<Household> households) {
        Objects.requireNonNull(households, "households");
        Map<HouseholdId, Household> restoredById = new LinkedHashMap<>();
        List<Household> restoredInOrder = new ArrayList<>(households.size());
        Map<PersonId, HouseholdId> memberOf = new HashMap<>();
        Map<BuildingId, HouseholdId> homeOf = new HashMap<>();
        long highestId = 0L;
        for (Household household : households) {
            Objects.requireNonNull(household, "household");
            Household previous = restoredById.putIfAbsent(household.id(), household);
            if (previous != null) {
                throw new IllegalArgumentException("duplicate household id: " + household.id().value()
                        + " (already held by a household of settlement "
                        + previous.settlementId().value() + ")");
            }
            for (PersonId member : household.members()) {
                HouseholdId previousHousehold = memberOf.putIfAbsent(member, household.id());
                if (previousHousehold != null) {
                    throw new IllegalArgumentException("person " + member.value()
                            + " is a member of household " + previousHousehold.value()
                            + " and of household " + household.id().value());
                }
            }
            household.home().ifPresent(home -> {
                HouseholdId previousHousehold = homeOf.putIfAbsent(home, household.id());
                if (previousHousehold != null) {
                    throw new IllegalArgumentException("building " + home.value()
                            + " is the home of household " + previousHousehold.value()
                            + " and of household " + household.id().value());
                }
            });
            restoredInOrder.add(household);
            highestId = Math.max(highestId, household.id().value());
        }
        return new Households(immutableSnapshot(restoredById), Map.copyOf(memberOf),
                List.copyOf(restoredInOrder), highestId + 1L);
    }

    /**
     * Creates one empty household owned by the given settlement, allocating its id.
     *
     * <p>A household exists from this moment and is immediately persistent, with no members and no
     * home. It reads nothing and needs nothing: whether the settlement exists is the caller's
     * question, and {@code WorldSimulation} is the caller that asks it.
     */
    public Household create(SettlementId settlementId) {
        Objects.requireNonNull(settlementId, "settlementId");
        Household household = Household.empty(HouseholdId.of(nextId), settlementId);
        Map<HouseholdId, Household> updatedById = new LinkedHashMap<>(byId);
        updatedById.put(household.id(), household);
        List<Household> updatedInOrder = new ArrayList<>(ordered.size() + 1);
        updatedInOrder.addAll(ordered);
        updatedInOrder.add(household);

        this.byId = immutableSnapshot(updatedById);
        this.ordered = List.copyOf(updatedInOrder);
        this.nextId = household.id().value() + 1L;
        return household;
    }

    /**
     * Creates a whole run of households in one commit, allocating their ids in the order given.
     *
     * <p><b>Why this exists, and it is not speed.</b> The founding transaction creates the households
     * a population begins in, and it has to be able to say that the whole of that either happens or
     * does not. A loop of {@link #create} cannot say that: each call is individually atomic, so a
     * later refusal would leave the households created before it already published, and a founding
     * plan that had named a settlement which did not exist would leave a world with some of its
     * initial households in it ({@code docs/adr/0047-batched-founding-commit.md}).
     *
     * <p>It is not built for speed and does not claim to be fast. A6.1 measured household creation
     * at founder scales and found it cheap; this method exists because <b>all-or-nothing
     * correctness</b> needs it, and the two are different questions that happen to share a method.
     *
     * <p><b>Whole-call atomic, and identity allocation is part of that.</b> Every element is checked
     * before either snapshot is touched, so a list containing a null consumes no identity and
     * creates no household. Ids are contiguous from the previous next id in the order the
     * settlements were given, which is the same {@code max(existing) + 1} law every other identity
     * follows.
     *
     * <p><b>It creates households and nothing else</b>: no members, no home, no food security beyond
     * the empty state, and no history fact. Membership is {@link #addMembers}, which is a second
     * commit because a founding plan's two halves are decided independently and either may be empty
     * — a population may be founded with no households at all.
     *
     * @param settlementIds the owning settlement of each household, in id-allocation order
     * @return the created households, in that same order
     * @throws NullPointerException if the list or any settlement id is null. Nothing is created.
     */
    public List<Household> createBatch(List<SettlementId> settlementIds) {
        Objects.requireNonNull(settlementIds, "settlementIds");
        if (settlementIds.isEmpty()) {
            return List.of();
        }

        // Every record built first, touching no snapshot.
        List<Household> created = new ArrayList<>(settlementIds.size());
        long id = nextId;
        for (SettlementId settlementId : settlementIds) {
            Objects.requireNonNull(settlementId, "settlementId");
            created.add(Household.empty(HouseholdId.of(id), settlementId));
            id++;
        }

        Map<HouseholdId, Household> updatedById = new LinkedHashMap<>(byId.size() + created.size());
        updatedById.putAll(byId);
        List<Household> updatedInOrder = new ArrayList<>(ordered.size() + created.size());
        updatedInOrder.addAll(ordered);
        for (Household household : created) {
            updatedById.put(household.id(), household);
            updatedInOrder.add(household);
        }

        this.byId = immutableSnapshot(updatedById);
        this.ordered = List.copyOf(updatedInOrder);
        this.nextId = created.get(created.size() - 1).id().value() + 1L;
        return List.copyOf(created);
    }

    public Optional<Household> find(HouseholdId id) {
        Objects.requireNonNull(id, "id");
        return Optional.ofNullable(byId.get(id));
    }

    /** All households, in creation order. Immutable and safe to hold across later creations. */
    public List<Household> all() {
        return ordered;
    }

    /** The ids of all households, in creation order. */
    public List<HouseholdId> ids() {
        List<HouseholdId> ids = new ArrayList<>(ordered.size());
        for (Household household : ordered) {
            ids.add(household.id());
        }
        return List.copyOf(ids);
    }

    public int size() {
        return ordered.size();
    }

    public boolean isEmpty() {
        return ordered.isEmpty();
    }

    /**
     * Adds one existing person to a household, at the end of its member list.
     *
     * <p>Rejected, and nothing changes, if the household is unknown, if the person is already in this
     * household, or if the person is in another one. The last is the invariant that keeps membership
     * a single fact rather than two disagreeing ones, and it is enforced here because this class is
     * the only thing that can see every household.
     *
     * <p>Whether the person exists and lives in the household's settlement is the caller's question;
     * see {@link com.citystates.simulation.WorldSimulation#addHouseholdMember}.
     *
     * @throws IllegalArgumentException if the household is unknown or the person is already a member
     *     of a household
     */
    public Household addMember(HouseholdId id, PersonId member) {
        Objects.requireNonNull(member, "member");
        Household household = require(id);
        Optional<Household> existing = householdOf(member);
        if (existing.isPresent()) {
            Household other = existing.orElseThrow();
            if (other.id().equals(household.id())) {
                throw new IllegalArgumentException("household " + household.id().value()
                        + " already has person " + member.value() + " as a member");
            }
            throw new IllegalArgumentException("person " + member.value()
                    + " already belongs to household " + other.id().value());
        }
        return replace(household.withMember(member));
    }

    /**
     * One household's most recent completed daily food allocation, recorded now.
     *
     * <p>The single-record path, kept for an operator or a test that cares about one household. It
     * is per-operation atomic: a refusal changes that household and nothing else.
     *
     * <p>The daily pass does <b>not</b> use this — see
     * {@link #recordDailyFoodResults(List)} and the measurement that decided it.
     */
    public Household recordDailyFoodResult(DailyFoodResult result) {
        Objects.requireNonNull(result, "result");
        Household household = require(result.householdId());
        return replace(household.withFoodSecurity(
                household.foodSecurity().afterDay(result.demand(), result.allocated())));
    }

    /**
     * Records the most recent completed daily food allocation of many households at once, rebuilding
     * every snapshot exactly once.
     *
     * <p>This exists because of a measurement, not a hunch. The daily allocation pass writes a result
     * for <i>every</i> household in the world, and a loop of {@link #recordDailyFoodResult} rebuilds the
     * whole collection — both the ordered list and the member index — once per household, which is the
     * copy-on-write quadratic that {@code Settlements} already pays for in resource changes and that
     * this method removes from a second collection. Numbers in {@code docs/PERFORMANCE.md}.
     *
     * <p><b>Whole-event atomic.</b> Every result is validated and every new record is built before
     * either snapshot is replaced, so a refusal — an unknown household, a negative demand, an
     * allocation above the demand, a streak that would not fit a {@code long} — leaves <i>every</i>
     * household exactly as it was rather than the ones earlier in the list having been updated. That
     * matters here more than in most places, because the caller commits a settlement's food debit and
     * these records as one daily event, and half a world having eaten yesterday is not a world the
     * model can describe.
     *
     * <p>A household listed twice is refused, since two results for one household would apply the
     * streak rule twice and invent a shortage day nobody allocated.
     *
     * @throws IllegalArgumentException if any result is refused. Nothing is mutated.
     * @throws ArithmeticException if any streak would not fit a {@code long}. Nothing is mutated.
     */
    public void recordDailyFoodResults(List<DailyFoodResult> results) {
        Objects.requireNonNull(results, "results");
        if (results.isEmpty()) {
            return;
        }

        // Build every new record first, touching no snapshot. A refusal throws out of here with byId,
        // ordered and the member index all still pointing at the pre-batch state.
        Set<HouseholdId> named = new HashSet<>();
        Map<HouseholdId, Household> updated = new LinkedHashMap<>();
        for (DailyFoodResult result : results) {
            Objects.requireNonNull(result, "result");
            if (!named.add(result.householdId())) {
                throw new IllegalArgumentException("household " + result.householdId().value()
                        + " has two daily food results in one batch");
            }
            Household household = require(result.householdId());
            updated.put(household.id(), household.withFoodSecurity(
                    household.foodSecurity().afterDay(result.demand(), result.allocated())));
        }

        // Every result succeeded, so one rebuild carries them all. The ordered list is walked and only
        // the named ids are replaced, so untouched households keep their identity and the creation
        // order is neither rebuilt from the index nor disturbed.
        Map<HouseholdId, Household> updatedById = new LinkedHashMap<>(byId);
        updatedById.putAll(updated);
        List<Household> updatedInOrder = new ArrayList<>(ordered.size());
        for (Household existing : ordered) {
            Household replacement = updated.get(existing.id());
            updatedInOrder.add(replacement == null ? existing : replacement);
        }
        this.byId = immutableSnapshot(updatedById);
        this.ordered = List.copyOf(updatedInOrder);
        this.householdOfMember = membershipIndex(updatedInOrder);
    }

    /**
     * Adds many members across many households at once, rebuilding every snapshot exactly once.
     *
     * <p>This exists for the same reason {@link #recordDailyFoodResults} does. A birth adds one
     * member through {@link #addMember}, and {@link #replace} rebuilds the ordered list <b>and the
     * whole member index</b> — so a window of <i>k</i> births into <i>k</i> households copies a
     * structure the size of the world's membership <i>k</i> times. This method takes the members
     * already grouped by the household they are joining, builds each affected household's
     * <b>final</b> record, and replaces the three snapshots once
     * ({@code docs/adr/0042-batched-canonical-birth.md}).
     *
     * <p><b>Whole-call atomic.</b> Every household is required and every member is checked for
     * exclusivity before any snapshot is replaced, so a refusal leaves <i>every</i> household exactly
     * as it was rather than the ones earlier in the list having been updated. That matters more here
     * than in most places, because the caller is mid-commit: a newborn in no household is not a state
     * the world can describe.
     *
     * <p><b>Member order is the existing contract, unchanged.</b> A household's members stay in the
     * order they joined, and a batch appends in the order given, so batching a window produces the
     * same ordered list the same sequence of {@code addMember} calls would have.
     *
     * @param membersByHousehold the members joining each household, in join order
     * @throws IllegalArgumentException if a household is unknown, or a member already belongs to one
     */
    public void addMembers(Map<HouseholdId, List<PersonId>> membersByHousehold) {
        Objects.requireNonNull(membersByHousehold, "membersByHousehold");
        if (membersByHousehold.isEmpty()) {
            return;
        }

        // Build every affected household's final record first, touching no snapshot.
        Map<HouseholdId, Household> updated = new LinkedHashMap<>();
        for (Map.Entry<HouseholdId, List<PersonId>> entry : membersByHousehold.entrySet()) {
            HouseholdId householdId = Objects.requireNonNull(entry.getKey(), "householdId");
            Household household = require(householdId);
            Household grown = household;
            for (PersonId member : Objects.requireNonNull(entry.getValue(), "members")) {
                Objects.requireNonNull(member, "member");
                Optional<Household> existing = householdOf(member);
                if (existing.isPresent()) {
                    Household other = existing.orElseThrow();
                    throw new IllegalArgumentException(other.id().equals(householdId)
                            ? "household " + householdId.value() + " already has person "
                                    + member.value() + " as a member"
                            : "person " + member.value() + " already belongs to household "
                                    + other.id().value());
                }
                grown = grown.withMember(member);
            }
            updated.put(householdId, grown);
        }

        // Every member succeeded, so one rebuild carries them all. The member index is rebuilt from
        // the updated records rather than patched, so it cannot drift from the lists it summarises.
        Map<HouseholdId, Household> updatedById = new LinkedHashMap<>(byId);
        updatedById.putAll(updated);
        List<Household> updatedInOrder = new ArrayList<>(ordered.size());
        for (Household existing : ordered) {
            Household replacement = updated.get(existing.id());
            updatedInOrder.add(replacement == null ? existing : replacement);
        }
        this.byId = immutableSnapshot(updatedById);
        this.ordered = List.copyOf(updatedInOrder);
        this.householdOfMember = membershipIndex(updatedInOrder);
    }

    /**
     * One household's completed daily food allocation: what it asked for and what it received.
     *
     * <p>A record rather than four loose arguments because a batch is a list of these and each one has
     * to say unambiguously which household it means. It carries the day's <i>result</i>, not a
     * {@link FoodSecurity}: the streak belongs to the household and is derived here from what the
     * household already recorded, so no caller can set one.
     */
    public record DailyFoodResult(HouseholdId householdId, long demand, long allocated) {

        public DailyFoodResult {
            Objects.requireNonNull(householdId, "householdId");
        }
    }

    /**
     * Makes a building this household's home, replacing any home it already had.
     *
     * <p>Idempotent: assigning the home it already has changes nothing. Rejected, and nothing
     * changes, if the household or the building id is unknown here, or if another household already
     * lives there — in V0 one building is one home, and two households claiming the same building is
     * a disagreement the model has no way to resolve.
     *
     * <p>Whether the building exists, belongs to the same settlement and may serve as a home at all
     * is the caller's question; see
     * {@link com.citystates.simulation.WorldSimulation#assignHouseholdHome}.
     */
    public Household assignHome(HouseholdId id, BuildingId building) {
        Objects.requireNonNull(building, "building");
        Household household = require(id);
        Optional<Household> occupant = householdAtHome(building);
        if (occupant.isPresent() && !occupant.orElseThrow().id().equals(household.id())) {
            throw new IllegalArgumentException("building " + building.value()
                    + " is already the home of household " + occupant.orElseThrow().id().value());
        }
        if (household.home().filter(building::equals).isPresent()) {
            // Already living there. Handing back the same record keeps a repeated command from
            // looking like a change, which is what lets a caller skip a save.
            return household;
        }
        return replace(household.withHome(building));
    }

    /**
     * Removes this household's home, leaving the building alone.
     *
     * <p>Idempotent: clearing a home that is not set changes nothing. The building is not touched in
     * any way — it is a logical building that keeps existing with or without residents, and its
     * projection is not involved.
     */
    public Household clearHome(HouseholdId id) {
        Household household = require(id);
        if (!household.hasHome()) {
            return household;
        }
        return replace(household.withoutHome());
    }

    /**
     * The household this person belongs to, if any.
     *
     * <p>The household's own member list stays the canonical statement of who lives together; this
     * answers from a lookup index over exactly that list rather than by scanning households, and the
     * index is rebuilt from the members in the same commit that changes them, so the two cannot
     * disagree. It is not a second copy of the relationship: it holds a person's household id and
     * nothing else, and it exists because the daily work routine asks this question once per person
     * per phase boundary, which is the first thing in the model to need the answer in a loop.
     * Before that this was a linear scan whose cost nobody had a reason to notice — see
     * {@code docs/PERFORMANCE.md} for the measurement that changed it.
     */
    public Optional<Household> householdOf(PersonId member) {
        Objects.requireNonNull(member, "member");
        HouseholdId owner = householdOfMember.get(member);
        return owner == null ? Optional.empty() : find(owner);
    }

    /**
     * The household that lives in this building, if any — derived by scanning, never stored.
     *
     * <p>This is the residence relation read backwards, and it is the whole of V0's answer to "who
     * lives here". A building with no household is not a home; a household with no building has no
     * home.
     */
    public Optional<Household> householdAtHome(BuildingId building) {
        Objects.requireNonNull(building, "building");
        for (Household household : ordered) {
            if (household.home().filter(building::equals).isPresent()) {
                return Optional.of(household);
            }
        }
        return Optional.empty();
    }

    /** Preserve insertion order in the lookup snapshot as well as in the enumeration. */
    private static Map<HouseholdId, Household> immutableSnapshot(Map<HouseholdId, Household> source) {
        return Collections.unmodifiableMap(new LinkedHashMap<>(source));
    }

    private Household require(HouseholdId id) {
        return find(id).orElseThrow(
                () -> new IllegalArgumentException("no household with id " + id.value()));
    }

    /**
     * Replaces one household in all canonical and derived snapshots exactly once.
     *
     * <p>Copy-on-write, in the same shape as the world's other collections: lookup maps keep their
     * derived order and the creation-ordered list never changes order.
     */
    private Household replace(Household household) {
        Map<HouseholdId, Household> updatedById = new LinkedHashMap<>(byId);
        updatedById.put(household.id(), household);
        List<Household> updatedInOrder = new ArrayList<>(ordered.size());
        for (Household existing : ordered) {
            updatedInOrder.add(existing.id().equals(household.id()) ? household : existing);
        }
        this.byId = immutableSnapshot(updatedById);
        this.ordered = List.copyOf(updatedInOrder);
        this.householdOfMember = membershipIndex(updatedInOrder);
        return household;
    }

    /**
     * The member-to-household lookup, rebuilt from the household records themselves.
     *
     * <p>Rebuilt rather than patched on every commit so the index cannot drift from the member lists
     * it summarises, whatever changed. Only membership commits pay for it, and a membership commit
     * already rebuilds the collection.
     */
    private static Map<PersonId, HouseholdId> membershipIndex(List<Household> households) {
        if (households.isEmpty()) {
            return Map.of();
        }
        Map<PersonId, HouseholdId> memberOf = new HashMap<>();
        for (Household household : households) {
            for (PersonId member : household.members()) {
                memberOf.put(member, household.id());
            }
        }
        return Map.copyOf(memberOf);
    }
}
