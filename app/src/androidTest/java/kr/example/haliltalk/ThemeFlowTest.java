package kr.example.haliltalk;

import android.app.Instrumentation;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.view.View;

public final class ThemeFlowTest extends GuestActivityTestCase {
    public void testHomeButtonSwitchesBothWaysAndAppliesToNewScreens() throws Throwable {
        Instrumentation instrumentation=getInstrumentation();
        android.content.Context context=instrumentation.getTargetContext();
        SharedPreferences preferences=context.getSharedPreferences("appearance_settings",0);
        int previous=preferences.getInt("night_mode",Configuration.UI_MODE_NIGHT_UNDEFINED);
        assertTrue(preferences.edit().putInt("night_mode",Configuration.UI_MODE_NIGHT_NO).commit());
        Intent homeIntent=new Intent(context,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        MainActivity home=null;
        SettingsActivity settings=null;
        try {
            home=(MainActivity)instrumentation.startActivitySync(homeIntent);
            home=toggle(home,true);
            EnhancementCapture.captureDisplay(instrumentation,home.getWindow(),"home-dark","theme-toggle-ui");
            MainActivity darkHome=home;
            runTestOnUiThread(darkHome::finish);
            instrumentation.waitForIdleSync();
            settings=(SettingsActivity)instrumentation.startActivitySync(new Intent(context,SettingsActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            assertMode(settings,true);
            SettingsActivity darkSettings=settings;
            runTestOnUiThread(darkSettings::finish);
            instrumentation.waitForIdleSync();
            settings=null;
            home=(MainActivity)instrumentation.startActivitySync(homeIntent);
            assertMode(home,true);
            home=toggle(home,false);
            EnhancementCapture.awaitFrame(instrumentation,home.getWindow());
            EnhancementCapture.captureDisplay(instrumentation,home.getWindow(),"home-light","theme-toggle-ui");
        } finally {
            MainActivity lastHome=home;
            SettingsActivity lastSettings=settings;
            runTestOnUiThread(()->{
                if(lastHome!=null)lastHome.finish();
                if(lastSettings!=null)lastSettings.finish();
            });
            SharedPreferences.Editor restore=preferences.edit();
            if(previous==Configuration.UI_MODE_NIGHT_UNDEFINED)restore.remove("night_mode");
            else restore.putInt("night_mode",previous);
            assertTrue(restore.commit());
        }
    }

    private MainActivity toggle(MainActivity home,boolean dark) throws Throwable {
        Instrumentation instrumentation=getInstrumentation();
        Instrumentation.ActivityMonitor monitor=instrumentation.addMonitor(MainActivity.class.getName(),null,false);
        try {
            awaitWindowFocus(home.getWindow());
            runTestOnUiThread(()->{
                View button=home.findViewById(R.id.home_theme);
                assertEquals(home.getString(dark?R.string.switch_to_dark:R.string.switch_to_light),
                        button.getContentDescription());
                assertTrue(button.performClick());
            });
            MainActivity updated=(MainActivity)instrumentation.waitForMonitorWithTimeout(monitor,5000);
            assertNotNull(updated);
            EnhancementCapture.awaitFrame(instrumentation,updated.getWindow());
            assertMode(updated,dark);
            if(android.os.Build.VERSION.SDK_INT>=30)runTestOnUiThread(()->{
                int mask=android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS;
                assertEquals(dark?0:mask,updated.getWindow().getInsetsController().getSystemBarsAppearance()&mask);
            });
            return updated;
        } finally {
            instrumentation.removeMonitor(monitor);
        }
    }

    private void assertMode(android.app.Activity activity,boolean dark) {
        assertEquals(dark?Configuration.UI_MODE_NIGHT_YES:Configuration.UI_MODE_NIGHT_NO,
                activity.getResources().getConfiguration().uiMode&Configuration.UI_MODE_NIGHT_MASK);
        assertEquals(dark?0xff1c1525:0xfffff9f5,activity.getColor(R.color.canvas));
    }
}
