package com.citystates.neoforge.persistence;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.neoforge.persistence.SimulationPersistenceService.Commit;
import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.building.Building;
import com.citystates.simulation.building.BuildingId;
import com.citystates.simulation.building.BuildingProjection;
import com.citystates.simulation.building.BuildingType;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.building.Construction;
import com.citystates.simulation.building.ConstructionSubsystem;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.data.SimulationSnapshot;
import com.citystates.simulation.history.PersonBorn;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.household.Household;
import com.citystates.simulation.household.HouseholdId;
import com.citystates.simulation.household.Households;
import com.citystates.simulation.person.Occupation;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.person.PersonLocation;
import com.citystates.simulation.person.Persons;
import com.citystates.simulation.person.WorkRoutineSubsystem;
import com.citystates.simulation.resource.ResourceKind;
import com.citystates.simulation.resource.ResourceLedger;
import com.citystates.simulation.settlement.FoodProductionSubsystem;
import com.citystates.simulation.settlement.HouseholdConsumptionSubsystem;
import com.citystates.simulation.settlement.PopulationSubsystem;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import com.citystates.simulation.settlement.SubsistenceDriftSubsystem;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.NbtUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The prepared file is the file: same bytes, same reader, same world.
 *
 * <p><b>Why this is the load-bearing compatibility test.</b> Task 33 changes where the save is written
 * and never what is written, so the only way to be sure of that is to compare bytes against the wrapper
 * the game's own saved-data writer builds, and to load a prepared file the way a restart loads it. The
 * bytes assertion is deliberately written out from vanilla's shape — the document under {@code data},
 * with the game's data version beside it, gzipped — rather than by calling the production preparer's own
 * helpers, because a test that reuses the code it checks proves only that the code is self-consistent.
 *
 * <p>The other half is that a save is never half a world. A birth writes a person, a household's
 * membership and a historical fact, and a day boundary writes several collections at once; both are
 * committed as one generation and read back as one, and the document constructor refuses a file that is
 * only part of one. That refusal is what makes the assertion "the reloaded world equals the captured
 * one" stronger than a byte comparison: it is a comparison of two validated worlds.
 */
class PreparedSaveFileTest {

    @TempDir
    Path directory;

    /**
     * Byte compatibility with the vanilla wrapper, asserted rather than assumed.
     *
     * <p>The expected file is built here the way {@code SavedDataStorage.encodeUnchecked} builds it: the
     * document under the key {@code data}, plus {@code NbtUtils.addCurrentDataVersion}, written with the
     * same compressed NBT call. Equality of the two byte arrays is the whole guarantee that a world saved
     * by this design is a world the unmodified game loads.
     */
    @Test
    void aPreparedFileIsByteForByteWhatTheGameItselfWouldHaveWritten() throws IOException {
        SavePipelineFixture.World world = SavePipelineFixture.world(30);
        SimulationSnapshot snapshot = snapshot(world, SavePipelineFixture.TICK);
        Path prepared = directory.resolve("simulation.dat");

        new CodecSavePreparer().prepare(snapshot, prepared);

        SimulationData document = snapshot.document();
        CompoundTag vanilla = new CompoundTag();
        vanilla.put("data", encode(document));
        NbtUtils.addCurrentDataVersion(vanilla);

        assertEquals("data", CodecSavePreparer.DATA_KEY,
                "the wrapper key is vanilla's own, and this test pins it against the literal above");
        assertArrayEquals(gzip(vanilla), bytes(prepared),
                "a prepared file must be byte-identical to what the game's own writer produces");
        assertEquals(document, readVanillaWay(prepared),
                "and the game's own reader shape must decode it to the world that prepared it");
    }

    /**
     * The file the service commits is the file a restart reads: exactly the committed generation, and
     * nothing else in the directory, however tempting the leftovers look.
     */
    @Test
    void aRestartReadsExactlyTheCommittedGenerationAndNeverACandidate() {
        SavePipelineFixture.World world = SavePipelineFixture.world(30);
        SimulationSnapshot committed = snapshot(world, SavePipelineFixture.TICK);
        Path file = directory.resolve("simulation.dat");

        try (SimulationPersistenceService service = service(file)) {
            service.request(committed);
            await("the generation must be prepared", () -> service.state().prepared() >= 1L);
            assertEquals(Commit.PROMOTED, service.commitForFlush());
        }

        // A crash mid-preparation of some later session, left behind on purpose: a newer stamp, junk
        // contents, and a name the service itself would use.
        writeFile(directory.resolve("simulation.dat.9.prepared"), "a candidate nobody may believe");

        try (SimulationPersistenceService restarted = service(file)) {
            assertFalse(Files.exists(directory.resolve("simulation.dat.9.prepared")),
                    "an abandoned candidate must be reclaimed rather than read");
            assertEquals(0L, restarted.state().committed(),
                    "generation numbers are per session and are never recovered from the directory");
            assertEquals(committed.document(), readVanillaWay(file),
                    "a restart must read the committed generation and only the committed generation");
        }
    }

    /**
     * A birth is three writes in one generation — a person, a household's membership and a fact — and a
     * reload must show all three or none, which is what "one validated world" means.
     */
    @Test
    void aBirthSurvivesAPreparedFileWhole() {
        Fixture fixture = fixture();
        fixture.simulation.birthPerson("Newborn", fixture.first, fixture.second, fixture.household);
        SimulationSnapshot snapshot = fixture.simulation.captureSnapshot();
        Path file = directory.resolve("simulation.dat");

        commit(file, snapshot);

        SimulationData restarted = readVanillaWay(file);
        assertEquals(snapshot.document(), restarted);

        Person newborn = restarted.people().stream()
                .filter(person -> person.name().equals("Newborn"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("the newborn must be in the reloaded world"));
        assertEquals(List.of(fixture.first, fixture.second), newborn.parents(),
                "the parents the birth recorded must survive the file");
        Household household = restarted.households().stream()
                .filter(candidate -> candidate.id().equals(fixture.household))
                .findFirst()
                .orElseThrow();
        assertTrue(household.members().contains(newborn.id()),
                "the household membership written by the same birth must survive with it");
        assertEquals(1L, restarted.history().stream()
                .filter(PersonBorn.class::isInstance)
                .count(), "and exactly one birth fact must exist for it");
    }

    /**
     * A day boundary changes several collections at once, and the committed generation is the whole
     * post-boundary world: every family reloads, not the subset the last subsystem happened to touch.
     */
    @Test
    void aDayBoundaryIsCommittedAndReloadedAllOrNothing() {
        SavePipelineFixture.World world = SavePipelineFixture.world(8);
        long boundary = 20_016_000L;
        WorldSimulation simulation = new WorldSimulation(new SimulationContext(
                SimulationTime.of(boundary - 1L), NO_WORLD, Settlements.restore(world.settlements()),
                WorldHistory.restore(world.history()), new SimulationRandom(SimulationData.DEFAULT_SEED),
                Persons.restore(world.people()), Buildings.restore(world.buildings()),
                Households.restore(world.households())), List.of(new PopulationSubsystem(),
                        new SubsistenceDriftSubsystem(), new ConstructionSubsystem(),
                        new WorkRoutineSubsystem(), new FoodProductionSubsystem(),
                        new HouseholdConsumptionSubsystem()));
        simulation.restoreTick(boundary - 1L);
        simulation.tick();

        SimulationSnapshot snapshot = simulation.captureSnapshot();
        Path file = directory.resolve("simulation.dat");
        commit(file, snapshot);

        SimulationData restarted = readVanillaWay(file);
        assertEquals(boundary, restarted.tick(), "the committed generation is the post-boundary world");
        assertEquals(snapshot.settlements(), restarted.settlements());
        assertEquals(snapshot.people(), restarted.people());
        assertEquals(snapshot.buildings(), restarted.buildings());
        assertEquals(snapshot.households(), restarted.households());
        assertEquals(snapshot.history(), restarted.history(),
                "every family must be the captured one, not a partially written world");
    }

    /**
     * The file is one complete generation even when the generation is empty.
     *
     * <p>An empty world is the shape most likely to be written wrongly — there is no record to notice a
     * missing list — and it is a real state: a world nobody has simulated yet. It also pins the declared
     * list fields, which regressed once already for a different reason.
     */
    @Test
    void anEmptyWorldIsStillACompleteFile() {
        SimulationSnapshot empty = new SimulationSnapshot(0L, SimulationData.DEFAULT_SEED, List.of(),
                List.of(), List.of(), List.of(), List.of());
        Path file = directory.resolve("simulation.dat");

        commit(file, empty);

        CompoundTag root = readTag(file);
        assertTrue(root.contains("data"), "the wrapper is written even with nothing inside it");
        assertTrue(root.getInt("DataVersion").isPresent(),
                "and the game's data version is beside it, as its own writer puts it");
        assertEquals(SimulationData.fresh(), readVanillaWay(file));
    }

    // ------------------------------------------------------------------------------------------
    // The fixture
    // ------------------------------------------------------------------------------------------

    private void commit(Path file, SimulationSnapshot snapshot) {
        SimulationPersistenceService service = service(file);
        try {
            service.request(snapshot);
            await("the generation must be prepared", () -> service.state().prepared() >= 1L);
            assertEquals(Commit.PROMOTED, service.commitForFlush(),
                    "a prepared generation must be promoted rather than prepared a second time");
        } finally {
            service.close();
        }
        assertFalse(service.state().workerAlive(),
                "closing must stop the worker rather than leave it to the process");
    }

    private static SimulationPersistenceService service(Path file) {
        return new SimulationPersistenceService(file, new CodecSavePreparer(), (message, cause) -> {
            throw new AssertionError("persistence reported a failure: " + message, cause);
        });
    }

    private static SimulationSnapshot snapshot(SavePipelineFixture.World world, long tick) {
        return new SimulationSnapshot(tick, SimulationData.DEFAULT_SEED, world.settlements(),
                world.people(), world.buildings(), world.households(), world.history());
    }

    /** The load path a restart takes: the game's compressed read, then the codec on the payload. */
    private static SimulationData readVanillaWay(Path file) {
        return SimulationDataCodec.CODEC.parse(NbtOps.INSTANCE,
                readTag(file).getCompound("data").orElseThrow()).getOrThrow();
    }

    private static CompoundTag readTag(Path file) {
        try {
            return NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }

    private static CompoundTag encode(SimulationData document) {
        return (CompoundTag) SimulationDataCodec.CODEC.encodeStart(NbtOps.INSTANCE, document)
                .getOrThrow();
    }

    private static byte[] bytes(Path file) {
        try {
            return Files.readAllBytes(file);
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

    private static void writeFile(Path path, String contents) {
        try {
            Files.writeString(path, contents);
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }

    private static void await(String message, BooleanSupplier condition) {
        long deadline = System.nanoTime() + 60_000_000_000L;
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("timed out waiting: " + message);
            }
            Thread.onSpinWait();
        }
    }

    private record Fixture(WorldSimulation simulation, PersonId first, PersonId second,
            HouseholdId household) {
    }

    /**
     * A world small enough to read: one settlement, two living people in one household, one hall.
     *
     * <p>It is complete enough for a legal birth — two distinct living parents and a household to join —
     * which is the operation whose three-part commit this file is testing.
     */
    private static Fixture fixture() {
        Settlement settlement = new Settlement(SettlementId.of(1L), "Test", SimulationTime.of(10L),
                WorldPosition.overworld(0, 0), 2L, Settlement.MAX_CAPACITY,
                ResourceLedger.of(ResourceKind.FOOD, 10L));
        Person first = person(1L, "First");
        Person second = person(2L, "Second");
        Household household = new Household(HouseholdId.of(1L), SettlementId.of(1L),
                List.of(first.id(), second.id()), Optional.empty());
        Building hall = new Building(BuildingId.of(1L), BuildingType.HALL, SettlementId.of(1L),
                WorldPosition.overworld(0, 0), 64,
                new Construction(Construction.DEFAULT_REQUIRED_WORK, Construction.DEFAULT_REQUIRED_WORK),
                BuildingProjection.notStarted());

        WorldSimulation simulation = new WorldSimulation(new SimulationContext(SimulationTime.of(100L),
                NO_WORLD, Settlements.restore(List.of(settlement)), WorldHistory.empty(),
                new SimulationRandom(7L), Persons.restore(List.of(first, second)),
                Buildings.restore(List.of(hall)), Households.restore(List.of(household))), List.of());
        simulation.restoreTick(100L);
        return new Fixture(simulation, first.id(), second.id(), household.id());
    }

    private static Person person(long id, String name) {
        return new Person(PersonId.of(id), name, SettlementId.of(1L), true, 0L, false, List.of(),
                Optional.empty(), Optional.empty(), PersonLocation.atSettlement(),
                Occupation.UNASSIGNED);
    }

    /** The simulation must never read the Minecraft world, so any read here fails the test. */
    private static final WorldView NO_WORLD = new WorldView() {
        @Override
        public long worldGameTime() {
            throw new AssertionError("the simulation must not read the Minecraft clock");
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            throw new AssertionError("the simulation must not inspect or load chunks");
        }
    };
}
