package com.citystates.simulation.person;

import com.citystates.simulation.settlement.SettlementId;
import java.util.Objects;
import java.util.Optional;

/**
 * One identity a cohort is asked to create: a name and the settlement the person belongs to, and
 * nothing else.
 *
 * <p>A draft is a <b>request</b>, not a record. Nothing about it is in the world: no id has been
 * allocated, no history has been written and no collection has been touched. It becomes a
 * {@link Person} only when a cohort commit accepts the whole list, and a refused cohort leaves every
 * draft in exactly this state.
 *
 * <h2>It carries only what creation itself needs</h2>
 *
 * <p>The fields are the facts a persistent identity has always needed, and the reason the
 * shape is this small is that everything else has an owner that is not creation. A name may
 * legitimately be unknown — a person the model has no name for is a person the world has no name
 * for, and the absence is never filled in with a placeholder. A birth time may
 * legitimately be unknown — an identity with no recorded history is a real state of this model, and
 * the cohort path deliberately produces it rather than inventing a plausible time. Parents, a
 * spouse, a household, an occupation, a home and a work location are all acquired through the
 * domain operations that own their rules, and each of them records what it did; a creation batch
 * that filled any of them in would be fabricating history under the cover of a bulk insert.
 *
 * <p>Nothing here validates the name: {@link Person}'s own compact constructor is the single
 * authority on what a person is called, and duplicating its rules here would let the two drift. A
 * draft with a name the model refuses makes the <i>cohort</i> fail, all of it, before anything is
 * committed — which is the behaviour that matters, and the reason validation is not a property of
 * the draft. The same is true of an absent one: a draft may say {@link Optional#empty()} and the
 * person is created with an unknown name, which is a real state and not a gap the cohort fills in.
 *
 * <p><b>The biological sex is an explicit part of the request, and a draft may say
 * {@link Optional#empty()}.</b> There is no convenience constructor that fills it in, because a
 * draft is somebody <i>asserting</i> a fact about a person who does not exist yet, and an assertion
 * the model made on the caller's behalf would be a fabrication — the very thing a birth-unknown
 * identity exists to avoid. Saying "unknown" is a real and legitimate answer: it is what a founding
 * population, an imported history and a developer fixture all have, and the cohort path therefore
 * creates both known and unknown people in one commit without inventing a distribution between
 * them. A cohort is not a population model; who exists, and with what recorded, is the caller's
 * decision and the model's is to record it.
 *
 * @param name what the person is called, or empty when the caller does not know; the same rules as
 *     any other creation path
 * @param settlementId the one settlement this person belongs to, which must exist by the time the
 *     cohort is committed
 * @param biologicalSex the coarse biological classification to record, or empty when the caller does
 *     not know it
 */
public record PersonDraft(Optional<String> name, SettlementId settlementId,
        Optional<BiologicalSex> biologicalSex) {

    public PersonDraft {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(settlementId, "settlementId");
        Objects.requireNonNull(biologicalSex, "biologicalSex");
    }
}
