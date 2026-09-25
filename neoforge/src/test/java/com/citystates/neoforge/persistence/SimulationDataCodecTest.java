package com.citystates.neoforge.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.citystates.simulation.SimulationContext;
import com.citystates.simulation.SimulationRandom;
import com.citystates.simulation.SimulationTime;
import com.citystates.simulation.WorldDimension;
import com.citystates.simulation.WorldPosition;
import com.citystates.simulation.WorldSimulation;
import com.citystates.simulation.WorldView;
import com.citystates.simulation.data.PersistedFields;
import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.data.SimulationDataMigrations;
import com.citystates.simulation.history.HistoricalFact;
import com.citystates.simulation.history.PersonDied;
import com.citystates.simulation.history.SettlementFounded;
import com.citystates.simulation.history.WorldHistory;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.person.PersonId;
import com.citystates.simulation.person.Persons;
import com.citystates.simulation.settlement.PopulationSubsystem;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import com.citystates.simulation.settlement.Settlements;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import org.junit.jupiter.api.Test;

/**
 * Headless integration test for the persistence boundary: the real codec, real NBT operations and
 * the real migration chain, with no game running.
 *
 * <p>This is where the glue stops being untested. The core's unit tests prove the model round-trips
 * through {@link SimulationData}; this proves the bytes do, and that a file written by any previous
 * schema still loads.
 */
class SimulationDataCodecTest {

    /**
     * The seed these fixtures carry. Deliberately not {@link SimulationData#DEFAULT_SEED}, so a test
     * can tell "the seed was written and read back" from "the default was applied on read".
     */
    private static final long SEED = 0xA5A5_1234_5678L;

    private static final WorldView NO_WORLD = new WorldView() {
        @Override
        public long worldGameTime() {
            return 0L;
        }

        @Override
        public boolean isChunkLoaded(int chunkX, int chunkZ) {
            return false;
        }
    };

    @Test
    void roundTripsSettlementStateThroughNbt() {
        SimulationData data = dataWithTwoSettlements();

        assertEquals(data, decode(encode(data)));
    }

    @Test
    void roundTripsLogicalPeopleAndProjectionFencingThroughNbt() {
        SimulationData data = dataWithPeople();

        SimulationData decoded = decode(encode(data));

        assertEquals(data, decoded);
        assertEquals(1, decoded.people().size());
        Person person = decoded.people().get(0);
        assertEquals(PersonId.of(1L), person.id());
        assertEquals("Lucia", person.name());
        assertEquals(SettlementId.of(1L), person.settlementId());
        assertEquals(4L, person.projectionEpoch());
        assertTrue(person.alive());
        assertTrue(person.projectionActive());
    }

    @Test
    void roundTripsDeadPersonAndDeathHistoryThroughNbt() {
        SimulationData data = dataWithDeath();

        SimulationData decoded = decode(encode(data));

        assertEquals(data, decoded);
        assertEquals(1, decoded.people().size());
        Person dead = decoded.people().get(0);
        assertEquals(PersonId.of(1L), dead.id());
        assertFalse(dead.alive());
        assertFalse(dead.projectionActive());
        assertEquals(2, decoded.history().size());
        PersonDied death = (PersonDied) decoded.history().get(1);
        assertEquals(SimulationTime.of(40L), death.at());
        assertEquals(dead, death.person());
    }

    @Test
    void roundTripsFoundingHistoryThroughNbt() {
        SimulationData data = dataWithHistory();

        SimulationData decoded = decode(encode(data));

        assertEquals(data, decoded);
        assertEquals(2, decoded.history().size());
        SettlementFounded first = (SettlementFounded) decoded.history().get(0);
        assertEquals("Aquileia", first.settlement().name());
        assertEquals(WorldDimension.OVERWORLD, first.settlement().location().dimension());
        SettlementFounded second = (SettlementFounded) decoded.history().get(1);
        assertEquals("minecraft:the_nether", second.settlement().location().dimension().id());
    }

    @Test
    void writesLifeStateAndHistoryTypeFieldsExplicitly() {
        CompoundTag encoded = encode(dataWithDeath());
        CompoundTag person = (CompoundTag) encoded.getList(PersistedFields.PEOPLE).orElseThrow().get(0);
        ListTag history = encoded.getList(PersistedFields.HISTORY).orElseThrow();

        assertEquals(false, person.getBoolean(PersistedFields.PERSON_LIFE_STATE).orElseThrow());
        assertEquals("settlement_founded",
                ((CompoundTag) history.get(0)).getString(PersistedFields.HISTORY_TYPE).orElseThrow());
        assertEquals("person_died",
                ((CompoundTag) history.get(1)).getString(PersistedFields.HISTORY_TYPE).orElseThrow());
    }

    /** The on-disk vocabulary is owned by the core, so this pins the glue to {@link PersistedFields}. */
    @Test
    void writesTheFieldNamesTheCoreDeclares() {
        CompoundTag encoded = encode(dataWithHistory());

        assertTrue(encoded.contains(PersistedFields.DATA_VERSION));
        assertTrue(encoded.contains(PersistedFields.TICK));
        assertTrue(encoded.contains(PersistedFields.PEOPLE));
        assertTrue(encoded.contains(PersistedFields.HISTORY));

        ListTag settlements = encoded.getList(PersistedFields.SETTLEMENTS).orElseThrow();
        assertEquals(2, settlements.size());
        for (Tag settlement : settlements) {
            CompoundTag asCompound = (CompoundTag) settlement;
            assertTrue(asCompound.contains(PersistedFields.SETTLEMENT_ID));
            assertTrue(asCompound.contains(PersistedFields.SETTLEMENT_NAME));
            assertTrue(asCompound.contains(PersistedFields.SETTLEMENT_FOUNDED_AT));
            assertTrue(asCompound.contains(PersistedFields.SETTLEMENT_POPULATION));
            assertTrue(asCompound.contains(PersistedFields.SETTLEMENT_SUBSISTENCE_CAPACITY));
            assertTrue(asCompound.contains(PersistedFields.SETTLEMENT_DIMENSION));
            assertTrue(asCompound.contains(PersistedFields.SETTLEMENT_X));
            assertTrue(asCompound.contains(PersistedFields.SETTLEMENT_Z));
        }
        // Written explicitly even when it is the overworld, so a future change of default cannot
        // reinterpret data written today.
        assertEquals(List.of("minecraft:overworld", "minecraft:the_nether"), settlements.stream()
                .map(settlement -> ((CompoundTag) settlement)
                        .getString(PersistedFields.SETTLEMENT_DIMENSION).orElseThrow())
                .toList());

        CompoundTag firstFact = (CompoundTag) encoded.getList(PersistedFields.HISTORY).orElseThrow().get(0);
        assertTrue(firstFact.contains(PersistedFields.HISTORY_TYPE));
        assertTrue(firstFact.contains(PersistedFields.HISTORY_AT));
        assertTrue(firstFact.contains(PersistedFields.HISTORY_SETTLEMENT));
        assertTrue(((CompoundTag) firstFact.get(PersistedFields.HISTORY_SETTLEMENT)).contains(PersistedFields.SETTLEMENT_NAME));
    }

    @Test
    void roundTripsAWorldWithNoSettlementsOrHistoryYet() {
        SimulationData empty = SimulationData.fresh();

        assertEquals(empty, decode(encode(empty)));
    }

    /**
     * A world with nothing in it still has a shape. This is a regression test for a real defect:
     * {@code optionalFieldOf(name, List.of())} omits the field whenever the value equals the default,
     * so the empty history silently vanished from every file this build wrote, leaving a document
     * whose shape depended on a default and which only the version number distinguished from a
     * schema-1 file. Found by loading a real world, not by a test — hence this test.
     */
    @Test
    void alwaysWritesTheListFieldsEvenWhenTheyAreEmpty() {
        CompoundTag encoded = encode(SimulationData.fresh());

        assertTrue(encoded.contains(PersistedFields.SETTLEMENTS));
        assertTrue(encoded.contains(PersistedFields.PEOPLE));
        assertTrue(encoded.contains(PersistedFields.HISTORY));
        assertTrue(encoded.getList(PersistedFields.SETTLEMENTS).orElseThrow().isEmpty());
        assertTrue(encoded.getList(PersistedFields.PEOPLE).orElseThrow().isEmpty());
        assertTrue(encoded.getList(PersistedFields.HISTORY).orElseThrow().isEmpty());
        assertEquals(SimulationData.fresh(), decode(encoded));
    }

    /**
     * The compatibility guarantee, at the byte level: a version 1 file has no {@code settlements}
     * field at all, because the build that wrote it had never heard of settlements.
     */
    @Test
    void decodesAversionOneDocumentThatHasNoSettlementsField() {
        CompoundTag writtenByVersionOne = new CompoundTag();
        writtenByVersionOne.putInt(PersistedFields.DATA_VERSION, 1);
        writtenByVersionOne.putLong(PersistedFields.TICK, 12_000L);

        SimulationData decoded = SimulationDataCodec.CODEC
                .parse(NbtOps.INSTANCE, writtenByVersionOne)
                .getOrThrow();
        assertTrue(decoded.settlements().isEmpty());
        assertTrue(decoded.history().isEmpty());

        SimulationData migrated = SimulationDataMigrations.migrate(decoded);

        assertTrue(migrated.isCurrent());
        assertEquals(12_000L, migrated.tick());
        assertTrue(migrated.settlements().isEmpty());
        assertTrue(migrated.history().isEmpty());
    }

    /**
     * The upgrade path for the build that shipped settlements but did not yet know about dimensions
     * or history: locations without a dimension meant the overworld, and history stays empty rather
     * than being back-filled from founding times we happen to know.
     */
    @Test
    void decodesAVersionTwoDocumentWithoutDimensionsOrHistory() {
        CompoundTag writtenByVersionTwo = encode(dataWithTwoSettlements());
        writtenByVersionTwo.putInt(PersistedFields.DATA_VERSION, 2);
        writtenByVersionTwo.remove(PersistedFields.HISTORY);
        for (Tag settlement : writtenByVersionTwo.getList(PersistedFields.SETTLEMENTS).orElseThrow()) {
            ((CompoundTag) settlement).remove(PersistedFields.SETTLEMENT_DIMENSION);
        }

        SimulationData decoded = SimulationDataCodec.CODEC
                .parse(NbtOps.INSTANCE, writtenByVersionTwo)
                .getOrThrow();

        for (Settlement settlement : decoded.settlements()) {
            assertEquals(WorldDimension.OVERWORLD, settlement.location().dimension());
        }
        assertTrue(decoded.history().isEmpty());

        SimulationData migrated = SimulationDataMigrations.migrate(decoded);

        assertTrue(migrated.isCurrent());
        assertEquals(2, migrated.settlements().size());
        assertTrue(migrated.history().isEmpty(), "migrating must not invent historical facts");
    }

    /**
     * The documented cost of tolerating a missing dimension: a document that lost the field is read
     * as the overworld rather than rejected. Accepted, because the alternative is one decoder per
     * schema version; see {@code docs/adr/0005-dimension-aware-locations.md}.
     */
    @Test
    void readsADocumentWithoutADimensionAsTheOverworld() {
        CompoundTag stripped = encode(dataWithTwoSettlements());
        for (Tag settlement : stripped.getList(PersistedFields.SETTLEMENTS).orElseThrow()) {
            ((CompoundTag) settlement).remove(PersistedFields.SETTLEMENT_DIMENSION);
        }

        SimulationData decoded = SimulationDataCodec.CODEC.parse(NbtOps.INSTANCE, stripped).getOrThrow();

        assertEquals(SimulationData.CURRENT_VERSION, decoded.dataVersion());
        for (Settlement settlement : decoded.settlements()) {
            assertEquals(WorldDimension.OVERWORLD, settlement.location().dimension());
        }
    }

    /**
     * The upgrade path for the build that shipped history: a version 3 document has neither a
     * population nor a subsistence capacity field anywhere, and every settlement it does have — and
     * every settlement its founding facts carry — takes the founding baselines. The baselines are
     * written back on the next save, and no time is credited for however long the world has been
     * running.
     */
    @Test
    void decodesAVersionThreeDocumentWithoutPopulationOrCapacityUsingTheFoundingBaselines() {
        CompoundTag writtenByVersionThree = encode(dataWithHistory());
        writtenByVersionThree.putInt(PersistedFields.DATA_VERSION, 3);
        stripDemographicFields(writtenByVersionThree.getList(PersistedFields.SETTLEMENTS).orElseThrow());
        for (Tag fact : writtenByVersionThree.getList(PersistedFields.HISTORY).orElseThrow()) {
            stripDemographicFields(
                    ((CompoundTag) fact).getCompound(PersistedFields.HISTORY_SETTLEMENT).orElseThrow());
        }

        SimulationData decoded = SimulationDataCodec.CODEC
                .parse(NbtOps.INSTANCE, writtenByVersionThree)
                .getOrThrow();

        assertEquals(3, decoded.dataVersion());
        for (Settlement settlement : decoded.settlements()) {
            assertEquals(Settlement.INITIAL_POPULATION, settlement.population());
            assertEquals(Settlement.INITIAL_CAPACITY, settlement.subsistenceCapacity());
        }
        for (HistoricalFact fact : decoded.history()) {
            Settlement founded = ((SettlementFounded) fact).settlement();
            assertEquals(Settlement.INITIAL_POPULATION, founded.population());
            assertEquals(Settlement.INITIAL_CAPACITY, founded.subsistenceCapacity());
        }

        SimulationData migrated = SimulationDataMigrations.migrate(decoded);

        assertTrue(migrated.isCurrent());
        assertEquals(2, migrated.settlements().size());
        assertEquals(2, migrated.history().size());
        for (Settlement settlement : migrated.settlements()) {
            assertEquals(Settlement.INITIAL_POPULATION, settlement.population());
            assertEquals(Settlement.INITIAL_CAPACITY, settlement.subsistenceCapacity());
        }
    }

    /**
     * The seed is written explicitly, even when it is the default, so a file this build writes
     * describes its own reproducibility rather than leaving a reader to infer it from a constant.
     */
    @Test
    void alwaysWritesTheSeedEvenWhenItIsTheDefault() {
        CompoundTag encoded = encode(SimulationData.fresh());

        assertTrue(encoded.contains(PersistedFields.SEED),
                "the seed must be written, or a reader has to guess how this world was generated");
        assertEquals(SimulationData.DEFAULT_SEED,
                encoded.getLong(PersistedFields.SEED).orElseThrow());
    }

    /** A chosen seed survives the NBT round trip exactly, rather than being defaulted on read. */
    @Test
    void roundTripsAChosenSeedUnchanged() {
        SimulationData data = new SimulationData(
                SimulationData.CURRENT_VERSION, 4800L, SEED, List.of(), List.of());

        SimulationData decoded = decode(encode(data));

        assertEquals(SEED, decoded.seed());
        assertEquals(SEED, decode(encode(decoded)).seed());
    }

    @Test
    void decodesAVersionSevenWithoutLifeStateOrFactTypesAsLivingWithFoundingHistory() {
        CompoundTag writtenByVersionSeven = encode(dataWithLivingPersonAndFoundingHistory());
        writtenByVersionSeven.putInt(PersistedFields.DATA_VERSION, 7);
        for (Tag person : writtenByVersionSeven.getList(PersistedFields.PEOPLE).orElseThrow()) {
            ((CompoundTag) person).remove(PersistedFields.PERSON_LIFE_STATE);
        }
        for (Tag fact : writtenByVersionSeven.getList(PersistedFields.HISTORY).orElseThrow()) {
            ((CompoundTag) fact).remove(PersistedFields.HISTORY_TYPE);
        }

        SimulationData decoded = decode(writtenByVersionSeven);
        SimulationData migrated = SimulationDataMigrations.migrate(decoded);

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertEquals(1, migrated.people().size());
        assertTrue(migrated.people().get(0).alive());
        assertEquals(1, migrated.history().size());
        assertEquals(SettlementFounded.class, migrated.history().get(0).getClass());
    }

    @Test
    void decodesAVersionSixDocumentWithoutPeopleUsingAnEmptyList() {
        CompoundTag writtenByVersionSix = encode(dataWithTwoSettlements());
        writtenByVersionSix.putInt(PersistedFields.DATA_VERSION, 6);
        writtenByVersionSix.remove(PersistedFields.PEOPLE);

        SimulationData decoded = decode(writtenByVersionSix);
        assertEquals(6, decoded.dataVersion());
        assertTrue(decoded.people().isEmpty());

        SimulationData migrated = SimulationDataMigrations.migrate(decoded);
        assertTrue(migrated.isCurrent());
        assertTrue(migrated.people().isEmpty());
        assertEquals(2, migrated.settlements().size());
    }

    /**
     * The upgrade path for the build that shipped subsistence capacity but no seed: a version 5
     * document has no seed anywhere, and the world takes the one documented legacy seed.
     *
     * <p>The point of the test is the absence. There is nothing in a v5 file to recover a seed from,
     * so a decoder that invented one — from the tick, the settlements, anything — would pass a
     * round-trip test and fail here. Every seedless world gets the same constant, which is what
     * makes an upgraded world's evolution reproducible across installs.
     */
    @Test
    void decodesAVersionFiveDocumentWithoutASeedUsingTheLegacyDefault() {
        CompoundTag writtenByVersionFive = encode(dataWithTwoSettlements());
        writtenByVersionFive.putInt(PersistedFields.DATA_VERSION, 5);
        writtenByVersionFive.remove(PersistedFields.SEED);

        assertFalse(writtenByVersionFive.contains(PersistedFields.SEED),
                "the fixture must actually lack a seed, or this proves nothing");

        SimulationData decoded = SimulationDataCodec.CODEC
                .parse(NbtOps.INSTANCE, writtenByVersionFive)
                .getOrThrow();

        assertEquals(5, decoded.dataVersion());
        assertEquals(SimulationData.DEFAULT_SEED, decoded.seed());
        assertEquals(2, decoded.settlements().size());

        SimulationData migrated = SimulationDataMigrations.migrate(decoded);

        assertTrue(migrated.isCurrent());
        assertEquals(SimulationData.DEFAULT_SEED, migrated.seed(),
                "a seedless world must keep the documented default after migration");
    }

    /** Re-saving a migrated seedless document writes the legacy seed explicitly. */
    @Test
    void reSavingAVersionFiveDocumentWritesTheLegacySeedExplicitly() {
        CompoundTag writtenByVersionFive = encode(dataWithTwoSettlements());
        writtenByVersionFive.putInt(PersistedFields.DATA_VERSION, 5);
        writtenByVersionFive.remove(PersistedFields.SEED);

        SimulationData decoded = SimulationDataCodec.CODEC
                .parse(NbtOps.INSTANCE, writtenByVersionFive)
                .getOrThrow();
        CompoundTag reSaved = encode(SimulationDataMigrations.migrate(decoded));

        assertEquals(SimulationData.CURRENT_VERSION, reSaved.getInt(PersistedFields.DATA_VERSION).orElseThrow());
        assertEquals(SimulationData.DEFAULT_SEED, reSaved.getLong(PersistedFields.SEED).orElseThrow(),
                "the legacy seed must be written out, so the next build reads a value rather than a default");
    }

    /** A v1 file has no seed either, and takes the same default: every seedless world agrees. */
    @Test
    void aVersionOneDocumentAlsoTakesTheLegacySeed() {
        CompoundTag writtenByVersionOne = new CompoundTag();
        writtenByVersionOne.putInt(PersistedFields.DATA_VERSION, 1);
        writtenByVersionOne.putLong(PersistedFields.TICK, 12_000L);

        SimulationData decoded = SimulationDataCodec.CODEC
                .parse(NbtOps.INSTANCE, writtenByVersionOne)
                .getOrThrow();

        assertEquals(SimulationData.DEFAULT_SEED, decoded.seed());
        assertEquals(SimulationData.DEFAULT_SEED, SimulationDataMigrations.migrate(decoded).seed());
    }

    /** A negative seed is legal: the whole long range is usable and nothing sorts or compares it. */
    @Test
    void acceptsANegativeSeed() {
        SimulationData data = new SimulationData(
                SimulationData.CURRENT_VERSION, 0L, Long.MIN_VALUE, List.of(), List.of());

        assertEquals(Long.MIN_VALUE, decode(encode(data)).seed());
    }

    /**
     * Two worlds that differ only in their seed encode to different documents, so the seed is
     * genuinely part of the saved state rather than a field that happens to be written.
     */
    @Test
    void twoSeedsEncodeToDifferentDocuments() {
        CompoundTag first = encode(new SimulationData(
                SimulationData.CURRENT_VERSION, 0L, 1L, List.of(), List.of()));
        CompoundTag second = encode(new SimulationData(
                SimulationData.CURRENT_VERSION, 0L, 2L, List.of(), List.of()));

        assertNotEquals(first, second);
    }

    /**
     * The upgrade path for the build that shipped population but not subsistence capacity: a version
     * 4 document has a population on every settlement and no capacity, and the capacity takes the
     * founding baseline rather than being rejected or invented per settlement. The saved population
     * is kept exactly, so a world at its old equilibrium resumes where it was.
     */
    @Test
    void decodesAVersionFourDocumentWithoutCapacityUsingTheFoundingBaseline() {
        CompoundTag writtenByVersionFour = encode(dataWithTwoSettlements());
        writtenByVersionFour.putInt(PersistedFields.DATA_VERSION, 4);
        stripCapacity(writtenByVersionFour.getList(PersistedFields.SETTLEMENTS).orElseThrow());
        for (Tag settlement : writtenByVersionFour.getList(PersistedFields.SETTLEMENTS).orElseThrow()) {
            ((CompoundTag) settlement).putLong(PersistedFields.SETTLEMENT_POPULATION, 137L);
        }

        SimulationData decoded = SimulationDataCodec.CODEC
                .parse(NbtOps.INSTANCE, writtenByVersionFour)
                .getOrThrow();

        assertEquals(4, decoded.dataVersion());
        for (Settlement settlement : decoded.settlements()) {
            assertEquals(137L, settlement.population());
            assertEquals(Settlement.INITIAL_CAPACITY, settlement.subsistenceCapacity());
        }

        SimulationData migrated = SimulationDataMigrations.migrate(decoded);

        assertTrue(migrated.isCurrent());
        assertEquals(2, migrated.settlements().size());
        for (Settlement settlement : migrated.settlements()) {
            assertEquals(137L, settlement.population());
            assertEquals(Settlement.INITIAL_CAPACITY, settlement.subsistenceCapacity());
        }
    }

    /** A v4 file is rewritten as v5 with the capacity actually present, not merely defaulted. */
    @Test
    void reSavingAVersionFourDocumentWritesTheFoundingCapacityExplicitly() {
        CompoundTag writtenByVersionFour = encode(dataWithTwoSettlements());
        writtenByVersionFour.putInt(PersistedFields.DATA_VERSION, 4);
        stripCapacity(writtenByVersionFour.getList(PersistedFields.SETTLEMENTS).orElseThrow());

        SimulationData decoded = SimulationDataCodec.CODEC
                .parse(NbtOps.INSTANCE, writtenByVersionFour)
                .getOrThrow();
        CompoundTag reSaved = encode(SimulationDataMigrations.migrate(decoded));

        assertEquals(SimulationData.CURRENT_VERSION, reSaved.getInt(PersistedFields.DATA_VERSION).orElseThrow());
        for (Tag settlement : reSaved.getList(PersistedFields.SETTLEMENTS).orElseThrow()) {
            CompoundTag asCompound = (CompoundTag) settlement;
            assertTrue(asCompound.contains(PersistedFields.SETTLEMENT_SUBSISTENCE_CAPACITY),
                    "the baseline must be written explicitly so the next build does not have to guess");
            assertEquals(Settlement.INITIAL_CAPACITY,
                    asCompound.getLong(PersistedFields.SETTLEMENT_SUBSISTENCE_CAPACITY).orElseThrow());
        }
    }

    /**
     * A negative capacity is a corrupt file, not a settlement that needs clamping. Repairing it
     * would silently invent a number of people the file never claimed the settlement could feed.
     */
    @Test
    void rejectsANegativeCapacityInsteadOfClampingIt() {
        CompoundTag corrupted = encode(dataWithTwoSettlements());
        ((CompoundTag) corrupted.getList(PersistedFields.SETTLEMENTS).orElseThrow().get(0))
                .putLong(PersistedFields.SETTLEMENT_SUBSISTENCE_CAPACITY, -1L);

        assertThrows(RuntimeException.class, () -> SimulationDataCodec.CODEC.parse(NbtOps.INSTANCE, corrupted));
    }

    /** Zero capacity is a legal, meaningful value: a settlement whose conditions support nobody. */
    @Test
    void acceptsAZeroCapacityAsWritten() {
        CompoundTag tagged = encode(dataWithTwoSettlements());
        ((CompoundTag) tagged.getList(PersistedFields.SETTLEMENTS).orElseThrow().get(0))
                .putLong(PersistedFields.SETTLEMENT_SUBSISTENCE_CAPACITY, 0L);

        SimulationData decoded = decode(tagged);

        assertEquals(0L, decoded.settlements().get(0).subsistenceCapacity());
    }

    /**
     * A negative population is a corrupt file, not a settlement that needs clamping. Repairing it
     * would let a world silently grow from a value the player never had.
     */
    @Test
    void rejectsANegativePopulationInsteadOfClampingIt() {
        CompoundTag corrupted = encode(dataWithTwoSettlements());
        ((CompoundTag) corrupted.getList(PersistedFields.SETTLEMENTS).orElseThrow().get(0))
                .putLong(PersistedFields.SETTLEMENT_POPULATION, -1L);

        assertThrows(RuntimeException.class, () -> SimulationDataCodec.CODEC.parse(NbtOps.INSTANCE, corrupted));
    }

    /**
     * Determinism, at the byte level: two independently built and independently simulated worlds
     * encode to the same document. This is the property the whole "no random numbers, no per-tick
     * scanning, creation-ordered snapshots" discipline exists to protect, and it is cheap to assert
     * at this layer because the encoder is right here.
     */
    @Test
    void twoIdenticalSimulationRunsEncodeToIdenticalBytes() {
        CompoundTag first = encode(runOneSimulatedYear());
        CompoundTag second = encode(runOneSimulatedYear());

        assertEquals(first, second);
    }

    private static void stripDemographicFields(ListTag settlements) {
        for (Tag settlement : settlements) {
            stripDemographicFields((CompoundTag) settlement);
        }
    }

    private static void stripDemographicFields(CompoundTag settlement) {
        settlement.remove(PersistedFields.SETTLEMENT_POPULATION);
        settlement.remove(PersistedFields.SETTLEMENT_SUBSISTENCE_CAPACITY);
    }

    private static void stripCapacity(ListTag settlements) {
        for (Tag settlement : settlements) {
            ((CompoundTag) settlement).remove(PersistedFields.SETTLEMENT_SUBSISTENCE_CAPACITY);
        }
    }

    /** Built by simulation and advanced a simulated year, with no hand-written state. */
    private static SimulationData runOneSimulatedYear() {
        Settlements settlements = Settlements.empty();
        WorldHistory history = WorldHistory.empty();
        WorldSimulation simulation = new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, NO_WORLD, settlements, history),
                List.of(new PopulationSubsystem()));
        simulation.restoreTick(1200L);
        simulation.foundSettlement("Aquileia", WorldPosition.overworld(64, -32));
        for (int day = 0; day < 365; day++) {
            long ticks = SimulationTime.TICKS_PER_DAY;
            for (long i = 0L; i < ticks; i++) {
                simulation.tick();
            }
        }
        return new SimulationData(
                SimulationData.CURRENT_VERSION, simulation.tickCount(), SEED, settlements.all(), history.all());
    }

    /**
     * Bad data must fail loudly rather than be repaired into something plausible. Whether the
     * core's constructor throws or the codec converts it into a decode error, the loader sees an
     * exception and treats the file as unreadable — which is the point.
     */
    @Test
    void rejectsInvalidValuesInsteadOfRepairingThem() {
        CompoundTag corrupted = encode(dataWithTwoSettlements());
        corrupted.putLong(PersistedFields.TICK, -1L);

        assertThrows(RuntimeException.class, () -> SimulationDataCodec.CODEC.parse(NbtOps.INSTANCE, corrupted));
    }

    /** A fact whose settlement disagrees about the founding time is not a fact we can load. */
    @Test
    void rejectsAFoundingFactThatContradictsItsSettlement() {
        CompoundTag corrupted = encode(dataWithHistory());
        ListTag history = corrupted.getList(PersistedFields.HISTORY).orElseThrow();
        ((CompoundTag) history.get(0)).putLong(PersistedFields.HISTORY_AT, 99_999L);

        assertThrows(RuntimeException.class, () -> SimulationDataCodec.CODEC.parse(NbtOps.INSTANCE, corrupted));
    }

    private static SimulationData dataWithTwoSettlements() {
        Settlements settlements = Settlements.empty();
        settlements.create("Aquileia", SimulationTime.of(1200L), WorldPosition.overworld(64, -32));
        settlements.create("Ravenna", SimulationTime.of(3600L),
                WorldPosition.of(WorldDimension.of("minecraft:the_nether"), -40, 200));
        return new SimulationData(SimulationData.CURRENT_VERSION, 4800L, SEED, settlements.all(), List.of());
    }

    /** Built through the simulation, so the history under test is history the model actually produced. */
    private static SimulationData dataWithPeople() {
        Settlements settlements = Settlements.empty();
        settlements.create("Aquileia", SimulationTime.of(1200L), WorldPosition.overworld(64, -32));
        Person person = new Person(PersonId.of(1L), "Lucia", SettlementId.of(1L), 4L, true);
        return new SimulationData(
                SimulationData.CURRENT_VERSION, 4800L, SEED, settlements.all(), List.of(person), List.of());
    }

    /** Built through the typed death operation, including its single historical fact. */
    private static SimulationData dataWithDeath() {
        Persons people = Persons.empty();
        WorldHistory history = WorldHistory.empty();
        WorldSimulation simulation = new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, NO_WORLD, Settlements.empty(), history,
                        new SimulationRandom(SEED), people),
                List.of());
        simulation.foundSettlement("Aquileia", WorldPosition.overworld(64, -32));
        Person materialized = simulation.materializePerson(
                simulation.createPerson("Lucia", SettlementId.of(1L)).id());
        simulation.restoreTick(40L);
        if (!simulation.recordPersonDeath(materialized.id(), materialized.projectionEpoch())) {
            throw new AssertionError("the current projection death must be recorded");
        }
        return new SimulationData(
                SimulationData.CURRENT_VERSION, simulation.tickCount(), SEED,
                simulation.settlements().all(), people.all(), history.all());
    }

    private static SimulationData dataWithLivingPersonAndFoundingHistory() {
        Persons people = Persons.empty();
        WorldHistory history = WorldHistory.empty();
        WorldSimulation simulation = new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, NO_WORLD, Settlements.empty(), history,
                        new SimulationRandom(SEED), people),
                List.of());
        simulation.foundSettlement("Aquileia", WorldPosition.overworld(64, -32));
        simulation.createPerson("Lucia", SettlementId.of(1L));
        return new SimulationData(
                SimulationData.CURRENT_VERSION, simulation.tickCount(), SEED,
                simulation.settlements().all(), people.all(), history.all());
    }

    private static SimulationData dataWithHistory() {
        Settlements settlements = Settlements.empty();
        WorldHistory history = WorldHistory.empty();
        WorldSimulation simulation = new WorldSimulation(
                new SimulationContext(SimulationTime.ZERO, NO_WORLD, settlements, history), List.of());

        simulation.restoreTick(1200L);
        simulation.foundSettlement("Aquileia", WorldPosition.overworld(64, -32));
        for (int i = 0; i < 2400; i++) {
            simulation.tick();
        }
        simulation.foundSettlement("Ravenna",
                WorldPosition.of(WorldDimension.of("minecraft:the_nether"), -40, 200));

        return new SimulationData(
                SimulationData.CURRENT_VERSION, simulation.tickCount(), SEED, settlements.all(), history.all());
    }

    private static CompoundTag encode(SimulationData data) {
        Tag encoded = SimulationDataCodec.CODEC.encodeStart(NbtOps.INSTANCE, data).getOrThrow();
        return (CompoundTag) encoded;
    }

    private static SimulationData decode(Tag tag) {
        return SimulationDataCodec.CODEC.parse(NbtOps.INSTANCE, tag).getOrThrow();
    }
}
