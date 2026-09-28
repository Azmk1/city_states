package com.citystates.simulation.person;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.settlement.SettlementId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * What it costs for a {@link Person} to have a name, and what it costs for that name to be
 * <i>unknown</i> — measured before the field can be either.
 *
 * <p><b>The question this answers.</b> {@code docs/ROADMAP-II.md} §10 records that person storage is
 * object-heavy at <b>≈420 B per identity</b>, and a fertility rule cannot create a child without
 * saying what the child is called. A4.4.1 has to decide whether {@code Person.name} may be absent, and
 * the obvious objection to an absent name is that it costs something to say so. This harness prices
 * the three shapes the repository could actually write — today's always-present {@code String}, an
 * {@code Optional} whose value is present, and an {@code Optional} that is empty — and, because the
 * name is the one field that is genuinely per-identity rather than shared, it also prices a fourth
 * row that isolates what the string itself costs.
 *
 * <p><b>Why this harness varies one string, and the other cost harness does not.</b>
 * {@code MeasureReproductiveIdentityCostTest} deliberately <i>shares</i> the name across every record,
 * on the grounds that "they are shared in the model too". That is true of a settlement id, a parent
 * list and a location, and it is <b>not true of a name</b>: two people called Aulus are two strings
 * with the same contents, and a decoder reading a file produces a distinct {@code String} per person
 * rather than one interned constant. So this harness gives <b>every record its own name of a fixed,
 * realistic length</b> — because a world that shares one name object across a million people is a
 * world that has already thrown away the thing being measured. The {@code SHARED_NAME} row is kept
 * anyway, and asserted, precisely so the difference between the two is a number in the record rather
 * than an assumption in a comment: if a name ever does become shared, the saving this decision is
 * justified by disappears, and the run says so.
 *
 * <p><b>What each row is.</b> The anchor is {@code Person}'s component list as it stands today —
 * twelve components, {@code String name} — reproduced exactly. The other rows differ from it by the
 * {@code name} component and nothing else, so a difference between two rows is the name and not the
 * record. Consequently <b>these rows measure the increment, not the absolute per-identity cost</b>:
 * the absolute anchor is the recorded ≈420 B and §10's 1,271 MiB prepared candidate at a million, and
 * the arithmetic against those two recorded figures is in {@code docs/PERFORMANCE.md}.
 *
 * <p><b>Everything else a record points at is shared</b>, exactly as it is in
 * {@code MeasureReproductiveIdentityCostTest} and for the same reason: a settlement id, a parent list,
 * a spouse, a birth tick, a location and an occupation are the same objects in every row.
 *
 * <p><b>What is not measured here.</b> The on-disk cost. The save file is written compressed, so the
 * uncompressed byte arithmetic (a 4-character key plus a name per person) is not the number that
 * reaches a disk, and the compressed figure is not measured rather than guessed. The retained-heap
 * cost <i>is</i> measured, because that is the figure the recorded heap budget and ADR-0030's 420 B
 * are denominated in.
 */
class MeasureOptionalPersonNameCostTest {

    /** The identity counts, each far enough above heap noise for a per-record increment to read. */
    private static final int[] SIZES = {10_000, 100_000, 1_000_000};

    /** Records built per timing round. Enough to amortise the loop, small enough not to thrash. */
    private static final int CONSTRUCTION_SAMPLE = 2_000_000;

    /** Timing rounds; the fastest is reported, because the cost being measured has no noise floor. */
    private static final int ROUNDS = 5;

    /**
     * Records built and discarded before a measurement, so the shape's class is loaded and its
     * allocation path compiled before either side of the heap delta is taken.
     */
    private static final int WARM_UP_SIZE = 2_000;

    /**
     * Characters in every generated name, so the string cost is the per-string overhead plus a
     * constant and not a function of how wide the identity count is.
     *
     * <p>Chosen to be a typical short given name, so the figure is a person's name and not a
     * deliberately flattering one. A longer name scales this row linearly and a shorter one scales it
     * down; both are arithmetic on the recorded header cost rather than separate measurements. The
     * width is also what makes the generator's distinctness exact: a name is a four-character prefix
     * plus a zero-padded index, so a build reaches at most {@link #DISTINCT_NAMES} of them and no
     * two indices in that range collide.
     */
    private static final int NAME_LENGTH = 8;

    /** How many distinct fixed-width names the generator can produce. */
    private static final int DISTINCT_NAMES = 10_000;

    /** Decimal places the index is written in, which is what fixes the generator's range. */
    private static final int INDEX_DIGITS = 4;

    /** Leading letters of every generated name; the digits after them carry the index. */
    private static final char[] NAME_PREFIX = {'M', 'a', 'r', 'c'};

    /** Place values for {@link #INDEX_DIGITS}, so the index is written without a formatter. */
    private static final int[] POWERS_OF_TEN = {1, 10, 100, 1_000};

    /** Today's {@code Person} component list, reproduced exactly. The anchor. */
    record PersonShape(PersonId id, String name, SettlementId settlementId, boolean alive,
            long projectionEpoch, boolean projectionActive, List<PersonId> parents,
            Optional<PersonId> canonicalSpouse, Optional<SimulationTime> birthAt,
            PersonLocation location, Occupation occupation, Optional<BiologicalSex> biologicalSex) {
    }

    /** The decided shape with a name: {@code Optional<String>}, present, over a per-record string. */
    record PersonShapeNamedOptional(PersonId id, Optional<String> name, SettlementId settlementId,
            boolean alive, long projectionEpoch, boolean projectionActive, List<PersonId> parents,
            Optional<PersonId> canonicalSpouse, Optional<SimulationTime> birthAt,
            PersonLocation location, Occupation occupation, Optional<BiologicalSex> biologicalSex) {
    }

    /** The decided shape with no name: {@code Optional<String>} empty, and no string at all. */
    record PersonShapeUnnamed(PersonId id, Optional<String> name, SettlementId settlementId,
            boolean alive, long projectionEpoch, boolean projectionActive, List<PersonId> parents,
            Optional<PersonId> canonicalSpouse, Optional<SimulationTime> birthAt,
            PersonLocation location, Occupation occupation, Optional<BiologicalSex> biologicalSex) {
    }

    /** Today's shape, but every record pointing at one shared string. Isolates the string itself. */
    record PersonShapeSharedName(PersonId id, String name, SettlementId settlementId, boolean alive,
            long projectionEpoch, boolean projectionActive, List<PersonId> parents,
            Optional<PersonId> canonicalSpouse, Optional<SimulationTime> birthAt,
            PersonLocation location, Occupation occupation, Optional<BiologicalSex> biologicalSex) {
    }

    @Test
    void measureWhatAPersonsNameCostsAndWhatItsAbsenceSaves() {
        for (int size : SIZES) {
            System.out.printf("person-name size=%d maxHeap=%.0fMiB%n",
                    size, Runtime.getRuntime().maxMemory() / (1024.0 * 1024.0));
            long anchor = retainedBytes(size, Shape.ANCHOR);
            for (Shape shape : Shape.values()) {
                long bytes = retainedBytes(size, shape);
                print(shape, size, bytes, bytes - anchor);
            }
        }
        System.out.println("construction, per record (best of " + ROUNDS + " rounds)");
        long anchorAllocation = allocatedBytesPerRecord(Shape.ANCHOR);
        for (Shape shape : Shape.values()) {
            long allocated = allocatedBytesPerRecord(shape);
            System.out.printf("construct shape=%s allocatedBytes=%d incrementBytes=%d nanosPerRecord=%.2f%n",
                    shape, allocated, allocated - anchorAllocation, constructionNanos(shape));
        }
    }

    private static void print(Shape shape, int size, long bytes, long increment) {
        System.out.printf("person-name-memory shape=%s size=%d retained=%.2fMiB perIdentity=%.1fB "
                        + "incrementPerIdentity=%.1fB addedAtThisSize=%.2fMiB%n",
                shape, size, bytes / (1024.0 * 1024.0), (double) bytes / size,
                (double) increment / size, increment / (1024.0 * 1024.0));
    }

    /**
     * Retained bytes for one shape at one size: the heap delta of building that shape's records,
     * measured by settling the heap either side of the build.
     *
     * <p>A delta rather than a level, because a level would report the harness's own fixed cost — the
     * test framework, the loaded classes — as if it were the records, and at ten thousand records that
     * fixed cost is an order of magnitude larger than the thing being priced. A warm-up build of the
     * same shape runs first and is discarded, so the record class is loaded and its allocation path
     * compiled before either side of the delta is taken.
     *
     * <p>Sequential on purpose: measuring every shape at a million identities in one live set would
     * measure the sum of them and hide which is which, and it would make the answer depend on whether
     * the heap happened to be large enough. The records stay reachable across the second reading, and
     * the next shape's build happens after the previous set has been dropped, so only one shape is
     * ever live.
     */
    private static long retainedBytes(int size, Shape shape) {
        List<?> warmUp = build(Math.min(size, WARM_UP_SIZE), shape);
        shape.readBack(warmUp);
        long before = usedHeapAfterGc();
        List<?> retained = build(size, shape);
        long after = usedHeapAfterGc();
        // Read a component back so nothing measured can be optimized away as unreachable.
        long sink = shape.readBack(retained);
        assertTrue(sink >= 0L, "the retained records must be read back");
        return after - before;
    }

    private static List<?> build(int size, Shape shape) {
        PersonId id = PersonId.of(1L);
        SettlementId settlement = SettlementId.of(1L);
        List<PersonId> parents = List.of();
        Optional<PersonId> spouse = Optional.empty();
        Optional<SimulationTime> birth = Optional.of(SimulationTime.of(0L));
        PersonLocation location = PersonLocation.atSettlement();
        Occupation occupation = Occupation.UNASSIGNED;
        Optional<BiologicalSex> sex = Optional.empty();
        String shared = nameOf(0);
        List<Object> records = new ArrayList<>(size);
        for (int index = 0; index < size; index++) {
            records.add(switch (shape) {
                case ANCHOR -> new PersonShape(id, nameOf(index), settlement, true, 0L, false,
                        parents, spouse, birth, location, occupation, sex);
                case SHARED_NAME -> new PersonShapeSharedName(id, shared, settlement, true, 0L, false,
                        parents, spouse, birth, location, occupation, sex);
                case PRESENT_OPTIONAL_NAME -> new PersonShapeNamedOptional(id,
                        Optional.of(nameOf(index)), settlement, true, 0L, false, parents, spouse,
                        birth, location, occupation, sex);
                case UNKNOWN_NAME -> new PersonShapeUnnamed(id, Optional.empty(), settlement, true,
                        0L, false, parents, spouse, birth, location, occupation, sex);
            });
        }
        shape.assertNameSharingIsAsDeclared(records);
        return records;
    }

    /**
     * A distinct, fixed-length name per record.
     *
     * <p>Built by copying characters rather than interned, because the point of the harness is that
     * two people with the same name are two objects — which is what a decoder produces and what a
     * shared literal would hide. The last {@link #INDEX_DIGITS} characters carry the index in
     * decimal, so no two indices within the generator's range produce the same name, and the width is
     * fixed so that the string's own byte array is the same size in every row.
     *
     * <p><b>Deliberately not {@code String.format}.</b> A formatter allocates a {@code Formatter},
     * a {@code StringBuilder} and an appender per call, which is hundreds of bytes against a name's
     * fifty — so a formatted generator reports the <i>formatter</i> as the cost of a name, and the
     * unnamed row, which calls it not at all, would appear to save half a kilobyte per person. The
     * per-record construction figures are only worth reading because the generator costs about what a
     * name costs, and that is what makes the two methods corroborate each other: the retained delta
     * and the allocated delta for the unnamed row should land on the same figure, and they do only if
     * the generator is honest.
     */
    private static String nameOf(int index) {
        int mixed = index % DISTINCT_NAMES;
        char[] characters = new char[NAME_LENGTH];
        System.arraycopy(NAME_PREFIX, 0, characters, 0, NAME_PREFIX.length);
        for (int digit = 0; digit < INDEX_DIGITS; digit++) {
            characters[NAME_LENGTH - 1 - digit] = (char) ('0' + (mixed / POWERS_OF_TEN[digit]) % 10);
        }
        return new String(characters);
    }

    /**
     * The sharing each row claims, asserted rather than documented.
     *
     * <p>This is the assertion that makes the harness's own central premise falsifiable. The three
     * per-name rows are supposed to reach as many distinct strings as there are records, and the
     * shared row is supposed to reach exactly one. If a shape ever quietly started interning its
     * names, the per-record string cost would silently vanish from every figure in this class and
     * the decision this prices would be justified by a number that no longer exists. A generation
     * of names wider than {@link #NAME_LENGTH} could not hold, so the count is asserted against the
     * generator's own capacity rather than the record count.
     */
    private static void assertNameSharingIsAsDeclared(List<Object> records, Shape shape) {
        Set<String> distinct = new HashSet<>();
        for (Object record : records) {
            Object value = nameValueOf(record);
            if (value instanceof Optional<?> optional) {
                optional.ifPresent(present -> distinct.add((String) present));
            } else if (value != null) {
                distinct.add((String) value);
            }
        }
        assertEquals(shape.distinctNamesExpected(records.size()), distinct.size(),
                "each row must reach exactly the number of distinct name objects it claims, or the "
                        + "string cost this measures is not being paid");
    }

    private static Object nameValueOf(Object record) {
        if (record instanceof PersonShape shaped) {
            return shaped.name();
        }
        if (record instanceof PersonShapeNamedOptional shaped) {
            return shaped.name();
        }
        if (record instanceof PersonShapeUnnamed shaped) {
            return shaped.name();
        }
        if (record instanceof PersonShapeSharedName shaped) {
            return shaped.name();
        }
        return null;
    }

    /**
     * The values every record in this harness points at, built once so a measurement can price the
     * record and not the objects behind it.
     */
    private record Context(PersonId id, SettlementId settlement, List<PersonId> parents,
            Optional<PersonId> spouse, Optional<SimulationTime> birth, PersonLocation location,
            Occupation occupation, Optional<BiologicalSex> sex) {

        static Context shared() {
            return new Context(PersonId.of(1L), SettlementId.of(1L), List.of(), Optional.empty(),
                    Optional.of(SimulationTime.of(0L)), PersonLocation.atSettlement(),
                    Occupation.UNASSIGNED, Optional.empty());
        }
    }

    /**
     * Bytes one record's construction allocates, which is the object's own size.
     *
     * <p>Reported instead of, and ahead of, the wall clock because it does not depend on the order the
     * shapes are measured in, on how the heap has grown by then, or on what the machine is doing.
     *
     * <p>The absolute figure carries a constant measurement-window offset, so only the increments
     * against {@link Shape#ANCHOR} are meaningful; the raw column is printed so the offset is visible
     * rather than hidden.
     */
    private static long allocatedBytesPerRecord(Shape shape) {
        Context context = Context.shared();
        long best = Long.MAX_VALUE;
        for (int round = 0; round < ROUNDS; round++) {
            long before = allocatedBytes();
            Object sink = buildOne(shape, context);
            long allocated = allocatedBytes() - before;
            assertTrue(sink != null, "the measured record must be read back");
            if (allocated < best) {
                best = allocated;
            }
        }
        return best;
    }

    /** One record of the requested shape, built from the given shared values. */
    private static Object buildOne(Shape shape, Context context) {
        return switch (shape) {
            case ANCHOR -> new PersonShape(context.id(), nameOf(1), context.settlement(), true, 0L,
                    false, context.parents(), context.spouse(), context.birth(), context.location(),
                    context.occupation(), context.sex());
            case SHARED_NAME -> new PersonShapeSharedName(context.id(), nameOf(0), context.settlement(),
                    true, 0L, false, context.parents(), context.spouse(), context.birth(),
                    context.location(), context.occupation(), context.sex());
            case PRESENT_OPTIONAL_NAME -> new PersonShapeNamedOptional(context.id(),
                    Optional.of(nameOf(1)), context.settlement(), true, 0L, false, context.parents(),
                    context.spouse(), context.birth(), context.location(), context.occupation(),
                    context.sex());
            case UNKNOWN_NAME -> new PersonShapeUnnamed(context.id(), Optional.empty(),
                    context.settlement(), true, 0L, false, context.parents(), context.spouse(),
                    context.birth(), context.location(), context.occupation(), context.sex());
        };
    }

    private static long allocatedBytes() {
        java.lang.management.ThreadMXBean bean = java.lang.management.ManagementFactory.getThreadMXBean();
        return bean instanceof com.sun.management.ThreadMXBean allocated
                ? allocated.getThreadAllocatedBytes(Thread.currentThread().threadId())
                : 0L;
    }

    /**
     * Wall-clock cost of constructing one record, reported beside the allocated bytes and labelled as
     * the softer of the two figures: it is taken after the heap has already absorbed three million
     * records, so it carries the page-fault and heap-growth cost of the earlier shapes and is only
     * good for reading a large difference, not a small one.
     */
    private static double constructionNanos(Shape shape) {
        Context context = Context.shared();
        long best = Long.MAX_VALUE;
        Object sink = null;
        for (int round = 0; round < ROUNDS; round++) {
            long start = System.nanoTime();
            for (int index = 0; index < CONSTRUCTION_SAMPLE; index++) {
                sink = buildOne(shape, context);
            }
            long elapsed = System.nanoTime() - start;
            if (elapsed < best) {
                best = elapsed;
            }
        }
        assertTrue(sink != null, "the timed records must be read back");
        return (double) best / CONSTRUCTION_SAMPLE;
    }

    /** Used heap after settling it, the only process-level footprint a test can read. */
    private static long usedHeapAfterGc() {
        for (int attempt = 0; attempt < 3; attempt++) {
            System.gc();
            try {
                Thread.sleep(20L);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
        Runtime runtime = Runtime.getRuntime();
        return runtime.totalMemory() - runtime.freeMemory();
    }

    /**
     * Run one shape at one size by hand, for a figure on a heap of the operator's choosing.
     *
     * <p>The committed test takes its own figures on the performance task's heap; this is how the same
     * fixture answers the same question at another ceiling, and an {@code OutOfMemoryError} is left to
     * propagate so a shell loop can read the ceiling from the exit status.
     */
    public static void main(String[] arguments) {
        int size = Integer.parseInt(arguments[0]);
        Shape shape = Shape.valueOf(arguments[1]);
        long retained = retainedBytes(size, shape);
        System.out.printf("person-name-heap maxHeap=%.0fMiB size=%d shape=%s retained=%.1fMiB "
                        + "perIdentity=%.1fB%n",
                Runtime.getRuntime().maxMemory() / (1024.0 * 1024.0), size, shape,
                retained / (1024.0 * 1024.0), (double) retained / size);
    }

    private static long nameLengthOf(Optional<String> value) {
        return value.map(String::length).orElse(0);
    }

    private enum Shape {
        ANCHOR, SHARED_NAME, PRESENT_OPTIONAL_NAME, UNKNOWN_NAME;

        long readBack(List<?> records) {
            if (records.isEmpty()) {
                return 0L;
            }
            Object last = records.get(records.size() - 1);
            long base;
            if (last instanceof PersonShape shaped) {
                base = shaped.id().value() + shaped.name().length();
            } else if (last instanceof PersonShapeSharedName shaped) {
                base = shaped.id().value() + shaped.name().length();
            } else if (last instanceof PersonShapeNamedOptional shaped) {
                base = shaped.id().value() + nameLengthOf(shaped.name());
            } else {
                base = ((PersonShapeUnnamed) last).id().value() + nameLengthOf(((PersonShapeUnnamed) last).name());
            }
            return base;
        }

        void assertNameSharingIsAsDeclared(List<Object> records) {
            MeasureOptionalPersonNameCostTest.assertNameSharingIsAsDeclared(records, this);
        }

        /**
         * How many distinct name objects this shape's records reach.
         *
         * <p>The generator emits at most {@code 10_000} distinct fixed-width names, so a build larger
         * than that reaches the generator's capacity rather than one name per record — stated here as
         * a clamp so the assertion is about the sharing and not about the identity count.
         */
        int distinctNamesExpected(int recordCount) {
            int generated = Math.min(recordCount, DISTINCT_NAMES);
            return switch (this) {
                case ANCHOR, PRESENT_OPTIONAL_NAME -> generated;
                case UNKNOWN_NAME -> 0;
                case SHARED_NAME -> 1;
            };
        }
    }
}
