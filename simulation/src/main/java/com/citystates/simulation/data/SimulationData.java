package com.citystates.simulation.data;

import com.citystates.simulation.history.HistoricalFact;
import com.citystates.simulation.settlement.Settlement;
import java.util.List;
import java.util.Objects;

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
 * @param settlements every settlement in the world
 * @param history every recorded historical fact, oldest first
 */
public record SimulationData(int dataVersion, long tick, List<Settlement> settlements, List<HistoricalFact> history) {

    /**
     * The schema version this build writes.
     *
     * <ul>
     *   <li><b>1</b> — clock only.
     *   <li><b>2</b> — adds the settlement list.
     *   <li><b>3</b> — adds a dimension to settlement locations, and adds history.
     *   <li><b>4</b> — adds settlement population.
     *   <li><b>5</b> — adds settlement subsistence capacity.
     * </ul>
     */
    public static final int CURRENT_VERSION = 5;

    public SimulationData {
        if (tick < 0L) {
            throw new IllegalArgumentException("tick must not be negative but was " + tick);
        }
        Objects.requireNonNull(settlements, "settlements");
        Objects.requireNonNull(history, "history");
        // Defensive copies: reject null elements and make the data immune to later mutation of the
        // caller's lists, which matters because save data is handed to the game's own writer.
        settlements = List.copyOf(settlements);
        history = List.copyOf(history);
    }

    /** Data for a world that has never been simulated. */
    public static SimulationData fresh() {
        return new SimulationData(CURRENT_VERSION, 0L, List.of(), List.of());
    }

    /** The same data at a different tick, preserving the schema version and everything else. */
    public SimulationData withTick(long newTick) {
        return new SimulationData(dataVersion, newTick, settlements, history);
    }

    /** Whether this data is already written in the schema this build produces. */
    public boolean isCurrent() {
        return dataVersion == CURRENT_VERSION;
    }
}
