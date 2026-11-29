package kr.example.haliltalk;

import android.app.AlertDialog;
import android.app.Instrumentation;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.view.View;
import android.widget.ListView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Disk-source shop regressions adapted to the main isolated SQLite fixture. */
public final class LocalShopUiTest extends ShopFixtureTest {
    public void testSqlitePurchaseFailureRollsBackAndSameConfirmationRetries() throws Throwable {
        runTestOnUiThread(()->{
            fixture.execSQL("CREATE TRIGGER shop_reject BEFORE INSERT ON purchases BEGIN SELECT RAISE(ABORT,'test'); END");
            activity.findViewById(R.id.shop_buy).performClick();
        });
        EnhancementCapture.capture(getInstrumentation(),activity.purchaseDialog.getWindow(),"activity-confirm-cost-and-balance");
        runTestOnUiThread(()->{
            AlertDialog confirmation=activity.purchaseDialog;
            confirmation.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            assertTrue(confirmation.isShowing());assertEquals("crown",activity.selected);
            assertEquals(500,activity.store.balance());assertFalse(activity.store.owns("crown"));
            try(Cursor cursor=fixture.rawQuery("SELECT COUNT(*) FROM purchases",null)){
                assertTrue(cursor.moveToFirst());assertEquals(0,cursor.getInt(0));
            }
            assertTrue(confirmation.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled());
        });
        EnhancementCapture.capture(getInstrumentation(),activity.purchaseDialog.getWindow(),"activity-purchase-error-retry");
        runTestOnUiThread(()->{
            AlertDialog confirmation=activity.purchaseDialog;
            fixture.execSQL("DROP TRIGGER shop_reject");
            confirmation.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            assertFalse(confirmation.isShowing());assertEquals(410,activity.store.balance());
            assertTrue(activity.store.owns("crown"));assertEquals("crown",activity.selected);
            assertTrue(activity.findViewById(R.id.shop_buy).isEnabled());
            activity.confirmPurchase();assertEquals(410,activity.store.balance());
        });
        EnhancementCapture.capture(getInstrumentation(),activity.getWindow(),"activity-owned-after-retry");
    }

    public void testChangedBalanceNeedsNewConfirmationAndChangedDatabaseCannotPurchase() throws Throwable {
        runTestOnUiThread(()->{
            activity.confirmPurchase();
            fixture.execSQL("UPDATE demo_wallet SET balance=450");
            activity.purchaseDialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            assertEquals(450,activity.store.balance());assertFalse(activity.store.owns("crown"));
            assertTrue(activity.purchaseDialog.isShowing());
            SQLiteDatabase original=activity.db;
            try{
                activity.db=fixture;
                activity.purchaseDialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
                assertEquals(450,activity.store.balance());assertFalse(activity.store.owns("crown"));
            }finally{activity.db=original;}
            fixture.execSQL("UPDATE demo_wallet SET balance=50");
            activity.purchaseDialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            assertFalse(activity.purchaseDialog.isShowing());
            assertEquals(50,activity.store.balance());assertFalse(activity.store.owns("crown"));
            fixture.execSQL("UPDATE demo_wallet SET balance=450");
            activity.refresh();activity.confirmPurchase();
            activity.purchaseDialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            assertEquals(360,activity.store.balance());assertTrue(activity.store.owns("crown"));
        });
    }

    public void testHistoryUsesActualLedgerAndPurchaseKeepsFilteredItemReadyToWear() throws Throwable {
        runTestOnUiThread(()->{
            assertEquals(View.GONE,activity.header.findViewById(R.id.collection_wishlist).getVisibility());
            assertEquals(View.GONE,activity.header.findViewById(R.id.collection_album).getVisibility());
            activity.ownership=2;activity.refresh();activity.selected="crown";activity.refresh();
            activity.findViewById(R.id.shop_buy).performClick();
            activity.purchaseDialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            assertEquals("crown",activity.selected);assertEquals(0,activity.ownership);
            assertTrue(activity.visibleItems.contains("crown"));assertTrue(activity.store.owns("crown"));
            assertEquals(410,activity.store.balance());
            activity.header.findViewById(R.id.shop_history).performClick();
            assertTrue(activity.historyDialog.isShowing());
            ListView history=activity.historyDialog.findViewById(R.id.shop_history_list);
            assertNotNull(history);assertEquals(2,history.getCount());
            kr.example.haliltalk.shop.CoinLedger.Entry purchase=
                    (kr.example.haliltalk.shop.CoinLedger.Entry)history.getAdapter().getItem(0);
            assertEquals("purchase:crown",purchase.eventKey);assertEquals(-90,purchase.amount);
            assertEquals(410,purchase.balance);
            View row=history.getAdapter().getView(0,null,history);
            assertEquals("purchase:crown",row.getTag());
            assertFalse(history.getAdapter().isEnabled(0));
            activity.historyDialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            SQLiteDatabase original=activity.db;
            try{
                activity.db=fixture;activity.findViewById(R.id.shop_buy).performClick();
                assertTrue(activity.friendDialog.isShowing());assertEquals(410,activity.store.balance());
                assertFalse(activity.purchaseDialog.isShowing());
            }finally{activity.db=original;}
        });
    }

    public void testAlbumProgressMissingDiscoveryAndThemeOpen() throws Throwable {
        runTestOnUiThread(()->{
            activity.header.findViewById(R.id.collection_album_toggle).performClick();
            LinearLayout album=activity.header.findViewById(R.id.collection_album);
            assertEquals(4,album.getChildCount());
            int[] owned={4,4,0,0},total={6,7,11,6};
            for(int i=0;i<4;i++){
                View card=album.getChildAt(i);
                assertEquals(activity.getString(R.string.collection_progress,owned[i],total[i]),
                        ((TextView)card.findViewById(R.id.collection_progress)).getText().toString());
                assertTrue(card.findViewById(R.id.collection_discover).isEnabled());
            }
        });
        LinearLayout album=activity.header.findViewById(R.id.collection_album);
        runTestOnUiThread(()->{
            album.getChildAt(3).findViewById(R.id.collection_discover).performClick();
            assertEquals(4,activity.theme);assertEquals(2,activity.ownership);assertEquals(0,activity.category);
            for(String item:activity.visibleItems){
                assertEquals(4,kr.example.haliltalk.shop.ShopCatalog.themeFor(item));assertFalse(activity.store.owns(item));
            }
            activity.category=5;activity.ownership=1;activity.refresh();assertNull(activity.selected);
            assertFalse(activity.header.findViewById(R.id.collection_set).isEnabled());
            activity.openCollectionTheme(3,false);
            assertEquals(3,activity.theme);assertEquals(0,activity.category);assertEquals(0,activity.ownership);
            assertEquals(11,activity.visibleItems.size());assertEquals(500,activity.store.balance());
        });
    }

    public void testAccountExitCannotChargeAnOpenConfirmation() throws Throwable {
        android.content.SharedPreferences session=getInstrumentation().getTargetContext().getSharedPreferences("account_session",0);
        try{
            runTestOnUiThread(()->activity.confirmPurchase());
            assertTrue(session.edit().putBoolean("guest_entered",false).commit());
            runTestOnUiThread(()->{
                activity.purchaseDialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
                assertTrue(activity.purchaseDialog.isShowing());
                assertEquals(500,activity.store.balance());assertFalse(activity.store.owns("crown"));
            });
        }finally{assertTrue(session.edit().putBoolean("guest_entered",true).commit());}
    }

    public void testFriendlessOwnedActionOffersAppPicker() throws Throwable {
        Instrumentation.ActivityMonitor monitor=getInstrumentation().addMonitor(MainActivity.class.getName(),
                new Instrumentation.ActivityResult(0,null),true);
        SQLiteDatabase original=activity.db;
        try{
            runTestOnUiThread(()->{
                activity.db=fixture;activity.selected="coffee_cup";activity.refresh();
                activity.findViewById(R.id.shop_buy).performClick();
                assertTrue(activity.friendDialog.isShowing());
                assertTrue(activity.friendDialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled());
            });
            EnhancementCapture.capture(getInstrumentation(),activity.friendDialog.getWindow(),"shop-friendless-add-action");
            runTestOnUiThread(()->{
                activity.db=original;
                activity.friendDialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            });
            getInstrumentation().waitForIdleSync();assertEquals(1,monitor.getHits());
        }finally{
            getInstrumentation().removeMonitor(monitor);
            runTestOnUiThread(()->activity.db=original);
        }
    }

}
