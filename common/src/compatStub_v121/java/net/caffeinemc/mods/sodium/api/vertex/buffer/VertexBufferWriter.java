package net.caffeinemc.mods.sodium.api.vertex.buffer;

import com.mojang.blaze3d.vertex.VertexFormat;
import org.lwjgl.system.MemoryStack;

/**
 * Compile-only dual-ABI stub for classes/Mixins implementing {@code VertexBufferWriter}.
 *
 * <p>Intentionally omits static helpers ({@code of}, {@code tryOf}, {@code copyInto}) so all
 * call sites must route through {@code SodiumVertexBridge} at compile time.
 */
public interface VertexBufferWriter {
    default void push(MemoryStack stack, long ptr, int count, VertexFormat format) {
        throw new UnsupportedOperationException();
    }

    default void sodium$push(MemoryStack stack, long ptr, int count, VertexFormat format) {
        throw new UnsupportedOperationException();
    }

    default boolean canUseIntrinsics() {
        return true;
    }

    default boolean sodium$canUseIntrinsics() {
        return true;
    }

    default boolean sodium$canUseIntrinsics(VertexFormat format) {
        return sodium$canUseIntrinsics();
    }
}
