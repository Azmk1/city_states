package com.citystates.simulation.person;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Counts the objects reachable from a root, by class, using only the platform.
 *
 * <p><b>Why counts rather than bytes, and why not a library.</b> A real retained-size tool would be
 * a new dependency, which this project does not take without a provenance entry and a second use
 * case. What a test process can measure honestly without one is (a) how much the heap grows, which
 * the harnesses measure directly, and (b) how many objects of each kind are being held, which is
 * this. Counts explain a heap delta; they never replace it, and nothing here reports bytes.
 *
 * <p><b>How the graph is walked.</b> Domain records are traversed by reflection — they are this
 * project's own classes and are open to it — while platform types are traversed through their public
 * APIs: a collection is iterated, an {@code Optional} is unwrapped, a map's keys and values are
 * visited. A {@code String}, a number, an enum or a {@code Class} is a leaf.
 *
 * <p>Primitive fields are skipped rather than read, because reflection would box each one into a
 * brand new object that was never retained.
 *
 * <p><b>What that deliberately does not count.</b> The internal arrays of a {@code List}, the node
 * objects of a {@code Map} and the backing array of a {@code String} are not reachable through a
 * public API, and reflection into {@code java.base} is refused by the module system. Iterating a
 * {@code LinkedHashMap}'s entry set would also invent wrapper entries that are not retained, which
 * would over-count. So those structures are represented here by the container object itself, and
 * their real size shows up in the heap deltas the harnesses print beside these counts. The two are
 * meant to be read together, and the limitation is repeated in
 * {@code docs/PERFORMANCE.md} where the figures are recorded.
 */
final class ReachableCensus {

    private ReachableCensus() {
    }

    /** How many objects are reachable from one root, by simple class name. */
    record Counts(long total, Map<String, Long> byClass) {

        long countOf(Class<?> type) {
            return byClass.getOrDefault(type.getSimpleName(), 0L);
        }

        /** The largest {@code limit} classes, as one line each, largest first. */
        String describe(int limit) {
            List<Map.Entry<String, Long>> entries = new ArrayList<>(byClass.entrySet());
            entries.sort(Comparator.<Map.Entry<String, Long>>comparingLong(Map.Entry::getValue)
                    .reversed().thenComparing(Map.Entry::getKey));
            StringBuilder described = new StringBuilder("reachableObjects=").append(total);
            entries.stream().limit(limit).forEach(entry -> described
                    .append(" ").append(entry.getKey()).append("=").append(entry.getValue()));
            return described.toString();
        }
    }

    /**
     * Walks everything reachable from {@code root} and counts it.
     *
     * <p>Identity-based, so a value shared by a thousand holders is counted once — which is exactly
     * what retained size means, and why the counts below the total are a breakdown of it rather than
     * a sum over references.
     */
    static Counts of(Object root) {
        Map<Object, Boolean> seen = new IdentityHashMap<>();
        Map<String, Long> byClass = new LinkedHashMap<>();
        Deque<Object> pending = new ArrayDeque<>();
        Map<Class<?>, Field[]> fields = new LinkedHashMap<>();
        long total = 0L;
        if (root != null) {
            seen.put(root, Boolean.TRUE);
            pending.add(root);
        }
        while (!pending.isEmpty()) {
            Object current = pending.poll();
            total++;
            String name = current.getClass().getSimpleName();
            byClass.merge(name, 1L, Long::sum);

            if (current instanceof Optional<?> optional) {
                optional.ifPresent(value -> enqueue(value, seen, pending));
                continue;
            }
            if (current instanceof Collection<?> collection) {
                for (Object element : collection) {
                    enqueue(element, seen, pending);
                }
                continue;
            }
            if (current instanceof Map<?, ?> map) {
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    enqueue(entry.getKey(), seen, pending);
                    enqueue(entry.getValue(), seen, pending);
                }
                continue;
            }
            if (current.getClass().isArray()) {
                if (!current.getClass().getComponentType().isPrimitive()) {
                    for (Object element : (Object[]) current) {
                        enqueue(element, seen, pending);
                    }
                }
                continue;
            }
            if (isPlatformLeaf(current)) {
                continue;
            }
            for (Field field : fields.computeIfAbsent(current.getClass(), ReachableCensus::instanceFields)) {
                // A primitive field holds no object. Reading one through Field.get would box it and
                // hand back a value that was never retained, so every id, tick and flag in the model
                // would be counted as a phantom object of its own — which is a lie about the
                // footprint, and the reason this check exists.
                if (field.getType().isPrimitive()) {
                    continue;
                }
                Object value;
                try {
                    value = field.get(current);
                } catch (IllegalAccessException refused) {
                    throw new IllegalStateException("cannot read " + current.getClass().getName()
                            + "." + field.getName(), refused);
                }
                enqueue(value, seen, pending);
            }
        }
        return new Counts(total, byClass);
    }

    private static void enqueue(Object value, Map<Object, Boolean> seen, Deque<Object> pending) {
        if (value != null && seen.putIfAbsent(value, Boolean.TRUE) == null) {
            pending.add(value);
        }
    }

    /**
     * A value with no state this census may or should reach into: a string, a boxed primitive, an
     * enum, a class, or anything under {@code java.*} that is not a container it knows how to
     * iterate. Their own retained bytes are in the heap delta beside these counts.
     */
    private static boolean isPlatformLeaf(Object value) {
        String packageName = value.getClass().getPackageName();
        if (packageName.startsWith("java.") || packageName.startsWith("jdk.")
                || packageName.startsWith("sun.")) {
            return true;
        }
        return value instanceof Class<?> || value instanceof Enum<?>;
    }

    private static Field[] instanceFields(Class<?> type) {
        List<Field> collected = new ArrayList<>();
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            for (Field field : current.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                field.setAccessible(true);
                collected.add(field);
            }
        }
        return collected.toArray(Field[]::new);
    }
}
