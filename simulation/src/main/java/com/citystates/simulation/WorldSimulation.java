package com.citystates.simulation;

import com.citystates.simulation.building.Building;
import com.citystates.simulation.building.BuildingId;
import com.citystates.simulation.building.BuildingProjection;
import com.citystates.simulation.building.BuildingType;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.building.CellObservation;
import com.citystates.simulation.data.SimulationSnapshot;
import com.citystates.simulation.person.EndedPair;
import com.citystates.simulation.demography.DemographicOutcome;
import com.citystates.simulation.founding.Founding;
import com.citystates.simulation.founding.FoundingHousehold;
import com.citystates.simulation.demography.DemographicTransition;
import com.citystates.simulation.history.PersonBorn;
import com.citystates.simulation.history.PersonDied;
import com.citystates.simulation.history.SettlementFounded;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.FoodSecurity;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.person.BiologicalSex;
import com.citystates.simulation.person.HumanTime;
import com.citystates.simulation.person.LifeStage;
import com.citystates.simulation.person.Occupation;
import com.citystates.simulation.person.OccupationKind;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonDraft;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.person.PersonLocation;
import com.citystates.simulation.person.Persons;
import com.citystates.simulation.person.WorkRoutineSubsystem;
import com.citystates.simulation.resource.ResourceKind;
import com.citystates.simulation.resource.ResourceLedger;
import com.citystates.simulation.settlement.DemographicCoverage;
import com.citystates.simulation.settlement.HouseholdConsumptionSubsystem;
import com.citystates.simulation.settlement.HouseholdFoodAllocation;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementFoodStress;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;

/**
 * The root of the simulation: an ordered set of subsystems plus the clock that drives them.
 *
 * <p>Ownership and lifetime: exactly one instance per running server, owned by the glue module,
 * advanced from the server tick only. There is no global or static accessor here on purpose, so
 * that a second instance (tests, a second world) is always possible.
 *
 * <p>Cost model: a tick advances the clock once and then calls only those subsystems whose
 * declared cadence is due. Nothing in this class iterates the world, and nothing iterates
 * settlements or history either: they are state, not systems, and they cost nothing per tick until
 * some subsystem decides to look at them.
 *
 * <p>This is also where operations that must keep more than one part of the world consistent live.
 * Founding a settlement and recording a person's death each create a state change and its
 * historical fact together, so no caller has to remember to do both.
 *
 * <p><b>And it is where the one statement about who is present is kept singular.</b> A settlement's
 * stored population is a compatibility projection of the living identities that belong to it, so this
 * class reconciles the two at construction — a world that exists is a reconciled world — and keeps
 * them equal inside every operation that creates or kills a person. There is no other writer: the
 * legacy daily step that used to move the count with no identity behind the movement has been retired,
 * so a settlement's count moves only when a Person moves with it, and time passing alone changes
 * nothing. See {@code docs/adr/0035-demographic-authority.md}.
 */
public final class WorldSimulation {

    /**
     * The one phrase a batched death's refusal carries when a person is already dead, and the one
     * phrase the single-death entry shape looks for. It is a constant rather than a literal in two
     * places because the two must not be able to drift: the method has always returned {@code false}
     * for a repeat and thrown for anybody who is not there, and the only thing distinguishing the
     * two in a batch is the reason itself.
     */
    private static final String ALREADY_DEAD = "is already dead";

    private final SimulationContext context;
    private final List<Subsystem> subsystems;
    private final List<Settlements.PopulationCorrection> populationCorrections;

    /**
     * Builds the simulation over a restored world, and reconciles the settlements' population counts
     * to the living identities that belong to them.
     *
     * <p><b>The reconciliation is here rather than at a call site, and that is the design.</b> The
     * counts a file holds are a projection of the identities beside them
     * ({@code docs/adr/0035-demographic-authority.md}), so a world in which the two disagree is a
     * world that has not finished loading. Doing it in this constructor is what makes that
     * unskippable: a {@code WorldSimulation} that exists is already reconciled, so persistence cannot
     * capture a stale count, a subsystem cannot observe one, and a test cannot accidentally measure a
     * world the model does not consider valid. Nothing is created, deleted or recorded by it — see
     * {@link Settlements#reconcileLivingPopulations} for exactly what it refuses to do.
     *
     * <p>It runs before the clock is restored and before any progress is recovered, so the first
     * thing anything can observe is a world whose two statements agree. Where they disagreed, the
     * corrections are kept as {@link #populationCorrections()} for the caller that reports them.
     *
     * @param context the clock, world view, settlements and history handed to subsystems
     * @param subsystems subsystems in a fixed, deterministic order; ids must be unique
     * @throws IllegalArgumentException if a person names a settlement that does not exist, which is a
     *     referential defect rather than a demographic one and is never repaired by guessing
     */
    public WorldSimulation(SimulationContext context, List<Subsystem> subsystems) {
        this.context = Objects.requireNonNull(context, "context");
        this.subsystems = validate(subsystems);
        this.populationCorrections = context.settlements()
                .reconcileLivingPopulations(context.persons().livingCountsBySettlement());
    }

    /**
     * The settlements whose stored population disagreed with their living identities when this world
     * was built, with both numbers, in creation order; empty when the world already agreed.
     *
     * <p>Exposed so the transition is reportable rather than silent: the caller that loads a world is
     * the only place that can say "this settlement's count was 198 and the identities say 34". It is
     * a record of what the load did, not state — nothing in the model reads it, and a corrected world
     * reports nothing on its next load.
     */
    public List<Settlements.PopulationCorrection> populationCorrections() {
        return populationCorrections;
    }

    /**
     * How many living people belong to one settlement, read from the identities themselves.
     *
     * <p><b>This is the authoritative answer to the question</b> — the people are the population
     * ({@code docs/adr/0035-demographic-authority.md}) — and it costs one pass over the people, O(people),
     * allocating nothing. {@link Settlement#population()} is a compatibility projection of it and
     * reads the same number by construction: every commit that changes the identities moves the count
     * in the same operation, so the two agree after every completed demographic operation.
     *
     * <p>Asking this about many settlements in turn is the shape to avoid: it costs the world once per
     * settlement. A caller that needs every settlement's count uses
     * {@link #livingPopulationsBySettlement()}, which is one pass for all of them.
     */
    public long livingPopulationOf(SettlementId settlementId) {
        Objects.requireNonNull(settlementId, "settlementId");
        long living = 0L;
        for (Person person : context.persons().all()) {
            if (person.alive() && person.settlementId().equals(settlementId)) {
                living++;
            }
        }
        return living;
    }

    /**
     * Every settlement's living population, in one pass over the identities: the whole-world form of
     * {@link #livingPopulationOf}. A settlement with no living person is absent, which reads as zero.
     */
    public java.util.Map<SettlementId, Long> livingPopulationsBySettlement() {
        return context.persons().livingCountsBySettlement();
    }

    /**
     * The subsystems in dispatch order, with the declared order of each.
     *
     * <p>Exposed so the ordering a simulation enforces is a thing an operator or a test can read
     * rather than infer. See {@link Subsystem#order()}.
     */
    public List<String> subsystemOrder() {
        return subsystems.stream()
                .map(subsystem -> subsystem.order() + ":" + subsystem.id())
                .toList();
    }

    /** The most recent tick this simulation has processed. */
    public long tickCount() {
        return context.time().tick();
    }

    /** Subsystem ids in dispatch order, for startup logging and diagnostics. */
    public List<String> subsystemIds() {
        return subsystems.stream().map(Subsystem::id).toList();
    }

    /** The world's settlements. Owned by the context; this is a convenience accessor for the glue. */
    public Settlements settlements() {
        return context.settlements();
    }

    /** The world's people. Owned by the context and never advanced merely because they exist. */
    public Persons persons() {
        return context.persons();
    }

    /**
     * The world's buildings. Owned by the context. Construction is advanced by a subsystem on its
     * own coarse cadence, and a building's projection advances only when the glue asks for work.
     */
    public Buildings buildings() {
        return context.buildings();
    }

    /**
     * The world's households. Owned by the context, and like people and buildings they are state
     * rather than a system: nothing advances them, and a household's members and home change only
     * when a domain operation below says so.
     */
    public Households households() {
        return context.households();
    }

    /**
     * What one settlement holds of one resource.
     *
     * <p>A question, and an answer of zero is the point rather than a shortcut: a settlement that
     * has never been credited, and a settlement that spent everything it had, both hold nothing, and
     * both must read the same. An unknown settlement answers zero too, for the reason
     * {@link Settlements#resourcesOf} gives — a report about a stale id must not crash, while every
     * operation below refuses one.
     *
     * <p>Nothing here reads the world. A settlement whose every chunk is unloaded answers exactly
     * as one whose chunks are all resident, because the ledger holds no quantity that could be read
     * from a chest.
     */
    public long resourceQuantity(SettlementId settlementId, ResourceKind kind) {
        return context.settlements().resourcesOf(Objects.requireNonNull(settlementId, "settlementId"))
                .map(resources -> resources.quantity(Objects.requireNonNull(kind, "kind")))
                .orElse(0L);
    }

    /**
     * The whole ledger one settlement holds, or empty for an unknown settlement.
     *
     * <p>Reported in {@link ResourceKind} declaration order whatever order the quantities were
     * credited in, so a restored settlement and a fresh one print the same list.
     */
    public Optional<ResourceLedger> resourcesOf(SettlementId settlementId) {
        return context.settlements().resourcesOf(Objects.requireNonNull(settlementId, "settlementId"));
    }

    /**
     * Adds resources to a settlement's ledger.
     *
     * <p>The first of the two operations that move a resource, and deliberately the whole of
     * "a settlement has more of something": there is no production, no gathering, no yield, no
     * labour and no item involved. A caller — an operator command today, a production system later —
     * states an amount and the model records it. What a settlement may be credited and by whom is
     * the question a later slice answers; this one answers only whether the arithmetic is honest.
     *
     * <p><b>A refused credit changes nothing.</b> The amount is required to be positive, and a
     * credit that would carry the quantity past what a {@code long} can hold is refused rather than
     * wrapped or saturated. Both refusals are decided by the ledger before the settlement record
     * is replaced, so the world is left byte-for-byte as it was — see
     * {@code docs/adr/0022-resource-ledger.md}. The two are different exception types on purpose: a
     * non-positive amount is a bad request and an overflow is a number the model cannot represent,
     * and a caller may reasonably treat them differently.
     *
     * <p>No history fact is recorded: a credit is an accounting movement, not a fact about the
     * world, and history means "this was recorded" rather than "this happened" — see
     * {@code docs/adr/0006-world-history.md}.
     *
     * @return the settlement as it now stands
     * @throws IllegalArgumentException if the settlement is unknown or the amount is not positive
     * @throws ArithmeticException if the result would not fit a {@code long}, which the ledger's
     *     {@link Math#addExact} reaches
     */
    public Settlement creditResource(SettlementId settlementId, ResourceKind kind, long amount) {
        return context.settlements().creditResource(Objects.requireNonNull(settlementId, "settlementId"),
                Objects.requireNonNull(kind, "kind"), amount);
    }

    /**
     * Takes resources from a settlement's ledger, refusing rather than clamping.
     *
     * <p>The same refusal rule as {@link #creditResource} for a non-positive amount, plus the one
     * that matters most: a settlement never spends what it does not have. A debit larger than the
     * quantity held is an error with the ledger unchanged, not a partial draw and not a silent
     * clamp to zero, because an account that quietly goes to zero when asked for more is the one
     * accounting bug worth designing the type against. Spending exactly what is held is legal and
     * leaves a zero quantity, which is a state that can be read rather than inferred.
     *
     * <p>No history fact is recorded, for the same reason as the credit.
     *
     * @return the settlement as it now stands
     * @throws IllegalArgumentException if the settlement is unknown, the amount is not positive, or
     *     the settlement holds fewer units than are asked for
     */
    public Settlement debitResource(SettlementId settlementId, ResourceKind kind, long amount) {
        return context.settlements().debitResource(Objects.requireNonNull(settlementId, "settlementId"),
                Objects.requireNonNull(kind, "kind"), amount);
    }

    /** The world's history. Owned by the context; this is a convenience accessor for the glue. */
    public WorldHistory history() {
        return context.history();
    }

    /**
     * How much food one settlement's households will ask for at the next daily boundary.
     *
     * <p>A question with no side effect, asked in the same terms
     * {@link HouseholdConsumptionSubsystem} will spend: one unit per living member of every
     * household in the settlement. It delegates rather than recounting, so an operator reading a
     * settlement's balance here and the pass that runs afterwards cannot disagree about it — a
     * diagnostic that predicts a number the model then produces by different arithmetic is worse
     * than no diagnostic at all.
     *
     * <p>Deliberately a linear walk of the world's households rather than a per-settlement index:
     * this is an inspection path and a test path, never the daily pass, and an index built to
     * serve a command is a data structure the simulation does not need. The pass derives every
     * settlement's demand in one walk instead.
     *
     * <p>An unknown settlement answers zero, and so does a settlement with no households, including
     * one whose living people belong to no household at all — the stated V0 limitation, which
     * makes a settlement's demand a lower bound on the people it contains.
     */
    public long dailyFoodDemandOf(SettlementId settlementId) {
        return HouseholdConsumptionSubsystem.dailyDemandOf(context,
                Objects.requireNonNull(settlementId, "settlementId"));
    }

    /**
     * How many living household members one settlement has.
     *
     * <p>The count behind {@link #dailyFoodDemandOf}, and deliberately the same number under the V0
     * rate of one unit per living member. Reported separately so an operator can see the population
     * the demand is derived from, and so the gap between the two — people who belong to no
     * household and therefore demand nothing — is visible rather than implied.
     */
    public long livingHouseholdMembersOf(SettlementId settlementId) {
        return HouseholdConsumptionSubsystem.livingMemberCountOf(context,
                Objects.requireNonNull(settlementId, "settlementId"));
    }

    /**
     * How one settlement's food would be divided between its households on the next daily boundary.
     *
     * <p>A question, not an operation: nothing is allocated, nothing is debited and no state is
     * remembered. It answers "if the day ended right now, who would get what", which is what an
     * operator asking why a settlement is short needs, and what a test needs to assert the policy
     * without waiting for a tick.
     *
     * <p>It is a recomputation rather than a remembered result on purpose. An allocation is a pure
     * function of the households, the people and the ledger, so there is nothing to cache and nothing
     * that could go stale. <b>After a boundary has run the store is already debited</b>, so this
     * reports what the <i>next</i> pass would do from the current position — which is the useful
     * reading, and the one the command states.
     *
     * <p>An unknown settlement answers an empty allocation rather than throwing, for the reason
     * {@link #dailyFoodDemandOf} gives: a report about a stale id must not crash, while every
     * operation that would change the world refuses one.
     */
    public HouseholdFoodAllocation foodAllocationOf(SettlementId settlementId) {
        return HouseholdConsumptionSubsystem.allocationOf(context,
                Objects.requireNonNull(settlementId, "settlementId"));
    }

    /**
     * What one household's most recent daily food allocation was, and how long it has been short.
     *
     * <p>A question, not an operation: it reads the household's own record and changes nothing.
     * Answers {@link FoodSecurity#UNOBSERVED} for a household that has never completed a daily
     * allocation, which is what a household loaded from a file written before this state existed
     * gets — an absence of observation, not a zero, because "we do not know" and "we know and it was
     * nothing" are different facts.
     */
    public FoodSecurity foodSecurityOf(HouseholdId householdId) {
        Objects.requireNonNull(householdId, "householdId");
        return context.households().find(householdId)
                .map(Household::foodSecurity)
                .orElse(FoodSecurity.UNOBSERVED);
    }

    /**
     * One settlement's current food stress, as a view over its households' own records.
     *
     * <p>A question, not an operation: it reads what the households already remember and changes
     * nothing. It is derived on demand and remembered nowhere — a pure function of canonical state,
     * so a save and a reload of that state produce this value identically and there is nothing to
     * cache or persist. See {@link SettlementFoodStress} for what each number means and, as
     * importantly, what it does not: no famine label, no score, and no claim that anyone named in it
     * personally went without.
     *
     * <p>An unknown settlement answers an empty view rather than throwing, for the reason
     * {@link #foodAllocationOf} gives: a report about a stale id must not crash, while every
     * operation that would change the world refuses one.
     */
    public SettlementFoodStress foodStressOf(SettlementId settlementId) {
        Objects.requireNonNull(settlementId, "settlementId");
        return SettlementFoodStress.of(settlementId,
                () -> context.households().all().stream()
                        .filter(household -> household.settlementId().equals(settlementId))
                        .iterator(),
                household -> HouseholdConsumptionSubsystem.livingMembers(context, household));
    }

    /**
     * One settlement's current demographic coverage: its aggregate population beside the persistent
     * identities that represent it, the living/dead and householded/unhouseholded splits, and the
     * exact signed gap between the two counts.
     *
     * <p>A question, not an operation: it reads the settlement, the people and the households and
     * changes nothing, creates nobody, forms no household and records no fact. The result is derived
     * on demand and remembered nowhere — a pure function of canonical state, so a save and a reload
     * of that state produce it identically and there is nothing to cache or persist. See
     * {@link DemographicCoverage} for what the gap means and, as importantly, what it does not: it
     * observes the mismatch between the two independently built representations and deliberately
     * does not reconcile them.
     *
     * <p><b>An unknown settlement answers empty rather than a zero-filled view, and that is a
     * deliberate departure from the sibling food views.</b> {@link #foodStressOf} and
     * {@link #foodAllocationOf} can answer an empty view for a stale id because an empty set of
     * households is a truthful answer: nothing was found, and every field they carry is a count over
     * that nothing. This view's headline number is the settlement's own aggregate population, which
     * exists only on a real settlement record. Answering zero for a missing settlement would
     * invent a real-looking settlement with nobody in it — exactly the fabricated result this
     * query exists to refuse. So the convention followed is {@link Settlements#resourcesOf}: empty
     * for an unknown id, while a report about a stale id still must not crash.
     */
    public Optional<DemographicCoverage> demographicCoverageOf(SettlementId settlementId) {
        Objects.requireNonNull(settlementId, "settlementId");
        return context.settlements().find(settlementId).map(settlement -> DemographicCoverage.of(
                settlementId, settlement.population(),
                () -> context.persons().all().stream()
                        .filter(person -> person.settlementId().equals(settlementId))
                        .iterator(),
                () -> context.households().all().stream()
                        .filter(household -> household.settlementId().equals(settlementId))
                        .iterator()));
    }

    /**
     * The world's random seed, as loaded from persistence or as supplied at construction.
     *
     * <p>Read-only. There is deliberately no way to reseed a running world: the seed identifies the
     * world's random history, and changing it mid-life would silently fork that history in two.
     * See {@code docs/adr/0010-deterministic-randomness.md}.
     */
    public long randomSeed() {
        return context.random().seed();
    }

    /**
     * Founds a settlement at the current simulation time, and records that it happened.
     *
     * <p>This is the operation, rather than a convenience on top of one: the settlement and its
     * historical fact are created together here because a settlement that exists with no record of
     * having been founded is a world whose history has a hole in it, and nothing outside this method
     * should have to remember that.
     *
     * <p>{@link Settlements#create} remains the raw storage primitive and records nothing; calling it
     * directly is how tests build worlds, and it deliberately bypasses history so that the two paths
     * can be told apart.
     *
     * <p><b>Founding creates no people.</b> The settlement's population is a projection of the
     * identities that belong to it, so a freshly founded settlement holds none and reads zero; the
     * hundred people the old founding path asserted are exactly the second ontology
     * {@code docs/adr/0035-demographic-authority.md} removes. Nothing here manufactures identities,
     * records a birth or fills a demographic gap: a settlement's people arrive through the identity
     * operations that actually create people.
     *
     * @param name the settlement's display name
     * @param location where it is; the dimension is part of the location
     * @return the settlement that was founded
     */
    public Settlement foundSettlement(String name, WorldPosition location) {
        Settlement settlement = context.settlements().create(name, context.time(), location);
        context.history().record(new SettlementFounded(settlement.foundedAt(), settlement));
        return settlement;
    }

    /**
     * Creates a person associated with an existing settlement, with an unknown birth time.
     *
     * <p>This is the developer path, deliberately distinct from {@link #birthPerson}: it records no
     * birth, claims no parents and joins no household, and a person it creates has no birth time at
     * all. That is what lets a test or an operator make an abstract adult without pretending a birth
     * happened, and it is why a birth fact can never point at one of these.
     *
     * <p>The caller's {@code biologicalSex} is recorded verbatim, including
     * {@link Optional#empty()}. Nothing here infers it from the name, the settlement or anything
     * else: an identity created here is an assertion by the caller about somebody who does not exist
     * yet, and an assertion the model made on the caller's behalf would be a fabrication.
     */
    public Person createPerson(String name, SettlementId settlementId,
            Optional<BiologicalSex> biologicalSex) {
        return createPerson(Optional.of(name), settlementId, biologicalSex);
    }

    /**
     * Creates one person whose human name the caller either states or does not know.
     *
     * <p>{@code Optional.empty()} means exactly one thing: <b>the model does not know what this
     * person is called.</b> It is not a request for a generated name, and nothing here produces one
     * from the id, the settlement, the household or the clock — a person without a name is a person
     * the world has no name for, and that is a state the model can hold honestly
     * ({@code docs/adr/0041-name-and-identity-label-semantics.md}). {@link PersonId} is unaffected
     * and remains the whole of machine identity.
     */
    public Person createPerson(Optional<String> name, SettlementId settlementId,
            Optional<BiologicalSex> biologicalSex) {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(settlementId, "settlementId");
        if (!context.settlements().find(settlementId).isPresent()) {
            throw new IllegalArgumentException("no settlement with id " + settlementId.value());
        }
        Person person = context.persons().create(name, settlementId, biologicalSex);
        context.settlements().applyLivingPopulationChanges(Map.of(settlementId, 1L));
        return person;
    }

    /**
     * Creates a cohort of persistent identities in one commit: every draft is validated first, then
     * the identities are allocated in request order and the people collection is rebuilt once.
     *
     * <p><b>This is engine infrastructure, not a demographic rule.</b> It answers "make there be n
     * people here" and decides nothing about where they came from. The created people are ordinary
     * persistent persons with an unknown birth time, no parents, no spouse, no household, no home,
     * no occupation and no historical fact — every one of those remains what it was: acquired later,
     * through the domain operation that owns it, or never. A cohort is emphatically <i>not</i> a
     * birth, and no {@code PersonBorn} fact is recorded, because no birth happened. Each draft's
     * biological sex is recorded exactly as the draft stated it, so a cohort may create known and
     * unknown people in one commit without the model inventing a distribution between them.
     *
     * <p>It exists because creating people one at a time through {@code person create} is quadratic:
     * each single commit copies the whole collection, so growing a population to <i>n</i> costs
     * <i>n²</i>-ish. {@code Persons.createCohort} is the one-rebuild commit that fixes it; the
     * measurement and the numbers are in {@code docs/PERFORMANCE.md}.
     *
     * <p><b>Whole-request validation.</b> Every draft's settlement is resolved before a single
     * identity is allocated, so one unknown settlement refuses the batch rather than creating the
     * part of it that happened to be valid. The people collection then applies the same rule to
     * names, and refuses the batch the same way. In both cases nothing is created, no identity is
     * consumed and no collection has been touched — there is no partial cohort and no silent skip.
     *
     * <p><b>What the cohort does move is the settlement's population count</b>, by exactly the number
     * of identities it created, in one commit over the settlements it touched: the count is a
     * projection of the living identities, and these are living identities
     * ({@code docs/adr/0035-demographic-authority.md}). That is the whole of the demographic effect —
     * no representation gap is "closed" by it, because there is no longer a gap to close: the count
     * was reconciled to the identities at load and follows them from then on.
     *
     * @return the created people, in request order
     * @throws IllegalArgumentException if a settlement named by any draft does not exist, or if any
     *     draft's name is one the model refuses
     */
    public List<Person> createPeople(List<PersonDraft> drafts) {
        Objects.requireNonNull(drafts, "drafts");
        for (PersonDraft draft : drafts) {
            Objects.requireNonNull(draft, "draft");
            if (!context.settlements().find(draft.settlementId()).isPresent()) {
                throw new IllegalArgumentException(
                        "no settlement with id " + draft.settlementId().value());
            }
        }
        List<Person> created = context.persons().createCohort(drafts);
        context.settlements().applyLivingPopulationChanges(livingIdentitiesBySettlement(created));
        return created;
    }

    /**
     * Commits a whole founding plan: the world's initial human population, the households it begins
     * in, and the spouse pairs it begins with — as one transaction, or not at all.
     *
     * <h2>Founders are initial state, not births</h2>
     *
     * <p>A founder is a person who existed before this world's recorded history began. So the people
     * created here carry a known {@code birthAt} each and <b>no</b> {@code PersonBorn} fact, no
     * parents, and no other history of any kind: a forty-year-old present at the world's first tick
     * is not a birth that happened there, and a fact claiming it would be a false statement about
     * the past rather than a convenient one
     * ({@code docs/adr/0006-world-history.md}, {@code docs/adr/0046-founding-population-research.md}).
     * <b>"No parents" means the model does not know their parents</b>, not that they had none — a
     * parent link is a witnessed biological claim, and this one is not going to invent prehistory.
     *
     * <h2>All or nothing, and that includes identity</h2>
     *
     * <p>Founding is not a recurring demographic window, so it does not report per-founder outcomes
     * and does not commit the valid part of a malformed plan. Thirty-seven founders committed,
     * founder thirty-eight refused, thirty-nine to fifty skipped is not a refusal — it is an
     * accidental society built out of bad initialization data, and a worse outcome than founding
     * nothing. So the plan is judged whole first and written whole second, and a refusal leaves
     * persons, households, settlements and history exactly as they were with <b>no identity
     * consumed</b>, so a later corrected plan allocates the same ids the failed one would have.
     *
     * <h2>The four phases, and why publication cannot fail part-way</h2>
     *
     * <ol>
     *   <li><b>Validate the request.</b> Every founder's name, birth time and settlement; every
     *       household's settlement and members; that no founder is claimed by two households; that
     *       each household's members belong to that household's settlement. Nothing is mutated, and
     *       no id is allocated.
     *   <li><b>Allocate and commit identities.</b> {@link Persons#createFounders} computes the
     *       prospective ids, builds every final record, resolves the plan-local founder references
     *       and stages the canonical spouse links — all before it replaces a snapshot, so a pair that
     *       refers to nobody or gives a founder a second spouse is refused here with nothing stored.
     *   <li><b>Move the population counts.</b> One {@code applyLivingPopulationChanges} carrying
     *       {@code +the number of founders in each affected settlement}, through the same projection
     *       every other demographic commit uses.
     *   <li><b>Create the households and their membership.</b> One household commit and one
     *       membership commit, both already-staged operations.
     * </ol>
     *
     * <p><b>Nothing after step 2 can refuse.</b> The count move can only decline for a settlement
     * that is not there, and every named settlement was checked in step 1; its deltas are positive,
     * so it cannot reach the below-zero floor either. Household creation can only decline for a null
     * settlement id, also checked in step 1. Membership can only decline for an unknown household —
     * the ones just created — or a member already in one, and a founder is brand new and the plan
     * forbids naming them twice. That is the whole of the proof, and it is why no transaction
     * manager, rollback log or compensating write exists here: the batched birth commit already
     * needed exactly this argument, and adding infrastructure for it a second time would be the
     * generalized machinery this model keeps refusing.
     *
     * <h2>What this refuses that an ordinary creation would not</h2>
     *
     * <p><b>The world must have no people in it.</b> Founding means initial population; allowing it
     * against a populated world would let a duplicated or malformed bootstrap inject strangers into a
     * living civilization, each carrying an asserted age the model never witnessed and a history
     * with a hole where an arrival should be. This is a safety invariant of the mechanism, not the
     * activation rule: <i>whether</i> and <i>when</i> a world is founded belongs to the bootstrap,
     * and this method is never called automatically by anything
     * ({@code docs/adr/0047-batched-founding-commit.md}).
     *
     * <p><b>A founder cannot be born after the world is.</b> A {@code birthAt} later than the
     * current clock is refused outright — not clamped forward, not rounded, and not quietly
     * converted into an unknown age, which would turn a caller bug into a person no demographic rule
     * can reason about. {@link SimulationTime} already refuses a negative tick, so a birth time
     * before the world's origin is structurally impossible rather than merely discouraged.
     *
     * <p><b>Nothing about the founding is enforced by fertility.</b> A spouse pair is a canonical
     * relationship the plan states, and a relationship is not a biological capacity: two people may
     * be recorded as married whether or not fertility would ever consider them
     * ({@code docs/adr/0043-fertility-v1-policy.md}). Likewise a household states co-residence and
     * nothing else — never parentage, kinship or dependency — and a founder's biological sex is
     * recorded exactly as the plan stated it, including unknown, without being inferred from
     * anything.
     *
     * <h2>What it does not do</h2>
     *
     * <p>It creates no settlement, moves no clock, registers no subsystem, and stores no marker that
     * a founding happened: afterwards a founder is an ordinary {@link Person} with a
     * {@link PersonId}, a name that may be unknown, a birth time, a household and a spouse, and
     * nothing that marks them out. Whether this is ever called, and with what population, is
     * bootstrap and policy work that this method deliberately knows nothing about.
     *
     * @param founding the whole plan; an empty founder list is a no-op
     * @return the created people, in founder order, which is also their id order
     * @throws IllegalArgumentException if the world already has people, a founder's name is one the
     *     model refuses, a birth time is later than the current clock, a named settlement does not
     *     exist, a founder reference names nobody, a founder is claimed by two households or joined
     *     to the wrong settlement's household, or a pair is self-referential or conflicting.
     *     Nothing is created and no identity is consumed.
     */
    public List<Person> commitFounding(Founding founding) {
        Objects.requireNonNull(founding, "founding");
        List<Persons.Founder> founders = founding.founders();
        if (founders.isEmpty()) {
            return List.of();
        }
        if (!context.persons().isEmpty()) {
            throw new IllegalArgumentException("a founding commit creates a world's initial population, but this"
                    + " world already holds " + context.persons().size() + " people; founding is initial state"
                    + " and cannot augment an existing civilization");
        }
        SimulationTime now = context.time();
        int size = founders.size();

        // --- stage 1: judge the whole plan against the world as it is right now ---------------------
        //
        // Every check that can decline runs here, before a single id is allocated or a single
        // snapshot is replaced, so that reaching the end of this section means the rest is a
        // sequence of commits that are already known to succeed.
        for (int ordinal = 0; ordinal < size; ordinal++) {
            Persons.Founder founder = Objects.requireNonNull(founders.get(ordinal), "founder");
            // The same rule the record constructor applies, asked here so that one bad name is a
            // refusal of the whole plan rather than a thrown exception out of the identity commit.
            Person.validateProposedName(founder.name());
            if (founder.birthAt().tick() > now.tick()) {
                throw new IllegalArgumentException("founder " + ordinal + " is dated at tick "
                        + founder.birthAt().tick() + " but the world is at tick " + now.tick()
                        + ", so the plan asks for a person born after the world already is");
            }
            if (context.settlements().find(founder.settlementId()).isEmpty()) {
                throw new IllegalArgumentException("no settlement with id "
                        + founder.settlementId().value());
            }
        }

        // `householdOf` answers "which plan household already claimed this founder", so the second
        // claim is caught rather than silently producing a person in two households. An array, not a
        // map: the key is the ordinal, and nothing here may depend on hash iteration order.
        int[] householdOf = new int[size];
        Arrays.fill(householdOf, -1);
        for (int index = 0; index < founding.households().size(); index++) {
            FoundingHousehold household =
                    Objects.requireNonNull(founding.households().get(index), "household");
            if (context.settlements().find(household.settlementId()).isEmpty()) {
                throw new IllegalArgumentException("no settlement with id "
                        + household.settlementId().value() + " for founding household " + index);
            }
            if (household.members().isEmpty()) {
                throw new IllegalArgumentException("founding household " + index + " names no members;"
                        + " a founding household exists to group founders, and one with nobody in it"
                        + " is a plan defect rather than an initial state");
            }
            for (Persons.FounderRef member : household.members()) {
                int ordinal = foundingOrdinal(member, size);
                SettlementId memberSettlement = founders.get(ordinal).settlementId();
                if (!memberSettlement.equals(household.settlementId())) {
                    throw new IllegalArgumentException("founder " + ordinal + " belongs to settlement "
                            + memberSettlement.value() + " but founding household " + index
                            + " belongs to settlement " + household.settlementId().value());
                }
                if (householdOf[ordinal] != -1) {
                    throw new IllegalArgumentException("founder " + ordinal + " is in founding household "
                            + householdOf[ordinal] + " and cannot also be in founding household " + index);
                }
                householdOf[ordinal] = index;
            }
        }

        // The pairs are handed over as they were written. Persons owns the canonical-link rules, and
        // it refuses a bad one before it stores anything, so there is nothing to pre-judge here.
        List<Persons.FounderPair> pairs = new ArrayList<>(founding.spousePairs().size());
        for (Founding.SpousePair pair : founding.spousePairs()) {
            Objects.requireNonNull(pair, "spousePair");
            pairs.add(new Persons.FounderPair(pair.first(), pair.second()));
        }

        // --- stage 2: the identity commit, which builds and refuses before it stores anything ------
        List<Person> committed = context.persons().createFounders(founders, pairs);

        // --- stage 3: publication, in an order where no step can decline ----------------------------
        //
        // The demographic half goes first for the reason the single birth has always given: a world
        // that stopped between the two would hold a count claiming people who do not exist. Every
        // founder is a living person, so the projection moves by exactly the number committed into
        // each settlement — grouped, one commit, no anonymous population and nothing to reconcile
        // afterwards.
        context.settlements().applyLivingPopulationChanges(livingIdentitiesBySettlement(committed));

        // The households and their membership are initial state about where people live, not
        // demographics, and they are the last thing written because they are the only part that
        // needs the identities to exist first.
        List<SettlementId> householdSettlements = new ArrayList<>(founding.households().size());
        for (FoundingHousehold household : founding.households()) {
            householdSettlements.add(household.settlementId());
        }
        List<Household> created = context.households().createBatch(householdSettlements);

        Map<HouseholdId, List<PersonId>> joining = new LinkedHashMap<>();
        for (int index = 0; index < founding.households().size(); index++) {
            List<PersonId> members = new ArrayList<>(founding.households().get(index).members().size());
            for (Persons.FounderRef member : founding.households().get(index).members()) {
                members.add(committed.get(foundingOrdinal(member, size)).id());
            }
            joining.put(created.get(index).id(), List.copyOf(members));
        }
        context.households().addMembers(joining);
        return committed;
    }

    /**
     * The index of one founder in a plan, checked against the plan's own size.
     *
     * <p>A reference that names nobody is a plan defect. It is caught here, while nothing has been
     * written, rather than surviving to become a relationship that silently never existed.
     */
    private static int foundingOrdinal(Persons.FounderRef ref, int size) {
        Objects.requireNonNull(ref, "founder");
        if (ref.ordinal() < 0 || ref.ordinal() >= size) {
            throw new IllegalArgumentException("founding plan refers to founder " + ref.ordinal()
                    + " but the plan holds " + size + " founders");
        }
        return ref.ordinal();
    }

    /**
     * Brings a new person into the world by birth: one identity, a known birth time, both parents, a
     * household and one historical fact, committed together.
     *
     * <p>This is a domain transaction rather than five separate operations because a half-born person
     * would be a person the model cannot describe. Every condition is checked before anything is
     * written — the household and both parents exist, the parents are distinct and alive, and history
     * can accept a fact dated now — and a refusal changes nothing at all: no identity is consumed, no
     * record is created, no membership moves and no fact is appended. The pre-checks are exactly the
     * rules the individual operations would apply, made here because this is the only place that can
     * see all five pieces at once. The person is born at the current simulation time, never at a time
     * a caller chooses, and joins the household's settlement because that membership is part of the
     * same commit.
     *
     * <p>The commit is one pass per collection: the newborn's record is constructed once with both
     * parents already present, so the people collection is rebuilt once instead of once per relation,
     * and the household is rebuilt once. That is the whole of the birth path's measured cost — one
     * copy-on-write snapshot each of people and households, plus an append — and the composition it
     * replaced is kept honest by an equivalence test beside the birth tests. See
     * {@code docs/PERFORMANCE.md}.
     *
     * <p>A parent needs no other relationship to the birth: not a spouse of the other parent, not a
     * member of the newborn's household, and not even a member of the newborn's settlement. The model
     * records that two ids are the parents of a third, and nothing more — which is what keeps this
     * operation from smuggling in a family rule nobody decided.
     *
     * <p><b>The newborn's biological sex is the caller's, and the transaction records it without
     * judging it.</b> The clock knows when a birth happened and never who the child is, so the value
     * is an argument — which may be {@link Optional#empty()}, as it is for a founding population and
     * an imported history. And the transaction does <b>not</b> check that the two parents could
     * produce this child: that predicate belongs to `Roadmap II / Campaign A`'s fertility policy,
     * and a birth recorded here may be a founding, an import or a command, none of which is a
     * conception. A world holding such a birth is correct, not a defect.
     *
     * <p><b>What a future autonomous policy must address its draw by.</b> The id of the newborn does
     * not exist until this method allocates it, and a refused birth consumes none, so a draw keyed on
     * a prospective id would have to guess a number that may never be issued — that is the
     * circularity this argument exists to close, and it is why the transaction does not reserve or
     * expose an id to make one possible. The address is instead the pair and the window: the
     * canonical pair id, the evaluation window's boundary tick, and that pair's own birth ordinal
     * within the window, taken through
     * {@code SimulationContext.demography().draw(..)} exactly as every other addressed draw is. No
     * traversal order, no id, no mutable RNG state and nothing about the newborn is involved, so the
     * same window yields the same value whether or not the commit succeeds, and a restart cannot
     * produce a second opportunity. See {@code docs/adr/0040-reproductive-identity.md}.
     *
     * <p><b>The newborn's name is the caller's, and an unknown name is a legitimate one.</b> The
     * transaction records what it is told and never invents: a caller that states no name gets a
     * person the model does not know the name of, which is the honest state for a child a fertility
     * rule created and a placeholder would have been a lie. **No condition of this transaction
     * requires a name** — the household, the parents, their distinctness and their liveness are the
     * conditions, exactly as before — and a refused birth consumes no identity either way, so an
     * unnamed proposal that is refused leaves nothing behind at all. The newborn remains referable by
     * {@link PersonId} and by nothing else, and a surface that needs a label for them derives one
     * from it at display time. See
     * {@code docs/adr/0041-name-and-identity-label-semantics.md}.
     *
     * <p><b>The dead-parent rule, stated rather than implied:</b> a dead person cannot be recorded as
     * a parent of somebody born later. A death is final and a person who has died cannot be part of a
     * birth that happens after it; the model's other rule about the dead points the same way, because
     * a dead person cannot join a household either. Kinship already guarantees that a dead person
     * keeps the relationships they had — this rule is about acquiring a new one.
     *
     * @return the newborn, already persistent and already part of the world's history
     * @throws IllegalArgumentException if the household or either parent is unknown, the parents are
     *     the same person or either is dead, or history cannot accept a fact dated now
     */
    public Person birthPerson(String name, Optional<BiologicalSex> biologicalSex,
            PersonId firstParentId, PersonId secondParentId, HouseholdId householdId) {
        Objects.requireNonNull(name, "name");
        return birthPerson(Optional.of(name), biologicalSex, firstParentId, secondParentId, householdId);
    }

    public Person birthPerson(Optional<String> name, Optional<BiologicalSex> biologicalSex,
            PersonId firstParentId,
            PersonId secondParentId, HouseholdId householdId) {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(firstParentId, "firstParentId");
        Objects.requireNonNull(secondParentId, "secondParentId");
        Objects.requireNonNull(householdId, "householdId");
        Objects.requireNonNull(biologicalSex, "biologicalSex");
        DemographicOutcome outcome = commitBirthBatch(List.of(new DemographicTransition.Birth(name,
                biologicalSex, firstParentId, secondParentId, householdId))).get(0);
        if (outcome instanceof DemographicOutcome.Refused refused) {
            throw new IllegalArgumentException(refused.reason());
        }
        return ((DemographicOutcome.Committed) outcome).person();
    }

    /**
     * Commits a window of births as one batch, returning one outcome per proposal in proposal order.
     *
     * <p><b>There is one birth rule, and this is it.</b> {@link #birthPerson} is this method with a
     * list of one, so a single birth and a window of births are two entry shapes into the same
     * validation and the same commit rather than two implementations that could drift
     * ({@code docs/adr/0042-batched-canonical-birth.md}).
     *
     * <p><b>Why the batch exists.</b> A fertility window proposes births together, and each birth
     * separately copies the person index, the creation-ordered list and the household collection —
     * <i>k</i> rebuilds of an <i>n</i>-person structure, the product rather than the sum. Measured at
     * 29–32 seconds for a thousand births in a hundred-thousand-identity world, one at a time. This
     * method pays each of those rebuilds <b>once</b> per call.
     *
     * <p><b>What is validated, and against what.</b> Every universal canonical birth condition, and
     * nothing beyond them: the household exists, both parents exist, they are distinct, both are
     * alive, a supplied name and a supplied classification are ones the model accepts, and history can
     * accept a fact dated now. <b>It does not judge whether the two parents could produce this
     * child</b> — that is fertility policy, and this transaction also serves a founding population, an
     * import and operator tooling, only one of which has a notion of compatibility.
     *
     * <p><b>Every proposal is judged against the state as it was when this call began</b>, not against
     * the newborns earlier in the list. That is not a shortcut; for a run of births it is the same
     * answer a sequence of single births would give, because <b>no birth's validation can depend on
     * an earlier accepted birth</b>:
     * <ul>
     *   <li>a birth kills nobody, so a parent's liveness is unchanged by any earlier birth;</li>
     *   <li>a newborn's id is allocated here, so no proposal can name a parent who does not yet
     *       exist — a caller has no way to predict the id the transaction will hand out;</li>
     *   <li>each newborn is a fresh id belonging to no household, so adding it cannot conflict with
     *       any earlier addition;</li>
     *   <li>every fact in the run is dated at the same tick, and the history guard declines only a
     *       fact dated <i>before</i> the newest one.</li>
     * </ul>
     *
     * <p><b>Publication is staged, then all-or-nothing.</b> Every proposal is inspected, the accepted
     * ones are turned into records, household memberships and settlement deltas, and only then are
     * the four collections replaced. Nothing is published until every fallible step has already
     * succeeded, so a refused proposal — or a structural failure in any part of the staging — leaves
     * the world exactly as it was rather than half a window applied.
     *
     * <p><b>Ids are contiguous over the accepted subset.</b> A refused proposal consumes no identity,
     * so one refused birth between two accepted ones does not leave a gap.
     *
     * @param births the proposed births, in the order they should be attempted
     * @return one outcome per proposal, in that same order
     */
    public List<DemographicOutcome> commitBirthBatch(List<DemographicTransition.Birth> births) {
        Objects.requireNonNull(births, "births");
        if (births.isEmpty()) {
            return List.of();
        }
        SimulationTime now = context.time();

        // --- stage 1: judge every proposal against the state as it was when this call began -----
        //
        // `outcomes` holds one slot per proposal, in proposal order, and is written once at the end;
        // `acceptedAt` remembers which slots the accepted proposals claimed, so a window that refuses
        // half its births still returns exactly one outcome per input in input order.
        List<DemographicOutcome> outcomes = new ArrayList<>(Collections.nCopies(births.size(), null));
        List<DemographicTransition.Birth> accepted = new ArrayList<>(births.size());
        List<Integer> acceptedAt = new ArrayList<>(births.size());
        Map<HouseholdId, Household> householdsTouched = new LinkedHashMap<>();
        for (int index = 0; index < births.size(); index++) {
            DemographicTransition.Birth birth = Objects.requireNonNull(births.get(index), "birth");
            try {
                Household household = requireHousehold(birth.householdId());
                householdsTouched.putIfAbsent(household.id(), household);
                Person first = requirePerson(birth.firstParentId());
                Person second = requirePerson(birth.secondParentId());
                if (first.id().equals(second.id())) {
                    throw new IllegalArgumentException("a birth needs two distinct parents, but person "
                            + first.id().value() + " was named twice");
                }
                requireLivingParent(first);
                requireLivingParent(second);
                // A name the model refuses is refused here rather than at the commit, so that one bad
                // name is one refused birth and not a thrown exception that takes the whole window
                // with it. It calls the same rule the record constructor calls.
                Person.validateProposedName(birth.name());
                accepted.add(birth);
                acceptedAt.add(index);
            } catch (IllegalArgumentException refused) {
                outcomes.set(index, new DemographicOutcome.Refused(birth,
                        refused.getMessage() == null
                                ? refused.getClass().getSimpleName() : refused.getMessage()));
            }
        }
        if (accepted.isEmpty()) {
            return List.copyOf(outcomes);
        }

        // History must be able to take a fact dated now, checked once for the whole run: every fact
        // in it is dated at the same tick, and the guard declines only a fact dated before the newest
        // one, so deciding it per proposal would decide it identically k times.
        Optional<SimulationTime> blockedBy = context.history().latestAt()
                .filter(latest -> latest.tick() > now.tick());
        if (blockedBy.isPresent()) {
            for (int position = 0; position < accepted.size(); position++) {
                outcomes.set(acceptedAt.get(position), new DemographicOutcome.Refused(
                        accepted.get(position), "cannot record a birth at tick " + now.tick()
                        + " because history already holds a fact at tick "
                        + blockedBy.orElseThrow().tick()));
            }
            return List.copyOf(outcomes);
        }

        // --- stage 2: build everything that can still be built from the pre-batch state ---------
        List<Persons.BornChild> children = new ArrayList<>(accepted.size());
        Map<SettlementId, Long> deltas = new LinkedHashMap<>();
        for (DemographicTransition.Birth birth : accepted) {
            SettlementId settlementId = householdsTouched.get(birth.householdId()).settlementId();
            children.add(new Persons.BornChild(settlementId, birth.name(),
                    List.of(birth.firstParentId(), birth.secondParentId()), birth.biologicalSex()));
            deltas.merge(settlementId, 1L, Long::sum);
        }
        // The deltas name settlements; checked here rather than at the commit, because the count of a
        // settlement that is not there is not a delta.
        for (Map.Entry<SettlementId, Long> delta : deltas.entrySet()) {
            if (context.settlements().find(delta.getKey()).isEmpty()) {
                throw new IllegalStateException("no settlement with id " + delta.getKey().value()
                        + " to move " + delta.getValue() + " born people into");
            }
        }

        // --- stage 3: publish, in an order where every step is already known to succeed ----------
        //
        // Every check that can decline ran in stage 1, and every record is built in stage 2 from data
        // that is now final, so what follows is snapshot replacement and nothing else. The demographic
        // half goes first for the reason the single birth has always given: one more living person
        // exists, so the projection of living people says one more, and a world that somehow stopped
        // between the two would never hold a count claiming a person who does not exist. Household
        // membership and the facts follow, because they are not demographic.
        List<Person> newborns = context.persons().createBornBatch(now, children);
        context.settlements().applyLivingPopulationChanges(deltas);
        Map<HouseholdId, List<PersonId>> joining = new LinkedHashMap<>();
        for (int position = 0; position < accepted.size(); position++) {
            joining.computeIfAbsent(accepted.get(position).householdId(), id -> new ArrayList<>())
                    .add(newborns.get(position).id());
        }
        context.households().addMembers(joining);
        for (int position = 0; position < accepted.size(); position++) {
            Person newborn = newborns.get(position);
            context.history().record(new PersonBorn(now, newborn));
            outcomes.set(acceptedAt.get(position),
                    new DemographicOutcome.Committed(accepted.get(position), newborn));
        }
        return List.copyOf(outcomes);
    }

    /** Assigns one existing parent to an existing child, preserving parent assignment order. */
    public Person assignParent(PersonId childId, PersonId parentId) {
        return context.persons().assignParent(childId, parentId);
    }

    /** Establishes an exclusive, symmetric spouse relationship between two existing people. */
    public Person establishSpouse(PersonId firstId, PersonId secondId) {
        return context.persons().establishSpouse(firstId, secondId);
    }

    /**
     * Establishes a whole window of canonical spouse pairs in one commit, one outcome per request.
     *
     * <p>The domain entry point for the batched canonical pair commit, and the shape a pairing rule
     * will call: it is a thin delegation to {@link Persons#establishSpousesBatch} and adds no rule of
     * its own, because no part of establishing a pair is a decision about a settlement, a household or
     * the clock. It records no fact, moves nobody between households and allocates no identity
     * ({@code docs/adr/0052-batched-canonical-pair-commit.md}).
     */
    public List<Persons.PairOutcome> establishSpousesBatch(List<Persons.PairFormation> pairs) {
        return context.persons().establishSpousesBatch(pairs);
    }

    /** The assigned parent ids, in their explicit order; empty for an unknown person. */
    public Optional<List<PersonId>> parentsOf(PersonId childId) {
        return context.persons().parentsOf(childId);
    }

    /** The children naming this person as a parent, in person creation order. */
    public Optional<List<PersonId>> childrenOf(PersonId parentId) {
        return context.persons().childrenOf(parentId);
    }

    /** A person's current spouse, equally queryable from either endpoint. */
    public Optional<PersonId> spouseOf(PersonId personId) {
        return context.persons().spouseOf(personId);
    }

    /**
     * The stored semantic location for an existing person, if that person exists.
     *
     * <p>The value is a closed discriminator plus, only for a home, a household id: the settlement
     * variant names the settlement the person already belongs to, and duplicates nothing. Resolving
     * it to a logical building anchor or a physical surface position is a separate query, and
     * loadedness never changes this answer.
     */
    public Optional<PersonLocation> locationOf(PersonId personId) {
        return context.persons().locationOf(personId);
    }

    /**
     * Places one person at the settlement they already belong to.
     *
     * <p>The settlement id is taken from the person rather than accepted from the caller, so the
     * operation cannot quietly place somebody in another settlement. It is idempotent for a living
     * person; after death the last semantic location is terminal and cannot be changed, and that
     * refusal does not depend on where they are — a dead person already at their settlement is
     * refused too, rather than reported as a no-op.
     *
     * @throws IllegalArgumentException if the person does not exist
     * @throws IllegalStateException if the person is dead
     */
    public Person placePersonAtSettlement(PersonId personId) {
        Person person = requirePerson(Objects.requireNonNull(personId, "personId"));
        if (context.settlements().find(person.settlementId()).isEmpty()) {
            throw new IllegalArgumentException("person " + personId.value()
                    + " references missing settlement " + person.settlementId().value());
        }
        return context.persons().placeAtSettlement(personId);
    }

    /**
     * Places a person at the home of the one household they belong to.
     *
     * <p>The household is the canonical reference: its optional building id and the building's
     * settlement/anchor are resolved from their owners. A person may not claim a home belonging to
     * another settlement, no-home households do not provide a home location, and physical building
     * completion, projection or chunk loadedness is irrelevant to this logical operation.
     *
     * @throws IllegalArgumentException if the person or household is unknown, the person is not a
     *     member, the household has no home, or the household does not match the person's settlement
     * @throws IllegalStateException if the person is dead, or is materialized, so that a logical
     *     location and an entity can never disagree about where the person is
     */
    public Person placePersonAtHome(PersonId personId, HouseholdId householdId) {
        Objects.requireNonNull(personId, "personId");
        Objects.requireNonNull(householdId, "householdId");
        Person person = requirePerson(personId);
        Household household = requireHousehold(householdId);
        if (!household.isMember(personId)) {
            throw new IllegalArgumentException("person " + personId.value()
                    + " is not a member of household " + householdId.value());
        }
        if (!person.settlementId().equals(household.settlementId())) {
            throw new IllegalArgumentException("person " + personId.value() + " belongs to settlement "
                    + person.settlementId().value() + " but household " + householdId.value()
                    + " belongs to settlement " + household.settlementId().value());
        }
        BuildingId home = household.home().orElseThrow(() ->
                new IllegalArgumentException("household " + householdId.value() + " has no home"));
        Building building = context.buildings().find(home).orElseThrow(() ->
                new IllegalArgumentException("household " + householdId.value()
                        + " references missing building " + home.value()));
        if (!building.type().mayServeAsHome()) {
            throw new IllegalArgumentException("building " + home.value()
                    + " cannot serve as a household home");
        }
        if (!person.settlementId().equals(building.settlementId())) {
            throw new IllegalArgumentException("person " + personId.value() + " belongs to settlement "
                    + person.settlementId().value() + " but home building " + home.value()
                    + " belongs to settlement " + building.settlementId().value());
        }
        return context.persons().placeAtHome(personId, householdId);
    }

    /**
     * Places one person at the workplace their occupation names.
     *
     * <p>The location itself stores no building: the workplace is the one on the occupation, so this
     * operation validates that reference rather than accepting another one. Eligibility is the
     * routine's own definition, reached through the same static check the daily pass uses — a
     * person is only put at work if the routine would eventually put them there, so the two cannot
     * disagree about who may be at work.
     *
     * <p>As with the other two placements, an active projection is refused rather than silently
     * discarded, because an operator moving a visible person is a deliberate action. The routine,
     * which is a logical authority rather than an operator, ends the projection in the same commit
     * instead; see {@link Persons#relocateForRoutine}.
     *
     * @throws IllegalArgumentException if the person does not exist, or is not eligible for the
     *     routine: no occupation, an occupation with no workplace, a workplace that is missing, in
     *     another settlement or not a kind that may be worked in, or no household with a usable home
     * @throws IllegalStateException if the person is dead or is materialized
     */
    public Person placePersonAtWork(PersonId personId) {
        Person person = requirePerson(Objects.requireNonNull(personId, "personId"));
        if (!WorkRoutineSubsystem.eligible(context, person)) {
            throw new IllegalArgumentException("person " + personId.value() + " is not eligible to be at"
                    + " work: the routine needs a living person with an occupation at a workplace in"
                    + " their own settlement, and a household with a home in it");
        }
        return context.persons().placeAtWork(personId);
    }

    /**
     * Whether this person takes part in the daily work routine, and therefore may be placed at
     * work. A question, not an operation: it answers from the person's own records and asks the
     * world nothing.
     */
    public boolean followsWorkRoutine(PersonId personId) {
        return context.persons().find(Objects.requireNonNull(personId, "personId"))
                .map(person -> WorkRoutineSubsystem.eligible(context, person))
                .orElse(false);
    }

    /**
     * Resolves a stored semantic location to a physical-neutral horizontal anchor.
     *
     * <p>Settlement locations use their settlement anchor. Home locations follow the one canonical
     * chain person → household → building → anchor. Work locations follow person → occupation →
     * workplace building → anchor, which is the same number of hops through the same records and
     * stores one fewer id. No scan, world query or loaded-state check is involved in any of them.
     * Empty means the location references cannot currently be resolved, a state the persisted
     * document constructor and the operations refuse.
     */
    public Optional<WorldPosition> locationAnchor(PersonId personId) {
        Person person = context.persons().find(Objects.requireNonNull(personId, "personId")).orElse(null);
        return person == null ? Optional.empty() : locationAnchorForCurrent(person);
    }

    /** Resolves the semantic anchor for a person from a current ordered-person snapshot. */
    public Optional<WorldPosition> locationAnchor(Person person) {
        Objects.requireNonNull(person, "person");
        requireCurrentPerson(person);
        return locationAnchorForCurrent(person);
    }

    private Optional<WorldPosition> locationAnchorForCurrent(Person person) {
        if (person.location() instanceof PersonLocation.AtSettlement) {
            return context.settlements().find(person.settlementId()).map(Settlement::location);
        }
        if (person.location() instanceof PersonLocation.AtWork) {
            return workplaceAnchorOf(person);
        }
        if (person.location() instanceof PersonLocation.AtHome atHome) {
            Household household = context.households().find(atHome.householdId()).orElse(null);
            if (household == null || !household.isMember(person.id())
                    || !person.settlementId().equals(household.settlementId())) {
                return Optional.empty();
            }
            return household.home().flatMap(context.buildings()::find)
                    .filter(building -> building.settlementId().equals(person.settlementId()))
                    .map(Building::anchor);
        }
        throw new IllegalStateException("unknown person location " + person.location());
    }

    /**
     * The workplace anchor of a person who is at work: the building their occupation names, if that
     * building still exists, is still theirs and may still be worked in.
     *
     * <p>Every condition was already checked when the occupation was assigned and again by the saved
     * document, so the empty case is a state those rules refuse to produce — and it is returned as
     * empty rather than as a settlement anchor, because quietly standing a worker at the settlement
     * would hide a broken reference behind a plausible position.
     */
    private Optional<WorldPosition> workplaceAnchorOf(Person person) {
        return workplaceBuildingOf(person).map(Building::anchor);
    }

    /** The workplace building of a person who is at work, if it exists and is still theirs to work in. */
    private Optional<Building> workplaceBuildingOf(Person person) {
        return person.occupation().workplace()
                .flatMap(context.buildings()::find)
                .filter(building -> building.settlementId().equals(person.settlementId()))
                .filter(building -> building.type().mayServeAsWorkplace());
    }

    /**
     * Resolves the anchor used for automatic materialization, or empty when an AT_HOME location's
     * building is still constructing or has a partial/conflicted projection. A logically complete,
     * never-projected home is allowed: the adapter resolves a safe surface position at its logical
     * anchor without requiring its blocks to exist. The location itself remains valid in every one
     * of these cases.
     */
    public Optional<WorldPosition> materializationAnchor(PersonId personId) {
        Person person = context.persons().find(Objects.requireNonNull(personId, "personId")).orElse(null);
        return person == null ? Optional.empty() : materializationAnchorForCurrent(person);
    }

    /** Resolves physical-safe anchor readiness from a current ordered-person snapshot. */
    public Optional<WorldPosition> materializationAnchor(Person person) {
        Objects.requireNonNull(person, "person");
        requireCurrentPerson(person);
        return materializationAnchorForCurrent(person);
    }

    private Optional<WorldPosition> materializationAnchorForCurrent(Person person) {
        if (person.location() instanceof PersonLocation.AtSettlement) {
            return locationAnchorForCurrent(person);
        }
        if (person.location() instanceof PersonLocation.AtWork) {
            return workplaceBuildingOf(person)
                    .filter(WorldSimulation::isReadyToMaterializeAt)
                    .map(Building::anchor);
        }
        if (person.location() instanceof PersonLocation.AtHome atHome) {
            Household household = context.households().find(atHome.householdId()).orElse(null);
            if (household == null || !household.isMember(person.id())
                    || !person.settlementId().equals(household.settlementId())) {
                return Optional.empty();
            }
            return household.home().flatMap(context.buildings()::find)
                    .filter(building -> building.settlementId().equals(person.settlementId()))
                    .filter(WorldSimulation::isReadyToMaterializeAt)
                    .map(Building::anchor);
        }
        throw new IllegalStateException("unknown person location " + person.location());
    }

    /**
     * Whether a person may be physically represented at this building now.
     *
     * <p>Construction must be logically complete and the projection must be neither partial nor
     * conflicted, which is the same gate a home passes and for the same reason: a partly placed
     * structure is not a place to stand, and refusing to place a person there defers their physical
     * representation without touching their logical location. A complete but never-projected
     * building is allowed through, because the anchor is logical and the adapter resolves a surface
     * from it.
     */
    private static boolean isReadyToMaterializeAt(Building building) {
        if (!building.construction().isComplete()) {
            return false;
        }
        var status = building.projection().status();
        return status != BuildingProjection.Status.IN_PROGRESS && status != BuildingProjection.Status.CONFLICTED;
    }

    /**
     * The occupation one person holds, if that person exists.
     *
     * <p>A person with no occupation answers {@link Occupation#unassigned()}, not nothing, because
     * that is a state the model records rather than a gap in it.
     */
    public Optional<Occupation> occupationOf(PersonId personId) {
        return context.persons().occupationOf(Objects.requireNonNull(personId, "personId"));
    }

    /**
     * The one operation that gives, replaces or takes away a person's occupation.
     *
     * <p>It validates the references and nothing else. A workplace, when the occupation has one,
     * must be a building this world holds, must belong to the person's own settlement, and must be a
     * kind of building that may be worked in — the last is the one check that is a placeholder
     * today, because the only building type answers yes. Assignment changes the person's record and
     * nothing else: no household, no parent or spouse link, no semantic location, no building's
     * construction or projection.
     *
     * <p>No entity is involved and none is required. A person nobody has ever materialized, in a
     * settlement whose chunks have never loaded, takes a job exactly as a materialized one does.
     *
     * @throws IllegalArgumentException if the person does not exist, or the workplace is missing, is
     *     in another settlement, or is not a kind of building that may be worked in
     * @throws IllegalStateException if the person is dead, whose last occupation is retained —
     *     whether the request would give them a job, replace the one they had, or take even an
     *     existing {@code unassigned} away
     */
    public Person assignOccupation(PersonId personId, Occupation occupation) {
        Objects.requireNonNull(personId, "personId");
        Objects.requireNonNull(occupation, "occupation");
        Person person = requirePerson(personId);
        BuildingId workplace = occupation.workplace().orElse(null);
        if (workplace != null) {
            Building building = context.buildings().find(workplace).orElseThrow(() ->
                    new IllegalArgumentException("no building with id " + workplace.value()
                            + " to work at"));
            if (!person.settlementId().equals(building.settlementId())) {
                throw new IllegalArgumentException("person " + personId.value() + " belongs to settlement "
                        + person.settlementId().value() + " but building " + workplace.value()
                        + " belongs to settlement " + building.settlementId().value());
            }
            if (!building.type().mayServeAsWorkplace()) {
                throw new IllegalArgumentException("building " + workplace.value() + " is a "
                        + building.type() + " and cannot be a workplace");
            }
        }
        return context.persons().assignOccupation(personId, occupation);
    }

    /**
     * Takes a person's occupation away, leaving them unassigned.
     *
     * <p>Exactly {@link #assignOccupation} with {@link Occupation#unassigned()}, and named because
     * "assign nobody" is not a thing an operator should have to spell. It is idempotent for a
     * living person, and it is refused for a dead person for the same reason it is refused to give
     * them a job: a corpse keeps the occupation it died with, so even clearing an already
     * unassigned one is refused rather than reported as a no-op.
     */
    public Person clearOccupation(PersonId personId) {
        return assignOccupation(Objects.requireNonNull(personId, "personId"), Occupation.unassigned());
    }

    /**
     * The living workers of one settlement, in creation order.
     *
     * <p>Derived from the people themselves, so a settlement's labor is whatever its living people
     * currently hold, and the two cannot disagree. Dead people keep their occupation on the record
     * and are absent from this answer. An unknown settlement answers an empty list: this is a
     * question about the world, not an operation on it.
     */
    public List<Person> workersIn(SettlementId settlementId) {
        return context.persons().workersIn(Objects.requireNonNull(settlementId, "settlementId"));
    }

    /**
     * The living workers of one settlement holding one kind of occupation, in creation order.
     *
     * <p>{@link OccupationKind#UNASSIGNED} answers empty: not having a role is the absence of labor,
     * not a kind of it.
     */
    public List<Person> workersOfKind(SettlementId settlementId, OccupationKind kind) {
        return context.persons().workersOfKind(Objects.requireNonNull(settlementId, "settlementId"),
                Objects.requireNonNull(kind, "kind"));
    }

    /**
     * The living workers holding their occupation at one building, in creation order.
     *
     * <p>No settlement argument: a workplace belongs to one settlement, and the assignment rules
     * keep a worker and their workplace in the same one, so this cannot answer with anybody from
     * elsewhere.
     */
    public List<Person> workersAtWorkplace(BuildingId workplace) {
        return context.persons().workersAtWorkplace(Objects.requireNonNull(workplace, "workplace"));
    }

    /**
     * How many ticks a person has lived at a given simulation time; empty when their birth time is
     * unknown.
     *
     * <p>This is a query, not an operation: it reads the person's stored birth and subtracts it from
     * the supplied time. Nothing in the simulation ages anybody, and no subsystem visits people to
     * make them older — a person with a known birth becomes older because time moved, at any
     * population size and with no per-tick work.
     *
     * @throws IllegalArgumentException if there is no such person, or {@code at} precedes a known
     *     birth
     */
    public OptionalLong lifetimeAt(PersonId id, SimulationTime at) {
        return context.persons().lifetimeAt(id, at);
    }

    /**
     * How old a person is at a given simulation time, in human days and years; empty when their birth
     * time is unknown.
     *
     * <p>The human reading of a lifetime, and a query rather than an operation: the age is derived from
     * the stored birth tick and the time supplied, so asking ages nobody, time passing does no work per
     * person, and no subsystem visits people to make them older. The conversion itself is
     * {@link HumanTime}'s, defined once for the whole model.
     *
     * @throws IllegalArgumentException if there is no such person, or {@code at} precedes a known birth
     */
    public Optional<HumanTime.Age> ageAt(PersonId id, SimulationTime at) {
        return context.persons().ageAt(id, at);
    }

    /**
     * How old a person is now, in human days and years; empty when their birth time is unknown.
     *
     * <p>{@link #ageAt} at the current tick, which is the question a rule, a view or an operator
     * almost always has.
     *
     * <p>A stage is asked the same way and at the same tick: {@link #lifeStageOf} is this age, read by
     * the one policy in {@link LifeStage}.
     */
    public Optional<HumanTime.Age> ageOf(PersonId id) {
        return ageAt(id, context.time());
    }

    /**
     * The coarse life stage a person is in at a given simulation time; empty when their birth time is
     * unknown.
     *
     * <p>The one path from a stored birth to a stage: {@link #ageAt} answers the age and
     * {@link LifeStage#at} is the policy that reads it, so no domain subtracts a birth from a tick to
     * decide who is a child and two adulthoods cannot coexist. This is a query, not an operation —
     * advancing past a stage boundary rewrites no person, records no fact and schedules nothing.
     *
     * @throws IllegalArgumentException if there is no such person, or {@code at} precedes a known birth
     */
    public Optional<LifeStage> lifeStageAt(PersonId id, SimulationTime at) {
        return context.persons().lifeStageAt(id, at);
    }

    /**
     * The coarse life stage a person is in now; empty when their birth time is unknown.
     *
     * <p>{@link #lifeStageAt} at the current tick, which is the question a rule, a view or an operator
     * almost always has.
     */
    public Optional<LifeStage> lifeStageOf(PersonId id) {
        return lifeStageAt(id, context.time());
    }

    /**
     * Whether a person is age-dependent at a given simulation time; empty only when their birth time is
     * unknown.
     *
     * <p>Derived from {@link #lifeStageAt} rather than from a second threshold, so the model has one
     * meaning of age dependency. Empty is "unknown" and is not "not dependent".
     */
    public Optional<Boolean> isAgeDependentAt(PersonId id, SimulationTime at) {
        return context.persons().isAgeDependentAt(id, at);
    }

    /** Whether a person is age-dependent now; empty when their birth time is unknown. */
    public Optional<Boolean> isAgeDependent(PersonId id) {
        return isAgeDependentAt(id, context.time());
    }

    /**
     * Starts one new physical projection generation for an existing person.
     *
     * <p>The core allocates only the logical fencing token. The adapter may then create an entity;
     * no entity type, UUID or world position enters the simulation.
     */
    public Person materializePerson(PersonId id) {
        return context.persons().beginMaterialization(id);
    }

    /** Invalidates the current physical projection generation without removing the logical person. */
    public Person dematerializePerson(PersonId id) {
        return context.persons().endMaterialization(id);
    }

    /**
     * Records the death of the one projection epoch that is current for this logical person.
     *
     * <p>The state transition and its historical fact are committed together by this domain
     * operation. Entity state is never copied over a person. A stale epoch, an inactive projection
     * or a duplicate death notification is ignored, so this method is idempotent. This is the
     * physical authority and it refuses anything that cannot prove it is current;
     * {@link #recordLogicalDeath} reaches the same terminal state with no projection to prove
     * anything against.
     *
     * @return whether this call recorded the transition and its fact
     */
    public boolean recordPersonDeath(PersonId id, long projectionEpoch) {
        var batch = context.persons().markDead(id, projectionEpoch, context.time());
        if (batch.isEmpty()) {
            return false;
        }
        Persons.DeathBatch deaths = batch.orElseThrow();
        // The pair — when there is one — ends in the same publication as the death, before the
        // settlement count and the fact. Nothing between these steps can decline, which is what makes
        // "a dead person is nobody's current partner" an invariant of the commit rather than a
        // promise about the order a caller happens to use.
        context.endedPairs().record(deaths.endedPairs());
        Person died = deaths.dead().get(0);
        context.settlements().applyLivingPopulationChanges(Map.of(died.settlementId(), -1L));
        context.history().record(new PersonDied(context.time(), died));
        return true;
    }

    /**
     * Records the death of a person from a logical cause, with no projection to fence.
     *
     * <p>This is the same terminal transition the fenced {@link #recordPersonDeath} commits — the
     * retained person becomes dead and inactive, and exactly one {@code PersonDied} fact is appended
     * at the current simulation time — reached through the other authority. The fenced path exists
     * because a physical notification must prove it is about the projection generation that is
     * current; this path needs no proof, because nothing physical claims anything: the simulation
     * itself has decided that the person died, whether or not an entity ever existed. If a projection
     * is active, the same commit invalidates it, the adapter discards the stale entity through the
     * existing lifecycle, and a later death notification from it cannot append a second fact.
     *
     * <p>It is deliberately not a mortality rule. Nothing calls it on a cadence, no age, lifespan,
     * cause or roll is consulted, and no subsystem can reach it from inside {@code tick}; it is the
     * domain operation a later mortality system would call, and a developer command calls it today.
     *
     * @return whether this call recorded the transition and its fact; a person who is already dead is
     *     left exactly as they were, so a repeated request appends no second fact
     * @throws IllegalArgumentException if there is no such person
     */
    public boolean recordLogicalDeath(PersonId id) {
        DemographicOutcome outcome = commitDeathBatch(
                List.of(new DemographicTransition.Death(id))).get(0);
        if (outcome instanceof DemographicOutcome.Committed committed) {
            return true;
        }
        DemographicOutcome.Refused refused = (DemographicOutcome.Refused) outcome;
        // The single-death contract has always thrown for somebody who is not there, and returned
        // false for somebody who is already dead. A batch reports both as refusals, so this restores
        // the distinction the method's own return type and callers have always relied on: the
        // exception is the transaction's own message, and the false is a no-op, not an error.
        if (refused.reason().contains(ALREADY_DEAD)) {
            return false;
        }
        throw new IllegalArgumentException(refused.reason());
    }

    /**
     * Commits a window of deaths as one batch, returning one outcome per proposal in proposal order.
     *
     * <p><b>There is one death rule, and this is it.</b> {@link #recordLogicalDeath} is this method
     * with a list of one, so a single death and a window of deaths are two entry shapes into the
     * same validation and the same commit rather than two implementations that could drift
     * ({@code docs/adr/0045-batched-canonical-death.md}).
     *
     * <p><b>Why the batch exists.</b> A death reaches {@code Persons.replace}, which copies the
     * person index and rebuilds the creation-ordered list in full, so <i>k</i> deaths in one window
     * are <i>k</i> rebuilds of an <i>n</i>-person structure. Measured at a flat ~190 ms per death in
     * a million-identity world: a hundred deaths is a nineteen-second stall on the server thread. This
     * method pays each rebuild <b>once</b> per call.
     *
     * <p><b>What is validated, and against what.</b> That the person exists and is alive — nothing
     * else. A death has no household to validate, no parents to check, no name to accept and no
     * classification to read, because a death is a terminal transition on a record that already
     * exists and is already known to the model.
     *
     * <p><b>Every proposal is judged against the state as it was when this call began, plus the
     * deaths already accepted earlier in this same call.</b> That distinction is the whole reason the
     * batch needs a staged set where a birth batch does not: a birth's validity can never depend on
     * an earlier accepted birth, so the birth batch is judged against one pre-batch world, but
     * <b>a death's validity absolutely does</b> — a person killed earlier in the same run is already
     * dead by the time their second proposal is judged. Judging every proposal against liveness as it
     * was before the call would accept the same person twice, write two {@code PersonDied} facts for
     * one human and decrement the settlement twice. So the accepted ids are tracked and a repeat is
     * refused with the same reason a repeat across separate calls gets, which is what makes a batch
     * of duplicates answer exactly as a sequence of single deaths would.
     *
     * <p><b>No identity is allocated.</b> A death creates no person, so there is no id to hand out,
     * no gap to leave, and a refused death consumes nothing at all.
     *
     * <p><b>Publication is staged, then all-or-nothing, and this closes a hole the single-death path
     * had.</b> History can refuse a fact dated before its newest entry, and it does so by throwing.
     * The old path marked the person dead and decremented the settlement <i>before</i> calling
     * {@code record}, so a history guard could leave a world with a dead person and no fact for them.
     * The guard is now consulted once for the whole run, before anything is touched, exactly as the
     * birth batch does; a run it blocks is refused as a whole. What remains after that check is
     * snapshot replacement and {@code history().record} of facts dated at the current tick, which is
     * the one value the guard has already cleared.
     *
     * <p><b>Households, spouses and parent links are not touched at all.</b> A dead person keeps
     * their household affiliation and their canonical spouse link, because those are historical
     * facts rather than current state, and the one place a household is counted asks
     * {@code livingMembers} rather than trusting the roster. Tidy-up of either is a relationship or
     * consequence policy that does not exist.
     *
     * @param deaths the proposed deaths, in the order they should be attempted
     * @return one outcome per proposal, in that same order
     */
    public List<DemographicOutcome> commitDeathBatch(List<DemographicTransition.Death> deaths) {
        Objects.requireNonNull(deaths, "deaths");
        if (deaths.isEmpty()) {
            return List.of();
        }
        SimulationTime now = context.time();

        // --- stage 1: judge every proposal against the pre-batch state and the deaths already taken --
        List<DemographicOutcome> outcomes = new ArrayList<>(Collections.nCopies(deaths.size(), null));
        List<PersonId> accepted = new ArrayList<>(deaths.size());
        List<Integer> acceptedAt = new ArrayList<>(deaths.size());
        Set<PersonId> staged = new HashSet<>();
        for (int index = 0; index < deaths.size(); index++) {
            DemographicTransition.Death death = Objects.requireNonNull(deaths.get(index), "death");
            try {
                Person person = requirePerson(death.personId());
                if (!person.alive() || !staged.add(person.id())) {
                    outcomes.set(index, new DemographicOutcome.Refused(death, "person "
                            + death.personId().value() + " " + ALREADY_DEAD
                            + ", so this death recorded nothing"));
                    continue;
                }
                accepted.add(person.id());
                acceptedAt.add(index);
            } catch (IllegalArgumentException refused) {
                outcomes.set(index, new DemographicOutcome.Refused(death,
                        refused.getMessage() == null
                                ? refused.getClass().getSimpleName() : refused.getMessage()));
            }
        }
        if (accepted.isEmpty()) {
            return List.copyOf(outcomes);
        }

        // History must be able to take a fact dated now, checked once for the whole run and BEFORE
        // anything is published. Every fact here is dated at the same tick, so deciding it per
        // proposal would decide it identically k times, and deciding it late would let a refusal
        // arrive after the people were already dead.
        Optional<SimulationTime> blockedBy = context.history().latestAt()
                .filter(latest -> latest.tick() > now.tick());
        if (blockedBy.isPresent()) {
            for (int position = 0; position < accepted.size(); position++) {
                int slot = acceptedAt.get(position);
                outcomes.set(slot, new DemographicOutcome.Refused(deaths.get(slot),
                        "cannot record a death at tick " + now.tick()
                                + " because history already holds a fact at tick "
                                + blockedBy.orElseThrow().tick()));
            }
            return List.copyOf(outcomes);
        }

        // --- stage 2: build everything that can still be built from the pre-batch state ---------
        // Every settlement the deltas name is checked here rather than at the commit, because the
        // count of a settlement that is not there is not a delta, and because a settlement whose
        // count would go below zero is an invariant violation that must propagate rather than be
        // converted into a refusal that looks like a policy disagreement.
        Map<SettlementId, Long> deltas = new LinkedHashMap<>();
        for (PersonId id : accepted) {
            deltas.merge(requirePerson(id).settlementId(), -1L, Long::sum);
        }
        for (Map.Entry<SettlementId, Long> delta : deltas.entrySet()) {
            Settlement settlement = context.settlements().find(delta.getKey())
                    .orElseThrow(() -> new IllegalArgumentException("no settlement with id "
                            + delta.getKey().value() + " to move a death out of"));
            if (settlement.population() + delta.getValue() < 0L) {
                throw new IllegalStateException("settlement " + delta.getKey().value() + " holds "
                        + settlement.population() + " living people, so " + delta.getValue()
                        + " deaths would take its population below zero; no legitimate demographic"
                        + " operation can reach this");
            }
        }

        // --- stage 3: publish, in an order where every step is already known to succeed ----------
        // The demographic half goes first for the reason it always has: one fewer living person
        // exists, so the projection of living people must fall by the same count, and a world that
        // somehow stopped between the two would hold a count claiming a person who is dead. The
        // facts follow, and nothing after this point can decline: `recordDeathsBatch` is snapshot
        // replacement, `applyLivingPopulationChanges` was pre-checked above, and every fact is dated
        // at the tick the history guard has already cleared.
        Persons.DeathBatch batch = context.persons().recordDeathsBatch(accepted, now);
        List<Person> dead = batch.dead();
        // A death ends the pair its subject is in, and the ended record rides the same publication as
        // the corpse rather than being a second commit. The order matters and is deliberate: the
        // relationship state is settled first, then the population projection, then the facts, and
        // nothing after this point can decline — so a world that somehow stopped here would never be
        // left holding a dead person as somebody's current partner.
        context.endedPairs().record(batch.endedPairs());
        context.settlements().applyLivingPopulationChanges(deltas);
        for (int position = 0; position < accepted.size(); position++) {
            context.history().record(new PersonDied(now, dead.get(position)));
            int slot = acceptedAt.get(position);
            outcomes.set(slot, new DemographicOutcome.Committed(deaths.get(slot), dead.get(position)));
        }
        return List.copyOf(outcomes);
    }

    /**
     * The settlements one commit of living identities belongs in, as the signed change each one's
     * projection takes: +1 per identity that started existing here, counted from the records the
     * caller is already holding rather than recomputed by scanning the world.
     */
    private static Map<SettlementId, Long> livingIdentitiesBySettlement(List<Person> living) {
        Map<SettlementId, Long> changes = new LinkedHashMap<>();
        for (Person person : living) {
            changes.merge(person.settlementId(), 1L, Long::sum);
        }
        return changes;
    }

    /**
     * Declares one logical building owned by an existing settlement.
     *
     * <p>This is the whole of "a building exists": no block is placed, nothing is loaded, and the
     * building is immediately persistent. It starts constructing at once, on simulated time alone,
     * and its physical projection is a separate, explicitly requested step which may do nothing
     * until the construction is complete — which is what makes the logical and physical lives
     * separable, and what lets a city be finished in a world nobody is in.
     *
     * @throws IllegalArgumentException if the settlement does not exist, so a building can never
     *     refer to an owner the world does not have
     */
    public Building createBuilding(BuildingType type, SettlementId settlementId, WorldPosition anchor,
            int baseY) {
        Objects.requireNonNull(type, "type");
        if (!context.settlements().find(settlementId).isPresent()) {
            throw new IllegalArgumentException("no settlement with id " + settlementId.value());
        }
        return context.buildings().create(type, settlementId, anchor, baseY);
    }

    /**
     * Asks for a building's physical projection, or resumes one paused on a recorded conflict.
     *
     * <p>Idempotent: a second request while projecting, or after completing, changes nothing. It is
     * also a standing intent rather than a start signal — a request made while the building is
     * still constructing is accepted, and the projection begins by itself once it is finished.
     */
    public Building requestBuildingProjection(BuildingId id) {
        return context.buildings().requestProjection(id);
    }

    /**
     * The next bounded batch of cells this building's projection should look at.
     *
     * <p>The budget is the caller's bound on one cycle's work, and the model hands back at most that
     * many cells. Confirmed cells are never returned again, so the cost of finishing a building is
     * proportional to the work left rather than to the size of the structure. Nothing is handed back
     * at all until the building's construction is complete.
     */
    public List<Buildings.PendingCell> buildingWork(BuildingId id, int budget) {
        return context.buildings().pendingWork(id, budget);
    }

    /**
     * Applies one cycle of block observations for a building's projection.
     *
     * <p>The glue observes; the model decides. A cell already holding its desired kind is confirmed
     * and not written, a cell holding empty space produces a placement for the caller to perform, a
     * cell in an unloaded chunk is skipped, and anything else is preserved and recorded as the
     * conflict that pauses this building. Confirmations are derived from what the world is observed
     * to hold, never from the fact that a write was requested, so an interruption between the two
     * cannot leave a building claiming a block it never placed. A building that has not finished
     * constructing is left exactly as it is.
     */
    public Buildings.ProjectionStep applyBuildingWork(BuildingId id, List<CellObservation> observations) {
        return context.buildings().applyWork(id, observations);
    }

    /**
     * Applies one cycle of block observations for several buildings at once.
     *
     * <p>Identical in meaning to {@link #applyBuildingWork} for every request it is given — same
     * rule, same gates, same per-building budget — but the world's buildings are rebuilt once for
     * the whole cycle instead of once per building. That is the difference between a poll bounded by
     * the buildings that have work and a poll bounded by the buildings that exist, so the glue
     * gathers a cycle's observations and hands them over together. Steps come back in request order.
     */
    public List<Buildings.ProjectionStep> applyBuildingWorkBatch(List<Buildings.ProjectionRequest> requests) {
        return context.buildings().applyWorkBatch(requests);
    }

    /**
     * Creates an empty household owned by an existing settlement.
     *
     * <p>The whole of "a household exists": one id, one settlement, no members and no home yet, and
     * immediately persistent. Nothing is read, nothing is loaded and no person or building is
     * involved — a household can be declared in a world where every one of its future members is
     * abstract and its future home has no block in it.
     *
     * @throws IllegalArgumentException if the settlement does not exist, so a household can never
     *     belong to a settlement the world does not have
     */
    public Household createHousehold(SettlementId settlementId) {
        Objects.requireNonNull(settlementId, "settlementId");
        if (context.settlements().find(settlementId).isEmpty()) {
            throw new IllegalArgumentException("no settlement with id " + settlementId.value());
        }
        return context.households().create(settlementId);
    }

    /**
     * Adds one living person to an existing household.
     *
     * <p>The checks this operation exists for are the ones no single collection can make:
     *
     * <ul>
     *   <li>the person exists, so a household can never name a person the world does not have;
     *   <li>the person is in the household's settlement, because a household is a fact about one
     *       settlement's people and a member living elsewhere would be a settlement boundary that
     *       nothing enforces;
     *   <li>the person is alive. A dead person is a retained identity rather than a deleted one, so
     *       a household that already holds one keeps it — nothing removes a member — but a death is
     *       not something the model lets a household undo by acquiring the person afterwards.
     * </ul>
     *
     * <p>Whether the person is already in this household or in another one is
     * {@link Households#addMember}'s question, and it is rejected there rather than here because the
     * collection is the only thing that can see every household.
     */
    public Household addHouseholdMember(HouseholdId id, PersonId personId) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(personId, "personId");
        Household household = requireHousehold(id);
        Person person = context.persons().find(personId).orElseThrow(
                () -> new IllegalArgumentException("no person with id " + personId.value()));
        if (!person.alive()) {
            throw new IllegalArgumentException("person " + personId.value()
                    + " is dead and cannot join a household");
        }
        if (!person.settlementId().equals(household.settlementId())) {
            throw new IllegalArgumentException("person " + personId.value() + " belongs to settlement "
                    + person.settlementId().value() + " but household " + id.value()
                    + " belongs to settlement " + household.settlementId().value());
        }
        return context.households().addMember(id, personId);
    }

    /**
     * Makes an existing building a household's home, replacing any home it already had.
     *
     * <p>Idempotent for the home it already has. The checks are the ones that need to see buildings
     * and households together: the building exists, it belongs to the same settlement as the
     * household, and {@link BuildingType#mayServeAsHome()} says its kind may be lived in at all.
     * Whether the building is already another household's home is
     * {@link Households#assignHome}'s question.
     *
     * <p>Nothing about the building changes and nothing about the physical world is involved: a
     * household may live in a building that has not been projected, whose construction is not
     * finished, and whose chunk nobody has ever loaded. Residence is a logical fact about a logical
     * building, which is exactly what makes it survive all three of those.
     */
    public Household assignHouseholdHome(HouseholdId id, BuildingId buildingId) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(buildingId, "buildingId");
        Household household = requireHousehold(id);
        Building building = context.buildings().find(buildingId).orElseThrow(
                () -> new IllegalArgumentException("no building with id " + buildingId.value()));
        if (!building.settlementId().equals(household.settlementId())) {
            throw new IllegalArgumentException("building " + buildingId.value()
                    + " belongs to settlement " + building.settlementId().value() + " but household "
                    + id.value() + " belongs to settlement " + household.settlementId().value());
        }
        if (!building.type().mayServeAsHome()) {
            throw new IllegalArgumentException("a building of type " + building.type()
                    + " cannot be a household's home");
        }
        if (household.home().filter(buildingId::equals).isEmpty()) {
            requireNoSemanticResidentsAtHome(household,
                    "cannot replace household " + id.value() + " home");
        }
        return context.households().assignHome(id, buildingId);
    }

    /**
     * Leaves a household with no home, without touching the building and without dissolving the
     * household: its members stay members, and the building keeps existing on its own terms.
     */
    public Household clearHouseholdHome(HouseholdId id) {
        Objects.requireNonNull(id, "id");
        Household household = requireHousehold(id);
        requireNoSemanticResidentsAtHome(household,
                "cannot clear household " + id.value() + " home");
        return context.households().clearHome(id);
    }

    /**
     * The household a person belongs to, if any.
     *
     * <p>This is the first link of the only residence chain the model has: a person belongs to a
     * household, the household may name a home, and the home is a logical building whose own record
     * says where it stands. Nothing was added to {@link Person} to make that possible and nothing
     * needs to be — a person's record still holds no location, no household and no block coordinate,
     * and a residence is never a position. Derived from the one canonical direction, by scanning;
     * see {@link Households#householdOf}.
     */
    public Optional<Household> householdOf(PersonId personId) {
        Objects.requireNonNull(personId, "personId");
        return context.households().householdOf(personId);
    }

    private void requireCurrentPerson(Person person) {
        Person current = context.persons().find(person.id()).orElse(null);
        if (current != person) {
            throw new IllegalArgumentException("person " + person.id().value()
                    + " is not the current record in this simulation");
        }
    }

    private void requireNoSemanticResidentsAtHome(Household household, String operation) {
        for (PersonId memberId : household.members()) {
            Person member = requirePerson(memberId);
            if (member.location() instanceof PersonLocation.AtHome atHome
                    && atHome.householdId().equals(household.id())) {
                throw new IllegalArgumentException(operation + " while person " + memberId.value()
                        + " is semantically at that home");
            }
        }
    }

    private Household requireHousehold(HouseholdId id) {
        return context.households().find(id).orElseThrow(
                () -> new IllegalArgumentException("no household with id " + id.value()));
    }

    private Person requirePerson(PersonId id) {
        return context.persons().find(id).orElseThrow(
                () -> new IllegalArgumentException("no person with id " + id.value()));
    }

    /** A person born after somebody's death cannot record that dead person as a parent. */
    private static void requireLivingParent(Person parent) {
        if (!parent.alive()) {
            throw new IllegalArgumentException("person " + parent.id().value()
                    + " is dead and cannot be recorded as the parent of a person born later");
        }
    }

    /**
     * Invalidates projection generations restored from persistence. V1 never guesses that a
     * physical entity survived a restart; loaded entities with old metadata are stale by fencing.
     */
    public int recoverPersonProjections() {
        return context.persons().invalidateActiveProjections();
    }

    /**
     * Restores the clock from persisted state. The next {@link #tick()} processes
     * {@code restoredTick + 1}, so restarting a world never re-runs or skips a tick.
     */
    public void restoreTick(long restoredTick) {
        context.setTime(SimulationTime.of(restoredTick));
    }

    /**
     * Freezes everything the world currently is, as one value, for something outside the simulation
     * to carry away — in practice, to be validated and written by persistence.
     *
     * <p>This is the whole of what the server thread has to do to make a save possible under a design
     * where the expensive half happens elsewhere: take the clock, the seed and the list instances the
     * collections are already holding. Nothing is copied except history, whose append-in-place
     * representation makes a read an O(n) copy, and nothing is validated — the caller decides where to
     * pay for that, by calling {@link SimulationSnapshot#document()} wherever it is affordable.
     *
     * <p>The result is immutable and sees nothing that happens afterwards: a later commit replaces a
     * record in a new list, and the snapshot is still pointing at the list it was taken from. It holds
     * no reference to this simulation, so it is safe to read from another thread, and reading it cannot
     * change the world. Whether a snapshot is ever taken is the caller's decision: nothing here
     * persists, schedules or retains anything by itself.
     */
    public SimulationSnapshot captureSnapshot() {
        return new SimulationSnapshot(tickCount(), randomSeed(), settlements().all(), persons().all(),
                buildings().all(), households().all(), history().all(),
                context.endedPairs().all());
    }

    /**
     * The pairs one person has been in that have ended, in the order they ended.
     *
     * <p>A scan of the ended-pair store, like {@link #spouseOf} answers the current link, because no
     * surface yet needs this on a hot path and this project does not index what nobody reads. It is
     * <b>not</b> read by any rule: {@link #spouseOf} answers the current pair for the two rules that
     * need one, and an ended pair is deliberately invisible to both.
     */
    public List<EndedPair> endedPairsOf(PersonId personId) {
        return context.endedPairs().of(personId);
    }

    /** Every pair this world has seen end, in the order the ends were committed. */
    public List<EndedPair> endedPairs() {
        return context.endedPairs().all();
    }

    /**
     * Advances the simulation by exactly one tick: the clock, then every subsystem due at this tick,
     * then whatever they proposed about who exists.
     *
     * <p>The last step is what makes the demographic seam work, and it is deliberately the <i>last</i>
     * one. A pass decides; this method is the only thing that commits, through the canonical birth and
     * logical-death transactions and nothing else. Committing at the end rather than inside a pass means
     * every subsystem in a tick observes one consistent world: nobody sees a person created halfway
     * through the tick that created them, and the newborn is visible from the next tick. When nothing
     * proposed — which is every tick until a demographic rule is registered, and most ticks after that —
     * this drains an empty list and costs nothing.
     */
    public void tick() {
        context.setTime(context.time().advance());
        long currentTick = context.time().tick();
        for (Subsystem subsystem : subsystems) {
            if (currentTick % subsystem.intervalTicks() == 0L) {
                subsystem.tick(context);
            }
        }
        commitProposedTransitions();
    }

    /**
     * Commits the transitions this tick's passes proposed, in the order they were proposed.
     *
     * <p><b>Policy decides; only canonical transactions mutate.</b> Every proposal becomes one call to
     * {@link #birthPerson} or {@link #recordLogicalDeath} — the same transaction an operator command
     * calls — so a demographic birth is a real birth (identity, birth time, both parents, household
     * membership, the settlement's count and one {@code PersonBorn} fact, committed together) and a
     * demographic death is a real death (the terminal record, the count and one {@code PersonDied} fact).
     * Nothing here writes to a collection itself, and nothing here can leave a half-applied transition,
     * because the transactions already check every condition before their first write.
     *
     * <p><b>A refusal is an outcome, not an exception and not a rollback of the whole window.</b> Each
     * transition is committed on its own and reported as committed or refused; one impossible proposal
     * does not cancel a dozen legitimate ones. That is a decision rather than an accident: births and
     * deaths are independent facts, so an all-or-none window would make a population's day's outcome
     * depend on its least plausible proposal. The price is that this window is not one atomic
     * transaction — each entry in it is.
     *
     * <p><b>Ordering is the proposal order, and that is the only ordering there is.</b> Proposals are
     * appended by the pass that made them, and a pass visits people in creation order, so the outcome is
     * a pure function of canonical state, the rule and the tick — never of a hash map's iteration order.
     * Order is also what settles a conflict inside one window: a death proposed before a birth that names
     * the dying person refuses that birth, and a policy that needs the opposite ordering proposes in the
     * opposite order. Nothing is silently applied twice: a second death for one person, or a birth naming
     * an already-dead parent, is refused and reported.
     *
     * <p>There is no batch primitive here, and that is deliberate rather than unfinished. Each
     * transition pays the canonical transaction's copy-on-write cost — measured at 8.7 ms for a birth and
     * 7.9 ms for a death in a hundred-thousand-person world
     * ([PERFORMANCE.md](../PERFORMANCE.md#measured-a-birth-is-one-transaction)) — so a window of <i>k</i>
     * transitions costs <i>k</i> of those, which is linear in the window and linear in the world. That is
     * affordable for a rule that proposes a handful of transitions and is exactly the second use case
     * {@code docs/adr/0017-birth-transaction.md} recorded as earning a bulk operation. This slice
     * registers no rule, so no such caller exists yet and no batch was invented for one; the method takes
     * a list and returns one outcome per entry so that a rule can, and the trigger is recorded in
     * {@code docs/adr/0038-demographic-seam.md}.
     *
     * @param transitions the proposed transitions, in the order they should be attempted
     * @return one outcome per proposal, in that same order
     */
    public List<DemographicOutcome> commitDemographicTransitions(List<DemographicTransition> transitions) {
        Objects.requireNonNull(transitions, "transitions");
        if (transitions.isEmpty()) {
            return List.of();
        }
        List<DemographicOutcome> outcomes = new ArrayList<>(transitions.size());
        int index = 0;
        while (index < transitions.size()) {
            DemographicTransition transition = Objects.requireNonNull(transitions.get(index), "transition");
            if (transition instanceof DemographicTransition.Birth) {
                // Take the whole contiguous run of births and commit it as one batch. The run is what
                // keeps the frozen ordering contract intact: a death proposed between two births is
                // still committed between them, and the run after it is judged against the state that
                // death left behind. See the ordering note below and
                // `docs/adr/0042-batched-canonical-birth.md`.
                int end = index;
                while (end < transitions.size()
                        && transitions.get(end) instanceof DemographicTransition.Birth) {
                    end++;
                }
                List<DemographicTransition.Birth> run = transitions.subList(index, end).stream()
                        .map(birth -> (DemographicTransition.Birth) birth)
                        .toList();
                outcomes.addAll(commitBirthBatch(run));
                index = end;
            } else if (transition instanceof DemographicTransition.Death) {
                // The same treatment for deaths, and for the same reason with one addition: a run of
                // deaths is where the duplicate case becomes expressible, so the batch judges each
                // proposal against the pre-batch state *and* the deaths already accepted earlier in
                // the same run. Two proposals for one person therefore answer exactly as two
                // separate single deaths would — the first commits, the second does not — and the
                // whole run still costs one rebuild of the people, not one per person.
                //
                // A transition of the other type still splits the run. The window is NOT partitioned
                // by type: proposal order is frozen semantics, and a birth that follows a death must
                // be judged against the state that death left behind, which means it cannot be
                // hoisted into a batch with the births before the death.
                int end = index;
                while (end < transitions.size()
                        && transitions.get(end) instanceof DemographicTransition.Death) {
                    end++;
                }
                List<DemographicTransition.Death> run = transitions.subList(index, end).stream()
                        .map(death -> (DemographicTransition.Death) death)
                        .toList();
                outcomes.addAll(commitDeathBatch(run));
                index = end;
            } else {
                outcomes.add(commitDemographicTransition(transition));
                index++;
            }
        }
        return List.copyOf(outcomes);
    }

    /**
     * One transition through its canonical transaction. Returns a refusal rather than throwing one.
     *
     * <p>Only {@link IllegalArgumentException} is treated as a refusal, because that is the shape every
     * canonical transaction refuses in: an unknown household, an unknown or dead parent, two identical
     * parents, a name the model rejects, a birth history cannot accept, a death of somebody who is not
     * there. An {@link IllegalStateException} from the population contract — a change that would take a
     * count below zero — is deliberately <b>not</b> caught: that is an invariant violation rather than a
     * policy disagreement, and swallowing it would hide exactly the divergence
     * {@code docs/adr/0035-demographic-authority.md} exists to make impossible.
     */
    private DemographicOutcome commitDemographicTransition(DemographicTransition transition) {
        try {
            return switch (transition) {
                case DemographicTransition.Birth birth -> new DemographicOutcome.Committed(birth,
                        birthPerson(birth.name(), birth.biologicalSex(), birth.firstParentId(),
                                birth.secondParentId(), birth.householdId()));
                case DemographicTransition.Death death -> {
                    if (!recordLogicalDeath(death.personId())) {
                        yield new DemographicOutcome.Refused(death, "person " + death.personId().value()
                                + " is already dead, so this death recorded nothing");
                    }
                    yield new DemographicOutcome.Committed(death,
                            context.persons().find(death.personId()).orElseThrow());
                }
            };
        } catch (IllegalArgumentException refused) {
            return new DemographicOutcome.Refused(transition,
                    refused.getMessage() == null ? refused.getClass().getSimpleName() : refused.getMessage());
        }
    }

    /** Commits whatever this tick's passes proposed, and does nothing at all when they proposed nothing. */
    private void commitProposedTransitions() {
        List<DemographicTransition> proposed = context.drainDemographicProposals();
        if (!proposed.isEmpty()) {
            commitDemographicTransitions(proposed);
        }
    }

    private static List<Subsystem> validate(List<Subsystem> subsystems) {
        Objects.requireNonNull(subsystems, "subsystems");
        List<Subsystem> copy = new ArrayList<>(subsystems.size());
        Set<String> ids = new HashSet<>();
        int previousOrder = Integer.MIN_VALUE;
        String previousId = null;
        for (Subsystem subsystem : subsystems) {
            Objects.requireNonNull(subsystem, "subsystem");
            String id = Objects.requireNonNull(subsystem.id(), "subsystem id");
            if (id.isBlank()) {
                throw new IllegalArgumentException("subsystem id must not be blank");
            }
            if (!ids.add(id)) {
                throw new IllegalArgumentException("duplicate subsystem id: " + id);
            }
            if (subsystem.intervalTicks() < 1L) {
                throw new IllegalArgumentException(
                        "subsystem " + id + " declared a non-positive interval: " + subsystem.intervalTicks());
            }
            // Two subsystems that share a boundary and must observe each other's writes say so with
            // order(), and the list is checked to agree with them. Registering them backwards is a
            // refusal at construction rather than a world that quietly eats yesterday's harvest.
            int order = subsystem.order();
            if (order < previousOrder) {
                throw new IllegalArgumentException("subsystem " + id + " declares order " + order
                        + " but is registered after " + previousId + " which declares " + previousOrder
                        + "; subsystems sharing a tick must be listed in non-decreasing order order"
                        + " because that list is the only thing that sequences them");
            }
            previousOrder = order;
            previousId = id;
            copy.add(subsystem);
        }
        return List.copyOf(copy);
    }
}
