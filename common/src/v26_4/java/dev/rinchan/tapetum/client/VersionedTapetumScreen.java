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
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        super.extractRenderState(graphics);
        renderTapetumOverlay(graphics);
    }
}
