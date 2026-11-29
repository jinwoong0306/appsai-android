package kr.example.haliltalk;

import android.app.AlertDialog;
import android.app.Instrumentation;
import android.database.sqlite.SQLiteDatabase;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Disk-source wishlist purchase and earning-link coverage using the main fixture. */
public final class CollectionActionFlowTest extends ShopFixtureTest {
    private SQLiteDatabase originalDatabase;
    private AdventureActivity adventure;

    @Override protected void setUp() throws Exception {
        super.setUp();
        getInstrumentation().runOnMainSync(()->{
            originalDatabase=activity.db;activity.db=fixture;
            activity.collectionWishlistOpen=true;activity.renderCollection();
        });
    }

    public void testSetRevealPurchaseCompletionAndOwnedAction() throws Throwable {
        runTestOnUiThread(()->{
            activity.header.findViewById(R.id.collection_set).performClick();
            assertEquals("crown",activity.collectionStore.target());
            assertEquals("crown",activity.selected);assertEquals(500,activity.store.balance());
            assertFalse(activity.store.owns("crown"));assertNull(activity.purchaseDialog);
            activity.theme=4;activity.category=5;activity.ownership=1;activity.refresh();
            assertNull(activity.selected);assertEquals("crown",activity.collectionStore.target());
        });
        runTestOnUiThread(()->{
            activity.header.findViewById(R.id.collection_reveal).performClick();
            assertEquals("crown",activity.selected);assertEquals(0,activity.theme);
            assertEquals(0,activity.category);assertEquals(0,activity.ownership);
            assertTrue(activity.visibleItems.contains("crown"));assertNull(activity.purchaseDialog);
            activity.header.findViewById(R.id.collection_action).performClick();
            assertTrue(activity.purchaseDialog.isShowing());assertEquals(500,activity.store.balance());
        });
        runTestOnUiThread(()->{
            activity.purchaseDialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
        });
        getInstrumentation().waitForIdleSync();
        runTestOnUiThread(()->{
            assertFalse(activity.store.owns("crown"));assertEquals(500,activity.store.balance());
            activity.header.findViewById(R.id.collection_action).performClick();
            assertTrue(activity.purchaseDialog.isShowing());
            activity.purchaseDialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            assertTrue(activity.store.owns("crown"));assertEquals(410,activity.store.balance());
            assertEquals("crown",activity.collectionStore.target());
            assertEquals(activity.getString(R.string.collection_owned,
                    kr.example.haliltalk.character.CharacterCatalog.itemName("crown")),
                    ((TextView)activity.header.findViewById(R.id.collection_target)).getText().toString());
            LinearLayout album=activity.header.findViewById(R.id.collection_album);
            assertEquals(activity.getString(R.string.collection_progress,1,11),
                    ((TextView)album.getChildAt(2).findViewById(R.id.collection_progress)).getText().toString());
        });
        runTestOnUiThread(()->{
            activity.header.findViewById(R.id.collection_action).performClick();
            assertTrue(activity.friendDialog.isShowing());
            assertEquals("crown",activity.selected);assertEquals(410,activity.store.balance());
        });
    }

    public void testQuestLinkCarriesExistingFriendWithoutClaimingCoins() throws Throwable {
        runTestOnUiThread(()->{
            fixture.execSQL("INSERT INTO friends(id,package,name,personality,xp) VALUES(42,'qa.shop.quest','Quest friend','Friendly',0)");
            activity.friendId=42;
            activity.header.findViewById(R.id.collection_set).performClick();
            fixture.execSQL("UPDATE demo_wallet SET balance=20");activity.refresh();
        });
        Instrumentation.ActivityMonitor monitor=getInstrumentation().addMonitor(AdventureActivity.class.getName(),null,false);
        try{
            runTestOnUiThread(()->activity.header.findViewById(R.id.collection_earn).performClick());
            adventure=(AdventureActivity)getInstrumentation().waitForMonitorWithTimeout(monitor,5000);
            assertNotNull(adventure);getInstrumentation().waitForIdleSync();
            assertEquals(42,adventure.getIntent().getIntExtra("friend_id",0));
            assertEquals(20,activity.store.balance());assertEquals("crown",activity.collectionStore.target());
            assertFalse(activity.store.owns("crown"));
                runTestOnUiThread(()->adventure.finish());
            getInstrumentation().waitForIdleSync();
        }finally{getInstrumentation().removeMonitor(monitor);}
        Instrumentation.ActivityMonitor withoutFriend=getInstrumentation().addMonitor(AdventureActivity.class.getName(),null,false);
        try{
            runTestOnUiThread(()->{
                activity.friendId=99;
                activity.header.findViewById(R.id.collection_earn).performClick();
            });
            adventure=(AdventureActivity)getInstrumentation().waitForMonitorWithTimeout(withoutFriend,5000);
            assertNotNull(adventure);getInstrumentation().waitForIdleSync();
            assertFalse(adventure.getIntent().hasExtra("friend_id"));
            assertEquals(20,activity.store.balance());assertEquals("crown",activity.collectionStore.target());
        }finally{getInstrumentation().removeMonitor(withoutFriend);}
    }

    @Override protected void tearDown() throws Exception {
        try {
            getInstrumentation().runOnMainSync(()->{
                if(adventure!=null&&!adventure.isDestroyed())adventure.finish();
                if(activity!=null&&originalDatabase!=null)activity.db=originalDatabase;
            });
        } finally {super.tearDown();}
    }
}
