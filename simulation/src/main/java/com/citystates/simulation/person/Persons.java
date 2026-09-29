package com.citystates.simulation.person;

import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.building.BuildingId;
import com.citystates.simulation.household.HouseholdId;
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
import java.util.OptionalLong;
import java.util.Set;

/**
 * The world's people: deterministic creation, lookup, enumeration, projection lifecycle, kinship and
 * occupation.
 *
 * <p>This is one concrete collection for one domain object, not a generic repository. People are
 * state, not systems: nothing here ticks. The ordered list is carried explicitly and is never
 * rebuilt from a hash-map value order. Death is a domain transition, not deletion, and both
 * authorities for it — the projection-fenced one and the purely logical one — commit the same
 * terminal state.
 *
 * <p>Parent ids are stored on the child. A spouse id is stored only on the lower-id endpoint, and the
 * reverse query is derived from that canonical link. Restore validates references, uniqueness,
 * parent limits and cycles, and that no person is claimed by more than one spouse pair.
 *
 * <p>Temporal identity is derived the same way: a person's birth time is a stored point on the
 * clock, and their lifetime at any time is a subtraction, so no aging pass exists to run.
 *
 * <p>Labor is derived too, and is the same shape: a person stores one occupation, and every answer
 * about who works where is a scan of the creation-ordered people. No settlement total and no
 * workplace head count is persisted, so the people stay the only canonical statement of who works
 * what.
 */
public final class Persons {

    private Map<PersonId, Person> byId;
    private List<Person> ordered;
    private Map<PersonId, PersonId> spouseOwnerById;
    private long nextId;

    private Persons(Map<PersonId, Person> byId, List<Person> ordered,
            Map<PersonId, PersonId> spouseOwnerById, long nextId) {
        this.byId = byId;
        this.ordered = ordered;
        this.spouseOwnerById = spouseOwnerById;
        this.nextId = nextId;
    }

    /** A world with no people yet. */
    public static Persons empty() {
        return new Persons(Map.of(), List.of(), Map.of(), 1L);
    }

    /**
     * Rebuilds people from persisted data. Enumeration order is the given, persisted creation order;
     * duplicate ids or invalid kinship are rejected rather than silently shadowed or repaired.
     */
    public static Persons restore(List<Person> people) {
        Objects.requireNonNull(people, "people");
        Map<PersonId, Person> restoredById = new LinkedHashMap<>();
        List<Person> restoredInOrder = new ArrayList<>(people.size());
        long highestId = 0L;
        for (Person person : people) {
            Objects.requireNonNull(person, "person");
            Person previous = restoredById.putIfAbsent(person.id(), person);
            if (previous != null) {
                throw new IllegalArgumentException("duplicate person id: " + person.id()
                        + " (already held by " + describe(previous) + ")");
            }
            restoredInOrder.add(person);
            highestId = Math.max(highestId, person.id().value());
        }
        Map<PersonId, PersonId> spouseOwnerById = buildSpouseLookup(restoredById, restoredInOrder);
        return new Persons(immutableSnapshot(restoredById), List.copyOf(restoredInOrder),
                immutableSnapshot(spouseOwnerById), highestId + 1L);
    }

    /**
     * Creates one person with the next deterministic id, an unknown birth time and the biological
     * sex the caller states.
     *
     * <p>The sex is a required argument and may be {@link Optional#empty()}. That is the whole of
     * the model's authority over it: whoever is asserting a new person says what is recorded about
     * them, and saying "unknown" is a real answer this method accepts rather than a gap it fills.
     * See {@link PersonDraft} for why there is no overload that picks one.
     */
    public Person create(String name, SettlementId settlementId, Optional<BiologicalSex> biologicalSex) {
        return create(Optional.of(name), settlementId, Optional.empty(), biologicalSex);
    }

    /**
     * Creates one person whose human name the caller either states or does not know.
     *
     * <p>The name is an {@link Optional} for the same reason the biological sex is, and the same
     * reason it is a <i>required argument</i> rather than a defaulted one: whoever is asserting a new
     * person says what is recorded about them, and saying "the model does not know what this person
     * is called" is a real answer this method accepts rather than a gap it fills. There is deliberately
     * no overload that invents a name, and none that derives one from the id — a display label is
     * something a surface derives at render time, never something the model stores
     * ({@code docs/adr/0041-name-and-identity-label-semantics.md}).
     */
    public Person create(Optional<String> name, SettlementId settlementId,
            Optional<BiologicalSex> biologicalSex) {
        return create(name, settlementId, Optional.empty(), biologicalSex);
    }

    /**
     * Creates one person with the next deterministic id, born at the given time, carrying the
     * biological sex the caller states.
     *
     * <p>The same allocation the unknown-birth path uses — this model has one identity source, not
     * two — differing only in the birth time the record carries. The birth operation on
     * {@code WorldSimulation} is the intended caller; nothing here checks that the time is the
     * current clock, which is a rule of the domain operation rather than of storage.
     */
    public Person create(String name, SettlementId settlementId, SimulationTime birthAt,
            Optional<BiologicalSex> biologicalSex) {
        Objects.requireNonNull(birthAt, "birthAt");
        return create(Optional.of(name), settlementId, Optional.of(birthAt), biologicalSex);
    }

    /** The birth-known form of the name-optional creation path, for a caller that has both. */
    public Person create(Optional<String> name, SettlementId settlementId, SimulationTime birthAt,
            Optional<BiologicalSex> biologicalSex) {
        Objects.requireNonNull(birthAt, "birthAt");
        return create(name, settlementId, Optional.of(birthAt), biologicalSex);
    }

    private Person create(Optional<String> name, SettlementId settlementId, Optional<SimulationTime> birthAt,
            Optional<BiologicalSex> biologicalSex) {
        Objects.requireNonNull(settlementId, "settlementId");
        Objects.requireNonNull(biologicalSex, "biologicalSex");
        Person person = new Person(PersonId.of(nextId), name, settlementId, true, 0L, false, List.of(),
                Optional.empty(), birthAt, PersonLocation.atSettlement(), Occupation.UNASSIGNED, biologicalSex);
        return commitNew(List.of(person)).get(0);
    }

    /**
     * Creates a whole cohort of people in one commit, allocating their identities in request order.
     *
     * <p><b>Why this exists.</b> This collection is copy-on-write: every commit rebuilds the lookup
     * map and the creation-ordered list, which is the price of an immutable snapshot and is
     * negligible for the one record a person-at-a-time creation writes. Creating <i>n</i> people that
     * way pays it <i>n</i> times over a collection already holding the previous people, so the total
     * becomes quadratic in the population — measured in {@code docs/PERFORMANCE.md}, and the reason
     * a large persistent identity population could not be created at all. A cohort pays it once: the
     * records are built and validated first, then the two snapshots are replaced together. Cost is
     * therefore the existing population plus the cohort, not their product.
     *
     * <p><b>All or none.</b> No record is committed until every one of them has been constructed and
     * accepted. A name the model refuses, a null draft or a null element fails the whole call with
     * the exact exception the single-record path would throw, and because the id counter is advanced
     * only by the commit that stores the records, a refused cohort consumes no identity and cannot
     * leave a gap that a later batch would reuse.
     *
     * <p><b>What a cohort is not.</b> It creates identities and nothing else. No birth time, no
     * parents, no spouse, no household membership, no occupation, no home and no history fact is
     * invented here — the created people carry exactly the state {@link #create} gives one person,
     * including an unknown birth time and whatever biological sex each draft states, which is a
     * legitimate state of this model and not a missing value to be filled in. A birth is still
     * {@link #createBorn} through
     * {@code WorldSimulation.birthPerson}, and it still records the real time, the real parents, the
     * real household and the {@code PersonBorn} fact. Nothing about that distinction is weakened by
     * this operation existing beside it.
     *
     * <p><b>The settlement is not checked here.</b> Whether the settlement exists, and whether the
     * cohort belongs in it, is a rule of the domain operation that can see settlements; the identity
     * counter knows about people only. {@code WorldSimulation.createPeople} is the intended caller
     * and performs that check for the whole request before this is entered.
     *
     * @return the created people in request order, as {@link #all()} holds them
     * @throws IllegalArgumentException if any draft's name is one the model refuses
     */
    public List<Person> createCohort(List<PersonDraft> drafts) {
        Objects.requireNonNull(drafts, "drafts");
        List<Person> newcomers = new ArrayList<>(drafts.size());
        long id = nextId;
        for (PersonDraft draft : drafts) {
            Objects.requireNonNull(draft, "draft");
            newcomers.add(new Person(PersonId.of(id), draft.name(), draft.settlementId(), true, 0L,
                    false, List.of(), Optional.empty(), Optional.empty(),
                    PersonLocation.atSettlement(), Occupation.UNASSIGNED, draft.biologicalSex()));
            id++;
        }
        return commitNew(newcomers);
    }

    /**
     * Creates one person already carrying a known birth time and their parents, in the order given.
     *
     * <p>This is the birth-specific commit, and it exists for one measured reason: the birth
     * transaction used to build the same person in three steps — create, then one assignment per
     * parent — and every step rebuilt this collection's immutable index and creation-ordered list.
     * The newborn's record is constructed once, in its final valid state, and the collection is
     * rebuilt once, which is the minimum an immutable snapshot can pay and the whole of the saving.
     * Nothing about the result differs from the composed path; that is asserted by an equivalence
     * test beside the birth tests.
     *
     * <p>Parent ids must name people this collection holds, checked here because it is the
     * authoritative identity index; the existence check runs after the record is constructed and
     * before anything is committed, so a refusal consumes no identity. The ancestry walk that
     * {@link #assignParent} performs is deliberately absent: a freshly allocated id cannot be an
     * ancestor of anybody, because every stored parent edge was written against an identity that
     * already existed and no existing person can name an id that has never been allocated. The
     * record itself still refuses more than two parents, a repeated parent and a self-parent.
     *
     * <p>The newborn's biological sex is the last argument because it is a fact the transaction
     * cannot derive: the clock knows when a birth happened, never who the child is. The caller
     * states it, and may state {@link Optional#empty()} — a founding population and an imported
     * history both have no recorded biology, and this records what it is given rather than inventing
     * a value. It does not check that the two parents could produce this child: that is fertility
     * policy, and this transaction also serves a founding and an import, which have nothing to do
     * with fertility.
     *
     * <p>This is not a general transaction engine, and {@link #create} and {@link #assignParent}
     * remain the path for every other use: changing an existing person's kinship, or creating an
     * abstract person, still goes through the operations that own those invariants.
     *
     * @throws IllegalArgumentException if a parent id names no person, or the record itself is
     *     invalid (name, birth time, or parent list shape)
     */
    public Person createBorn(Optional<String> name, SettlementId settlementId, SimulationTime birthAt,
            List<PersonId> parents, Optional<BiologicalSex> biologicalSex) {
        return createBornBatch(birthAt,
                List.of(new BornChild(settlementId, name, parents, biologicalSex))).get(0);
    }

    /**
     * Creates <i>k</i> newborns in one commit, with one rebuild of this collection's snapshots.
     *
     * <p>This is the birth-shaped sibling of {@link #createCohort}, and it exists for one measured
     * reason. A fertility window proposes births <i>together</i>, and a loop of {@link #createBorn}
     * copies the person index and the creation-ordered list once per child — <i>k</i> rebuilds of an
     * <i>n</i>-person structure, the product rather than the sum, which is 19 MiB of garbage per birth
     * in a hundred-thousand-identity world. This method builds every record first, validates every
     * parent, and then performs {@link #commitNew} exactly once, whatever the children's settlements
     * ({@code docs/adr/0042-batched-canonical-birth.md}).
     *
     * <p><b>Whole-call atomic.</b> Every record is constructed and every parent is checked before
     * either snapshot is replaced, so a bad record anywhere in the list leaves <i>every</i> child
     * uncreated rather than the ones earlier in the list existing. The identity counter is advanced
     * only inside {@code commitNew}, so a refusal consumes no identity, and the ids it hands out are
     * contiguous from the previous next id, numbered in the order the children were given.
     *
     * <p><b>This is not a general transaction engine.</b> It shares {@code commitNew} with
     * {@link #createCohort} rather than generalizing it: a cohort invents no birth time, records no
     * parents, joins no household and appends no fact, and contorting either shape into the other
     * would be a worse duplication than two methods that share one commit.
     *
     * <p>Parent existence is checked against the state <b>as it was when this call began</b>, which
     * is the same answer a sequence of {@code createBorn} calls would give: a freshly allocated id
     * cannot be an ancestor of anybody, because every stored parent edge was written against an
     * identity that already existed and no stored record can name an id this call has not yet handed
     * out. Callers therefore cannot make one child's parents depend on another child existing.
     *
     * @throws IllegalArgumentException if a parent id names no person, or a record is invalid (name,
     *     birth time, settlement, or parent list shape); nothing is created and no identity is consumed
     */
    public List<Person> createBornBatch(SimulationTime birthAt, List<BornChild> children) {
        Objects.requireNonNull(birthAt, "birthAt");
        Objects.requireNonNull(children, "children");
        if (children.isEmpty()) {
            return List.of();
        }

        List<Person> newborns = new ArrayList<>(children.size());
        long id = nextId;
        for (BornChild child : children) {
            Objects.requireNonNull(child, "child");
            Objects.requireNonNull(child.settlementId(), "settlementId");
            newborns.add(new Person(PersonId.of(id), child.name(), child.settlementId(), true, 0L,
                    false, child.parents(), Optional.empty(), Optional.of(birthAt),
                    PersonLocation.atSettlement(), Occupation.UNASSIGNED, child.biologicalSex()));
            id++;
        }
        // Every parent, for every child, before either snapshot is touched. This is the check that
        // makes the batch atomic and the refusal free: it is the only part of the commit that can
        // decline, and it runs to completion over the whole list first.
        for (Person newborn : newborns) {
            for (PersonId parent : newborn.parents()) {
                require(parent);
            }
        }
        return commitNew(newborns);
    }

    /**
     * One child being born, as the batch commit takes it.
     *
     * <p><b>This is a transport, not a domain concept.</b> A list of births needs a per-element
     * parameter somewhere, and this introduces no fact the model did not already record: the
     * settlement is the household's, and the name, the two parent ids and the stated biological
     * classification are exactly what a birth already carried. It is deliberately not a general "the
     * facts about a newborn" type, because a newborn has three caller-supplied facts and the birth
     * signature is not repeating itself. <b>The trigger to reconsider is a third independent stable
     * newborn fact becoming caller-supplied together with the birth signature repeating validation or
     * plumbing</b> — at which point this becomes a real domain type with a real home, rather than the
     * parameter of one method.
     */
    public record BornChild(SettlementId settlementId, Optional<String> name, List<PersonId> parents,
            Optional<BiologicalSex> biologicalSex) {

        public BornChild {
            Objects.requireNonNull(settlementId, "settlementId");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(parents, "parents");
            Objects.requireNonNull(biologicalSex, "biologicalSex");
            parents = List.copyOf(parents);
        }
    }

    /**
     * Creates <i>k</i> founders in one commit: parentless, each with their own known birth time, and
     * each carrying whatever canonical spouse link the founding plan asked for.
     *
     * <p>This is the third creation shape, and it exists because the other two cannot express a
     * founding population. {@link #createCohort} invents no birth time, so every person it makes is
     * {@code AGE_UNKNOWN} to both demographic rules; {@link #createBornBatch} carries one shared
     * birth time for the whole list and requires parents for each child. A population whose members
     * have <i>heterogeneous</i> ages and <i>no</i> parents is a shape neither expresses, and
     * contorting either into it would be worse duplication than a third method sharing one commit
     * ({@code docs/adr/0047-batched-founding-commit.md}).
     *
     * <p><b>Founders are initial state, not births.</b> Every person here is created with a known
     * {@code birthAt} and no parent links, and the caller's transaction is the only thing that writes
     * no fact about them: a founder predates the record, so there is no {@code PersonBorn} and no
     * event of any kind to record. A founder's parents are <i>unknown</i>, not absent — a parent
     * link is a historical biological claim, and this model makes none for a life it did not
     * witness.
     *
     * <p><b>Whole-call atomic, and identity allocation is part of that.</b> The prospective ids are
     * computed into a local array without advancing the counter, every record is constructed and
     * validated, and only then does {@link #commitNew} run — once, whatever the founder count. A
     * founder the model refuses, a null element or a bad pair leaves <i>every</i> founder uncreated
     * and consumes no identity, so there is no partial civilization and no gap a later batch reuses.
     *
     * <p><b>Ids are allocated in founder-input order</b>, contiguously from the previous next id, by
     * the same {@code max(existing) + 1} law as every other identity
     * ({@code docs/adr/0004-settlements.md}). Nothing about a household or a pair may influence that
     * order, so the same plan always produces the same ids.
     *
     * <p><b>The spouse link is stored where it always is</b> — on the lower-id endpoint only, with
     * the higher endpoint answered from the derived index. Because ids are allocated in founder
     * order, the lower ordinal is always the lower id, which is what makes {@code pair(2, 5)} and
     * {@code pair(5, 2)} produce identical canonical truth: the link is staged on whichever endpoint
     * holds the lower id, and the record's own {@code canonicalSpouse > id} check confirms it. This
     * is a relationship the plan <i>states</i>, not a pair this method chose, and it applies no
     * fertility rule: whether two people could conceive is
     * {@code docs/adr/0043-fertility-v1-policy.md}'s predicate, and a founding pair is initial state
     * that may or may not be one fertility will ever act on.
     *
     * <p><b>What this does not check</b> is anything outside the identity index: whether a
     * settlement exists, whether the world is empty, whether a household exists, and whether a
     * founder's birth time is in the past are all rules of the domain transaction, which is the only
     * thing that can see people, settlements, households and the clock at once. See
     * {@code WorldSimulation.commitFounding}.
     *
     * @param founders the founders, in the order their identities should be allocated
     * @param spousePairs the requested canonical pairs, as founder references; either orientation of
     *     the same pair produces the same stored truth
     * @return the created people, in founder order
     * @throws IllegalArgumentException if a record is invalid (name, birth time), or a pair refers
     *     to no founder, pairs a founder with itself, or would give one founder a second spouse.
     *     Nothing is created and no identity is consumed.
     */
    public List<Person> createFounders(List<Founder> founders, List<FounderPair> spousePairs) {
        Objects.requireNonNull(founders, "founders");
        Objects.requireNonNull(spousePairs, "spousePairs");
        if (founders.isEmpty()) {
            return List.of();
        }
        int size = founders.size();

        // The prospective identities, held in a local array in founder order. The counter itself is
        // not read into a field and not advanced: commitNew moves it, and only for what it stores.
        PersonId[] prospective = new PersonId[size];
        for (int ordinal = 0; ordinal < size; ordinal++) {
            prospective[ordinal] = PersonId.of(nextId + ordinal);
        }

        // The canonical spouse link, indexed by the endpoint that will own it. An array rather than a
        // map because the key is the ordinal itself, and because nothing here may depend on hash
        // iteration order.
        PersonId[] canonicalSpouseOf = new PersonId[size];
        for (FounderPair pair : spousePairs) {
            int first = ordinalOf(pair.first(), size);
            int second = ordinalOf(pair.second(), size);
            if (first == second) {
                throw new IllegalArgumentException("founder " + first + " cannot be their own spouse");
            }
            if (canonicalSpouseOf[first] != null || canonicalSpouseOf[second] != null) {
                throw new IllegalArgumentException("a founder in a spouse pair cannot be assigned a second spouse,"
                        + " but founders " + first + " and " + second
                        + " are each already in one of the plan's pairs");
            }
            int lower = Math.min(first, second);
            int higher = Math.max(first, second);
            canonicalSpouseOf[lower] = prospective[higher];
        }

        // Every final record, built and validated while both snapshots still hold the old world. A
        // name the model refuses, a null founder or a null birth time throws out of here with nothing
        // stored and the counter where it was.
        List<Person> newcomers = new ArrayList<>(size);
        for (int ordinal = 0; ordinal < size; ordinal++) {
            Founder founder = Objects.requireNonNull(founders.get(ordinal), "founder");
            Person person = new Person(prospective[ordinal], founder.name(), founder.settlementId(),
                    true, 0L, false, List.of(), Optional.empty(), Optional.of(founder.birthAt()),
                    PersonLocation.atSettlement(), Occupation.UNASSIGNED, founder.biologicalSex());
            newcomers.add(canonicalSpouseOf[ordinal] == null
                    ? person
                    : person.withCanonicalSpouse(canonicalSpouseOf[ordinal]));
        }

        // The derived spouse index, built here so that publishing is two assignments and no work that
        // could fail. A founder's id is one this call is handing out, so it cannot already be an
        // entry's key and cannot displace an existing pair.
        Map<PersonId, PersonId> updatedSpouseOwnerById = new LinkedHashMap<>(spouseOwnerById);
        for (int ordinal = 0; ordinal < size; ordinal++) {
            if (canonicalSpouseOf[ordinal] != null) {
                updatedSpouseOwnerById.put(canonicalSpouseOf[ordinal], prospective[ordinal]);
            }
        }

        List<Person> committed = commitNew(newcomers);
        this.spouseOwnerById = immutableSnapshot(updatedSpouseOwnerById);
        return committed;
    }

    /**
     * The index of one founder in the plan, checked against the plan's own size.
     *
     * <p>A reference that names nobody is a plan defect, and it is caught here — before any record
     * is built — so that a typo in a founding plan is a refusal rather than a silently dropped
     * relationship.
     */
    private static int ordinalOf(FounderRef ref, int size) {
        Objects.requireNonNull(ref, "founder");
        if (ref.ordinal() < 0 || ref.ordinal() >= size) {
            throw new IllegalArgumentException("founding plan refers to founder " + ref.ordinal()
                    + " but the plan holds " + size + " founders");
        }
        return ref.ordinal();
    }

    /**
     * One founder's explicit facts, as a founding plan states them: what they are called, where they
     * belong, when they were born, and what is recorded about their biology.
     *
     * <p>A request, not a record — nothing here is in the world until the founding commit accepts
     * the whole plan. It is the same shape as {@link PersonDraft} with the one field that separates
     * a founder from a cohort member: a <b>known {@code birthAt}</b>, each founder's own. A cohort
     * has no birth time because inventing a plausible one would fabricate history; a founder has a
     * birth time because the caller is stating a fact about a life that already happened, and age
     * is derived from it and never stored ({@code docs/adr/0016-temporal-identity.md}).
     *
     * <p><b>What it deliberately has no field for.</b> There is no parent list, because a founder's
     * genealogy is unknown and asserting it would claim ancestry the model never witnessed. There
     * is no founder flag, because being a founder is provenance of world initialization rather than
     * a property of the person, and a persisted one would be a second thing to keep true forever.
     * There is no age, for the reason above. Occupations, homes, titles and locations are not here
     * either: they are acquired through the operations that own them, and a creation batch that
     * filled one in would be asserting something nothing observed.
     *
     * <p>The name and the biological sex are both {@link Optional} for the same reason they are on a
     * draft: the caller is stating what is recorded, and "the model does not know" is a real answer
     * that this records rather than fills in ({@code docs/adr/0041-name-and-identity-label-semantics.md},
     * {@code docs/adr/0040-reproductive-identity.md}). Nothing here validates either; the record
     * constructor remains the single authority, so a founder is refused on exactly the same name
     * rules as anybody else.
     *
     * @param name what this person is called, or empty when the caller does not know
     * @param settlementId the one settlement this person belongs to, which must exist by commit
     * @param birthAt when this person was born; a founding transaction requires it to be no later
     *     than the current simulation time
     * @param biologicalSex the coarse biological classification to record, or empty when unknown
     */
    public record Founder(Optional<String> name, SettlementId settlementId, SimulationTime birthAt,
            Optional<BiologicalSex> biologicalSex) {

        public Founder {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(settlementId, "settlementId");
            Objects.requireNonNull(birthAt, "birthAt");
            Objects.requireNonNull(biologicalSex, "biologicalSex");
        }
    }

    /**
     * A founder as a founding plan refers to them: their position in the plan's own list, before the
     * world has given them an identity.
     *
     * <p><b>This is a batch-local reference and nothing else.</b> It exists because a plan has to be
     * able to say "these two founders are married" and "these four share a household" <i>before</i>
     * anyone has a {@link PersonId}, and the two obvious alternatives are both worse. Reserving ids
     * to seed a plan would let a refused founding burn identity and leave a gap; inventing a
     * general temporary-entity reference framework would be infrastructure for one caller.
     *
     * <p>An ordinal is enough because {@link #createFounders} allocates identities in founder order,
     * so ordinal <i>n</i> <i>is</i> the <i>n</i>-th id, and the translation is a lookup rather than
     * a search. It is never persisted: nothing in a {@link Person}, a save file or any query result
     * carries it, and once the commit returns the only reference to a founder is their canonical
     * {@code PersonId}.
     *
     * @param ordinal the founder's zero-based position in the founding plan's founder list
     */
    public record FounderRef(int ordinal) {
    }

    /**
     * One requested canonical spouse pair, named by plan-local references rather than ids.
     *
     * <p><b>Either orientation is accepted and both store the same truth.</b> The link is placed on
     * whichever endpoint will hold the lower id, which is the existing one-sided contract; writing
     * the pair the other way round therefore cannot change what is persisted.
     *
     * <p>This states a relationship and nothing more. It does not choose a partner, does not consider
     * biology, age, kinship or co-residence, and does not refuse two people that fertility would
     * refuse — a canonical spouse relationship and a biological capacity to conceive are different
     * claims, owned by different code
     * ({@code docs/adr/0043-fertility-v1-policy.md}).
     */
    public record FounderPair(FounderRef first, FounderRef second) {

        public FounderPair {
            Objects.requireNonNull(first, "first");
            Objects.requireNonNull(second, "second");
        }
    }

    /**
     * One rebuild of the immutable identity index and the creation-ordered list, from records that are
     * already final and validated. Every creation path ends here so there is exactly one commit shape
     * to get right — one record or a cohort of them — and no caller can observe a partially
     * initialized person: the records are constructed, fully validated, before this method is entered,
     * and the two snapshots are replaced together.
     *
     * <p>The identity counter moves here and nowhere else, and only by as much as was actually
     * stored. That is what makes a refusal consume no identity: a validation failure happens while
     * building the records, so it is reached before this method is called and the counter is still
     * where it was. Ids are contiguous, so the highest stored id plus one is the next id, and the
     * order the records are numbered in is the request order they are numbered in here.
     *
     * @param newcomers the records to append, in creation order; empty is a no-op that touches nothing
     * @return the same records, for the caller to hand back
     */
    private List<Person> commitNew(List<Person> newcomers) {
        if (newcomers.isEmpty()) {
            return List.of();
        }
        Map<PersonId, Person> updatedById = new LinkedHashMap<>(byId.size() + newcomers.size());
        updatedById.putAll(byId);
        List<Person> updatedInOrder = new ArrayList<>(ordered.size() + newcomers.size());
        updatedInOrder.addAll(ordered);
        for (Person person : newcomers) {
            updatedById.put(person.id(), person);
            updatedInOrder.add(person);
        }

        this.byId = immutableSnapshot(updatedById);
        this.ordered = List.copyOf(updatedInOrder);
        this.nextId = newcomers.get(newcomers.size() - 1).id().value() + 1L;
        return List.copyOf(newcomers);
    }

    public Optional<Person> find(PersonId id) {
        Objects.requireNonNull(id, "id");
        return Optional.ofNullable(byId.get(id));
    }

    /** All people in creation order. */
    public List<Person> all() {
        return ordered;
    }

    /**
     * How many <b>living</b> people belong to each settlement, counted from the records themselves.
     *
     * <p><b>This is the authoritative reading of who is present.</b> A settlement's stored
     * {@code population} is a compatibility projection of this number — kept equal to it by
     * construction and reconciled to it at every load — and the identities are the truth it is a
     * projection of. See {@code docs/adr/0035-demographic-authority.md}.
     *
     * <p>One pass over the creation-ordered people, O(people), allocating one entry per settlement
     * that has any living person at all. It is deliberately the whole-world shape rather than a
     * per-settlement query: asking about every settlement one at a time would cost the world once per
     * settlement, which at a million identities is tens of seconds against this method's tens of
     * milliseconds. Callers needing one settlement pay one pass for it through
     * {@link com.citystates.simulation.WorldSimulation#livingPopulationOf}.
     *
     * <p>A settlement with no living person is absent rather than present with a zero, because the
     * map is built from the people and there is nobody to build an entry from. Every reader treats
     * absence as zero, which is the same thing.
     *
     * <p>The returned map is unmodifiable and its iteration order is the order settlements are first
     * seen in the creation-ordered people, so it is deterministic and reproducible across runs. It is
     * still not the model's enumeration order — that is carried by the settlements themselves — and no
     * result may depend on it.
     */
    public Map<SettlementId, Long> livingCountsBySettlement() {
        Map<SettlementId, Long> counts = new LinkedHashMap<>();
        for (Person person : ordered) {
            if (person.alive()) {
                counts.merge(person.settlementId(), 1L, Long::sum);
            }
        }
        return Collections.unmodifiableMap(counts);
    }

    /**
     * The semantic location of one retained identity.
     *
     * <p>O(1), like {@link #find}: the location is part of the canonical person record, not a
     * projection query and not a scan for a nearby household.
     */
    public Optional<PersonLocation> locationOf(PersonId id) {
        Objects.requireNonNull(id, "id");
        return find(id).map(Person::location);
    }

    /**
     * Places a person at the settlement association their own record already carries.
     *
     * <p>The settlement is not an argument on purpose: taking one here would let a caller place a
     * person in a settlement they do not belong to. {@link com.citystates.simulation.WorldSimulation}
     * is the intended caller and is where the existence of that settlement is checked.
     */
    public Person placeAtSettlement(PersonId id) {
        return locate(require(id), PersonLocation.atSettlement());
    }

    /**
     * Places a person at a household home that has already been validated.
     *
     * <p>Membership, settlement agreement, the household's home and the building's eligibility as a
     * home are domain rules, so they are checked by {@code WorldSimulation} before this is called:
     * this method owns only the two person-level facts, that the person exists and that a location
     * is a change a live person with no active projection may make.
     */
    public Person placeAtHome(PersonId id, HouseholdId householdId) {
        Objects.requireNonNull(householdId, "householdId");
        return locate(require(id), PersonLocation.atHome(householdId));
    }

    /**
     * Places a living, dematerialized person at the workplace their occupation already names.
     *
     * <p>There is no reference on this call either: the workplace is the one on the occupation, so
     * validating that it exists, suits the person and may be worked in belongs to
     * {@code WorldSimulation}, which can see buildings and households. What is owned here is the
     * person-level rule, and it is the same {@link #locate} shape as the other two placements: dead
     * is refused, a repeat is a no-op, and an active projection must be ended first.
     */
    public Person placeAtWork(PersonId id) {
        return locate(require(id), PersonLocation.atWork());
    }

    /**
     * The one commit shape for a location change: refused for a dead person, idempotent for a
     * living one, and refused while a projection is active so that an entity and a logical location
     * can never disagree about whether the person is present.
     *
     * <p>Liveness comes first for the same reason it does in {@link #assignOccupation}: whether a
     * corpse's record may be rewritten must not depend on the value being written. Testing
     * idempotence first made a dead {@code AT_SETTLEMENT} person answer {@code place settlement}
     * with success, because the requested location is the one they already had and the short-circuit
     * returned before the terminal rule was reached, while the same command was correctly refused
     * for a dead person who was somewhere else. Death preserves the last location, so the only
     * correct answer for a dead person is the refusal, whatever they are being asked to become.
     */
    private Person locate(Person person, PersonLocation location) {
        if (!person.alive()) {
            throw new IllegalStateException("a dead person's last semantic location is retained");
        }
        if (person.location().equals(location)) {
            return person;
        }
        if (person.projectionActive()) {
            throw new IllegalStateException("person " + person.id().value()
                    + " must be dematerialized before changing semantic location");
        }
        return replace(person.atLocation(location));
    }

    /**
     * The occupation of one retained identity, in O(1) like {@link #find}.
     *
     * <p>Every person has one, and a person with none answers {@link Occupation#unassigned()} rather
     * than nothing: the absence of a role is a state the model records, not a missing value.
     */
    public Optional<Occupation> occupationOf(PersonId id) {
        Objects.requireNonNull(id, "id");
        return find(id).map(Person::occupation);
    }

    /**
     * Assigns, replaces or clears one person's occupation, and touches nothing else.
     *
     * <p>Deliberately not fenced on the projection, unlike {@link #locate}. An occupation has no
     * physical representation for an entity to contradict: a villager standing somewhere is the same
     * laborer whether or not anybody can see them, so there is no state to keep consistent and no
     * reason to refuse a job because a person happens to be materialized.
     *
     * <p>A dead person's occupation is history and is retained with the rest of their terminal
     * record, exactly as their last semantic location is: the model does not invent unemployment on
     * death, and it does not let an operator rewrite what somebody was. A repeated request for the
     * occupation a living person already holds is idempotent and changes nothing.
     *
     * <p>A person who is semantically at work may not have the workplace taken away, because
     * {@link PersonLocation.AtWork} resolves through exactly that field: removing it would leave a
     * location that names a workplace nobody holds. The operation is refused rather than silently
     * relocating the person, so nothing moves somebody without the routine or an operator asking it
     * to. The reverse — taking a job that does have a workplace, or changing the kind while keeping
     * the same workplace — is untouched, and so is a repeated request for the occupation the person
     * already holds.
     *
     * <p>Death is terminal for an occupation, and the refusal is unconditional: a dead person may
     * not be given one, may not have theirs replaced, and may not have it cleared — not even to
     * {@link Occupation#unassigned()}, which is what a dead person who never worked already holds.
     * That is why the liveness test comes before the idempotence test. An unconditional check after
     * an early return would make {@code clear} report success for exactly the person whose record
     * must never be rewritten, and would make whether the operation was permitted depend on the
     * value it was being asked to write: the same clear would be accepted for a dead laborer and
     * refused for a dead person with no job, which is not a distinction anybody asked for. Death
     * changes the record once, in {@link #markDead(PersonId)}, and leaves the occupation field
     * alone; refusing afterwards is what keeps that final value the one the person died with.
     * {@link #locate} follows the same order for the same reason.
     *
     * @throws IllegalStateException if the person is dead, whatever occupation is requested
     */
    public Person assignOccupation(PersonId id, Occupation occupation) {
        Objects.requireNonNull(occupation, "occupation");
        Person person = require(id);
        if (!person.alive()) {
            throw new IllegalStateException("a dead person's last occupation is retained");
        }
        if (person.occupation().equals(occupation)) {
            return person;
        }
        if (person.location() instanceof PersonLocation.AtWork && occupation.workplace().isEmpty()) {
            throw new IllegalStateException("person " + id.value() + " is at work at the workplace on"
                    + " their occupation; place them at their settlement or home before removing it");
        }
        return replace(person.withOccupation(occupation));
    }

    /**
     * The living people of one settlement who hold an occupation, in creation order.
     *
     * <p>Derived by scanning the creation-ordered people, which is the only enumeration order this
     * model carries. Nothing about labor is stored twice: there is no settlement labor total and no
     * per-workplace head count anywhere in the save file, so a labor answer cannot disagree with the
     * people it is derived from. A settlement with no workers answers an empty list rather than
     * failing, because this is a question, not an operation.
     *
     * <p>Dead people are excluded even though their occupation is retained on the record. A dead
     * person is not available labor, and a count that included the deceased would be a count of the
     * past.
     */
    public List<Person> workersIn(SettlementId settlementId) {
        Objects.requireNonNull(settlementId, "settlementId");
        return workersMatching(worker -> worker.settlementId().equals(settlementId));
    }

    /**
     * The living workers of one settlement holding one kind of occupation, in creation order.
     *
     * <p>{@link OccupationKind#UNASSIGNED} answers empty: not having a job is the absence of labor,
     * not a kind of it. The kinds partition {@link #workersIn}, so counting by kind and counting all
     * of them cannot disagree.
     */
    public List<Person> workersOfKind(SettlementId settlementId, OccupationKind kind) {
        Objects.requireNonNull(settlementId, "settlementId");
        Objects.requireNonNull(kind, "kind");
        if (kind == OccupationKind.UNASSIGNED) {
            return List.of();
        }
        return workersMatching(worker -> worker.settlementId().equals(settlementId)
                && worker.occupation().kind() == kind);
    }

    /**
     * The living workers holding their occupation at one building, in creation order.
     *
     * <p>No settlement argument is needed: a workplace is a building, a building belongs to exactly
     * one settlement, and the assignment rules keep a person's settlement and their workplace's
     * settlement the same, so scanning everyone cannot return a worker from elsewhere. That is also
     * why no reverse index is stored — see the measurement in {@code docs/PERFORMANCE.md}.
     */
    public List<Person> workersAtWorkplace(BuildingId workplace) {
        Objects.requireNonNull(workplace, "workplace");
        return workersMatching(worker -> worker.occupation().workplace()
                .filter(buildingId -> buildingId.equals(workplace))
                .isPresent());
    }

    private List<Person> workersMatching(java.util.function.Predicate<Person> condition) {
        List<Person> workers = new ArrayList<>();
        for (Person person : ordered) {
            if (person.alive() && person.occupation().assigned() && condition.test(person)) {
                workers.add(person);
            }
        }
        return List.copyOf(workers);
    }

    public List<PersonId> ids() {
        List<PersonId> ids = new ArrayList<>(ordered.size());
        for (Person person : ordered) {
            ids.add(person.id());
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
     * Appends one parent to the child's ordered parent ids.
     *
     * <p>The collection owns the child-local invariants and the ancestry check. Existence of both
     * people is also checked here because the collection is the authoritative identity index.
     */
    public Person assignParent(PersonId childId, PersonId parentId) {
        Objects.requireNonNull(childId, "childId");
        Objects.requireNonNull(parentId, "parentId");
        Person child = require(childId);
        require(parentId);
        if (childId.equals(parentId)) {
            throw new IllegalArgumentException("person " + childId.value() + " cannot be their own parent");
        }
        if (child.parents().contains(parentId)) {
            throw new IllegalArgumentException("person " + parentId.value()
                    + " is already a parent of person " + childId.value());
        }
        if (child.parents().size() >= Person.MAX_PARENTS) {
            throw new IllegalArgumentException("person " + childId.value() + " already has "
                    + Person.MAX_PARENTS + " parents");
        }
        if (hasAncestor(parentId, childId)) {
            throw new IllegalArgumentException("assigning person " + parentId.value() + " as a parent of "
                    + childId.value() + " would create a direct ancestry cycle");
        }
        return replace(child.withParent(parentId));
    }

    /**
     * Establishes one exclusive spouse pair, storing one canonical link on the lower-id endpoint.
     *
     * <p><b>This is the batched commit with a list of one.</b> There is one relationship rule in this
     * class, not a single-pair rule and a window rule that have to be kept saying the same thing: this
     * method states its request, takes the one outcome and unwraps it, throwing exactly the exception
     * it always threw when the pair cannot be established and returning exactly the record it always
     * returned when it can. A second implementation of the same validation is how two entry shapes
     * start disagreeing about who is already paired
     * ({@code docs/adr/0052-batched-canonical-pair-commit.md}).
     *
     * @return the updated canonical endpoint: the lower-id member of the new pair, whose record holds
     *     the link
     * @throws IllegalArgumentException if either id names no person, if both name the same person, or
     *     if either person already holds a canonical spouse
     */
    public Person establishSpouse(PersonId firstId, PersonId secondId) {
        Objects.requireNonNull(firstId, "firstId");
        Objects.requireNonNull(secondId, "secondId");
        PairFormation pair = new PairFormation(firstId, secondId);
        PairOutcome outcome = establishSpousesBatch(List.of(pair)).get(0);
        if (!outcome.committed()) {
            throw new IllegalArgumentException("a person in a spouse pair cannot be assigned a second spouse"
                    + " (person " + firstId.value() + ": " + describe(spouseOf(firstId))
                    + ", person " + secondId.value() + ": " + describe(spouseOf(secondId)) + ")");
        }
        return require(pair.first());
    }

    /**
     * Establishes a whole window of canonical spouse pairs in <b>one</b> commit, with one outcome per
     * request.
     *
     * <p><b>Why this exists.</b> A pairing rule proposes pairs <i>together</i> — one evaluation of a
     * settlement's compatible strangers produces dozens of them — and one pair is one canonical link,
     * which replaces this collection's lookup map, its creation-ordered list and its derived spouse
     * index. Paying that per pair is the same product this collection has already refused twice:
     * measured at a million identities, one pair costs 224 ms and a hundred pairs one at a time cost
     * 22.4 s, against 322 ms for the same hundred links staged into a single rebuild
     * ({@code docs/PERFORMANCE.md}). This method is that single rebuild, as a real domain operation
     * with the real validation rather than as an import-shaped shortcut
     * ({@code docs/adr/0052-batched-canonical-pair-commit.md}).
     *
     * <p><b>One rule, one outcome vocabulary.</b> Every request is judged by the same two conditions a
     * lone {@link #establishSpouse} always had — both people exist, they are not the same person, and
     * neither already holds a canonical spouse — and nothing else. There is no age here, no biological
     * compatibility, no settlement, no household, no kinship depth and no probability: whether a pair
     * is a <i>good</i> pair is a rule's question, and a transaction that absorbed one rule's candidate
     * conditions could not serve an import, an operator or a later culture
     * ({@code docs/adr/0015-kinship.md}). A canonical spouse pair is a stated relationship, not a
     * reproductive capacity, and this method stores what it is given.
     *
     * <p><b>Sequential, in input order.</b> Each request is judged against the world as it was before
     * the call <i>plus the pairs this call has already accepted</i>. So {@code (A,B), (B,C)} commits the
     * first and refuses the second — B is paired by the time the second is judged — and
     * {@code (A,B), (A,B)} commits once rather than twice, because a pair the batch has formed is not a
     * pair the world can form again. Requests are never reordered and never sorted: input order is the
     * order the caller's rule decided, and the outcomes come back in that same order, one per request.
     *
     * <p><b>Orientation cannot matter.</b> {@link PairFormation} canonicalises itself in its own
     * constructor, so {@code (10,20)} and {@code (20,10)} are the same object and the same request; the
     * stored link goes on the lower id, exactly as it always has, and the higher endpoint is answered
     * from the derived index that is rebuilt in the same commit.
     *
     * <p><b>All-or-nothing for defects, per-request for conflicts.</b> The two are different things
     * and are treated differently. A request naming a person who does not exist, or naming one person
     * twice, is a defect in the caller: it throws the same exception the single-pair path throws, and
     * because every check runs before anything is written, <i>no</i> pair from that call is committed.
     * A request for a person who is already paired is not a defect — a window of pair proposals can
     * legitimately contain two that want the same person — so it is reported as a refusal while the
     * rest of the batch commits.
     *
     * <p><b>What it does not touch.</b> No identity is allocated: a relationship creates no person, so
     * the id counter is not read here and a refused or empty call consumes nothing. No household, no
     * settlement, no history and no projection is written — a pair may live together or not, and
     * pairing and co-residence are separate questions owned by separate slices.
     *
     * <p><b>One rebuild however many pairs.</b> Every accepted pair is staged into one copy of the
     * lookup map, one copy of the derived index, and one rebuild of the creation-ordered list — the
     * records are final before either snapshot is replaced, so a structural failure cannot leave half a
     * window paired.
     *
     * @param requests the pairs to establish, in the order the caller decided them
     * @return one outcome per request, in the same order
     * @throws IllegalArgumentException if a request is null, names a person who does not exist, or
     *     names the same person twice; nothing is committed and no identity is consumed
     */
    public List<PairOutcome> establishSpousesBatch(List<PairFormation> requests) {
        Objects.requireNonNull(requests, "requests");
        if (requests.isEmpty()) {
            return List.of();
        }

        // Stage 1: judge. Every check that can decline runs here, over the whole list, against the
        // world plus what this batch has already accepted — and nothing is written.
        List<PairOutcome> outcomes = new ArrayList<>(requests.size());
        List<PairFormation> formed = new ArrayList<>();
        Set<PersonId> pairedHere = new HashSet<>();
        for (PairFormation request : requests) {
            Objects.requireNonNull(request, "request");
            require(request.first());
            require(request.second());
            if (request.first().equals(request.second())) {
                throw new IllegalArgumentException("person " + request.first().value()
                        + " cannot be their own spouse");
            }
            boolean taken = spouseOf(request.first()).isPresent() || pairedHere.contains(request.first())
                    || spouseOf(request.second()).isPresent() || pairedHere.contains(request.second());
            if (taken) {
                outcomes.add(new PairOutcome(request, Optional.of(PairRefusal.ALREADY_PAIRED)));
                continue;
            }
            pairedHere.add(request.first());
            pairedHere.add(request.second());
            formed.add(request);
            outcomes.add(new PairOutcome(request, Optional.empty()));
        }
        if (formed.isEmpty()) {
            return List.copyOf(outcomes);
        }

        // Stage 2 and 3: build every final record, then publish once. Only the lower-id endpoint of
        // each accepted pair is rewritten, and no person can appear in two accepted pairs, so a person
        // is replaced at most once here however many pairs the window holds.
        Map<PersonId, Person> updatedById = new LinkedHashMap<>(byId);
        Map<PersonId, PersonId> updatedSpouseOwnerById = new LinkedHashMap<>(spouseOwnerById);
        Set<PersonId> relinked = new HashSet<>();
        for (PairFormation formation : formed) {
            Person canonical = updatedById.get(formation.first());
            updatedById.put(formation.first(), canonical.withCanonicalSpouse(formation.second()));
            updatedSpouseOwnerById.put(formation.second(), formation.first());
            relinked.add(formation.first());
        }
        List<Person> updatedInOrder = new ArrayList<>(ordered.size());
        for (Person existing : ordered) {
            updatedInOrder.add(relinked.contains(existing.id()) ? updatedById.get(existing.id()) : existing);
        }
        this.byId = immutableSnapshot(updatedById);
        this.ordered = List.copyOf(updatedInOrder);
        this.spouseOwnerById = immutableSnapshot(updatedSpouseOwnerById);
        return List.copyOf(outcomes);
    }

    /**
     * One canonical pair a caller asks to establish.
     *
     * <p><b>Canonical by construction.</b> The constructor puts the lower id first, so the two
     * orientations of the same pair are one request rather than two that have to be compared
     * carefully; nothing downstream can depend on which way round a caller happened to state it.
     *
     * <p><b>This is a relationship request and nothing else.</b> There is no reason, no probability,
     * no age, no biological sex, no settlement, no household and no source subsystem, because the
     * canonical transaction does not read any of those and a field it does not read would be a
     * decision smuggled past the code that owns it. A request is "establish this pair".
     */
    public record PairFormation(PersonId first, PersonId second) {

        public PairFormation {
            Objects.requireNonNull(first, "first");
            Objects.requireNonNull(second, "second");
            if (second.value() < first.value()) {
                PersonId lower = second;
                second = first;
                first = lower;
            }
        }
    }

    /**
     * Why one requested pair was not established.
     *
     * <p>One constant, deliberately: "that person is already in a pair" is one fact whether the pair
     * came from before this call or from an earlier accepted request inside it, and two constants for
     * the same refusal would be a distinction the world does not have.
     */
    public enum PairRefusal {

        /** One endpoint already holds a canonical spouse, before this batch or from an earlier accepted request in it. */
        ALREADY_PAIRED
    }

    /**
     * What happened to one requested pair, in the order the requests were given.
     *
     * <p>An outcome per request rather than a list of the accepted ones, because a rule has to be able
     * to say what happened to each pair it proposed and a window legitimately contains conflicts. It is
     * relationship-shaped rather than a {@code DemographicOutcome}: pairing allocates no identity,
     * changes no population and may not be a demographic transition
     * ({@code docs/adr/0038-demographic-seam.md}).
     */
    public record PairOutcome(PairFormation pair, Optional<PairRefusal> refusal) {

        public PairOutcome {
            Objects.requireNonNull(pair, "pair");
            Objects.requireNonNull(refusal, "refusal");
        }

        /** Whether this pair is now canonical truth. */
        public boolean committed() {
            return refusal.isEmpty();
        }
    }

    /**
     * The parents recorded on a person, in assignment order. Unknown people have no query result.
     */
    public Optional<List<PersonId>> parentsOf(PersonId childId) {
        Objects.requireNonNull(childId, "childId");
        return find(childId).map(Person::parents);
    }

    /**
     * Children naming this person as a parent, derived by scanning the creation-ordered people.
     * No reverse child list is stored on a parent, so there is only one persisted direction.
     */
    public Optional<List<PersonId>> childrenOf(PersonId parentId) {
        Objects.requireNonNull(parentId, "parentId");
        if (!byId.containsKey(parentId)) {
            return Optional.empty();
        }
        List<PersonId> children = new ArrayList<>();
        for (Person person : ordered) {
            if (person.parents().contains(parentId)) {
                children.add(person.id());
            }
        }
        return Optional.of(List.copyOf(children));
    }

    /**
     * How many ticks this person has lived at the given simulation time.
     *
     * <p>Derived on demand from the person's known birth time and a point on the clock: nothing is
     * stored, nothing is advanced, and nobody is ever rewritten to be a tick older. The answer to
     * this query changes only because time moved, which is what makes aging free at any population
     * size. Empty means the person's birth time is unknown — a permanent, structural state rather
     * than an error.
     *
     * <p>A time before a known birth is refused rather than answered with a negative lifetime, and
     * the arithmetic is a plain subtraction of two non-negative ticks after that comparison, so it
     * cannot underflow or overflow.
     *
     * @throws IllegalArgumentException if there is no such person, or {@code at} precedes a known
     *     birth
     */
    public OptionalLong lifetimeAt(PersonId id, SimulationTime at) {
        Objects.requireNonNull(at, "at");
        Person person = require(id);
        if (person.birthAt().isEmpty()) {
            return OptionalLong.empty();
        }
        long birth = person.birthAt().orElseThrow().tick();
        if (at.tick() < birth) {
            throw new IllegalArgumentException("person " + id.value() + " has a known birth at tick "
                    + birth + ", so a lifetime at tick " + at.tick() + " is not a fact about them");
        }
        return OptionalLong.of(at.tick() - birth);
    }

    /**
     * How old this person is at the given simulation time, in human days and years.
     *
     * <p>The human reading of {@link #lifetimeAt}, and the only age query the model has: same stored
     * birth, same refusal of a time before it, same permanent emptiness when the birth is unknown. It
     * is a derivation over the answer {@code lifetimeAt} already computes rather than a second
     * subtraction, so there is exactly one rule for what a lifetime is and one rule for how a lifetime
     * reads.
     *
     * <p><b>Empty and {@code age 0} are different answers and cannot be confused.</b> Empty means the
     * birth time is unknown — a structural state that stays unknown forever — while a person born a few
     * ticks ago has a known age of zero years and zero days. Nothing about asking ages anybody, and no
     * cadence, boundary or birthday makes this query cost more than a lookup and a division at any
     * population size (see {@code docs/adr/0036-human-time.md}).
     *
     * @throws IllegalArgumentException if there is no such person, or {@code at} precedes a known birth
     */
    public Optional<HumanTime.Age> ageAt(PersonId id, SimulationTime at) {
        OptionalLong livedTicks = lifetimeAt(id, at);
        return livedTicks.isPresent()
                ? Optional.of(HumanTime.ageIn(livedTicks.getAsLong()))
                : Optional.empty();
    }

    /**
     * The coarse life stage this person is in at the given simulation time, or empty when their birth
     * time is unknown.
     *
     * <p>The one path from a stored birth to a stage, and it is deliberately short:
     * {@link #ageAt} answers the age, and {@link LifeStage#at} is the policy that reads it. No caller
     * subtracts a birth from a tick to decide whether somebody is a child, so two domains cannot end up
     * with two adulthoods. Asking changes nothing, and a stage boundary crossing rewrites nobody: this is
     * a read, and crossing {@code CHILD → ADULT} or {@code ADULT → ELDER} is only a different answer to
     * the same question at a later tick.
     *
     * <p><b>Empty and {@code CHILD} are different answers.</b> Empty means the birth time is unknown — a
     * permanent, structural state that is never inferred from a household, an occupation, a parent link, a
     * spouse, creation order, a settlement, a name or the current tick — while a person born a few ticks
     * ago is a known {@code CHILD}. The distinction is the same one {@link #ageAt} keeps between no age and
     * age zero, carried through rather than collapsed.
     *
     * @throws IllegalArgumentException if there is no such person, or {@code at} precedes a known birth —
     *     absent information is empty, but information that contradicts the requested time is refused
     */
    public Optional<LifeStage> lifeStageAt(PersonId id, SimulationTime at) {
        return ageAt(id, at).map(LifeStage::at);
    }

    /**
     * Whether this person is age-dependent at the given simulation time, or empty when their birth time
     * is unknown.
     *
     * <p>Derived from {@link #lifeStageAt}, never stored and never inferred: the model's one age-derived
     * dependency is {@link LifeStage#isAgeDependent()}'s, and this asks that rather than defining a second
     * threshold. Empty is "unknown", which is not "not dependent"; a known adult or elder answers
     * {@code false}; only a known child answers {@code true}.
     *
     * @throws IllegalArgumentException if there is no such person, or {@code at} precedes a known birth
     */
    public Optional<Boolean> isAgeDependentAt(PersonId id, SimulationTime at) {
        return lifeStageAt(id, at).map(LifeStage::isAgeDependent);
    }

    /**
     * The one <b>current</b> spouse, answered from the lower-id endpoint's canonical link.
     *
     * <p>The spouse link is deliberately stored only once. On the owning endpoint this is O(1); on
     * the other endpoint it scans the creation-ordered list, so no reverse map duplicates persisted
     * state.
     *
     * <p><b>"Current" is the whole of the answer, and it is why this method did not change when the
     * lifecycle arrived.</b> A pair that ended — under this version, one whose endpoint died — is not
     * here: the death cleared the link and kept the relationship as one {@code EndedPair}, so an
     * empty answer means "no pair now" rather than "never paired". Who this person has been paired
     * with before is {@code EndedPairs.of}, and no rule reads it.
     */
    public Optional<PersonId> spouseOf(PersonId personId) {
        Objects.requireNonNull(personId, "personId");
        Person person = byId.get(personId);
        if (person == null) {
            return Optional.empty();
        }
        if (person.canonicalSpouse().isPresent()) {
            return person.canonicalSpouse();
        }
        return Optional.ofNullable(spouseOwnerById.get(personId));
    }

    /** Starts the one projection generation currently allowed for this person. */
    public Person beginMaterialization(PersonId id) {
        return replace(require(id).beginMaterialization());
    }

    /** Invalidates any current physical generation while preserving the logical person. */
    public Person endMaterialization(PersonId id) {
        return replace(require(id).endMaterialization());
    }

    /**
     * Marks exactly the current projection dead once, ending any current pair it is in. A stale
     * epoch, an inactive projection or an already-dead person is ignored and leaves the retained
     * identity untouched.
     *
     * <p>This is the physical authority: it refuses anything that cannot prove it is about the
     * generation that is current. {@link #markDead(PersonId, SimulationTime)} reaches the same
     * transition with no projection to prove anything against.
     */
    public Optional<DeathBatch> markDead(PersonId id, long candidateEpoch, SimulationTime at) {
        Objects.requireNonNull(at, "at");
        Person person = require(id);
        return person.acceptsProjection(candidateEpoch)
                ? Optional.of(recordDeathsBatch(List.of(id), at)) : Optional.empty();
    }

    /**
     * Marks a person dead from a logical cause, with no projection to fence.
     *
     * <p>This is the same terminal transition the projection-fenced
     * {@link #markDead(PersonId, long, SimulationTime)} commits — {@link Person#die()} and, for a
     * person in a current pair, {@link Person#withoutCurrentPair()} — reached through the other
     * authority. The fenced variant exists because a physical notification has to prove it is about
     * the generation that is current; this one needs no proof because nothing physical claims
     * anything: the simulation itself decided the person died, whether or not an entity ever
     * existed.
     *
     * <p>An already-dead person is left exactly as they were, so a repeated request cannot append a
     * second terminal state and cannot end their pair twice. An active projection is invalidated by
     * the same transition, because a dead person cannot have an active projection; the adapter
     * discards the stale entity through the existing lifecycle and any later notification from it
     * fails the alive check rather than recording a second death.
     *
     * <p>The time is not decoration. A pair whose endpoint dies here is over at that tick, and this
     * is the only place that knows it.
     */
    public Optional<DeathBatch> markDead(PersonId id, SimulationTime at) {
        Objects.requireNonNull(at, "at");
        Person person = require(id);
        return person.alive() ? Optional.of(recordDeathsBatch(List.of(id), at)) : Optional.empty();
    }

    /**
     * One death run: the records the window killed, and the pairs it ended.
     *
     * <p>Both halves are here because they are <b>one</b> publication: the pair ends exactly when an
     * endpoint dies, so a caller that could see the corpses without the endings would be looking at a
     * world holding a dead man as somebody's current partner. The caller stores the endings in the
     * {@link EndedPairs} collection it owns — this class indexes the current relation, and an ended
     * pair is not current state ({@code docs/adr/0054-relationship-lifecycle.md}).
     *
     * @param dead the killed records, in the order the ids were given, as published
     * @param endedPairs one record per pair this window ended, in the order it met them, each dated
     *     at the tick the death was committed
     */
    public record DeathBatch(List<Person> dead, List<EndedPair> endedPairs) {

        public DeathBatch {
            dead = List.copyOf(Objects.requireNonNull(dead, "dead"));
            endedPairs = List.copyOf(Objects.requireNonNull(endedPairs, "endedPairs"));
        }
    }

    /**
     * Kills <i>k</i> people in one commit, with one rebuild of this collection's snapshots — and ends
     * every current pair the window ends, in the same commit.
     *
     * <p><b>This is the death-shaped sibling of {@link #createBornBatch}, and it exists for one
     * measured reason.</b> {@link #replace} copies the person index and rebuilds the creation-ordered
     * list in full, so a loop of <i>k</i> deaths is <i>k</i> rebuilds of an <i>n</i>-person
     * structure. Measured at a flat ~190 ms per death in a million-identity world — so a window of a
     * hundred deaths is a nineteen-second stall on the server thread, whatever a policy would have
     * chosen. This method pays that rebuild <b>once</b> per call, and the domain semantics of a death
     * are unchanged by doing so: every accepted id becomes the same dead record {@link Person#die}
     * produces, with its id, name, settlement, kinship, birth time, projection history and last
     * occupation retained ({@code docs/adr/0045-batched-canonical-death.md}).
     *
     * <p><b>A death ends the pair its subject is in, and that is one more rewrite in the same
     * publication rather than a second commit.</b> Two things follow that shape everything here.
     * First, the link lives on the <i>lower</i> id, so the endpoint this method has to rewrite may be
     * the <b>survivor</b> — a living person's record, a shape the death batch did not have before.
     * Second, a pair is ended <b>once</b> however many of its endpoints this window kills: two people
     * who die together end one relationship, and the staged carrier set below is what makes the
     * ordered input {@code (A, B)} and {@code (B, A)} produce the same single record.
     *
     * <p><b>Every id must name a living person, and no id may appear twice.</b> The first rule is
     * {@link #require} plus a liveness check, so an unknown or already-dead person is refused here
     * rather than half-applied. The second is a structural guard against the one mistake batching
     * makes newly expressible: a caller that lists the same person twice must not produce two
     * replacements of one record. {@code WorldSimulation} already refuses such a proposal before it
     * reaches here, so this is a backstop rather than a policy, and it throws rather than silently
     * ignoring the repeat because a silent ignore would be a caller bug wearing a no-op's clothes.
     *
     * <p><b>Whole-call atomic, and it cannot half-apply.</b> Every id is resolved, checked for
     * existence, liveness and duplication, every dead record is built, and every ending is computed
     * <b>before</b> any snapshot is replaced, so a bad id anywhere in the list leaves every person
     * alive, every pair current and no ended record written. What follows is snapshot replacement and
     * nothing that can decline.
     *
     * <p><b>No identity is allocated, because death allocates nothing.</b> This method never touches
     * {@code nextId}: a death creates no person, so a refused death consumes no id and leaves no
     * gap, and no relationship allocates an id either.
     *
     * <p><b>What it does not touch.</b> No occupation, no household, no parent link, no settlement
     * and no history: a dead person keeps their last job, their household and their children, and an
     * ended pair is canonical relationship state rather than a second historical fact about a death
     * that already has one.
     *
     * @param ids the people to kill, each naming a distinct living person
     * @param at the tick the deaths happen at, which is also the tick every ended pair is dated at
     * @return the dead records and the ended pairs this window produced
     * @throws IllegalArgumentException if an id names nobody, names somebody already dead, or is
     *     repeated
     */
    public DeathBatch recordDeathsBatch(List<PersonId> ids, SimulationTime at) {
        Objects.requireNonNull(ids, "ids");
        Objects.requireNonNull(at, "at");
        if (ids.isEmpty()) {
            return new DeathBatch(List.of(), List.of());
        }

        // Stage 1: resolve and check everything, build every dead record, touch nothing.
        List<Person> dead = new ArrayList<>(ids.size());
        Set<PersonId> seen = new HashSet<>();
        for (PersonId id : ids) {
            Objects.requireNonNull(id, "personId");
            if (!seen.add(id)) {
                throw new IllegalArgumentException("person " + id.value()
                        + " appears twice in one death batch, which would apply the terminal"
                        + " transition to one record twice");
            }
            Person person = require(id);
            if (!person.alive()) {
                throw new IllegalArgumentException("person " + id.value() + " is already dead");
            }
            dead.add(person.die());
        }

        // Stage 2: every current pair this window ends, read against the state as it was before the
        // batch — nothing is published yet, so `spouseOf` answers about links that are all still
        // there. The carrier is always the lower id, which is what the record's own canonical order
        // gives, so a pair both of whose endpoints die together is staged once and not twice.
        List<EndedPair> ended = new ArrayList<>();
        Set<PersonId> carriers = new HashSet<>();
        for (PersonId id : ids) {
            Optional<PersonId> partner = spouseOf(id);
            if (partner.isEmpty()) {
                continue;
            }
            EndedPair record = new EndedPair(id, partner.orElseThrow(), Optional.of(at));
            if (carriers.add(record.first())) {
                ended.add(record);
            }
        }

        // Stage 3: publish. One copy of the index, one rebuild of the creation-ordered list and one
        // rebuild of the derived spouse index. The dead records go into the new index FIRST, so a
        // person who both dies here and carried the link is cleared once, off the record the death
        // already produced. Nothing after this point can decline.
        Map<PersonId, Person> updatedById = new LinkedHashMap<>(byId);
        for (Person person : dead) {
            updatedById.put(person.id(), person);
        }
        Map<PersonId, PersonId> updatedSpouseOwnerById = new LinkedHashMap<>(spouseOwnerById);
        Set<PersonId> rewritten = new HashSet<>(ids);
        for (EndedPair record : ended) {
            updatedById.put(record.first(), updatedById.get(record.first()).withoutCurrentPair());
            updatedSpouseOwnerById.remove(record.second());
            rewritten.add(record.first());
        }
        List<Person> updatedInOrder = new ArrayList<>(ordered.size());
        for (Person existing : ordered) {
            updatedInOrder.add(rewritten.contains(existing.id())
                    ? updatedById.get(existing.id()) : existing);
        }
        this.byId = immutableSnapshot(updatedById);
        this.ordered = List.copyOf(updatedInOrder);
        this.spouseOwnerById = immutableSnapshot(updatedSpouseOwnerById);

        // The records the caller is handed are the records that were published, so a death fact
        // snapshots the person as the transition left them rather than as they were before it.
        List<Person> published = new ArrayList<>(ids.size());
        for (PersonId id : ids) {
            published.add(updatedById.get(id));
        }
        return new DeathBatch(published, ended);
    }

    /**
     * Invalidates all active projection generations at server load.
     *
     * <p>V0 deliberately does not restore physical ownership across restart. Existing entities keep
     * their old metadata, fail the epoch comparison and discard themselves; the next explicit
     * materialization receives a new epoch and a possibly new entity UUID.
     *
     * @return how many people had an active projection before recovery
     */
    public int invalidateActiveProjections() {
        Map<PersonId, Person> updatedById = null;
        List<Person> updatedInOrder = new ArrayList<>(ordered.size());
        int invalidated = 0;
        for (Person person : ordered) {
            Person updated = person.endMaterialization();
            updatedInOrder.add(updated);
            if (updated != person) {
                invalidated++;
                if (updatedById == null) {
                    updatedById = new LinkedHashMap<>(byId);
                }
                updatedById.put(updated.id(), updated);
            }
        }
        if (updatedById != null) {
            this.byId = immutableSnapshot(updatedById);
            this.ordered = List.copyOf(updatedInOrder);
        }
        return invalidated;
    }

    /**
     * The deliberately small cycle rule: following parent edges upward may never reach the child.
     *
     * <p>This walk terminates because every visit follows one of at most two stored parent ids and
     * the visited set bounds it by the number of people. It also rejects malformed pre-existing
     * cycles during restore.
     */
    private static boolean hasAncestor(PersonId personId, PersonId candidateAncestor,
            Map<PersonId, Person> people) {
        List<PersonId> pending = new ArrayList<>();
        java.util.HashSet<PersonId> visited = new java.util.HashSet<>();
        pending.add(personId);
        while (!pending.isEmpty()) {
            PersonId current = pending.remove(pending.size() - 1);
            if (!visited.add(current)) {
                continue;
            }
            if (current.equals(candidateAncestor)) {
                return true;
            }
            Person person = people.get(current);
            if (person != null) {
                pending.addAll(person.parents());
            }
        }
        return false;
    }

    /**
     * Revalidates cross-person facts before a persisted projection is written. The ordered list
     * supplies deterministic traversal; the map is only an identity lookup.
     */
    public static void validateKinship(Map<PersonId, Person> peopleById, List<Person> ordered) {
        buildSpouseLookup(peopleById, ordered);
    }

    private static Map<PersonId, PersonId> buildSpouseLookup(
            Map<PersonId, Person> peopleById, List<Person> ordered) {
        Objects.requireNonNull(peopleById, "peopleById");
        Objects.requireNonNull(ordered, "ordered");
        Map<PersonId, PersonId> spouseOf = new HashMap<>();
        for (Person person : ordered) {
            Objects.requireNonNull(person, "person");
            if (peopleById.get(person.id()) != person) {
                throw new IllegalArgumentException("person index does not match ordered person "
                        + person.id().value());
            }
            for (PersonId parentId : person.parents()) {
                if (!peopleById.containsKey(parentId)) {
                    throw new IllegalArgumentException("person " + person.id().value()
                            + " references missing parent " + parentId.value());
                }
            }
            person.canonicalSpouse().ifPresent(spouseId -> {
                if (!peopleById.containsKey(spouseId)) {
                    throw new IllegalArgumentException("person " + person.id().value()
                            + " references missing spouse " + spouseId.value());
                }
                if (spouseOf.putIfAbsent(person.id(), spouseId) != null) {
                    throw new IllegalArgumentException("person " + person.id().value()
                            + " has multiple persisted spouse links");
                }
                PersonId previousPartner = spouseOf.putIfAbsent(spouseId, person.id());
                if (previousPartner != null) {
                    throw new IllegalArgumentException("person " + spouseId.value()
                            + " is claimed by more than one persisted spouse pair");
                }
            });
        }
        validateParentAcyclic(peopleById, ordered);
        Map<PersonId, PersonId> spouseOwners = new LinkedHashMap<>();
        for (Person person : ordered) {
            person.canonicalSpouse().ifPresent(spouseId -> spouseOwners.put(spouseId, person.id()));
        }
        return immutableSnapshot(spouseOwners);
    }

    /** Iterative depth-first traversal avoids call-stack limits on a deep but valid lineage. */
    private static void validateParentAcyclic(Map<PersonId, Person> peopleById, List<Person> ordered) {
        Map<PersonId, Byte> state = new HashMap<>(); // 1 = visiting, 2 = complete
        List<PersonId> path = new ArrayList<>();
        Map<PersonId, Integer> nextParentIndex = new HashMap<>();
        for (Person root : ordered) {
            if (state.getOrDefault(root.id(), (byte) 0) == 2) {
                continue;
            }
            path.add(root.id());
            state.put(root.id(), (byte) 1);
            nextParentIndex.put(root.id(), 0);
            while (!path.isEmpty()) {
                PersonId currentId = path.get(path.size() - 1);
                Person current = peopleById.get(currentId);
                int nextIndex = nextParentIndex.get(currentId);
                if (nextIndex == current.parents().size()) {
                    state.put(currentId, (byte) 2);
                    path.remove(path.size() - 1);
                    nextParentIndex.remove(currentId);
                    continue;
                }
                PersonId parentId = current.parents().get(nextIndex);
                nextParentIndex.put(currentId, nextIndex + 1);
                byte parentState = state.getOrDefault(parentId, (byte) 0);
                if (parentState == 1) {
                    throw new IllegalArgumentException("persisted parent links contain an ancestry cycle"
                            + " through person " + parentId.value());
                }
                if (parentState == 0) {
                    state.put(parentId, (byte) 1);
                    path.add(parentId);
                    nextParentIndex.put(parentId, 0);
                }
            }
        }
    }

    private static String describe(Optional<PersonId> spouse) {
        return spouse.map(id -> Long.toString(id.value())).orElse("none");
    }

    /**
     * How a person is named inside a storage-level message.
     *
     * <p>An unnamed person prints as {@code person <id>}, not as a blank and not as a derived
     * {@code Person #<id>} label that could be mistaken for a name somebody has. The id is already
     * the identity, so it is the honest thing to print
     * ({@code docs/adr/0041-name-and-identity-label-semantics.md}).
     */
    private static String describe(Person person) {
        return person.name()
                .map(name -> "\"" + name + "\" (person " + person.id().value() + ")")
                .orElse("person " + person.id().value() + " (name unknown)");
    }

    /** Preserve insertion order in the lookup snapshot as well as in {@link #ordered}. */
    private static <K, V> Map<K, V> immutableSnapshot(Map<K, V> source) {
        return Collections.unmodifiableMap(new LinkedHashMap<>(source));
    }

    /**
     * Commits a whole cohort of routine relocations in one rebuild of the collection.
     *
     * <p>This exists because of a measurement, not a hunch. Every single-person commit here rebuilds
     * the lookup map and the creation-ordered list, so moving N people one at a time is quadratic:
     * at 10,000 people a full cohort boundary costs hundreds of millions of element copies. The
     * daily routine moves the entire eligible population on the same tick, which is the first
     * workload in the model where that is a real cost rather than a theoretical one, so the cohort
     * arrives here precomputed and is applied with one map and one list rebuild.
     *
     * <p>What this is <i>not</i>: a general transaction engine, a mutable collection, or a second way
     * to change a person. It takes moves that the routine has already decided, applies exactly the
     * two person-level rules of {@link #locate} that apply to an authority that is not an operator
     * — the person must be alive, and their projection generation is ended rather than blocked —
     * and it is deterministic in creation order because the moves are keyed by id and applied into
     * the existing order.
     *
     * <p>Ending the projection is the same move logical death makes in the same commit: a person
     * whose logical location has changed may not keep an entity standing at the old one, and the
     * adapter discards a stale generation through the existing lifecycle. The routine is therefore
     * the second authority, after death, that may invalidate a projection as part of a logical
     * change.
     *
     * @return how many people were actually moved; a move to the location a person already holds
     *     is a no-op and is not counted
     */
    public int relocateForRoutine(List<RoutineMove> moves) {
        Objects.requireNonNull(moves, "moves");
        if (moves.isEmpty()) {
            return 0;
        }
        Map<PersonId, PersonLocation> wanted = new LinkedHashMap<>();
        for (RoutineMove move : moves) {
            Objects.requireNonNull(move, "move");
            if (wanted.putIfAbsent(move.personId(), move.location()) != null) {
                throw new IllegalArgumentException("person " + move.personId().value()
                        + " was given two routine moves in one pass");
            }
        }
        Map<PersonId, Person> updatedById = new LinkedHashMap<>(byId);
        List<Person> updatedInOrder = new ArrayList<>(ordered.size());
        int moved = 0;
        for (Person person : ordered) {
            PersonLocation location = wanted.get(person.id());
            if (location == null) {
                updatedInOrder.add(person);
                continue;
            }
            if (!person.alive()) {
                throw new IllegalStateException("a dead person's last semantic location is retained");
            }
            if (person.location().equals(location)) {
                updatedInOrder.add(person);
                continue;
            }
            Person relocated = person.atLocation(location).endMaterialization();
            updatedById.put(relocated.id(), relocated);
            updatedInOrder.add(relocated);
            moved++;
        }
        for (PersonId missing : wanted.keySet()) {
            if (!updatedById.containsKey(missing)) {
                throw new IllegalArgumentException("no person with id " + missing.value());
            }
        }
        this.byId = immutableSnapshot(updatedById);
        this.ordered = List.copyOf(updatedInOrder);
        return moved;
    }

    private Person require(PersonId id) {
        return find(id).orElseThrow(() -> new IllegalArgumentException("no person with id " + id.value()));
    }

    private boolean hasAncestor(PersonId personId, PersonId candidateAncestor) {
        return hasAncestor(personId, candidateAncestor, byId);
    }

    private Person replace(Person person) {
        Map<PersonId, Person> updatedById = new LinkedHashMap<>(byId);
        updatedById.put(person.id(), person);
        List<Person> updatedInOrder = new ArrayList<>(ordered.size());
        for (Person existing : ordered) {
            updatedInOrder.add(existing.id().equals(person.id()) ? person : existing);
        }
        this.byId = immutableSnapshot(updatedById);
        this.ordered = List.copyOf(updatedInOrder);
        return person;
    }
}
