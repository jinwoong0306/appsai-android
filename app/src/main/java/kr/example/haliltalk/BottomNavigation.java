package kr.example.haliltalk;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Intent;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Shared bar and motion for the top-level destinations. */
final class BottomNavigation {
    private static final String EXTRA_TAB = "kr.example.haliltalk.BOTTOM_TAB";
    static final String EXTRA_RETURN_BY_TAB = "kr.example.haliltalk.RETURN_BY_TAB";
    private static final long FADE_MS = 150L;
    private static final int[][] ITEMS = {
            {R.id.nav_friends, R.string.nav_friends_label, R.drawable.ic_friends},
            {R.id.nav_apps, R.string.nav_apps_label, R.drawable.ic_search},
            {R.id.nav_customize, R.string.nav_customize_label, R.drawable.ic_customize},
            {R.id.nav_settings, R.string.settings_title, R.drawable.ic_settings}
    };

    interface OnDestinationSelected { void select(int destination); }

    static void bind(Activity activity, int selected, OnDestinationSelected listener) {
        LinearLayout bar = activity.findViewById(R.id.bottom_navigation);
        bar.removeAllViews();
        for (int[] item : ITEMS) {
            TextView tab = (TextView) activity.getLayoutInflater()
                    .inflate(R.layout.item_reference_navigation, bar, false);
            tab.setId(item[0]);
            tab.setText(item[1]);
            tab.setSelected(item[0] == selected);
            int color = activity.getColor(tab.isSelected() ? android.R.color.white : R.color.reference_ink);
            tab.setTextColor(color);
            Drawable icon = activity.getDrawable(item[2]).mutate();
            icon.setTint(color);
            int size = Math.round(24 * activity.getResources().getDisplayMetrics().density);
            icon.setBounds(0, 0, size, size);
            tab.setCompoundDrawables(null, icon, null, null);
            tab.setOnClickListener(view -> {
                if (item[0] != selected) listener.select(item[0]);
            });
            bar.addView(tab);
        }
    }

    static Intent tabIntent(Intent intent) {
        return intent.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION).putExtra(EXTRA_TAB, true);
    }

    static void animateTabArrival(Activity activity, Intent intent) {
        if (!intent.getBooleanExtra(EXTRA_TAB, false)) return;
        intent.removeExtra(EXTRA_TAB);
        fadeBody(activity);
    }

    static void fadeBody(Activity activity) {
        if (!ValueAnimator.areAnimatorsEnabled()) return;
        View bar = activity.findViewById(R.id.bottom_navigation);
        if (bar == null || !(bar.getParent() instanceof ViewGroup)) return;
        ViewGroup page = (ViewGroup) bar.getParent();
        for (int i = 0; i < page.getChildCount(); i++) {
            View child = page.getChildAt(i);
            if (child == bar || child.getVisibility() != View.VISIBLE) continue;
            child.animate().cancel();
            child.setAlpha(.72f);
            child.animate().alpha(1f).setDuration(FADE_MS).start();
        }
    }

    static void finishTab(Activity activity) {
        activity.finish();
        activity.overridePendingTransition(0, 0);
    }
}
