package com.citystates.simulation.person;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * The world's ended pairs: an append-only, creation-ordered list of relationships the model has seen
 * end.
 *
 * <p><b>Owned by the person/kinship domain, beside the people rather than inside them.</b> It holds
 * one record per ended pair and nothing else: no per-person index, no reverse copy, no status flag
 * and no scheduled pass. An owner is not a subsystem, so nothing is registered to maintain this; it
 * is written once per end and read by nothing on a hot path.
 *
 * <p><b>Append-only, and that is a fact about the model rather than a convention.</b> Under this
 * version a pair cannot become current again, because its only end cause is a partner's death and a
 * dead person does not pair again. That is what lets this be a flat list while the <i>current</i>
 * relation needs a map: the current relation is mutated and looked up on paths every living person
 * walks, and this one is appended to and read.
 *
 * <p><b>Cheap to append, copies to read.</b> The same trade {@code WorldHistory} makes, and for the
 * same reason: this list grows for the life of a world, so a death window's ends must not each pay
 * for the whole store. {@link #record} is O(<i>k</i>) in the records handed to it and never scans;
 * {@link #all()} returns an immutable copy so a reader cannot be overtaken by a later commit. The
 * uniqueness check is a <b>store invariant</b> checked at restore and with the document
 * ({@link #restore}), never on the write path — a guard that scanned before every append was
 * measured at 5.6 µs per end for a hundred ends against 26.9 µs for a thousand, i.e. quadratic, and
 * that is the commit shape this project has now refused four times
 * ({@code docs/adr/0054-relationship-lifecycle.md} §9).
 *
 * <p><b>No per-person index, deliberately.</b> Nothing asks for one person's past partners on a hot
 * path, and this project does not index what nobody reads: {@code Persons}' own derived spouse index
 * exists because a measurement demanded it. {@link #of} is a scan, and that is the query shape
 * {@code docs/adr/0054-relationship-lifecycle.md} names for the first surface that needs it.
 *
 * <p><b>Server thread only.</b> Like the rest of the simulation, this is not synchronised.
 */
public final class EndedPairs {

    private final List<EndedPair> records = new ArrayList<>();

    private EndedPairs() {
    }

    /** A world in which no pair has ended yet. */
    public static EndedPairs empty() {
        return new EndedPairs();
    }

    /**
     * Rebuilds the store from persisted records — the load path.
     *
     * <p>One pass, and the one place the store's identity rule is enforced: a pair can end once, so a
     * second record for the same endpoints is a document the model cannot have produced and is
     * refused rather than deduplicated. The records keep the order they were read in, which is the
     * order the ends were committed.
     *
     * @throws IllegalArgumentException if one pair is recorded as ended more than once
     */
    public static EndedPairs restore(List<EndedPair> records) {
        Objects.requireNonNull(records, "records");
        EndedPairs store = new EndedPairs();
        Set<PairKey> seen = new HashSet<>();
        for (EndedPair record : records) {
            Objects.requireNonNull(record, "record");
            if (!seen.add(new PairKey(record.first(), record.second()))) {
                throw new IllegalArgumentException("pair " + record.first().value() + ":" 
                        + record.second().value() + " is recorded as ended more than once");
            }
            store.records.add(record);
        }
        return store;
    }

    /**
     * Appends a window of ends, in the order they were decided.
     *
     * <p>No scan and no guard: a caller that hands the same pair twice produces a store
     * {@link #restore} refuses, rather than paying for every earlier record on every append. The
     * guarantee belongs to the committing transaction — the same place
     * {@link Persons#establishSpousesBatch} judges a whole window before writing any of it — and the
     * death commit stages one record per pair, whatever order it is handed the deaths in.
     *
     * <p>An empty window changes nothing, which is the common case: most deaths end no pair.
     */
    public void record(List<EndedPair> ended) {
        Objects.requireNonNull(ended, "ended");
        for (EndedPair record : ended) {
            records.add(Objects.requireNonNull(record, "record"));
        }
    }

    /** Every record, in the order the ends were committed. An immutable copy. */
    public List<EndedPair> all() {
        return List.copyOf(records);
    }

    /**
     * The records about one person, in the order they ended.
     *
     * <p>A linear scan, and the whole of the designed query: this answers "who has this person been
     * paired with, and is that pair over", which canonical relationship state must be able to answer
     * without replaying history. It is cold-path by construction — no rule runs it — so it earns no
     * index.
     */
    public List<EndedPair> of(PersonId personId) {
        Objects.requireNonNull(personId, "personId");
        List<EndedPair> found = new ArrayList<>();
        for (EndedPair record : records) {
            if (record.involves(personId)) {
                found.add(record);
            }
        }
        return List.copyOf(found);
    }

    /** Whether this exact pair is already recorded as ended. A scan, for the same reason. */
    public boolean holds(PersonId first, PersonId second) {
        EndedPair probe = new EndedPair(first, second, java.util.Optional.empty());
        for (EndedPair record : records) {
            if (record.first().equals(probe.first()) && record.second().equals(probe.second())) {
                return true;
            }
        }
        return false;
    }

    public int size() {
        return records.size();
    }

    public boolean isEmpty() {
        return records.isEmpty();
    }

    /** The canonical endpoint pair, which is the whole of an ended record's identity. */
    private record PairKey(PersonId first, PersonId second) {
    }
}
