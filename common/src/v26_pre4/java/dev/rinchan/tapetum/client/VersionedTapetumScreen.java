package dev.rinchan.tapetum.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

abstract class VersionedTapetumScreen extends Screen {
    protected VersionedTapetumScreen(Component title) {
        super(title);
    }

    protected abstract void renderTapetumOverlay(GuiGraphicsExtractor graphics);

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
        renderTapetumOverlay(graphics);
    }
}
