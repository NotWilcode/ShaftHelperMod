package dev.shafthelper.client;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import dev.shafthelper.config.ModConfig;
import dev.shafthelper.core.Cold;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerTabOverlay;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.PlayerScoreEntry;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;

public final class PlayerTimers implements HudElement {
    private static final long DEPLOYABLE_DURATION_MS = 5L * 60L * 1000L;
    private static final Pattern FORMATTING = Pattern.compile("\u00a7.");
    private static final String[] BUFF_ORDER = {
        "Cold Resistance",
        "Filet O' Fortune",
        "Pristine Potato",
        "Fiesta Flask"
    };
    private static final int LOW_COLOR = 0xFFFF5555;
    /** An effect that vanished while within this long of expiring is reported as "ran out". */
    private static final long RAN_OUT_WINDOW_MS = 15_000L;
    /** How long an effect must stay missing before we decide it is really gone. */
    private static final long MISSING_CONFIRM_MS = 1_500L;

    private static final class Tracked {
        long remainingMs;
        long seenAt;
        long missingSince;
    }
    private static final Map<String, Tracked> tracked = new HashMap<>();

    private static volatile long deployableUntil = 0L;
    private static final Map<String, Long> activeBuffs = new HashMap<>();
    private static boolean initialized = false;
    private static boolean lastRightClickHeld = false;

    public static void register() {
        if (initialized) return;
        initialized = true;
        ClientTickEvents.END_CLIENT_TICK.register(PlayerTimers::onClientTick);
        ClientReceiveMessageEvents.GAME.register(PlayerTimers::onChatMessage);
    }

    private static void onChatMessage(Component message, boolean overlay) {
        if (overlay || message == null) return;

        String text = stripFormatting(message.getString());
        if (text.isBlank()) return;
        String lower = text.toLowerCase(Locale.ROOT);
        for (String effect : BUFF_ORDER) {
            String effectLower = effect.toLowerCase(Locale.ROOT);
            if (!lower.contains(effectLower)) continue;
            Long parsed = parseMessageEffectDuration(text, effect);
            if (parsed != null && parsed > 0L) {
                activeBuffs.put(effect, parsed);
            }
        }
    }

    private static Long parseMessageEffectDuration(String text, String effectName) {
        String lower = text.toLowerCase(Locale.ROOT);
        String target = effectName.toLowerCase(Locale.ROOT);
        int idx = lower.indexOf(target);
        if (idx < 0) return null;

        String remainder = text.substring(idx + effectName.length());
        Matcher matcher = Pattern.compile("(?:for\\s+)?(\\d+\\s*(?:h|hr|hrs|hour|hours|m|min|mins|minute|minutes|s|sec|secs|second|seconds)|\\d+\\s*:\\s*\\d+|\\d+\\s*(?:m|min|mins|minute|minutes)\\s*\\d+\\s*(?:s|sec|secs|second|seconds))").matcher(remainder);
        if (!matcher.find()) return null;
        return parseDuration(matcher.group(1));
    }

    private static void onClientTick(Minecraft client) {
        long now = System.currentTimeMillis();
        if (deployableUntil != 0L && now >= deployableUntil) {
            deployableUntil = 0L;
            fireRanOut("Deployable");
        }

        if (client == null || client.player == null) {
            activeBuffs.clear();
            tracked.clear();
            lastRightClickHeld = false;
            return;
        }

        updateBuffTimers(client);
    }

    private static boolean holdingDeployable(Player player) {  
        if (player == null) return false;  
        return isDeployable(player.getMainHandItem()) || isDeployable(player.getOffhandItem());  
    }  
    
    private static boolean isDeployable(ItemStack stack) {  
        if (stack == null || stack.isEmpty()) return false;  
        ItemLore lore = stack.get(DataComponents.LORE);  
        if (lore == null) return false;  
        for (Component line : lore.lines()) {  
            String clean = stripFormatting(line.getString())  
                .replace("’", "'")  
                .toLowerCase(Locale.ROOT)  
                .trim();  
            if (clean.contains("mining deployable")) return true;  
        }  
        return false;  
    }

    public static void onDeployableUse(net.minecraft.world.item.ItemStack stack) {  
        if (stack == null || stack.isEmpty()) return;  
        if (isDeployable(stack)) {   // your lore-based check that "eventually returns true"  
            deployableUntil = System.currentTimeMillis() + DEPLOYABLE_DURATION_MS;  
        }  
    }

    private static String stripFormatting(String raw) {
        return raw == null ? "" : FORMATTING.matcher(raw).replaceAll("");
    }

    private static void updateBuffTimers(Minecraft client) {
        long now = System.currentTimeMillis();
        activeBuffs.clear();
        List<String> effectLines = collectEffectsLines(client);
        for (String effect : BUFF_ORDER) {
            Long remaining = parseEffectTime(effectLines, effect);
            if (remaining != null && remaining > 0L) {
                activeBuffs.put(effect, remaining);
                Tracked t = tracked.computeIfAbsent(effect, k -> new Tracked());
                t.remainingMs = remaining;
                t.seenAt = now;
                t.missingSince = 0L;
            } else {
                checkRanOut(effect, now);
            }
        }
    }

    /** Called while an effect is not in the tab list: if it was about to expire, it ran out. */
    private static void checkRanOut(String effect, long now) {
        Tracked t = tracked.get(effect);
        if (t == null) return;
        if (t.missingSince == 0L) t.missingSince = now;
        if (now - t.missingSince < MISSING_CONFIRM_MS) return;

        long remainingWhenGone = t.remainingMs - (t.missingSince - t.seenAt);
        tracked.remove(effect);
        if (remainingWhenGone <= RAN_OUT_WINDOW_MS) {
            fireRanOut(effect);
        }
    }

    private static void fireRanOut(String name) {
        ModConfig config = ShaftTracker.config();
        if (config != null && config.consumableAlertEnabled) {
            ConsumableAlert.show(name);
        }
    }

    /** True when a countdown is at or under the configured "running low" threshold. */
    static boolean isLow(long remainingMs, int lowSeconds) {
        return remainingMs <= Math.max(0, lowSeconds) * 1000L;
    }

    private static List<String> collectEffectsLines(Minecraft client) {
        List<String> result = new ArrayList<>();
        if (client == null) return result;

        for (String raw : collectTabListLines(client)) {
            String line = stripFormatting(raw).trim();
            if (line.isEmpty()) continue;
            String lower = line.toLowerCase(Locale.ROOT);
            if (lower.contains("cold resistance")
                || lower.contains("filet o' fortune")
                || lower.contains("pristine potato")
                || lower.contains("fiesta flask")) {
                result.add(line);
            }
        }

        return result;
    }

    static Long parseEffectTime(List<String> lines, String effectName) {
        if (lines == null || lines.isEmpty()) return null;
        String lowerName = effectName.toLowerCase(Locale.ROOT);
        for (String line : lines) {
            String normalized = stripFormatting(line).trim();
            if (normalized.isEmpty()) continue;

            String lower = normalized.toLowerCase(Locale.ROOT);
            int idx = lower.indexOf(lowerName);
            if (idx < 0) continue;

            String remainder = normalized.substring(idx + effectName.length());
            String cleaned = remainder.replaceFirst("^(?:\\s+[IVXLCDM]+)?\\s*:?\\s*", "");
            int end = cleaned.indexOf(',');
            if (end >= 0) {
                cleaned = cleaned.substring(0, end);
            }
            Long value = parseDuration(cleaned);
            if (value != null) return value;
        }
        return null;
    }

    static Long parseDuration(String value) {
        if (value == null || value.isBlank()) return null;
        String trimmed = value.trim().toLowerCase(Locale.ROOT);
        Matcher clock = Pattern.compile("^(?:for\\s+)?(\\d+)\\s*:\\s*(\\d+)$").matcher(trimmed);
        if (clock.matches()) {
            int minutes = Integer.parseInt(clock.group(1));
            int seconds = Integer.parseInt(clock.group(2));
            return ((long) minutes * 60L + seconds) * 1000L;
        }

        Matcher complex = Pattern.compile("^(?:for\\s+)?(\\d+)\\s*(h|hr|hrs|hour|hours|m|min|mins|minute|minutes|s|sec|secs|second|seconds)$").matcher(trimmed);
        if (complex.matches()) {
            long amount = Long.parseLong(complex.group(1));
            String unit = complex.group(2);
            return switch (unit) {
                case "h", "hr", "hrs", "hour", "hours" -> amount * 3_600_000L;
                case "m", "min", "mins", "minute", "minutes" -> amount * 60_000L;
                case "s", "sec", "secs", "second", "seconds" -> amount * 1000L;
                default -> null;
            };
        }

        Matcher mixed = Pattern.compile("^(?:for\\s+)?(\\d+)\\s*(m|min|mins|minute|minutes)\\s*(\\d+)\\s*(s|sec|secs|second|seconds)$").matcher(trimmed);
        if (mixed.matches()) {
            long minutes = Long.parseLong(mixed.group(1));
            long seconds = Long.parseLong(mixed.group(3));
            return (minutes * 60L + seconds) * 1000L;
        }

        Matcher mixedHours = Pattern.compile("^(?:for\\s+)?(\\d+)\\s*(h|hr|hrs|hour|hours)\\s*(\\d+)\\s*(m|min|mins|minute|minutes)$").matcher(trimmed);
        if (mixedHours.matches()) {
            long hours = Long.parseLong(mixedHours.group(1));
            long minutes = Long.parseLong(mixedHours.group(3));
            return (hours * 60L + minutes) * 60L * 1000L;
        }

        return null;
    }

    private static List<String> collectTabListLines(Minecraft client) {
        List<String> lines = new ArrayList<>();
        if (client == null) return lines;

        Gui gui = client.gui;
        if (gui != null) {
            PlayerTabOverlay tabList = gui.hud.getTabList();
            if (tabList != null) {
                for (String fieldName : List.of("header", "footer")) {
                    try {
                        Field field = PlayerTabOverlay.class.getDeclaredField(fieldName);
                        field.setAccessible(true);
                        Object value = field.get(tabList);
                        if (value instanceof Component component) {
                            String text = stripFormatting(component.getString());
                            if (!text.isBlank()) {
                                lines.add(text);
                            }
                        }
                    } catch (ReflectiveOperationException ignored) {
                        // Some versions may not expose the field; fall back to the scoreboard/player scan below.
                    }
                }
            }
        }

        ClientPacketListener connection = client.getConnection();
        if (connection != null) {
            for (PlayerInfo info : connection.getListedOnlinePlayers()) {
                Component name = info.getTabListDisplayName();
                lines.add(name != null ? name.getString() : info.getProfile().name());
            }
        }

        if (client.level == null) return lines;
        Scoreboard scoreboard = client.level.getScoreboard();
        Objective sidebar = scoreboard.getDisplayObjective(DisplaySlot.SIDEBAR);
        if (sidebar != null) {
            for (PlayerScoreEntry entry : scoreboard.listPlayerScores(sidebar)) {
                String owner = entry.owner();
                PlayerTeam team = scoreboard.getPlayersTeam(owner);
                String full = PlayerTeam.formatNameForTeam(team, Component.literal(owner)).getString();
                lines.add(full);
            }
        }
        for (PlayerTeam team : scoreboard.getPlayerTeams()) {
            lines.add(team.getPlayerPrefix().getString() + team.getPlayerSuffix().getString());
        }

        return lines;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
        Minecraft client = Minecraft.getInstance();
        if (client == null || client.getDebugOverlay().showDebugScreen()) return;

        ModConfig config = ShaftTracker.config();
        if (config == null) return;

        int text = config.themeText;
        List<Line> lines = new ArrayList<>();
        if (config.miningBuffTimerEnabled) {
            for (String buff : BUFF_ORDER) {
                Long remaining = activeBuffs.get(buff);
                if (remaining != null && remaining > 0L) {
                    lines.add(timerLine(buff, remaining, config, text));
                }
            }
        }

        if (config.miningDeployableTimerEnabled) {
            long remaining = deployableUntil - System.currentTimeMillis();
            if (remaining > 0L) {
                lines.add(timerLine("Deployable", remaining, config, text));
            }
        }

        if (config.coldTimerEnabled) {
            Optional<dev.shafthelper.core.ShaftLog.Entry> entry = ShaftTracker.currentShaftEntry();
            if (entry.isPresent()) {
                long elapsedSeconds = Math.max(0L, (System.currentTimeMillis() - entry.get().enteredAt()) / 1000L);
                long remainingSeconds = Math.max(0L, (long) Math.ceil(Cold.shaftSeconds(Math.max(0.0, config.coldRes)) - elapsedSeconds));
                lines.add(new Line("Shaft time: " + formatDuration(elapsedSeconds * 1000L), text));
                lines.add(timerLine("Cold kick", remainingSeconds * 1000L, config, text));
            }
        }

        dev.shafthelper.core.MiningFiesta.State fiesta = ShaftTracker.miningFiesta();
        if (fiesta.active()) {
            lines.add(new Line("Mining Fiesta: " + formatDuration(fiesta.remainingMs()), text));
        } else if (fiesta.hasEvent()) {
            lines.add(new Line("Next " + fiesta.label() + ": " + formatDuration(fiesta.remainingMs()), text));
        } else if (fiesta.coleMayor()) {
            lines.add(new Line("Cole mayor: check Events tab", text));
        }

        if (lines.isEmpty()) return;

        Font font = client.font;
        int width = 0;
        for (Line line : lines) {
            width = Math.max(width, font.width(line.text()));
        }

        int paddedWidth = width + 12;
        int lineHeight = 10;
        int height = lines.size() * lineHeight + 12;
        int scaledWidth = Math.max(1, (int) Math.round(paddedWidth * config.playerTimersScale));
        int scaledHeight = Math.max(1, (int) Math.round(height * config.playerTimersScale));
        int x = position(config.playerTimersX, graphics.guiWidth(), scaledWidth);
        int y = position(config.playerTimersY, graphics.guiHeight(), scaledHeight);

        int bg = config.themeBg;
        int border = config.themeBorder;

        graphics.fill(x, y, x + scaledWidth, y + scaledHeight, bg);
        graphics.fill(x, y, x + scaledWidth, y + 1, border);
        graphics.fill(x, y + scaledHeight - 1, x + scaledWidth, y + scaledHeight, border);
        graphics.fill(x, y, x + 1, y + scaledHeight, border);
        graphics.fill(x + scaledWidth - 1, y, x + scaledWidth, y + scaledHeight, border);

        int drawY = y + Math.max(1, (int) Math.round(5 * config.playerTimersScale));
        int textX = x + Math.max(1, (int) Math.round(6 * config.playerTimersScale));
        int stepY = Math.max(1, (int) Math.round(lineHeight * config.playerTimersScale));
        for (Line line : lines) {
            graphics.text(font, Component.literal(line.text()), textX, drawY, line.color(), true);
            drawY += stepY;
        }
    }

    private record Line(String text, int color) {}

    /** "Name: 5m 3s", drawn red once the countdown is at or under the configured low threshold. */
    private static Line timerLine(String name, long remainingMs, ModConfig config, int normalColor) {
        int color = isLow(remainingMs, config.consumableLowSeconds) ? LOW_COLOR : normalColor;
        return new Line(name + ": " + formatDuration(remainingMs), color);
    }

    private static int position(double percent, int screen, int size) {
        int available = Math.max(0, screen - size - 8);
        return 4 + (int) Math.round(available * Math.clamp(percent, 0.0, 100.0) / 100.0);
    }

    private static String formatDuration(long millis) {
        long totalSeconds = Math.max(0L, millis / 1000L);
        long minutes = totalSeconds / 60L;
        long seconds = totalSeconds % 60L;
        if (minutes > 0L) {
            return seconds > 0L ? minutes + "m " + seconds + "s" : minutes + "m";
        }
        return seconds > 0L ? seconds + "s" : "0s";
    }
}
