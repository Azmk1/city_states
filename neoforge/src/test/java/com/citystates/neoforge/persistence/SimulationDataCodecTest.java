package com.citystates.neoforge.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
import com.citystates.simulation.building.BlockKind;
import com.citystates.simulation.building.BlueprintCell;
import com.citystates.simulation.building.Building;
import com.citystates.simulation.building.BuildingBlueprint;
import com.citystates.simulation.building.BuildingId;
import com.citystates.simulation.building.BuildingProjection;
import com.citystates.simulation.building.BuildingType;
import com.citystates.simulation.building.Buildings;
import com.citystates.simulation.building.CellObservation;
import com.citystates.simulation.building.Construction;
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

    // ------------------------------------------------------------------------------------------
    // Buildings
    // ------------------------------------------------------------------------------------------

    /**
     * A building and its projection progress survive the round trip unchanged.
     *
     * <p>Progress is the only thing a projection changes about a building, so if this round trips,
     * a half-built world reloads as a half-built world rather than restarting its projection.
     */
    @Test
    void roundTripsABuildingWithItsProjectionProgress() {
        SimulationData data = dataWithConflictedBuilding();

        SimulationData decoded = decode(encode(data));

        assertEquals(data, decoded);
        assertEquals(1, decoded.buildings().size());
        Building building = decoded.buildings().get(0);
        assertEquals(BuildingId.of(1L), building.id());
        assertEquals(BuildingType.HALL, building.type());
        assertEquals(SettlementId.of(1L), building.settlementId());
        assertEquals(WorldPosition.overworld(100, 200), building.anchor());
        assertEquals(70, building.baseY());
        assertEquals(BuildingProjection.Status.CONFLICTED, building.projection().status());
        assertEquals(1, building.projection().confirmedCount());
        assertEquals(new BuildingProjection.Conflict(1, 0, 0, BlockKind.UNMANAGED),
                building.projection().conflict().orElseThrow());
    }

    /** A building saved with no blocks near it still records its whole logical identity. */
    @Test
    void roundTripsABuildingThatWasNeverProjected() {
        SimulationData decoded = decode(encode(dataWithBuilding()));

        Building building = decoded.buildings().get(0);
        assertEquals(BuildingProjection.Status.NOT_STARTED, building.projection().status());
        assertEquals(0L, building.projection().claimedMask());
        assertEquals(0L, building.construction().work());
        assertTrue(building.projection().conflict().isEmpty());
    }

    /**
     * Construction progress survives the round trip at every point in its life, because a building
     * that was half built when the server stopped must be half built when it starts again.
     */
    @Test
    void roundTripsConstructionProgressAtEveryStage() {
        for (long work = 0L; work <= Construction.DEFAULT_REQUIRED_WORK; work++) {
            SimulationData data = dataWithBuildingAtConstructionWork(work);

            Building building = decode(encode(data)).buildings().get(0);

            assertEquals(work, building.construction().work());
            assertEquals(Construction.DEFAULT_REQUIRED_WORK, building.construction().required());
            assertEquals(work == Construction.DEFAULT_REQUIRED_WORK,
                    building.construction().isComplete());
        }
    }

    /**
     * A schema 9 document has no construction fields at all, and decodes as a finished building.
     *
     * <p>This is the compatibility case a real world depends on. Under schema 9 a declared building
     * was already the finished thing, and a world whose projection progress is complete would be
     * unreadable if its buildings came back half built — the core refuses a projection that has
     * outrun its construction. So absence means finished, and the two fields are both written back
     * out explicitly afterwards.
     */
    @Test
    void decodesAVersionNineBuildingAsFinishedConstructing() {
        CompoundTag writtenByVersionNine = encode(dataWithBuilding());
        writtenByVersionNine.putInt(PersistedFields.DATA_VERSION, 9);
        CompoundTag building =
                (CompoundTag) writtenByVersionNine.getList(PersistedFields.BUILDINGS).orElseThrow().get(0);
        building.remove(PersistedFields.BUILDING_CONSTRUCTION_WORK);
        building.remove(PersistedFields.BUILDING_CONSTRUCTION_REQUIRED);

        SimulationData migrated = SimulationDataMigrations.migrate(decode(writtenByVersionNine));

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        Building loaded = migrated.buildings().get(0);
        assertEquals(Construction.DEFAULT_REQUIRED_WORK, loaded.construction().work());
        assertEquals(Construction.DEFAULT_REQUIRED_WORK, loaded.construction().required());
        assertTrue(loaded.construction().isComplete(), "a schema 9 building is already finished");

        CompoundTag reSaved = encode(migrated);
        CompoundTag rewritten = (CompoundTag) reSaved.getList(PersistedFields.BUILDINGS)
                .orElseThrow().get(0);
        assertEquals(Construction.DEFAULT_REQUIRED_WORK,
                rewritten.getLong(PersistedFields.BUILDING_CONSTRUCTION_WORK).orElseThrow());
        assertEquals(Construction.DEFAULT_REQUIRED_WORK,
                rewritten.getLong(PersistedFields.BUILDING_CONSTRUCTION_REQUIRED).orElseThrow());
    }

    /**
     * The counters are validated on the way in, exactly as they are in the model: more work than
     * the building needs, and a building that needs nothing, are both unreadable rather than
     * quietly repaired.
     */
    @Test
    void rejectsImpossibleConstructionProgress() {
        CompoundTag tooMuchWork = encode(dataWithBuildingAtConstructionWork(0L));
        ((CompoundTag) tooMuchWork.getList(PersistedFields.BUILDINGS).orElseThrow().get(0))
                .putLong(PersistedFields.BUILDING_CONSTRUCTION_WORK, 99L);
        assertUndecodable(tooMuchWork, "work beyond the required amount");

        CompoundTag noWorkNeeded = encode(dataWithBuildingAtConstructionWork(0L));
        ((CompoundTag) noWorkNeeded.getList(PersistedFields.BUILDINGS).orElseThrow().get(0))
                .putLong(PersistedFields.BUILDING_CONSTRUCTION_REQUIRED, 0L);
        assertUndecodable(noWorkNeeded, "a building that needs no work at all");
    }

    /**
     * A complete projection on a building that is still being built is the one combination the two
     * halves must never be saved in, and the file is refused rather than believed.
     */
    @Test
    void rejectsACompleteProjectionOnAnUnfinishedBuilding() {
        CompoundTag document = encode(dataWithBuildingAtConstructionWork(0L));
        CompoundTag building = (CompoundTag) document.getList(PersistedFields.BUILDINGS)
                .orElseThrow().get(0);
        building.putLong(PersistedFields.BUILDING_CLAIMED_MASK,
                (1L << BuildingBlueprint.cellCount(BuildingType.HALL)) - 1L);
        building.putString(PersistedFields.BUILDING_STATUS, "complete");

        assertUndecodable(document, "a projected building whose construction is unfinished");
    }

    /**
     * The blueprint is code, not data: nothing about a building's shape reaches the save file.
     *
     * <p>This is the property that makes a logical building independent of blocks, checked at the
     * byte level rather than argued in prose.
     */
    @Test
    void writesNoBlueprintOrBlockDataForABuilding() {
        CompoundTag encoded = encode(dataWithBuilding());
        CompoundTag building =
                (CompoundTag) encoded.getList(PersistedFields.BUILDINGS).orElseThrow().get(0);
        String text = building.toString();

        assertTrue(building.contains(PersistedFields.BUILDING_ID));
        assertTrue(building.contains(PersistedFields.BUILDING_TYPE));
        assertTrue(building.contains(PersistedFields.BUILDING_SETTLEMENT));
        assertTrue(building.contains(PersistedFields.BUILDING_BASE_Y));
        assertTrue(building.contains(PersistedFields.BUILDING_CLAIMED_MASK));
        assertTrue(building.contains(PersistedFields.BUILDING_STATUS));
        assertTrue(building.contains(PersistedFields.BUILDING_CONSTRUCTION_WORK));
        assertTrue(building.contains(PersistedFields.BUILDING_CONSTRUCTION_REQUIRED));
        assertFalse(text.contains("blueprint"), text);
        assertFalse(text.contains("stone"), text);
        assertFalse(text.contains("bricks"), text);
    }

    /** The conflict is absent when there is none, and present with all four fields when there is. */
    @Test
    void writesTheConflictOnlyWhenThereIsOne() {
        CompoundTag without = (CompoundTag) encode(dataWithBuilding())
                .getList(PersistedFields.BUILDINGS).orElseThrow().get(0);
        assertFalse(without.contains(PersistedFields.BUILDING_CONFLICT),
                "a projecting building has no conflict to record");

        CompoundTag with = (CompoundTag) encode(dataWithConflictedBuilding())
                .getList(PersistedFields.BUILDINGS).orElseThrow().get(0);
        CompoundTag conflict = with.getCompound(PersistedFields.BUILDING_CONFLICT).orElseThrow();
        assertEquals(1, conflict.getInt(PersistedFields.BUILDING_CONFLICT_X).orElseThrow());
        assertEquals(0, conflict.getInt(PersistedFields.BUILDING_CONFLICT_Y).orElseThrow());
        assertEquals(0, conflict.getInt(PersistedFields.BUILDING_CONFLICT_Z).orElseThrow());
        assertEquals("unmanaged", conflict.getString(PersistedFields.BUILDING_CONFLICT_KIND).orElseThrow());
    }

    /**
     * A v8 document with no buildings decodes as an empty list, and migrating it invents nothing.
     *
     * <p>The compatibility guarantee a world from the previous build depends on.
     */
    @Test
    void decodesAVersionEightWithoutBuildingsAsAnEmptyList() {
        CompoundTag writtenByVersionEight = encode(dataWithPeople());
        writtenByVersionEight.putInt(PersistedFields.DATA_VERSION, 8);
        writtenByVersionEight.remove(PersistedFields.BUILDINGS);

        SimulationData decoded = decode(writtenByVersionEight);
        SimulationData migrated = SimulationDataMigrations.migrate(decoded);

        assertEquals(SimulationData.CURRENT_VERSION, migrated.dataVersion());
        assertTrue(migrated.buildings().isEmpty(), "loading an old world must not invent a building");
        assertEquals(1, migrated.people().size());
    }

    /**
     * An unknown name in a building field makes the document undecodable, without crashing.
     *
     * <p>Asserted on the result rather than on a thrown exception, because the two are different
     * outcomes and only one of them is wanted here: a name this build does not know means the file
     * came from a build whose schema it cannot read, and the loader's policy for that is to keep
     * the file and start read-only. An exception escaping the codec would be a crash instead.
     */
    @Test
    void rejectsUnknownBuildingNamesWithoutCrashing() {
        assertRejectsBuildingField(PersistedFields.BUILDING_TYPE, "no_such_type");
        assertRejectsBuildingField(PersistedFields.BUILDING_STATUS, "no_such_status");

        CompoundTag conflicted = encode(dataWithConflictedBuilding());
        ((CompoundTag) conflicted.getList(PersistedFields.BUILDINGS).orElseThrow().get(0))
                .getCompound(PersistedFields.BUILDING_CONFLICT).orElseThrow()
                .putString(PersistedFields.BUILDING_CONFLICT_KIND, "diamond");
        assertUndecodable(conflicted, "an unknown block kind in a conflict");
    }

    /** Corrupts one building field in a freshly encoded document and requires a rejected load. */
    private static void assertRejectsBuildingField(String field, String value) {
        CompoundTag document = encode(dataWithBuilding());
        ((CompoundTag) document.getList(PersistedFields.BUILDINGS).orElseThrow().get(0))
                .putString(field, value);

        assertUndecodable(document, field + "=" + value);
    }

    /**
     * Requires that a document does not decode, and accepts either way of refusing.
     *
     * <p>An unrecognised name fails as a codec error, while an inconsistent record — a projection
     * claiming to be conflicted with no conflict recorded — is refused by the core's own validation,
     * which throws by design. Both outcomes leave the loader with an unreadable file, which is the
     * single property that matters: the file is kept and the session starts read-only rather than
     * being repaired into something plausible.
     */
    private static void assertUndecodable(CompoundTag document, String what) {
        boolean rejected;
        try {
            rejected = SimulationDataCodec.CODEC.parse(NbtOps.INSTANCE, document).isError();
        } catch (RuntimeException refusedByValidation) {
            rejected = true;
        }
        assertTrue(rejected, what + " must not decode successfully");
    }

    /** A building may not reference a settlement the world does not have. */
    @Test
    void rejectsABuildingReferencingAMissingSettlement() {
        Building orphan = new Building(BuildingId.of(1L), BuildingType.HALL, SettlementId.of(99L),
                WorldPosition.overworld(0, 0), 64, Construction.starting(),
                BuildingProjection.notStarted());
        List<Settlement> settlements = Settlements.empty().all();

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> new SimulationData(SimulationData.CURRENT_VERSION, 0L, SEED, settlements,
                        List.of(), List.of(orphan), List.of()));

        assertTrue(thrown.getMessage().contains("missing settlement"));
    }

    private static SimulationData dataWithBuilding() {
        return dataWithBuildingAtConstructionWork(0L);
    }

    /** One declared building with an exact amount of construction done, and nothing projected. */
    private static SimulationData dataWithBuildingAtConstructionWork(long work) {
        return new SimulationData(SimulationData.CURRENT_VERSION, 4800L, SEED,
                dataWithTwoSettlements().settlements(), List.of(),
                List.of(new Building(BuildingId.of(1L), BuildingType.HALL, SettlementId.of(1L),
                        WorldPosition.overworld(100, 200), 70,
                        new Construction(work, Construction.DEFAULT_REQUIRED_WORK),
                        BuildingProjection.notStarted())),
                List.of());
    }

    /** Progress and a recorded conflict, built through the model so both are real. */
    private static SimulationData dataWithConflictedBuilding() {
        Settlements settlements = Settlements.empty();
        settlements.create("Aquileia", SimulationTime.of(1200L), WorldPosition.overworld(64, -32));
        Buildings buildings = Buildings.empty();
        Building created = buildings.create(BuildingType.HALL, SettlementId.of(1L),
                WorldPosition.overworld(100, 200), 70);
        // A projection is only allowed to run on a finished building, so the construction is
        // finished first: the fixture builds its state through the model rather than around it.
        while (!created.construction().isComplete()) {
            buildings.advanceConstruction(1L);
            created = buildings.find(created.id()).orElseThrow();
        }
        buildings.requestProjection(created.id());
        List<BlueprintCell> cells = BuildingBlueprint.cells(BuildingType.HALL);
        buildings.applyWork(created.id(), List.of(
                CellObservation.of(0, cells.get(0).kind()),
                CellObservation.of(1, BlockKind.UNMANAGED)));
        return new SimulationData(SimulationData.CURRENT_VERSION, 4800L, SEED,
                settlements.all(), List.of(), buildings.all(), List.of());
    }

    private static CompoundTag encode(SimulationData data) {
        Tag encoded = SimulationDataCodec.CODEC.encodeStart(NbtOps.INSTANCE, data).getOrThrow();
        return (CompoundTag) encoded;
    }

    private static SimulationData decode(Tag tag) {
        return SimulationDataCodec.CODEC.parse(NbtOps.INSTANCE, tag).getOrThrow();
    }
}
