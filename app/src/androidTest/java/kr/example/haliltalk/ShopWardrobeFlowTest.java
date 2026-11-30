package kr.example.haliltalk;

import android.app.AlertDialog;
import android.app.Instrumentation;
import android.content.ContentValues;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.view.View;
import android.view.ViewGroup;
import java.util.ArrayList;
import kr.example.haliltalk.data.FriendsDatabase;
import kr.example.haliltalk.shop.DemoShopStore;

/** Catalog choices and purchases must not save a wardrobe draft. */
public final class ShopWardrobeFlowTest extends GuestActivityTestCase {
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

    public void testCatalogChoiceKeepsOtherWardrobeDraftAndFriendUntilExplicitSave() throws Throwable {
        friends=new FriendsDatabase(getInstrumentation().getTargetContext()).getWritableDatabase();
        int friend=addFriend("return"),other=addFriend("newest");
        wardrobe=(CustomizationActivity)getInstrumentation().startActivitySync(intent(CustomizationActivity.class).putExtra("friend_id",friend));
        awaitWindowFocus(wardrobe.getWindow());
        runTestOnUiThread(()->{
            assertNull(wardrobe.findViewById(R.id.nav_shop));
            assertTrue(wardrobe.findViewById(R.id.nav_customize).isSelected());
            wardrobe.appearance[0]="video";wardrobe.scene="park";wardrobe.render();
            ViewGroup tabs=wardrobe.findViewById(R.id.wardrobe_tabs);
            assertTrue(tabs.getChildAt(4).performClick());
            View item=wardrobe.findViewById(R.id.wardrobe_items).findViewWithTag("coffee_cup");
            assertNotNull(item);assertTrue(item.performClick());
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
    }

    public void testLockedCatalogPreviewAndFavoriteDoNotBuyButConfirmationUnlocksDraft() throws Throwable {
        android.content.Context context=getInstrumentation().getTargetContext();
        friends=new FriendsDatabase(context).getWritableDatabase();
        int friend=addFriend("catalog");
        wardrobe=(CustomizationActivity)getInstrumentation().startActivitySync(
                intent(CustomizationActivity.class).putExtra("friend_id",friend));
        awaitWindowFocus(wardrobe.getWindow());
        try(SQLiteDatabase isolated=SQLiteDatabase.create(null)){
            new FriendsDatabase(context).onCreate(isolated);
            DemoShopStore initialStore=wardrobe.store;
            DemoShopStore wallet=new DemoShopStore(isolated);
            try{
                runTestOnUiThread(()->{
                    wardrobe.store=wallet;wardrobe.render();
                    ViewGroup inventory=wardrobe.findViewById(R.id.wardrobe_items);
                    View item=inventory.findViewWithTag("crown");
                    assertNotNull(item);assertTrue(item.performClick());
                    assertEquals(View.VISIBLE,item.findViewById(R.id.choice_lock).getVisibility());
                    assertTrue(wardrobe.findViewById(R.id.wardrobe_preview_only).isShown());
                    assertFalse(wardrobe.hasChanges());
                    assertEquals(500,wallet.balance());
                    kr.example.haliltalk.shop.ShopCollectionStore collection=
                            new kr.example.haliltalk.shop.ShopCollectionStore(friends);
                    boolean alreadyFavorite=collection.favorites().contains("crown");
                    try{
                        View heart=wardrobe.findViewById(R.id.wardrobe_favorite_item);
                        assertTrue(heart.performClick());
                        if(alreadyFavorite)assertTrue(heart.performClick());
                        assertTrue(collection.favorites().contains("crown"));
                        assertTrue(wardrobe.findViewById(R.id.wardrobe_favorites).performClick());
                        assertNotNull(inventory.findViewWithTag("crown"));
                        assertNull(inventory.findViewWithTag("none"));
                        assertTrue(wardrobe.findViewById(R.id.wardrobe_favorites).performClick());
                        assertEquals(500,wallet.balance());assertFalse(wallet.owns("crown"));
                    }finally{collection.setFavorite("crown",alreadyFavorite);}
                });
                EnhancementCapture.capture(getInstrumentation(),wardrobe.getWindow(),"wardrobe-locked-preview");
                runTestOnUiThread(()->{
                    assertTrue(wardrobe.findViewById(R.id.wardrobe_buy).performClick());
                    assertTrue(wardrobe.ownershipDialog.isShowing());
                    wardrobe.ownershipDialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
                    assertEquals(500,wallet.balance());assertFalse(wallet.owns("crown"));
                    assertTrue(wardrobe.findViewById(R.id.wardrobe_buy).performClick());
                    wardrobe.ownershipDialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
                    assertTrue(wallet.owns("crown"));assertEquals(410,wallet.balance());
                    assertEquals("crown",wardrobe.appearance[1]);assertTrue(wardrobe.hasChanges());
                    assertFalse(wardrobe.findViewById(R.id.wardrobe_preview_only).isShown());
                    assertFalse(wardrobe.findViewById(R.id.wardrobe_buy).isShown());
                    try(Cursor receipt=isolated.rawQuery("SELECT price FROM purchases WHERE item_id='crown'",null)){
                        assertTrue(receipt.moveToFirst());assertEquals(90,receipt.getInt(0));assertFalse(receipt.moveToNext());
                    }
                });
                try(Cursor appearance=friends.rawQuery("SELECT hat FROM appearance WHERE friend=?",
                        new String[]{String.valueOf(friend)})){
                    assertTrue(appearance.moveToFirst());assertEquals("beret",appearance.getString(0));
                }
            }finally{runTestOnUiThread(()->wardrobe.store=initialStore);}
        }
    }

    @Override protected void tearDown() throws Exception {
        try {
            getInstrumentation().runOnMainSync(()->{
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
