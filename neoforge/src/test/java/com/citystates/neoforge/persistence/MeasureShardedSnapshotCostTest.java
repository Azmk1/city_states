package com.citystates.neoforge.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.data.PersistedFields;
import com.citystates.simulation.data.SimulationData;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.stream.Stream;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.neoforged.neoforge.common.IOUtilities;
import org.junit.jupiter.api.Test;

/**
 * What a dirty subset costs under a sharded snapshot, measured with real encoded records and real
 * durable writes.
 *
 * <p><b>This is a prototype, not a format.</b> Nothing in it is wired into production. It exists to
 * answer one sizing question with bytes and milliseconds rather than intuition: the monolithic format
 * rewrites the whole file for any change at all, so how much of that rewrite can bounded shards avoid,
 * and what does the avoidance cost in files, manifest traffic and per-shard durability work? The shard
 * payloads are real codec output — the person records of a realistic world, encoded once — and every
 * shard is written with the same production call the real save uses, so the fsync-and-rename cost per
 * touched shard is measured rather than assumed.
 *
 * <p><b>What is modelled rather than implemented</b>, stated so nothing here is read as more than it
 * is: the shard key (records are sliced in identity order), the fact that only the person family is
 * sharded while households, buildings, settlements and history would be their own shard families, and
 * the manifest's contents. The manifest is nevertheless written and measured for real, because its cost
 * is what grows as shards get small — a shard layout that is only cheap because it has no index is not
 * cheap at all.
 *
 * <p><b>What the numbers mean.</b> A save under this prototype rewrites only the shards a changed
 * record actually lives in, and then the manifest; a save under the current format rewrites the whole
 * compressed file. The ratio between those two is the write-amplification saving the shard size buys,
 * and the columns beside it are what it costs: files written, manifest bytes, and the wall time of the
 * durability calls. The worst case reported is one changed record per touched shard; the expected
 * column is what a uniformly spread change over the same number of records actually touches, which is
 * the honest middle of the distribution rather than either end.
 */
class MeasureShardedSnapshotCostTest {

    /** How many identities are sharded. Small enough to build and write quickly, large enough to matter. */
    private static final int RECORDS = 10_000;

    /** Records per shard: a hundredfold spread between the smallest and largest layout. */
    private static final int[] SHARD_RECORDS = {100, 1_000, 10_000};

    /** How many records are logically different in a save: a sparse event, a work boundary, a day. */
    private static final int[] DIRTY_RECORDS = {1, 100, 1_000};

    @Test
    void measureWhatADRirtySubsetCostsShardedVersusMonolithic() {
        SavePipelineFixture.World world = SavePipelineFixture.world(RECORDS);
        SimulationData data = world.document();
        CompoundTag root = encode(data);
        ListTag people = root.getListOrEmpty(PersistedFields.PEOPLE);
        assertEquals(RECORDS, people.size(),
                "the prototype shards the person family, so it must hold every identity");
        // Two baselines, because they answer different questions. The people-only figure is what the
        // prototype's whole payload costs as one file, which is the like-for-like comparison against
        // rewriting every shard. The whole document is what the current format actually holds — the
        // other families are measured by MeasureSavePipelineCostTest — and it is printed so the two
        // are not confused with each other.
        long monolithicPeopleBytes = compressedBytes(peopleOnly(people));
        long monolithicDocumentBytes = compressedBytes(root);

        Path base = probeDirectory("sharded");
        for (int shardRecords : SHARD_RECORDS) {
            int shardCount = (RECORDS + shardRecords - 1) / shardRecords;
            Layout layout = new Layout(base.resolve(shardRecords + "-records"), shardRecords, shardCount);
            // A warm-up pass each way, untimed and then discarded: the first durable write into a fresh
            // directory pays directory and anti-virus work a real save does not pay, and the first read
            // pays class loading. Both are reported from the second pass, which is what a running world
            // actually does.
            layout.writeAll(people);
            long fullWriteNanos = layout.writeAll(people);
            layout.readAll();
            long readAllNanos = layout.readAll();
            System.out.printf(Locale.ROOT,
                    "shard shardRecords=%d shards=%d files=%d manifestBytes=%d shardBytes=%d "
                            + "peopleBytes=%d documentBytes=%d fullWrite=%.1fms readAll=%.1fms%n",
                    shardRecords, shardCount, layout.fileCount(), layout.manifestBytes(),
                    layout.totalShardBytes(), monolithicPeopleBytes, monolithicDocumentBytes,
                    millis(fullWriteNanos), millis(readAllNanos));

            for (int dirty : DIRTY_RECORDS) {
                int worstTouched = Math.min(dirty, shardCount);
                double expectedTouched = expectedTouchedShards(shardCount, dirty);
                // The rewrite writes the shards a changed record lives in and then the manifest. The
                // first shards stand in for "spread across shards", which is the case that decides the
                // size, and the number of records inside a shard does not change its bytes: a shard is
                // rewritten whole whatever changed in it.
                long rewriteNanos = layout.rewriteFirst(people, worstTouched);
                long rewrittenBytes = layout.bytesOfFirst(worstTouched) + layout.manifestBytes();
                long expectedBytes = (long) Math.round(layout.averageShardBytes() * expectedTouched)
                        + layout.manifestBytes();
                // Every shard touched is the degenerate case: the format then writes the whole payload
                // plus a manifest, which is strictly worse than one file, and that is the finding rather
                // than a bug. Below it, sharding must rewrite strictly less.
                assertTrue(rewrittenBytes < monolithicPeopleBytes || worstTouched == shardCount,
                        "sharding must rewrite less than the whole payload while any shard is untouched");
                System.out.printf(Locale.ROOT,
                        "shard shardRecords=%d dirty=%d touchedWorst=%d touchedExpected=%.1f "
                                + "rewrittenBytes=%d expectedBytes=%d peopleBytes=%d "
                                + "rewrite=%.1fms factor=%.1fx%n",
                        shardRecords, dirty, worstTouched, expectedTouched, rewrittenBytes,
                        expectedBytes, monolithicPeopleBytes, millis(rewriteNanos),
                        (double) monolithicPeopleBytes / rewrittenBytes);
            }
        }
    }

    /**
     * How many shards a change of {@code dirty} records touches, in expectation, when each record is
     * equally likely to be anywhere: the complement of every record landing in a different shard.
     */
    private static double expectedTouchedShards(int shards, int dirty) {
        return shards * (1.0 - Math.pow(1.0 - 1.0 / shards, dirty));
    }

    /**
     * One sharded layout on disk: a fixed number of shard files plus a manifest naming them.
     *
     * <p>The manifest is what makes a sharded snapshot safe to write: shards are written first, and the
     * manifest that names them is replaced last, so the state a crash leaves behind is either the
     * previous manifest's world or the new one. That is the same commit shape the current single file
     * gets from a single atomic rename, and it is the reason a sharded format does not need a
     * write-ahead log to stay crash-consistent.
     */
    private static final class Layout {

        private final Path directory;
        private final int shardRecords;
        private final int shardCount;
        private final long[] shardBytes;
        private long generation;

        Layout(Path directory, int shardRecords, int shardCount) {
            this.directory = directory;
            this.shardRecords = shardRecords;
            this.shardCount = shardCount;
            this.shardBytes = new long[shardCount];
            try {
                Files.createDirectories(directory);
            } catch (IOException failed) {
                throw new UncheckedIOException(failed);
            }
        }

        /** Every shard, then the manifest: what the first save of this format costs. */
        long writeAll(ListTag people) {
            long start = System.nanoTime();
            for (int shard = 0; shard < shardCount; shard++) {
                writeShard(shard, people);
            }
            writeManifest();
            return System.nanoTime() - start;
        }

        /** Only the first {@code touched} shards, then the manifest: what a save of a dirty subset costs. */
        long rewriteFirst(ListTag people, int touched) {
            long start = System.nanoTime();
            for (int shard = 0; shard < touched; shard++) {
                writeShard(shard, people);
            }
            writeManifest();
            return System.nanoTime() - start;
        }

        /** Reads and parses every shard, which is what a restart of this format pays. */
        long readAll() {
            long start = System.nanoTime();
            long read = 0L;
            for (int shard = 0; shard < shardCount; shard++) {
                read += readShard(shard).getListOrEmpty(PersistedFields.PEOPLE).size();
            }
            long elapsed = System.nanoTime() - start;
            assertEquals((long) RECORDS, read, "every record must come back from the shard files");
            return elapsed;
        }

        private void writeShard(int shard, ListTag people) {
            int from = shard * shardRecords;
            int to = Math.min(from + shardRecords, people.size());
            ListTag slice = new ListTag();
            for (int index = from; index < to; index++) {
                slice.addAndUnwrap(people.get(index));
            }
            CompoundTag payload = new CompoundTag();
            payload.put(PersistedFields.DATA_VERSION, IntTag.valueOf(SimulationData.CURRENT_VERSION));
            payload.put(PersistedFields.TICK, LongTag.valueOf(SavePipelineFixture.TICK));
            payload.put(PersistedFields.PEOPLE, slice);
            Path file = shardFile(shard);
            write(payload, file);
            shardBytes[shard] = sizeOf(file);
        }

        private CompoundTag readShard(int shard) {
            try {
                return NbtIo.readCompressed(shardFile(shard), NbtAccounter.unlimitedHeap());
            } catch (IOException failed) {
                throw new UncheckedIOException(failed);
            }
        }

        /**
         * The commit point: a manifest naming every shard, its record count and its bytes, and the
         * generation it belongs to. Written last, and written atomically, so a crash before it leaves
         * the previous generation's world named by the previous manifest.
         */
        private void writeManifest() {
            generation++;
            ListTag shards = new ListTag();
            for (int shard = 0; shard < shardCount; shard++) {
                CompoundTag entry = new CompoundTag();
                entry.put("index", IntTag.valueOf(shard));
                entry.put("bytes", LongTag.valueOf(shardBytes[shard]));
                entry.put("records", IntTag.valueOf(Math.min((shard + 1) * shardRecords, RECORDS)
                        - shard * shardRecords));
                shards.addAndUnwrap(entry);
            }
            CompoundTag manifest = new CompoundTag();
            manifest.put("generation", LongTag.valueOf(generation));
            manifest.put(PersistedFields.DATA_VERSION, IntTag.valueOf(SimulationData.CURRENT_VERSION));
            manifest.put("shards", shards);
            write(manifest, directory.resolve("manifest.dat"));
        }

        private Path shardFile(int shard) {
            return directory.resolve(String.format(Locale.ROOT, "shard-%05d.dat", shard));
        }

        long manifestBytes() {
            return sizeOf(directory.resolve("manifest.dat"));
        }

        long totalShardBytes() {
            long total = 0L;
            for (long bytes : shardBytes) {
                total += bytes;
            }
            return total;
        }

        long bytesOfFirst(int touched) {
            long total = 0L;
            for (int shard = 0; shard < Math.min(touched, shardBytes.length); shard++) {
                total += shardBytes[shard];
            }
            return total;
        }

        double averageShardBytes() {
            return (double) totalShardBytes() / shardCount;
        }

        /** A count of the files on disk, because a shard layout's file count is part of its cost. */
        long fileCount() {
            try (Stream<Path> files = Files.list(directory)) {
                return files.count();
            } catch (IOException failed) {
                throw new UncheckedIOException(failed);
            }
        }
    }

    private static CompoundTag encode(SimulationData data) {
        return (CompoundTag) SimulationDataCodec.CODEC.encodeStart(NbtOps.INSTANCE, data).getOrThrow();
    }

    /** The person payload on its own, which is what a shard family of people adds up to. */
    private static CompoundTag peopleOnly(ListTag people) {
        CompoundTag payload = new CompoundTag();
        payload.put(PersistedFields.DATA_VERSION, IntTag.valueOf(SimulationData.CURRENT_VERSION));
        payload.put(PersistedFields.TICK, LongTag.valueOf(SavePipelineFixture.TICK));
        payload.put(PersistedFields.PEOPLE, people);
        return payload;
    }

    private static void write(CompoundTag tag, Path file) {
        try {
            IOUtilities.writeNbtCompressed(tag, file);
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }

    /** The bytes the whole document's compression produces: what the current format rewrites per save. */
    private static long compressedBytes(CompoundTag tag) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            NbtIo.writeCompressed(tag, bytes);
            return bytes.size();
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }

    private static long sizeOf(Path file) {
        try {
            return Files.size(file);
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }

    /** A scratch directory inside the module's build output, never a world folder. */
    private static Path probeDirectory(String name) {
        Path directory = Path.of("build", "tmp", "save-pipeline-probe", name);
        try {
            Files.createDirectories(directory);
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
        return directory;
    }

    private static double millis(long nanos) {
        return nanos / 1_000_000.0;
    }
}
