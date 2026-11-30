package kr.example.haliltalk;

import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Account preferences keep one opt-in boundary per app; daily receipts survive removal. */
final class UsageWatchPreferences {
    private static final String MIGRATED = "rules_migrated";
    private static final String PACKAGES = "rule_packages";
    private final SharedPreferences preferences;

    UsageWatchPreferences(SharedPreferences preferences) {
        this.preferences = preferences;
        synchronized (UsageWatchPreferences.class) {
            migrate();
        }
    }

    private void migrate() {
        if (preferences.getBoolean(MIGRATED, false)) return;
        SharedPreferences.Editor edit = preferences.edit().putBoolean(MIGRATED, true);
        String pkg = preferences.getString("package", "");
        Set<String> packages = new HashSet<>();
        if (preferences.getBoolean("enabled", false) && !pkg.isEmpty()) {
            packages.add(pkg);
            String key = prefix(pkg);
            edit.putLong(key + "friend", preferences.getLong("friend", 0))
                    .putInt(key + "minutes", preferences.getInt("minutes", 30))
                    .putLong(key + "enabled_at", preferences.getLong("enabled_at", 0))
                    .putLong(key + "used_ms", preferences.getLong("used_ms", 0))
                    .putLong(key + "checked_at", preferences.getLong("checked_at", 0))
                    .putString(key + "day", preferences.getString("day", ""))
                    .putString(key + "state", preferences.getString("state", "watching"));
        }
        if (!edit.putStringSet(PACKAGES, packages).putBoolean("enabled", !packages.isEmpty()).commit()) {
            throw new IllegalStateException("Could not migrate usage rules");
        }
    }

    static final class Rule {
        final long friend, enabledAt, usedMillis, checkedAt;
        final String pkg, day, state;
        final int minutes;

        Rule(long friend, String pkg, int minutes, long enabledAt,
                long usedMillis, long checkedAt, String day, String state) {
            this.friend = friend;
            this.pkg = pkg;
            this.minutes = minutes;
            this.enabledAt = enabledAt;
            this.usedMillis = usedMillis;
            this.checkedAt = checkedAt;
            this.day = day;
            this.state = state;
        }
    }

    Rule get(String pkg) {
        if (!packages().contains(pkg)) return null;
        String key = prefix(pkg);
        return new Rule(preferences.getLong(key + "friend", 0), pkg,
                preferences.getInt(key + "minutes", 30),
                preferences.getLong(key + "enabled_at", 0),
                preferences.getLong(key + "used_ms", 0),
                preferences.getLong(key + "checked_at", 0),
                preferences.getString(key + "day", ""), preferences.getString(key + "state", "watching"));
    }

    List<Rule> rules() {
        List<String> packages = new ArrayList<>(packages());
        Collections.sort(packages);
        List<Rule> rules = new ArrayList<>();
        for (String pkg : packages) rules.add(get(pkg));
        return rules;
    }

    boolean put(Rule rule) {
        Set<String> packages = packages();
        packages.add(rule.pkg);
        String key = prefix(rule.pkg);
        return preferences.edit().putStringSet(PACKAGES, packages).putBoolean("enabled", true)
                .putLong(key + "friend", rule.friend).putInt(key + "minutes", rule.minutes)
                .putLong(key + "enabled_at", rule.enabledAt).putLong(key + "used_ms", rule.usedMillis)
                .putLong(key + "checked_at", rule.checkedAt).putString(key + "day", rule.day)
                .putString(key + "state", rule.state)
                // Keep old readers functional while screens adopt the package-scoped API.
                .putLong("friend", rule.friend).putString("package", rule.pkg)
                .putInt("minutes", rule.minutes).putLong("enabled_at", rule.enabledAt)
                .putLong("used_ms", rule.usedMillis).putLong("checked_at", rule.checkedAt)
                .putString("day", rule.day).putString("state", rule.state).commit();
    }

    boolean update(Rule rule, long used, long checkedAt, String day, String state) {
        return put(new Rule(rule.friend, rule.pkg, rule.minutes, rule.enabledAt,
                used, checkedAt, day, state));
    }

    boolean remove(String pkg) {
        Set<String> packages = packages();
        packages.remove(pkg);
        SharedPreferences.Editor edit = preferences.edit().putStringSet(PACKAGES, packages)
                .putBoolean("enabled", !packages.isEmpty());
        String prefix = prefix(pkg);
        for (String key : preferences.getAll().keySet()) {
            if (key.startsWith(prefix)) edit.remove(key);
        }
        if (packages.isEmpty()) edit.putString("state", "off");
        return edit.commit();
    }

    private Set<String> packages() {
        return new HashSet<>(preferences.getStringSet(PACKAGES, Collections.emptySet()));
    }

    private static String prefix(String pkg) { return "rule:" + pkg + ":"; }
}
