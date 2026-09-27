package com.citystates.neoforge.persistence;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.neoforge.persistence.PreparedSaveWorker.Generation;
import com.citystates.neoforge.persistence.PreparedSaveWorker.Published;
import com.citystates.simulation.data.PersistedFields;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonId;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.neoforged.neoforge.common.IOUtilities;
import org.junit.jupiter.api.Test;

/**
 * Whether the server-thread encode can leave the server thread without changing the file.
 *
 * <p><b>The question this answers.</b> ADR-0031 measured the save and found that at a million
 * identities the server thread spends seconds of an eleven-second save encoding the whole document
 * before the write even starts, and that this stage crosses one 50 ms tick at roughly eleven thousand
 * identities — far earlier than total save throughput becomes a problem. So the first architecture
 * question is not "how do we shard the file" but "can the encode happen somewhere else while the file
 * stays exactly what it is". That is what the candidates below measure, all through the real codec, the
 * real compression and the real atomic write.
 *
 * <p><b>The candidates, and what each moves off the server thread.</b>
 *
 * <ul>
 *   <li><b>A — synchronous.</b> Today's path, re-measured here so every other row has a baseline from
 *       the same fixture in the same run rather than a number copied from another document. The
 *       document and the encode block the tick; the durable write already does not.
 *   <li><b>B — a frozen generation handed to a background encoder.</b> The server thread captures
 *       references to one complete canonical generation and returns; the worker builds and encodes the
 *       document. The core's capture harness proved the generation is immutable and blind to everything
 *       that happens after it, so what is measured here is the handoff and the wall time.
 *   <li><b>C — the prepared tag retained until the next flush.</b> B plus the memory cost of holding a
 *       whole encoded document in the process. It is measured separately because a candidate that saves
 *       seconds of CPU while retaining hundreds of megabytes is not automatically a win, and the
 *       retained figure is what decides it.
 *   <li><b>D — a prepared file.</b> The worker encodes, compresses, forces and writes a candidate file;
 *       the flush's server-thread share becomes an atomic rename. This is the smallest design that moves
 *       <i>all</i> the expensive work off the tick, and it is the one whose ownership cost has to be
 *       counted honestly.
 *   <li><b>E — an encoded-record cache.</b> Immutable records could keep their encoded form between
 *       saves. Measured here as its three real costs: retained bytes, the invalidation scan it cannot
 *       skip, and the assembly pass that replaces the encode. It is added to no domain record.
 * </ul>
 *
 * <p><b>Why the assertions are part of the measurement.</b> Every candidate asserts what must be true
 * for its numbers to describe the production format: B and C assert the prepared tag encodes to the
 * same bytes as the synchronous one, D asserts the committed file decodes to the world that wrote it and
 * is byte-identical to what the current path writes, and E asserts its cache holds exactly one tag per
 * identity. A candidate whose plumbing is wrong would otherwise report a fast number for a save that
 * does not work.
 *
 * <p><b>Scale is a command.</b> The committed run is ten thousand identities, so an ordinary build pays
 * milliseconds and no other part of the build needs a bigger heap; the recorded runs at a hundred
 * thousand and a million use {@code -Dcitystates.saveScale=100000,1000000} with an explicit
 * {@code -Xmx}. A scale that does not fit is printed as unavailable rather than worked around, because
 * the ceiling is evidence. The harness is in the adapter because a {@code Codec} and a file cannot be
 * in the core; the core's half of the same question — what a capture costs and that it is really frozen
 * — is measured by {@code MeasureSnapshotCaptureCostTest}.
 */
class MeasurePreparedSaveCostTest {

    /** Which identity counts to measure, comma separated; see the class comment for the command. */
    private static final String SCALE_PROPERTY = "citystates.saveScale";

    private static final int[] DEFAULT_SCALES = {10_000};

    /** The key the production save puts the document under, in the handoff's own wrapper. */
    private static final String DATA_KEY = "data";

    @Test
    void measureWhatEachCandidateCostsOnTheServerThread() {
        for (int scale : scales()) {
            try {
                measureCandidates(scale);
            } catch (OutOfMemoryError exhausted) {
                System.out.println("prepared scale=" + scale + " unavailable: " + exhausted);
            }
        }
    }

    private static void measureCandidates(int scale) {
        SavePipelineFixture.World world = SavePipelineFixture.world(scale);
        SimulationData data = world.document();
        int rounds = scale >= 1_000_000 ? 2 : 3;
        Path directory = probeDirectory("prepared-" + scale);
        Path file = directory.resolve("simulation.dat");
        Path candidate = directory.resolve("simulation.dat.candidate");

        // A: today's path. The document and the encode block the tick; the durable write does not.
        long documentNanos = bestOf(rounds, world::document);
        CompoundTag encoded = encode(data);
        long encodeNanos = bestOf(rounds, () -> encode(data));
        long writeNanos = bestOf(rounds, () -> writeQuietly(encoded, file));

        // B: the server thread freezes a generation and hands it over. Everything else is the worker's.
        // The request primitive is measured on a worker with a trivial encoder, because what is being
        // measured is the mutex and the handover and not the encode; the wall time of the real encode is
        // measured beside it and is not a server-thread figure at all.
        long requestNanos = requestCost();
        long handoffNanos = bestOf(rounds, () -> handoff(encoded));
        PreparedSaveWorker worker = new PreparedSaveWorker(MeasurePreparedSaveCostTest::encode,
                "prepared-save-probe-" + scale);
        Published prepared;
        long workerWallNanos;
        try {
            long start = System.nanoTime();
            worker.request(new Generation(1L, data));
            prepared = awaitGeneration(worker, 1L);
            workerWallNanos = System.nanoTime() - start;
            assertFalse(prepared.encodedSynchronously(), "the background encoder finished in time");
            assertArrayEquals(raw(encoded), raw(prepared.tag()),
                    "the prepared document must be the document the synchronous path would have written");
        } finally {
            worker.close();
        }

        // C: what retaining that prepared tag costs while the next generation is being run.
        long retained = retainedBytes(() -> encode(data));
        Census census = census(encoded);

        // D: the worker also writes the file, so the flush's server-thread share is one atomic rename.
        // The candidate is written through the production call, which is what gives it its force and its
        // own internal atomic move; the promotion here is the plain rename on top of that.
        long prepareNanos = bestOf(rounds, () -> writeQuietly(encoded, candidate));
        // Each round prepares a fresh candidate and times only the promotion: a commit consumes the
        // candidate it promotes, so timing the two together would measure preparation again.
        long commitNanos = Long.MAX_VALUE;
        boolean commitAtomic = false;
        for (int round = 0; round < rounds; round++) {
            writeQuietly(encoded, candidate);
            long start = System.nanoTime();
            commitAtomic = commit(candidate, file);
            commitNanos = Math.min(commitNanos, System.nanoTime() - start);
        }
        assertEquals(data, decode(read(file)), "the promoted file must decode to the world that made it");
        assertArrayEquals(gzip(encoded), bytesOf(file),
                "a prepared file must be byte-identical to what the synchronous path writes");

        System.out.printf(Locale.ROOT,
                "prepared scale=%d identities=%d records=%d document=%.1fms encode=%.1fms "
                        + "writeDurable=%.1fms syncServerThread=%.1fms syncTotal=%.1fms "
                        + "workerWall=%.1fms request=%.2fus handoff=%.2fus backgroundServerThread=%.2fus "
                        + "backgroundTotal=%.1fms preparedTagRetained=%.1fMiB retainedPerIdentity=%.0fB "
                        + "tagNodes=%d compounds=%d lists=%d strings=%d primitives=%d "
                        + "prepareFile=%.1fms prepareTotal=%.1fms commitRename=%dus commitAtomic=%s%n",
                scale, scale, world.records(), millis(documentNanos), millis(encodeNanos),
                millis(writeNanos), millis(documentNanos + encodeNanos),
                millis(documentNanos + encodeNanos + writeNanos), millis(workerWallNanos),
                micros(requestNanos), micros(handoffNanos), micros(requestNanos + handoffNanos),
                millis(requestNanos + handoffNanos + commitNanos), mebibytes(retained),
                (double) retained / scale, census.total(), census.compounds(), census.lists(),
                census.strings(), census.primitives(), millis(prepareNanos),
                millis(prepareNanos + commitNanos), commitNanos / 1_000L, commitAtomic);
    }

    /**
     * The encoded-record cache, at the three costs a cache of this shape actually has.
     *
     * <p>The idea is tempting because a save rewrites a world that is mostly unchanged: an identity
     * whose record nobody touched could keep the bytes it had. The measurements below are what such a
     * cache pays. <b>Retained bytes</b>, because a compressed file is small and a decoded NBT graph is
     * not — the same document that is tens of megabytes on disk is a tree of compounds, lists and
     * strings in memory, held for as long as the cache lives. <b>An invalidation scan</b>, because a
     * cache has to notice that a record changed; the core's collections are copy-on-write, so an
     * unchanged record is the same instance and a changed one is a different instance, which makes the
     * scan a reference comparison per identity and nothing more — but it is still a pass over everybody
     * and it cannot be skipped. <b>An assembly pass</b>, because the final document still has to be
     * built from the cached tags.
     *
     * <p>What the cache <i>removes</i> is the encode of the unchanged records, and that is not
     * re-measured here: the marginal measurement beside this harness reports the encode of one person in
     * microseconds, so the work saved is a known multiple of the counts below. The point of this method
     * is the price, and whether the price is one a process can pay is a question the retained bytes
     * answer on their own.
     */
    @Test
    void measureWhatCachingEncodedRecordsWouldCost() {
        for (int scale : scales()) {
            try {
                SavePipelineFixture.World world = SavePipelineFixture.world(scale);
                SimulationData data = world.document();
                int rounds = scale >= 1_000_000 ? 2 : 3;

                long cached = retainedBytes(() -> cacheOf(data));
                Map<PersonId, CachedRecord> cache = cacheOf(data);
                assertEquals(data.people().size(), cache.size(),
                        "the cache must hold exactly one encoded form per identity");
                long scanNanos = bestOf(rounds, () -> scan(data, cache));
                long assembleNanos = bestOf(rounds, () -> assemble(data, cache));
                Census census = census(encode(data));
                System.out.printf(Locale.ROOT,
                        "prepared cache scale=%d identities=%d cacheRetained=%.1fMiB perIdentity=%.0fB "
                                + "scan=%.1fms scanPerIdentity=%.3fus assemble=%.1fms "
                                + "documentTagNodesPerIdentity=%.2f%n",
                        scale, data.people().size(), mebibytes(cached), (double) cached / scale,
                        millis(scanNanos), micros(scanNanos) / scale, millis(assembleNanos),
                        (double) census.total() / scale);
            } catch (OutOfMemoryError exhausted) {
                System.out.println("prepared cache scale=" + scale + " unavailable: " + exhausted);
            }
        }
    }

    /**
     * Queue discipline and generation fencing, with the encoder held open.
     *
     * <p>A background encoder that keeps up is not the interesting case; the interesting case is an
     * encoder that does not, because that is when an unbounded queue would retain one generation per
     * autosave and the process would grow until it died. So the encoder here blocks on its first call
     * and the harness fires fifty generations into a worker stuck on the first one. What must be true
     * afterwards: the worker held two generations while it was stuck — the one it was encoding and the
     * newest request — the generation it published is the newest requested rather than the one it
     * happened to be holding, and every request in between was coalesced away rather than queued.
     *
     * <p>The fence — that a completion may only become authoritative over an older published generation
     * — is asserted directly as well, because with a single encoder the completion order is already the
     * request order and no burst can exercise it. It is a rule about what a design with more than one
     * encoder would be allowed to do, and an assertion is what keeps it a rule rather than a comment.
     */
    @Test
    void proveQueueDisciplineAndGenerationFencing() {
        SavePipelineFixture.World world = SavePipelineFixture.world(10_000);
        SimulationData data = world.document();
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger encodes = new AtomicInteger();
        PreparedSaveWorker worker = new PreparedSaveWorker(document -> {
            if (encodes.incrementAndGet() == 1) {
                awaitQuietly(release);
            }
            return encode(document);
        }, "prepared-save-held-encoder");
        try {
            worker.request(new Generation(1L, data));
            awaitUntil(() -> encodes.get() >= 1, "the worker must have taken the first request");
            for (long generation = 2L; generation <= 50L; generation++) {
                worker.request(new Generation(generation, data));
            }
            assertEquals(2, worker.retainedGenerations(), "a stuck encoder must retain its active"
                    + " generation and the newest request, and nothing else");
            assertEquals(48L, worker.coalescedRequests(),
                    "every request between the active one and the newest must coalesce away");
            assertEquals(1, encodes.get(), "a coalesced request must never be encoded");
            release.countDown();
            Published published = awaitGeneration(worker, 50L);
            assertEquals(50L, published.generation(), "the newest request must be the one published");
            assertEquals(2, encodes.get(), "only the active generation and the newest are encoded");
            assertEquals(2L, worker.completedGenerations());
            assertEquals(1, worker.retainedGenerations(),
                    "once the newest generation is published the worker holds nothing else");
        } finally {
            // Never leave the encoder parked: a failed assertion above must not become a hung run.
            release.countDown();
            worker.close();
        }
        assertTrue(PreparedSaveWorker.mayBecomeAuthoritative(7L, 5L),
                "a newer completion may replace an older published generation");
        assertFalse(PreparedSaveWorker.mayBecomeAuthoritative(5L, 5L),
                "a completion must not replace the same generation already published");
        assertFalse(PreparedSaveWorker.mayBecomeAuthoritative(4L, 5L),
                "an older completion must never become authoritative over a newer generation");
        System.out.println("prepared queue retained=2 coalesced=48 encodes=2 newestWins=50 "
                + "fence=7over5 allowed, 5over5 refused, 4over5 refused");
    }

    /**
     * What a shutdown drain costs, under each policy for a newest generation that is not ready yet.
     *
     * <p>The situation is the one that decides whether a background encoder is safe: the process is
     * stopping, a save has been asked for, and the worker has work outstanding. The three policies are
     * not equivalent, so all three are measured rather than argued about.
     *
     * <ul>
     *   <li><b>Commit what is ready.</b> Costs nothing, and silently commits a world older than the one
     *       the server was asked to save. Its cost is a durability window, not milliseconds.
     *   <li><b>Wait for the worker.</b> No second encode, but the caller blocks for as long as the
     *       background encode takes. On shutdown that is bounded only by the encode itself.
     *   <li><b>Encode the newest on the caller's thread.</b> The fallback the prototype implements: a
     *       generation that never reached the worker is encoded where the caller stands. Its cost is a
     *       whole encode — the stall the candidate exists to remove, paid once, in exchange for not
     *       losing the newest world.
     * </ul>
     *
     * <p>A fourth case is measured beside them: a drain with nothing outstanding, which should cost a
     * thread join and nothing else. A design whose shutdown is always expensive would be a design that
     * stalls on every stop, which is why the cheap case is worth a line.
     */
    @Test
    void measureWhatAShutdownDrainCosts() {
        SavePipelineFixture.World world = SavePipelineFixture.world(10_000);
        SimulationData data = world.document();

        // Policy one and two: the encoder is held open, so nothing is ready and the wait is a real wait.
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger holds = new AtomicInteger();
        PreparedSaveWorker stuck = new PreparedSaveWorker(document -> {
            if (holds.incrementAndGet() == 1) {
                awaitQuietly(release);
            }
            return encode(document);
        }, "prepared-save-stuck-drain");
        try {
            stuck.request(new Generation(1L, data));
            awaitUntil(() -> holds.get() >= 1, "the worker must have taken the request");
            assertNull(stuck.published(), "nothing is published while the encoder is held open");
            assertEquals(1, stuck.retainedGenerations(),
                    "a generation being encoded is a generation being retained");
            long waitStart = System.nanoTime();
            release.countDown();
            Published waited = awaitGeneration(stuck, 1L);
            long waitNanos = System.nanoTime() - waitStart;
            assertFalse(waited.encodedSynchronously(), "waiting must not encode anything twice");
            assertArrayEquals(raw(encode(data)), raw(waited.tag()),
                    "the document waited for must be the document the world describes");
            System.out.printf(Locale.ROOT,
                    "prepared drain commitWhatIsReady=0us waitForWorker=%.1fms%n", millis(waitNanos));
        } finally {
            // Never leave the encoder parked: a failed assertion above must not become a hung run.
            release.countDown();
            stuck.close();
        }

        // Policy three: a generation the worker never received at all. The drain must produce it, and
        // must say that it did, rather than returning the older generation it is holding.
        PreparedSaveWorker behind = new PreparedSaveWorker(MeasurePreparedSaveCostTest::encode,
                "prepared-save-behind-drain");
        try {
            behind.request(new Generation(1L, data));
            awaitGeneration(behind, 1L);
            long drainStart = System.nanoTime();
            Published drained = behind.drain(new Generation(2L, data));
            long drainNanos = System.nanoTime() - drainStart;
            assertEquals(2L, drained.generation(), "the drain must publish the newest state");
            assertTrue(drained.encodedSynchronously(),
                    "a drain that had to produce an unprepared generation must say so");
            assertArrayEquals(raw(encode(data)), raw(drained.tag()),
                    "the document encoded during shutdown must be the one the world describes");
            Path written = writeToProbe(drained.tag());
            assertEquals(data, decode(read(written)),
                    "a document encoded during shutdown must survive a reload");
            System.out.printf(Locale.ROOT,
                    "prepared drain encodeNewest=%.1fms synchronousFallback=true committedState=oldest"
                            + "Loss=one generation%n",
                    millis(drainNanos));
        } finally {
            behind.close();
        }

        // The cheap case: nothing outstanding, so a drain is a stop and a join.
        PreparedSaveWorker idle = new PreparedSaveWorker(MeasurePreparedSaveCostTest::encode,
                "prepared-save-idle-drain");
        try {
            idle.request(new Generation(1L, data));
            awaitGeneration(idle, 1L);
            long idleStart = System.nanoTime();
            Published drained = idle.drain(new Generation(1L, data));
            long idleNanos = System.nanoTime() - idleStart;
            assertNotNull(drained, "a drain with nothing outstanding must still return what is ready");
            assertFalse(drained.encodedSynchronously(),
                    "a drain whose newest generation is already published must not encode again");
            System.out.printf(Locale.ROOT, "prepared drain readyDrain=%.3fms reEncoded=false%n",
                    millis(idleNanos));
        } finally {
            idle.close();
        }
    }

    /**
     * What handing a generation to the worker costs the server thread, measured on a trivial encoder.
     *
     * <p>The request is a synchronised field assignment and a wake-up, so its cost does not depend on the
     * document beside it and measuring it on the real fixture would time the worker instead. A worker
     * whose encoder is a single empty compound gives the primitive's own cost, which is the number that
     * belongs in the candidate's server-thread total.
     */
    private static long requestCost() {
        CompoundTag trivial = new CompoundTag();
        SimulationData data = SavePipelineFixture.world(1).document();
        PreparedSaveWorker worker = new PreparedSaveWorker(document -> trivial, "prepared-save-request");
        try {
            long best = Long.MAX_VALUE;
            for (int round = 0; round < 5; round++) {
                long start = System.nanoTime();
                worker.request(new Generation(round + 1L, data));
                best = Math.min(best, System.nanoTime() - start);
            }
            return best;
        } finally {
            worker.close();
        }
    }

    /** The encoded form of one identity, beside the record instance it was encoded from. */
    private record CachedRecord(Person person, CompoundTag tag) {
    }

    /**
     * The cache a save could keep: one encoded tag per identity, plus the record instance it came from.
     *
     * <p>The instance is stored because that is what makes the scan cheap and correct. The core's
     * collections are copy-on-write, so a record nobody changed is the same object on the next save and
     * a changed record is a different one; comparing references therefore detects exactly the records
     * that need re-encoding, with no deep equality and no dirty tracking in the domain.
     */
    private static Map<PersonId, CachedRecord> cacheOf(SimulationData data) {
        CompoundTag document = encode(data);
        ListTag people = (ListTag) document.get(PersistedFields.PEOPLE);
        assertEquals(data.people().size(), people.size(),
                "the encoded document must hold one tag per identity");
        Map<PersonId, CachedRecord> cache = new HashMap<>(data.people().size() * 2);
        for (int index = 0; index < data.people().size(); index++) {
            Person person = data.people().get(index);
            cache.put(person.id(), new CachedRecord(person, (CompoundTag) people.get(index)));
        }
        return cache;
    }

    /** The invalidation pass a cache cannot skip: one reference comparison per identity. */
    private static long scan(SimulationData data, Map<PersonId, CachedRecord> cache) {
        long changed = 0L;
        for (Person person : data.people()) {
            CachedRecord cached = cache.get(person.id());
            if (cached == null || cached.person() != person) {
                changed++;
            }
        }
        return changed;
    }

    /** The assembly pass that replaces the encode: a list of the cached tags, in identity order. */
    private static long assemble(SimulationData data, Map<PersonId, CachedRecord> cache) {
        ListTag people = new ListTag();
        for (Person person : data.people()) {
            people.add(cache.get(person.id()).tag());
        }
        CompoundTag document = new CompoundTag();
        document.put(PersistedFields.PEOPLE, people);
        return people.size();
    }

    /**
     * Everything a decoded document weighs, so the retained figure can be read against a node count
     * rather than as a bare number of bytes.
     */
    private record Census(long compounds, long lists, long strings, long primitives) {

        long total() {
            return compounds + lists + strings + primitives;
        }
    }

    private static Census census(Tag tag) {
        long compounds = 0L;
        long lists = 0L;
        long strings = 0L;
        long primitives = 0L;
        if (tag instanceof CompoundTag compound) {
            compounds++;
            for (String key : compound.keySet()) {
                Census child = census(compound.get(key));
                compounds += child.compounds();
                lists += child.lists();
                strings += child.strings();
                primitives += child.primitives();
            }
        } else if (tag instanceof ListTag list) {
            lists++;
            for (int index = 0; index < list.size(); index++) {
                Census child = census(list.get(index));
                compounds += child.compounds();
                lists += child.lists();
                strings += child.strings();
                primitives += child.primitives();
            }
        } else if (tag instanceof net.minecraft.nbt.StringTag) {
            strings++;
        } else {
            primitives++;
        }
        return new Census(compounds, lists, strings, primitives);
    }

    private static CompoundTag encode(SimulationData data) {
        return (CompoundTag) SimulationDataCodec.CODEC.encodeStart(NbtOps.INSTANCE, data).getOrThrow();
    }

    private static SimulationData decode(CompoundTag tag) {
        return SimulationDataCodec.CODEC.parse(NbtOps.INSTANCE, tag).getOrThrow();
    }

    private static byte[] bytesOf(Path file) {
        try {
            return Files.readAllBytes(file);
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }

    private static CompoundTag read(Path file) {
        try {
            return NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }

    private static void writeQuietly(CompoundTag tag, Path file) {
        try {
            IOUtilities.writeNbtCompressed(tag, file);
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }

    private static Path writeToProbe(CompoundTag tag) {
        Path file = probeDirectory("prepared-drain").resolve("drained.dat");
        writeQuietly(tag, file);
        return file;
    }

    /**
     * What the save path does with the prepared document: one reference under one key.
     *
     * <p>This is the whole of the handoff a prepared tag needs. The value is put into the wrapper the
     * vanilla save builds, and nothing traverses or copies it — which is why the handoff's cost is a
     * constant and not a per-record figure, and why a prepared tag is a candidate at all.
     */
    private static void handoff(CompoundTag document) {
        CompoundTag wrapper = new CompoundTag();
        wrapper.put(DATA_KEY, document);
        if (wrapper.get(DATA_KEY) == null) {
            throw new AssertionError("the handoff must carry the document");
        }
    }

    /** The promotion a prepared file would need: an atomic rename over the live file. */
    private static boolean commit(Path candidate, Path file) {
        try {
            Files.move(candidate, file, StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (AtomicMoveNotSupportedException unsupported) {
            // The same fallback NeoForge's own atomic write takes, recorded rather than hidden.
            try {
                Files.move(candidate, file, StandardCopyOption.REPLACE_EXISTING);
                return false;
            } catch (IOException failed) {
                throw new UncheckedIOException(failed);
            }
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

    private static byte[] gzip(CompoundTag tag) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            NbtIo.writeCompressed(tag, bytes);
            return bytes.toByteArray();
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }

    /** Bytes still held once the supplier returns and the heap settles, which is a retained figure. */
    private static long retainedBytes(Supplier<?> work) {
        long before = usedHeapAfterGc();
        Object held = work.get();
        if (held == null) {
            throw new AssertionError("a retained measurement must hold something");
        }
        long after = usedHeapAfterGc();
        return after - before;
    }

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

    private static Published awaitGeneration(PreparedSaveWorker worker, long generation) {
        awaitUntil(() -> {
            Published published = worker.published();
            return published != null && published.generation() >= generation;
        }, "generation " + generation + " must be published");
        Published published = worker.published();
        assertNotNull(published, "the awaited generation must have been published");
        return published;
    }

    /**
     * Waits for a condition by spinning, with a bound.
     *
     * <p>Deliberately neither a sleep loop nor a poll interval: these waits are for a worker thread to
     * finish work this harness itself started, and a fixed sleep would either slow every measurement or
     * make an assertion flaky. The bound is what keeps a hang from becoming a hung test run.
     */
    private static void awaitUntil(BooleanSupplier condition, String message) {
        long deadline = System.nanoTime() + 120_000_000_000L;
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("timed out waiting: " + message);
            }
            Thread.onSpinWait();
        }
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while holding an encoder open", interrupted);
        }
    }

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

    private static double millis(long nanos) {
        return nanos / 1_000_000.0;
    }

    private static double micros(long nanos) {
        return nanos / 1_000.0;
    }

    private static double mebibytes(long bytes) {
        return bytes / (1024.0 * 1024.0);
    }
}
