package com.citystates.neoforge.persistence;

import com.citystates.simulation.data.SimulationData;
import com.citystates.simulation.data.SimulationSnapshot;
import java.io.IOException;
import java.nio.file.Path;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.NbtUtils;
import net.neoforged.neoforge.common.IOUtilities;

/**
 * The production preparation: validate the generation, encode it, and write it durably beside the
 * authoritative file.
 *
 * <p>This is the work that used to happen on the server thread and now happens on the persistence
 * worker. It is also the <i>only</i> place in the project that turns a snapshot into bytes, so there is
 * exactly one answer to "what does a save write": {@link SimulationSnapshot#document()} for validation,
 * {@link SimulationDataCodec#CODEC} for encoding, and the same {@code IOUtilities} call vanilla's own
 * saved-data writer makes for the file.
 *
 * <p><b>Byte compatibility is the requirement, not a nicety.</b> The wrapper shape — the document under
 * {@value #DATA_KEY}, with the game's data version beside it — is exactly what
 * {@code SavedDataStorage.encodeUnchecked} produces, so a file prepared here is a file the unmodified
 * reader loads. That is asserted by test against a tag written the vanilla way rather than assumed from
 * this comment; the point of this checkpoint is that the file does not change.
 *
 * <p>Nothing here is Minecraft-state-dependent: the codec is a pure function of the document, which is
 * why the worker needs no server, no level and no registry lookups.
 */
public final class CodecSavePreparer implements SavePreparer {

    /**
     * The key the document is stored under, which is vanilla's own wrapper key.
     *
     * <p>A literal rather than a shared constant, because vanilla writes it as a literal in
     * {@code SavedDataStorage.encodeUnchecked} and there is nothing to share but the string. A test
     * compares our bytes against a file written that way, so a future divergence fails the build.
     */
    static final String DATA_KEY = "data";

    @Override
    public void prepare(SimulationSnapshot snapshot, Path candidate) throws IOException {
        SimulationData document = snapshot.document();
        CompoundTag encoded = (CompoundTag) SimulationDataCodec.CODEC
                .encodeStart(NbtOps.INSTANCE, document).getOrThrow();
        CompoundTag file = new CompoundTag();
        file.put(DATA_KEY, encoded);
        NbtUtils.addCurrentDataVersion(file);
        IOUtilities.writeNbtCompressed(file, candidate);
    }
}
