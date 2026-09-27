package com.citystates.neoforge.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.person.Occupation;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.person.PersonLocation;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.WorldPosition;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import org.junit.jupiter.api.Test;

/**
 * What one identity costs in the save file, measured through the real codec.
 *
 * <p><b>Why this is here and not in the core's performance set.</b> The core owns the persisted
 * shape, so building and restoring a document is measured there. The encoding is the adapter's — a
 * {@code Codec} cannot live in the core — and the adapter has no performance source set, because the
 * fixture this needs is tiny: two documents whose only difference is a thousand identities. The
 * measurement is the difference between them, so it is the <i>marginal</i> bytes and time per
 * identity that get reported, and the fixed cost of a document cancels out of it entirely.
 *
 * <p>Two encodings are reported for each shape, because they answer different questions. The
 * uncompressed figure is the NBT the codec produced, which is what the shape costs to represent. The
 * compressed figure is the file on disk, which is what a world actually pays — and it is much the
 * smaller of the two, which is why a save-size estimate that only counts raw NBT overstates it and
 * one that only counts compressed bytes understates it.
 *
 * <p>Names are measured separately as well, in both a unique-name shape and a shared-name one,
 * because a string per identity is the single largest variable in the record and the two bounds are
 * far apart. Nothing here is a gate on production behaviour: the round trip is asserted so the sizes
 * describe a real encoding, and then the figures are printed.
 */
class MeasurePersonSaveSizeTest {

    /** Two counts differing by a round thousand, so the marginal cost is exact arithmetic. */
    private static final int SMALL = 100;

    private static final int LARGE = 1_100;

    private static final long TICK = 20_000_000L;

    private static final Settlement SETTLEMENT = new Settlement(SettlementId.of(1L), "Aquileia",
            SimulationTime.ZERO, WorldPosition.overworld(64, -32), 1_100L, Settlement.MAX_CAPACITY);

    @Test
    void measureTheMarginalCostOfOneIdentity() {
        for (String shape : List.of("unique-names", "shared-name")) {
            Measured small = measure(SMALL, shape);
            Measured large = measure(LARGE, shape);
            int added = LARGE - SMALL;
            System.out.printf(Locale.ROOT,
                    "identity-save shape=%s n=%d rawPerIdentity=%.1fB gzipPerIdentity=%.1fB "
                            + "encodePerIdentity=%.1fus decodePerIdentity=%.1fus rawTotal=%dB "
                            + "gzipTotal=%dB%n",
                    shape, LARGE, (double) (large.rawBytes() - small.rawBytes()) / added,
                    (double) (large.gzipBytes() - small.gzipBytes()) / added,
                    (double) (large.encodeNanos() - small.encodeNanos()) / added / 1_000.0,
                    (double) (large.decodeNanos() - small.decodeNanos()) / added / 1_000.0,
                    large.rawBytes(), large.gzipBytes());
            assertTrue(large.rawBytes() > small.rawBytes(),
                    "more identities must encode to more bytes, or the marginal cost is not measured");
            assertTrue(large.gzipBytes() > small.gzipBytes(),
                    "more identities must compress to more bytes too");
        }
    }

    private static Measured measure(int people, String shape) {
        SimulationData data = document(people, shape);
        // Encoded once up front so the size is taken from the same value every round uses, and so
        // the first, JIT-cold round is a warm-up rather than the measurement. The fastest of three
        // is reported for the same reason the core's harnesses do it: it is the round least
        // disturbed by everything else in this process.
        CompoundTag encoded = encode(data);
        assertEquals(data, decode(encoded),
                "the encoded document round-trips before its size is reported");
        long encodeNanos = bestOf(3, () -> encode(data));
        long decodeNanos = bestOf(3, () -> decode(encoded));
        assertEquals(people, decode(encoded).people().size());
        return new Measured(uncompressedBytes(encoded), compressedBytes(encoded), encodeNanos,
                decodeNanos);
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
     * One settlement and its living people, with the mixture that makes a record big: a name, a
     * known birth for two thirds, a parent for a quarter, an occupation for a third. No households,
     * buildings or history, so the marginal figure is one person record and nothing else — the
     * shapes that hang off identity are measured by the core's footprint harness, which can build
     * them at a scale this document could not.
     */
    private static SimulationData document(int people, String shape) {
        List<Person> residents = new ArrayList<>(people);
        for (long id = 1L; id <= people; id++) {
            boolean knownBirth = id % 3L != 0L;
            List<PersonId> parents = knownBirth && id > 3L && id % 4L == 0L
                    ? List.of(PersonId.of(id - 1L))
                    : List.of();
            Occupation occupation = id % 3L == 0L
                    ? (id % 2L == 0L ? Occupation.laborer() : Occupation.craftsman())
                    : Occupation.UNASSIGNED;
            residents.add(new Person(PersonId.of(id), name(id, shape), SettlementId.of(1L), true, 0L,
                    false, parents, Optional.empty(),
                    knownBirth ? Optional.of(SimulationTime.of(id)) : Optional.empty(),
                    PersonLocation.atSettlement(), occupation));
        }
        return new SimulationData(SimulationData.CURRENT_VERSION, TICK, SimulationData.DEFAULT_SEED,
                List.of(SETTLEMENT), List.copyOf(residents), List.of(), List.of(),
                WorldHistory.empty().all());
    }

    /**
     * The two name shapes. A unique name is what a real world has and is ten to fifteen characters;
     * the shared name is the same one-byte-per-person case, and the gap between them is how much of
     * the record a string actually is.
     */
    private static String name(long id, String shape) {
        if ("shared-name".equals(shape)) {
            return "P" + (id % 26L);
        }
        return "Aulus Verus " + id;
    }

    private static CompoundTag encode(SimulationData data) {
        Tag encoded = SimulationDataCodec.CODEC.encodeStart(NbtOps.INSTANCE, data).getOrThrow();
        return (CompoundTag) encoded;
    }

    private static SimulationData decode(Tag tag) {
        return SimulationDataCodec.CODEC.parse(NbtOps.INSTANCE, tag).getOrThrow();
    }

    /** The NBT the document is, before the file's compression: the shape's own size. */
    private static long uncompressedBytes(CompoundTag tag) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            NbtIo.write(tag, out);
            out.flush();
            return bytes.size();
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }

    /** The bytes a world would actually hold, written exactly as the save path writes them. */
    private static long compressedBytes(CompoundTag tag) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            NbtIo.writeCompressed(tag, bytes);
            return bytes.size();
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }

    private record Measured(long rawBytes, long gzipBytes, long encodeNanos, long decodeNanos) {
    }
}
