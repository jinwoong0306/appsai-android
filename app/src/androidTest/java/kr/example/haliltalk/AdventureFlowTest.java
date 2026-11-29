package kr.example.haliltalk;

import android.app.AlertDialog;
import android.app.Instrumentation;
import android.content.ContentValues;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.view.View;
import android.widget.AdapterView;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioGroup;
import android.widget.Spinner;
import android.widget.ScrollView;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import kr.example.haliltalk.data.QuestRewardStore;
import java.time.LocalDate;
import kr.example.haliltalk.auth.AccountSession;
import kr.example.haliltalk.data.AdventureStore;
import kr.example.haliltalk.data.FriendsDatabase;
import kr.example.haliltalk.data.JourneyStore;

/** Synthetic friend fixtures only. Dialog and activity events replace timed polling. */
public final class AdventureFlowTest extends GuestActivityTestCase {
    private FriendsDatabase helper;
    private SQLiteDatabase db;
    private JourneyStore journeys;
    private AdventureStore adventures;
    private AdventureActivity activity;
    private JourneyActivity journey;
    private int friend,other;
    private String day;
    private boolean rewardFixture;
    private int originalBalance;

    @Override protected void setUp() throws Exception {
        assertFalse("Adventure UI fixtures require an isolated verification application",
                "kr.example.haliltalk".equals(getInstrumentation().getTargetContext().getPackageName()));
        super.setUp();
        helper=new FriendsDatabase(getInstrumentation().getTargetContext());
        db=helper.getWritableDatabase();
        friend=makeFriend("qa.adventure.first");other=makeFriend("qa.adventure.second");
        journeys=new JourneyStore(db);adventures=new AdventureStore(db);
        day=LocalDate.now().toString();
    }

    private int makeFriend(String packageName){
        ContentValues values=new ContentValues();
        values.put("package",packageName+"."+System.nanoTime());
        values.put("name","Adventure fixture");values.put("personality","calm");values.put("xp",23);
        return (int)db.insertOrThrow("friends",null,values);
    }

    @Override protected void tearDown() throws Exception {
        try{
            getInstrumentation().runOnMainSync(()->{
                if(journey!=null)journey.finish();
                if(activity!=null)activity.finish();
            });
            getInstrumentation().waitForIdleSync();
            if(db!=null){
                db.execSQL("DROP TRIGGER IF EXISTS qa_adventure_reject");
                db.execSQL("DROP TRIGGER IF EXISTS qa_adventure_reward_reject");
                if(rewardFixture){
                    db.delete("quest_reward_receipts","day=?",new String[]{day});
                    db.delete("coin_ledger","event_key=?",new String[]{"quest:"+day});
                    ContentValues wallet=new ContentValues();wallet.put("balance",originalBalance);
                    db.update("demo_wallet",wallet,"id=1",null);
                }
                db.delete("friends","id IN (?,?)",new String[]{""+friend,""+other});
            }
            if(helper!=null)helper.close();
        }finally{super.tearDown();}
    }

    private void launch(){
        activity=(AdventureActivity)getInstrumentation().startActivitySync(new Intent(
                getInstrumentation().getTargetContext(),AdventureActivity.class)
                .putExtra("friend_id",friend).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        getInstrumentation().waitForIdleSync();
    }

    private void click(int id) throws Throwable {
        expandFor(id);
        runTestOnUiThread(()->activity.findViewById(id).performClick());
        getInstrumentation().waitForIdleSync();
    }

    private void confirm() throws Throwable {
        runTestOnUiThread(()->activity.prompt.getButton(AlertDialog.BUTTON_POSITIVE).performClick());
        getInstrumentation().waitForIdleSync();
    }

    private void recreate() throws Throwable {
        Instrumentation.ActivityMonitor monitor=getInstrumentation().addMonitor(
                AdventureActivity.class.getName(),null,false);
        try{
            runTestOnUiThread(activity::recreate);
            activity=(AdventureActivity)getInstrumentation().waitForMonitorWithTimeout(monitor,5000);
            assertNotNull(activity);getInstrumentation().waitForIdleSync();
        }finally{getInstrumentation().removeMonitor(monitor);}
    }

    private void record(int owner,String date,String outcome,String note){
        journeys.savePlan(owner,date,"Read one page","","",1);
        if(!"planned".equals(outcome))journeys.review(owner,date,outcome,note,2);
    }

    public void testConfirmedRouteDraftRotationAndWriteFailureRetry() throws Throwable {
        launch();
        runTestOnUiThread(()->((RadioGroup)activity.findViewById(R.id.adventure_routes))
                .check(R.id.adventure_route_seven));
        click(R.id.adventure_choose);
        assertNull(adventures.choice(friend));
        recreate();assertTrue(activity.prompt.isShowing());
        runTestOnUiThread(()->activity.prompt.getButton(AlertDialog.BUTTON_NEGATIVE).performClick());
        assertNull(adventures.choice(friend));
        click(R.id.adventure_choose);
        db.execSQL("CREATE TRIGGER qa_adventure_reject BEFORE INSERT ON adventure_choices"
                +" WHEN NEW.friend="+friend+" BEGIN SELECT RAISE(ABORT,'qa'); END");
        try{
            confirm();assertTrue(activity.prompt.isShowing());assertNull(adventures.choice(friend));
            assertEquals(View.VISIBLE,activity.findViewById(R.id.adventure_error).getVisibility());
        }finally{db.execSQL("DROP TRIGGER qa_adventure_reject");}
        confirm();
        assertEquals(7,adventures.choice(friend).days);
        assertEquals(day,adventures.choice(friend).startedDay);
        assertNull(journeys.entry(friend,day));
        runTestOnUiThread(()->((RadioGroup)activity.findViewById(R.id.adventure_routes))
                .check(R.id.adventure_route_fourteen));
        click(R.id.adventure_choose);confirm();
        assertEquals(14,adventures.choice(friend).days);
    }

    public void testProgressQuestPostcardsRecalculateAndFriendsStaySeparate() throws Throwable {
        String start=LocalDate.parse(day).minusDays(5).toString();
        adventures.choose(friend,3,start);
        record(friend,start,"done","Remember");
        record(friend,LocalDate.parse(day).minusDays(3).toString(),"partial","");
        record(friend,day,"rest","Rest today");
        record(other,day,"done","Other friend");
        launch();
        assertEquals(2,((ProgressBar)activity.findViewById(R.id.adventure_progress)).getProgress());
        assertEquals(Boolean.TRUE,activity.findViewById(R.id.adventure_quest_plan).getTag());
        assertEquals(Boolean.TRUE,activity.findViewById(R.id.adventure_quest_review).getTag());
        assertEquals(Boolean.TRUE,activity.findViewById(R.id.adventure_quest_reflection).getTag());
        LinearLayout gallery=activity.findViewById(R.id.adventure_gallery);
        assertTrue(gallery.getChildAt(0).isActivated());
        assertFalse(gallery.getChildAt(1).isActivated());
        assertEquals(View.GONE,gallery.getChildAt(1).findViewById(R.id.adventure_postcard_art).getVisibility());
        final View locked=gallery.getChildAt(1);
        for(int i=0;i<2;i++){
            View card=gallery.getChildAt(i);
            android.widget.Button action=card.findViewById(R.id.adventure_postcard_open);
            CharSequence title=((android.widget.TextView)card.findViewById(R.id.adventure_postcard_title)).getText();
            assertEquals(activity.getString(R.string.adventure_postcard_action_label,title,action.getText()),
                    action.getContentDescription());
        }
        runTestOnUiThread(()->locked.findViewById(R.id.adventure_postcard_open).performClick());
        assertTrue(activity.prompt.isShowing());confirm();
        journeys.review(friend,day,"done","Now attempted",3);
        recreate();
        assertEquals(3,((ProgressBar)activity.findViewById(R.id.adventure_progress)).getProgress());
        gallery=activity.findViewById(R.id.adventure_gallery);
        assertTrue(gallery.getChildAt(1).isActivated());
        final View earned=gallery.getChildAt(1);
        runTestOnUiThread(()->earned.findViewById(R.id.adventure_postcard_open).performClick());
        assertEquals(View.VISIBLE,activity.prompt.findViewById(R.id.adventure_postcard_art).getVisibility());
        confirm();
        journeys.delete(friend,start);recreate();
        assertEquals(2,((ProgressBar)activity.findViewById(R.id.adventure_progress)).getProgress());
        Spinner picker=activity.findViewById(R.id.adventure_friend);
        runTestOnUiThread(()->{
            for(int i=0;i<picker.getCount();i++){
                // Fixture IDs are ordered exactly like the activity's friend query.
                try(Cursor c=db.rawQuery("SELECT id FROM friends ORDER BY id LIMIT 1 OFFSET ?",
                        new String[]{""+i})){
                    assertTrue(c.moveToFirst());
                    if(c.getInt(0)==other){picker.setSelection(i);break;}
                }
            }
        });
        getInstrumentation().waitForIdleSync();
        assertNull(adventures.choice(other));
        assertEquals(0,((ProgressBar)activity.findViewById(R.id.adventure_progress)).getProgress());
        assertEquals(1,journeys.summary(other,day).totalActiveDays);
    }

    public void testSuggestionIsEditableUncommittedAndDoesNotReplaceExistingPlan() throws Throwable {
        launch();click(R.id.adventure_suggestions_toggle);
        runTestOnUiThread(()->((RadioGroup)activity.findViewById(R.id.adventure_suggestions))
                .check(R.id.adventure_suggestion_two));
        Instrumentation.ActivityMonitor monitor=getInstrumentation().addMonitor(
                JourneyActivity.class.getName(),null,false);
        try{
            click(R.id.adventure_primary);
            journey=(JourneyActivity)getInstrumentation().waitForMonitorWithTimeout(monitor,5000);
            assertNotNull(journey);getInstrumentation().waitForIdleSync();
            assertNotNull(journey.editor);assertTrue(journey.editor.isShowing());
            assertNull(journeys.entry(friend,day));
            String suggested=activity.getResources().getStringArray(R.array.adventure_actions_first)[1];
            assertEquals(suggested,((EditText)journey.editor.findViewById(R.id.journey_action_input))
                    .getText().toString());
            runTestOnUiThread(()->{
                ((EditText)journey.editor.findViewById(R.id.journey_action_input)).setText("My edited draft");
                journey.editor.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            });
            assertEquals("My edited draft",journeys.entry(friend,day).action);
            assertEquals("planned",journeys.entry(friend,day).outcome);
            runTestOnUiThread(journey::finish);getInstrumentation().waitForIdleSync();journey=null;
            getInstrumentation().removeMonitor(monitor);
            monitor=getInstrumentation().addMonitor(JourneyActivity.class.getName(),null,false);
            click(R.id.adventure_primary);
            journey=(JourneyActivity)getInstrumentation().waitForMonitorWithTimeout(monitor,5000);
            assertNotNull(journey);getInstrumentation().waitForIdleSync();
            assertNotNull(journey.editor);
            assertNotNull(journey.editor.findViewById(R.id.journey_outcome));
            assertEquals("My edited draft",journeys.entry(friend,day).action);
        }finally{getInstrumentation().removeMonitor(monitor);}
    }

    public void testStaleRouteDayAndSessionCannotWrite() throws Throwable {
        launch();click(R.id.adventure_choose);
        java.lang.reflect.Field pending=AdventureActivity.class.getDeclaredField("pendingDay");
        pending.setAccessible(true);
        runTestOnUiThread(()->{
            try{pending.set(activity,LocalDate.parse(day).minusDays(1).toString());}
            catch(IllegalAccessException failure){throw new AssertionError(failure);}
        });
        confirm();assertNull(adventures.choice(friend));assertTrue(activity.prompt.isShowing());
        runTestOnUiThread(()->activity.prompt.getButton(AlertDialog.BUTTON_NEGATIVE).performClick());
        click(R.id.adventure_choose);
        java.lang.reflect.Field generation=AdventureActivity.class.getDeclaredField("openedGeneration");
        generation.setAccessible(true);
        runTestOnUiThread(()->{
            try{generation.setLong(activity,AccountSession.generation()-1);}
            catch(IllegalAccessException failure){throw new AssertionError(failure);}
        });
        confirm();assertNull(adventures.choice(friend));assertTrue(activity.prompt.isShowing());
        try(Cursor c=db.rawQuery("SELECT xp FROM friends WHERE id=?",new String[]{""+friend})){
            assertTrue(c.moveToFirst());assertEquals(23,c.getInt(0));
        }
    }

    private void expand(int section,int toggle) throws Throwable {
        if(activity.findViewById(section).getVisibility()==View.VISIBLE)return;
        CountDownLatch laidOut=new CountDownLatch(1);
        View root=activity.findViewById(R.id.adventure_scroll);
        android.view.ViewTreeObserver.OnPreDrawListener listener=new android.view.ViewTreeObserver.OnPreDrawListener(){
            @Override public boolean onPreDraw(){
                root.getViewTreeObserver().removeOnPreDrawListener(this);laidOut.countDown();return true;
            }
        };
        runTestOnUiThread(()->{
            root.getViewTreeObserver().addOnPreDrawListener(listener);
            activity.findViewById(toggle).performClick();
        });
        try{assertTrue("Expanded section laid out",laidOut.await(5,TimeUnit.SECONDS));}
        finally{runTestOnUiThread(()->root.getViewTreeObserver().removeOnPreDrawListener(listener));}
        getInstrumentation().waitForIdleSync();
    }

    private void expandFor(int id) throws Throwable {
        View target=activity.findViewById(id);
        for(android.view.ViewParent parent=target.getParent();parent instanceof View;parent=parent.getParent()){
            int section=((View)parent).getId();
            if(section==R.id.adventure_route_details){expand(section,R.id.adventure_route_toggle);return;}
            if(section==R.id.adventure_suggestion_details){expand(section,R.id.adventure_suggestions_toggle);return;}
            if(section==R.id.adventure_gallery_details){expand(section,R.id.adventure_gallery_toggle);return;}
        }
    }

    private void capture(String name) throws Exception {
        EnhancementCapture.capture(getInstrumentation(),
                activity.prompt!=null&&activity.prompt.isShowing()?activity.prompt.getWindow():activity.getWindow(),
                "adventure-"+name,"engagement-v2-qa");
    }

    private void captureEnd(String name) throws Throwable {
        if(activity.findViewById(R.id.adventure_content).getVisibility()==View.VISIBLE)
            expand(R.id.adventure_gallery_details,R.id.adventure_gallery_toggle);
        getInstrumentation().runOnMainSync(()->{
            ScrollView scroll=activity.findViewById(R.id.adventure_scroll);
            scroll.scrollTo(0,scroll.getChildAt(0).getHeight());
            assertFalse("Body reaches its actual end",scroll.canScrollVertically(1));
            android.graphics.Rect visible=new android.graphics.Rect();
            View primary=activity.findViewById(R.id.adventure_primary);
            assertTrue("Primary action stays visible",primary.getGlobalVisibleRect(visible));
            assertEquals(primary.getHeight(),visible.height());
            View back=activity.findViewById(R.id.adventure_back);
            assertTrue("Back stays visible",back.getGlobalVisibleRect(visible));
            assertEquals(back.getHeight(),visible.height());
        });
        capture(name);
    }

    private void refresh() throws Throwable {
        runTestOnUiThread(()->activity.finish());getInstrumentation().waitForIdleSync();launch();
    }

    private void selectFriend(int owner) throws Throwable {
        Spinner spinner=activity.findViewById(R.id.adventure_friend);
        int position;
        try(Cursor c=db.rawQuery("SELECT COUNT(*) FROM friends WHERE id<?",new String[]{""+owner})){
            c.moveToFirst();position=c.getInt(0);
        }
        final int selected=position;
        AdapterView.OnItemSelectedListener original=spinner.getOnItemSelectedListener();
        CountDownLatch delivered=new CountDownLatch(1);
        runTestOnUiThread(()->spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            @Override public void onItemSelected(AdapterView<?> parent,View view,int index,long id){
                original.onItemSelected(parent,view,index,id);
                if(index==selected)delivered.countDown();
            }
            @Override public void onNothingSelected(AdapterView<?> parent){original.onNothingSelected(parent);}
        }));
        try{
            runTestOnUiThread(()->spinner.setSelection(selected));
            assertTrue("Selected friend's callback delivered",delivered.await(5,TimeUnit.SECONDS));
            getInstrumentation().waitForIdleSync();
        }finally{runTestOnUiThread(()->spinner.setOnItemSelectedListener(original));}
    }

    private void show(int id) throws Throwable {
        expandFor(id);
        runTestOnUiThread(()->{
            ScrollView scroll=activity.findViewById(R.id.adventure_scroll);
            int[] target=new int[2],viewport=new int[2];
            activity.findViewById(id).getLocationOnScreen(target);
            scroll.getLocationOnScreen(viewport);
            scroll.scrollBy(0,target[1]-viewport[1]);
        });
    }

    private void reviewed(int owner,String date,String outcome,String note){
        journeys.savePlan(owner,date,"책 한 쪽 읽기","","",1);
        journeys.review(owner,date,outcome,note,2);
    }

    private int balance(){
        try(Cursor c=db.rawQuery("SELECT balance FROM demo_wallet WHERE id=1",null)){
            c.moveToFirst();return c.getInt(0);
        }
    }

    public void testOptionalSectionsAndHelpSurviveRecreationWithoutChangingRecords() throws Throwable {
        launch();
        assertEquals(View.VISIBLE,activity.findViewById(R.id.adventure_route_details).getVisibility());
        assertEquals(View.GONE,activity.findViewById(R.id.adventure_suggestion_details).getVisibility());
        assertEquals(View.GONE,activity.findViewById(R.id.adventure_gallery_details).getVisibility());
        click(R.id.adventure_route_toggle);
        expand(R.id.adventure_suggestion_details,R.id.adventure_suggestions_toggle);
        expand(R.id.adventure_gallery_details,R.id.adventure_gallery_toggle);
        recreate();
        assertEquals(View.GONE,activity.findViewById(R.id.adventure_route_details).getVisibility());
        assertEquals(View.VISIBLE,activity.findViewById(R.id.adventure_suggestion_details).getVisibility());
        assertEquals(View.VISIBLE,activity.findViewById(R.id.adventure_gallery_details).getVisibility());
        int coins=balance();
        click(R.id.feature_help);
        runTestOnUiThread(()->{
            HelpGuide guide=(HelpGuide)activity.getFragmentManager().findFragmentByTag(HelpGuide.TAG);
            assertNotNull(guide);
            guide.getDialog().findViewById(R.id.help_questions).findViewWithTag("adventure").performClick();
            guide.getDialog().findViewById(R.id.help_next).performClick();
            activity.findViewById(R.id.feature_help).performClick();
            assertSame(guide,activity.getFragmentManager().findFragmentByTag(HelpGuide.TAG));
        });
        recreate();
        runTestOnUiThread(()->{
            HelpGuide guide=(HelpGuide)activity.getFragmentManager().findFragmentByTag(HelpGuide.TAG);
            assertNotNull(guide);
            assertEquals(1,guide.getDialog().findViewById(R.id.help_progress).getTag());
            guide.getDialog().findViewById(R.id.help_close).performClick();
        });
        getInstrumentation().waitForIdleSync();
        assertNull(activity.getFragmentManager().findFragmentByTag(HelpGuide.TAG));
        assertNull(adventures.choice(friend));assertNull(journeys.entry(friend,day));
        assertEquals(coins,balance());
        click(R.id.feature_help);
        runTestOnUiThread(()->{
            HelpGuide guide=(HelpGuide)activity.getFragmentManager().findFragmentByTag(HelpGuide.TAG);
            assertEquals(View.VISIBLE,guide.getDialog().findViewById(R.id.help_questions).getVisibility());
            guide.getDialog().findViewById(R.id.help_questions).findViewWithTag("adventure").performClick();
            assertEquals(0,guide.getDialog().findViewById(R.id.help_progress).getTag());
            guide.getDialog().findViewById(R.id.help_close).performClick();
        });
        getInstrumentation().waitForIdleSync();
        click(R.id.adventure_suggestions_toggle);click(R.id.adventure_gallery_toggle);
        recreate();
        assertEquals(View.GONE,activity.findViewById(R.id.adventure_suggestion_details).getVisibility());
        assertEquals(View.GONE,activity.findViewById(R.id.adventure_gallery_details).getVisibility());
        adventures.choose(friend,7,day);refresh();
        assertEquals(View.GONE,activity.findViewById(R.id.adventure_route_details).getVisibility());
        selectFriend(other);
        assertEquals(View.VISIBLE,activity.findViewById(R.id.adventure_route_details).getVisibility());
        selectFriend(friend);
        assertEquals(View.GONE,activity.findViewById(R.id.adventure_route_details).getVisibility());
    }

    public void testNoFriendOffersExistingAddFriendNavigation() throws Throwable {
        db.delete("friends","id IN (?,?)",new String[]{""+friend,""+other});
        try(Cursor c=db.rawQuery("SELECT COUNT(*) FROM friends",null)){
            c.moveToFirst();assertEquals("Empty state requires a clean isolated fixture",0,c.getInt(0));
        }
        launch();
        assertEquals(View.VISIBLE,activity.findViewById(R.id.adventure_empty).getVisibility());
        assertEquals(View.GONE,activity.findViewById(R.id.adventure_content).getVisibility());
        capture("empty");captureEnd("empty-end");
        Instrumentation.ActivityMonitor monitor=getInstrumentation().addMonitor(MainActivity.class.getName(),
                new Instrumentation.ActivityResult(android.app.Activity.RESULT_CANCELED,null),true);
        try{
            click(R.id.adventure_primary);
            assertEquals("Existing Main add-friend destination opened",1,monitor.getHits());
        }finally{getInstrumentation().removeMonitor(monitor);}
    }

    private void assertPostcardScene(android.widget.ImageView image,int resource) throws Throwable {
        runTestOnUiThread(()->{
            android.graphics.drawable.Drawable shown=image.getDrawable();
            assertNotNull(shown);
            android.graphics.drawable.Drawable actual=shown.getConstantState().newDrawable(
                    activity.getResources(),activity.getTheme());
            android.graphics.drawable.Drawable expected=activity.getDrawable(resource);
            android.graphics.Bitmap actualPixels=android.graphics.Bitmap.createBitmap(
                    180,112,android.graphics.Bitmap.Config.ARGB_8888);
            android.graphics.Bitmap expectedPixels=android.graphics.Bitmap.createBitmap(
                    180,112,android.graphics.Bitmap.Config.ARGB_8888);
            try{
                actual.setBounds(0,0,180,112);expected.setBounds(0,0,180,112);
                actual.draw(new android.graphics.Canvas(actualPixels));
                expected.draw(new android.graphics.Canvas(expectedPixels));
                assertTrue("Postcard artwork must match its milestone scene",actualPixels.sameAs(expectedPixels));
            }finally{actualPixels.recycle();expectedPixels.recycle();}
        });
    }

    public void testPostcardArtworkOrderPreservesLocksAndNamedActions() throws Throwable {
        launch();
        LinearLayout gallery=activity.findViewById(R.id.adventure_gallery);
        for(int i=0;i<4;i++){
            assertFalse(gallery.getChildAt(i).isActivated());
            assertEquals(View.GONE,gallery.getChildAt(i).findViewById(R.id.adventure_postcard_art).getVisibility());
        }
        for(int i=0;i<14;i++)record(friend,LocalDate.parse(day).minusDays(i).toString(),"done","");
        refresh();
        expand(R.id.adventure_gallery_details,R.id.adventure_gallery_toggle);
        gallery=activity.findViewById(R.id.adventure_gallery);
        int[] scenes={R.drawable.bg_home_clouds,R.drawable.scene_garden,R.drawable.scene_study,R.drawable.scene_bedroom};
        for(int i=0;i<scenes.length;i++){
            View card=gallery.getChildAt(i);
            assertTrue(card.isActivated());
            assertEquals(View.VISIBLE,card.findViewById(R.id.adventure_postcard_art).getVisibility());
            android.widget.Button open=card.findViewById(R.id.adventure_postcard_open);
            CharSequence title=((android.widget.TextView)card.findViewById(R.id.adventure_postcard_title)).getText();
            assertEquals(activity.getString(R.string.adventure_postcard_action_label,title,open.getText()),
                    open.getContentDescription());
            assertPostcardScene(card.findViewById(R.id.adventure_postcard_scene),scenes[i]);
            runTestOnUiThread(open::performClick);
            assertTrue(activity.prompt.isShowing());
            assertPostcardScene(activity.prompt.findViewById(R.id.adventure_postcard_scene),scenes[i]);
            confirm();
        }
    }

    public void testCloudArtworkResolvesOriginalLightAndNightColors() {
        int[] modes={android.content.res.Configuration.UI_MODE_NIGHT_NO,
                android.content.res.Configuration.UI_MODE_NIGHT_YES};
        int[] colors={0xFFDFC8EE,0xFF54405F};
        for(int i=0;i<modes.length;i++){
            android.content.res.Configuration configuration=new android.content.res.Configuration(
                    getInstrumentation().getTargetContext().getResources().getConfiguration());
            configuration.uiMode=(configuration.uiMode&~android.content.res.Configuration.UI_MODE_NIGHT_MASK)|modes[i];
            android.content.Context context=getInstrumentation().getTargetContext().createConfigurationContext(configuration);
            assertEquals(colors[i],context.getColor(R.color.reference_cloud));
            assertNotNull(context.getDrawable(R.drawable.bg_home_clouds));
        }
    }

    public void testLifetimePostcardsAndRouteProgressRecalculateAfterDeletion() throws Throwable {
        adventures.choose(friend,7,LocalDate.parse(day).minusDays(2).toString());
        for(int i=0;i<14;i++)reviewed(friend,LocalDate.parse(day).minusDays(i).toString(),
                i%2==0?"done":"partial",i==0?"한 줄 남기기":"");
        reviewed(friend,LocalDate.parse(day).plusDays(1).toString(),"done","");
        launch();
        assertEquals(3,adventures.activeDays(friend,day));
        assertEquals(3,((ProgressBar)activity.findViewById(R.id.adventure_progress)).getProgress());
        LinearLayout earnedCards=activity.findViewById(R.id.adventure_gallery);
        for(int i=0;i<4;i++)assertTrue(earnedCards.getChildAt(i).isActivated());
        show(R.id.adventure_route);capture("active-route");captureEnd("all-postcards-end");
        for(int i=0;i<4;i++){
            final int index=i;
            runTestOnUiThread(()->earnedCards.getChildAt(index).findViewById(R.id.adventure_postcard_open).performClick());
            assertTrue(activity.prompt.isShowing());capture("earned-postcard-"+i);confirm();
        }
        adventures.choose(friend,3,LocalDate.parse(day).minusDays(2).toString());refresh();
        assertEquals(3,((ProgressBar)activity.findViewById(R.id.adventure_progress)).getMax());
        assertEquals(3,((ProgressBar)activity.findViewById(R.id.adventure_progress)).getProgress());
        LinearLayout reached=activity.findViewById(R.id.adventure_stages);
        for(int i=0;i<3;i++)assertTrue(reached.getChildAt(i).isActivated());
        show(R.id.adventure_route);capture("route-complete");
        journeys.delete(friend,day);refresh();
        assertEquals(13,journeys.summary(friend,day).totalActiveDays);
        assertEquals(2,((ProgressBar)activity.findViewById(R.id.adventure_progress)).getProgress());
        LinearLayout cards=activity.findViewById(R.id.adventure_gallery);
        assertFalse(cards.getChildAt(3).isActivated());assertTrue(cards.getChildAt(2).isActivated());
        captureEnd("postcard-relocked-after-delete");
        click(R.id.adventure_route_three);click(R.id.adventure_choose);confirm();
        assertEquals(day,adventures.choice(friend).startedDay);
        assertEquals(0,adventures.activeDays(friend,day));
        assertEquals(13,journeys.summary(friend,day).totalActiveDays);
        assertTrue(((LinearLayout)activity.findViewById(R.id.adventure_gallery)).getChildAt(2).isActivated());
        show(R.id.adventure_route);capture("route-reset-keeps-lifetime");
        try(Cursor c=db.rawQuery("SELECT xp FROM friends WHERE id=?",new String[]{""+friend})){
            assertTrue(c.moveToFirst());assertEquals(23,c.getInt(0));
        }
    }

    public void testQuestBoardUsesSavedPlanReviewAndOptionalReflection() throws Throwable {
        adventures.choose(friend,3,day);
        launch();
        assertEquals(Boolean.FALSE,activity.findViewById(R.id.adventure_quest_plan).getTag());
        assertEquals(Boolean.FALSE,activity.findViewById(R.id.adventure_quest_review).getTag());
        assertEquals(Boolean.FALSE,activity.findViewById(R.id.adventure_quest_reflection).getTag());
        show(R.id.adventure_date);capture("quest-no-entry");
        journeys.savePlan(friend,day,"물 한 잔 마시기","","",1);refresh();
        assertEquals(Boolean.TRUE,activity.findViewById(R.id.adventure_quest_plan).getTag());
        assertEquals(Boolean.FALSE,activity.findViewById(R.id.adventure_quest_review).getTag());
        show(R.id.adventure_date);capture("quest-planned");
        journeys.review(friend,day,"rest","",2);refresh();
        assertEquals(Boolean.TRUE,activity.findViewById(R.id.adventure_quest_review).getTag());
        assertEquals(Boolean.FALSE,activity.findViewById(R.id.adventure_quest_reflection).getTag());
        assertEquals(0,adventures.activeDays(friend,day));
        show(R.id.adventure_date);capture("quest-rest");
        journeys.review(friend,day,"partial","내일도 작게 시작하기",3);refresh();
        assertEquals(Boolean.TRUE,activity.findViewById(R.id.adventure_quest_reflection).getTag());
        assertEquals(1,adventures.activeDays(friend,day));
        show(R.id.adventure_date);capture("quest-partial");
        journeys.review(friend,day,"done","",4);refresh();
        assertEquals(Boolean.FALSE,activity.findViewById(R.id.adventure_quest_reflection).getTag());
        assertEquals(1,adventures.activeDays(friend,day));
        show(R.id.adventure_date);capture("quest-done");
    }

    public void testFriendSelectionSeparatesChoicesQuestAndPostcards() throws Throwable {
        adventures.choose(friend,3,day);reviewed(friend,day,"done","");
        adventures.choose(other,14,day);reviewed(other,day,"rest","");
        launch();capture("first-friend");
        show(R.id.adventure_suggestion_theme);capture("suggestions-first");
        selectFriend(other);
        assertEquals(14,((ProgressBar)activity.findViewById(R.id.adventure_progress)).getMax());
        assertEquals(0,((ProgressBar)activity.findViewById(R.id.adventure_progress)).getProgress());
        assertEquals(Boolean.TRUE,activity.findViewById(R.id.adventure_quest_review).getTag());
        assertFalse(((LinearLayout)activity.findViewById(R.id.adventure_gallery)).getChildAt(0).isActivated());
        capture("other-friend");
        show(R.id.adventure_suggestion_theme);capture("suggestions-challenge");
        captureEnd("other-friend-end");
        recreate();
        assertEquals(14,((ProgressBar)activity.findViewById(R.id.adventure_progress)).getMax());
        selectFriend(friend);
        assertEquals(1,((ProgressBar)activity.findViewById(R.id.adventure_progress)).getProgress());
        assertTrue(((LinearLayout)activity.findViewById(R.id.adventure_gallery)).getChildAt(0).isActivated());
    }

    public void testDemoRewardRequiresConfirmationAndRetriesAtomicallyOnceAcrossFriends() throws Throwable {
        QuestRewardStore rewards=new QuestRewardStore(db);
        try(Cursor c=db.rawQuery("SELECT COUNT(*) FROM quest_reward_receipts WHERE day=?",new String[]{day})){
            c.moveToFirst();assertEquals("Reward test requires an unclaimed isolated day",0,c.getInt(0));
        }
        try(Cursor c=db.rawQuery("SELECT COUNT(*) FROM coin_ledger WHERE event_key=?",new String[]{"quest:"+day})){
            c.moveToFirst();assertEquals("Reward fixture must not retain a previous ledger event",0,c.getInt(0));
        }
        originalBalance=balance();rewardFixture=true;
        reviewed(friend,day,"partial","");reviewed(other,day,"done","");
        launch();show(R.id.adventure_reward_balance);
        assertEquals(QuestRewardStore.Status.AVAILABLE,
                activity.findViewById(R.id.adventure_reward_status).getTag());
        assertEquals(originalBalance,balance());capture("reward-available");
        click(R.id.adventure_reward_claim);
        assertNotNull(activity.rewardDialog);assertTrue(activity.rewardDialog.isShowing());
        assertEquals(originalBalance,balance());
        assertEquals(QuestRewardStore.Status.AVAILABLE,rewards.status(friend,day));
        capture("reward-confirm");
        db.execSQL("CREATE TRIGGER qa_adventure_reward_reject BEFORE UPDATE OF balance ON demo_wallet"
                +" BEGIN SELECT RAISE(ABORT,'qa reward wallet rejected'); END");
        try{
            confirm();assertTrue(activity.rewardDialog.isShowing());
            assertEquals(originalBalance,balance());
            assertEquals(QuestRewardStore.Status.AVAILABLE,rewards.status(friend,day));
            assertEquals(View.VISIBLE,activity.findViewById(R.id.adventure_error).getVisibility());
            capture("reward-error");
            recreate();assertNotNull(activity.rewardDialog);assertTrue(activity.rewardDialog.isShowing());
            assertEquals(originalBalance,balance());capture("reward-error-restored");
        }finally{db.execSQL("DROP TRIGGER qa_adventure_reward_reject");}
        confirm();
        assertEquals(originalBalance+QuestRewardStore.REWARD,balance());
        assertEquals(QuestRewardStore.Status.ALREADY_CLAIMED,
                activity.findViewById(R.id.adventure_reward_status).getTag());
        assertFalse(activity.findViewById(R.id.adventure_reward_claim).isEnabled());
        assertEquals(View.VISIBLE,activity.findViewById(R.id.adventure_reward_shop).getVisibility());
        show(R.id.adventure_reward_balance);capture("reward-claimed");
        journeys.delete(friend,day);selectFriend(other);show(R.id.adventure_reward_balance);
        assertEquals(QuestRewardStore.Status.ALREADY_CLAIMED,
                activity.findViewById(R.id.adventure_reward_status).getTag());
        assertFalse(activity.findViewById(R.id.adventure_reward_claim).isEnabled());
        assertEquals(originalBalance+QuestRewardStore.REWARD,balance());
        capture("reward-other-friend-already-claimed");
    }

    private void openJourney() throws Throwable {
        Instrumentation.ActivityMonitor monitor=getInstrumentation().addMonitor(JourneyActivity.class.getName(),null,false);
        try{
            click(R.id.adventure_primary);
            journey=(JourneyActivity)getInstrumentation().waitForMonitorWithTimeout(monitor,5000);
            assertNotNull("Explicit primary opens Journey",journey);
            getInstrumentation().waitForIdleSync();
        }finally{getInstrumentation().removeMonitor(monitor);}
    }

    public void testExistingTodayPlanIsNeverOverwrittenBySuggestion() throws Throwable {
        journeys.savePlan(friend,day,"사용자가 정한 원래 행동","","",1);
        adventures.choose(friend,14,day);launch();click(R.id.adventure_suggestion_three);openJourney();
        assertEquals("사용자가 정한 원래 행동",journeys.entry(friend,day).action);
        assertNotNull("An existing plan opens the review editor, not a suggestion draft",journey.editor);
        assertTrue(journey.editor.isShowing());
        assertNotNull(journey.editor.findViewById(R.id.journey_outcome));
        assertNull(journey.editor.findViewById(R.id.journey_action_input));
        EnhancementCapture.capture(getInstrumentation(),journey.editor.getWindow(),
                "adventure-existing-journey-record","engagement-v2-qa");
    }

    public void testSelectedSuggestionOpensOnlyAnEditableUnsavedDraft() throws Throwable {
        adventures.choose(friend,7,day);launch();
        show(R.id.adventure_suggestion_theme);capture("suggestions-routine");
        click(R.id.adventure_suggestion_two);
        recreate();openJourney();
        assertEquals(friend,journey.getIntent().getIntExtra("friend_id",0));
        String expected=journey.getResources().getStringArray(R.array.adventure_actions_routine)[1];
        assertEquals(expected,journey.getIntent().getStringExtra("adventure_action"));
        assertNotNull(journey.editor);assertTrue(journey.editor.isShowing());
        assertEquals(expected,((EditText)journey.editor.findViewById(R.id.journey_action_input)).getText().toString());
        assertNull(journeys.entry(friend,day));
        EnhancementCapture.capture(getInstrumentation(),journey.editor.getWindow(),
                "adventure-journey-editable-draft","engagement-v2-qa");
        Instrumentation.ActivityMonitor monitor=getInstrumentation().addMonitor(JourneyActivity.class.getName(),null,false);
        try{
            runTestOnUiThread(()->journey.recreate());
            journey=(JourneyActivity)getInstrumentation().waitForMonitorWithTimeout(monitor,5000);
            assertNotNull(journey);getInstrumentation().waitForIdleSync();
        }finally{getInstrumentation().removeMonitor(monitor);}
        assertEquals(expected,((EditText)journey.editor.findViewById(R.id.journey_action_input)).getText().toString());
        assertNull(journeys.entry(friend,day));
    }

    public void testSavedPlanWithoutReviewRequestDoesNotOpenEditor() throws Throwable {
        journeys.savePlan(friend,day,"Original plan","","",1);
        journey=(JourneyActivity)getInstrumentation().startActivitySync(new Intent(
                getInstrumentation().getTargetContext(),JourneyActivity.class)
                .putExtra("friend_id",friend).putExtra("adventure_action","Unused suggestion")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        getInstrumentation().waitForIdleSync();
        assertNull(journey.editor);
        assertEquals("Original plan",journeys.entry(friend,day).action);
        assertEquals("planned",journeys.entry(friend,day).outcome);
    }

    public void testReviewedTodayDoesNotOpenAnotherReviewFromMission() throws Throwable {
        journeys.savePlan(friend,day,"Original plan","","",1);
        journeys.review(friend,day,"done","Original reflection",2);
        launch();openJourney();
        assertNull(journey.editor);
        assertEquals("Original plan",journeys.entry(friend,day).action);
        assertEquals("done",journeys.entry(friend,day).outcome);
        assertEquals("Original reflection",journeys.entry(friend,day).note);
    }
}
