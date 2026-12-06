package dev.shafthelper.client;

import java.util.ArrayList;
import java.util.List;

import dev.shafthelper.config.ModConfig;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;

/** Big red "<item> RAN OUT" notification, stacked if several consumables expire together. */
public final class ConsumableAlert implements HudElement {

    private static final long DISPLAY_MS = 4_000L;
    private static final long FADE_MS = 700L;
    private static final int MAX_STACK = 3;

    private record Entry(String text, long expiresAtMs) {}
    private static final List<Entry> ENTRIES = new ArrayList<>();

    public static void show(String name) {
        long now = System.currentTimeMillis();
        synchronized (ENTRIES) {
            ENTRIES.add(new Entry(name.toUpperCase() + " RAN OUT", now + DISPLAY_MS));
        }
        Minecraft client = Minecraft.getInstance();
        if (client != null) {
            client.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_BASS.value(), 0.6F, 1.0F));
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
        ModConfig config = ShaftTracker.config();
        if (config == null || !config.consumableAlertEnabled) return;

        long now = System.currentTimeMillis();
        List<Entry> live;
        synchronized (ENTRIES) {
            ENTRIES.removeIf(e -> e.expiresAtMs() <= now);
            if (ENTRIES.isEmpty()) return;
            int from = Math.max(0, ENTRIES.size() - MAX_STACK);
            live = new ArrayList<>(ENTRIES.subList(from, ENTRIES.size()));
        }

        Minecraft client = Minecraft.getInstance();
        if (client == null) return;
        Font font = client.font;
        int cx = graphics.guiWidth() / 2;
        int y = (int) (graphics.guiHeight() * 0.55);

        for (Entry e : live) {
            long left = e.expiresAtMs() - now;
            int alpha = left < FADE_MS ? (int) (255.0 * left / FADE_MS) : 255;
            if (alpha < 8) continue;
            int argb = (alpha << 24) | 0xFF5555;

            graphics.pose().pushMatrix();
            graphics.pose().translate((float) cx, (float) y);
            graphics.pose().scale(3.0f, 3.0f);
            graphics.text(font, Component.literal(e.text()), -font.width(e.text()) / 2, 0, argb, true);
            graphics.pose().popMatrix();
            y += 30;
        }
    }
}
