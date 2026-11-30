package kr.example.haliltalk;

import android.app.Instrumentation;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Rect;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import kr.example.haliltalk.ai.AiChatService;
import kr.example.haliltalk.ai.ChatController;
import kr.example.haliltalk.auth.AccountSession;
import kr.example.haliltalk.data.FriendsDatabase;
import kr.example.haliltalk.data.JourneyStore;
import kr.example.haliltalk.data.UsageCheckInStore;
import kr.example.haliltalk.data.UsageGoalConversationStore;

/** Focused goal-chat UI checks, separate from friend creation and the guide regressions. */
public final class UsageGoalChatFlowTest extends GuestActivityTestCase {
    private MainActivity activity;
    private ChatController previous, injected;
    private String previousDatabase, pkg, day;
    private int friend;
    private SharedPreferences settings, consent;
    private boolean hadEnabled, enabled, hadFriend, hadPackage, hadConsent, consentValue;
    private long previousFriend;
    private String previousPackage;
    private FakeChat service;

    private static final class FakeChat implements AiChatService {
        int calls;
        boolean configured = true;
        String lastPrompt;
        @Override public boolean isConfigured() { return configured; }
        @Override public ListenableFuture<String> generate(String personality, List<Turn> turns) {
            calls++;
            lastPrompt = turns.get(turns.size()-1).text;
            return Futures.immediateFuture("Synthetic normal chat reply");
        }
    }

    @Override protected void setUp() throws Exception {
        super.setUp();
        Context context = getInstrumentation().getTargetContext();
        day = LocalDate.now().toString();
        pkg = "qa.usagegoal." + System.nanoTime();
        settings = UsageThresholdNotifications.preferences(context);
        hadEnabled = settings.contains("enabled"); enabled = settings.getBoolean("enabled", false);
        hadFriend = settings.contains("friend"); previousFriend = settings.getLong("friend", 0);
        hadPackage = settings.contains("package"); previousPackage = settings.getString("package", "");
        consent = context.getSharedPreferences(AccountSession.preferencesName(context, "ai_chat_consent"), 0);
        hadConsent = consent.contains(ChatController.CONSENT_KEY);
        consentValue = consent.getBoolean(ChatController.CONSENT_KEY, false);
        try (FriendsDatabase helper = new FriendsDatabase(context)) {
            SQLiteDatabase db = helper.getWritableDatabase();
            ContentValues values = new ContentValues();
            values.put("package", pkg); values.put("name", "Goal QA friend");
            values.put("personality", "calm");
            friend = (int) db.insertOrThrow("friends", null, values);
            new UsageCheckInStore(db).save(friend, pkg, day, "어디까지 했어?", System.currentTimeMillis());
        }
        assertTrue(settings.edit().putBoolean("enabled", true).putLong("friend", friend)
                .putString("package", pkg).commit());
        assertTrue(new UsageWatchPreferences(settings).put(new UsageWatchPreferences.Rule(friend,pkg,30,
                System.currentTimeMillis(),0,0,day,"watching")));
        service = new FakeChat();
        onUi(() -> {
            ChatApplication app = (ChatApplication) context.getApplicationContext();
            previous = app.chatController; previousDatabase = app.chatDatabase;
            injected = new ChatController(context, service);
            injected.setConsent(false);
            app.chatController = injected; app.chatDatabase = AccountSession.databaseName(context);
        });
        activity = (MainActivity) getInstrumentation().startActivitySync(new Intent(Intent.ACTION_MAIN)
                .setClass(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        onUi(() -> activity.chat(friend, "Goal QA friend"));
        getInstrumentation().waitForIdleSync();
        awaitWindowFocus(activity.getWindow());
    }

    @Override protected void tearDown() throws Exception {
        try {
            onUi(() -> {
                if (activity != null && !activity.isDestroyed()) activity.finish();
            });
            getInstrumentation().waitForIdleSync();
            onUi(() -> {
                ChatApplication app = (ChatApplication) getInstrumentation().getTargetContext().getApplicationContext();
                app.chatController = previous; app.chatDatabase = previousDatabase;
                injected.close();
            });
            new UsageWatchPreferences(settings).remove(pkg);
            SharedPreferences.Editor edit = settings.edit();
            if (hadEnabled) edit.putBoolean("enabled", enabled); else edit.remove("enabled");
            if (hadFriend) edit.putLong("friend", previousFriend); else edit.remove("friend");
            if (hadPackage) edit.putString("package", previousPackage); else edit.remove("package");
            assertTrue(edit.commit());
            SharedPreferences.Editor restore = consent.edit();
            if (hadConsent) restore.putBoolean(ChatController.CONSENT_KEY, consentValue);
            else restore.remove(ChatController.CONSENT_KEY);
            assertTrue(restore.commit());
            try (FriendsDatabase helper = new FriendsDatabase(getInstrumentation().getTargetContext())) {
                SQLiteDatabase db = helper.getWritableDatabase();
                db.delete("messages", "friend=?", new String[]{"" + friend});
                db.delete("friends", "id=? AND package=?", new String[]{"" + friend, pkg});
                db.delete("usage_checkins", "day=? AND package=?", new String[]{day, pkg});
            }
        } finally { super.tearDown(); }
    }

    public void testDoneQuickReplyPreservesDraftAndNeverCreatesGoalOrCallsAi() {
        onUi(() -> {
            ((EditText) activity.findViewById(R.id.message_input)).setText("Unsent draft");
            assertEquals(View.VISIBLE, activity.findViewById(R.id.checkin_quick_replies).getVisibility());
            activity.findViewById(R.id.checkin_done).performClick();
            assertEquals("Unsent draft", ((EditText) activity.findViewById(R.id.message_input)).getText().toString());
            assertEquals(View.GONE, activity.findViewById(R.id.checkin_quick_replies).getVisibility());
            assertNull(new JourneyStore(activity.db).entry(friend, day));
            assertEquals(0, service.calls);
            assertTrue(activity.consentDialog == null || !activity.consentDialog.isShowing());
            assertEquals(0, countRequests());
        });
    }

    public void testOtherFriendsRuleDoesNotHideThisFriendsReplyActions() {
        UsageWatchPreferences rules=new UsageWatchPreferences(settings);
        String other=pkg+".other";
        try {
            assertTrue(rules.put(new UsageWatchPreferences.Rule(friend+1,other,10,
                    System.currentTimeMillis(),0,0,day,"watching")));
            onUi(()->{
                activity.chat(friend,"Goal QA friend");
                assertTrue(activity.findViewById(R.id.checkin_more).isShown());
                activity.findViewById(R.id.checkin_more).performClick();
                assertTrue(activity.findViewById(R.id.checkin_reply_bar).isShown());
            });
            send("아직 좀 할 게 남은거같아");
            assertEquals("choose_duration",new UsageGoalConversationStore(activity.db).state(friend,day,0).stage);
            assertNull(new JourneyStore(activity.db).entry(friend,day));
        } finally { rules.remove(other); }
    }

    public void testGalleryDoneRecordsTheVisibleAnswerAndPreservesDraftWithoutAi() {
        useApp("com.sec.android.gallery3d", "갤러리");
        onUi(() -> {
            assertEquals("찾았어", replyText(R.id.checkin_done));
            assertEquals("답장하기", replyText(R.id.checkin_more));
            assertEquals(View.GONE, activity.findViewById(R.id.checkin_leisure).getVisibility());
            assertEquals("오늘은 그만 묻기", replyText(R.id.checkin_mute));
            assertTrue(latestMessage(false).contains(UsageCheckInText.question(pkg)));
            assertTrue(latestMessage(false).contains("35분"));
            ((EditText) activity.findViewById(R.id.message_input)).setText("아직 안 보낸 말");
            activity.findViewById(R.id.checkin_done).performClick();
            assertEquals("찾았어", latestMessage(true));
            assertEquals("아직 안 보낸 말",
                    ((EditText) activity.findViewById(R.id.message_input)).getText().toString());
            assertEquals(View.GONE, activity.findViewById(R.id.checkin_quick_replies).getVisibility());
            assertLocalWithoutPlan();
        });
    }

    public void testGalleryMoreShowsDurationThenFiveMinuteSnoozeWithKeyboard() throws Exception {
        useApp("com.sec.android.gallery3d", "갤러리");
        onUi(() -> activity.findViewById(R.id.checkin_more).performClick());
        send("영상이 5분 남았어");
        showKeyboard();
        captureReplies("gallery-duration-keyboard");
        onUi(() -> {
            assertEquals("영상이 5분 남았어", latestMessage(true));
            assertNotNull(state());
            assertEquals(5, state().reminderMinutes);
            assertNull(new UsageGoalConversationStore(activity.db).pendingFollowUpSpec(friend, day));
            assertEquals("그때 물어봐", replyText(R.id.checkin_done));
            activity.findViewById(R.id.checkin_done).performClick();
            assertEquals("그때 물어봐", latestMessage(true));
            assertEquals("extension_set", state().stage);
            assertEquals("", state().goal);
            assertEquals(View.GONE, activity.findViewById(R.id.checkin_done).getVisibility());
            assertEquals(View.GONE, activity.findViewById(R.id.checkin_more).getVisibility());
            assertTrue(activity.findViewById(R.id.checkin_mute).isShown());
            assertLocalWithoutPlan();
        });
        captureReplies("gallery-snoozed-keyboard");
    }

    public void testClockReplyConfirmsTwelveMinutesAndMuteWithoutGoal() throws Exception {
        useApp("com.sec.android.app.clockpackage", "시계");
        onUi(() -> {
            assertEquals("확인했어", replyText(R.id.checkin_done));
            assertEquals("답장하기", replyText(R.id.checkin_more));
            assertEquals(View.GONE, activity.findViewById(R.id.checkin_leisure).getVisibility());
            assertTrue(latestMessage(false).contains("알람이나 타이머"));
            activity.findViewById(R.id.checkin_more).performClick();
            assertTrue(activity.findViewById(R.id.checkin_reply_bar).isShown());
        });
        send("타이머 12분 남았어");
        showKeyboard();
        captureReplies("clock-duration-keyboard");
        onUi(() -> {
            assertNull(new UsageGoalConversationStore(activity.db).pendingFollowUpSpec(friend, day));
            assertEquals(12,state().reminderMinutes);
            activity.findViewById(R.id.checkin_done).performClick();
            assertEquals("그때 물어봐", latestMessage(true));
            assertEquals(12,new UsageGoalConversationStore(activity.db).pendingFollowUpSpec(friend,day).minutes);
            assertEquals("extension_set", state().stage);
            assertEquals("", state().goal);
            assertLocalWithoutPlan();
        });
        captureReplies("clock-snoozed-keyboard");
        onUi(() -> {
            activity.findViewById(R.id.checkin_mute).performClick();
            assertEquals("오늘은 그만 묻기", latestMessage(true));
            assertEquals(View.GONE, activity.findViewById(R.id.checkin_quick_replies).getVisibility());
            assertLocalWithoutPlan();
        });
    }

    public void testClockDoneRecordsConfirmationAndNeverCreatesPlan() {
        useApp("com.google.android.deskclock", "시계");
        onUi(() -> {
            activity.findViewById(R.id.checkin_done).performClick();
            assertEquals("확인했어", latestMessage(true));
            assertEquals(View.GONE, activity.findViewById(R.id.checkin_quick_replies).getVisibility());
            assertLocalWithoutPlan();
        });
    }

    public void testTypedUnfinishedReplyUsesLocalDurationChoices() {
        useApp("com.sec.android.gallery3d", "갤러리");
        send("아직 좀 할 게 남은거같아");
        onUi(() -> {
            assertDurationChoices();
            assertEquals("choose_duration", state().stage);
            assertLocalWithoutPlan();
            activity.findViewById(R.id.checkin_mute).performClick();
            assertEquals("closed", state().stage);
        });
    }

    public void testGalleryLeisureDoesNotInventAPhotoGoal() {
        useApp("com.sec.android.gallery3d", "갤러리");
        send("그냥 보는 중이야");
        onUi(() -> {
            assertEquals("그냥 보는 중이야", latestMessage(true));
            assertDurationChoices();
            assertEquals("", state().goal);
            assertLocalWithoutPlan();
        });
    }

    public void testGalleryCasualStatementGetsNeutralLocalReplyWithoutInferringPhotoContents() {
        useApp("com.sec.android.gallery3d", "갤러리");
        send("사진이 많네");
        onUi(() -> {
            assertEquals("사진이 많네", latestMessage(true));
            assertTrue(latestMessage(false).contains("알 수 없어"));
            assertDurationChoices();
            assertLocalWithoutPlan();
        });
    }

    public void testClockCasualStatementGetsNeutralLocalReplyWithoutInferringAlarmSettings() {
        useApp("com.sec.android.app.clockpackage", "시계");
        send("시간이 벌써 이렇게 됐네");
        onUi(() -> {
            assertEquals("시간이 벌써 이렇게 됐네", latestMessage(true));
            assertTrue(latestMessage(false).contains("알 수 없어"));
            assertDurationChoices();
            assertLocalWithoutPlan();
        });
    }

    public void testTimeOnlyFollowUpFinishesWithoutCreatingOrReviewingAGoal() {
        useApp("com.sec.android.gallery3d", "갤러리");
        send("영상이 5분 남았어");
        onUi(() -> {
            activity.findViewById(R.id.checkin_done).performClick();
            UsageGoalConversationStore store = new UsageGoalConversationStore(activity.db);
            UsageGoalConversationStore.FollowUpSpec spec = store.pendingFollowUpSpec(friend, day);
            assertNotNull(spec);
            assertEquals(5, spec.minutes);
            activity.db.beginTransaction();
            try {
                long source = new UsageCheckInStore(activity.db).saveFollowUp(friend, pkg, day,
                        UsageCheckInText.extensionFollowUp(pkg, ""), spec.since + 1).message;
                store.markFollowUpSent(friend, day, source);
                activity.db.setTransactionSuccessful();
            } finally { activity.db.endTransaction(); }
            activity.refreshChat();
            assertEquals("extension_followup", state().stage);
            assertEquals("찾았어", replyText(R.id.checkin_done));
            assertEquals(View.GONE, activity.findViewById(R.id.checkin_more).getVisibility());
            assertTrue(activity.findViewById(R.id.checkin_mute).isShown());
            assertEquals(View.GONE, activity.findViewById(R.id.checkin_outcome_replies).getVisibility());
            activity.findViewById(R.id.checkin_done).performClick();
            assertEquals("찾았어", latestMessage(true));
            assertEquals(View.GONE, activity.findViewById(R.id.checkin_quick_replies).getVisibility());
            assertLocalWithoutPlan();
        });
    }

    public void testMoreProposeConfirmSavesVisiblePlanOnceWithoutAiConsent() {
        onUi(() -> activity.findViewById(R.id.checkin_more).performClick());
        send("강의 하나만 더 볼래");
        onUi(() -> {
            assertNull(new JourneyStore(activity.db).entry(friend, day));
            assertEquals(View.VISIBLE, activity.findViewById(R.id.checkin_goal_replies).getVisibility());
            View confirm = activity.findViewById(R.id.checkin_goal_confirm);
            confirm.performClick();
            confirm.performClick();
            JourneyStore.Entry plan = new JourneyStore(activity.db).entry(friend, day);
            assertNotNull(plan);
            assertEquals("강의 하나만 더 볼래", plan.action);
            assertEquals("planned", plan.outcome);
            assertEquals("강의 하나만 더 볼래",
                    new UsageGoalConversationStore(activity.db).pendingFollowUpText(friend, day));
            assertEquals(0, countRequests());
            assertEquals(0, service.calls);
            assertEquals(View.GONE, activity.findViewById(R.id.checkin_goal_replies).getVisibility());
        });
    }

    public void testDirectProposalSurvivesRecreationAndCancelDoesNotCreatePlan() throws Exception {
        send("강의 하나만 더 볼래");
        Instrumentation.ActivityMonitor monitor =
                getInstrumentation().addMonitor(MainActivity.class.getName(), null, false);
        try {
            onUi(() -> activity.recreate());
            MainActivity restored = (MainActivity) getInstrumentation().waitForMonitorWithTimeout(monitor, 5000);
            assertNotNull(restored);
            activity = restored;
            getInstrumentation().waitForIdleSync();
            onUi(() -> {
                assertEquals(View.VISIBLE, activity.findViewById(R.id.checkin_goal_replies).getVisibility());
                activity.findViewById(R.id.checkin_goal_cancel).performClick();
                assertNull(new JourneyStore(activity.db).entry(friend, day));
                assertEquals(0, service.calls);
                assertEquals(0, countRequests());
            });
        } finally { getInstrumentation().removeMonitor(monitor); }
    }

    public void testCasualQuestionAfterClosingCheckInUsesExistingAiPathAndNeverBecomesPlan() {
        onUi(() -> {
            activity.findViewById(R.id.checkin_done).performClick();
            injected.setConsent(true);
        });
        send("오늘 뭐 했어?");
        onUi(() -> {
            assertEquals(1, service.calls);
            assertEquals(1, countRequests());
            assertNull(new JourneyStore(activity.db).entry(friend, day));
            assertEquals(View.GONE, activity.findViewById(R.id.checkin_goal_replies).getVisibility());
        });
    }

    public void testWantingToStopUsesAiWithoutChangingReminderOrSendingUsageFacts() {
        useApp("com.google.android.youtube", "유튜브");
        onUi(() -> {
            ContentValues exactNotice = new ContentValues();
            exactNotice.put("content", UsageCheckInText.question(pkg));
            activity.db.update("messages", exactNotice, "id=(SELECT message FROM usage_checkins WHERE friend=? AND day=?)",
                    new String[]{"" + friend, day});
            activity.chat(friend, "유튜브");
            injected.setConsent(true);
            activity.findViewById(R.id.checkin_more).performClick();
        });
        String reply = "쇼츠만 넘기고 있어. 끄고 과제하고 싶어.";
        send(reply);
        onUi(() -> {
            assertEquals(1, service.calls);
            assertTrue(service.lastPrompt.contains("작은 행동 하나"));
            assertTrue(service.lastPrompt.endsWith(reply));
            assertFalse(service.lastPrompt.contains("35분"));
            assertFalse(service.lastPrompt.contains("com.google.android.youtube"));
            assertNull(new JourneyStore(activity.db).entry(friend, day));
            assertNull(new UsageGoalConversationStore(activity.db).pendingFollowUpSpec(friend,day));
        });
    }

    public void testDecliningProposedReminderDoesNotScheduleOrChangeBaseTime() {
        send("강의가 12분 남았어");
        onUi(() -> {
            assertNull(new UsageGoalConversationStore(activity.db).pendingFollowUpSpec(friend,day));
            assertEquals("아니, 괜찮아",replyText(R.id.checkin_more));
            activity.findViewById(R.id.checkin_more).performClick();
            assertEquals("closed",state().stage);
            assertNull(new UsageGoalConversationStore(activity.db).pendingFollowUpSpec(friend,day));
            assertEquals(30,UsageThresholdNotifications.configuredMinutes(activity,friend,pkg));
        });
    }

    public void testDisabledStaleQuickActionCannotCreateConversation() {
        onUi(() -> {
            View more = activity.findViewById(R.id.checkin_more);
        assertTrue(new UsageWatchPreferences(settings).remove(pkg));
            more.performClick();
            assertEquals(View.GONE, activity.findViewById(R.id.checkin_quick_replies).getVisibility());
            assertNull(new JourneyStore(activity.db).entry(friend, day));
            try (Cursor row = activity.db.rawQuery("SELECT COUNT(*) FROM usage_goal_conversations WHERE friend=?",
                    new String[]{"" + friend})) {
                assertTrue(row.moveToFirst()); assertEquals(0, row.getInt(0));
            }
            assertEquals(0, service.calls);
        });
    }

    public void testLocalRepliesWorkWithoutAiAndDoneRestoresNormalConfigurationGuard() {
        onUi(() -> {
            service.configured = false;
            activity.refreshChat();
            assertTrue(activity.findViewById(R.id.send_message).isEnabled());
            assertEquals(View.VISIBLE, activity.findViewById(R.id.checkin_quick_replies).getVisibility());
            activity.findViewById(R.id.checkin_done).performClick();
            assertFalse(activity.findViewById(R.id.send_message).isEnabled());
            assertNull(new JourneyStore(activity.db).entry(friend, day));
            assertEquals(0, service.calls);
            assertEquals(0, countRequests());
        });
    }

    public void testFollowUpUsesDistinctOutcomeButtonsAndOnlyExplicitClickReviewsPlan() {
        send("강의 하나만 더 볼래");
        onUi(() -> {
            activity.findViewById(R.id.checkin_goal_confirm).performClick();
            saveFollowUp();
            activity.refreshChat();
            assertEquals("planned", new JourneyStore(activity.db).entry(friend, day).outcome);
            assertEquals(View.GONE, activity.findViewById(R.id.checkin_quick_replies).getVisibility());
            assertEquals(View.VISIBLE, activity.findViewById(R.id.checkin_outcome_replies).getVisibility());
            View finished = activity.findViewById(R.id.checkin_finished);
            finished.performClick();
            finished.performClick();
            assertEquals("done", new JourneyStore(activity.db).entry(friend, day).outcome);
            assertEquals(View.GONE, activity.findViewById(R.id.checkin_outcome_replies).getVisibility());
            assertEquals(0, service.calls);
            assertEquals(0, countRequests());
        });
    }

    public void testNotYetHidesPromptKeepsPlanUnreviewedAndAllowsLaterManualCompletion() {
        send("강의 하나만 더 볼래");
        onUi(() -> {
            activity.findViewById(R.id.checkin_goal_confirm).performClick();
            saveFollowUp();
            activity.refreshChat();
            JourneyStore journey = new JourneyStore(activity.db);
            long plannedAt = journey.entry(friend, day).updatedAt;
            assertEquals(View.VISIBLE, activity.findViewById(R.id.checkin_outcome_replies).getVisibility());
            View notYet = activity.findViewById(R.id.checkin_not_yet);
            notYet.performClick();
            notYet.performClick();
            assertEquals("planned", journey.entry(friend, day).outcome);
            assertEquals(plannedAt, journey.entry(friend, day).updatedAt);
            assertEquals(View.GONE, activity.findViewById(R.id.checkin_outcome_replies).getVisibility());
            assertNull(new UsageGoalConversationStore(activity.db).pendingFollowUpText(friend, day));
            journey.review(friend, day, "done", "Finished later", System.currentTimeMillis());
            assertEquals("done", journey.entry(friend, day).outcome);
            assertEquals(0, service.calls);
            assertEquals(0, countRequests());
        });
    }

    private void saveFollowUp() {
        UsageGoalConversationStore store = new UsageGoalConversationStore(activity.db);
        activity.db.beginTransaction();
        try {
            long message = new UsageCheckInStore(activity.db).saveFollowUp(friend, pkg, day,
                    "정한 곳까지 마무리했어?", store.confirmedAt(friend, day) + 1).message;
            store.markFollowUpSent(friend, day, message);
            activity.db.setTransactionSuccessful();
        } finally { activity.db.endTransaction(); }
    }

    private void useApp(String appPackage, String name) {
        onUi(() -> {
            String target=getInstrumentation().getTargetContext().getPackageName();
            assertTrue("Never reuse real app packages in a personal database",
                    target.endsWith(".usageverify")||target.endsWith(".enhanceverify"));
            try (Cursor existing = activity.db.rawQuery("SELECT id FROM friends WHERE package=?",
                    new String[]{appPackage})) {
                assertFalse("App-specific UI fixtures require an isolated test database", existing.moveToFirst());
            }
            // Previous runs deliberately leave a daily receipt after deleting the test friend.
            activity.db.delete("usage_followups","package=? AND day=? AND friend IS NULL AND message IS NULL",
                    new String[]{appPackage,day});
            UsageWatchPreferences rules = new UsageWatchPreferences(settings);
            assertTrue(rules.remove(pkg));
            ContentValues values = new ContentValues();
            values.put("package", appPackage);
            activity.db.update("friends", values, "id=?", new String[]{"" + friend});
            activity.db.update("usage_checkins", values, "friend=? AND day=?", new String[]{"" + friend, day});
            pkg = appPackage;
            assertTrue(rules.put(new UsageWatchPreferences.Rule(friend, pkg, 30,
                    System.currentTimeMillis(), 0, 0, day, "watching")));
            ContentValues copy = new ContentValues();
            copy.put("content", UsageCheckInText.body(activity, pkg, name, day, 35 * 60_000L));
            activity.db.update("messages", copy, "id=(SELECT message FROM usage_checkins WHERE friend=? AND day=?)",
                    new String[]{"" + friend, day});
            activity.chat(friend, name);
        });
        getInstrumentation().waitForIdleSync();
    }

    private String replyText(int id) {
        return ((TextView) activity.findViewById(id)).getText().toString();
    }

    private UsageGoalConversationStore.State state() {
        return new UsageGoalConversationStore(activity.db).state(friend, day, 0);
    }

    private String latestMessage(boolean user) {
        try (Cursor row = activity.db.rawQuery("SELECT content FROM messages WHERE friend=? AND is_user=?"
                + " ORDER BY id DESC LIMIT 1", new String[]{"" + friend, user ? "1" : "0"})) {
            assertTrue(row.moveToFirst());
            return row.getString(0);
        }
    }

    private void assertDurationChoices() {
        assertTrue(activity.findViewById(R.id.checkin_quick_replies).isShown());
        assertEquals(View.GONE, activity.findViewById(R.id.checkin_done).getVisibility());
        assertEquals("답장하기", replyText(R.id.checkin_more));
        assertEquals("오늘은 그만 묻기", replyText(R.id.checkin_mute));
        assertEquals(View.GONE, activity.findViewById(R.id.checkin_leisure).getVisibility());
        assertEquals(View.GONE, activity.findViewById(R.id.checkin_goal_replies).getVisibility());
    }

    private void assertLocalWithoutPlan() {
        assertNull(new JourneyStore(activity.db).entry(friend, day));
        assertEquals(0, service.calls);
        assertEquals(0, countRequests());
        assertTrue(activity.consentDialog == null || !activity.consentDialog.isShowing());
    }

    private void showKeyboard() throws Exception {
        if (android.os.Build.VERSION.SDK_INT < 30) return;
        CountDownLatch shown = new CountDownLatch(1);
        View decor = activity.getWindow().getDecorView();
        android.view.ViewTreeObserver.OnGlobalLayoutListener listener = () -> {
            android.view.WindowInsets insets = decor.getRootWindowInsets();
            if (insets != null && insets.isVisible(android.view.WindowInsets.Type.ime())) shown.countDown();
        };
        onUi(() -> {
            decor.getViewTreeObserver().addOnGlobalLayoutListener(listener);
            activity.findViewById(R.id.message_input).requestFocus();
            activity.getWindow().getInsetsController().show(android.view.WindowInsets.Type.ime());
        });
        try { assertTrue("Keyboard must be visible for compact reply checks", shown.await(5, TimeUnit.SECONDS)); }
        finally { onUi(() -> decor.getViewTreeObserver().removeOnGlobalLayoutListener(listener)); }
    }

    private void captureReplies(String name) throws Exception {
        EnhancementCapture.captureDisplay(getInstrumentation(), activity.getWindow(), name, "usage-conversation-qa");
        onUi(() -> {
            Rect panel = new Rect(), editor = new Rect(), viewport = new Rect();
            View quick = activity.findViewById(R.id.checkin_quick_replies);
            assertTrue(quick.getGlobalVisibleRect(panel));
            assertEquals("Reply panel must remain completely visible", quick.getHeight(), panel.height());
            assertTrue(activity.findViewById(R.id.message_input).getGlobalVisibleRect(editor));
            assertTrue(activity.findViewById(R.id.chat_scroll).getGlobalVisibleRect(viewport));
            assertTrue("Replies stay above the composer", panel.bottom <= editor.top);
            assertTrue("Conversation retains room above the keyboard", viewport.height() >= activity.dp(96));
            Rect previous = null;
            for (int id : new int[]{R.id.checkin_done, R.id.checkin_more, R.id.checkin_leisure, R.id.checkin_mute}) {
                TextView reply = activity.findViewById(id);
                if (!reply.isShown()) continue;
                Rect bounds = new Rect();
                assertTrue(reply.getGlobalVisibleRect(bounds));
                assertEquals(reply.getHeight(), bounds.height());
                assertEquals(reply.getWidth(), bounds.width());
                assertTrue("Touch targets stay at least 48dp tall", reply.getHeight() >= activity.dp(48));
                assertTrue("Reply text must not be clipped", reply.getLayout().getHeight()
                        <= reply.getHeight() - reply.getCompoundPaddingTop() - reply.getCompoundPaddingBottom());
                if (previous != null) assertFalse("Reply choices must not overlap", Rect.intersects(previous, bounds));
                previous = bounds;
            }
        });
    }

    private void send(String text) {
        onUi(() -> {
            ((EditText) activity.findViewById(R.id.message_input)).setText(text);
            activity.findViewById(R.id.send_message).performClick();
        });
        getInstrumentation().waitForIdleSync();
    }

    private int countRequests() {
        try (Cursor row = activity.db.rawQuery("SELECT COUNT(*) FROM chat_requests WHERE friend=?",
                new String[]{"" + friend})) {
            assertTrue(row.moveToFirst()); return row.getInt(0);
        }
    }

    private void onUi(Runnable action) {
        Throwable[] failure = new Throwable[1];
        getInstrumentation().runOnMainSync(() -> {
            try { action.run(); } catch (Throwable error) { failure[0] = error; }
        });
        if (failure[0] != null) throw new AssertionError("UI action failed", failure[0]);
    }
}
