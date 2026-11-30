package kr.example.haliltalk;

import android.app.usage.UsageEvents.Event;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.database.sqlite.SQLiteDatabase;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.test.InstrumentationTestCase;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import kr.example.haliltalk.auth.AccountSession;
import kr.example.haliltalk.data.FriendsDatabase;
import kr.example.haliltalk.data.UsageCheckInStore;
import kr.example.haliltalk.data.UsageGoalConversationStore;
import kr.example.haliltalk.data.UsageGoalIntent;

public final class UsageThresholdNotificationsTest extends InstrumentationTestCase {
    private Context context;
    private SharedPreferences settings;
    private FriendsDatabase helper;
    private long friend;

    @Override protected void setUp() throws Exception {
        super.setUp();
        context = getInstrumentation().getTargetContext();
        assertTrue("Use only the isolated usage QA package",
                context.getPackageName().endsWith(".usageverify"));
        assertNull(AccountSession.user(context));
        context.getSharedPreferences("account_session", 0).edit().putBoolean("guest_entered", true).commit();
        settings = UsageThresholdNotifications.preferences(context);
        assertTrue(settings.edit().clear().commit());
        helper = new FriendsDatabase(context);
        UsageCheckInStore.ensureSchema(helper.getWritableDatabase());
        for (String table : new String[]{"usage_checkins", "usage_followups"}) {
            helper.getWritableDatabase().delete(table,
                    "package=? AND friend IS NULL AND message IS NULL", new String[]{"usage.fixture"});
        }
        ContentValues values = new ContentValues();
        values.put("package", "usage.fixture"); values.put("name", "사용 알림 검증 친구");
        values.put("personality", "다정한 친구");
        friend = helper.getWritableDatabase().insertOrThrow("friends", null, values);
    }

    @Override protected void tearDown() throws Exception {
        try {
            UsageThresholdNotifications.disable(context);
            settings.edit().clear().commit();
            for (String table : new String[]{"usage_checkins", "usage_followups"}) {
                helper.getWritableDatabase().delete(table, "friend=?", new String[]{"" + friend});
            }
            helper.getWritableDatabase().delete("messages", "friend=?", new String[]{"" + friend});
            helper.getWritableDatabase().delete("friends", "id=?", new String[]{"" + friend});
            helper.close();
        } finally { super.tearDown(); }
    }

    public void testOffByDefaultAndDisabledCheckDoesNothing() {
        assertFalse(settings.getBoolean("enabled", false));
        assertFalse(UsageThresholdNotifications.reschedule(context));
        Map<String, ?> before = settings.getAll();
        UsageThresholdNotifications.check(context, AccountSession.databaseName(context));
        assertEquals(before, settings.getAll());
    }

    public void testOptInAsksAgainOnlyAfterMoreMeasuredUseAndOnlyOnce() {
        long since = midnight() + 120_000L;
        watch(midnight());
        String account = AccountSession.databaseName(context);
        UsageThresholdNotifications.check(context, account, since, (pkg, begin, end) -> 60_000L);
        checkAdditional(since, 300_000L);
        assertEquals(0, followUps());
        UsageThresholdNotifications.setAskAgain(context, friend, "usage.fixture", true);
        checkAdditional(since, 299_999L);
        assertEquals(0, followUps());
        checkAdditional(since, 300_000L);
        checkAdditional(since, 900_000L);
        assertEquals(1, followUps());
        assertEquals(1, followUpNotifications());
    }

    public void testClosingConversationSuppressesOptInReminder() {
        long since = midnight() + 120_000L;
        watch(midnight());
        UsageThresholdNotifications.setAskAgain(context, friend, "usage.fixture", true);
        UsageThresholdNotifications.check(context, AccountSession.databaseName(context), since,
                (pkg, begin, end) -> 60_000L);
        UsageGoalConversationStore goals = new UsageGoalConversationStore(helper.getWritableDatabase());
        assertTrue(goals.reply((int) friend, UsageThresholdNotifications.day(since), 0,
                "오늘은 더 안 물어봤으면 좋겠어", since + 1, true));
        checkAdditional(since, 900_000L);
        assertEquals(0, followUps());
    }

    public void testNoUseDoesNotCountWallTime() {
        UsageThresholdNotifications.Timeline t = timeline(1000, 100000);
        t.event(1100, Event.ACTIVITY_RESUMED, "other.app", "Other");
        t.event(99000, Event.ACTIVITY_PAUSED, "other.app", "Other");
        assertEquals(0L, t.finish());
    }

    public void testSessionsAccumulateAndExcludeBackground() {
        UsageThresholdNotifications.Timeline t = timeline(0, 120000);
        t.event(1000, Event.ACTIVITY_RESUMED, "selected", "Main");
        t.event(31000, Event.ACTIVITY_PAUSED, "selected", "Main");
        t.event(80000, Event.ACTIVITY_RESUMED, "selected", "Main");
        t.event(115000, Event.ACTIVITY_PAUSED, "selected", "Main");
        assertEquals(65000L, t.finish());
    }

    public void testBaselineExcludesEarlierUsageAndIncludesOpenSession() {
        UsageThresholdNotifications.Timeline t = timeline(50000, 90000);
        t.event(1000, Event.ACTIVITY_RESUMED, "selected", "Main");
        t.event(10000, Event.ACTIVITY_PAUSED, "selected", "Main");
        t.event(40000, Event.ACTIVITY_RESUMED, "selected", "Main");
        t.event(70000, Event.ACTIVITY_PAUSED, "selected", "Main");
        assertEquals(20000L, t.finish());
    }

    public void testOverlappingActivitiesCountUnionAndOngoingSession() {
        UsageThresholdNotifications.Timeline t = timeline(0, 90000);
        t.event(1000, Event.ACTIVITY_RESUMED, "selected", "First");
        t.event(10000, Event.ACTIVITY_RESUMED, "selected", "Second");
        t.event(20000, Event.ACTIVITY_PAUSED, "selected", "First");
        t.event(30000, Event.ACTIVITY_STOPPED, "selected", "First");
        assertEquals(89000L, t.finish());
    }

    public void testScreenOffLockAndRebootStopCounting() {
        UsageThresholdNotifications.Timeline t = timeline(0, 100000);
        t.event(1000, Event.ACTIVITY_RESUMED, "selected", "Main");
        t.event(11000, Event.SCREEN_NON_INTERACTIVE, "android", null);
        t.event(20000, Event.SCREEN_INTERACTIVE, "android", null);
        t.event(30000, Event.ACTIVITY_RESUMED, "selected", "Main");
        t.event(40000, Event.KEYGUARD_SHOWN, "android", null);
        t.event(50000, Event.ACTIVITY_RESUMED, "selected", "Main");
        t.event(60000, Event.DEVICE_SHUTDOWN, "android", null);
        t.event(80000, Event.DEVICE_STARTUP, "android", null);
        assertEquals(30000L, t.finish());
    }

    public void testDayRolloverClipsAtMidnightAndChangesReceipt() {
        ZoneId zone = ZoneId.systemDefault();
        long midnight = LocalDate.of(2026, 11, 30).atStartOfDay(zone).toInstant().toEpochMilli();
        assertEquals(midnight, UsageThresholdNotifications.countingStart(midnight - 60000, midnight + 90000));
        assertEquals(midnight + 10000, UsageThresholdNotifications.countingStart(midnight + 10000, midnight + 90000));
        UsageThresholdNotifications.Timeline t = timeline(midnight, midnight + 90000);
        t.event(midnight - 30000, Event.ACTIVITY_RESUMED, "selected", "Main");
        t.event(midnight + 20000, Event.ACTIVITY_PAUSED, "selected", "Main");
        assertEquals(20000L, t.finish());
        assertFalse(UsageThresholdNotifications.receipt("2026-11-29", "selected")
                .equals(UsageThresholdNotifications.receipt("2026-11-30", "selected")));
    }

    public void testOptOutCancelsPersistedJobAndRetainsDailyReceipt() {
        settings.edit().putBoolean(UsageThresholdNotifications.receipt(
                UsageThresholdNotifications.day(System.currentTimeMillis()), "usage.fixture"), true).commit();
        UsageThresholdNotifications.enable(context, friend, "usage.fixture", 30);
        android.app.job.JobInfo job = context.getSystemService(android.app.job.JobScheduler.class)
                .getPendingJob(UsageThresholdNotifications.JOB_ID);
        assertNotNull(job); assertTrue(job.isPersisted()); assertTrue(job.isPeriodic());
        assertEquals(15 * 60000L, job.getIntervalMillis());
        UsageThresholdNotifications.disable(context);
        assertFalse(settings.getBoolean("enabled", true));
        assertNull(context.getSystemService(android.app.job.JobScheduler.class)
                .getPendingJob(UsageThresholdNotifications.JOB_ID));
        assertTrue(settings.getBoolean(UsageThresholdNotifications.receipt(
                UsageThresholdNotifications.day(System.currentTimeMillis()), "usage.fixture"), false));
    }

    public void testStaleAccountAndPermissionRevocationCannotPost() {
        watch(midnight());
        Map<String, ?> before = settings.getAll();
        UsageThresholdNotifications.check(context, "another_account.db");
        assertEquals(before, settings.getAll());
        Context noAccess = new ContextWrapper(context) {
            @Override public Object getSystemService(String name) {
                return Context.APP_OPS_SERVICE.equals(name) ? null : super.getSystemService(name);
            }
        };
        UsageThresholdNotifications.check(noAccess, AccountSession.databaseName(context));
        assertEquals("permission", settings.getString("state", ""));
        assertFalse(settings.getBoolean(UsageThresholdNotifications.receipt(
                UsageThresholdNotifications.day(System.currentTimeMillis()), "usage.fixture"), false));
        UsageThresholdNotifications.cancelForAccountChange(context);
        before = settings.getAll();
        UsageThresholdNotifications.check(context, AccountSession.databaseName(context));
        assertEquals(before, settings.getAll());
    }

    public void testDeletedFriendDisablesMonitoring() {
        UsageThresholdNotifications.enable(context, friend, "usage.fixture", 15);
        helper.getWritableDatabase().delete("friends", "id=?", new String[]{"" + friend});
        UsageThresholdNotifications.check(context, AccountSession.databaseName(context));
        assertFalse(settings.getBoolean("enabled", true));
    }

    public void testMultipleRulesShareOneJobAndDisableOnlySelectedApp() {
        ContentValues values = new ContentValues();
        values.put("package", "usage.second"); values.put("name", "두 번째 친구");
        values.put("personality", "다정한 친구");
        long second = helper.getWritableDatabase().insertOrThrow("friends", null, values);
        try {
            UsageThresholdNotifications.enable(context, friend, "usage.fixture", 35);
            android.app.job.JobScheduler scheduler = context.getSystemService(android.app.job.JobScheduler.class);
            android.app.job.JobInfo firstJob = scheduler.getPendingJob(UsageThresholdNotifications.JOB_ID);
            long firstBaseline = new UsageWatchPreferences(settings).get("usage.fixture").enabledAt;
            UsageThresholdNotifications.enable(context, second, "usage.second", 1439);
            assertEquals(2, UsageThresholdNotifications.enabledRuleCount(context));
            assertEquals(35, UsageThresholdNotifications.configuredMinutes(context, friend, "usage.fixture"));
            assertEquals(1439, UsageThresholdNotifications.configuredMinutes(context, second, "usage.second"));
            assertEquals(firstJob.getExtras().toString(),
                    scheduler.getPendingJob(UsageThresholdNotifications.JOB_ID).getExtras().toString());
            int ownJobs = 0;
            for (android.app.job.JobInfo job : scheduler.getAllPendingJobs()) {
                if (job.getId() == UsageThresholdNotifications.JOB_ID) ownJobs++;
            }
            assertEquals(1, ownJobs);
            UsageThresholdNotifications.enable(context, friend, "usage.fixture", 1);
            assertEquals(firstBaseline, new UsageWatchPreferences(settings).get("usage.fixture").enabledAt);
            UsageThresholdNotifications.disable(context, friend, "usage.fixture");
            assertEquals(1, UsageThresholdNotifications.enabledRuleCount(context));
            assertEquals(0, UsageThresholdNotifications.configuredMinutes(context, friend, "usage.fixture"));
            assertEquals(-1L, UsageThresholdNotifications.lastUsedMillis(context, friend, "usage.fixture"));
            assertNotNull(scheduler.getPendingJob(UsageThresholdNotifications.JOB_ID));
            UsageThresholdNotifications.disable(context, second, "usage.second");
            assertEquals(0, UsageThresholdNotifications.enabledRuleCount(context));
            assertNull(scheduler.getPendingJob(UsageThresholdNotifications.JOB_ID));
        } finally {
            helper.getWritableDatabase().delete("friends", "id=?", new String[]{"" + second});
        }
    }

    public void testThresholdRangeAndWrongFriendCannotDisableAnotherRule() {
        for (int invalid : new int[]{0, -1, 1440}) {
            try {
                UsageThresholdNotifications.enable(context, friend, "usage.fixture", invalid);
                fail("Invalid daily threshold accepted");
            } catch (IllegalArgumentException expected) { }
        }
        UsageThresholdNotifications.enable(context, friend, "usage.fixture", 59);
        UsageThresholdNotifications.disable(context, friend + 1, "usage.fixture");
        assertEquals(59, UsageThresholdNotifications.configuredMinutes(context, friend, "usage.fixture"));
        assertEquals(0, UsageThresholdNotifications.configuredMinutes(context, friend + 1, "usage.fixture"));
        assertFalse(UsageThresholdNotifications.alreadyNotifiedToday(context, friend + 1, "usage.fixture"));
    }

    public void testFollowUpRequiresSameDayAcceptanceAndMeaningfulRealUse() {
        long accepted = LocalDate.of(2026, 11, 30).atStartOfDay(ZoneId.systemDefault())
                .toInstant().toEpochMilli() + 3600000;
        assertFalse(UsageThresholdNotifications.followUpDue(-1, accepted + 120000, 120000));
        assertFalse(UsageThresholdNotifications.followUpDue(accepted, accepted + 120000, 0));
        assertFalse(UsageThresholdNotifications.followUpDue(accepted, accepted + 120000, 59999));
        assertTrue(UsageThresholdNotifications.followUpDue(accepted, accepted + 120000, 60000));
        assertFalse(UsageThresholdNotifications.followUpDue(accepted, accepted - 1, 60000));
        assertFalse(UsageThresholdNotifications.followUpDue(accepted, accepted + 86400000, 120000));
        assertFalse(UsageThresholdNotifications.followUpDue(accepted, 5, accepted + 900000, 299999));
        assertTrue(UsageThresholdNotifications.followUpDue(accepted, 5, accepted + 900000, 300000));
        assertFalse(UsageThresholdNotifications.followUpDue(accepted, 10, accepted + 900000, 599999));
        assertTrue(UsageThresholdNotifications.followUpDue(accepted, 10, accepted + 900000, 600000));
    }

    public void testLocalTextUsesActualFlooredMinutesAndAgreedGoal() {
        String youtube = UsageCheckInText.question("com.google.android.youtube");
        assertFalse(youtube.matches(".*\\d+분.*"));
        String calculator = UsageCheckInText.question("com.google.android.calculator");
        assertFalse(calculator.matches(".*\\d+분.*"));
        assertFalse(calculator.contains("공부"));
        assertFalse(calculator.contains("계산했"));
        assertTrue(UsageCheckInText.followUp("영상 하나만 보기").contains("영상 하나만 보기"));
    }

    public void testInitialQuestionAndMeasuredMinutesAreSeparate() {
        long midnight = midnight();
        long now = midnight + 3_600_000L;
        watch(midnight);
        UsageThresholdNotifications.check(context, AccountSession.databaseName(context), now,
                (pkg, begin, end) -> 35 * 60_000L + 59_999L);
        Notification notice = notification(false);
        assertEquals("사용 알림 검증 친구", notice.extras.getCharSequence(Notification.EXTRA_TITLE));
        String body = notice.extras.getCharSequence(Notification.EXTRA_TEXT).toString();
        assertEquals(UsageCheckInText.question("usage.fixture"), body);
        assertFalse(body.matches(".*\\d+분.*"));
        assertEquals("오늘 사용 35분", notice.extras.getCharSequence(Notification.EXTRA_SUB_TEXT));
        try (android.database.Cursor row = helper.getReadableDatabase().rawQuery(
                "SELECT m.content,u.message FROM usage_checkins u JOIN messages m ON m.id=u.message"
                        + " WHERE u.friend=? AND u.day=?", new String[]{"" + friend, UsageThresholdNotifications.day(now)})) {
            assertTrue(row.moveToFirst());
            assertEquals(body, row.getString(0));
            assertTrue(row.getLong(1) > 0);
        }
    }

    public void testFiveAndTenMinuteExtensionBoundariesWithRealDatabase() {
        for (int minutes : new int[]{5, 10}) {
            long since = midnight() + 3_600_000L;
            selectExtension(minutes, since);
            long limit = minutes * 60_000L;
            checkAdditional(since, 0);
            assertEquals("No use must not produce a follow-up", 0, followUps());
            checkAdditional(since, limit - 1);
            assertEquals("One millisecond before the limit must not send", 0, followUps());
            checkAdditional(since, limit);
            assertEquals("The measured limit must send once", 1, followUps());
            Notification follow = notification(true);
            android.util.Log.i("UsageThresholdQA", "INJECTED_EXTENSION_BOUNDARY minutes=" + minutes
                    + " below_ms=" + (limit - 1) + " due_ms=" + limit + " receipt=1 notification=1");
            assertEquals(UsageCheckInText.extensionFollowUp("usage.fixture", ""),
                    follow.extras.getCharSequence(Notification.EXTRA_TEXT));
            assertNull("Follow-ups do not repeat initial duration metadata",
                    follow.extras.getCharSequence(Notification.EXTRA_SUB_TEXT));
            checkAdditional(since, limit + 60_000L);
            assertEquals("Only one follow-up is allowed each day", 1, followUps());
            assertEquals(1, UsageThresholdNotifications.configuredMinutes(context, friend, "usage.fixture"));
            resetConversation();
        }
    }

    public void testFollowUpRevalidatesSelectionInsideTransaction() {
        long since = midnight() + 3_600_000L;
        selectExtension(5, since);
        String today = UsageThresholdNotifications.day(since);
        UsageGoalConversationStore goals = new UsageGoalConversationStore(helper.getWritableDatabase());
        UsageThresholdNotifications.check(context, AccountSession.databaseName(context), since + 900_000L,
                (pkg, begin, end) -> {
                    if (begin == since) {
                        assertTrue(goals.reply((int) friend, today, 0, UsageGoalIntent.MUTE, since + 1, true));
                        return 300_000L;
                    }
                    return 900_000L;
                });
        assertEquals("Muting between measurement and commit invalidates the prompt", 0, followUps());
    }

    public void testConsumedFollowUpReceiptCannotBeRecreatedAfterMessageDeletion() {
        long since = midnight() + 3_600_000L;
        selectExtension(5, since);
        long consumed = new UsageCheckInStore(helper.getWritableDatabase()).saveFollowUp(friend,
                "usage.fixture", UsageThresholdNotifications.day(since), "Previously consumed", since + 1).message;
        helper.getWritableDatabase().delete("messages", "id=?", new String[]{"" + consumed});
        checkAdditional(since, 600_000L);
        assertEquals(1, followUps());
        try (android.database.Cursor row = helper.getReadableDatabase().rawQuery(
                "SELECT message FROM usage_followups WHERE friend=?", new String[]{"" + friend})) {
            assertTrue(row.moveToFirst()); assertTrue(row.isNull(0));
        }
        assertEquals("The consumed tombstone must not post a notification", 0, followUpNotifications());
    }

    public void testReenabledRuleCountsOnlyUseAfterTheNewOptIn() {
        long since = midnight() + 3_600_000L;
        selectExtension(5, since);
        long reenabledAt = since + 100_000L;
        UsageThresholdNotifications.disable(context, friend, "usage.fixture");
        watch(reenabledAt);
        UsageThresholdNotifications.check(context, AccountSession.databaseName(context), since + 900_000L,
                (pkg, begin, end) -> {
                    assertEquals("Both daily and follow-up queries clip at the new opt-in", reenabledAt, begin);
                    return 299_999L;
                });
        assertEquals(0, followUps());
        UsageThresholdNotifications.check(context, AccountSession.databaseName(context), since + 900_001L,
                (pkg, begin, end) -> {
                    assertEquals(reenabledAt, begin);
                    return 300_000L;
                });
        assertEquals(1, followUps());
    }

    public void testTomorrowStartsFreshDailyThresholdAfterExtension() {
        long since = midnight() + 3_600_000L;
        selectExtension(5, since);
        checkAdditional(since, 300_000L);
        assertEquals(1, followUps());
        long tomorrow = LocalDate.now().plusDays(1).atStartOfDay(ZoneId.systemDefault())
                .toInstant().toEpochMilli();
        UsageThresholdNotifications.check(context, AccountSession.databaseName(context), tomorrow + 600_000L,
                (pkg, begin, end) -> {
                    assertEquals(tomorrow, begin);
                    return 59_999L;
                });
        assertFalse(settings.getBoolean(UsageThresholdNotifications.receipt(
                UsageThresholdNotifications.day(tomorrow), "usage.fixture"), false));
        UsageThresholdNotifications.check(context, AccountSession.databaseName(context), tomorrow + 600_001L,
                (pkg, begin, end) -> 60_000L);
        assertTrue(settings.getBoolean(UsageThresholdNotifications.receipt(
                UsageThresholdNotifications.day(tomorrow), "usage.fixture"), false));
        assertEquals("Yesterday's extension cannot carry over", 1, followUps());
        assertEquals(1, UsageThresholdNotifications.configuredMinutes(context, friend, "usage.fixture"));
    }

    private long midnight() {
        return LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
    }

    private void watch(long enabledAt) {
        synchronized (UsageThresholdNotifications.class) {
            UsageThresholdNotifications.enable(context, friend, "usage.fixture", 1);
            // These tests inject time and usage. A real periodic run must not update the same fixture.
            context.getSystemService(android.app.job.JobScheduler.class).cancel(UsageThresholdNotifications.JOB_ID);
            assertTrue(new UsageWatchPreferences(settings).put(new UsageWatchPreferences.Rule(
                    friend, "usage.fixture", 1, enabledAt, 0, 0,
                    UsageThresholdNotifications.day(enabledAt), "watching")));
        }
    }

    private void selectExtension(int minutes, long since) {
        watch(midnight());
        UsageThresholdNotifications.check(context, AccountSession.databaseName(context), since - 2,
                (pkg, begin, end) -> 60_000L);
        long source;
        try (android.database.Cursor row = helper.getReadableDatabase().rawQuery(
                "SELECT message FROM usage_checkins WHERE friend=? AND day=?",
                new String[]{"" + friend, UsageThresholdNotifications.day(since)})) {
            assertTrue(row.moveToFirst()); source = row.getLong(0);
        }
        UsageGoalConversationStore goals = new UsageGoalConversationStore(helper.getWritableDatabase());
        assertTrue(goals.reply((int) friend, UsageThresholdNotifications.day(since), source,
                UsageGoalIntent.MORE, since - 1, true));
        assertTrue(goals.reply((int) friend, UsageThresholdNotifications.day(since), source,
                minutes == 5 ? UsageGoalIntent.FIVE_MINUTES : UsageGoalIntent.TEN_MINUTES, since, true));
        UsageGoalConversationStore.FollowUpSpec spec =
                goals.pendingFollowUpSpec((int) friend, UsageThresholdNotifications.day(since));
        assertNotNull(spec); assertEquals(since, spec.since); assertEquals(minutes, spec.minutes);
        assertEquals("", spec.goal);
    }

    private void checkAdditional(long since, long additional) {
        UsageThresholdNotifications.check(context, AccountSession.databaseName(context), since + 1_200_000L,
                (pkg, begin, end) -> {
                    if (begin == since) return additional;
                    assertEquals(midnight(), begin);
                    return 60_000L + additional;
                });
    }

    private int followUps() {
        try (android.database.Cursor row = helper.getReadableDatabase().rawQuery(
                "SELECT COUNT(*) FROM usage_followups WHERE friend=?", new String[]{"" + friend})) {
            assertTrue(row.moveToFirst()); return row.getInt(0);
        }
    }

    private int followUpNotifications() {
        int count = 0;
        for (android.service.notification.StatusBarNotification item
                : context.getSystemService(NotificationManager.class).getActiveNotifications()) {
            if (item.getId() == UsageThresholdNotifications.NOTIFICATION_ID + 1
                    && UsageThresholdNotifications.CHANNEL_ID.equals(item.getNotification().getChannelId())) count++;
        }
        return count;
    }

    private Notification notification(boolean followUp) {
        return awaitNotificationState(followUp, true);
    }

    private Notification currentNotification(boolean followUp) {
        String tag = AccountSession.databaseName(context) + ":usage.fixture:"
                + UsageThresholdNotifications.day(System.currentTimeMillis()) + (followUp ? ":followup" : "");
        for (android.service.notification.StatusBarNotification item
                : context.getSystemService(NotificationManager.class).getActiveNotifications()) {
            if (item.getId() == UsageThresholdNotifications.NOTIFICATION_ID + (followUp ? 1 : 0)
                    && tag.equals(item.getTag())
                    && UsageThresholdNotifications.CHANNEL_ID.equals(item.getNotification().getChannelId()))
                return item.getNotification();
        }
        return null;
    }

    private Notification awaitNotificationState(boolean followUp, boolean present) {
        // notify()/cancel() enqueue work in Android's notification service. A database commit and
        // the return from check() do not make getActiveNotifications() a publication barrier.
        Handler handler = new Handler(Looper.getMainLooper());
        CountDownLatch settled = new CountDownLatch(1);
        long started = SystemClock.elapsedRealtime();
        class Observation implements Runnable {
            Notification result;
            volatile boolean cancelled;

            @Override public void run() {
                if (cancelled) return;
                result = currentNotification(followUp);
                if ((result != null) == present) settled.countDown();
                else handler.postDelayed(this, 20);
            }
        }
        Observation observation = new Observation();
        handler.post(observation);
        try {
            assertTrue("Usage notification did not become " + (present ? "published" : "cancelled")
                    + " within 5 seconds; followUp=" + followUp + ", state=" + settings.getString("state", ""),
                    settled.await(5, TimeUnit.SECONDS));
            android.util.Log.i("UsageThresholdQA", "NOTIFICATION_PUBLICATION followup=" + followUp
                    + " present=" + present + " elapsed_ms=" + (SystemClock.elapsedRealtime() - started));
            return observation.result;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Notification publication observation interrupted", interrupted);
        } finally {
            observation.cancelled = true;
            handler.removeCallbacks(observation);
        }
    }

    private void resetConversation() {
        UsageThresholdNotifications.disable(context);
        awaitNotificationState(false, false);
        awaitNotificationState(true, false);
        SQLiteDatabase db = helper.getWritableDatabase();
        for (String table : new String[]{"usage_goal_conversations", "usage_checkins", "usage_followups",
                "journey_entries", "messages"}) {
            db.delete(table, "friend=?", new String[]{"" + friend});
        }
        assertTrue(settings.edit().clear().commit());
    }

    public void testAppStatusReadsPersistedDayClockAndFriendBoundary() {
        long now = System.currentTimeMillis();
        String today = UsageThresholdNotifications.day(now);
        UsageWatchPreferences store = new UsageWatchPreferences(settings);
        store.put(new UsageWatchPreferences.Rule(friend, "usage.fixture", 35, now - 300000,
                0, 0, today, "watching"));
        assertEquals(-1L, UsageThresholdNotifications.lastUsedMillis(context, friend, "usage.fixture"));
        store.update(store.get("usage.fixture"), 123456, now, today, "watching");
        assertEquals(123456L, UsageThresholdNotifications.lastUsedMillis(context, friend, "usage.fixture"));
        assertEquals(-1L, UsageThresholdNotifications.lastUsedMillis(context, friend + 1, "usage.fixture"));
        settings.edit().putBoolean(UsageThresholdNotifications.receipt(today, "usage.fixture"), true).commit();
        assertTrue(UsageThresholdNotifications.alreadyNotifiedToday(context, friend, "usage.fixture"));
        store.update(store.get("usage.fixture"), 123456, now, "2000-01-01", "sent");
        assertEquals(-1L, UsageThresholdNotifications.lastUsedMillis(context, friend, "usage.fixture"));
    }

    private UsageThresholdNotifications.Timeline timeline(long begin, long end) {
        return new UsageThresholdNotifications.Timeline("selected", begin, end);
    }
}
