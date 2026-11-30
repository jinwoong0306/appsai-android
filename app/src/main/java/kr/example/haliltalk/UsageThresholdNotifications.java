package kr.example.haliltalk;

import android.Manifest;
import android.app.AppOpsManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import android.net.Uri;
import android.os.Build;
import android.os.PersistableBundle;
import android.os.Process;
import android.os.UserManager;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import kr.example.haliltalk.auth.AccountSession;
import kr.example.haliltalk.data.FriendsDatabase;
import kr.example.haliltalk.data.UsageCheckInStore;
import kr.example.haliltalk.data.UsageGoalConversationStore;
import kr.example.haliltalk.data.UsageRewardStore;

/** Local, explicitly enabled, daily foreground usage reminders for selected friend apps. */
public final class UsageThresholdNotifications {
    static final int JOB_ID = 706;
    static final int NOTIFICATION_ID = 706;
    static final String CHANNEL_ID = "usage_threshold";
    static final String ACCOUNT = "usage_account";
    static final String PACKAGE = "usage_package";
    static final long CHECK_INTERVAL = 15 * 60_000L;
    static final int[] MINUTES = {1, 15, 30, 60};
    static final int MIN_MINUTES = 1;
    static final int MAX_MINUTES = 1439;
    static final int DEFAULT_MINUTES = 30;

    private UsageThresholdNotifications() {}

    static SharedPreferences preferences(Context context) {
        SharedPreferences preferences = context.getSharedPreferences(
                AccountSession.preferencesName(context, "usage_threshold"), Context.MODE_PRIVATE);
        new UsageWatchPreferences(preferences);
        return preferences;
    }

    private static UsageWatchPreferences rules(Context context) {
        return new UsageWatchPreferences(preferences(context));
    }

    static synchronized int configuredMinutes(Context context, long friend, String pkg) {
        UsageWatchPreferences.Rule rule = rules(context).get(pkg);
        return rule != null && rule.friend == friend ? rule.minutes : 0;
    }

    static boolean asksAgain(Context context, long friend, String pkg) {
        return preferences(context).getBoolean("ask_again:" + friend + ":" + pkg, false);
    }

    static synchronized void setAskAgain(Context context, long friend, String pkg, boolean enabled) {
        if (!preferences(context).edit().putBoolean("ask_again:" + friend + ":" + pkg, enabled).commit())
            throw new IllegalStateException("Could not save follow-up preference");
    }

    static synchronized int enabledRuleCount(Context context) {
        return rules(context).rules().size();
    }

    static synchronized long lastUsedMillis(Context context, long friend, String pkg) {
        UsageWatchPreferences.Rule rule = rules(context).get(pkg);
        return rule != null && rule.friend == friend && rule.checkedAt > 0
                && day(System.currentTimeMillis()).equals(rule.day)
                ? rule.usedMillis : -1;
    }

    static synchronized boolean alreadyNotifiedToday(Context context, long friend, String pkg) {
        UsageWatchPreferences.Rule rule = rules(context).get(pkg);
        if (rule == null || rule.friend != friend) return false;
        return preferences(context).getBoolean(receipt(day(System.currentTimeMillis()), pkg), false);
    }

    private static SharedPreferences schedulerPreferences(Context context) {
        return context.getSharedPreferences("usage_threshold_scheduler", Context.MODE_PRIVATE);
    }

    public static boolean hasUsageAccess(Context context) {
        AppOpsManager ops = context.getSystemService(AppOpsManager.class);
        UserManager user = context.getSystemService(UserManager.class);
        return ops != null && user != null && user.isUserUnlocked()
                && ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(), context.getPackageName()) == AppOpsManager.MODE_ALLOWED;
    }

    static boolean notificationsEnabled(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null || (Build.VERSION.SDK_INT >= 33
                && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED)) return false;
        NotificationChannel channel = manager.getNotificationChannel(CHANNEL_ID);
        return manager.areNotificationsEnabled()
                && (channel == null || channel.getImportance() != NotificationManager.IMPORTANCE_NONE);
    }

    static String friendName(Context context, long id, String pkg) {
        try (FriendsDatabase helper = new FriendsDatabase(context);
                Cursor row = helper.getReadableDatabase().rawQuery(
                        "SELECT name FROM friends WHERE id=? AND package=?",
                        new String[]{Long.toString(id), pkg})) {
            return row.moveToFirst() ? row.getString(0) : null;
        }
    }

    static synchronized void enable(Context context, long friend, String pkg, int minutes) {
        if (!AccountSession.isEntered(context) || AccountSession.isAuthenticating()
                || !hasUsageAccess(context) || !notificationsEnabled(context)) {
            throw new SecurityException("Session, usage access and notifications are required");
        }
        if (minutes < MIN_MINUTES || minutes > MAX_MINUTES
                || pkg == null || friendName(context, friend, pkg) == null) {
            throw new IllegalArgumentException("Choose an existing friend and threshold");
        }
        long now = System.currentTimeMillis();
        UsageWatchPreferences store = rules(context);
        UsageWatchPreferences.Rule previous = store.get(pkg);
        UsageWatchPreferences.Rule rule = previous != null && previous.friend == friend
                ? new UsageWatchPreferences.Rule(friend, pkg, minutes, previous.enabledAt,
                        previous.usedMillis, previous.checkedAt, previous.day, previous.state)
                : new UsageWatchPreferences.Rule(friend, pkg, minutes, now, 0, 0, day(now), "watching");
        if (!store.put(rule)) {
            throw new IllegalStateException("Could not save usage notification settings");
        }
        if (!reschedule(context)) {
            if (previous == null) store.remove(pkg); else store.put(previous);
            throw new IllegalStateException("Could not schedule usage notification checks");
        }
        try (FriendsDatabase helper = new FriendsDatabase(context)) {
            ZoneId zone = ZoneId.systemDefault();
            new UsageRewardStore(helper.getWritableDatabase()).setTomorrow(friend, pkg,
                    Instant.ofEpochMilli(now).atZone(zone).toLocalDate(), zone.getId(), minutes);
        } catch (SQLiteException unavailable) {
            if (previous == null) store.remove(pkg); else store.put(previous);
            if (store.rules().isEmpty()) cancelForAccountChange(context);
            throw new IllegalStateException("Could not save usage reward target", unavailable);
        }
    }

    static synchronized void disable(Context context) {
        UsageWatchPreferences store = rules(context);
        for (UsageWatchPreferences.Rule rule : store.rules()) {
            stopReward(context, rule);
            store.remove(rule.pkg);
            setAskAgain(context, rule.friend, rule.pkg, false);
        }
        cancelForAccountChange(context);
    }

    static synchronized void disable(Context context, long friend, String pkg) {
        UsageWatchPreferences store = rules(context);
        UsageWatchPreferences.Rule rule = store.get(pkg);
        if (rule == null || rule.friend != friend) return;
        stopReward(context, rule);
        if (!store.remove(pkg)) throw new IllegalStateException("Could not remove usage rule");
        setAskAgain(context, friend, pkg, false);
        cancelForApp(context, pkg);
        if (store.rules().isEmpty()) cancelForAccountChange(context);
    }

    private static void stopReward(Context context, UsageWatchPreferences.Rule rule) {
        try (FriendsDatabase helper = new FriendsDatabase(context)) {
            SQLiteDatabase db = helper.getWritableDatabase();
            try (Cursor row = db.rawQuery("SELECT 1 FROM friends WHERE id=? AND package=?",
                    new String[]{""+rule.friend, rule.pkg})) {
                if (!row.moveToFirst()) return;
            }
            UsageRewardStore reward = new UsageRewardStore(db);
            reward.markGap(rule.pkg, LocalDate.now());
            reward.setTomorrow(rule.friend, rule.pkg, LocalDate.now(), ZoneId.systemDefault().getId(), 0);
        }
    }

    private static void cancelForApp(Context context, String pkg) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) return;
        String tagPrefix = AccountSession.databaseName(context) + ":" + pkg + ":";
        for (android.service.notification.StatusBarNotification item : manager.getActiveNotifications()) {
            if (CHANNEL_ID.equals(item.getNotification().getChannelId())
                    && item.getTag() != null && item.getTag().startsWith(tagPrefix)) {
                manager.cancel(item.getTag(), item.getId());
            }
        }
    }

    /** Cancels the active job and visible alerts before an identity transition. Opt-in stays scoped. */
    public static synchronized void cancelForAccountChange(Context context) {
        schedulerPreferences(context).edit().remove(ACCOUNT).commit();
        JobScheduler scheduler = context.getSystemService(JobScheduler.class);
        if (scheduler != null) scheduler.cancel(JOB_ID);
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager != null) {
            for (android.service.notification.StatusBarNotification item : manager.getActiveNotifications()) {
                if (CHANNEL_ID.equals(item.getNotification().getChannelId())) {
                    manager.cancel(item.getTag(), item.getId());
                }
            }
        }
    }

    /** Keeps an existing periodic job instead of postponing it on every screen visit. */
    public static synchronized boolean reschedule(Context context) {
        if (!AccountSession.isEntered(context) || AccountSession.isAuthenticating()
                || enabledRuleCount(context) == 0) return false;
        JobScheduler scheduler = context.getSystemService(JobScheduler.class);
        if (scheduler == null) return false;
        String account = AccountSession.databaseName(context);
        if (!schedulerPreferences(context).edit().putString(ACCOUNT, account).commit()) return false;
        JobInfo previous = scheduler.getPendingJob(JOB_ID);
        if (previous != null && account.equals(previous.getExtras().getString(ACCOUNT))) return true;
        PersistableBundle extras = new PersistableBundle();
        extras.putString(ACCOUNT, account);
        return scheduler.schedule(new JobInfo.Builder(JOB_ID,
                new ComponentName(context, UsageThresholdJobService.class))
                .setExtras(extras).setPersisted(true).setPeriodic(CHECK_INTERVAL).build())
                == JobScheduler.RESULT_SUCCESS;
    }

    static String day(long now) {
        return Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate().toString();
    }

    static long countingStart(long enabledAt, long now) {
        long midnight = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault())
                .toLocalDate().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
        return Math.max(enabledAt, midnight);
    }

    static String receipt(String day, String pkg) { return "sent:" + day + ":" + pkg; }

    /** Query event boundaries, not daily UsageStats buckets that include usage before opt-in. */
    static long foregroundMillis(Context context, String pkg, long begin, long end) {
        return foregroundMillis(context, pkg, begin, end, false);
    }

    static long rewardUsageMillis(Context context, String pkg, long begin, long end) {
        return foregroundMillis(context, pkg, begin, end, true);
    }

    private static long foregroundMillis(Context context, String pkg, long begin, long end, boolean requireEvidence) {
        if (!hasUsageAccess(context) || begin > end) return -1;
        UsageStatsManager manager = context.getSystemService(UsageStatsManager.class);
        if (manager == null) return -1;
        try {
            // Look behind the clipped boundary to recover a session already open at midnight/opt-in.
            UsageEvents events = manager.queryEvents(Math.max(0, begin - 86_400_000L), end);
            if (events == null) return -1;
            Timeline timeline = new Timeline(pkg, begin, end);
            UsageEvents.Event event = new UsageEvents.Event();
            boolean evidence = false;
            while (events.hasNextEvent()) {
                events.getNextEvent(event);
                if (event.getTimeStamp() >= begin && event.getTimeStamp() < end) evidence = true;
                timeline.event(event.getTimeStamp(), event.getEventType(),
                        event.getPackageName(), event.getClassName());
            }
            if (requireEvidence && (!evidence || !hasUsageAccess(context))) return -1;
            return timeline.finish();
        } catch (SecurityException revoked) {
            return -1;
        }
    }

    /** Union of resumed activity intervals, clipped to today's opt-in window. */
    static final class Timeline {
        final String pkg;
        final long begin, end;
        final Set<String> resumed = new HashSet<>();
        long opened = -1, total;

        Timeline(String pkg, long begin, long end) {
            this.pkg = pkg; this.begin = begin; this.end = end;
        }

        void event(long at, int type, String eventPackage, String activity) {
            if (at > end) return;
            if (type == UsageEvents.Event.SCREEN_NON_INTERACTIVE
                    || type == UsageEvents.Event.KEYGUARD_SHOWN
                    || type == UsageEvents.Event.DEVICE_SHUTDOWN
                    || type == UsageEvents.Event.DEVICE_STARTUP) {
                close(at); resumed.clear();
            } else if (pkg.equals(eventPackage)) {
                if (type == UsageEvents.Event.ACTIVITY_RESUMED) {
                    if (resumed.isEmpty()) opened = at;
                    resumed.add(activity);
                } else if (type == UsageEvents.Event.ACTIVITY_PAUSED
                        || type == UsageEvents.Event.ACTIVITY_STOPPED) {
                    resumed.remove(activity);
                    if (resumed.isEmpty()) close(at);
                }
            }
        }

        private void close(long at) {
            if (opened >= 0) total += Math.max(0, Math.min(at, end) - Math.max(opened, begin));
            opened = -1;
        }

        long finish() { close(end); return total; }
    }

    /** Job and manual checks share the same account, permission and daily receipt boundary. */
    static synchronized void check(Context context, String expectedAccount) {
        if (Thread.currentThread().isInterrupted()) return;
        check(context, expectedAccount, System.currentTimeMillis(),
                (pkg, begin, end) -> foregroundMillis(context, pkg, begin, end));
    }

    interface ForegroundUsage {
        long measure(String pkg, long begin, long end);
    }

    /** Deterministic clock and measured-usage boundary; production always reads UsageEvents above. */
    static synchronized void check(Context context, String expectedAccount, long now,
            ForegroundUsage usage) {
        if (expectedAccount == null || !AccountSession.isEntered(context)
                || AccountSession.isAuthenticating()
                || !expectedAccount.equals(AccountSession.databaseName(context))
                || !expectedAccount.equals(schedulerPreferences(context).getString(ACCOUNT, null))) return;
        long generation = AccountSession.generation();
        SharedPreferences settings = preferences(context);
        UsageWatchPreferences store = rules(context);
        List<UsageWatchPreferences.Rule> active = store.rules();
        if (active.isEmpty()) return;
        boolean permitted = hasUsageAccess(context) && notificationsEnabled(context);
        for (UsageWatchPreferences.Rule rule : active) {
            if (!currentAccount(context, expectedAccount, generation)) return;
            String name = friendName(context, rule.friend, rule.pkg);
            if (name == null) { disable(context, rule.friend, rule.pkg); continue; }
            if (!permitted) {
                if (!hasUsageAccess(context)) try (FriendsDatabase helper = new FriendsDatabase(context)) {
                    SQLiteDatabase db = helper.getWritableDatabase();
                    if (currentAccount(context, expectedAccount, generation)
                            && context.getDatabasePath(expectedAccount).getAbsolutePath().equals(db.getPath()))
                        new UsageRewardStore(db).markGap(rule.pkg, LocalDate.parse(day(now)));
                } catch (SQLiteException unavailable) {
                    // A failed evidence write does not stop the periodic permission check.
                }
                store.update(rule, rule.usedMillis, now, rule.day, "permission");
                continue;
            }
            checkRule(context, expectedAccount, generation, settings, store, rule, name, now, usage);
        }
    }

    private static boolean currentAccount(Context context, String expectedAccount, long generation) {
        return generation == AccountSession.generation() && AccountSession.isEntered(context)
                && !AccountSession.isAuthenticating()
                && expectedAccount.equals(AccountSession.databaseName(context));
    }

    private static void checkRule(Context context, String expectedAccount, long generation,
            SharedPreferences settings, UsageWatchPreferences store, UsageWatchPreferences.Rule rule,
            String name, long now, ForegroundUsage usage) {
        String pkg = rule.pkg;
        long used = usage.measure(pkg, countingStart(rule.enabledAt, now), now);
        String today = day(now), receipt = receipt(today, pkg);
        boolean sent = settings.getBoolean(receipt, false);
        store.update(rule, used, now, today, used < 0 ? "unavailable" : sent ? "sent" : "watching");
        try (FriendsDatabase helper = new FriendsDatabase(context)) {
            SQLiteDatabase db = helper.getWritableDatabase();
            if (!currentAccount(context, expectedAccount, generation)
                    || !context.getDatabasePath(expectedAccount).getAbsolutePath().equals(db.getPath())) return;
            UsageCheckInStore checkIns = new UsageCheckInStore(db);
            UsageRewardStore reward = new UsageRewardStore(db);
            if (!reward.hasTarget(rule.friend, pkg)) reward.setTomorrow(rule.friend, pkg,
                    LocalDate.parse(today), ZoneId.systemDefault().getId(), rule.minutes);
            if (used < 0) {
                reward.markGap(pkg, LocalDate.parse(today));
                return;
            }
            if (!sent && used >= rule.minutes * 60_000L) {
                String body = UsageCheckInText.question(pkg);
                UsageCheckInStore.Saved saved = checkIns.save(rule.friend, pkg, today, body, now);
                boolean receiptSaved = settings.edit().putBoolean(receipt, true).commit();
                store.update(rule, used, now, today, "sent");
                if (saved.created) {
                    ((ChatApplication) context.getApplicationContext()).notifyUsageCheckIn(expectedAccount);
                    if (receiptSaved) post(context, expectedAccount, generation, rule, name, today,
                            body, saved.message, false, used);
                }
            }
            checkFollowUp(context, expectedAccount, generation, db, checkIns, rule, name, today, now, usage);
        } catch (SQLiteException unavailable) {
            store.update(rule, used, now, today, "unavailable");
        }
    }

    private static void checkFollowUp(Context context, String account, long generation, SQLiteDatabase db,
            UsageCheckInStore checkIns, UsageWatchPreferences.Rule rule, String name, String today, long now,
            ForegroundUsage usage) {
        UsageGoalConversationStore goals = new UsageGoalConversationStore(db);
        int friend = Math.toIntExact(rule.friend);
        UsageGoalConversationStore.FollowUpSpec spec = goals.pendingFollowUpSpec(friend, today);
        if (spec == null) {
            if (asksAgain(context, friend, rule.pkg))
                checkUnanswered(context, account, generation, db, checkIns, rule, name, today, now, usage);
            return;
        }
        long afterSelection = usage.measure(rule.pkg, Math.max(rule.enabledAt, spec.since), now);
        if (!followUpDue(spec.since, spec.minutes, now, afterSelection)) return;
        UsageCheckInStore.Saved saved = null;
        String body = null;
        db.beginTransaction();
        try {
            // Re-read every selection field: an edited, muted, removed or consumed prompt is stale.
            UsageGoalConversationStore.FollowUpSpec current = goals.pendingFollowUpSpec(friend, today);
            if (currentAccount(context, account, generation) && current != null
                    && current.since == spec.since && current.minutes == spec.minutes
                    && current.goal.equals(spec.goal)) {
                body = UsageCheckInText.extensionFollowUp(rule.pkg, spec.goal);
                saved = checkIns.saveFollowUp(rule.friend, rule.pkg, today, body, now);
                if (saved.created) goals.markFollowUpSent(friend, today, saved.message);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        if (saved != null && saved.created) {
            ((ChatApplication) context.getApplicationContext()).notifyUsageCheckIn(account);
            post(context, account, generation, rule, name, today, body, saved.message, true, afterSelection);
        }
    }

    private static void checkUnanswered(Context context, String account, long generation, SQLiteDatabase db,
            UsageCheckInStore checkIns, UsageWatchPreferences.Rule rule, String name, String today, long now,
            ForegroundUsage usage) {
        long since = checkIns.unansweredSince(rule.friend, rule.pkg, today);
        if (since < 0 || since >= now || !followUpDue(since, 5, now,
                usage.measure(rule.pkg, Math.max(rule.enabledAt, since), now))) return;
        String body = kr.example.haliltalk.data.UsageConversationCopy.unansweredFollowUp();
        UsageCheckInStore.Saved saved;
        db.beginTransaction();
        try {
            if (!currentAccount(context, account, generation)
                    || checkIns.unansweredSince(rule.friend, rule.pkg, today) != since) return;
            saved = checkIns.saveFollowUp(rule.friend, rule.pkg, today, body, now);
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
        if (saved.created) {
            ((ChatApplication) context.getApplicationContext()).notifyUsageCheckIn(account);
            post(context, account, generation, rule, name, today, body, saved.message, true, 0);
        }
    }

    static boolean followUpDue(long accepted, long now, long usedAfterAcceptance) {
        return followUpDue(accepted, 1, now, usedAfterAcceptance);
    }

    static boolean followUpDue(long since, int minutes, long now, long usedAfterSelection) {
        return since >= 0 && since <= now && day(since).equals(day(now)) && minutes > 0
                && usedAfterSelection >= minutes * 60_000L;
    }

    private static void post(Context context, String expectedAccount, long generation,
            UsageWatchPreferences.Rule rule, String name, String today, String body,
            long message, boolean followUp, long measuredMillis) {
        if (!currentAccount(context, expectedAccount, generation) || !notificationsEnabled(context)) return;
        String pkg = rule.pkg;
        long friend = rule.friend;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL_ID,
                context.getString(R.string.usage_alert_title), NotificationManager.IMPORTANCE_DEFAULT));
        Intent open = new Intent(context, MainActivity.class)
                .setData(new Uri.Builder().scheme("appsai-usage").authority("chat")
                        .appendQueryParameter("account", expectedAccount)
                        .appendQueryParameter("friend", Long.toString(friend))
                        .appendQueryParameter("package", pkg)
                        .appendQueryParameter("message", Long.toString(message)).build())
                .putExtra("destination", "usage_chat").putExtra(ACCOUNT, expectedAccount)
                .putExtra(PACKAGE, pkg)
                .putExtra("friend_id", friend).putExtra("usage_message_id", message)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        int notificationId = followUp ? NOTIFICATION_ID + 1 : NOTIFICATION_ID;
        PendingIntent tap = PendingIntent.getActivity(context, notificationId, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = new Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification).setContentTitle(name)
                .setContentText(body).setStyle(new Notification.BigTextStyle().bigText(body))
                .setContentIntent(tap).setAutoCancel(true).setOnlyAlertOnce(true)
                .addAction(new Notification.Action.Builder(null, context.getString(R.string.usage_reply), tap).build());
        if (!followUp) builder.setSubText("오늘 사용 " + Math.max(0, measuredMillis / 60_000L) + "분");
        Notification notification = builder.build();
        try {
            manager.notify(expectedAccount + ":" + pkg + ":" + today
                    + (followUp ? ":followup" : ""), notificationId, notification);
        } catch (SecurityException revoked) {
            rules(context).update(rule, rule.usedMillis, System.currentTimeMillis(), rule.day, "permission");
        }
    }
}
