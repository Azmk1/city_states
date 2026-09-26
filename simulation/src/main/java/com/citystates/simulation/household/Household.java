package com.citystates.simulation.household;

import com.citystates.simulation.building.BuildingId;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.settlement.SettlementId;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * A persistent logical household: a set of people, and optionally the building they live in.
 *
 * <p>A household is authoritative logical state and nothing else. It exists with no physical entity,
 * no projected blocks and no loaded chunk anywhere: its people may all be abstract, its home may
 * never have been projected, and it is still exactly the same household on the next load. Nothing
 * in this record knows about Minecraft, an entity UUID, a block coordinate or a chunk — its home is
 * a {@link BuildingId}, which is the model's own identity for a building, and where that building
 * physically is remains the building's business.
 *
 * <p><b>One direction only.</b> A household names its members; a person does not name its household.
 * That is the canonical ownership direction, and everything else — "which household is this person
 * in" — is derived from it by asking the household collection, so there is no second copy of the
 * relationship to keep in step. If a reverse lookup is ever needed, it is derived, not stored.
 *
 * <p><b>Order is membership order.</b> {@code members} is the order people joined, carried
 * explicitly from the save file and never rebuilt from a hash map, so a household enumerates the
 * same way in every process and every run. A household with the same people in a different order is
 * a different record, which is why the order is only ever extended at the end.
 *
 * <p>The record itself enforces only what it can see: identity, a settlement, a member list with no
 * duplicates, and at most one home. Whether those people and that building exist, whether they agree
 * about which settlement they are in, and whether the person or the building is already spoken for
 * are questions about the world rather than about this record, and are decided by
 * {@link Households} and {@link com.citystates.simulation.WorldSimulation}.
 *
 * <p><b>Food security is a memory, not a health state.</b> The trailing {@link FoodSecurity} component
 * records what this household's most recent daily food allocation was and how many consecutive days
 * it has been short. It is the only thing about a household that a shortage can change, and it changes
 * nothing else: a household at {@code NONE} for a hundred days is in the same position as one fed
 * yesterday, because no rule reads it. Membership changes do not rewrite it either — a death reduces
 * <i>future</i> demand, and the day that person actually ate or did not is history that stands.
 *
 * @param id stable logical identity
 * @param settlementId the settlement this household belongs to
 * @param members the people in it, in the order they joined; never empty of meaning, may be empty
 * @param home the building this household lives in, if it has one
 * @param foodSecurity what its most recent daily food allocation was; {@link FoodSecurity#UNOBSERVED}
 *     for a household that has never completed one
 */
public record Household(HouseholdId id, SettlementId settlementId, List<PersonId> members,
        Optional<BuildingId> home, FoodSecurity foodSecurity) {

    public Household {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(settlementId, "settlementId");
        Objects.requireNonNull(members, "members");
        Objects.requireNonNull(home, "home");
        Set<PersonId> distinct = new LinkedHashSet<>();
        for (PersonId member : members) {
            Objects.requireNonNull(member, "member");
            if (!distinct.add(member)) {
                throw new IllegalArgumentException(
                        "household " + id.value() + " lists person " + member.value() + " twice");
            }
        }
        members = List.copyOf(members);
        Objects.requireNonNull(foodSecurity, "foodSecurity");
    }

    /**
     * Compatibility constructor for a household with no food-security record.
     *
     * <p>This is also the legacy path. A household saved before food security existed has no truthful
     * observation of any day, so it loads as {@link FoodSecurity#UNOBSERVED} rather than as a zero:
     * zero would say "we know, and it was nothing", which is a different claim, and the first daily
     * pass is what earns the household an observation.
     */
    public Household(HouseholdId id, SettlementId settlementId, List<PersonId> members,
            Optional<BuildingId> home) {
        this(id, settlementId, members, home, FoodSecurity.UNOBSERVED);
    }

    /** A household with no people and no home yet: the state creating one leaves it in. */
    static Household empty(HouseholdId id, SettlementId settlementId) {
        return new Household(id, settlementId, List.of(), Optional.empty(), FoodSecurity.UNOBSERVED);
    }

    public int memberCount() {
        return members.size();
    }

    public boolean hasHome() {
        return home.isPresent();
    }

    /** Whether this person is already a member. Linear in the household's size, which is tiny. */
    public boolean isMember(PersonId person) {
        Objects.requireNonNull(person, "person");
        return members.contains(person);
    }

    /**
     * The same household with one more member, appended so membership order stays join order.
     *
     * <p>Package-private: membership is a domain operation, not something a caller edits. A duplicate
     * member is rejected by the constructor, which is the only place the rule needs to exist.
     */
    Household withMember(PersonId member) {
        Objects.requireNonNull(member, "member");
        List<PersonId> extended = new java.util.ArrayList<>(members.size() + 1);
        extended.addAll(members);
        extended.add(member);
        return new Household(id, settlementId, extended, home, foodSecurity);
    }

    /** The same household living somewhere else. Assigning twice replaces; the old home is gone. */
    Household withHome(BuildingId building) {
        Objects.requireNonNull(building, "building");
        return new Household(id, settlementId, members, Optional.of(building), foodSecurity);
    }

    /** The same household with no home. Clearing one that has none changes nothing. */
    Household withoutHome() {
        return home.isEmpty() ? this
                : new Household(id, settlementId, members, Optional.empty(), foodSecurity);
    }

    /**
     * The same household with a different food-security record.
     *
     * <p>Package-private, beside {@link #withMember} and {@link #withHome}: a household's food
     * security is changed by the daily allocation pass and by nothing else, so the arithmetic and the
     * only writer both live behind the collection rather than being callable from anywhere.
     */
    Household withFoodSecurity(FoodSecurity security) {
        Objects.requireNonNull(security, "security");
        return security.equals(foodSecurity) ? this
                : new Household(id, settlementId, members, home, security);
    }
}
