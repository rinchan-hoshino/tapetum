package dev.rinchan.tapetum.mixin.vanilla;

import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.rinchan.tapetum.config.TapetumConfig;
import dev.rinchan.tapetum.vertex.SodiumVertexBridge;
import net.caffeinemc.mods.sodium.api.vertex.buffer.VertexBufferWriter;
import org.lwjgl.system.MemoryStack;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

/**
 * Layer 1 pass-through {@link VertexBufferWriter} for {@code VertexMultiConsumer$Double}
 * (used for enchanted glint armor/weapons) on Sodium/Embeddium versions that do not ship their
 * own {@code VertexMultiConsumerMixin$DoubleMixin}.
 */
@Mixin(targets = "com.mojang.blaze3d.vertex.VertexMultiConsumer$Double")
public abstract class VertexMultiConsumerFastMixin implements VertexBufferWriter {
    @Shadow
    @Final
    private VertexConsumer first;

    @Shadow
    @Final
    private VertexConsumer second;

    @Override
    public boolean canUseIntrinsics() {
        return tapetum$canUseFastPath();
    }

    @Override
    public boolean sodium$canUseIntrinsics() {
        return tapetum$canUseFastPath();
    }

    @Override
    public boolean sodium$canUseIntrinsics(VertexFormat format) {
        return tapetum$canUseFastPath();
    }

    @Unique
    private boolean tapetum$canUseFastPath() {
        if (!TapetumConfig.isEnchantedGlintFastWriter()) {
            return false;
        }
        return SodiumVertexBridge.tryOf(this.first) != null && SodiumVertexBridge.tryOf(this.second) != null;
    }

    @Override
    public void push(MemoryStack stack, long ptr, int count, VertexFormat format) {
        tapetum$pushBoth(stack, ptr, count, format);
    }

    @Override
    public void sodium$push(MemoryStack stack, long ptr, int count, VertexFormat format) {
        tapetum$pushBoth(stack, ptr, count, format);
    }

    @Unique
    private void tapetum$pushBoth(MemoryStack stack, long ptr, int count, VertexFormat format) {
        Object w1 = SodiumVertexBridge.tryOf(this.first);
        Object w2 = SodiumVertexBridge.tryOf(this.second);
        if (w1 != null) {
            SodiumVertexBridge.push(w1, stack, ptr, count, format);
        }
        if (w2 != null) {
            SodiumVertexBridge.push(w2, stack, ptr, count, format);
        }
    }
}
