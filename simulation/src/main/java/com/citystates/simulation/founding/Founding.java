package com.citystates.simulation.founding;

import com.citystates.simulation.person.Persons;
import java.util.List;
import java.util.Objects;

/**
 * A whole founding plan: the initial population, the households it begins in, and the spouse pairs it
 * begins with — stated together, and committed as one thing or not at all.
 *
 * <h2>Why one value rather than three arguments</h2>
 *
 * <p>Because a founding commit is a single initialization transaction whose parts validate each
 * other. A household names founders by position, and a pair names two of them, and a founder's
 * settlement has to agree with the household that holds them — none of which can be checked until
 * every part is in hand. Collecting them in one value is what lets the transaction hold the entire
 * request still unmutated while it judges it, which is the property that makes founding all-or-nothing
 * rather than all-or-mostly ({@code docs/adr/0047-batched-founding-commit.md}).
 *
 * <h2>What a plan is, and what it is not</h2>
 *
 * <p><b>It is a statement, not a policy.</b> Nothing here decides how many people there are, how old
 * they are, what biology they have, who is paired with whom or how they group into households. Every
 * one of those is the caller's assertion, made explicitly and carried verbatim; the model's job is to
 * check that the assertions are coherent and to commit them exactly as given. That separation is the
 * point: this type holds no constants, so there is nothing here that can grow into a demographic
 * policy by accident, and A6.4 will construct plans without this having to learn anything about how.
 *
 * <p><b>Founders are initial state, not events.</b> Committing a plan creates people and writes
 * <i>no history at all</i>: no {@code PersonBorn}, because no birth was witnessed — a founder
 * predates the record — and no substitute fact under a different name, because a history entry about
 * initialization would be a claim the model cannot make. A person's canonical biography, before the
 * world's first tick, is genuinely empty, and that is a true statement rather than a gap.
 *
 * <p><b>Nothing here survives the commit.</b> The plan is a request. It is not persisted, it is not
 * stored on any person, and the plan-local {@link Persons.FounderRef} ordinals exist only inside it —
 * once the commit returns, the only reference to a founder is their {@link Persons.PersonId}. There
 * is no founder flag, no founding ordinal on the record and no initialization marker, so a founded
 * person is afterwards indistinguishable from any other person, and ages, ages out, reproduces,
 * dies and reloads under exactly the same rules as everybody else.
 *
 * <p><b>Every referenced settlement must already exist.</b> A plan describes a population within a
 * world that is already there; it never creates the settlement it names, and it never picks one. A
 * name that resolves to nothing refuses the whole plan before anything is written.
 *
 * @param founders the founders, in the order their identities are allocated; each carries its own
 *     known birth time
 * @param households the initial household groupings, in the order their ids are allocated; may be
 *     empty, and a population may therefore begin with no households at all
 * @param spousePairs the initial canonical spouse pairs; may be empty
 */
public record Founding(List<Persons.Founder> founders, List<FoundingHousehold> households,
        List<SpousePair> spousePairs) {

    public Founding {
        Objects.requireNonNull(founders, "founders");
        Objects.requireNonNull(households, "households");
        Objects.requireNonNull(spousePairs, "spousePairs");
        founders = List.copyOf(founders);
        households = List.copyOf(households);
        spousePairs = List.copyOf(spousePairs);
    }

    /**
     * One requested canonical spouse pair, named by plan-local founder references.
     *
     * <p>It is initial state, not pair formation: nothing here seeks a partner, considers a
     * compatibility, forms a new relationship between people who already exist or dissolves an old
     * one. The caller says these two are married and the commit records exactly that.
     *
     * <p><b>No biological check.</b> Two people may be recorded as spouses whether or not fertility
     * would ever consider them, and that asymmetry is deliberate: a canonical spouse relationship
     * and a capacity to conceive are different claims with different owners, and a founding pair
     * that fertility would refuse is still a real marriage
     * ({@code docs/adr/0043-fertility-v1-policy.md}). A caller that wants fertile pairs — which is
     * what a generator aiming at a working demographic loop does — chooses them; this type has no
     * opinion and no constants to express one.
     *
     * <p><b>Either orientation is valid and both persist identically.</b> Ids are allocated in
     * founder order and the canonical link lives on the lower id, so whether the caller wrote
     * {@code pair(2, 5)} or {@code pair(5, 2)} is a detail of how the plan was typed, not a
     * difference in what the world records.
     *
     * @param first one endpoint, by its position in the plan's founder list
     * @param second the other endpoint; must name a different founder, and neither may already be in
     *     another pair
     */
    public record SpousePair(Persons.FounderRef first, Persons.FounderRef second) {

        public SpousePair {
            Objects.requireNonNull(first, "first");
            Objects.requireNonNull(second, "second");
        }
    }
}
