package kr.example.haliltalk;

import android.app.AlertDialog;
import android.app.Instrumentation;
import android.content.ContentValues;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.view.View;
import android.view.ViewTreeObserver;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import kr.example.haliltalk.data.FriendsDatabase;

/** Existing disk-source shop/wardrobe drafts plus the shared tab-return contract. */
public final class ShopWardrobeFlowTest extends GuestActivityTestCase {
    private ShopActivity shop;
    private CustomizationActivity wardrobe;
    private SQLiteDatabase friends;
    private final ArrayList<Integer> createdFriends=new ArrayList<>();

    private Intent intent(Class<?> target){
        return new Intent().setClass(getInstrumentation().getTargetContext(),target)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    private int addFriend(String suffix){
        ContentValues values=new ContentValues();
        values.put("package","test.shop.enhancement."+suffix+"."+System.nanoTime());
        values.put("name","상점 검증 친구");values.put("personality","다정한 친구");values.put("xp",17);
        int id=(int)friends.insertOrThrow("friends",null,values);createdFriends.add(id);
        friends.execSQL("INSERT INTO appearance(friend,character,hat,face,body,back,prop) VALUES(?,'reading','beret','round_glasses','none','none','none')",new Object[]{id});
        return id;
    }

    private void assertSaved(int id,String character,String prop){
        try(Cursor cursor=friends.rawQuery("SELECT character,hat,face,prop FROM appearance WHERE friend=?",new String[]{""+id})){
            assertTrue(cursor.moveToFirst());assertEquals(character,cursor.getString(0));
            assertEquals("beret",cursor.getString(1));assertEquals("round_glasses",cursor.getString(2));
            assertEquals(prop,cursor.getString(3));
        }
    }

    public void testOwnedIncomingItemIsInitialDraftOnlyAndRecreationDoesNotReapply() throws Throwable {
        friends=new FriendsDatabase(getInstrumentation().getTargetContext()).getWritableDatabase();
        int friend=addFriend("initial");addFriend("other");
        wardrobe=(CustomizationActivity)getInstrumentation().startActivitySync(intent(CustomizationActivity.class)
                .putExtra("friend_id",friend).putExtra("item_id","coffee_cup"));
        getInstrumentation().waitForIdleSync();
        runTestOnUiThread(()->{
            assertEquals(friend,wardrobe.friendId);assertEquals("coffee_cup",wardrobe.appearance[5]);
            assertEquals("beret",wardrobe.appearance[1]);assertTrue(wardrobe.hasChanges());
        });
        EnhancementCapture.capture(getInstrumentation(),wardrobe.getWindow(),"shop-wardrobe-incoming-draft");
        runTestOnUiThread(()->{
            wardrobe.appearance[5]="gamepad";wardrobe.render();
        });
        assertSaved(friend,"reading","none");
        Instrumentation.ActivityMonitor monitor=getInstrumentation().addMonitor(CustomizationActivity.class.getName(),null,false);
        try{
            runTestOnUiThread(()->wardrobe.recreate());
            wardrobe=(CustomizationActivity)getInstrumentation().waitForMonitorWithTimeout(monitor,5000);
            assertNotNull(wardrobe);getInstrumentation().waitForIdleSync();
            runTestOnUiThread(()->{
                assertEquals(friend,wardrobe.friendId);assertEquals("gamepad",wardrobe.appearance[5]);
                assertTrue(wardrobe.hasChanges());wardrobe.onBackPressed();
                assertTrue(wardrobe.discardDialog.isShowing());
                wardrobe.discardDialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
                assertEquals("gamepad",wardrobe.appearance[5]);
            });
            assertSaved(friend,"reading","none");
            EnhancementCapture.capture(getInstrumentation(),wardrobe.getWindow(),"shop-wardrobe-restored-draft");
            runTestOnUiThread(()->wardrobe.findViewById(R.id.wardrobe_save).performClick());
            assertSaved(friend,"reading","gamepad");
        }finally{getInstrumentation().removeMonitor(monitor);}
    }

    public void testShopResultKeepsDirtyWardrobeAndFriendUntilExplicitSave() throws Throwable {
        friends=new FriendsDatabase(getInstrumentation().getTargetContext()).getWritableDatabase();
        int friend=addFriend("return"),other=addFriend("newest");
        wardrobe=(CustomizationActivity)getInstrumentation().startActivitySync(intent(CustomizationActivity.class).putExtra("friend_id",friend));
        awaitWindowFocus(wardrobe.getWindow());
        Instrumentation.ActivityMonitor monitor=getInstrumentation().addMonitor(ShopActivity.class.getName(),null,false);
        try{
            runTestOnUiThread(()->{
                wardrobe.appearance[0]="video";wardrobe.scene="park";wardrobe.render();
                wardrobe.openShop("coffee_cup");
            });
            shop=(ShopActivity)getInstrumentation().waitForMonitorWithTimeout(monitor,5000);
            assertNotNull(shop);awaitWindowFocus(shop.getWindow());
            assertEquals(friend,shop.getIntent().getIntExtra("friend_id",0));
            assertEquals("coffee_cup",shop.getIntent().getStringExtra("item_id"));
            CountDownLatch returned=new CountDownLatch(1);
            View decor=wardrobe.getWindow().getDecorView();
            ViewTreeObserver.OnWindowFocusChangeListener listener=focused->{if(focused)returned.countDown();};
            runTestOnUiThread(()->decor.getViewTreeObserver().addOnWindowFocusChangeListener(listener));
            try{
                runTestOnUiThread(()->shop.findViewById(R.id.shop_buy).performClick());
                assertTrue(returned.await(5,TimeUnit.SECONDS));
            }finally{runTestOnUiThread(()->decor.getViewTreeObserver().removeOnWindowFocusChangeListener(listener));}
            getInstrumentation().waitForIdleSync();
            runTestOnUiThread(()->{
                assertEquals(friend,wardrobe.friendId);assertEquals("video",wardrobe.appearance[0]);
                assertEquals("coffee_cup",wardrobe.appearance[5]);assertEquals("park",wardrobe.scene);
                assertTrue(wardrobe.hasChanges());
            });
            assertSaved(friend,"reading","none");
            assertSaved(other,"reading","none");
            assertEquals("none",wardrobe.scenePreferences.getString(wardrobe.friendPackage,"none"));
            EnhancementCapture.capture(getInstrumentation(),wardrobe.getWindow(),"shop-wardrobe-return-keeps-draft");
            runTestOnUiThread(()->wardrobe.findViewById(R.id.wardrobe_save).performClick());
            assertSaved(friend,"video","coffee_cup");
            assertSaved(other,"reading","none");
            assertEquals("park",wardrobe.scenePreferences.getString(wardrobe.friendPackage,"none"));
        }finally{getInstrumentation().removeMonitor(monitor);}
    }

    public void testShopTabReturnsToOriginalUnsavedWardrobe() throws Throwable {
        friends=new FriendsDatabase(getInstrumentation().getTargetContext()).getWritableDatabase();
        int friend=addFriend("tab-return");
        wardrobe=(CustomizationActivity)getInstrumentation().startActivitySync(
                intent(CustomizationActivity.class).putExtra("friend_id",friend));
        awaitWindowFocus(wardrobe.getWindow());
        int balance=wardrobe.store.balance();
        Instrumentation.ActivityMonitor monitor=getInstrumentation().addMonitor(ShopActivity.class.getName(),null,false);
        try {
            runTestOnUiThread(()->{
                wardrobe.appearance[0]="video";wardrobe.scene="park";wardrobe.render();
                wardrobe.findViewById(R.id.nav_shop).performClick();
            });
            shop=(ShopActivity)getInstrumentation().waitForMonitorWithTimeout(monitor,5000);
            assertNotNull(shop);awaitWindowFocus(shop.getWindow());
            assertTrue((shop.getIntent().getFlags()&Intent.FLAG_ACTIVITY_NO_ANIMATION)!=0);
            assertTrue(shop.getIntent().getBooleanExtra("wardrobe_return",false));
            runTestOnUiThread(()->shop.findViewById(R.id.nav_customize).performClick());
            awaitWindowFocus(wardrobe.getWindow());
            getInstrumentation().waitForIdleSync();
            runTestOnUiThread(()->{
                assertTrue(shop.isFinishing());assertFalse(wardrobe.isFinishing());
                assertEquals(friend,wardrobe.friendId);assertEquals("video",wardrobe.appearance[0]);
                assertEquals("park",wardrobe.scene);assertTrue(wardrobe.hasChanges());
                assertEquals(balance,wardrobe.store.balance());
                assertTrue(wardrobe.findViewById(R.id.nav_customize).isSelected());
                assertEquals(4,((android.widget.LinearLayout)wardrobe.findViewById(R.id.bottom_navigation)).getChildCount());
            });
            assertSaved(friend,"reading","none");
        } finally {getInstrumentation().removeMonitor(monitor);}
    }

    @Override protected void tearDown() throws Exception {
        try {
            getInstrumentation().runOnMainSync(()->{
                if(shop!=null&&!shop.isDestroyed())shop.finish();
                if(wardrobe!=null&&!wardrobe.isDestroyed())wardrobe.finish();
            });
            getInstrumentation().waitForIdleSync();
            if(friends!=null){
                for(int id:createdFriends){
                    try(Cursor cursor=friends.rawQuery("SELECT package FROM friends WHERE id=?",new String[]{""+id})){
                        if(cursor.moveToFirst()&&wardrobe!=null)
                            assertTrue(wardrobe.scenePreferences.edit().remove(cursor.getString(0)).commit());
                    }
                    friends.delete("friends","id=?",new String[]{""+id});
                }
                friends.close();
            }
        } finally {super.tearDown();}
    }
}
