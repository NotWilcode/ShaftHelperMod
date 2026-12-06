package dev.shafthelper.client;

import dev.shafthelper.client.widget.StyledButton;
import dev.shafthelper.client.widget.StyledToggle;
import dev.shafthelper.config.ModConfig;
import dev.shafthelper.core.Gemstone;
import dev.shafthelper.core.Gemstones;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Per-shaft-type minimum lapis corpses. Click a shaft to cycle 0+ -> 4+ -> never. When the
 * override is on, these replace Shaft Helper's recommended mining list.
 */
public final class ShaftListScreen extends Screen {

    private static final int COLS = 3, BTN_W = 130, BTN_H = 20, GAP = 6;

    private final Screen parent;
    private final ModConfig config = ShaftTracker.config();
    private int bulkValue = 0;
    private int panelLeft, panelTop, panelRight, panelBottom;

    public ShaftListScreen(Screen parent) {
        super(Component.literal("Shaft List Override"));
        this.parent = parent;
    }

    private static String label(Gemstone gem, int v) {
        return v >= ModConfig.LAPIS_NEVER ? gem.name() + ": never" : gem.name() + ": " + v + "+ lapis";
    }

    @Override
    protected void init() {
        int totalW = COLS * BTN_W + (COLS - 1) * GAP;
        int startX = (width - totalW) / 2;
        int rows = (Gemstones.ALL.size() + COLS - 1) / COLS;

        panelLeft = startX - 16;
        panelRight = startX + totalW + 16;
        panelTop = 14;
        panelBottom = panelTop + 30 + BTN_H + GAP + 12 + rows * (BTN_H + GAP) + BTN_H + 18;

        int y = panelTop + 30;
        // Override toggle, right-aligned; its label is drawn in extractRenderState.
        addRenderableWidget(new StyledToggle(startX + totalW - 60, y, 60, BTN_H,
            config.customShaftListEnabled, v -> {
                config.customShaftListEnabled = v;
                ShaftTracker.saveConfig();
            }));
        y += BTN_H + GAP + 12;

        int i = 0;
        for (Gemstone gem : Gemstones.ALL) {
            int col = i % COLS, row = i / COLS;
            int bx = startX + col * (BTN_W + GAP);
            int by = y + row * (BTN_H + GAP);
            StyledButton[] ref = new StyledButton[1];
            ref[0] = new StyledButton(bx, by, BTN_W, BTN_H,
                Component.literal(label(gem, config.minLapisFor(gem.name()))), b -> {
                    int next = (config.minLapisFor(gem.name()) + 1) % (ModConfig.LAPIS_NEVER + 1);
                    config.setMinLapis(gem.name(), next);
                    ref[0].setMessage(Component.literal(label(gem, next)));
                    ShaftTracker.saveConfig();
                });
            addRenderableWidget(ref[0]);
            i++;
        }

        int bottomY = y + rows * (BTN_H + GAP) + 6;
        addRenderableWidget(new StyledButton(width / 2 - 135, bottomY, 130, BTN_H,
            Component.literal("Set all to next"), b -> {
                bulkValue = (bulkValue + 1) % (ModConfig.LAPIS_NEVER + 1);
                for (Gemstone gem : Gemstones.ALL) config.setMinLapis(gem.name(), bulkValue);
                ShaftTracker.saveConfig();
                rebuildWidgets();
            }));
        addRenderableWidget(new StyledButton(width / 2 + 5, bottomY, 130, BTN_H,
            Component.literal("Done"), b -> onClose()));
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        int bg = config.themeBg, border = config.themeBorder, text = config.themeText, accent = config.themeAccent;
        g.fill(panelLeft, panelTop, panelRight, panelBottom, bg);
        g.fill(panelLeft, panelTop, panelRight, panelTop + 1, border);
        g.fill(panelLeft, panelBottom - 1, panelRight, panelBottom, border);
        g.fill(panelLeft, panelTop, panelLeft + 1, panelBottom, border);
        g.fill(panelRight - 1, panelTop, panelRight, panelBottom, border);

        super.extractRenderState(g, mouseX, mouseY, partialTick);

        String title = "Minimum lapis corpses per shaft";
        g.text(font, title, width / 2 - font.width(title) / 2, panelTop + 8, accent, true);
        int startX = (width - (COLS * BTN_W + (COLS - 1) * GAP)) / 2;
        g.text(font, "Override Shaft Helper recommendations", startX, panelTop + 30 + 6, text, true);
        String hint = "Click a shaft to cycle 0+ to 4+ to never. Mine if found lapis >= value.";
        g.text(font, hint, width / 2 - font.width(hint) / 2, panelTop + 30 + BTN_H + 3, config.themeTextOff, true);
    }

    @Override
    public void onClose() {
        ShaftTracker.saveConfig();
        this.minecraft.gui.setScreen(parent);
    }
}
