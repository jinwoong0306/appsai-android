package kr.example.haliltalk;

import android.app.Instrumentation;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.service.notification.StatusBarNotification;
import android.test.InstrumentationTestCase;
import android.util.Log;
import android.widget.Spinner;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import kr.example.haliltalk.auth.AccountSession;
import kr.example.haliltalk.data.FriendsDatabase;
import kr.example.haliltalk.data.MessageReadStore;
import kr.example.haliltalk.ai.ChatController;
import kr.example.haliltalk.ai.AiChatService;
import com.google.common.util.concurrent.Futures;

/** Real UsageEvents plus forced OS jobs on the disposable emulator; no simulated usage totals. */
public final class UsageThresholdSystemTest extends InstrumentationTestCase {
    private Context context;
    private SharedPreferences settings;
    private FriendsDatabase helper;
    private long friend;
    private MainActivity main;
    private UsageThresholdActivity screen;

    @Override protected void setUp() throws Exception {
        super.setUp();
        context = getInstrumentation().getTargetContext();
        assertTrue("Run only on the isolated usage QA package",
                context.getPackageName().endsWith(".usageverify"));
        assertNull(AccountSession.user(context));
        context.getSharedPreferences("account_session", 0).edit().putBoolean("guest_entered", true).commit();
        context.getSharedPreferences("help_guide", 0).edit().putBoolean("home_skipped", true).commit();
        settings = UsageThresholdNotifications.preferences(context);
        assertTrue(settings.edit().clear().commit());
        assertTrue(UsageThresholdNotifications.hasUsageAccess(context));
        assertTrue(UsageThresholdNotifications.notificationsEnabled(context));
        helper = new FriendsDatabase(context);
        kr.example.haliltalk.data.UsageCheckInStore.ensureSchema(helper.getWritableDatabase());
        // A deleted test friend intentionally leaves a daily tombstone in production. Only clear
        // the previous run's orphaned receipt for this fixture in the isolated .usageverify DB.
        helper.getWritableDatabase().delete("usage_followups","package=? AND day=? AND friend IS NULL AND message IS NULL",
                new String[]{"com.android.settings",java.time.LocalDate.now().toString()});
        helper.getWritableDatabase().delete("usage_checkins","package=? AND day=? AND friend IS NULL AND message IS NULL",
                new String[]{"com.android.settings",java.time.LocalDate.now().toString()});
        ContentValues row = new ContentValues();
        row.put("package", "com.android.settings"); row.put("name", "설정 사용 검증");
        row.put("personality", "다정한 친구");
        friend = helper.getWritableDatabase().insertOrThrow("friends", null, row);
    }

    @Override protected void tearDown() throws Exception {
        try {
            UsageThresholdNotifications.disable(context);
            if (screen != null) getInstrumentation().runOnMainSync(screen::finish);
            if (main != null) getInstrumentation().runOnMainSync(main::finish);
            kr.example.haliltalk.data.UsageCheckInStore.ensureSchema(helper.getWritableDatabase());
            helper.getWritableDatabase().delete("usage_checkins","friend=? AND package=?",
                    new String[]{Long.toString(friend),"com.android.settings"});
            helper.getWritableDatabase().delete("usage_followups","friend=? AND package=?",
                    new String[]{Long.toString(friend),"com.android.settings"});
            helper.getWritableDatabase().delete("messages", "friend=?", new String[]{"" + friend});
            helper.getWritableDatabase().delete("friends", "id=?", new String[]{"" + friend});
            helper.close();
            settings.edit().clear().commit();
        } finally { super.tearDown(); }
    }

    public void testReachableMenuAndDefaultOff() throws Exception {
        main = (MainActivity)getInstrumentation().startActivitySync(
                new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        getInstrumentation().runOnMainSync(() -> {
            main.chat((int)friend, "설정 사용 검증");
            main.findViewById(R.id.chat_more).performClick();
        });
        getInstrumentation().waitForIdleSync();
        assertNotNull(main.chatOptions);
        Instrumentation.ActivityMonitor monitor = getInstrumentation().addMonitor(
                UsageThresholdActivity.class.getName(), null, false);
        getInstrumentation().runOnMainSync(() ->
                main.chatOptions.findViewById(R.id.open_usage_alert).performClick());
        screen = (UsageThresholdActivity)getInstrumentation().waitForMonitorWithTimeout(monitor, 5000);
        getInstrumentation().removeMonitor(monitor);
        assertNotNull("Chat menu must reach usage notification settings", screen);
        getInstrumentation().waitForIdleSync();
        assertEquals(0,UsageThresholdNotifications.configuredMinutes(context,friend,"com.android.settings"));
        assertEquals(0,((android.widget.NumberPicker)screen.findViewById(R.id.usage_hours)).getValue());
        assertEquals(30,((android.widget.NumberPicker)screen.findViewById(R.id.usage_minutes)).getValue());
        Spinner selected=screen.findViewById(R.id.usage_friend);
        assertEquals("설정 사용 검증",((TextView)selected.getSelectedView()).getText().toString());
        assertTrue(screen.findViewById(R.id.usage_enable).isEnabled());
        assertFalse(screen.findViewById(R.id.usage_disable).isEnabled());
        screenshot("usage-settings-default-off.png");
        getInstrumentation().runOnMainSync(() -> {
            android.view.ViewParent parent=screen.findViewById(R.id.usage_status).getParent();
            while(parent!=null&&!(parent instanceof android.widget.ScrollView))parent=parent.getParent();
            assertNotNull(parent);((android.widget.ScrollView)parent).fullScroll(android.view.View.FOCUS_DOWN);
        });
        getInstrumentation().waitForIdleSync();
        screenshot("usage-settings-bottom.png");
    }

    public void testLocalQuestionUsesMeasuredMinutesNotTheConfiguredLimit(){
        for(String pkg:new String[]{"com.sec.android.app.popupcalculator","com.google.android.calculator"}){
            String first=UsageCheckInText.question(pkg);
            assertTrue(first.contains("계산"));
            assertFalse(first.matches(".*\\d+분.*"));
            assertFalse(first.contains(pkg));
        }
        assertFalse(UsageCheckInText.question("com.google.android.youtube").matches(".*\\d+분.*"));
        assertFalse(UsageCheckInText.question("some.unrelated.application").matches(".*\\d+분.*"));
    }

    public void testOpenRoomGetsNewLocalBubbleAndAnOlderNotificationKeepsDraft() throws Exception {
        String name="설정 사용 검증", pkg="com.android.settings", account=AccountSession.databaseName(context);
        kr.example.haliltalk.data.UsageCheckInStore store=new kr.example.haliltalk.data.UsageCheckInStore(helper.getWritableDatabase());
        long now=System.currentTimeMillis();
        String first="필요한 게 있으면 말해 줘.";
        long older=store.save(friend,pkg,"2026-11-28",first,now-1).message;
        main=(MainActivity)getInstrumentation().startActivitySync(
                new Intent(context,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        getInstrumentation().runOnMainSync(()->main.chat((int)friend,name));
        getInstrumentation().waitForIdleSync();
        getInstrumentation().runOnMainSync(()->((EditText)main.findViewById(R.id.message_input)).setText("작성 중"));
        assertTrue(store.save(friend,pkg,"2026-11-29","오늘도 같이 해볼까?",now).created);
        ((ChatApplication)context.getApplicationContext()).notifyUsageCheckIn(account);
        getInstrumentation().waitForIdleSync();
        Intent olderTap=new Intent(context,MainActivity.class).putExtra("destination","usage_chat")
                .putExtra(UsageThresholdNotifications.ACCOUNT,account).putExtra(UsageThresholdNotifications.PACKAGE,pkg)
                .putExtra("friend_id",friend).putExtra("usage_message_id",older);
        getInstrumentation().runOnMainSync(()->{
            assertEquals(2,((LinearLayout)main.findViewById(R.id.message_list)).getChildCount());
            main.onNewIntent(olderTap);
            assertEquals("작성 중",((EditText)main.findViewById(R.id.message_input)).getText().toString());
            assertEquals(main.getString(R.string.checkin_reply_hint,first),
                    ((TextView)main.findViewById(R.id.checkin_reply_hint)).getText().toString());
        });
    }

    public void testRealCumulativeUsageOutsideAppAndSingleNotificationTap() throws Exception {
        ChatApplication application=(ChatApplication)context.getApplicationContext();
        ChatController original=application.chatController;
        String originalDatabase=application.chatDatabase;
        java.util.concurrent.atomic.AtomicInteger calls=new java.util.concurrent.atomic.AtomicInteger();
        ChatController local=new ChatController(context,new AiChatService(){
            public boolean isConfigured(){return true;}
            public com.google.common.util.concurrent.ListenableFuture<String> generate(
                    String personality,java.util.List<Turn> turns){
                calls.incrementAndGet();
                return Futures.immediateFuture("좋아. 어떤 부분을 같이 볼까?");
            }
        });
        boolean oldConsent=local.hasConsent();
        try {
            getInstrumentation().runOnMainSync(()->{
                local.setConsent(true);application.chatController=local;
                application.chatDatabase=AccountSession.databaseName(context);
            });
            checkUsageReplyFlow(calls);
        } finally {
            getInstrumentation().runOnMainSync(()->{
                if(main!=null)main.finish();
                local.setConsent(oldConsent);application.chatController=original;
                application.chatDatabase=originalDatabase;local.close();
            });
        }
    }

    private void checkUsageReplyFlow(java.util.concurrent.atomic.AtomicInteger calls) throws Exception {
        shell("input keyevent KEYCODE_HOME");
        UsageThresholdNotifications.enable(context, friend, "com.android.settings", 1);
        long baseline = settings.getLong("enabled_at", 0);
        delay(65000);
        forcedCheck();
        assertEquals("No use must not become a wall-clock alarm", 0L, UsageThresholdNotifications.lastUsedMillis(context,friend,"com.android.settings"));
        assertEquals(0, notifications());
        Log.i("UsageThresholdQA", "NO_USE_65_SECONDS used_ms=0 notifications=0 baseline=" + baseline);

        shell("am start -W -a android.settings.SETTINGS");
        delay(35000);
        shell("input keyevent KEYCODE_HOME");
        forcedCheck();
        long first = UsageThresholdNotifications.lastUsedMillis(context,friend,"com.android.settings");
        assertTrue("First foreground session must be measured: " + first, first >= 30000 && first < 60000);
        assertEquals(0, notifications());
        Log.i("UsageThresholdQA", "FIRST_SESSION used_ms=" + first + " notifications=0");

        delay(3000);
        shell("am start -W -a android.settings.SETTINGS");
        delay(35000);
        shell("input keyevent KEYCODE_HOME");
        forcedCheck();
        long total = UsageThresholdNotifications.lastUsedMillis(context,friend,"com.android.settings");
        assertTrue("Separate sessions must accumulate: " + total, total >= 60000);
        assertEquals(1, notifications());
        Notification initial=usageNotification().getNotification();
        String body=initial.extras.getCharSequence(Notification.EXTRA_TEXT).toString();
        assertEquals(UsageCheckInText.question("com.android.settings"),body);
        assertFalse("Measured duration stays out of the saved question",body.matches(".*\\d+분.*"));
        assertEquals("오늘 사용 "+total/60000L+"분",initial.extras.getCharSequence(Notification.EXTRA_SUB_TEXT));
        assertEquals("설정 사용 검증",initial.extras.getCharSequence(Notification.EXTRA_TITLE));
        // Before a tap there must already be exactly one incoming message in the right database.
        assertEquals(1, matchingMessages(body,false));
        assertEquals(1,new MessageReadStore(helper.getReadableDatabase()).unreadCount((int)friend));
        assertEquals("Posting a local check-in never asks the AI",0,calls.get());
        assertEquals(baseline, settings.getLong("enabled_at", 0));
        long posted = usageNotification().getPostTime();
        Log.i("UsageThresholdQA", "CUMULATIVE_BACKGROUND_JOB used_ms=" + total + " notifications=1");
        forcedCheck();
        assertEquals(1, notifications());
        assertEquals("Duplicate check must not republish", posted, usageNotification().getPostTime());
        assertEquals("Duplicate check must not append a second bubble",1,matchingMessages(body,false));
        Instrumentation.ActivityMonitor monitor = getInstrumentation().addMonitor(
                MainActivity.class.getName(), null, false);
        usageNotification().getNotification().contentIntent.send();
        main = (MainActivity)getInstrumentation().waitForMonitorWithTimeout(monitor, 5000);
        getInstrumentation().removeMonitor(monitor);
        assertNotNull("Notification tap must launch the chat Activity", main);
        getInstrumentation().waitForIdleSync();
        assertEquals((int)friend, main.friendId);
        assertEquals("설정 사용 검증", ((android.widget.TextView)main.findViewById(R.id.chat_title))
                .getText().toString());
        screenshot("usage-notification-chat.png");
        getInstrumentation().runOnMainSync(()->{
            LinearLayout list=main.findViewById(R.id.message_list);
            assertEquals(1,list.getChildCount());
            TextView incoming=list.getChildAt(0).findViewById(R.id.message_text);
            TextView sender=list.getChildAt(0).findViewById(R.id.message_sender);
            assertEquals(main.friendName,sender.getText().toString());
            assertEquals(body,incoming.getText().toString());
            assertTrue("Sender must be above the bubble",sender.getBottom()<=incoming.getTop());
            assertEquals(0,new MessageReadStore(helper.getReadableDatabase()).unreadCount((int)friend));
            assertTrue("A tapped notification targets the saved bubble",main.findViewById(R.id.checkin_reply_bar).isShown());
            main.findViewById(R.id.checkin_reply_clear).performClick();
            assertFalse(main.findViewById(R.id.checkin_reply_bar).isShown());
            assertTrue("An earlier bubble can be selected again",incoming.performClick());
            assertTrue(((TextView)main.findViewById(R.id.checkin_reply_hint)).getText().toString().contains(body));
            ((EditText)main.findViewById(R.id.message_input)).setText("응, 같이 봐줘.");
            main.findViewById(R.id.send_message).performClick();
        });
        getInstrumentation().waitForIdleSync();
        assertEquals(1,calls.get());assertEquals(1,matchingMessages("응, 같이 봐줘.",true));
        assertEquals(1,matchingMessages("좋아. 어떤 부분을 같이 볼까?",false));
        assertFalse(main.findViewById(R.id.checkin_reply_bar).isShown());
        getInstrumentation().runOnMainSync(()->{main.home();main.chat((int)friend,"설정 사용 검증");});
        getInstrumentation().waitForIdleSync();
        assertEquals(1,matchingMessages(body,false));
        screenshot("usage-notification-reply.png");
        String day=java.time.LocalDate.now().toString();
        kr.example.haliltalk.data.JourneyStore journeys=new kr.example.haliltalk.data.JourneyStore(helper.getWritableDatabase());
        getInstrumentation().runOnMainSync(()->{
            ((LinearLayout)main.findViewById(R.id.message_list)).getChildAt(0).findViewById(R.id.message_text).performClick();
            assertTrue(main.findViewById(R.id.checkin_more).isShown());
            main.findViewById(R.id.checkin_more).performClick();
            assertEquals("An extension offers time choices before any optional goal",
                    kr.example.haliltalk.data.UsageGoalIntent.FIVE_MINUTES,
                    ((TextView)main.findViewById(R.id.checkin_done)).getText().toString());
            assertEquals(kr.example.haliltalk.data.UsageGoalIntent.TEN_MINUTES,
                    ((TextView)main.findViewById(R.id.checkin_more)).getText().toString());
            assertFalse("A goal confirmation is only shown after an explicit goal",
                    main.findViewById(R.id.checkin_goal_confirm).isShown());
            ((EditText)main.findViewById(R.id.message_input)).setText("강의 하나만 더 볼래");
            main.findViewById(R.id.send_message).performClick();
            assertNull("A proposal alone cannot create a plan",journeys.entry((int)friend,day));
            assertTrue(main.findViewById(R.id.checkin_goal_confirm).isShown());
        });
        screenshot("usage-goal-proposal.png");
        getInstrumentation().runOnMainSync(()->main.findViewById(R.id.checkin_goal_confirm).performClick());
        getInstrumentation().waitForIdleSync();
        kr.example.haliltalk.data.JourneyStore.Entry agreed=journeys.entry((int)friend,day);
        assertNotNull(agreed);
        assertEquals("Only the earlier casual reply used AI",1,calls.get());
        String followText=UsageCheckInText.extensionFollowUp("com.android.settings",agreed.action);
        forcedCheck();
        assertEquals("Earlier use and time passing do not trigger a follow-up",0,matchingMessages(followText,false));
        shell("am start -W -a android.settings.SETTINGS"); delay(65000);
        shell("input keyevent KEYCODE_HOME"); forcedCheck();
        assertEquals("Additional foreground usage should produce one follow-up",1,matchingMessages(followText,false));
        StatusBarNotification follow=null;
        for(StatusBarNotification n:context.getSystemService(NotificationManager.class).getActiveNotifications()){
            if(followText.contentEquals(n.getNotification().extras.getCharSequence(Notification.EXTRA_TEXT,"")))follow=n;
        }
        assertNotNull("Follow-up displays the confirmed goal",follow);
        follow.getNotification().contentIntent.send();
        getInstrumentation().waitForIdleSync();
        screenshot("usage-follow-up.png"); // Waits for focus and the committed foreground frame.
        assertTrue("Follow-up opens its exact saved question",
                ((TextView)main.findViewById(R.id.checkin_reply_hint)).getText().toString().contains(agreed.action));
        getInstrumentation().runOnMainSync(()->{
            assertTrue(main.findViewById(R.id.checkin_finished).isShown());
            main.findViewById(R.id.checkin_finished).performClick();
        });
        getInstrumentation().waitForIdleSync();
        assertEquals("done",journeys.entry((int)friend,day).outcome);
        forcedCheck();assertEquals(1,matchingMessages(followText,false));
        Log.i("UsageThresholdQA","CONFIRMED_GOAL additional_use>=60s followups=1 duplicate=0 auto_ai_calls=0");
        UsageThresholdNotifications.disable(context,friend,"com.android.settings");
        UsageThresholdNotifications.enable(context, friend, "com.android.settings", 1);
        assertTrue("Turning off/on must retain today's receipt",UsageThresholdNotifications.alreadyNotifiedToday(context,friend,"com.android.settings"));
        assertEquals(0, notifications());
        Log.i("UsageThresholdQA", "NO_DUPLICATE same_post_time=" + posted + " opt_out_cancels=true receipt_retained=true");
    }

    /** Explicit long-running QA entry point: requires more than five minutes of real app use. */
    public void testRealFiveMinuteExtensionRequiresAdditionalForegroundUse() throws Exception {
        final String pkg="com.android.settings", account=AccountSession.databaseName(context);
        final String day=java.time.LocalDate.now().toString();
        try {
            shell("input keyevent KEYCODE_HOME");
            UsageThresholdNotifications.enable(context,friend,pkg,1);
            shell("am start -W -a android.settings.SETTINGS");
            delay(65000);
            shell("input keyevent KEYCODE_HOME");
            forcedCheck();
            long initialUsed=UsageThresholdNotifications.lastUsedMillis(context,friend,pkg);
            assertTrue("The first check-in uses real foreground time",initialUsed>=60000L);
            long source;
            try(android.database.Cursor row=helper.getReadableDatabase().rawQuery(
                    "SELECT message FROM usage_checkins WHERE friend=? AND package=? AND day=?",
                    new String[]{""+friend,pkg,day})){
                assertTrue(row.moveToFirst());source=row.getLong(0);
            }
            kr.example.haliltalk.data.UsageGoalConversationStore goals=
                    new kr.example.haliltalk.data.UsageGoalConversationStore(helper.getWritableDatabase());
            long selected=System.currentTimeMillis();
            assertTrue(goals.reply((int)friend,day,source,
                    kr.example.haliltalk.data.UsageGoalIntent.MORE,selected-1,true));
            assertTrue(goals.reply((int)friend,day,source,
                    kr.example.haliltalk.data.UsageGoalIntent.FIVE_MINUTES,selected,true));
            kr.example.haliltalk.data.UsageGoalConversationStore.FollowUpSpec spec=
                    goals.pendingFollowUpSpec((int)friend,day);
            assertNotNull(spec);assertEquals(5,spec.minutes);assertEquals(selected,spec.since);
            assertEquals("",spec.goal);
            assertNull("A time extension does not require a goal",
                    new kr.example.haliltalk.data.JourneyStore(helper.getWritableDatabase()).entry((int)friend,day));
            String question=UsageCheckInText.extensionFollowUp(pkg,"");
            forcedCheck();
            assertEquals("Earlier app use cannot satisfy the extension",0,matchingMessages(question,false));
            delay(3000);
            forcedCheck();
            assertEquals("Unused wall time cannot satisfy the extension",0,matchingMessages(question,false));

            shell("am start -W -a android.settings.SETTINGS");delay(155000);
            shell("input keyevent KEYCODE_HOME");forcedCheck();
            long first=UsageThresholdNotifications.foregroundMillis(context,pkg,selected,System.currentTimeMillis());
            assertTrue("The first extension session stays below five minutes: "+first,
                    first>=150000L&&first<300000L);
            assertEquals(0,matchingMessages(question,false));

            shell("am start -W -a android.settings.SETTINGS");delay(155000);
            shell("input keyevent KEYCODE_HOME");forcedCheck();
            long additional=UsageThresholdNotifications.foregroundMillis(context,pkg,selected,System.currentTimeMillis());
            assertTrue("Two real sessions must reach five additional minutes: "+additional,additional>=300000L);
            assertEquals(1,matchingMessages(question,false));
            StatusBarNotification follow=null;
            for(StatusBarNotification notice:context.getSystemService(NotificationManager.class).getActiveNotifications()){
                if(UsageThresholdNotifications.CHANNEL_ID.equals(notice.getNotification().getChannelId())
                        &&notice.getId()==UsageThresholdNotifications.NOTIFICATION_ID+1)follow=notice;
            }
            assertNotNull(follow);
            assertEquals(question,follow.getNotification().extras.getCharSequence(Notification.EXTRA_TEXT));
            assertNull(follow.getNotification().extras.getCharSequence(Notification.EXTRA_SUB_TEXT));
            long posted=follow.getPostTime();
            forcedCheck();
            assertEquals("The same day has a single follow-up",1,matchingMessages(question,false));
            assertEquals(1,UsageThresholdNotifications.configuredMinutes(context,friend,pkg));
            for(StatusBarNotification notice:context.getSystemService(NotificationManager.class).getActiveNotifications()){
                if(notice.getId()==UsageThresholdNotifications.NOTIFICATION_ID+1)assertEquals(posted,notice.getPostTime());
            }
            Log.i("UsageThresholdQA","REAL_FIVE_MINUTE_EXTENSION selected="+selected
                    +" initial_used_ms="+initialUsed+" additional_used_ms="+additional
                    +" followups=1 duplicate=0 goal_optional=true account="+account);
        } finally {
            shell("input keyevent KEYCODE_HOME");
            UsageThresholdNotifications.disable(context,friend,pkg);
        }
    }

    private int matchingMessages(String text,boolean user){
        try(android.database.Cursor cursor=helper.getReadableDatabase().rawQuery(
                "SELECT COUNT(*) FROM messages WHERE friend=? AND content=? AND is_user=?",
                new String[]{Long.toString(friend),text,user?"1":"0"})){
            assertTrue(cursor.moveToFirst());return cursor.getInt(0);
        }
    }

    public void testNotificationTapOpensSelectedChatAndRejectsOtherAccount() throws Exception {
        main = (MainActivity)getInstrumentation().startActivitySync(
                new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        Intent open = new Intent(context, MainActivity.class).putExtra("destination", "usage_chat")
                .putExtra(UsageThresholdNotifications.ACCOUNT, AccountSession.databaseName(context))
                .putExtra(UsageThresholdNotifications.PACKAGE, "com.android.settings")
                .putExtra("friend_id", friend).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        getInstrumentation().runOnMainSync(() -> main.onNewIntent(open));
        assertEquals((int)friend, main.friendId);
        assertNotNull(main.findViewById(R.id.message_input));
        getInstrumentation().waitForIdleSync();
        screenshot("usage-notification-chat.png");
        getInstrumentation().runOnMainSync(() -> {
            main.home();
            main.onNewIntent(new Intent(open).putExtra(UsageThresholdNotifications.ACCOUNT, "other.db"));
        });
        assertTrue(main.showingHome);
        getInstrumentation().runOnMainSync(() ->
                main.onNewIntent(new Intent(open).putExtra(UsageThresholdNotifications.PACKAGE, "reused.id")));
        assertTrue("A deleted friend's reused id must not open a different app chat", main.showingHome);
    }

    private int notifications() {
        int count = 0;
        for (StatusBarNotification item : context.getSystemService(NotificationManager.class).getActiveNotifications())
            if (UsageThresholdNotifications.CHANNEL_ID.equals(item.getNotification().getChannelId())) count++;
        return count;
    }

    private StatusBarNotification usageNotification() {
        for (StatusBarNotification item : context.getSystemService(NotificationManager.class).getActiveNotifications())
            if (UsageThresholdNotifications.CHANNEL_ID.equals(item.getNotification().getChannelId())) return item;
        throw new AssertionError("Usage notification missing");
    }

    private void forcedCheck() throws Exception {
        CountDownLatch checked = new CountDownLatch(1);
        SharedPreferences.OnSharedPreferenceChangeListener listener = (preferences, key) -> {
            if ("checked_at".equals(key)) checked.countDown();
        };
        settings.registerOnSharedPreferenceChangeListener(listener);
        try {
            shell("cmd jobscheduler run -f " + context.getPackageName() + " " + UsageThresholdNotifications.JOB_ID);
            assertTrue("OS job must finish its background check", checked.await(10, TimeUnit.SECONDS));
            // checked_at is published before posting the notifications; wait for that same
            // synchronized job to finish rather than inspecting its half-written result.
            synchronized (UsageThresholdNotifications.class) { /* completion barrier */ }
            // check() publishes after saving checked_at; take its lock before asserting the result.
            synchronized (UsageThresholdNotifications.class) { }
        } finally { settings.unregisterOnSharedPreferenceChangeListener(listener); }
    }

    private void delay(long millis) throws Exception {
        CountDownLatch elapsed = new CountDownLatch(1);
        new Handler(Looper.getMainLooper()).postDelayed(elapsed::countDown, millis);
        assertTrue("Scheduled usage observation window", elapsed.await(millis + 10000, TimeUnit.MILLISECONDS));
    }

    private void shell(String command) throws Exception {
        try (ParcelFileDescriptor result = getInstrumentation().getUiAutomation().executeShellCommand(command);
                java.io.FileInputStream stream = new java.io.FileInputStream(result.getFileDescriptor())) {
            byte[] output = new byte[4096];
            while (stream.read(output) != -1) { }
        }
    }

    private void screenshot(String name) throws Exception {
        getInstrumentation().getUiAutomation().waitForIdle(500, 5000);
        android.app.Activity activity = screen != null ? screen : main;
        android.view.View decor = activity.getWindow().getDecorView();
        CountDownLatch focused = new CountDownLatch(1), frame = new CountDownLatch(1);
        android.view.ViewTreeObserver.OnWindowFocusChangeListener listener = hasFocus -> {
            if (hasFocus) focused.countDown();
        };
        getInstrumentation().runOnMainSync(() -> {
            decor.getViewTreeObserver().addOnWindowFocusChangeListener(listener);
            if (decor.hasWindowFocus()) focused.countDown();
        });
        try { assertTrue("Screenshot window must be visible", focused.await(5, TimeUnit.SECONDS)); }
        finally {
            getInstrumentation().runOnMainSync(() ->
                    decor.getViewTreeObserver().removeOnWindowFocusChangeListener(listener));
        }
        getInstrumentation().runOnMainSync(() -> {
            decor.getViewTreeObserver().registerFrameCommitCallback(frame::countDown);
            decor.invalidate();
        });
        assertTrue("Screenshot must follow the screen's committed frame", frame.await(5, TimeUnit.SECONDS));
        Bitmap image = getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull(image);
        try (FileOutputStream output = new FileOutputStream(new File(context.getExternalFilesDir(null), name))) {
            assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally { image.recycle(); }
    }
}
