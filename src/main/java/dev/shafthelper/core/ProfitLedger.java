package dev.shafthelper.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.function.Function;

/**
 * Item quantities gained over one scope (a shaft, the session, an event) plus an "active time"
 * clock for coins/hr. The clock only runs while there has been activity (a drop or a mined block)
 * within the last {@link #DEFAULT_PAUSE_MS}; after that it pauses, and it resumes on the next
 * activity, so idle time (AFK, a long walk, waiting on a spawn) does not drag the rate down.
 * Quantities are valued at display time, so a price refresh re-values everything.
 */
public final class ProfitLedger {

    public static final long DEFAULT_PAUSE_MS = 60_000L;
    /** Below this much active time a coins/hr figure is mostly noise, so none is reported. */
    public static final long MIN_RATE_MS = 10_000L;

    private final long pauseMs;
    private final Map<String, Double> quantities = new LinkedHashMap<>();
    private long activeMs;
    private long accountedAt;     // wall-clock time up to which activeMs is settled
    private long lastActivityAt;
    private boolean started;      // false until the first activity

    public ProfitLedger() {
        this(DEFAULT_PAUSE_MS);
    }

    public ProfitLedger(long pauseMs) {
        this.pauseMs = pauseMs;
    }

    /** Bazaar product id for a "Flawed/Rough <Gem> Gemstone" display name, or null. */
    public static String gemstoneProductId(String displayName) {
        if (displayName == null) return null;
        String lower = displayName.toLowerCase(Locale.ROOT).trim();
        for (Gemstone gem : Gemstones.ALL) {
            String gemName = gem.name().toLowerCase(Locale.ROOT);
            if (lower.equals("flawed " + gemName + " gemstone")) return gem.flawedId();
            if (lower.equals("rough " + gemName + " gemstone")) return gem.roughId();
        }
        return null;
    }

    /** Settles the clock up to {@code now}, but never past the end of the inactivity window. */
    private void settle(long now) {
        if (!started) return;
        long upTo = Math.min(now, lastActivityAt + pauseMs);
        if (upTo > accountedAt) {
            activeMs += upTo - accountedAt;
            accountedAt = upTo;
        }
    }

    /** Keeps the clock running (starts it on first call, resumes it after a pause). */
    public synchronized void markActivity(long now) {
        settle(now);
        if (!started || now > accountedAt) accountedAt = now; // first start, or skip a paused gap
        started = true;
        lastActivityAt = now;
    }

    public synchronized void add(String name, double quantity, long now) {
        if (name == null || name.isEmpty() || !(quantity > 0)) return;
        quantities.merge(name, quantity, Double::sum);
        markActivity(now);
    }

    public synchronized long activeMs(long now) {
        settle(now);
        return activeMs;
    }

    public synchronized boolean isPaused(long now) {
        return started && now - lastActivityAt > pauseMs;
    }

    public synchronized boolean hasData() {
        return !quantities.isEmpty();
    }

    public synchronized Map<String, Double> quantities() {
        return new LinkedHashMap<>(quantities);
    }

    /** Total coins, valuing each item with {@code unitPrice} (null/NaN/negative count as 0). */
    public synchronized double total(Function<String, Double> unitPrice) {
        double total = 0;
        for (Map.Entry<String, Double> entry : quantities.entrySet()) {
            total += entry.getValue() * price(unitPrice, entry.getKey());
        }
        return total;
    }

    /** Per-item coin value, highest first, leaving out items worth nothing. */
    public synchronized Map<String, Double> breakdown(Function<String, Double> unitPrice) {
        List<Map.Entry<String, Double>> valued = new ArrayList<>();
        for (Map.Entry<String, Double> entry : quantities.entrySet()) {
            double value = entry.getValue() * price(unitPrice, entry.getKey());
            if (value > 0) valued.add(Map.entry(entry.getKey(), value));
        }
        valued.sort(Map.Entry.<String, Double>comparingByValue(Comparator.reverseOrder()));
        Map<String, Double> result = new LinkedHashMap<>();
        for (Map.Entry<String, Double> entry : valued) result.put(entry.getKey(), entry.getValue());
        return result;
    }

    /** Coins per hour of active time, or empty until enough active time has built up. */
    public synchronized OptionalDouble coinsPerHour(Function<String, Double> unitPrice, long now) {
        long active = activeMs(now);
        if (active < MIN_RATE_MS) return OptionalDouble.empty();
        return OptionalDouble.of(total(unitPrice) * 3_600_000.0 / active);
    }

    public synchronized void reset() {
        quantities.clear();
        activeMs = 0;
        accountedAt = 0;
        lastActivityAt = 0;
        started = false;
    }

    private static double price(Function<String, Double> unitPrice, String name) {
        Double p = unitPrice.apply(name);
        return (p != null && Double.isFinite(p) && p > 0) ? p : 0.0;
    }
}
