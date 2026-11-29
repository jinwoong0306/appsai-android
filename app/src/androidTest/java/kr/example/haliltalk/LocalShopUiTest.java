package kr.example.haliltalk;

import android.app.AlertDialog;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.view.View;
import android.widget.ListView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Disk-source shop regressions adapted to the main isolated SQLite fixture. */
public final class LocalShopUiTest extends ShopFixtureTest {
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
}
