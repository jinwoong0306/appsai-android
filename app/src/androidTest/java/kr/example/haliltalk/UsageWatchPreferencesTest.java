package kr.example.haliltalk;

import android.content.SharedPreferences;
import android.test.InstrumentationTestCase;

/** Preference migration never revives a removed app and never discards delivery receipts. */
public final class UsageWatchPreferencesTest extends InstrumentationTestCase {
    private SharedPreferences preferences;

    @Override protected void setUp() throws Exception {
        super.setUp();
        assertTrue(getInstrumentation().getTargetContext().getPackageName().endsWith(".usageverify"));
        preferences = getInstrumentation().getTargetContext().getSharedPreferences("usage_rules_test", 0);
        assertTrue(preferences.edit().clear().commit());
    }

    @Override protected void tearDown() throws Exception {
        try { preferences.edit().clear().commit(); } finally { super.tearDown(); }
    }

    public void testLegacyRuleMigratesExactlyOnceWithBaselineAndReceipt() {
        String receipt = UsageThresholdNotifications.receipt("2026-11-30", "qa.first");
        preferences.edit().putBoolean("enabled", true).putLong("friend", 7)
                .putString("package", "qa.first").putInt("minutes", 15).putLong("enabled_at", 1234)
                .putLong("used_ms", 7654).putBoolean(receipt, true).commit();
        UsageWatchPreferences store = new UsageWatchPreferences(preferences);
        assertEquals(1, store.rules().size());
        assertEquals(7L, store.get("qa.first").friend);
        assertEquals(15, store.get("qa.first").minutes);
        assertEquals(1234L, store.get("qa.first").enabledAt);
        assertEquals(7654L, store.get("qa.first").usedMillis);
        assertTrue(store.remove("qa.first"));
        // A stale legacy field cannot undo the migration marker, even after process recreation.
        preferences.edit().putBoolean("enabled", true).commit();
        assertNull(new UsageWatchPreferences(preferences).get("qa.first"));
        assertTrue(preferences.getBoolean(receipt, false));
    }

    public void testDisabledLegacySettingsStayOff() {
        preferences.edit().putBoolean("enabled", false).putLong("friend", 7)
                .putString("package", "qa.first").putInt("minutes", 15).commit();
        assertTrue(new UsageWatchPreferences(preferences).rules().isEmpty());
    }

    public void testAppRulesHaveIndependentBaselinesAndRemoval() {
        UsageWatchPreferences store = new UsageWatchPreferences(preferences);
        assertTrue(store.put(rule(7, "qa.first", 1, 1000)));
        assertTrue(store.put(rule(9, "qa.second", 1439, 2000)));
        assertEquals(2, new UsageWatchPreferences(preferences).rules().size());
        assertEquals(1000L, store.get("qa.first").enabledAt);
        assertEquals(2000L, store.get("qa.second").enabledAt);
        assertTrue(store.update(store.get("qa.first"), 120000, 3000, "2026-11-30", "sent"));
        UsageWatchPreferences.Rule persisted = new UsageWatchPreferences(preferences).get("qa.first");
        assertEquals(120000L, persisted.usedMillis);
        assertEquals(3000L, persisted.checkedAt);
        assertEquals("2026-11-30", persisted.day);
        assertEquals("sent", persisted.state);
        assertEquals(0L, store.get("qa.second").usedMillis);
        assertTrue(store.remove("qa.first"));
        assertTrue(preferences.getBoolean("enabled", false));
        assertNotNull(new UsageWatchPreferences(preferences).get("qa.second"));
        assertTrue(store.remove("qa.second"));
        assertFalse(preferences.getBoolean("enabled", true));
        assertTrue(new UsageWatchPreferences(preferences).rules().isEmpty());
    }

    private UsageWatchPreferences.Rule rule(long friend, String pkg, int minutes, long baseline) {
        return new UsageWatchPreferences.Rule(friend, pkg, minutes, baseline, 0, 0,
                "2026-11-30", "watching");
    }
}
