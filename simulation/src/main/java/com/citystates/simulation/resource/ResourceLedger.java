package com.citystates.simulation.resource;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The resources one settlement holds: an immutable map from a closed kind to an integral count.
 *
 * <p>This is the canonical statement of what a settlement owns, and it is the whole of the physical
 * story for resources: no chest, no container, no block entity, no item stack, no coordinate, no
 * chunk, no entity, no Minecraft type of any kind. A settlement with its entire load area unloaded
 * holds exactly as much as one whose chunks are all resident, because nothing in here can be read
 * from or written to the world.
 *
 * <p><b>Integral units, and why not fractions.</b> A quantity is a {@code long} of whole logical
 * units. Nothing in the model divides a resource, and a fraction would mean a scale, a rounding rule
 * and a way for two settlements to hold "nearly" the same amount — none of which anything needs.
 * {@code 0.5} of food is a question about kilograms, and this slice has no kilograms.
 *
 * <p><b>The arithmetic is total, and it refuses rather than clamps.</b> A credit is
 * {@code Math.addExact}: a quantity that would pass {@link Long#MAX_VALUE} is an error, not a wrap
 * and not a saturation. A debit larger than the quantity held is refused rather than clamped to
 * zero, because a settlement that silently spends what it does not have is the one accounting bug
 * worth building the type to prevent. A negative quantity is not representable: the constructor
 * refuses it, so no operation can produce one.
 *
 * <p><b>Enumeration is the vocabulary's order, not the write order.</b> {@link #entries()} walks
 * {@link ResourceKind#values()}, so a ledger credited timber first and food second reports food
 * first, and a restored ledger reports the same list as a fresh one. The stored map is keyed by an
 * enum in a fixed declaration order rather than iterated for anything, so nothing can leak a hash
 * order into a save file or a report.
 *
 * <p><b>An absent quantity is zero.</b> A settlement that has never been credited holds no entries
 * and answers zero for every kind: absence of accounting is a quantity of nothing, which is the
 * honest reading for a world that predates ledgers. A kind debited to exactly zero keeps a zero
 * entry, so "you have run out" is a state that can be observed rather than inferred.
 */
public record ResourceLedger(Map<ResourceKind, Long> quantities) {

    /** A settlement that holds nothing. Also the value a world without a ledger field loads as. */
    public static final ResourceLedger EMPTY = new ResourceLedger(Map.of());

    public ResourceLedger {
        Objects.requireNonNull(quantities, "quantities");
        Map<ResourceKind, Long> copy = new EnumMap<>(ResourceKind.class);
        for (Map.Entry<ResourceKind, Long> entry : quantities.entrySet()) {
            Objects.requireNonNull(entry.getKey(), "resource kind");
            Long amount = Objects.requireNonNull(entry.getValue(), "quantity");
            if (amount < 0L) {
                throw new IllegalArgumentException("a resource quantity must not be negative but was "
                        + amount + " for " + entry.getKey().persistedId());
            }
            copy.put(entry.getKey(), amount);
        }
        // A map cannot state a kind twice, so there is no duplicate check here to write and no way a
        // duplicate could reach one: the encoding that can express one is a list, and the decoder
        // refuses a repeated kind before it builds the map at all. See SimulationDataCodec.
        quantities = copy.isEmpty() ? Map.of() : Map.copyOf(copy);
    }

    /** A ledger holding one quantity, the shape a single credit produces. */
    public static ResourceLedger of(ResourceKind kind, long amount) {
        Objects.requireNonNull(kind, "kind");
        if (amount == 0L) {
            return EMPTY;
        }
        return new ResourceLedger(Map.of(kind, amount));
    }

    /** What this settlement holds of one kind. Zero for a kind it was never credited. */
    public long quantity(ResourceKind kind) {
        Objects.requireNonNull(kind, "kind");
        return quantities.getOrDefault(kind, 0L);
    }

    /** The recorded quantity of one kind, absent when nothing was ever credited. A question, not an operation. */
    public Optional<Long> recorded(ResourceKind kind) {
        Objects.requireNonNull(kind, "kind");
        return Optional.ofNullable(quantities.get(kind));
    }

    /** Whether this settlement holds nothing at all, which a brand-new or legacy settlement does. */
    public boolean isEmpty() {
        return quantities.isEmpty();
    }

    /**
     * Every quantity, in {@link ResourceKind} declaration order.
     *
     * <p>Only kinds that were actually recorded appear, so the list is short enough to print and
     * carries no rows of zeros nobody asked about. A settlement that has been credited and then
     * debited to zero keeps its zero row, because that is a state worth being able to read.
     */
    public List<Map.Entry<ResourceKind, Long>> entries() {
        if (quantities.isEmpty()) {
            return List.of();
        }
        Map<ResourceKind, Long> ordered = new LinkedHashMap<>();
        for (ResourceKind kind : ResourceKind.values()) {
            Long amount = quantities.get(kind);
            if (amount != null) {
                ordered.put(kind, amount);
            }
        }
        return List.copyOf(ordered.entrySet());
    }

    /**
     * This ledger with {@code amount} added to one kind.
     *
     * @throws IllegalArgumentException if the amount is not positive, or the result would not fit a
     *     {@code long}
     */
    public ResourceLedger credited(ResourceKind kind, long amount) {
        requirePositive(kind, amount, "credited");
        long total = Math.addExact(quantity(kind), amount);
        Map<ResourceKind, Long> updated = new EnumMap<>(ResourceKind.class);
        updated.putAll(quantities);
        updated.put(kind, total);
        return new ResourceLedger(updated);
    }

    /**
     * This ledger with {@code amount} taken from one kind.
     *
     * <p>Refuses to go below zero rather than clamping, and refuses an amount that is not positive,
     * because both would be an accounting system quietly disagreeing with its operator.
     *
     * @throws IllegalArgumentException if the amount is not positive, or the settlement holds less
     *     than the amount requested
     */
    public ResourceLedger debited(ResourceKind kind, long amount) {
        requirePositive(kind, amount, "debited");
        long held = quantity(kind);
        if (amount > held) {
            throw new IllegalArgumentException("cannot take " + amount + " " + kind.persistedId()
                    + " from a settlement holding " + held);
        }
        Map<ResourceKind, Long> updated = new EnumMap<>(ResourceKind.class);
        updated.putAll(quantities);
        updated.put(kind, held - amount);
        return new ResourceLedger(updated);
    }

    private static void requirePositive(ResourceKind kind, long amount, String operation) {
        Objects.requireNonNull(kind, "kind");
        if (amount <= 0L) {
            throw new IllegalArgumentException("a resource amount must be positive to be " + operation
                    + " but was " + amount);
        }
    }

    /**
     * Equality by what a settlement holds, not by which rows exist.
     *
     * <p>A ledger that recorded a zero and a ledger that recorded nothing hold the same resources, and
     * comparing them as different would make a save/reload round trip look like a change whenever a
     * settlement had been emptied. Quantity order is not part of this either: the stored map is
     * keyed by an enum and rebuilt from its own entries, so two ledgers with the same quantities
     * compare equal whatever order they were written in.
     */
    @Override
    public boolean equals(Object other) {
        return this == other || other instanceof ResourceLedger ledger && holdsSameAmounts(ledger);
    }

    @Override
    public int hashCode() {
        int hash = 0;
        for (ResourceKind kind : ResourceKind.values()) {
            long amount = quantity(kind);
            hash = 31 * hash + Long.hashCode(amount) * 31 + kind.hashCode();
        }
        return hash;
    }

    private boolean holdsSameAmounts(ResourceLedger other) {
        for (ResourceKind kind : ResourceKind.values()) {
            if (quantity(kind) != other.quantity(kind)) {
                return false;
            }
        }
        return true;
    }

    @Override
    public String toString() {
        if (isEmpty()) {
            return "resources: none";
        }
        StringBuilder text = new StringBuilder("resources: ");
        boolean first = true;
        for (Map.Entry<ResourceKind, Long> entry : entries()) {
            if (!first) {
                text.append(", ");
            }
            first = false;
            text.append(entry.getValue()).append(' ').append(entry.getKey().persistedId());
        }
        return text.toString();
    }
}
