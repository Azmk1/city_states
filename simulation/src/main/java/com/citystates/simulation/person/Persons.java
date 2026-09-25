package com.citystates.simulation.person;

import com.citystates.simulation.settlement.SettlementId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The world's people: deterministic creation, lookup, enumeration and projection lifecycle.
 *
 * <p>This is one concrete collection for one domain object, not a generic repository. People are
 * state, not systems: nothing here ticks. The ordered list is carried explicitly and is never
 * rebuilt from a hash-map value order. Death is a fenced domain transition, not deletion.
 */
public final class Persons {

    private Map<PersonId, Person> byId;
    private List<Person> ordered;
    private long nextId;

    private Persons(Map<PersonId, Person> byId, List<Person> ordered, long nextId) {
        this.byId = byId;
        this.ordered = ordered;
        this.nextId = nextId;
    }

    /** A world with no people yet. */
    public static Persons empty() {
        return new Persons(Map.of(), List.of(), 1L);
    }

    /**
     * Rebuilds people from persisted data. Enumeration order is the given, persisted creation order;
     * duplicate ids are rejected rather than silently shadowed.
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
                        + " (already held by " + previous.name() + ")");
            }
            restoredInOrder.add(person);
            highestId = Math.max(highestId, person.id().value());
        }
        return new Persons(immutableSnapshot(restoredById), List.copyOf(restoredInOrder), highestId + 1L);
    }

    /** Creates one person with the next deterministic id. */
    public Person create(String name, SettlementId settlementId) {
        Objects.requireNonNull(settlementId, "settlementId");
        Person person = new Person(PersonId.of(nextId), name, settlementId, true, 0L, false);

        Map<PersonId, Person> updatedById = new LinkedHashMap<>(byId);
        updatedById.put(person.id(), person);
        List<Person> updatedInOrder = new ArrayList<>(ordered.size() + 1);
        updatedInOrder.addAll(ordered);
        updatedInOrder.add(person);

        this.byId = immutableSnapshot(updatedById);
        this.ordered = List.copyOf(updatedInOrder);
        this.nextId = person.id().value() + 1L;
        return person;
    }

    public Optional<Person> find(PersonId id) {
        Objects.requireNonNull(id, "id");
        return Optional.ofNullable(byId.get(id));
    }

    /** All people in creation order. */
    public List<Person> all() {
        return ordered;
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

    /** Starts the one projection generation currently allowed for this person. */
    public Person beginMaterialization(PersonId id) {
        return replace(require(id).beginMaterialization());
    }

    /** Invalidates any current physical generation while preserving the logical person. */
    public Person endMaterialization(PersonId id) {
        return replace(require(id).endMaterialization());
    }

    /**
     * Marks exactly the current projection dead once. A stale epoch, an inactive projection or an
     * already-dead person is ignored and leaves the retained identity untouched.
     */
    public Optional<Person> markDead(PersonId id, long candidateEpoch) {
        Person person = require(id);
        if (!person.acceptsProjection(candidateEpoch)) {
            return Optional.empty();
        }
        return Optional.of(replace(person.die()));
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

    /** Preserve insertion order in the lookup snapshot as well as in {@link #ordered}. */
    private static Map<PersonId, Person> immutableSnapshot(Map<PersonId, Person> source) {
        return Collections.unmodifiableMap(new LinkedHashMap<>(source));
    }

    private Person require(PersonId id) {
        return find(id).orElseThrow(() -> new IllegalArgumentException("no person with id " + id.value()));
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
