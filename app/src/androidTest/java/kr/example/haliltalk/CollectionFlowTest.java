package kr.example.haliltalk;

import android.app.AlertDialog;
import android.app.Instrumentation;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ListView;
import android.widget.TextView;
import java.util.HashSet;
import java.util.Set;
import kr.example.haliltalk.data.FriendsDatabase;
import kr.example.haliltalk.shop.DemoShopStore;
import kr.example.haliltalk.shop.ShopCollectionStore;

/** Multiple hearts use the catalog in place and never act as a purchase or wardrobe selection. */
public final class CollectionFlowTest extends GuestActivityTestCase {
    private ShopActivity shop;
    private SQLiteDatabase fixture,originalDatabase;
    private DemoShopStore originalStore;
    private ShopCollectionStore originalCollection;
    private Set<String> savedFavorites;
    private boolean originalTouchMode,touchModeSaved;

    private void launch() {
        shop=(ShopActivity)getInstrumentation().startActivitySync(new Intent()
                .setClass(getInstrumentation().getTargetContext(),ShopActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        getInstrumentation().waitForIdleSync();
        if(!touchModeSaved){
            originalTouchMode=shop.getWindow().getDecorView().isInTouchMode();touchModeSaved=true;
        }
        getInstrumentation().setInTouchMode(true);
    }

    private void launchFixture() throws Throwable {
        fixture=SQLiteDatabase.create(null);
        fixture.execSQL("CREATE TABLE appearance(hat TEXT,face TEXT,body TEXT,back TEXT,prop TEXT)");
        fixture.execSQL("CREATE TABLE friends(id INTEGER PRIMARY KEY)");
        DemoShopStore isolated=new DemoShopStore(fixture);
        ShopCollectionStore.createTables(fixture);
        launch();
        runTestOnUiThread(()->{
            originalDatabase=shop.db;originalStore=shop.store;originalCollection=shop.collectionStore;
            shop.db=fixture;shop.store=isolated;shop.collectionStore=new ShopCollectionStore(fixture);
            shop.selected="crown";shop.refresh();
        });
    }

    private View row(String item) {
        int index=shop.visibleItems.indexOf(item);
        assertTrue("Accessory is in the current category: "+item,index>=0);
        return shop.adapter.getView(index,null,shop.findViewById(R.id.shop_list));
    }

    private void heart(String item) {
        assertTrue(row(item).findViewById(R.id.shop_row_favorite).performClick());
    }

    private void category(String slot) {
        assertTrue(shop.header.findViewById(R.id.shop_categories).findViewWithTag(slot).performClick());
    }

    private void capture(String name) throws Exception {
        EnhancementCapture.capture(getInstrumentation(),shop.getWindow(),name,"engagement-v2-qa");
    }

    public void testMultipleRowHeartsDoNotSelectPurchaseOrSpend() throws Throwable {
        launchFixture();
        runTestOnUiThread(()->{
            View first=row("beanie");
            assertTrue(first.isFocusable());assertTrue(first.findViewById(R.id.shop_row_favorite).isFocusable());
            assertTrue(((ListView)shop.findViewById(R.id.shop_list)).getItemsCanFocus());
            assertTrue(((ViewGroup)first).getDescendantFocusability()!=ViewGroup.FOCUS_BLOCK_DESCENDANTS);
            heart("beanie");heart("coffee_cup");
            assertEquals(2,shop.collectionStore.favorites().size());
            assertTrue(shop.collectionStore.favorites().contains("beanie"));
            assertTrue(shop.collectionStore.favorites().contains("coffee_cup"));
            assertTrue(row("beanie").findViewById(R.id.shop_row_favorite).isSelected());
            assertEquals("crown",shop.selected);assertEquals(500,shop.store.balance());
            assertFalse(shop.store.owns("crown"));assertFalse(shop.store.owns("beanie"));
            assertNull(shop.purchaseDialog);assertNull(shop.friendDialog);
            heart("beanie");
            assertEquals(1,shop.collectionStore.favorites().size());
            assertTrue(shop.collectionStore.favorites().contains("coffee_cup"));
            assertFalse(row("beanie").findViewById(R.id.shop_row_favorite).isSelected());
            assertEquals("crown",shop.selected);assertEquals(500,shop.store.balance());
            try(Cursor cursor=fixture.rawQuery("SELECT COUNT(*) FROM purchases",null)){
                assertTrue(cursor.moveToFirst());assertEquals(0,cursor.getInt(0));
            }
        });
        capture("shop-row-hearts");
    }

    public void testToolbarHeartKeepsCategoryAndHiddenPendingSelectionWithoutFallbackPurchase() throws Throwable {
        launchFixture();
        runTestOnUiThread(()->{
            heart("crown");heart("beanie");heart("coffee_cup");
            category("hat");
            shop.findViewById(R.id.shop_favorites_toggle).performClick();
            assertTrue(shop.favoritesOnly);assertEquals(1,shop.category);
            assertEquals(2,shop.adapter.getCount());assertTrue(shop.visibleItems.contains("crown"));
            assertTrue(shop.visibleItems.contains("beanie"));assertFalse(shop.visibleItems.contains("coffee_cup"));
            heart("crown");
            assertEquals("crown",shop.selected);assertEquals(1,shop.adapter.getCount());
            assertEquals("beanie",shop.visibleItems.get(0));
            assertFalse(shop.findViewById(R.id.shop_buy).isEnabled());
            assertEquals(View.GONE,shop.findViewById(R.id.shop_action_item).getVisibility());
            shop.confirmPurchase();assertNull(shop.purchaseDialog);
            category("prop");
            assertTrue(shop.favoritesOnly);assertEquals(1,shop.adapter.getCount());
            assertEquals("coffee_cup",shop.visibleItems.get(0));
            category("back");
            assertEquals(0,shop.adapter.getCount());assertEquals("crown",shop.selected);
            assertEquals(View.VISIBLE,shop.header.findViewById(R.id.shop_empty).getVisibility());
            assertFalse(shop.findViewById(R.id.shop_buy).isEnabled());
            shop.findViewById(R.id.shop_favorites_toggle).performClick();
            assertFalse(shop.favoritesOnly);assertEquals(4,shop.adapter.getCount());assertEquals(4,shop.category);
            category("hat");
            assertEquals("crown",shop.findViewById(R.id.shop_action_item).getTag());
            assertEquals(500,shop.store.balance());assertNull(shop.purchaseDialog);
        });
        capture("shop-favorites-in-category");
    }

    public void testFavoritePurchaseStillRequiresConfirmationAndKeepsOwnedFavorite() throws Throwable {
        launchFixture();
        runTestOnUiThread(()->{
            heart("crown");
            shop.findViewById(R.id.shop_favorites_toggle).performClick();
            shop.findViewById(R.id.shop_buy).performClick();
            assertTrue(shop.purchaseDialog.isShowing());assertEquals(500,shop.store.balance());
            shop.purchaseDialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
        });
        getInstrumentation().waitForIdleSync();
        runTestOnUiThread(()->{
            assertFalse(shop.store.owns("crown"));assertEquals(500,shop.store.balance());
            shop.findViewById(R.id.shop_buy).performClick();
            shop.purchaseDialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            assertTrue(shop.store.owns("crown"));assertEquals(410,shop.store.balance());
            assertTrue(shop.collectionStore.favorites().contains("crown"));
            assertEquals("crown",shop.selected);assertEquals(1,shop.adapter.getCount());
            assertEquals(shop.getString(R.string.shop_owned),
                    ((TextView)row("crown").findViewById(R.id.shop_row_price)).getText().toString());
            shop.findViewById(R.id.shop_buy).performClick();
            assertTrue(shop.friendDialog.isShowing());assertEquals(410,shop.store.balance());
        });
    }

    public void testFavoriteReadAndWriteFailuresKeepPendingItemAndWallet() throws Throwable {
        launchFixture();
        runTestOnUiThread(()->{
            heart("crown");
            fixture.execSQL("PRAGMA query_only=ON");
            try{
                heart("beanie");
                assertEquals(1,shop.collectionStore.favorites().size());
                assertFalse(row("beanie").findViewById(R.id.shop_row_favorite).isSelected());
                assertEquals(shop.getString(R.string.shop_favorite_failed),
                        ((TextView)shop.findViewById(R.id.shop_message)).getText().toString());
            }finally{fixture.execSQL("PRAGMA query_only=OFF");}
            assertEquals("crown",shop.selected);assertEquals(500,shop.store.balance());
            heart("beanie");assertEquals(2,shop.collectionStore.favorites().size());
            ShopCollectionStore working=shop.collectionStore;
            try(SQLiteDatabase missingSchema=SQLiteDatabase.create(null)){
                shop.collectionStore=new ShopCollectionStore(missingSchema);
                shop.findViewById(R.id.shop_favorites_toggle).performClick();
                assertFalse(shop.favoritesLoaded);assertEquals(0,shop.adapter.getCount());
                assertEquals(View.VISIBLE,shop.header.findViewById(R.id.shop_empty).getVisibility());
                assertFalse(shop.findViewById(R.id.shop_buy).isEnabled());
                assertEquals("crown",shop.selected);assertEquals(500,shop.store.balance());
                assertEquals(shop.getString(R.string.shop_favorites_read_failed),
                        ((TextView)shop.header.findViewById(R.id.shop_empty)).getText().toString());
            }finally{shop.collectionStore=working;}
            shop.refresh();assertTrue(shop.favoritesLoaded);assertEquals(2,shop.adapter.getCount());
            assertEquals("crown",shop.selected);assertTrue(shop.findViewById(R.id.shop_buy).isEnabled());
            assertNull(shop.purchaseDialog);
        });
    }

    public void testFavoritesCannotWriteAfterAccountExitOrGenerationChange() throws Throwable {
        launchFixture();
        android.content.SharedPreferences session=getInstrumentation().getTargetContext()
                .getSharedPreferences("account_session",0);
        try{
            assertTrue(session.edit().putBoolean("guest_entered",false).commit());
            runTestOnUiThread(()->{
                shop.toggleFavorite("crown");
                assertTrue(shop.collectionStore.favorites().isEmpty());
            });
        }finally{assertTrue(session.edit().putBoolean("guest_entered",true).commit());}
        runTestOnUiThread(()->{
            long generation=shop.openedGeneration;
            try{
                shop.openedGeneration=generation-1;shop.toggleFavorite("crown");
                assertTrue(shop.collectionStore.favorites().isEmpty());
            }finally{shop.openedGeneration=generation;}
            assertEquals("crown",shop.selected);assertEquals(500,shop.store.balance());
            assertNull(shop.purchaseDialog);
        });
    }

    public void testMultipleFavoritesCategoryAndPendingSelectionSurviveRecreationAndReopen() throws Throwable {
        launch();
        runTestOnUiThread(()->{
            savedFavorites=new HashSet<>(shop.collectionStore.favorites());
            for(String item:savedFavorites)shop.collectionStore.setFavorite(item,false);
            shop.refresh();heart("crown");heart("coffee_cup");
            category("prop");shop.selected="coffee_cup";shop.refresh();
            shop.findViewById(R.id.shop_favorites_toggle).performClick();
        });
        Instrumentation.ActivityMonitor monitor=getInstrumentation().addMonitor(ShopActivity.class.getName(),null,false);
        try{
            runTestOnUiThread(()->shop.recreate());
            shop=(ShopActivity)getInstrumentation().waitForMonitorWithTimeout(monitor,5000);
            assertNotNull(shop);getInstrumentation().waitForIdleSync();
            runTestOnUiThread(()->{
                assertEquals(2,shop.collectionStore.favorites().size());
                assertTrue(shop.favoritesOnly);assertEquals(5,shop.category);
                assertEquals("coffee_cup",shop.selected);
                assertEquals(1,shop.adapter.getCount());assertEquals("coffee_cup",shop.visibleItems.get(0));
                assertTrue(shop.findViewById(R.id.shop_favorites_toggle).isSelected());
            });
            capture("shop-restored-favorites");
        }finally{getInstrumentation().removeMonitor(monitor);}
        runTestOnUiThread(()->shop.finish());getInstrumentation().waitForIdleSync();
        launch();
        runTestOnUiThread(()->{
            assertEquals(2,shop.collectionStore.favorites().size());
            assertFalse(shop.favoritesOnly);assertEquals(0,shop.category);assertEquals(30,shop.adapter.getCount());
            assertTrue(row("crown").findViewById(R.id.shop_row_favorite).isSelected());
            assertTrue(row("coffee_cup").findViewById(R.id.shop_row_favorite).isSelected());
        });
    }

    @Override protected void tearDown() throws Exception {
        try{
            getInstrumentation().runOnMainSync(()->{
                if(shop!=null&&!shop.isDestroyed()){
                    if(originalDatabase!=null){
                        ((ListView)shop.findViewById(R.id.shop_list)).setAdapter(null);
                        shop.db=originalDatabase;shop.store=originalStore;shop.collectionStore=originalCollection;
                    }
                    shop.finish();
                }
            });
            getInstrumentation().waitForIdleSync();
            if(savedFavorites!=null){
                try(SQLiteDatabase account=new FriendsDatabase(getInstrumentation().getTargetContext()).getWritableDatabase()){
                    ShopCollectionStore restored=new ShopCollectionStore(account);
                    for(String item:restored.favorites())restored.setFavorite(item,false);
                    for(String item:savedFavorites)restored.setFavorite(item,true);
                }
            }
            if(fixture!=null)fixture.close();
        }finally{
            if(touchModeSaved)getInstrumentation().setInTouchMode(originalTouchMode);
            super.tearDown();
        }
    }
}
