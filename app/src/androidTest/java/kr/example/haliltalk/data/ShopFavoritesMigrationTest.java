package kr.example.haliltalk.data;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.test.InstrumentationTestCase;
import kr.example.haliltalk.shop.DemoShopStore;
import kr.example.haliltalk.shop.ShopCollectionStore;

public final class ShopFavoritesMigrationTest extends InstrumentationTestCase {
    public void testLazyBackfillPreservesAllExistingDataAndSchemaVersion() {
        // v11/v12 are already used by the public schema; favorites must not claim either version.
        for(int version:new int[]{9,10,11,12}){
            try(SQLiteDatabase database=SQLiteDatabase.create(null);
                    FriendsDatabase helper=new FriendsDatabase(getInstrumentation().getTargetContext())){
                helper.onCreate(database);
                database.execSQL("INSERT INTO friends(id,package,name,personality,xp)"
                        +" VALUES(7,'qa.favorites','Kept friend','kind',41)");
                database.execSQL("INSERT INTO messages VALUES(11,7,'Kept message',0,1000)");
                database.execSQL("INSERT INTO appearance(friend,character,hat,face,prop,body,back)"
                        +" VALUES(7,'chat','crown','round_glasses','gamepad','none','none')");
                DemoShopStore economics=new DemoShopStore(database);
                assertEquals(DemoShopStore.PurchaseResult.PURCHASED,economics.purchase("crown"));
                database.execSQL("INSERT INTO quest_reward_receipts VALUES('2026-11-15',20)");
                ShopCollectionStore legacy=new ShopCollectionStore(database);
                legacy.setTarget("crown");database.setVersion(version);
                int owned=count(database,"owned_items"),history=economics.history().size();
                int balance=economics.balance();

                ShopCollectionStore updated=new ShopCollectionStore(database);
                assertEquals(1,updated.favorites().size());assertTrue(updated.favorites().contains("crown"));
                updated.setFavorite("rocket_pack",true);updated.setFavorite("crown",false);
                ShopCollectionStore.createTables(database);
                assertFalse(new ShopCollectionStore(database).favorites().contains("crown"));
                assertEquals("crown",legacy.target());assertEquals(version,database.getVersion());
                assertEquals(balance,economics.balance());assertEquals(owned,count(database,"owned_items"));
                assertTrue(economics.owns("crown"));assertFalse(economics.owns("rocket_pack"));
                assertEquals(history,economics.history().size());
                try(Cursor cursor=database.rawQuery("SELECT item_id,price FROM purchases",null)){
                    assertTrue(cursor.moveToFirst());assertEquals("crown",cursor.getString(0));
                    assertEquals(90,cursor.getInt(1));assertFalse(cursor.moveToNext());
                }
                try(Cursor cursor=database.rawQuery("SELECT name,xp FROM friends WHERE id=7",null)){
                    assertTrue(cursor.moveToFirst());assertEquals("Kept friend",cursor.getString(0));
                    assertEquals(41,cursor.getInt(1));
                }
                try(Cursor cursor=database.rawQuery("SELECT content,created FROM messages WHERE id=11",null)){
                    assertTrue(cursor.moveToFirst());assertEquals("Kept message",cursor.getString(0));
                    assertEquals(1000,cursor.getLong(1));
                }
                try(Cursor cursor=database.rawQuery("SELECT character,hat,face,prop FROM appearance WHERE friend=7",null)){
                    assertTrue(cursor.moveToFirst());assertEquals("chat",cursor.getString(0));
                    assertEquals("crown",cursor.getString(1));assertEquals("round_glasses",cursor.getString(2));
                    assertEquals("gamepad",cursor.getString(3));
                }
                try(Cursor cursor=database.rawQuery("SELECT day,coins FROM quest_reward_receipts",null)){
                    assertTrue(cursor.moveToFirst());assertEquals("2026-11-15",cursor.getString(0));
                    assertEquals(20,cursor.getInt(1));assertFalse(cursor.moveToNext());
                }
            }
        }
    }

    public void testEmptyBackfillStaysEmptyAfterLaterLegacyTargetChanges() {
        try(SQLiteDatabase database=SQLiteDatabase.create(null)){
            ShopCollectionStore.createTables(database);
            ShopCollectionStore store=new ShopCollectionStore(database);
            assertTrue(store.favorites().isEmpty());
            store.setTarget("crown");
            assertTrue(new ShopCollectionStore(database).favorites().isEmpty());
            store.setFavorite("beanie",true);store.setFavorite("beanie",false);
            assertTrue(new ShopCollectionStore(database).favorites().isEmpty());
            assertEquals("crown",store.target());
        }
    }

    public void testRejectedBackfillLeavesNoPartialMigrationAndCanBeRetried() {
        try(SQLiteDatabase database=SQLiteDatabase.create(null)){
            ShopCollectionStore.createTables(database);
            database.execSQL("INSERT INTO shop_wishlist VALUES(1,'unknown')");
            ShopCollectionStore store=new ShopCollectionStore(database);
            try{store.favorites();fail("Invalid legacy data must propagate");}
            catch(IllegalArgumentException expected){}
            assertFalse(database.inTransaction());
            try(Cursor cursor=database.rawQuery(
                    "SELECT 1 FROM sqlite_master WHERE name='shop_favorites'",null)){
                assertFalse(cursor.moveToFirst());
            }
            store.setTarget("crown");
            assertEquals(1,store.favorites().size());assertTrue(store.favorites().contains("crown"));
        }
    }

    private int count(SQLiteDatabase database,String table) {
        try(Cursor cursor=database.rawQuery("SELECT COUNT(*) FROM "+table,null)){
            assertTrue(cursor.moveToFirst());return cursor.getInt(0);
        }
    }
}
