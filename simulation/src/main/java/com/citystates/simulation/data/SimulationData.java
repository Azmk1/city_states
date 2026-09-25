package com.citystates.simulation.data;

import com.citystates.simulation.building.Building;
import com.citystates.simulation.building.BuildingId;
import com.citystates.simulation.history.HistoricalFact;
import com.citystates.simulation.person.Person;
import com.citystates.simulation.settlement.Settlement;
import com.citystates.simulation.settlement.SettlementId;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * The persisted projection of simulation state.
 *
 * <p>This is not the live model. It is a deliberate, small, stable shape that the live model is
 * projected into on save and rebuilt from on load. Keeping the two apart means an internal
 * refactor does not automatically change what is on disk, and a save file from an older build
 * always has an obvious, testable upgrade path.
 *
 * <p><b>{@code dataVersion} is always the first field.</b> Anything that reads a save file reads
 * the version first and decides what to do with the rest of the payload, rather than guessing
 * from whichever fields happen to be present.
 *
 * <p>{@code dataVersion} is deliberately not validated as "must be current" or even "must be
 * positive" here: data read from disk can legitimately carry a version this build does not know.
 * Deciding whether a version is readable is {@link SimulationDataMigrations}' job, so that there
 * is exactly one place that answers that question.
 *
 * <p>To change the schema: bump {@link #CURRENT_VERSION}, register a migration step in
 * {@link SimulationDataMigrations}, and add a test. Never change what an existing version means.
 *
 * @param dataVersion the schema version this data was written in
 * @param tick the simulation clock at the time it was written
 * @param seed the world's random seed
 * @param settlements every settlement in the world
 * @param people every logical person in the world
 * @param buildings every logical building in the world, with any projection progress
 * @param history every recorded historical fact, oldest first
 */
public record SimulationData(int dataVersion, long tick, long seed, List<Settlement> settlements,
        List<Person> people, List<Building> buildings, List<HistoricalFact> history) {

    /**
     * The seed given to a world that has never had one: a brand new world, and every world
     * migrated from a schema older than 6.
     *
     * <p>A fixed constant on purpose. The legacy policy has to be deterministic and it has to be
     * the <i>same</i> for every upgraded world, because there is nothing in an old save to derive a
     * seed from — inventing one per world from its clock, its name or its contents would be exactly
     * the wall-clock and guesswork dependence the seed exists to forbid. So every pre-schema-6
     * world, and every new world, starts from one documented value.
     *
     * <p>Once written, a seed belongs to its world: it is persisted from then on and only changes
     * if somebody deliberately changes the save. This constant is the policy for what "no seed
     * yet" means, not a way to reset a running world.
     */
    public static final long DEFAULT_SEED = 0x4369747953746565L; // "CityStee"

    /**
     * The schema version this build writes.
     *
     * <ul>
     *   <li><b>1</b> — clock only.
     *   <li><b>2</b> — adds the settlement list.
     *   <li><b>3</b> — adds a dimension to settlement locations, and adds history.
     *   <li><b>4</b> — adds settlement population.
     *   <li><b>5</b> — adds settlement subsistence capacity.
     *   <li><b>6</b> — adds the world seed.
     *   <li><b>7</b> — adds logical people and their projection-fencing state.
     *   <li><b>8</b> — adds logical person life state and typed death history.
     *   <li><b>9</b> — adds logical buildings and their per-cell projection progress.
     *   <li><b>10</b> — adds logical construction progress to each building.
     * </ul>
     */
    public static final int CURRENT_VERSION = 10;

    public SimulationData {
        if (tick < 0L) {
            throw new IllegalArgumentException("tick must not be negative but was " + tick);
        }
        Objects.requireNonNull(settlements, "settlements");
        Objects.requireNonNull(people, "people");
        Objects.requireNonNull(buildings, "buildings");
        Objects.requireNonNull(history, "history");
        // Defensive copies: reject null elements and make the data immune to later mutation of the
        // caller's lists, which matters because save data is handed to the game's own writer.
        settlements = List.copyOf(settlements);
        people = List.copyOf(people);
        buildings = List.copyOf(buildings);
        history = List.copyOf(history);

        Set<SettlementId> settlementIds = new HashSet<>();
        for (Settlement settlement : settlements) {
            settlementIds.add(settlement.id());
        }
        Set<BuildingId> buildingIds = new HashSet<>();
        for (Person person : people) {
            if (!settlementIds.contains(person.settlementId())) {
                throw new IllegalArgumentException("person " + person.id().value()
                        + " references missing settlement " + person.settlementId().value());
            }
        }
        for (Building building : buildings) {
            if (!settlementIds.contains(building.settlementId())) {
                throw new IllegalArgumentException("building " + building.id().value()
                        + " references missing settlement " + building.settlementId().value());
            }
            // Duplicate identity would silently shadow in any index built on load, so it is
            // rejected here as well as in Buildings.restore: this is the shape handed to the game's
            // writer, and it is the last point at which a corrupt list can be caught.
            if (!buildingIds.add(building.id())) {
                throw new IllegalArgumentException("duplicate building id: " + building.id().value());
            }
        }
    }

    /** Compatibility constructor for pre-building data; it creates no buildings. */
    public SimulationData(int dataVersion, long tick, long seed, List<Settlement> settlements,
            List<Person> people, List<HistoricalFact> history) {
        this(dataVersion, tick, seed, settlements, people, List.of(), history);
    }

    /** Compatibility constructor for pre-person simulation fixtures; it creates no people. */
    public SimulationData(int dataVersion, long tick, long seed, List<Settlement> settlements,
            List<HistoricalFact> history) {
        this(dataVersion, tick, seed, settlements, List.of(), List.of(), history);
    }

    /** Data for a world that has never been simulated. */
    public static SimulationData fresh() {
        return new SimulationData(CURRENT_VERSION, 0L, DEFAULT_SEED, List.of(), List.of(), List.of(), List.of());
    }

    /** The same data at a different tick, preserving the schema version, seed and everything else. */
    public SimulationData withTick(long newTick) {
        return new SimulationData(dataVersion, newTick, seed, settlements, people, buildings, history);
    }

    /** Whether this data is already written in the schema this build produces. */
    public boolean isCurrent() {
        return dataVersion == CURRENT_VERSION;
    }
}
