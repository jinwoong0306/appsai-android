package kr.example.haliltalk;

import android.app.AlertDialog;
import android.app.Instrumentation;
import android.database.DatabaseUtils;
import android.view.View;
import android.widget.ListView;

/** The removed single-target/earning panels now have independent non-economic hearts. */
public final class CollectionActionFlowTest extends ShopFixtureTest {
    public void testHeartRowsNeverBuyAndOwnedRowActionStillRequiresAnExplicitClick() throws Throwable {
        runTestOnUiThread(()->{
            activity.selected="crown";activity.refresh();
            int pos=activity.visibleItems.indexOf("crown");
            View row=activity.adapter.getView(pos,null,(ListView)activity.findViewById(R.id.shop_list));
            row.findViewById(R.id.shop_row_favorite).performClick();
            assertTrue(activity.collectionStore.favorites().contains("crown"));assertNull(activity.purchaseDialog);
            assertEquals(500,wallet.balance());assertFalse(wallet.owns("crown"));
            activity.findViewById(R.id.shop_buy).performClick();assertTrue(activity.purchaseDialog.isShowing());
            activity.purchaseDialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
            assertEquals(500,wallet.balance());assertFalse(wallet.owns("crown"));
            activity.findViewById(R.id.shop_buy).performClick();activity.purchaseDialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            assertEquals(410,wallet.balance());assertTrue(wallet.owns("crown"));assertEquals("crown",activity.selected);
            assertTrue(activity.collectionStore.favorites().contains("crown"));assertEquals(1L,DatabaseUtils.queryNumEntries(fixture,"purchases"));
            assertEquals(0L,DatabaseUtils.queryNumEntries(fixture,"appearance"));
        });
    }

    public void testNoEarningPanelOrHeartGestureCanNavigateOrClaimRewards() throws Throwable {
        Instrumentation.ActivityMonitor monitor=getInstrumentation().addMonitor(AdventureActivity.class.getName(),new Instrumentation.ActivityResult(0,null),true);
        try {
            runTestOnUiThread(()->{
                int earn=getInstrumentation().getTargetContext().getResources().getIdentifier("collection_earn","id",getInstrumentation().getTargetContext().getPackageName());
                assertTrue(earn==0||activity.findViewById(earn)==null);
                activity.collectionStore.setTarget("crown");
                activity.toggleFavorite("crown");activity.toggleFavorite("star_glasses");
                assertTrue(activity.collectionStore.favorites().contains("crown"));
                assertTrue(activity.collectionStore.favorites().contains("star_glasses"));
                assertEquals(2,activity.collectionStore.favorites().size());
                activity.findViewById(R.id.shop_favorites_toggle).performClick();
                assertTrue(activity.favoritesOnly);assertEquals("crown",activity.collectionStore.target());
                assertEquals(500,wallet.balance());assertEquals(0L,DatabaseUtils.queryNumEntries(fixture,"purchases"));
                assertEquals(0L,DatabaseUtils.queryNumEntries(fixture,"quest_reward_receipts"));assertEquals(1,wallet.history().size());
                assertEquals(0L,DatabaseUtils.queryNumEntries(fixture,"appearance"));
            });
            getInstrumentation().waitForIdleSync();assertEquals(0,monitor.getHits());
        } finally {getInstrumentation().removeMonitor(monitor);}
    }
}
