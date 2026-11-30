package kr.example.haliltalk.data;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.time.LocalDate;

/** Account-local check-in conversation. No AI request, reward, or automatic completion is created. */
public final class UsageGoalConversationStore {
    private final SQLiteDatabase db;

    public UsageGoalConversationStore(SQLiteDatabase db) {
        ensureSchema(db);
        this.db = db;
    }

    public static void ensureSchema(SQLiteDatabase db) {
        UsageCheckInStore.ensureSchema(db);
        try (Cursor row = db.rawQuery("SELECT COUNT(*) FROM sqlite_master WHERE"
                + " (type='table' AND name IN ('usage_goal_conversations','usage_goal_messages','usage_goal_outcomes'))"
                + " OR (type='trigger' AND name='usage_goal_delete_friend')", null)) {
            row.moveToFirst();
            if (row.getInt(0) == 4) try (Cursor schema = db.rawQuery(
                    "SELECT sql FROM sqlite_master WHERE name='usage_goal_conversations'", null)) {
                if (schema.moveToFirst() && schema.getString(0).contains("BETWEEN 0 AND 60")) return;
            }
        }
        db.beginTransaction();
        try {
            boolean legacy = false;
            try (Cursor row = db.rawQuery("SELECT 1 FROM sqlite_master"
                    + " WHERE type='table' AND name='usage_goal_conversations'", null)) {
                legacy = row.moveToFirst();
            }
            if (legacy) {
                boolean hadMinutes = false;
                try (Cursor columns = db.rawQuery("PRAGMA table_info(usage_goal_conversations)", null)) {
                    while (columns.moveToNext()) {
                        if ("extension_minutes".equals(columns.getString(1))) hadMinutes = true;
                    }
                }
                // Rebuild the checked stage column without disabling foreign keys or losing outcomes.
                createConversations(db, "usage_goal_conversations_next");
                db.execSQL("INSERT INTO usage_goal_conversations_next"
                        + "(friend,day,package,checkin_message,stage,goal,confirmed_at,followed_up,followup_message,extension_minutes)"
                        + " SELECT friend,day,package,checkin_message,"
                        + "CASE WHEN stage='asking' THEN 'choose_duration' ELSE stage END,"
                        + "goal,confirmed_at,followed_up,followup_message,"
                        + (hadMinutes ? "extension_minutes" : "0") + " FROM usage_goal_conversations");
                db.execSQL("CREATE TEMP TABLE usage_goal_outcomes_copy AS SELECT * FROM usage_goal_outcomes");
                db.execSQL("DROP TABLE usage_goal_outcomes");
                db.execSQL("DROP TABLE usage_goal_conversations");
                db.execSQL("ALTER TABLE usage_goal_conversations_next RENAME TO usage_goal_conversations");
            } else createConversations(db, "usage_goal_conversations");
            db.execSQL("CREATE TABLE IF NOT EXISTS usage_goal_messages("
                    + "message INTEGER PRIMARY KEY REFERENCES messages(id) ON DELETE CASCADE,"
                    + "friend INTEGER NOT NULL REFERENCES friends(id) ON DELETE CASCADE)");
            db.execSQL("CREATE TABLE IF NOT EXISTS usage_goal_outcomes("
                    + "friend INTEGER NOT NULL,day TEXT NOT NULL,"
                    + "choice TEXT NOT NULL CHECK(choice IN ('done','partial','kept')),"
                    + "created INTEGER NOT NULL,PRIMARY KEY(friend,day),"
                    + "FOREIGN KEY(friend,day) REFERENCES usage_goal_conversations(friend,day) ON DELETE CASCADE)");
            if (legacy) {
                db.execSQL("INSERT INTO usage_goal_outcomes SELECT * FROM usage_goal_outcomes_copy");
                db.execSQL("DROP TABLE usage_goal_outcomes_copy");
            }
            db.execSQL("CREATE TRIGGER IF NOT EXISTS usage_goal_delete_friend BEFORE DELETE ON friends"
                    + " BEGIN DELETE FROM messages WHERE id IN"
                    + " (SELECT message FROM usage_goal_messages WHERE friend=OLD.id); END");
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }

    private static void createConversations(SQLiteDatabase db, String table) {
        db.execSQL("CREATE TABLE " + table + "("
                + "friend INTEGER NOT NULL REFERENCES friends(id) ON DELETE CASCADE,"
                + "day TEXT NOT NULL,package TEXT NOT NULL,"
                + "checkin_message INTEGER REFERENCES messages(id) ON DELETE SET NULL,"
                + "stage TEXT NOT NULL CHECK(stage IN"
                + " ('choose_duration','extension_set','proposed','confirmed','closed')),"
                + "goal TEXT NOT NULL DEFAULT '',confirmed_at INTEGER NOT NULL DEFAULT -1,"
                + "extension_minutes INTEGER NOT NULL DEFAULT 0 CHECK(extension_minutes BETWEEN 0 AND 60),"
                + "followed_up INTEGER NOT NULL DEFAULT 0 CHECK(followed_up IN (0,1)),"
                + "followup_message INTEGER REFERENCES messages(id) ON DELETE SET NULL,"
                + "PRIMARY KEY(friend,day))");
    }

    public static final class State {
        public final long checkInMessage;
        public final String stage, goal;
        public final int reminderMinutes;
        State(long source, String stage, String goal) {
            this(source, stage, goal, 0);
        }
        State(long source, String stage, String goal, int minutes) {
            checkInMessage = source; this.stage = stage; this.goal = goal;
            reminderMinutes = "choose_duration".equals(stage) ? minutes : 0;
        }
    }

    /**
     * Today's stored state for settings, even after the reply target is dismissed.
     * Closed means no more reminders today: done, mute, cancellation, or a consumed follow-up.
     * A closed state alone never claims that a Journey goal was completed.
     */
    public String dailyStage(int friend, String day) {
        if (!LocalDate.now().toString().equals(day)) return null;
        try (Cursor row = db.rawQuery("SELECT c.stage,c.followed_up,"
                + "EXISTS(SELECT 1 FROM usage_goal_outcomes o WHERE o.friend=c.friend AND o.day=c.day)"
                + " FROM usage_goal_conversations c"
                + " JOIN friends f ON f.id=c.friend AND f.package=c.package"
                + " JOIN usage_checkins u ON u.friend=c.friend AND u.day=c.day AND u.package=c.package"
                + " WHERE c.friend=? AND c.day=?", new String[]{"" + friend, day})) {
            if (!row.moveToFirst()) {
                try (Cursor followUp = db.rawQuery("SELECT 1 FROM usage_followups u"
                        + " JOIN friends f ON f.id=u.friend AND f.package=u.package"
                        + " WHERE u.friend=? AND u.day=?", new String[]{"" + friend, day})) {
                    return followUp.moveToFirst() ? "extension_followup" : null;
                }
            }
            if (row.getInt(2) != 0) return "closed";
            String stage = row.getString(0);
            if (row.getInt(1) != 0) {
                if ("extension_set".equals(stage)) return "extension_followup";
                if ("confirmed".equals(stage)) return "followup";
            }
            return stage;
        }
    }

    /** Null means the check-in is historical, removed, or belongs to another friend/package. */
    public State state(int friend, String day, long selectedMessage) {
        if (!LocalDate.now().toString().equals(day)) return null;
        try (Cursor row = db.rawQuery("SELECT u.message FROM usage_followups u"
                + " JOIN friends f ON f.id=u.friend AND f.package=u.package"
                + " JOIN messages m ON m.id=u.message AND m.friend=u.friend AND m.is_user=0"
                + " WHERE u.friend=? AND u.day=? AND (CAST(? AS INTEGER)=0 OR u.message=?)"
                + " AND u.message=(SELECT MAX(id) FROM messages WHERE friend=u.friend)"
                + " AND m.content=?"
                + " AND NOT EXISTS(SELECT 1 FROM usage_goal_conversations c WHERE c.friend=u.friend AND c.day=u.day)",
                new String[]{"" + friend, day, "" + selectedMessage, "" + selectedMessage,
                        UsageConversationCopy.unansweredFollowUp()})) {
            if (row.moveToFirst()) return new State(row.getLong(0), "unanswered_followup", "");
        }
        // A follow-up is a distinct prompt. Its ID never matches the initial choices below.
        try (Cursor row = db.rawQuery("SELECT c.followup_message,c.goal,c.stage FROM usage_goal_conversations c"
                + " JOIN friends f ON f.id=c.friend AND f.package=c.package"
                + " JOIN usage_checkins u ON u.message=c.checkin_message AND u.friend=c.friend"
                + " AND u.day=c.day AND u.package=c.package"
                + " JOIN messages m ON m.id=c.followup_message AND m.friend=c.friend AND m.is_user=0"
                + " WHERE c.friend=? AND c.day=? AND c.stage IN ('confirmed','extension_set') AND c.followed_up=1"
                + " AND (CAST(? AS INTEGER)=0 OR c.followup_message=?)"
                + " AND NOT EXISTS(SELECT 1 FROM usage_goal_outcomes o WHERE o.friend=c.friend AND o.day=c.day)",
                new String[]{"" + friend, day, "" + selectedMessage, "" + selectedMessage})) {
            if (row.moveToFirst()) return new State(row.getLong(0),
                    "extension_set".equals(row.getString(2)) ? "extension_followup" : "followup", row.getString(1));
        }
        try (Cursor row = db.rawQuery("SELECT u.message,c.stage,c.goal,c.extension_minutes FROM usage_checkins u"
                + " JOIN friends f ON f.id=u.friend AND f.package=u.package"
                + " JOIN messages m ON m.id=u.message AND m.friend=u.friend AND m.is_user=0"
                + " LEFT JOIN usage_goal_conversations c ON c.friend=u.friend AND c.day=u.day"
                + " WHERE u.friend=? AND u.day=? AND (CAST(? AS INTEGER)=0 OR u.message=?)"
                + " AND (c.friend IS NULL OR (c.package=u.package AND c.checkin_message=u.message"
                + " AND c.followed_up=0)) AND NOT EXISTS(SELECT 1 FROM usage_followups f"
                + " JOIN messages fm ON fm.id=f.message WHERE f.day=u.day AND f.package=u.package AND fm.content=?)",
                new String[]{"" + friend, day, "" + selectedMessage, "" + selectedMessage,
                        UsageConversationCopy.unansweredFollowUp()})) {
            return row.moveToFirst() ? new State(row.getLong(0),
                    row.isNull(1) ? "initial" : row.getString(1), row.isNull(2) ? "" : row.getString(2),
                    row.getInt(3)) : null;
        }
    }

    /**
     * A true result consumed the user turn locally and must never also call ChatController.send.
     * Call only with today's day and the current opt-in enabled. Old selected check-ins fail closed.
     */
    public boolean reply(int friend, String day, long selectedMessage, String text, long now,
            boolean enabled) {
        return reply(friend, day, selectedMessage, text, now, enabled, false);
    }

    /** The chat composer treats even the old fixed-duration phrases as proposals, not confirmations. */
    public boolean replyFromComposer(int friend, String day, long selectedMessage, String text, long now,
            boolean enabled) {
        return reply(friend, day, selectedMessage, text, now, enabled, true);
    }

    private boolean reply(int friend, String day, long selectedMessage, String text, long now,
            boolean enabled, boolean composer) {
        if (!enabled || text == null || !day.equals(LocalDate.now().toString())) return false;
        text = text.trim();
        db.beginTransaction();
        try {
            State state = state(friend, day, selectedMessage);
            if (state == null || "closed".equals(state.stage))
                return false;
            String pkg;
            try (Cursor target = db.rawQuery("SELECT package FROM friends WHERE id=?",
                    new String[]{"" + friend})) {
                target.moveToFirst(); pkg = target.getString(0);
            }
            if ("unanswered_followup".equals(state.stage)) {
                if (!(UsageGoalIntent.mute(text) || UsageConversationCopy.isDone(pkg, text))) return false;
                message(friend, text, true, now);
                message(friend, "알겠어. 오늘은 더 묻지 않을게.", false, now);
                db.setTransactionSuccessful();
                return true;
            }
            boolean followUp = "followup".equals(state.stage) || "extension_followup".equals(state.stage);
            if (selectedMessage == 0 && ("initial".equals(state.stage) || followUp)) {
                try (Cursor latest = db.rawQuery("SELECT id FROM messages WHERE friend=? ORDER BY id DESC LIMIT 1",
                        new String[]{"" + friend})) {
                    if (!latest.moveToFirst() || latest.getLong(0) != state.checkInMessage) return false;
                }
            }
            if (followUp) {
                boolean extension = "extension_followup".equals(state.stage);
                boolean mute = UsageConversationCopy.isMute(text) || UsageGoalIntent.mute(text);
                if (!UsageGoalIntent.FINISHED.equals(text) && !UsageGoalIntent.NOT_YET.equals(text)
                        && !mute && !(extension && UsageConversationCopy.isDone(pkg, text)))
                    return false;
                JourneyStore journey = new JourneyStore(db);
                JourneyStore.Entry entry = journey.entry(friend, day);
                String outcome = "kept";
                String response;
                if (extension) {
                    response = "알겠어. 오늘은 더 묻지 않을게.";
                } else if (mute || UsageGoalIntent.NOT_YET.equals(text)) {
                    response = "아직 마치지 않았구나. 오늘 할 일은 그대로 두고 더 묻지 않을게. 마치면 오늘 할 일 화면에서 직접 결과를 기록해 줘.";
                } else if (entry != null && state.goal.equals(entry.action) && "planned".equals(entry.outcome)) {
                    outcome = "done";
                    journey.review(friend, day, "done", "", now);
                    response = "직접 마쳤다고 알려 줘서 오늘 결과를 ‘해냈어요’로 기록했어.";
                } else {
                    response = "오늘 할 일이 바뀌었거나 결과를 이미 남겼네. 기존 기록은 그대로 두었어. 오늘 할 일 화면에서 확인해 줘.";
                }
                ContentValues receipt = new ContentValues();
                receipt.put("friend", friend); receipt.put("day", day);
                receipt.put("choice", outcome); receipt.put("created", now);
                db.insertOrThrow("usage_goal_outcomes", null, receipt);
                message(friend, text, true, now);
                message(friend, response, false, now);
                db.setTransactionSuccessful();
                return true;
            }
            boolean scheduled = "confirmed".equals(state.stage) || "extension_set".equals(state.stage);
            boolean mute = UsageConversationCopy.isMute(text) || UsageGoalIntent.mute(text);
            if (scheduled && !mute) return false;
            String goal = UsageGoalIntent.goal(text);
            String stage, response;
            int minutes = UsageGoalIntent.minutes(text);
            int suggested = UsageGoalIntent.proposedMinutes(text);
            if (composer && minutes > 0) { suggested = minutes; minutes = 0; }
            boolean confirm = "proposed".equals(state.stage) && UsageGoalIntent.CONFIRM.equals(text);
            if (mute) {
                stage = "closed"; goal = "";
                response = "알겠어. 오늘은 더 묻지 않을게.";
            } else if (confirm) {
                if (new JourneyStore(db).entry(friend, day) != null) {
                    stage = "closed";
                    response = "오늘 할 일이 이미 있어. 기존 계획은 그대로 두었어. 오늘 할 일 화면에서 확인해 줘.";
                } else {
                    new JourneyStore(db).savePlan(friend, day, state.goal, "", "", now);
                    stage = "confirmed";
                    response = "오늘 할 일에 ‘" + state.goal + "’ 저장했어. 해 본 뒤 결과는 직접 기록해 줘.";
                }
                goal = state.goal;
            } else if (UsageConversationCopy.isDone(pkg, text)) {
                stage = "closed"; goal = "";
                response = "알겠어! 오늘 할 일은 새로 만들지 않을게. 편하게 이야기해 줘.";
            } else if (state.reminderMinutes > 0 && UsageGoalIntent.DECLINE_REMINDER.equals(text)) {
                stage = "closed"; goal = "";
                response = "알겠어. 오늘은 다시 묻지 않을게.";
            } else if ((minutes > 0 && ("choose_duration".equals(state.stage) || "initial".equals(state.stage)))
                    || (state.reminderMinutes > 0 && UsageGoalIntent.ASK_THEN.equals(text))) {
                if (minutes == 0) minutes = state.reminderMinutes;
                stage = "extension_set"; goal = "";
                response = "응. " + minutes + "분쯤 더 쓰면 한 번만 다시 물어볼게.";
            } else if (suggested > 0 && ("initial".equals(state.stage) || "choose_duration".equals(state.stage))) {
                stage = "choose_duration"; goal = ""; minutes = suggested;
                response = "그럼 하던 건 마저 하자. " + minutes + "분쯤 더 썼을 때 다시 물어봐도 돼?";
            } else if (UsageConversationCopy.isMore(pkg, text) || UsageGoalIntent.more(text)
                    || UsageConversationCopy.isLeisure(pkg, text) || UsageGoalIntent.leisure(text)) {
                if ("choose_duration".equals(state.stage)) return false;
                stage = "choose_duration"; goal = "";
                response = "그럼 마저 해. 끝날 때쯤 다시 물어봤으면 좋겠어? 얼마나 남았는지 말해 줘.";
            } else if (UsageGoalIntent.noGoal(text)) {
                stage = "closed"; goal = "";
                response = "괜찮아. 정해 둔 목표 없이 더 해도 돼. 편하게 이야기하자.";
            } else if (goal != null) {
                stage = "proposed";
                response = "‘" + goal + "’를 오늘 할 일로 정할까? 아래에서 저장을 눌러야 기록돼.";
            } else if (("initial".equals(state.stage) || "choose_duration".equals(state.stage))
                    && UsageGoalIntent.casual(pkg, text)) {
                stage = "choose_duration"; goal = "";
                response = UsageConversationCopy.neutralReply(pkg);
            } else return false;

            ContentValues values = new ContentValues();
            values.put("friend", friend); values.put("day", day);
            values.put("package", pkg);
            values.put("checkin_message", state.checkInMessage); values.put("stage", stage);
            values.put("goal", goal == null ? "" : goal);
            if ("confirmed".equals(stage) || "extension_set".equals(stage)) values.put("confirmed_at", now);
            values.put("extension_minutes", "extension_set".equals(stage) || "choose_duration".equals(stage)
                    ? minutes : 0);
            if ("initial".equals(state.stage)) db.insertOrThrow("usage_goal_conversations", null, values);
            else db.update("usage_goal_conversations", values, "friend=? AND day=?",
                    new String[]{"" + friend, day});
            message(friend, text, true, now);
            message(friend, response, false, now);
            db.setTransactionSuccessful();
            return true;
        } finally { db.endTransaction(); }
    }

    public static final class FollowUpSpec {
        public final long since;
        public final int minutes;
        public final String goal;

        private FollowUpSpec(long since, int minutes, String goal) {
            this.since = since; this.minutes = minutes; this.goal = goal;
        }
    }

    public FollowUpSpec pendingFollowUpSpec(int friend, String day) {
        return pendingFollowUpSpec(friend, day, 0);
    }

    private FollowUpSpec pendingFollowUpSpec(int friend, String day, long dispatchMessage) {
        if (!LocalDate.now().toString().equals(day)) return null;
        try (Cursor row = db.rawQuery("SELECT c.confirmed_at,c.extension_minutes,c.goal"
                + " FROM usage_goal_conversations c"
                + " JOIN friends f ON f.id=c.friend AND f.package=c.package"
                + " JOIN usage_checkins u ON u.message=c.checkin_message AND u.friend=c.friend"
                + " AND u.day=c.day AND u.package=c.package"
                + " LEFT JOIN journey_entries j ON j.friend=c.friend AND j.day=c.day"
                + " AND j.action=c.goal AND j.outcome='planned'"
                + " WHERE c.friend=? AND c.day=? AND ((c.stage='confirmed' AND j.friend IS NOT NULL)"
                + " OR (c.stage='extension_set' AND c.extension_minutes BETWEEN 1 AND 60))"
                + " AND c.confirmed_at>=0 AND c.followed_up=0"
                + " AND NOT EXISTS(SELECT 1 FROM usage_followups r WHERE r.day=c.day AND r.package=c.package"
                + " AND (CAST(? AS INTEGER)=0 OR r.message IS NULL OR r.message<>?))",
                new String[]{"" + friend, day, "" + dispatchMessage, "" + dispatchMessage})) {
            return row.moveToFirst() ? new FollowUpSpec(row.getLong(0),
                    row.getInt(1) == 0 ? 1 : row.getInt(1), row.getString(2)) : null;
        }
    }

    public String pendingFollowUpText(int friend, String day) {
        FollowUpSpec spec = pendingFollowUpSpec(friend, day);
        return spec == null || spec.goal.isEmpty() ? null : spec.goal;
    }

    public long confirmedAt(int friend, String day) {
        try (Cursor row = db.rawQuery("SELECT confirmed_at FROM usage_goal_conversations"
                + " WHERE friend=? AND day=? AND stage='confirmed'",
                new String[]{"" + friend, day})) {
            return row.moveToFirst() ? row.getLong(0) : -1;
        }
    }

    /** The caller's notification receipt and inbox row must share this transaction. */
    public void markFollowUpSent(int friend, String day, long messageId) {
        if (!db.inTransaction()) throw new IllegalStateException("Follow-up needs the caller transaction");
        if (pendingFollowUpSpec(friend, day, messageId) == null)
            throw new IllegalStateException("No pending follow-up");
        try (Cursor row = db.rawQuery("SELECT 1 FROM messages WHERE id=? AND friend=? AND is_user=0"
                + " AND created>(SELECT confirmed_at FROM usage_goal_conversations WHERE friend=? AND day=?)"
                + " AND NOT EXISTS(SELECT 1 FROM usage_goal_messages WHERE message=messages.id)",
                new String[]{"" + messageId, "" + friend, "" + friend, day})) {
            if (!row.moveToFirst()) throw new IllegalArgumentException("Follow-up message does not match");
        }
        ContentValues values = new ContentValues();
        values.put("followed_up", 1); values.put("followup_message", messageId);
        if (db.update("usage_goal_conversations", values, "friend=? AND day=? AND followed_up=0",
                new String[]{"" + friend, day}) != 1) throw new IllegalStateException("Follow-up already sent");
        // Existing callers may supply the inbox row directly; both paths share the one daily receipt.
        try (Cursor row = db.rawQuery("SELECT package FROM usage_goal_conversations c"
                + " WHERE c.friend=? AND c.day=? AND NOT EXISTS"
                + " (SELECT 1 FROM usage_followups r WHERE r.day=c.day AND r.package=c.package)",
                new String[]{"" + friend, day})) {
            if (row.moveToFirst()) {
                ContentValues receipt = new ContentValues();
                receipt.put("friend", friend); receipt.put("day", day);
                receipt.put("package", row.getString(0)); receipt.put("message", messageId);
                db.insertOrThrow("usage_followups", null, receipt);
            }
        }
        label(messageId, friend);
    }

    private void message(int friend, String text, boolean user, long now) {
        ContentValues values = new ContentValues();
        values.put("friend", friend); values.put("content", text);
        values.put("is_user", user ? 1 : 0); values.put("created", now);
        label(db.insertOrThrow("messages", null, values), friend);
    }

    private void label(long message, int friend) {
        ContentValues values = new ContentValues();
        values.put("message", message); values.put("friend", friend);
        db.insertOrThrow("usage_goal_messages", null, values);
    }
}
