package kr.example.haliltalk.data;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

/** Local daily receipts and incoming messages commit together in the current account database. */
public final class UsageCheckInStore {
    private final SQLiteDatabase db;

    public UsageCheckInStore(SQLiteDatabase db) {
        ensureSchema(db);
        this.db = db;
    }

    /** Additive local metadata deliberately does not consume a public database version. */
    public static void ensureSchema(SQLiteDatabase db) {
        try (Cursor schema = db.rawQuery("SELECT COUNT(*) FROM sqlite_master"
                + " WHERE (type='table' AND name IN ('usage_checkins','usage_followups'))"
                + " OR (type='trigger' AND name IN"
                + " ('usage_checkins_delete_friend','usage_followups_delete_friend'))", null)) {
            schema.moveToFirst();
            if (schema.getInt(0) == 4) return;
        }
        db.execSQL("CREATE TABLE IF NOT EXISTS usage_checkins("
                + "day TEXT NOT NULL, package TEXT NOT NULL,"
                + "friend INTEGER REFERENCES friends(id) ON DELETE SET NULL,"
                + "message INTEGER UNIQUE REFERENCES messages(id) ON DELETE SET NULL,"
                + "PRIMARY KEY(day,package))");
        // messages has no friend foreign key. Remove these local messages before an ID can be reused;
        // keep the day/package receipt, with both links nulled by the foreign keys.
        db.execSQL("CREATE TRIGGER IF NOT EXISTS usage_checkins_delete_friend BEFORE DELETE ON friends"
                + " BEGIN DELETE FROM messages WHERE id IN"
                + " (SELECT message FROM usage_checkins WHERE friend=OLD.id); END");
        db.execSQL("CREATE TABLE IF NOT EXISTS usage_followups("
                + "day TEXT NOT NULL, package TEXT NOT NULL,"
                + "friend INTEGER REFERENCES friends(id) ON DELETE SET NULL,"
                + "message INTEGER UNIQUE REFERENCES messages(id) ON DELETE SET NULL,"
                + "PRIMARY KEY(day,package))");
        db.execSQL("CREATE TRIGGER IF NOT EXISTS usage_followups_delete_friend BEFORE DELETE ON friends"
                + " BEGIN DELETE FROM messages WHERE id IN"
                + " (SELECT message FROM usage_followups WHERE friend=OLD.id); END");
    }

    /** Read-only contexts may inspect legacy databases before the additive schema exists. */
    public static boolean isCheckIn(SQLiteDatabase db, long message) {
        try (Cursor schema = db.rawQuery("SELECT 1 FROM sqlite_master"
                + " WHERE type='table' AND name='usage_checkins'", null)) {
            if (!schema.moveToFirst()) return false;
        }
        if (isCheckIn(db, "usage_checkins", message)) return true;
        try (Cursor schema = db.rawQuery("SELECT 1 FROM sqlite_master"
                + " WHERE type='table' AND name='usage_followups'", null)) {
            if (!schema.moveToFirst()) return false;
        }
        return isCheckIn(db, "usage_followups", message);
    }

    private static boolean isCheckIn(SQLiteDatabase db, String table, long message) {
        try (Cursor row = db.rawQuery("SELECT 1 FROM " + table + " u"
                + " JOIN messages m ON m.id=u.message AND m.friend=u.friend AND m.is_user=0"
                + " JOIN friends f ON f.id=u.friend AND f.package=u.package WHERE u.message=?",
                new String[]{Long.toString(message)})) {
            return row.moveToFirst();
        }
    }

    public static final class Saved {
        public final long message;
        public final boolean created;

        private Saved(long message, boolean created) {
            this.message = message;
            this.created = created;
        }
    }

    /** A deleted message still consumes that day. No XP, read receipt or AI request is created. */
    public Saved save(long friend, String pkg, String day, String body, long created) {
        return save("usage_checkins", friend, pkg, day, body, created);
    }

    /** A follow-up has its own receipt and never collides with that day's first check-in. */
    public Saved saveFollowUp(long friend, String pkg, String day, String body, long created) {
        return save("usage_followups", friend, pkg, day, body, created);
    }

    /** Only the most recent untouched question can receive an opt-in automatic nudge. */
    public long unansweredSince(long friend, String pkg, String day) {
        try (Cursor row = db.rawQuery("SELECT m.created FROM usage_checkins u"
                + " JOIN messages m ON m.id=u.message AND m.friend=u.friend"
                + " WHERE u.friend=? AND u.package=? AND u.day=?"
                + " AND m.id=(SELECT MAX(id) FROM messages WHERE friend=u.friend)"
                + " AND NOT EXISTS(SELECT 1 FROM usage_followups f WHERE f.day=u.day AND f.package=u.package)",
                new String[]{Long.toString(friend), pkg, day})) {
            return row.moveToFirst() ? row.getLong(0) : -1;
        }
    }

    private Saved save(String table, long friend, String pkg, String day, String body, long created) {
        db.beginTransaction();
        try {
            try (Cursor existing = db.rawQuery("SELECT message FROM " + table + " WHERE day=? AND package=?",
                    new String[]{day, pkg})) {
                if (existing.moveToFirst()) {
                    db.setTransactionSuccessful();
                    return new Saved(existing.isNull(0) ? 0 : existing.getLong(0), false);
                }
            }
            try (Cursor target = db.rawQuery("SELECT 1 FROM friends WHERE id=? AND package=?",
                    new String[]{Long.toString(friend), pkg})) {
                if (!target.moveToFirst()) {
                    db.setTransactionSuccessful();
                    return new Saved(0, false);
                }
            }
            ContentValues values = new ContentValues();
            values.put("friend", friend);
            values.put("content", body);
            values.put("is_user", 0);
            values.put("created", created);
            long message = db.insertOrThrow("messages", null, values);
            ContentValues receipt = new ContentValues();
            receipt.put("day", day);
            receipt.put("package", pkg);
            receipt.put("friend", friend);
            receipt.put("message", message);
            db.insertOrThrow(table, null, receipt);
            db.setTransactionSuccessful();
            return new Saved(message, true);
        } finally {
            db.endTransaction();
        }
    }
}
