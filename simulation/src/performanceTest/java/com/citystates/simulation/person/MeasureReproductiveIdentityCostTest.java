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
 * What one persistent biological-sex attribute costs on {@link Person}, measured before any such
 * attribute exists.
 *
 * <p><b>The question this answers.</b> A4.2 has to decide whether reproductive biology becomes
 * canonical {@code Person} truth, and {@code docs/ROADMAP-II.md} §10 records that person storage is
 * object-heavy at <b>≈420 B per identity</b> and that ADR-0030 makes sparse storage conditional on
 * measurement. One more logical fact is not obviously one more word, so this harness prices the two
 * shapes the repository could actually write — a nullable enum reference, and the {@code Optional}
 * field the two existing optional person fields use — rather than assuming either.
 *
 * <p><b>Why the shapes are local mirror records rather than the real {@code Person}.</b> The
 * attribute does not exist, so there is no real {@code Person} to measure. Each record below
 * reproduces {@code Person}'s component list exactly, and the variants differ from that anchor by
 * exactly one component and nothing else, so the difference between two rows is the attribute and
 * not the record. The consequence is stated rather than hidden: <b>these rows measure the
 * increment, not the absolute per-identity cost.</b> The absolute anchor is the recorded ≈420 B,
 * and §10's 1,271 MiB prepared candidate at a million; the arithmetic against those two recorded
 * figures is in {@code docs/PERFORMANCE.md}, beside this harness.
 *
 * <p><b>Everything a record points at is shared.</b> A settlement id, a name, a parent list, a
 * location and an occupation are the same objects in every row and in every variant, because they
 * are the same objects in the model too — {@code IdentityScaleFixture} builds one name and one
 * settlement id per settlement, not per identity. Sharing them is what makes the difference between
 * two rows attributable to the record itself. The one thing deliberately <i>not</i> shared is the
 * {@code Optional} in the third row: a real present value is allocated per person by the decoder, so
 * sharing it would report a cost the save path does not pay.
 *
 * <p><b>Why unknown is a row and not a footnote.</b> A population of people whose biology the model
 * does not know is the state every migrated world is in, and it is a <i>cheaper</i> representation
 * than a known one, so a harness that measured only the present case would quote the worse number for
 * every legacy identity. Both are measured.
 *
 * <p><b>What is not measured here.</b> The on-disk cost. The save file is written compressed, so the
 * uncompressed byte arithmetic (a 4-character key plus a 5-to-11-character value per person) is not
 * the number that reaches a disk, and the compressed figure is not measured rather than guessed. The
 * retained-heap cost <i>is</i> measured, because that is the figure the recorded heap budget and
 * ADR-0030's 420 B are denominated in.
 */
class MeasureReproductiveIdentityCostTest {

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
     * The vocabulary this harness is pricing, harness-local and not a production type.
     *
     * <p>Three constants, not two, and not a boolean: a binary cannot represent a person whose
     * reproductive development is not the typical one, so a binary has to record them as one of the
     * other two or as unknown, and both are false. A name a slice will never be able to produce is
     * still a name the vocabulary owes, because adding one later is free while a world that has
     * already been written with only two is not.
     */
    enum ReproductiveClass {
        MALE, FEMALE, INTERSEX
    }

    /** The current {@code Person} component list, reproduced exactly. The anchor. */
    record PersonShape(PersonId id, String name, SettlementId settlementId, boolean alive,
            long projectionEpoch, boolean projectionActive, List<PersonId> parents,
            Optional<PersonId> canonicalSpouse, Optional<SimulationTime> birthAt,
            PersonLocation location, Occupation occupation) {
    }

    /** One more component, a bare reference, absent expressed as {@code null}. */
    record PersonShapeNullableSex(PersonId id, String name, SettlementId settlementId, boolean alive,
            long projectionEpoch, boolean projectionActive, List<PersonId> parents,
            Optional<PersonId> canonicalSpouse, Optional<SimulationTime> birthAt,
            PersonLocation location, Occupation occupation, ReproductiveClass sex) {
    }

    /** One more component, a present {@code Optional} allocated per record, as a decoder would. */
    record PersonShapePresentSex(PersonId id, String name, SettlementId settlementId, boolean alive,
            long projectionEpoch, boolean projectionActive, List<PersonId> parents,
            Optional<PersonId> canonicalSpouse, Optional<SimulationTime> birthAt,
            PersonLocation location, Occupation occupation, Optional<ReproductiveClass> sex) {
    }

    /** One more component, always the shared empty {@code Optional}: the unknown-biology world. */
    record PersonShapeUnknownSex(PersonId id, String name, SettlementId settlementId, boolean alive,
            long projectionEpoch, boolean projectionActive, List<PersonId> parents,
            Optional<PersonId> canonicalSpouse, Optional<SimulationTime> birthAt,
            PersonLocation location, Occupation occupation, Optional<ReproductiveClass> sex) {
    }

    @Test
    void measureTheIncrementOnePersistentReproductiveAttributeWouldAdd() {
        for (int size : SIZES) {
            System.out.printf("reproductive-identity size=%d maxHeap=%.0fMiB%n",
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
        System.out.printf("identity-memory shape=%s size=%d retained=%.2fMiB perIdentity=%.1fB "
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
     * <p>Sequential on purpose: measuring all four shapes at a million identities in one live set
     * would measure the sum of them and hide which is which, and it would make the answer depend on
     * whether the heap happened to be large enough. The records stay reachable across the second
     * reading, and the next shape's build happens after the previous set has been dropped, so only
     * one shape is ever live.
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
        String name = "Aulus";
        SettlementId settlement = SettlementId.of(1L);
        List<PersonId> parents = List.of();
        Optional<PersonId> spouse = Optional.empty();
        Optional<SimulationTime> birth = Optional.of(SimulationTime.of(0L));
        PersonLocation location = PersonLocation.atSettlement();
        Occupation occupation = Occupation.UNASSIGNED;
        List<Object> records = new ArrayList<>(size);
        for (int index = 0; index < size; index++) {
            records.add(switch (shape) {
                case ANCHOR -> new PersonShape(id, name, settlement, true, 0L, false, parents,
                        spouse, birth, location, occupation);
                case NULLABLE_SEX -> new PersonShapeNullableSex(id, name, settlement, true, 0L, false,
                        parents, spouse, birth, location, occupation,
                        index % 3 == 2 ? null : ReproductiveClass.values()[index % 2]);
                case PRESENT_OPTIONAL_SEX -> new PersonShapePresentSex(id, name, settlement, true, 0L,
                        false, parents, spouse, birth, location, occupation,
                        Optional.of(index % 3 == 2 ? ReproductiveClass.INTERSEX
                                : ReproductiveClass.values()[index % 2]));
                case UNKNOWN_SEX -> new PersonShapeUnknownSex(id, name, settlement, true, 0L, false,
                        parents, spouse, birth, location, occupation, Optional.empty());
            });
        }
        shape.assertVocabularyIsShared(records);
        return records;
    }

    /**
     * The vocabulary is a constant pool, not a per-person cost.
     *
     * <p>Asserted rather than assumed: if a future implementation ever copied or re-derived a value
     * per record, the retained cost of this attribute would stop being the reference it is priced as
     * and every figure recorded beside this harness would be stale. The exact distinct count per
     * shape is also what documents which part of the vocabulary each row exercises, and the
     * {@code PRESENT} row is the one that reaches all three — so a vocabulary that could not be
     * represented at all would fail here rather than in a later slice's test.
     */
    private static void assertVocabularyIsShared(List<Object> records, Shape shape) {
        Set<ReproductiveClass> distinct = new HashSet<>();
        for (Object record : records) {
            Object value = sexValueOf(record);
            if (value == null) {
                continue;
            }
            if (value instanceof Optional<?> optional) {
                optional.ifPresent(present -> distinct.add((ReproductiveClass) present));
            } else {
                distinct.add((ReproductiveClass) value);
            }
        }
        assertEquals(shape.distinctVocabularyExercised(), distinct.size(),
                "a vocabulary value must be one shared instance, so a million records may only reach "
                        + "the vocabulary and never a copy of it");
        assertEquals(3, ReproductiveClass.values().length,
                "the vocabulary a person is classified into is the thing being priced");
    }

    private static Object sexValueOf(Object record) {
        if (record instanceof PersonShapeNullableSex shaped) {
            return shaped.sex();
        }
        if (record instanceof PersonShapePresentSex shaped) {
            return shaped.sex();
        }
        if (record instanceof PersonShapeUnknownSex shaped) {
            return shaped.sex();
        }
        return null;
    }

    /**
     * The values every record in this harness points at, built once so a measurement can price the
     * record and not the objects behind it.
     */
    private record Context(PersonId id, String name, SettlementId settlement, List<PersonId> parents,
            Optional<PersonId> spouse, Optional<SimulationTime> birth, PersonLocation location,
            Occupation occupation) {

        static Context shared() {
            return new Context(PersonId.of(1L), "Aulus", SettlementId.of(1L), List.of(),
                    Optional.empty(), Optional.of(SimulationTime.of(0L)),
                    PersonLocation.atSettlement(), Occupation.UNASSIGNED);
        }
    }

    /**
     * Bytes one record's construction allocates, which is the object's own size.
     *
     * <p>Reported instead of, and ahead of, the wall clock because it does not depend on the order the
     * shapes are measured in, on how the heap has grown by then, or on what the machine is doing. It
     * is also the sharpest form of the finding: a bare reference adds a field's width to the record
     * and then whatever the allocator's next size class costs, and a stored {@code Optional} adds that
     * <i>and</i> a second object, because {@code Optional} is a class and a present value is a new one
     * for every person.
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
            case ANCHOR -> new PersonShape(context.id(), context.name(), context.settlement(), true,
                    0L, false, context.parents(), context.spouse(), context.birth(), context.location(),
                    context.occupation());
            case NULLABLE_SEX -> new PersonShapeNullableSex(context.id(), context.name(),
                    context.settlement(), true, 0L, false, context.parents(), context.spouse(),
                    context.birth(), context.location(), context.occupation(), ReproductiveClass.MALE);
            case PRESENT_OPTIONAL_SEX -> new PersonShapePresentSex(context.id(), context.name(),
                    context.settlement(), true, 0L, false, context.parents(), context.spouse(),
                    context.birth(), context.location(), context.occupation(),
                    Optional.of(ReproductiveClass.FEMALE));
            case UNKNOWN_SEX -> new PersonShapeUnknownSex(context.id(), context.name(),
                    context.settlement(), true, 0L, false, context.parents(), context.spouse(),
                    context.birth(), context.location(), context.occupation(), Optional.empty());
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
        System.out.printf("identity-heap maxHeap=%.0fMiB size=%d shape=%s retained=%.1fMiB "
                        + "perIdentity=%.1fB%n",
                Runtime.getRuntime().maxMemory() / (1024.0 * 1024.0), size, shape,
                retained / (1024.0 * 1024.0), (double) retained / size);
    }

    private static long ordinalOf(Optional<ReproductiveClass> value) {
        return value.map(ReproductiveClass::ordinal).orElse(-1);
    }

    private enum Shape {
        ANCHOR, NULLABLE_SEX, PRESENT_OPTIONAL_SEX, UNKNOWN_SEX;

        long readBack(List<?> records) {
            if (records.isEmpty()) {
                return 0L;
            }
            return switch (this) {
                case ANCHOR -> ((PersonShape) records.get(records.size() - 1)).id().value();
                case NULLABLE_SEX -> {
                    PersonShapeNullableSex shaped = (PersonShapeNullableSex) records.get(records.size() - 1);
                    yield shaped.id().value() + (shaped.sex() == null ? 0L : 1L);
                }
                case PRESENT_OPTIONAL_SEX -> {
                    PersonShapePresentSex shaped = (PersonShapePresentSex) records.get(records.size() - 1);
                    yield shaped.id().value() + ordinalOf(shaped.sex());
                }
                case UNKNOWN_SEX -> {
                    PersonShapeUnknownSex shaped = (PersonShapeUnknownSex) records.get(records.size() - 1);
                    yield shaped.id().value() + ordinalOf(shaped.sex());
                }
            };
        }

        void assertVocabularyIsShared(List<Object> records) {
            MeasureReproductiveIdentityCostTest.assertVocabularyIsShared(records, this);
        }

        /**
         * How many distinct vocabulary values this shape's records reach.
         *
         * <p>Exact, and chosen so the assertion is about the vocabulary rather than about the heap: a
         * shape that produced fewer than its own generator can produce would mean a value was lost or
         * collapsed, and one that produced more would mean a copy.
         */
        int distinctVocabularyExercised() {
            return switch (this) {
                case ANCHOR, UNKNOWN_SEX -> 0;
                case NULLABLE_SEX -> 2;
                case PRESENT_OPTIONAL_SEX -> ReproductiveClass.values().length;
            };
        }
    }
}
