package com.citystates.simulation.founding;

import com.citystates.simulation.person.Persons;
import com.citystates.simulation.settlement.SettlementId;
import java.util.List;
import java.util.Objects;

/**
 * One household a founding plan declares: which settlement owns it, and which founders live in it.
 *
 * <p><b>A request, not a record.</b> No {@link com.citystates.simulation.household.HouseholdId}
 * exists yet and no person does either — the members are {@link Persons.FounderRef}s, positions in
 * the plan's own founder list, and they become ids only when the founding commit allocates them in
 * that same order. The household id is likewise allocated by the commit, in the order these
 * groupings appear in the plan, and a refused plan consumes neither.
 *
 * <p><b>Membership here means co-residence and nothing else.</b> It is a claim that these people
 * live in one household, and the record is deliberately not read as more than that: it does not
 * imply parentage, siblinghood, partnership, dependence or even fertility. Those are relationships
 * with their own owners and their own rules, and a shared address is not evidence of any of them —
 * a household's member list is a historical affiliation, which is why a person who dies keeps their
 * place in it.
 *
 * <p>The settlement is stated here rather than inferred from the members, because a household is a
 * fact about <i>one</i> settlement's people and a member living elsewhere would be a settlement
 * boundary that nothing enforces. The commit therefore requires every member to belong to this
 * household's own settlement, which is the same rule
 * {@code WorldSimulation.addHouseholdMember} applies one person at a time.
 *
 * <p><b>This decides no composition.</b> It does not choose a household size, who shares with whom,
 * or whether a population should have households at all; it only states the grouping a caller asked
 * for, and A6.4 is the slice that will build one.
 *
 * @param settlementId the settlement this household belongs to, which must exist by commit time
 * @param members the founders living here, in the order they are added; not empty
 */
public record FoundingHousehold(SettlementId settlementId, List<Persons.FounderRef> members) {

    public FoundingHousehold {
        Objects.requireNonNull(settlementId, "settlementId");
        Objects.requireNonNull(members, "members");
        members = List.copyOf(members);
    }
}
