package com.citystates.simulation.settlement;

import com.citystates.simulation.household.Household;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonId;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

/**
 * One settlement's current demographic representation: what its aggregate population claims, how
 * many persistent identities actually stand behind that number, and the exact signed difference
 * between the two.
 *
 * <p>The model grew two independently built statements about who is here. {@link Settlement#population()}
 * is the older aggregate demographic count — one number per settlement — and {@link Person} records are
 * the persistent identities that households, occupations, food demand, kinship and routines actually
 * use. Since {@code docs/adr/0035-demographic-authority.md} the identities are the authority and the
 * aggregate is a compatibility projection of them, reconciled at every load and kept equal inside every
 * relationship-moving commit, so the two now agree after any completed demographic operation. This view
 * keeps both numbers visible anyway, because a projection can still be <i>stale</i> — a world that has
 * not been loaded since a change should be able to show it. It is a <b>view, not state</b>: a pure
 * function of canonical records, computed on demand, persisted nowhere, cached nowhere and never
 * written to a save file.
 *
 * <h2>It observes the gap, it does not close it</h2>
 *
 * <p>{@link #representationGap()} is defined in exactly one direction, and it is deliberately not a
 * distance:
 *
 * <pre>
 *   representationGap = aggregatePopulation - livingPersonRecords
 * </pre>
 *
 * <ul>
 *   <li><b>positive</b> — the aggregate population claims more people than any living identity
 *       represents, which is the common state of this model today;
 *   <li><b>zero</b> — the two counts currently agree;
 *   <li><b>negative</b> — more living identities exist than the aggregate claims, which is a real
 *       inconsistency and is reported as one.
 * </ul>
 *
 * <p>The value is never clamped to zero, the direction is never flipped to read as a shortfall, and
 * nothing on either side is adjusted so the two agree. <b>Reading this view changes no canonical
 * state and decides no policy.</b> It does not create, delete or rewrite a person, does not form or
 * empty a household, does not touch the settlement's population, and records no history fact. No rule
 * reads it: the authority decision it was built to inform has been made, and the identities won
 * ({@code docs/adr/0035-demographic-authority.md}), so the view survives as the way an operator and a
 * test sees that the compatibility projection still agrees with the identities.
 *
 * <h2>Household coverage partitions the living identities</h2>
 *
 * <p>{@link #householdedLiving()} and {@link #unhouseholdedLiving()} are counted from the households'
 * own canonical member lists, never inferred from a home, a semantic location, kinship or a spouse
 * link. Every represented living person falls in exactly one of the two buckets, by construction, so
 * a caller can rely on the partition:
 *
 * <pre>
 *   householdedLiving + unhouseholdedLiving == livingPersonRecords
 * </pre>
 *
 * <p>A dead person may remain recorded in a household — death is a terminal state, not a deletion —
 * but a dead record is counted only in {@link #deadPersonRecords()} and never as living household
 * coverage or as a consumer.
 *
 * <h2>What this says about FOOD demand</h2>
 *
 * <p>The Household Food Consumption V0 rule gives one unit of daily demand per <i>living household
 * member</i> and nothing to anybody else. So the population the food model reaches is exactly
 * {@link #householdFoodConsumers()} — this is a name for {@link #householdedLiving()} rather than a
 * second number, so the two cannot drift apart. An unhouseholded living person demands nothing yet, and
 * this view does not invent demand for them. That is what lets an operator read the settlement's food
 * stress beside its coverage and see that the food model is incomplete rather than authoritative.
 *
 * @param settlementId the settlement this view describes; always present, because the aggregate
 *     population it is built from only exists on a real settlement record
 * @param aggregatePopulation the settlement's own population count, exactly as recorded
 * @param personRecords every person record associated with the settlement, living and dead
 * @param livingPersonRecords the living ones
 * @param deadPersonRecords the dead ones, retained identities and not deletions
 * @param householdedLiving living persons recorded as members of one of the settlement's households
 * @param unhouseholdedLiving living persons recorded in none of them
 */
public record DemographicCoverage(SettlementId settlementId, long aggregatePopulation,
        long personRecords, long livingPersonRecords, long deadPersonRecords, long householdedLiving,
        long unhouseholdedLiving) {

    public DemographicCoverage {
        Objects.requireNonNull(settlementId, "settlementId");
        if (aggregatePopulation < 0L) {
            throw new IllegalArgumentException(
                    "aggregate population must not be negative but was " + aggregatePopulation);
        }
        if (personRecords < 0L || livingPersonRecords < 0L || deadPersonRecords < 0L
                || householdedLiving < 0L || unhouseholdedLiving < 0L) {
            throw new IllegalArgumentException("identity counts must not be negative but were "
                    + personRecords + " records, " + livingPersonRecords + " living, "
                    + deadPersonRecords + " dead, " + householdedLiving + " householded and "
                    + unhouseholdedLiving + " unhouseholded");
        }
        // The two splits the view claims, checked here so a caller cannot construct a view whose
        // own numbers do not add up. They are validation of the arithmetic, not a reconciliation of
        // the world: a fully consistent set of counts with a positive or negative gap is accepted.
        if (deadPersonRecords > personRecords) {
            throw new IllegalArgumentException(deadPersonRecords + " dead records cannot exceed "
                    + personRecords + " person records");
        }
        if (livingPersonRecords != personRecords - deadPersonRecords) {
            throw new IllegalArgumentException(livingPersonRecords + " living records plus "
                    + deadPersonRecords + " dead do not account for " + personRecords
                    + " person records");
        }
        if (householdedLiving > livingPersonRecords) {
            throw new IllegalArgumentException(householdedLiving
                    + " householded living persons cannot exceed " + livingPersonRecords
                    + " living person records");
        }
        if (unhouseholdedLiving != livingPersonRecords - householdedLiving) {
            throw new IllegalArgumentException("the living identities do not partition into "
                    + householdedLiving + " householded and " + unhouseholdedLiving
                    + " unhouseholded out of " + livingPersonRecords + " living records");
        }
    }

    /**
     * How far the aggregate population and the represented living identities are apart, in the one
     * stated direction: {@code aggregatePopulation - livingPersonRecords}. Signed, never clamped.
     *
     * <p>Derived on read and stored nowhere, exactly like the identity counts it comes from. A
     * positive value is aggregate population no persistent identity represents; a negative value is
     * living identities the aggregate does not know about. Both are findings, not errors.
     */
    public long representationGap() {
        return aggregatePopulation - livingPersonRecords;
    }

    /**
     * The population the current Household Food Consumption V0 rule actually reaches: its demand is
     * one unit per living household member, so the modelled consumers are exactly the living
     * householded identities.
     *
     * <p>Deliberately an alias rather than a stored field, so "the people the food model counts" and
     * "the living householded identities" cannot become two numbers that disagree. It is not a claim
     * that unhouseholded people do not eat; it is a statement about what this model has decided so
     * far, and it is here so a diagnostic can print the food model's coverage next to the aggregate
     * population instead of leaving the reader to infer it.
     */
    public long householdFoodConsumers() {
        return householdedLiving;
    }

    /**
     * Derives one settlement's demographic coverage from its aggregate population, its own person
     * records and its own households.
     *
     * <p>The caller supplies the three inputs because only it can see the world: the aggregate
     * population lives on the settlement record, and the person and household iterables must already
     * be the ones associated with this settlement. Nothing here reads a clock, a chunk or an entity;
     * the same derivation answers an operator command, a test fixture and a future whole-world
     * caller, and the world method that wires it is
     * {@link com.citystates.simulation.WorldSimulation#demographicCoverageOf(SettlementId)}.
     *
     * <p><b>Membership comes from the households' own member lists</b> — the canonical statement of
     * who lives with whom — and from nothing else. A person is householded here exactly when one of
     * the given households lists them, so two households claiming the same person (which
     * {@code Households} refuses to build) would still count them once, and a home, a location, a
     * parent or a spouse link changes nothing.
     *
     * <p>The derivation walks the households once to collect member ids, then the people once to
     * classify each one, so it is O(households + members + people) and allocates the result, the
     * member-id set and nothing else. Every accumulated figure is order-independent addition, and
     * the set is only ever queried, never enumerated into a result, so neither insertion order nor a
     * hash table's iteration order can reach the answer. No random input is read.
     *
     * @param settlementId the settlement this view describes
     * @param aggregatePopulation the settlement's recorded population
     * @param peopleOfSettlement every person record associated with the settlement, any order
     * @param householdsOfSettlement every household in the settlement, any order
     * @return the settlement's current demographic coverage
     */
    public static DemographicCoverage of(SettlementId settlementId, long aggregatePopulation,
            Iterable<Person> peopleOfSettlement, Iterable<Household> householdsOfSettlement) {
        Objects.requireNonNull(settlementId, "settlementId");
        Objects.requireNonNull(peopleOfSettlement, "peopleOfSettlement");
        Objects.requireNonNull(householdsOfSettlement, "householdsOfSettlement");

        // Queried only, never iterated: the counts below cannot depend on this set's iteration
        // order, which is why a plain HashSet is honest here.
        Set<PersonId> householded = new HashSet<>();
        for (Household household : householdsOfSettlement) {
            Objects.requireNonNull(household, "household");
            householded.addAll(household.members());
        }

        long records = 0L;
        long living = 0L;
        long dead = 0L;
        long householdedLiving = 0L;
        long unhouseholdedLiving = 0L;
        for (Person person : peopleOfSettlement) {
            Objects.requireNonNull(person, "person");
            records++;
            if (!person.alive()) {
                dead++;
                continue;
            }
            living++;
            // Classified exactly once here, which is what makes the partition a construction
            // property rather than a rule the caller has to preserve.
            if (householded.contains(person.id())) {
                householdedLiving++;
            } else {
                unhouseholdedLiving++;
            }
        }

        return new DemographicCoverage(settlementId, aggregatePopulation, records, living, dead,
                householdedLiving, unhouseholdedLiving);
    }
}
