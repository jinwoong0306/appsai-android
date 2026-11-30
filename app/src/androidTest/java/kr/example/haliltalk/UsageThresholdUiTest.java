package kr.example.haliltalk;

import android.app.Instrumentation;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.widget.NumberPicker;
import android.widget.Spinner;
import android.widget.TextView;
import android.view.View;
import java.util.ArrayList;
import java.util.List;
import kr.example.haliltalk.auth.AccountSession;
import kr.example.haliltalk.data.FriendsDatabase;

/** Optional friend onboarding and per-friend time editing on the isolated test app. */
public final class UsageThresholdUiTest extends GuestActivityTestCase {
    private Context context;
    private FriendsDatabase helper;
    private MainActivity main;
    private UsageThresholdActivity screen;
    private final List<Long> ownedFriends = new ArrayList<>();
    private final List<String> ownedPackages = new ArrayList<>();

    @Override protected void setUp() throws Exception {
        super.setUp();
        context = getInstrumentation().getTargetContext();
        assertTrue("Run UI fixtures only in an isolated verification app",
                context.getPackageName().endsWith(".usageverify")
                        || context.getPackageName().endsWith(".enhanceverify"));
        helper = new FriendsDatabase(context);
    }

    @Override protected void tearDown() throws Exception {
        try {
            getInstrumentation().runOnMainSync(() -> {
                if (screen != null) screen.finish();
                if (main != null) main.finish();
            });
            getInstrumentation().waitForIdleSync();
            for (int i = 0; i < ownedFriends.size(); i++) {
                long friend = ownedFriends.get(i);
                UsageThresholdNotifications.disable(context, friend, ownedPackages.get(i));
                helper.getWritableDatabase().delete("messages", "friend=?", new String[]{"" + friend});
                helper.getWritableDatabase().delete("friends", "id=?", new String[]{"" + friend});
            }
            helper.close();
        } finally { super.tearDown(); }
    }

    private long friend(String pkg, String name) {
        ContentValues values = new ContentValues();
        values.put("package", pkg); values.put("name", name); values.put("personality", "다정한 친구");
        long friend = helper.getWritableDatabase().insertOrThrow("friends", null, values);
        ownedFriends.add(friend); ownedPackages.add(pkg);
        return friend;
    }

    private void open(long friend, boolean onboarding) throws Exception {
        screen = (UsageThresholdActivity)getInstrumentation().startActivitySync(
                new Intent(context, UsageThresholdActivity.class)
                        .putExtra("friend_id", friend).putExtra(UsageThresholdActivity.ONBOARDING, onboarding)
                        .putExtra(UsageThresholdActivity.ACCOUNT, AccountSession.databaseName(context))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        getInstrumentation().waitForIdleSync();
        awaitWindowFocus(screen.getWindow());
    }

    private NumberPicker hours() { return screen.findViewById(R.id.usage_hours); }
    private NumberPicker minutes() { return screen.findViewById(R.id.usage_minutes); }

    public void testUsageInfoOpensGuideAndLeavesEditorClosed() throws Exception {
        long id = friend("qa.usage.info", "안내 확인 친구");
        open(id, false);
        getInstrumentation().runOnMainSync(() -> {
            assertFalse(minutes().isShown());
            assertEquals("시간 정하기", ((TextView)screen.findViewById(R.id.usage_edit)).getText());
            assertTrue(screen.findViewById(R.id.usage_help).performClick());
        });
        HelpGuide guide = (HelpGuide)screen.getFragmentManager().findFragmentByTag(HelpGuide.TAG);
        assertNotNull("The info button must open the existing guide", guide);
        awaitWindowFocus(guide.getDialog().getWindow());
        getInstrumentation().runOnMainSync(() -> {
            android.app.Dialog dialog = guide.getDialog();
            assertEquals("사용 시간 안내", ((TextView)dialog.findViewById(R.id.help_title)).getText());
            assertTrue(dialog.findViewById(R.id.help_usage_body).isShown());
            assertFalse(dialog.findViewById(R.id.help_questions).isShown());
        });
        EnhancementCapture.captureDisplay(getInstrumentation(), guide.getDialog().getWindow(),
                "time-help", "usage-time-ui");
        getInstrumentation().runOnMainSync(() -> guide.getDialog().findViewById(R.id.help_close).performClick());
        awaitWindowFocus(screen.getWindow());
        getInstrumentation().runOnMainSync(() -> assertFalse(minutes().isShown()));
    }

    public void testUnverifiableYesterdayShowsNoClaimButton() throws Exception {
        long id = friend("qa.unverifiable.reward", "보상 검증 친구");
        java.time.LocalDate yesterday = java.time.LocalDate.now().minusDays(1);
        kr.example.haliltalk.data.UsageRewardStore rewards =
                new kr.example.haliltalk.data.UsageRewardStore(helper.getWritableDatabase());
        rewards.setTomorrow(id, "qa.unverifiable.reward", yesterday.minusDays(1),
                java.time.ZoneId.systemDefault().getId(), 30);
        rewards.markGap("qa.unverifiable.reward", yesterday);
        open(id,false);
        TextView status = screen.findViewById(R.id.usage_reward_status);
        long until = android.os.SystemClock.uptimeMillis()+5000;
        while (context.getString(R.string.usage_reward_checking).contentEquals(status.getText())
                && android.os.SystemClock.uptimeMillis()<until) {
            android.os.SystemClock.sleep(50);
            getInstrumentation().waitForIdleSync();
        }
        getInstrumentation().runOnMainSync(() -> {
            assertEquals(context.getString(R.string.usage_reward_unknown),status.getText().toString());
            assertEquals(View.GONE, screen.findViewById(R.id.usage_reward_claim).getVisibility());
        });
        EnhancementCapture.captureDisplay(getInstrumentation(), screen.getWindow(),
                "yesterday-unknown", "usage-reward-ui");
    }

    private void recreatePicker() throws Exception {
        Instrumentation.ActivityMonitor restored = getInstrumentation().addMonitor(
                UsageThresholdActivity.class.getName(), null, false);
        try {
            getInstrumentation().runOnMainSync(screen::recreate);
            screen = (UsageThresholdActivity)getInstrumentation().waitForMonitorWithTimeout(restored, 5000);
            assertNotNull("Time picker must survive recreation", screen);
            getInstrumentation().waitForIdleSync();
            awaitWindowFocus(screen.getWindow());
        } finally { getInstrumentation().removeMonitor(restored); }
    }

    public void testNewFriendPromptSkipKeepsChatAndDoesNotRepeat() throws Exception {
        String pkg = context.getPackageName();
        try (Cursor rows = helper.getReadableDatabase().rawQuery(
                "SELECT id FROM friends WHERE package=?", new String[]{pkg})) {
            assertFalse("Installed app fixture must not already be a friend", rows.moveToFirst());
        }
        main = (MainActivity)getInstrumentation().startActivitySync(
                new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        awaitWindowFocus(main.getWindow());
        Instrumentation.ActivityMonitor prompt = getInstrumentation().addMonitor(
                UsageThresholdActivity.class.getName(), null, false);
        int enabledBefore = UsageThresholdNotifications.enabledRuleCount(context);
        long[] created = {0};
        try {
            getInstrumentation().runOnMainSync(() -> {
                main.choose(pkg, "앱사이");
                ((android.widget.EditText)main.findViewById(R.id.friend_name)).setText("알림 UI 친구");
                main.createFriend();
                created[0] = main.friendId;
                ownedFriends.add(created[0]); ownedPackages.add(pkg);
            });
            screen = (UsageThresholdActivity)getInstrumentation().waitForMonitorWithTimeout(prompt, 5000);
            assertNotNull("Normal friend creation must offer a time picker", screen);
            getInstrumentation().waitForIdleSync();
            awaitWindowFocus(screen.getWindow());
            String appLabel = context.getPackageManager().getApplicationLabel(context.getApplicationInfo()).toString();
            getInstrumentation().runOnMainSync(() -> {
                assertEquals(context.getString(R.string.usage_onboarding_question, appLabel),
                        ((TextView)screen.findViewById(R.id.usage_question)).getText().toString());
                assertEquals(View.GONE, screen.findViewById(R.id.usage_friend).getVisibility());
                assertEquals(0, hours().getValue()); assertEquals(30, minutes().getValue());
                assertEquals("30분으로 설정", ((TextView)screen.findViewById(R.id.usage_enable)).getText().toString());
                assertEquals("나중에", ((TextView)screen.findViewById(R.id.usage_later)).getText().toString());
            });
            EnhancementCapture.captureDisplay(getInstrumentation(), screen.getWindow(),
                    "friend-time-default", "usage-time-ui");
            getInstrumentation().runOnMainSync(() -> screen.findViewById(R.id.usage_later).performClick());
            getInstrumentation().waitForIdleSync();
            awaitWindowFocus(main.getWindow());
            assertEquals(0, UsageThresholdNotifications.configuredMinutes(context, created[0], pkg));
            assertEquals("Skipping leaves existing rules alone", enabledBefore,
                    UsageThresholdNotifications.enabledRuleCount(context));
            getInstrumentation().runOnMainSync(() -> {
                assertNotNull(main.findViewById(R.id.message_input));
                assertEquals((int)created[0], main.friendId);
                main.home();
                main.choose(pkg, "앱사이");
                assertEquals((int)created[0], main.friendId);
                assertNotNull(main.findViewById(R.id.message_input));
            });
            getInstrumentation().waitForIdleSync();
            assertEquals("Opening an existing friend must not repeat onboarding", 1, prompt.getHits());
            awaitWindowFocus(main.getWindow());
        } finally { getInstrumentation().removeMonitor(prompt); }
    }

    public void testZeroIsRejectedAndDraftSurvivesRecreationAndPermissionReturn() throws Exception {
        String pkg = "qa.time.ui." + System.nanoTime();
        long friend = friend(pkg, "시간 보존 친구");
        open(friend, true);
        getInstrumentation().runOnMainSync(() -> {
            assertEquals(0, hours().getMinValue()); assertEquals(23, hours().getMaxValue());
            assertEquals(0, minutes().getMinValue()); assertEquals(59, minutes().getMaxValue());
            hours().setValue(0); minutes().setValue(0);
            screen.findViewById(R.id.usage_enable).performClick();
            assertEquals(View.VISIBLE, screen.findViewById(R.id.usage_time_error).getVisibility());
            assertEquals(context.getString(R.string.usage_time_zero),
                    ((TextView)screen.findViewById(R.id.usage_time_error)).getText().toString());
            assertEquals("Zero must never be coerced", 0, minutes().getValue());
            hours().setValue(2); minutes().setValue(7);
        });
        assertEquals(0, UsageThresholdNotifications.configuredMinutes(context, friend, pkg));
        recreatePicker();
        getInstrumentation().runOnMainSync(() -> {
            assertEquals(2, hours().getValue()); assertEquals(7, minutes().getValue());
            screen.onRequestPermissionsResult(706, new String[0], new int[0]);
            assertEquals(2, hours().getValue()); assertEquals(7, minutes().getValue());
            assertEquals(friend, ((Number)screen.getIntent().getExtras().get("friend_id")).longValue());
        });
        assertEquals("Permission return never enables an unconfirmed draft", 0,
                UsageThresholdNotifications.configuredMinutes(context, friend, pkg));
        EnhancementCapture.captureDisplay(getInstrumentation(), screen.getWindow(),
                "friend-time-restored", "usage-time-ui");
    }

    public void testSettingsShowTodaysExtraTimeThenMuteWithoutChangingTheDailyWheel() throws Exception {
        String pkg="qa.time.extension."+System.nanoTime(), day=java.time.LocalDate.now().toString();
        long id=friend(pkg,"시간 연장 친구"),now=System.currentTimeMillis();
        UsageThresholdNotifications.enable(context,id,pkg,1);
        android.database.sqlite.SQLiteDatabase db=helper.getWritableDatabase();
        long msg=new kr.example.haliltalk.data.UsageCheckInStore(db).save(id,pkg,day,"더 쓸 거야?",now).message;
        assertTrue(UsageThresholdNotifications.preferences(context).edit().putBoolean(
                UsageThresholdNotifications.receipt(day,pkg),true).commit());
        kr.example.haliltalk.data.UsageGoalConversationStore chat=new kr.example.haliltalk.data.UsageGoalConversationStore(db);
        assertTrue(chat.reply((int)id,day,msg,"아직 좀 할게 남은거같아",now+1,true));
        assertTrue(chat.reply((int)id,day,msg,"5분 더",now+2,true));
        open(id,false);
        assertTrue(((TextView)screen.findViewById(R.id.usage_status)).getText().toString()
                .contains(context.getString(R.string.usage_today_extra,5)));
        assertEquals(1,minutes().getValue());
        getInstrumentation().runOnMainSync(screen::finish);
        getInstrumentation().waitForIdleSync();
        assertTrue(chat.reply((int)id,day,msg,"오늘은 그만 묻기",now+3,true));
        open(id,false);
        assertTrue(((TextView)screen.findViewById(R.id.usage_status)).getText().toString()
                .contains(context.getString(R.string.usage_today_quiet)));
        assertEquals(1,minutes().getValue());
    }

    public void testSettingsPreselectEachFriendAndSaveOneMinuteWithoutChangingTheOther() throws Exception {
        assertTrue("Grant notification permission for this instrumented save test",
                UsageThresholdNotifications.notificationsEnabled(context));
        assertTrue("Grant usage access for this instrumented save test",
                UsageThresholdNotifications.hasUsageAccess(context));
        String firstPkg = "qa.time.first." + System.nanoTime();
        String secondPkg = "qa.time.second." + System.nanoTime();
        long first = friend(firstPkg, "UI 시간 첫 친구");
        long second = friend(secondPkg, "UI 시간 둘째 친구");
        UsageThresholdNotifications.enable(context, first, firstPkg, 67);
        UsageThresholdNotifications.enable(context, second, secondPkg, 121);
        open(second, false);
        getInstrumentation().runOnMainSync(() -> {
            assertEquals("UI 시간 둘째 친구", ((Spinner)screen.findViewById(R.id.usage_friend)).getSelectedItem());
            assertEquals("2시간 1분", ((TextView)screen.findViewById(R.id.usage_saved_time)).getText());
            assertEquals("시간 바꾸기", ((TextView)screen.findViewById(R.id.usage_edit)).getText());
            assertFalse(minutes().isShown());
            assertTrue(screen.findViewById(R.id.usage_edit).performClick());
            assertTrue(minutes().isShown());
            assertEquals(2, hours().getValue()); assertEquals(1, minutes().getValue());
            hours().setValue(0); minutes().setValue(1);
            assertEquals(0, hours().getValue()); assertEquals(1, minutes().getValue());
            screen.findViewById(R.id.usage_enable).performClick();
            assertNotNull(screen.confirmation);
            assertEquals("UI 시간 둘째 친구 · 하루 1분",
                    ((TextView)screen.confirmation.findViewById(android.R.id.message)).getText().toString());
            assertEquals("A new value is not saved before confirmation", 121,
                    UsageThresholdNotifications.configuredMinutes(context, second, secondPkg));
            screen.confirmation.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick();
        });
        // AlertDialog posts its positive listener to the main queue after performClick returns.
        getInstrumentation().waitForIdleSync();
        getInstrumentation().runOnMainSync(() ->
                assertFalse("The confirmation callback must finish before reading the saved rule",
                        screen.confirmation.isShowing()));
        assertEquals(1, UsageThresholdNotifications.configuredMinutes(context, second, secondPkg));
        assertEquals(67, UsageThresholdNotifications.configuredMinutes(context, first, firstPkg));
        getInstrumentation().runOnMainSync(() -> {
            assertFalse(minutes().isShown());
            assertEquals("1분", ((TextView)screen.findViewById(R.id.usage_saved_time)).getText());
            Spinner picker = screen.findViewById(R.id.usage_friend);
            for (int index = 0; index < picker.getCount(); index++) {
                if ("UI 시간 첫 친구".equals(picker.getItemAtPosition(index))) picker.setSelection(index);
            }
        });
        getInstrumentation().waitForIdleSync();
        getInstrumentation().runOnMainSync(() -> {
            assertEquals(1, hours().getValue()); assertEquals(7, minutes().getValue());
        });
        recreatePicker();
        getInstrumentation().runOnMainSync(() -> {
            assertEquals("UI 시간 첫 친구", ((Spinner)screen.findViewById(R.id.usage_friend)).getSelectedItem());
            assertEquals(1, hours().getValue()); assertEquals(7, minutes().getValue());
        });
        EnhancementCapture.captureDisplay(getInstrumentation(), screen.getWindow(),
                "settings-time-saved", "usage-time-ui");
    }

    public void testChangedSessionCannotSaveThePendingFriendTime() throws Exception {
        String pkg = "qa.time.session." + System.nanoTime();
        long friend = friend(pkg, "세션 확인 친구");
        open(friend, true);
        getInstrumentation().runOnMainSync(() -> {
            hours().setValue(1); minutes().setValue(1);
            AccountSession.beforeTransition(context);
            screen.findViewById(R.id.usage_enable).performClick();
        });
        assertEquals(0, UsageThresholdNotifications.configuredMinutes(context, friend, pkg));
    }
}
