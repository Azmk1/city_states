package com.citystates.simulation.resource;

import java.util.Objects;

/**
 * The closed vocabulary of resources this model can account for.
 *
 * <p>There are two, and that is a proof rather than a taxonomy. The thing being demonstrated is that
 * a settlement can own a persistent, chunk-free quantity that survives abstraction and reload — and
 * one kind would demonstrate that with a single number. The second kind exists so that "a settlement's
 * resources" is a set rather than a scalar, so two kinds can be credited independently, so the
 * ordered answer to "what does it hold" is not one column, and so restoring a file cannot silently
 * merge two quantities. A third would be a commodity list nobody has earned: what a place can produce
 * depends on buildings, terrain and labour that do not exist yet
 * ({@code docs/adr/0022-resource-ledger.md}).
 *
 * <p>A kind is an identity, never an item. There is no stack size, no quality, no durability, no
 * container and no Minecraft identifier here, and adding any of those would make this an item system
 * wearing a settlement's name. Quantities are integral logical units counted by the model; who or
 * what measures them in tonnes is not a question this type answers.
 *
 * <p>Names are persisted, so renaming one is a schema change. Declaration order is the enumeration
 * order of a ledger, and it is fixed by this file — a ledger's entries are reported in it whatever
 * order they were written in, so a restored world and a fresh one report the same list.
 */
public enum ResourceKind {

    /** Food, counted in integral logical units. A quantity, not a meal, a crop or an item stack. */
    FOOD("food"),

    /**
     * A second commodity, so a ledger is a set rather than a number.
     *
     * <p>Chosen because it needs no production system to be meaningful: a ledger can hold timber it
     * was never credited with and that is exactly as valid as food it was.
     */
    TIMBER("timber");

    private final String persistedId;

    ResourceKind(String persistedId) {
        this.persistedId = persistedId;
    }

    /** The name written to and read from the save file. Stable; see {@code docs/PERSISTENCE.md}. */
    public String persistedId() {
        return persistedId;
    }

    /**
     * The kind with the given persisted name.
     *
     * @throws IllegalArgumentException if no such kind exists, so an unknown name in a save file is
     *     rejected as unreadable rather than silently becoming a different resource
     */
    public static ResourceKind byPersistedId(String persistedId) {
        Objects.requireNonNull(persistedId, "persistedId");
        for (ResourceKind kind : values()) {
            if (kind.persistedId.equals(persistedId)) {
                return kind;
            }
        }
        throw new IllegalArgumentException("unknown resource kind: " + persistedId);
    }

    @Override
    public String toString() {
        return persistedId;
    }
}
