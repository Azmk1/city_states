package com.citystates.simulation.data;

/**
 * Thrown when persisted simulation data cannot be upgraded to the schema this build understands.
 *
 * <p>Callers must treat this as "do not touch the file": the safest response to data we cannot
 * read is to leave it exactly as it is, refuse to write, and tell the operator. Silently
 * replacing a save is never acceptable.
 */
public class UnsupportedDataVersionException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final int foundVersion;
    private final int supportedVersion;

    public UnsupportedDataVersionException(int foundVersion, int supportedVersion, String detail) {
        super("Unsupported simulation data version v" + foundVersion + " (this build understands v"
                + supportedVersion + "): " + detail);
        this.foundVersion = foundVersion;
        this.supportedVersion = supportedVersion;
    }

    /** The version found in the data. */
    public int foundVersion() {
        return foundVersion;
    }

    /** The highest version this build can produce. */
    public int supportedVersion() {
        return supportedVersion;
    }
}
