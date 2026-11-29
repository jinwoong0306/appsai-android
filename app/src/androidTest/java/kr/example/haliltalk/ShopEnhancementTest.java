package kr.example.haliltalk;

import android.app.Instrumentation;
import android.content.Intent;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.Spinner;
import android.widget.TextView;
import kr.example.haliltalk.data.FriendsDatabase;
import kr.example.haliltalk.character.CharacterCatalog;
import kr.example.haliltalk.shop.DemoShopStore;
import kr.example.haliltalk.shop.ShopCollectionStore;

public final class ShopEnhancementTest extends ShopFixtureTest {
    public void testLedgerHistoryRemainsReadOnlyAfterShopPanelsAreRemoved() throws Throwable {
        assertEquals(DemoShopStore.PurchaseResult.PURCHASED,wallet.purchase("crown"));
        java.util.List<kr.example.haliltalk.shop.CoinLedger.Entry> rows=wallet.history();
        assertEquals(2,rows.size());assertEquals("purchase",rows.get(0).source);
        assertEquals(-90,rows.get(0).amount);assertEquals(410,rows.get(0).balance);
        assertEquals("starter",rows.get(1).source);assertEquals(500,rows.get(1).amount);
        assertEquals(500,rows.get(1).balance);assertNotNull(rows.get(1).createdAt);assertTrue(rows.get(1).createdAt>0);
        runTestOnUiThread(()->activity.refresh());
        assertEquals(410,wallet.balance());assertEquals(1L,DatabaseUtils.queryNumEntries(fixture,"purchases"));
        assertEquals(2L,DatabaseUtils.queryNumEntries(fixture,"coin_ledger"));
    }

    public void testLedgerReadFailureRetriesAndStaleSessionCannotToggleHearts() throws Throwable {
        fixture.execSQL("ALTER TABLE coin_ledger RENAME TO hidden_ledger");
        try{wallet.history();fail("Ledger read errors must propagate without repair");}
        catch(android.database.sqlite.SQLiteException expected){}
        assertEquals(500,wallet.balance());assertEquals(8L,DatabaseUtils.queryNumEntries(fixture,"owned_items"));
        fixture.execSQL("ALTER TABLE hidden_ledger RENAME TO coin_ledger");
        assertEquals(1,wallet.history().size());
        runTestOnUiThread(()->{
            long generation=activity.openedGeneration;
            try{activity.openedGeneration=generation-1;activity.toggleFavorite("crown");
                assertFalse(activity.collectionStore.favorites().contains("crown"));activity.confirmPurchase();assertNull(activity.purchaseDialog);
            }finally{activity.openedGeneration=generation;}
        });
        assertEquals(500,wallet.balance());assertEquals(0L,DatabaseUtils.queryNumEntries(fixture,"purchases"));
    }

    public void testCatalogHeaderAndRowsRemainScrollable() throws Throwable {
        boolean touchMode=activity.getWindow().getDecorView().isInTouchMode();
        getInstrumentation().setInTouchMode(true);
        try {
        EnhancementCapture.capture(getInstrumentation(),activity.getWindow(),"shop-overview");
        runTestOnUiThread(()->{
            ListView list=activity.findViewById(R.id.shop_list);
            assertEquals(31,list.getCount());
            list.smoothScrollToPositionFromTop(0,-Math.max(0,activity.header.getHeight()-list.getHeight()),0);
        });
        EnhancementCapture.capture(getInstrumentation(),activity.getWindow(),"shop-categories");
        runTestOnUiThread(()->((ListView)activity.findViewById(R.id.shop_list)).setSelection(30));
        EnhancementCapture.capture(getInstrumentation(),activity.getWindow(),"shop-list-end");
        runTestOnUiThread(()->{
            ListView list=activity.findViewById(R.id.shop_list);
            assertEquals(30,list.getLastVisiblePosition());
            assertEquals(View.VISIBLE,activity.findViewById(R.id.shop_buy).getVisibility());
            assertEquals(activity.selected,activity.findViewById(R.id.shop_action_item).getTag());
        });
        runTestOnUiThread(()->{
            activity.header.findViewById(R.id.shop_categories).findViewWithTag("prop").performClick();
            assertEquals(5,activity.category);assertEquals(4,activity.adapter.getCount());
        });
        EnhancementCapture.capture(getInstrumentation(),activity.getWindow(),"shop-prop-category");
        } finally {getInstrumentation().setInTouchMode(touchMode);}
    }

    public void testEveryCategoryShowsItsAccessoriesAndCannotPurchaseHiddenSelection() throws Throwable {
        runTestOnUiThread(()->{
            String[] slots={"","hat","face","body","back","prop"};
            int[] counts={30,10,6,6,4,4};
            for(int index=0;index<slots.length;index++){
                activity.header.findViewById(R.id.shop_categories).findViewWithTag(slots[index]).performClick();
                assertEquals(index,activity.category);assertEquals(counts[index],activity.adapter.getCount());
                if(index>0)for(String item:activity.visibleItems)
                    assertEquals(slots[index],kr.example.haliltalk.character.CharacterCatalog.slotFor(item));
            }
            assertEquals("crown",activity.selected);activity.confirmPurchase();
            assertNull(activity.purchaseDialog);assertEquals(500,activity.store.balance());
            assertFalse(activity.findViewById(R.id.shop_buy).isEnabled());
            assertEquals(View.GONE,activity.findViewById(R.id.shop_action_item).getVisibility());
            activity.header.findViewById(R.id.shop_categories).findViewWithTag("back").performClick();
            assertEquals(4,activity.adapter.getCount());
            ListView list=activity.findViewById(R.id.shop_list);
            assertEquals(1,list.getHeaderViewsCount());
            View row=activity.adapter.getView(2,null,list);
            assertTrue(row.isFocusable());assertTrue(row.performClick());
            assertEquals("bat_wings",activity.selected);
            fixture.execSQL("UPDATE demo_wallet SET balance=0");
            activity.refresh();assertEquals(4,activity.adapter.getCount());
            assertFalse(activity.findViewById(R.id.shop_buy).isEnabled());
        });
    }

    public void testCategoryHeartFilterAndSelectionSurviveRecreationWithoutPurchase() throws Throwable {
        runTestOnUiThread(()->{
            activity.collectionStore.setFavorite("beret",true);activity.collectionStore.setFavorite("crown",true);
            activity.category=1;activity.selected="beret";activity.favoritesOnly=true;
            activity.renderCategories();activity.refresh();
        });
        recreateShop();
        runTestOnUiThread(()->{
            assertEquals(1,activity.category);assertTrue(activity.favoritesOnly);assertEquals("beret",activity.selected);
            assertTrue(activity.header.findViewById(R.id.shop_categories).findViewWithTag("hat").isSelected());
            assertTrue(activity.findViewById(R.id.shop_favorites_toggle).isSelected());
            assertEquals(2,activity.visibleItems.size());assertTrue(activity.visibleItems.contains("beret"));assertTrue(activity.visibleItems.contains("crown"));
            assertEquals(500,wallet.balance());assertEquals(0L,DatabaseUtils.queryNumEntries(fixture,"purchases"));
        });
    }

    public void testPurchaseStillRequiresConfirmationAfterHeartFiltering() throws Throwable {
        runTestOnUiThread(()->{
            activity.collectionStore.setFavorite("crown",true);activity.category=1;activity.favoritesOnly=true;
            activity.selected="crown";activity.renderCategories();activity.refresh();
            assertEquals(1,activity.visibleItems.size());assertEquals(500,wallet.balance());
            activity.findViewById(R.id.shop_buy).performClick();assertTrue(activity.purchaseDialog.isShowing());
            activity.purchaseDialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).performClick();
            assertEquals(500,wallet.balance());assertFalse(wallet.owns("crown"));
            activity.findViewById(R.id.shop_buy).performClick();activity.purchaseDialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick();
            assertEquals(410,wallet.balance());assertTrue(wallet.owns("crown"));assertEquals("crown",activity.selected);
            assertEquals(1,activity.category);assertTrue(activity.favoritesOnly);assertTrue(activity.visibleItems.contains("crown"));
            assertTrue(activity.collectionStore.favorites().contains("crown"));assertNull(activity.collectionStore.target());
            assertEquals(1L,DatabaseUtils.queryNumEntries(fixture,"purchases"));assertEquals(2,wallet.history().size());
        });
    }
}

/** Real controls and SQLite, with only the stores redirected away from user purchases. */
abstract class ShopFixtureTest extends GuestActivityTestCase {
    ShopActivity activity;
    SQLiteDatabase fixture;
    DemoShopStore wallet;
    ShopCollectionStore wishlist;

    @Override protected void setUp() throws Exception {
        super.setUp();
        fixture=SQLiteDatabase.create(null);
        try(FriendsDatabase helper=new FriendsDatabase(getInstrumentation().getTargetContext())){
            helper.onCreate(fixture);
        }
        wallet=new DemoShopStore(fixture);wishlist=new ShopCollectionStore(fixture);
        activity=(ShopActivity)getInstrumentation().startActivitySync(
                new Intent(getInstrumentation().getTargetContext(),ShopActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        installStores();
    }

    void installStores() {
        getInstrumentation().runOnMainSync(()->{
            activity.store=wallet;activity.collectionStore=wishlist;activity.refresh();
        });
        getInstrumentation().waitForIdleSync();
    }


    void clickHeader(int id) throws Throwable {
        runTestOnUiThread(()->assertTrue(activity.header.findViewById(id).performClick()));
        getInstrumentation().waitForIdleSync();
    }

    void recreateShop() throws Throwable {
        Instrumentation.ActivityMonitor monitor=getInstrumentation().addMonitor(
                ShopActivity.class.getName(),null,false);
        try{
            runTestOnUiThread(()->activity.recreate());
            activity=(ShopActivity)getInstrumentation().waitForMonitorWithTimeout(monitor,5000);
            assertNotNull("Shop recreation must finish",activity);
            installStores();
        }finally{getInstrumentation().removeMonitor(monitor);}
    }

    @Override protected void tearDown() throws Exception {
        try{
            if(activity!=null){
                getInstrumentation().runOnMainSync(()->{
                    ((ListView)activity.findViewById(R.id.shop_list)).setAdapter(null);
                    activity.store=new DemoShopStore(activity.db);
                    activity.collectionStore=new ShopCollectionStore(activity.db);
                    activity.finish();
                });
                getInstrumentation().waitForIdleSync();
            }
            if(fixture!=null)fixture.close();
        }finally{super.tearDown();}
    }
}
