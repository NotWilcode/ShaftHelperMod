package dev.shafthelper.client;

import dev.shafthelper.config.ModConfig;
import dev.shafthelper.core.Gemstone;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;

/** Big centered MINE / SKIP notification shown when entering a shaft. */
public final class ShaftAlert implements HudElement {

    private static final long DISPLAY_MS = 3_000L;
    private static final long FADE_MS = 600L;

    private static volatile String headline = "";
    private static volatile String detail = "";
    private static volatile int headlineColor = 0xFFFFFF;
    private static volatile long visibleUntilMs = 0L;

    /**
     * @param required minimum lapis from the custom list, {@link ModConfig#LAPIS_NEVER} for
     *                 "never mine", or -1 when the Shaft Helper recommendation made the call.
     */
    public static void show(boolean mine, Gemstone gem, int lapis, int required) {
        headline = mine ? "MINE" : "SKIP";
        headlineColor = mine ? 0x55FF55 : 0xFF5555;
        String need = required < 0 ? "Shaft Helper"
            : required >= ModConfig.LAPIS_NEVER ? "never mine"
            : "need " + required + "+";
        detail = gem.name() + " - " + lapis + " lapis (" + need + ")";
        visibleUntilMs = System.currentTimeMillis() + DISPLAY_MS;

        Minecraft client = Minecraft.getInstance();
        if (client != null) {
            client.getSoundManager().play(mine
                ? SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_PLING.value(), 1.2F, 1.4F)
                : SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_BASS.value(), 0.7F, 1.0F));
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
        long left = visibleUntilMs - System.currentTimeMillis();
        if (left <= 0) return;
        ModConfig config = ShaftTracker.config();
        if (config == null || !config.shaftAlertEnabled) return;

        int alpha = left < FADE_MS ? (int) (255.0 * left / FADE_MS) : 255;
        if (alpha < 8) return;

        Minecraft client = Minecraft.getInstance();
        if (client == null) return;
        Font font = client.font;
        int cx = graphics.guiWidth() / 2;
        int cy = graphics.guiHeight() / 3;

        drawScaled(graphics, font, headline, cx, cy, 6.0f, (alpha << 24) | headlineColor);
        drawScaled(graphics, font, detail, cx, cy + 62, 1.5f, (alpha << 24) | 0xFFFFFF);
    }

    private static void drawScaled(GuiGraphicsExtractor g, Font font, String text,
                                   int cx, int y, float scale, int argb) {
        g.pose().pushMatrix();
        g.pose().translate((float) cx, (float) y);
        g.pose().scale(scale, scale);
        g.text(font, Component.literal(text), -font.width(text) / 2, 0, argb, true);
        g.pose().popMatrix();
    }
}
