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

    public void testPurchaseWritesLedgerAndKeepsCategoryItemReadyToWear() throws Throwable {
        runTestOnUiThread(()->{
            activity.header.findViewById(R.id.shop_categories).findViewWithTag("hat").performClick();
            activity.findViewById(R.id.shop_buy).performClick();
            activity.purchaseDialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            assertEquals("crown",activity.selected);assertEquals(1,activity.category);
            assertTrue(activity.visibleItems.contains("crown"));assertTrue(activity.store.owns("crown"));
            assertEquals(410,activity.store.balance());
            assertEquals(2,activity.store.history().size());
            kr.example.haliltalk.shop.CoinLedger.Entry purchase=
                    activity.store.history().get(0);
            assertEquals("purchase:crown",purchase.eventKey);assertEquals(-90,purchase.amount);
            assertEquals(410,purchase.balance);
            SQLiteDatabase original=activity.db;
            try{
                activity.db=fixture;activity.findViewById(R.id.shop_buy).performClick();
                assertTrue(activity.friendDialog.isShowing());assertEquals(410,activity.store.balance());
                assertFalse(activity.purchaseDialog.isShowing());
            }finally{activity.db=original;}
        });
    }

    public void testToolbarHeartsFilterOnlyActiveCategoryWithoutOldShopPanels() throws Throwable {
        runTestOnUiThread(()->{
            activity.collectionStore.setFavorite("crown",true);activity.collectionStore.setFavorite("coffee_cup",true);
            activity.category=5;activity.renderCategories();activity.refresh();
            activity.findViewById(R.id.shop_favorites_toggle).performClick();
            assertTrue(activity.favoritesOnly);assertEquals(1,activity.visibleItems.size());assertEquals("coffee_cup",activity.visibleItems.get(0));
            View row=activity.adapter.getView(0,null,(ListView)activity.findViewById(R.id.shop_list));
            assertNotNull(row.findViewById(R.id.shop_row_character));assertNotNull(row.findViewById(R.id.shop_row_name));
            assertNotNull(row.findViewById(R.id.shop_row_price));assertTrue(row.findViewById(R.id.shop_row_favorite).isSelected());
            row.findViewById(R.id.shop_row_favorite).performClick();
            assertTrue(activity.visibleItems.isEmpty());assertTrue(activity.collectionStore.favorites().contains("crown"));
            assertFalse(activity.collectionStore.favorites().contains("coffee_cup"));
            for(String name:new String[]{"shop_filters","shop_stage","shop_preview","shop_character","collection_album","collection_target","collection_earn","shop_history"}){
                int id=getInstrumentation().getTargetContext().getResources().getIdentifier(name,"id",getInstrumentation().getTargetContext().getPackageName());
                assertTrue(name,id==0||activity.findViewById(id)==null);
            }
            assertEquals(500,activity.store.balance());assertEquals(0L,android.database.DatabaseUtils.queryNumEntries(fixture,"purchases"));
            assertEquals(0L,android.database.DatabaseUtils.queryNumEntries(fixture,"appearance"));assertEquals(1,activity.store.history().size());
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


    public void testInvalidLegacyTargetCannotPartiallyMigrateOrChargeFromHearts() throws Throwable {
        runTestOnUiThread(()->{
            fixture.execSQL("DROP TABLE shop_favorites");
            fixture.execSQL("INSERT OR REPLACE INTO shop_wishlist(singleton,item) VALUES(1,'invalid-accessory')");
            activity.refresh();assertFalse(activity.favoritesLoaded);
            View row=activity.adapter.getView(activity.visibleItems.indexOf("crown"),null,(ListView)activity.findViewById(R.id.shop_list));
            assertFalse(row.findViewById(R.id.shop_row_favorite).isEnabled());
            try(Cursor rows=fixture.rawQuery("SELECT name FROM sqlite_master WHERE name='shop_favorites'",null)) {assertEquals(0,rows.getCount());}
            activity.toggleFavorite("crown");assertNull(activity.purchaseDialog);
            assertEquals(500,activity.store.balance());assertEquals(0L,android.database.DatabaseUtils.queryNumEntries(fixture,"purchases"));
            activity.collectionStore.setTarget("crown");activity.refresh();
            assertTrue(activity.favoritesLoaded);assertTrue(activity.collectionStore.favorites().contains("crown"));
            assertEquals(500,activity.store.balance());assertEquals(0L,android.database.DatabaseUtils.queryNumEntries(fixture,"purchases"));
        });
    }
}
