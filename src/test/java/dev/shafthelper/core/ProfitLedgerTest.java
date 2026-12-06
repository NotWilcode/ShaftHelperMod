package dev.shafthelper.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

class ProfitLedgerTest {

    private static final long SEC = 1_000;
    private static final Function<String, Double> PRICE = name -> switch (name) {
        case "A" -> 10.0;
        case "B" -> 1.0;
        default -> null;
    };

    @Test
    void clockRunsWhileActiveAndPausesAfterSixtySecondsOfInactivity() {
        ProfitLedger ledger = new ProfitLedger();
        ledger.add("A", 1, 0);
        assertEquals(30 * SEC, ledger.activeMs(30 * SEC));
        assertFalse(ledger.isPaused(60 * SEC));

        // 60s grace window counts, then the clock stops.
        assertEquals(60 * SEC, ledger.activeMs(61 * SEC));
        assertTrue(ledger.isPaused(61 * SEC));
        assertEquals(60 * SEC, ledger.activeMs(10 * 60 * SEC));
    }

    @Test
    void clockResumesOnNewActivityWithoutCountingThePausedGap() {
        ProfitLedger ledger = new ProfitLedger();
        ledger.add("A", 1, 0);
        ledger.add("A", 1, 10 * 60 * SEC);           // 10 minutes later
        assertEquals(60 * SEC, ledger.activeMs(10 * 60 * SEC));
        assertFalse(ledger.isPaused(10 * 60 * SEC));
        assertEquals(90 * SEC, ledger.activeMs(10 * 60 * SEC + 30 * SEC));
    }

    @Test
    void steadyActivityNeverPauses() {
        ProfitLedger ledger = new ProfitLedger();
        for (long t = 0; t <= 300 * SEC; t += 20 * SEC) ledger.markActivity(t);
        assertEquals(300 * SEC, ledger.activeMs(300 * SEC));
    }

    @Test
    void ratesUseActiveTimeNotWallClock() {
        ProfitLedger ledger = new ProfitLedger();
        ledger.markActivity(0);
        ledger.add("A", 100, 30 * SEC);              // 1000 coins
        // 1000 coins over 90 active seconds (30 + 60 grace), long idle afterwards.
        double perHour = ledger.coinsPerHour(PRICE, 3_600 * SEC).orElseThrow();
        assertEquals(1000.0 * 3_600_000 / (90 * SEC), perHour, 1e-6);
    }

    @Test
    void noRateUntilEnoughActiveTime() {
        ProfitLedger ledger = new ProfitLedger();
        ledger.add("A", 5, 0);
        assertTrue(ledger.coinsPerHour(PRICE, 2 * SEC).isEmpty());
        assertTrue(ledger.coinsPerHour(PRICE, 20 * SEC).isPresent());
    }

    @Test
    void totalAndBreakdownValueItemsAndIgnoreUnpricedOnes() {
        ProfitLedger ledger = new ProfitLedger();
        ledger.add("A", 2, 0);
        ledger.add("B", 50, 0);
        ledger.add("Mystery", 9, 0);
        assertEquals(70, ledger.total(PRICE));
        // B is worth 50, A is worth 20, so B is listed first.
        assertEquals(List.of("B", "A"), List.copyOf(ledger.breakdown(PRICE).keySet()));
        assertEquals(Map.of("A", 2.0, "B", 50.0, "Mystery", 9.0), ledger.quantities());
    }

    @Test
    void resetClearsEverything() {
        ProfitLedger ledger = new ProfitLedger();
        ledger.add("A", 2, 0);
        ledger.reset();
        assertFalse(ledger.hasData());
        assertEquals(0, ledger.activeMs(30 * SEC));
        assertFalse(ledger.isPaused(30 * SEC));
    }

    @Test
    void mapsGemstoneDisplayNamesToBazaarIds() {
        assertEquals("FLAWED_RUBY_GEM", ProfitLedger.gemstoneProductId("Flawed Ruby Gemstone"));
        assertEquals("ROUGH_JASPER_GEM", ProfitLedger.gemstoneProductId("rough jasper gemstone"));
        assertNull(ProfitLedger.gemstoneProductId("Glacite"));
    }
}
