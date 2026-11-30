package kr.example.haliltalk;

import android.Manifest;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.NumberPicker;
import android.widget.Spinner;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.time.LocalDate;
import java.time.ZoneId;
import kr.example.haliltalk.data.UsageRewardStore;
import kr.example.haliltalk.auth.AccountSession;
import kr.example.haliltalk.data.FriendsDatabase;
import kr.example.haliltalk.data.UsageGoalConversationStore;

/** A newly created friend stays usable even when its optional alert is skipped. */
public final class UsageThresholdActivity extends FeatureActivity {
    static final String ONBOARDING = "usage_onboarding";
    static final String ACCOUNT = "usage_account";
    static final String REWARDS = "usage_rewards";
    private final List<Long> friends = new ArrayList<>();
    private final List<String> packages = new ArrayList<>(), names = new ArrayList<>();
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private Spinner app;
    private NumberPicker hours, minutes;
    private android.widget.CheckBox askAgain;
    private SharedPreferences settings;
    private String account;
    private long generation, selectedFriend;
    private boolean onboarding, editing, ready, permissionRequested;
    private int rewardRequest;
    AlertDialog confirmation;
    private final SharedPreferences.OnSharedPreferenceChangeListener changed =
            (preferences, key) -> runOnUiThread(() -> { if (ready && validSession()) render(); });

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        account = state == null ? getIntent().getStringExtra(ACCOUNT) : state.getString(ACCOUNT);
        if (account == null) account = AccountSession.databaseName(this);
        generation = state == null || state.getInt("usage_process") != android.os.Process.myPid()
                ? AccountSession.generation() : state.getLong("usage_generation");
        if (!validSession()) { finish(); return; }
        onboarding = getIntent().getBooleanExtra(ONBOARDING, false);
        settings = UsageThresholdNotifications.preferences(this);
        setContentView(R.layout.screen_usage_threshold);
        findViewById(R.id.usage_back).setOnClickListener(v -> finish());
        findViewById(R.id.usage_help).setOnClickListener(v -> HelpGuide.show(this,"usage"));
        findViewById(R.id.usage_edit).setOnClickListener(v -> {
            loadSelectedTime();
            editing = true;
            render();
        });
        findViewById(R.id.usage_cancel_edit).setOnClickListener(v -> {
            editing = false;
            loadSelectedTime();
            clearTimeError();
            render();
        });
        findViewById(R.id.usage_later).setOnClickListener(v -> finish());
        app = findViewById(R.id.usage_friend);
        hours = findViewById(R.id.usage_hours);
        minutes = findViewById(R.id.usage_minutes);
        askAgain = findViewById(R.id.usage_ask_again);
        hours.setMinValue(0);
        hours.setMaxValue(UsageThresholdNotifications.MAX_MINUTES / 60);
        hours.setWrapSelectorWheel(false);
        minutes.setMinValue(0);
        minutes.setMaxValue(59);
        minutes.setWrapSelectorWheel(true);
        hours.setDescendantFocusability(NumberPicker.FOCUS_BLOCK_DESCENDANTS);
        minutes.setDescendantFocusability(NumberPicker.FOCUS_BLOCK_DESCENDANTS);
        try (FriendsDatabase helper = new FriendsDatabase(this);
                Cursor rows = helper.getReadableDatabase().rawQuery(
                        "SELECT id,package,name FROM friends ORDER BY name,id", null)) {
            while (rows.moveToNext()) {
                friends.add(rows.getLong(0)); packages.add(rows.getString(1)); names.add(rows.getString(2));
            }
        }
        long requested = state == null ? getIntent().getLongExtra("friend_id", 0)
                : state.getLong("usage_friend_id");
        if (requested == 0 && getIntent().getBooleanExtra(REWARDS, false)) {
            for (int i = 0; i < friends.size(); i++) {
                if (UsageThresholdNotifications.configuredMinutes(this, friends.get(i), packages.get(i)) > 0) {
                    requested = friends.get(i);
                    break;
                }
            }
        }
        int position = friends.indexOf(requested);
        if (onboarding && position < 0) { finish(); return; }
        app.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, names));
        if (position >= 0) app.setSelection(position);
        selectedFriend = friends.isEmpty() ? 0 : friends.get(Math.max(0, position));
        loadSelectedTime();
        if (state != null) {
            editing = state.getBoolean("usage_editing");
            hours.setValue(state.getInt("usage_hours"));
            minutes.setValue(state.getInt("usage_minutes"));
            askAgain.setChecked(state.getBoolean("usage_ask_again_draft"));
            permissionRequested = state.getBoolean("usage_permission_requested");
        }
        app.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int index, long id) {
                if (friends.get(index) != selectedFriend) {
                    selectedFriend = friends.get(index);
                    editing = false;
                    loadSelectedTime();
                    findViewById(R.id.usage_time_error).setVisibility(View.GONE);
                }
                render();
                loadReward(false);
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        hours.setOnValueChangedListener((picker, oldValue, newValue) -> clearTimeError());
        minutes.setOnValueChangedListener((picker, oldValue, newValue) -> clearTimeError());
        findViewById(R.id.usage_permission).setOnClickListener(v -> openPermission());
        findViewById(R.id.usage_enable).setOnClickListener(v -> confirmEnable());
        findViewById(R.id.usage_disable).setOnClickListener(v -> {
            int index = app.getSelectedItemPosition();
            if (validSelection(index)) {
                UsageThresholdNotifications.disable(this, friends.get(index), packages.get(index));
                render();
            }
        });
        findViewById(R.id.usage_check).setOnClickListener(v -> check());
        findViewById(R.id.usage_reward_claim).setOnClickListener(v -> loadReward(true));
        if (getIntent().getBooleanExtra(REWARDS, false)) {
            View card = findViewById(R.id.usage_reward_card);
            card.post(() -> card.requestRectangleOnScreen(
                    new android.graphics.Rect(0,0,card.getWidth(),card.getHeight()), true));
        }
        findViewById(R.id.usage_open_app).setOnClickListener(v -> {
            int index = app.getSelectedItemPosition();
            if (!validSelection(index)) return;
            Intent launch = getPackageManager().getLaunchIntentForPackage(packages.get(index));
            if (launch != null) startActivity(launch);
            else new AlertDialog.Builder(this).setMessage(R.string.usage_app_unavailable)
                    .setPositiveButton(android.R.string.ok, null).show();
        });
        ready = true;
        render();
    }

    private boolean validSession() {
        return AccountSession.isEntered(this) && !AccountSession.isAuthenticating()
                && account.equals(AccountSession.databaseName(this))
                && generation == AccountSession.generation();
    }

    private boolean validSelection(int index) {
        return validSession() && index >= 0 && index < friends.size();
    }

    private void loadSelectedTime() {
        int index = friends.indexOf(selectedFriend);
        int saved = index < 0 ? 0 : UsageThresholdNotifications.configuredMinutes(
                this, selectedFriend, packages.get(index));
        int value = saved > 0 ? saved : UsageThresholdNotifications.DEFAULT_MINUTES;
        hours.setValue(value / 60);
        minutes.setValue(value % 60);
        askAgain.setChecked(index >= 0 && UsageThresholdNotifications.asksAgain(
                this, selectedFriend, packages.get(index)));
    }

    private void clearTimeError() {
        findViewById(R.id.usage_time_error).setVisibility(View.GONE);
        updateSaveLabel();
    }

    private void updateSaveLabel() {
        TextView save=findViewById(R.id.usage_enable);
        int h=hours.getValue(),m=minutes.getValue();
        if (!onboarding) save.setText(R.string.usage_save_time);
        else if (h==0 && m==0) save.setText(R.string.usage_set_time);
        else if (h==0) save.setText(getString(R.string.usage_set_minutes,m));
        else if (m==0) save.setText(getString(R.string.usage_set_hours,h));
        else save.setText(getString(R.string.usage_set_hours_minutes,h,m));
    }

    private void openPermission() {
        if (!validSession()) { finish(); return; }
        permissionRequested = true;
        if (!UsageThresholdNotifications.notificationsEnabled(this)) {
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 706);
            } else {
                startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
            }
        } else if (!UsageThresholdNotifications.hasUsageAccess(this)) {
            startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
                    .setData(Uri.parse("package:" + getPackageName())));
        }
    }

    private void confirmEnable() {
        int selected = app.getSelectedItemPosition();
        if (!validSelection(selected)) return;
        int value = hours.getValue() * 60 + minutes.getValue();
        boolean followUp = askAgain.isChecked();
        TextView error = findViewById(R.id.usage_time_error);
        if (value < UsageThresholdNotifications.MIN_MINUTES) {
            error.setText(R.string.usage_time_zero);
            error.setVisibility(View.VISIBLE);
            return;
        }
        if (!UsageThresholdNotifications.notificationsEnabled(this)
                || !UsageThresholdNotifications.hasUsageAccess(this)) {
            permissionRequested = true;
            error.setText(R.string.usage_permission_needed);
            error.setVisibility(View.VISIBLE);
            render();
            return;
        }
        if (onboarding) {
            saveTime(selected, value, followUp);
        } else {
            confirmation = new AlertDialog.Builder(this).setTitle(R.string.usage_save_time)
                    .setMessage(getString(R.string.usage_confirm, names.get(selected),
                            formatTime(value)))
                    .setNegativeButton(R.string.cancel_action, null)
                    .setPositiveButton(R.string.usage_set_time,
                            (dialog, which) -> saveTime(selected, value, followUp)).show();
        }
    }

    private void saveTime(int selected, int value, boolean followUp) {
        if (!validSelection(selected)) { finish(); return; }
        try {
            UsageThresholdNotifications.enable(this, friends.get(selected), packages.get(selected), value);
            UsageThresholdNotifications.setAskAgain(this, friends.get(selected), packages.get(selected), followUp);
            if (onboarding) finish();
            else { editing = false; render(); loadReward(false); }
        } catch (SecurityException | IllegalStateException | IllegalArgumentException error) {
            new AlertDialog.Builder(this).setMessage(R.string.usage_enable_failed)
                    .setPositiveButton(android.R.string.ok, null).show();
        }
    }

    private void check() {
        worker.execute(() -> {
            UsageThresholdNotifications.check(this, account);
            runOnUiThread(() -> { if (!isFinishing() && !isDestroyed() && validSession()) render(); });
        });
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putString(ACCOUNT, account);
        state.putLong("usage_generation", generation);
        state.putInt("usage_process", android.os.Process.myPid());
        if (ready) {
            state.putBoolean("usage_editing", editing);
            state.putLong("usage_friend_id", selectedFriend);
            state.putInt("usage_hours", hours.getValue());
            state.putInt("usage_minutes", minutes.getValue());
            state.putBoolean("usage_ask_again_draft", askAgain.isChecked());
            state.putBoolean("usage_permission_requested", permissionRequested);
        }
        super.onSaveInstanceState(state);
    }

    @Override protected void onResume() {
        super.onResume();
        if (!ready || !validSession()) { finish(); return; }
        settings.registerOnSharedPreferenceChangeListener(changed);
        UsageThresholdNotifications.reschedule(this);
        render();
        loadReward(false);
    }

    @Override protected void onPause() {
        if (settings != null) settings.unregisterOnSharedPreferenceChangeListener(changed);
        super.onPause();
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request == 706 && ready && validSession()) render();
    }

    @Override protected void onDestroy() {
        if (confirmation != null) confirmation.dismiss();
        worker.shutdownNow();
        super.onDestroy();
    }

    private void render() {
        int index = app.getSelectedItemPosition();
        boolean selected = validSelection(index);
        String pkg = selected ? packages.get(index) : "";
        long friend = selected ? friends.get(index) : 0;
        int saved = selected ? UsageThresholdNotifications.configuredMinutes(this, friend, pkg) : 0;
        boolean enabled = saved > 0;
        boolean notifications = UsageThresholdNotifications.notificationsEnabled(this);
        boolean usage = UsageThresholdNotifications.hasUsageAccess(this);
        findViewById(R.id.usage_enable).setEnabled(selected);
        askAgain.setEnabled(selected);
        updateSaveLabel();
        findViewById(R.id.usage_disable).setEnabled(enabled);
        findViewById(R.id.usage_check).setEnabled(enabled && notifications && usage);
        findViewById(R.id.usage_open_app).setEnabled(selected);
        TextView permission = findViewById(R.id.usage_permission);
        permission.setText(!notifications ? R.string.delay_allow_notifications : R.string.delay_allow_usage);
        permission.setVisibility((!notifications || !usage)
                && (!onboarding || permissionRequested) ? View.VISIBLE : View.GONE);
        findViewById(R.id.usage_empty).setVisibility(friends.isEmpty() ? View.VISIBLE : View.GONE);
        findViewById(R.id.usage_later).setVisibility(onboarding ? View.VISIBLE : View.GONE);
        findViewById(R.id.usage_settings_details).setVisibility(!onboarding && selected && !editing ? View.VISIBLE : View.GONE);
        findViewById(R.id.usage_reward_card).setVisibility(!onboarding && selected && !editing ? View.VISIBLE : View.GONE);
        findViewById(R.id.usage_friend_label).setVisibility(onboarding ? View.GONE : View.VISIBLE);
        app.setVisibility(onboarding ? View.GONE : View.VISIBLE);
        TextView summary = findViewById(R.id.usage_saved_time);
        summary.setText(enabled ? formatTime(saved) : getString(R.string.usage_time_unset));
        summary.setVisibility(!onboarding && selected ? View.VISIBLE : View.GONE);
        TextView edit = findViewById(R.id.usage_edit);
        edit.setText(enabled ? R.string.usage_edit_existing : R.string.usage_edit_new);
        edit.setVisibility(!onboarding && selected && !editing ? View.VISIBLE : View.GONE);
        findViewById(R.id.usage_editor).setVisibility(onboarding || editing ? View.VISIBLE : View.GONE);
        findViewById(R.id.usage_cancel_edit).setVisibility(editing ? View.VISIBLE : View.GONE);
        TextView question = findViewById(R.id.usage_question);
        question.setVisibility(onboarding ? View.VISIBLE : View.GONE);
        if (onboarding && selected) {
            String label = names.get(index);
            try {
                label = getPackageManager().getApplicationLabel(
                        getPackageManager().getApplicationInfo(pkg, 0)).toString();
            } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {
                // An app removed after friend creation retains its friend name.
            }
            question.setText(getString(R.string.usage_onboarding_question, label));
        }
        String status = getString(!enabled ? R.string.usage_off : !notifications || !usage
                ? R.string.usage_permission_paused : R.string.usage_watching);
        if (enabled && notifications && usage && !onboarding
                && UsageThresholdNotifications.alreadyNotifiedToday(this, friend, pkg))
            status = todayStatus((int)friend);
        long used = selected ? UsageThresholdNotifications.lastUsedMillis(this, friend, pkg) : 0;
        String amount = used < 0 ? getString(R.string.usage_unknown)
                : getString(R.string.usage_seconds, used / 1000);
        ((TextView)findViewById(R.id.usage_status)).setText(
                getString(R.string.usage_status_body, status, amount));
    }

    private String formatTime(int value) {
        int h = value / 60, m = value % 60;
        if (h == 0) return getString(R.string.usage_duration_minutes, m);
        if (m == 0) return getString(R.string.usage_duration_hours, h);
        return getString(R.string.usage_duration_hours_minutes, h, m);
    }

    private void loadReward(boolean claim) {
        int index = app.getSelectedItemPosition();
        if (onboarding || !validSelection(index)) return;
        TextView status = findViewById(R.id.usage_reward_status);
        TextView claimButton = findViewById(R.id.usage_reward_claim);
        claimButton.setVisibility(View.GONE);
        if (!claim) status.setText(R.string.usage_reward_checking);
        int request = ++rewardRequest;
        long friend = friends.get(index);
        String pkg = packages.get(index);
        worker.execute(() -> {
            if (!validSession()) return;
            ZoneId zone = ZoneId.systemDefault();
            LocalDate today = LocalDate.now(zone), yesterday = today.minusDays(1);
            int target = 0;
            long measured = -1;
            UsageRewardStore.Result result = UsageRewardStore.Result.UNKNOWN;
            boolean paid = false;
            try (FriendsDatabase helper = new FriendsDatabase(this)) {
                android.database.sqlite.SQLiteDatabase db = helper.getWritableDatabase();
                if (!validSession() || !getDatabasePath(account).getAbsolutePath().equals(db.getPath())) return;
                UsageRewardStore rewards = new UsageRewardStore(db);
                target = rewards.target(friend, pkg, yesterday, zone.getId());
                if (target > 0) measured = UsageThresholdNotifications.rewardUsageMillis(this, pkg,
                        yesterday.atStartOfDay(zone).toInstant().toEpochMilli(),
                        today.atStartOfDay(zone).toInstant().toEpochMilli());
                if (!validSession() || !zone.equals(ZoneId.systemDefault()) || !today.equals(LocalDate.now(zone))) return;
                if (!UsageThresholdNotifications.hasUsageAccess(this)) measured = -1;
                if (claim && measured >= 0 && UsageThresholdNotifications.hasUsageAccess(this))
                    paid = rewards.claim(friend, pkg, today, yesterday, zone.getId(), measured);
                result = rewards.result(friend, pkg, today, yesterday, zone.getId(), measured);
            } catch (android.database.sqlite.SQLiteException unavailable) {
                // A failed read or rolled-back claim must never look like a successful day.
            }
            UsageRewardStore.Result display = result;
            long seconds = measured < 0 ? 0 : (measured + 999) / 1000;
            int minutes = target;
            boolean credited = paid;
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing() || !validSession() || request != rewardRequest) return;
                if (credited) status.setText(getString(R.string.usage_reward_success, UsageRewardStore.COINS));
                else switch (display) {
                    case AVAILABLE:
                        status.setText(getString(R.string.usage_reward_under, minutes, seconds/60, seconds%60));
                        claimButton.setText(getString(R.string.usage_reward_claim, UsageRewardStore.COINS));
                        claimButton.setVisibility(View.VISIBLE);
                        break;
                    case OVER:
                        status.setText(getString(R.string.usage_reward_over, minutes, seconds/60, seconds%60));
                        break;
                    case CLAIMED: status.setText(R.string.usage_reward_claimed); break;
                    case BALANCE_LIMIT: status.setText(R.string.usage_reward_wallet_full); break;
                    case NOT_ENROLLED: status.setText(R.string.usage_reward_not_started); break;
                    default: status.setText(R.string.usage_reward_unknown); break;
                }
            });
        });
    }

    private String todayStatus(int friend) {
        String day=java.time.LocalDate.now().toString();
        try(FriendsDatabase helper=new FriendsDatabase(this)){
            UsageGoalConversationStore conversations=new UsageGoalConversationStore(helper.getWritableDatabase());
            String stage=conversations.dailyStage(friend,day);
            if("closed".equals(stage))return getString(R.string.usage_today_quiet);
            UsageGoalConversationStore.FollowUpSpec next=conversations.pendingFollowUpSpec(friend,day);
            if(next!=null && "extension_set".equals(stage))return getString(R.string.usage_today_extra,next.minutes);
            if("choose_duration".equals(stage))return getString(R.string.usage_today_choosing);
            if("extension_followup".equals(stage))return getString(R.string.usage_today_followed);
        }catch(android.database.sqlite.SQLiteException unavailable){
            return getString(R.string.usage_today_unavailable);
        }
        return getString(R.string.usage_sent);
    }
}
