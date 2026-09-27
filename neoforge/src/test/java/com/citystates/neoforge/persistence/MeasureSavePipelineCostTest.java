package com.citystates.neoforge.persistence;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.building.Building;
import com.citystates.simulation.building.BuildingId;
import com.citystates.simulation.building.BuildingProjection;
import com.citystates.simulation.building.BuildingType;
import com.citystates.simulation.building.Construction;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.history.HistoricalFact;
import com.citystates.simulation.history.PersonBorn;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.person.Occupation;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.person.PersonLocation;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.neoforged.neoforge.common.IOUtilities;
import org.junit.jupiter.api.Test;

/**
 * The whole save pipeline, stage by stage, through the real codec and the real file write.
 *
 * <p><b>Why this is in the adapter and not the core's performance set.</b> Every stage here is either
 * the codec or the file, and a {@code Codec} cannot live in the core. So the core measures what it
 * owns — the document, the validation, the restore, the dirty counts — and this measures the other
 * half: NBT encoding, gzip compression, the durable write, the read and the decode. The two are joined
 * in {@code docs/PERFORMANCE.md}, where the arithmetic is labelled as arithmetic.
 *
 * <p><b>What each stage is, in production terms.</b> The server's autosave calls
 * {@code collectDirtyTagsToSave} on the server thread, which encodes the whole document to NBT and
 * returns; the file write then happens on NeoForge's I/O pool through
 * {@code IOUtilities.writeNbtCompressed} — a temporary file, a force to disk and an atomic rename.
 * Those are the three numbers printed as document, encode and write: the first two block the server's
 * tick, the third does not. The write deliberately uses the production call rather than
 * {@code NbtIo.writeCompressed}, because the difference between them <i>is</i> the fsync and the
 * rename, and a durability design has to know what those cost.
 *
 * <p><b>The scale is a command, not a default.</b> The committed run is ten thousand identities, so an
 * ordinary {@code ./gradlew build} pays milliseconds for this and no other part of the build gets a
 * larger heap. The recorded runs at a hundred thousand and a million are taken with
 * {@code -Dcitystates.saveScale=100000} and an explicit {@code -Xmx}; a scale that does not fit is
 * reported as unavailable rather than worked around, because the ceiling is evidence.
 */
class MeasureSavePipelineCostTest {

    /** Which identity counts to measure, comma separated; see the class comment for the command. */
    private static final String SCALE_PROPERTY = "citystates.saveScale";

    private static final int[] DEFAULT_SCALES = {10_000};

    /** How many records each marginal pair adds, large enough for gzip's own overhead to cancel. */
    private static final int MARGINAL_RECORDS = 1_000;

    /** The birth tick every marginal document uses; the fact and the person must agree on it. */
    private static final long BIRTH_TICK = 10L;

    @Test
    void measureTheWholeSavePipelineAtScale() {
        for (int scale : scales()) {
            try {
                measure(scale);
            } catch (OutOfMemoryError exhausted) {
                System.out.println("save scale=" + scale + " unavailable: " + exhausted);
            }
        }
    }

    private static void measure(int scale) {
        SavePipelineFixture.World world = SavePipelineFixture.world(scale);
        Path directory = probeDirectory("pipeline-" + scale);
        Path file = directory.resolve("simulation.dat");

        // The document: the save path's first step, and the point every cross-reference is checked.
        long documentNanos = bestOf(3, world::document);
        SimulationData data = world.document();

        // Encoding: what the server thread spends before the write is even handed off.
        CompoundTag encoded = encode(data);
        long rawBytes = uncompressedBytes(encoded);
        long encodeNanos = bestOf(3, () -> encode(data));

        // The durable write, through the production call: temporary file, force, atomic rename.
        long writeNanos = bestOf(3, () -> writeQuietly(encoded, file));
        long gzipBytes = sizeOf(file);

        // Reading it back and decoding it, which is what a restart pays.
        SimulationData loaded = decode(read(file));
        assertEquals(data, loaded, "the file that was written must decode to the world that wrote it");
        long readDecodeNanos = bestOf(3, () -> decode(read(file)));

        // Restoring every family from the decoded document, which is the rest of the load.
        long restoreNanos = bestOf(3, () -> SavePipelineFixture.restore(world));

        // The same state must encode to the same bytes, or a snapshot is not a function of the world
        // and every durability argument resting on "the file describes the state" is weaker than it
        // looks.
        assertArrayEquals(raw(encode(data)), raw(encode(data)),
                "encoding the same document twice must produce identical bytes");

        long saveAllocation = allocatedBy(() -> writeQuietly(encode(data), file));
        long records = world.records();
        System.out.printf(Locale.ROOT,
                "save scale=%d identities=%d records=%d document=%.1fms encode=%.1fms rawBytes=%d "
                        + "gzipBytes=%d writeDurable=%.1fms readDecode=%.1fms restore=%.1fms "
                        + "saveTotal=%.1fms savePerIdentity=%.2fus rawPerRecord=%.2fB "
                        + "gzipPerRecord=%.3fB rawPerIdentity=%.1fB gzipPerIdentity=%.2fB "
                        + "saveAllocation=%.1fMiB%n",
                scale, scale, records, millis(documentNanos), millis(encodeNanos), rawBytes, gzipBytes,
                millis(writeNanos), millis(readDecodeNanos), millis(restoreNanos),
                millis(documentNanos + encodeNanos + writeNanos),
                (documentNanos + encodeNanos + writeNanos) / 1_000.0 / scale,
                (double) rawBytes / records, (double) gzipBytes / records,
                (double) rawBytes / scale, (double) gzipBytes / scale,
                mebibytes(saveAllocation));
    }

    /**
     * What one record of each family costs, measured as the difference between two documents that
     * differ by exactly one of them.
     *
     * <p>The marginal method is the only way to attribute bytes to a family without guessing: a
     * document holding one more household than another differs in that household's record and nothing
     * else, so the difference <i>is</i> the record. The pairs are deliberately tiny, and the context
     * they cancel is the minimum a record of that family needs to be a valid document at all — a
     * settlement for a person to belong to, members for a household to hold, a person and a birth time
     * for a birth fact to describe. Each pair is asserted to differ by exactly one record of the family
     * being measured, so a mistyped pair cannot report a context's cost as a record's.
     *
     * <p>These are the figures the write-amplification arithmetic uses: a save rewrites the whole file,
     * so what one changed record costs a whole-world format is the entire file, and what it would cost a
     * delta format is the marginal size below.
     */
    @Test
    void measureTheMarginalCostOfEachRecordFamily() {
        for (String family : List.of("person", "household", "settlement", "birth-fact")) {
            SimulationData small = pair(family, false);
            SimulationData large = pair(family, true);
            assertEquals(MARGINAL_RECORDS, count(large, family) - count(small, family),
                    "the " + family + " pair must differ by exactly " + MARGINAL_RECORDS
                            + " records of that family and nothing else");
            long rawDelta = uncompressedBytes(encode(large)) - uncompressedBytes(encode(small));
            long gzipDelta = gzipBytes(encode(large)) - gzipBytes(encode(small));
            // The two timings are taken inside one round each, and the smallest difference across
            // rounds is reported. Timing the large and small documents in separate batches instead
            // makes the difference read a fraction of a millisecond of just-in-time drift as a
            // negative per-record cost, which is what the first version of this harness printed.
            long encodeDelta = bestDifference(() -> encode(large), () -> encode(small));
            CompoundTag encodedLarge = encode(large);
            CompoundTag encodedSmall = encode(small);
            long decodeDelta = bestDifference(() -> decode(encodedLarge), () -> decode(encodedSmall));
            System.out.printf(Locale.ROOT,
                    "save marginal family=%s rawBytes=%.2f gzipBytes=%.2f encode=%.2fus decode=%.2fus%n",
                    family, (double) rawDelta / MARGINAL_RECORDS,
                    (double) gzipDelta / MARGINAL_RECORDS, encodeDelta / 1_000.0 / MARGINAL_RECORDS,
                    decodeDelta / 1_000.0 / MARGINAL_RECORDS);
            assertTrue(rawDelta > 0L, family + " must add bytes, or the marginal cost is not measured");
            assertTrue(gzipDelta >= 0L, family + " must not shrink the compressed document");
        }
    }

    private static long count(SimulationData data, String family) {
        return switch (family) {
            case "person" -> data.people().size();
            case "household" -> data.households().size();
            case "settlement" -> data.settlements().size();
            case "birth-fact" -> data.history().size();
            default -> throw new IllegalArgumentException("unknown family " + family);
        };
    }

    /**
     * The same shape with {@link #MARGINAL_RECORDS} more of one family, and the shape without them.
     *
     * <p>Each pair is a whole real document rather than a synthetic fragment, because the point is to
     * measure what the <i>file</i> costs: a pair of tiny documents would measure gzip's own header and
     * block alignment instead of the record, which is exactly what the first version of this harness
     * did — one added person "cost" ninety-one compressed bytes that way, and the whole-file figure
     * said the same world pays twelve per record. The pairs are therefore large enough for the
     * difference to be the record's own bytes, and every added record is one the model would really
     * hold: a household of four members, a settlement with its ledger, a birth fact carrying its own
     * person snapshot.
     */
    private static SimulationData pair(String family, boolean oneMore) {
        int add = oneMore ? MARGINAL_RECORDS : 0;
        return switch (family) {
            case "person" -> peopleDocument(1_000 + add);
            case "household" -> householdDocument(add);
            case "settlement" -> settlementDocument(1_000 + add);
            case "birth-fact" -> birthFactDocument(add);
            default -> throw new IllegalArgumentException("unknown family " + family);
        };
    }

    /** Identities and nothing else: the person record's own cost, with no household or fact beside it. */
    private static SimulationData peopleDocument(int people) {
        List<Person> residents = new java.util.ArrayList<>(people);
        for (long id = 1L; id <= people; id++) {
            residents.add(person(id, false));
        }
        return document(List.of(settlement(1L, people)), residents, List.of(), List.of());
    }

    /** Four people per household, one household per four identities, with no homes and no facts. */
    private static SimulationData householdDocument(int households) {
        List<Person> residents = new java.util.ArrayList<>(4_000);
        for (long id = 1L; id <= 4_000L; id++) {
            residents.add(person(id, false));
        }
        List<Household> built = new java.util.ArrayList<>(households);
        for (int index = 0; index < households; index++) {
            long first = index * 4L + 1L;
            built.add(new Household(HouseholdId.of(index + 1L), SettlementId.of(1L),
                    List.of(PersonId.of(first), PersonId.of(first + 1L), PersonId.of(first + 2L),
                            PersonId.of(first + 3L)),
                    Optional.empty()));
        }
        return document(List.of(settlement(1L, 4_000L)), residents, built, List.of());
    }

    /** Settlements with their ledgers, and nothing else. */
    private static SimulationData settlementDocument(int settlements) {
        List<Settlement> built = new java.util.ArrayList<>(settlements);
        for (long id = 1L; id <= settlements; id++) {
            built.add(settlement(id, 100L));
        }
        return document(built, List.of(), List.of(), List.of());
    }

    /** A known birth for every identity, and a birth fact carrying a second snapshot of the first ones. */
    private static SimulationData birthFactDocument(int facts) {
        List<Person> residents = new java.util.ArrayList<>(1_000);
        List<HistoricalFact> built = new java.util.ArrayList<>(facts);
        for (long id = 1L; id <= 1_000L; id++) {
            Person person = person(id, true);
            residents.add(person);
            if (id <= facts) {
                built.add(new PersonBorn(SimulationTime.of(BIRTH_TICK), person));
            }
        }
        return document(List.of(settlement(1L, 1_000L)), residents, List.of(), built);
    }

    private static SimulationData document(List<Settlement> settlements, List<Person> people,
            List<Household> households, List<HistoricalFact> history) {
        return new SimulationData(SimulationData.CURRENT_VERSION, SavePipelineFixture.TICK,
                SimulationData.DEFAULT_SEED, settlements, people, List.of(), households, history);
    }

    private static Settlement settlement(long id, long population) {
        return new Settlement(SettlementId.of(id), "Settlement " + id, SimulationTime.of(id),
                com.citystates.simulation.WorldPosition.overworld((int) (id % 4_096L) * 512,
                        (int) (id / 4_096L) * 512),
                population, SavePipelineFixture.PEOPLE_PER_SETTLEMENT,
                com.citystates.simulation.resource.ResourceLedger.of(
                        com.citystates.simulation.resource.ResourceKind.FOOD, population * 3L));
    }

    private static Person person(long id, boolean knownBirth) {
        return new Person(PersonId.of(id), "Aulus Verus " + id, SettlementId.of(1L), true, 0L, false,
                List.of(), Optional.empty(),
                knownBirth ? Optional.of(SimulationTime.of(BIRTH_TICK)) : Optional.empty(),
                PersonLocation.atSettlement(), Occupation.UNASSIGNED);
    }

    private static int[] scales() {
        String configured = System.getProperty(SCALE_PROPERTY);
        if (configured == null || configured.isBlank()) {
            return DEFAULT_SCALES;
        }
        String[] parts = configured.split(",");
        int[] scales = new int[parts.length];
        for (int index = 0; index < parts.length; index++) {
            scales[index] = Integer.parseInt(parts[index].strip());
        }
        return scales;
    }

    private static CompoundTag encode(SimulationData data) {
        return (CompoundTag) SimulationDataCodec.CODEC.encodeStart(NbtOps.INSTANCE, data).getOrThrow();
    }

    private static SimulationData decode(CompoundTag tag) {
        return SimulationDataCodec.CODEC.parse(NbtOps.INSTANCE, tag).getOrThrow();
    }

    /** The file, read back exactly as the server reads it. */
    private static CompoundTag read(Path file) {
        try {
            return NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }

    /** The durable, atomic write the production path uses: temporary file, force, rename. */
    private static void writeQuietly(CompoundTag tag, Path file) {
        try {
            IOUtilities.writeNbtCompressed(tag, file);
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }

    /** The bytes the file's compression produces, without touching the disk. */
    private static long gzipBytes(CompoundTag tag) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            NbtIo.writeCompressed(tag, bytes);
            return bytes.size();
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }

    private static byte[] raw(CompoundTag tag) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            NbtIo.write(tag, out);
            out.flush();
            return bytes.toByteArray();
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }

    private static long uncompressedBytes(CompoundTag tag) {
        return raw(tag).length;
    }

    private static long sizeOf(Path file) {
        try {
            return Files.size(file);
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }

    /**
     * A scratch directory inside the module's build output, which version control ignores and which is
     * not the world's own folder: this measurement must not be able to write anything that looks like a
     * saved world.
     */
    private static Path probeDirectory(String name) {
        Path directory = Path.of("build", "tmp", "save-pipeline-probe", name);
        try {
            Files.createDirectories(directory);
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
        return directory;
    }

    private static long bestOf(int rounds, Runnable work) {
        long best = Long.MAX_VALUE;
        for (int round = 0; round < rounds; round++) {
            long start = System.nanoTime();
            work.run();
            best = Math.min(best, System.nanoTime() - start);
        }
        return best;
    }

    /**
     * The difference between two pieces of work, with both sides interleaved and each keeping its own
     * fastest round.
     *
     * <p>Interleaving is the point: timing all the rounds of one side and then all the rounds of the
     * other lets just-in-time compilation land on whichever ran second, and subtracting the two minima
     * then reports that drift as a per-record cost. Both sides see the same warm-up this way, and the
     * minimum is still the round least disturbed by everything else in the process — the same rule the
     * rest of this project's measurements follow.
     */
    private static long bestDifference(Runnable larger, Runnable smaller) {
        long bestLarger = Long.MAX_VALUE;
        long bestSmaller = Long.MAX_VALUE;
        for (int round = 0; round < 5; round++) {
            long largerStart = System.nanoTime();
            larger.run();
            bestLarger = Math.min(bestLarger, System.nanoTime() - largerStart);
            long smallerStart = System.nanoTime();
            smaller.run();
            bestSmaller = Math.min(bestSmaller, System.nanoTime() - smallerStart);
        }
        return bestLarger - bestSmaller;
    }

    private static double millis(long nanos) {
        return nanos / 1_000_000.0;
    }

    private static double mebibytes(long bytes) {
        return bytes < 0L ? -1.0 : bytes / (1024.0 * 1024.0);
    }

    private static long allocatedBy(Runnable work) {
        long before = allocatedBytes();
        work.run();
        long after = allocatedBytes();
        return before < 0L || after < 0L ? -1L : after - before;
    }

    private static long allocatedBytes() {
        return ALLOCATIONS == null ? -1L
                : ALLOCATIONS.getThreadAllocatedBytes(Thread.currentThread().threadId());
    }

    private static final com.sun.management.ThreadMXBean ALLOCATIONS = allocationBean();

    private static com.sun.management.ThreadMXBean allocationBean() {
        java.lang.management.ThreadMXBean bean = java.lang.management.ManagementFactory.getThreadMXBean();
        return bean instanceof com.sun.management.ThreadMXBean sun
                && sun.isThreadAllocatedMemorySupported() ? sun : null;
    }
}
