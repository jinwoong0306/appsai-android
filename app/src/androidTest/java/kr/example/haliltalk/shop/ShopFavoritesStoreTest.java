package kr.example.haliltalk.shop;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import android.test.InstrumentationTestCase;
import kr.example.haliltalk.data.FriendsDatabase;
import java.util.Set;
import kr.example.haliltalk.character.CharacterCatalog;

public final class ShopFavoritesStoreTest extends InstrumentationTestCase {
    private SQLiteDatabase database;
    private ShopCollectionStore store;
    private DemoShopStore economics;

    @Override protected void setUp() throws Exception {
        super.setUp();
        database=SQLiteDatabase.create(null);
        database.execSQL("CREATE TABLE appearance(hat TEXT,face TEXT,body TEXT,back TEXT,prop TEXT)");
        economics=new DemoShopStore(database);
        ShopCollectionStore.createTables(database);
        store=new ShopCollectionStore(database);
    }

    @Override protected void tearDown() throws Exception {
        try{if(database!=null)database.close();}
        finally{super.tearDown();}
    }

    public void testFavoritesAddAndRemoveIndependentlyWithoutChangingLegacyTarget(){
        store.setTarget("crown");
        assertTrue(store.favorites().contains("crown"));
        store.setFavorite("beanie",true);store.setFavorite("rocket_pack",true);
        store.setFavorite("beanie",true);
        Set<String> snapshot=store.favorites();
        assertEquals(3,snapshot.size());
        assertTrue(snapshot.contains("crown"));assertTrue(snapshot.contains("beanie"));
        assertTrue(snapshot.contains("rocket_pack"));
        store.setFavorite("crown",false);store.setFavorite("crown",false);
        store.setFavorite("gamepad",false);
        assertEquals("crown",store.target());assertEquals(2,store.favorites().size());
        assertFalse(store.favorites().contains("crown"));assertEquals(3,snapshot.size());
        try{snapshot.add("gamepad");fail("A caller must not mutate the snapshot");}
        catch(UnsupportedOperationException expected){}
        ShopCollectionStore.createTables(database);
        assertFalse(new ShopCollectionStore(database).favorites().contains("crown"));
        store.clear();
        assertNull(store.target());assertEquals(2,store.favorites().size());
        assertEconomicsUnchanged();
    }

    public void testEveryAccessoryCanBeFavoritedAndInvalidWritesRetainFavorites(){
        assertTrue(store.favorites().isEmpty());
        for(String item:CharacterCatalog.allAccessoryIds())store.setFavorite(item,true);
        Set<String> expected=store.favorites();
        assertEquals(CharacterCatalog.allAccessoryIds().length,expected.size());
        for(String invalid:new String[]{null,"","none","mail","unknown","CROWN","crown' OR 1=1 --"}){
            for(boolean favorite:new boolean[]{true,false}){
                try{store.setFavorite(invalid,favorite);fail("Invalid item accepted: "+invalid);}
                catch(IllegalArgumentException rejected){}
                assertEquals(expected,store.favorites());
            }
        }
        assertNull(store.target());assertEconomicsUnchanged();
    }

    public void testSeparateAccountDatabasesNeverShareFavorites(){
        try(SQLiteDatabase other=SQLiteDatabase.create(null)){
            ShopCollectionStore.createTables(other);
            ShopCollectionStore isolated=new ShopCollectionStore(other);
            store.setTarget("crown");isolated.setTarget("beanie");
            store.setFavorite("rocket_pack",true);
            assertTrue(store.favorites().contains("crown"));
            assertTrue(store.favorites().contains("rocket_pack"));
            assertEquals(1,isolated.favorites().size());
            assertTrue(isolated.favorites().contains("beanie"));
            isolated.setFavorite("beanie",false);isolated.setFavorite("gamepad",true);
            assertEquals(2,store.favorites().size());
            assertFalse(store.favorites().contains("gamepad"));
            assertEquals(1,isolated.favorites().size());
        }
        assertEconomicsUnchanged();
    }

    public void testRejectedFavoriteWritesRollbackAndPropagate(){
        store.setFavorite("crown",true);
        database.execSQL("CREATE TRIGGER reject_favorite AFTER INSERT ON shop_favorites "
                +"BEGIN SELECT RAISE(FAIL,'test'); END");
        try{store.setFavorite("beanie",true);fail("Write failure must propagate");}
        catch(SQLiteException expected){}
        assertEquals(1,store.favorites().size());assertTrue(store.favorites().contains("crown"));
        assertFalse(database.inTransaction());
        database.execSQL("DROP TRIGGER reject_favorite");
        database.execSQL("CREATE TRIGGER reject_unfavorite AFTER DELETE ON shop_favorites "
                +"BEGIN SELECT RAISE(FAIL,'test'); END");
        try{store.setFavorite("crown",false);fail("Delete failure must propagate");}
        catch(SQLiteException expected){}
        assertTrue(store.favorites().contains("crown"));assertFalse(database.inTransaction());
        database.execSQL("DROP TRIGGER reject_unfavorite");
        store.setFavorite("crown",false);assertTrue(store.favorites().isEmpty());
        assertEconomicsUnchanged();
    }

    public void testFavoriteReadErrorsPropagateWithoutRepairingAnExistingTable(){
        store.setFavorite("crown",true);
        database.execSQL("DROP TABLE shop_favorites");
        database.execSQL("CREATE TABLE shop_favorites(broken TEXT)");
        try{store.favorites();fail("Read failure must propagate");}
        catch(SQLiteException expected){}
        assertFalse(database.inTransaction());assertEconomicsUnchanged();
    }

    public void testFavoritesSurviveReopeningAndDoNotResurrectRemovedLegacyHeart(){
        String name="favorites-store-test-"+System.nanoTime()+".db";
        android.content.Context context=getInstrumentation().getTargetContext();
        try{
            try(SQLiteDatabase first=context.openOrCreateDatabase(name,0,null)){
                ShopCollectionStore.createTables(first);
                ShopCollectionStore persistent=new ShopCollectionStore(first);
                persistent.setTarget("crown");
                persistent.setFavorite("rocket_pack",true);
                persistent.setFavorite("crown",false);
            }
            try(SQLiteDatabase reopened=context.openOrCreateDatabase(name,0,null)){
                ShopCollectionStore.createTables(reopened);
                ShopCollectionStore persistent=new ShopCollectionStore(reopened);
                assertEquals("crown",persistent.target());
                assertEquals(1,persistent.favorites().size());
                assertTrue(persistent.favorites().contains("rocket_pack"));
                assertFalse(persistent.favorites().contains("crown"));
                persistent.setFavorite("rocket_pack",false);
            }
            try(SQLiteDatabase reopened=context.openOrCreateDatabase(name,0,null)){
                assertTrue(new ShopCollectionStore(reopened).favorites().isEmpty());
                assertEquals("crown",new ShopCollectionStore(reopened).target());
            }
        }finally{context.deleteDatabase(name);}
    }

    public void testInitializedFavoritesRemainReadOnlyAndNeverRemigrate() throws Exception {
        java.io.File file=java.io.File.createTempFile("favorites-readonly",".db",getInstrumentation().getTargetContext().getCacheDir());
        file.delete();
        try {
            try(SQLiteDatabase writable=SQLiteDatabase.openOrCreateDatabase(file,null)) {
                try(FriendsDatabase helper=new FriendsDatabase(getInstrumentation().getTargetContext())) {helper.onCreate(writable);}
                ShopCollectionStore favorites=new ShopCollectionStore(writable);
                favorites.setTarget("crown");assertTrue(favorites.favorites().contains("crown"));
                favorites.setFavorite("crown",false);favorites.setTarget("star_glasses");
            }
            try(SQLiteDatabase readOnly=SQLiteDatabase.openDatabase(file.getPath(),null,SQLiteDatabase.OPEN_READONLY)) {
                ShopCollectionStore favorites=new ShopCollectionStore(readOnly);
                assertTrue(favorites.favorites().isEmpty());assertFalse(favorites.favorites().contains("crown"));
                assertFalse(favorites.favorites().contains("star_glasses"));assertEquals("star_glasses",favorites.target());
                try{favorites.setFavorite("crown",true);fail("Read-only database must reject a heart write");}catch(SQLiteException expected){}
                assertTrue(favorites.favorites().isEmpty());
                try(Cursor rows=readOnly.rawQuery("SELECT balance FROM demo_wallet WHERE id=1",null)) {assertTrue(rows.moveToFirst());assertEquals(500,rows.getInt(0));}
                assertEquals(0L,android.database.DatabaseUtils.queryNumEntries(readOnly,"purchases"));
            }
        } finally {assertTrue(file.delete()||!file.exists());}
    }

    public void testReadOnlyUninitializedDatabaseCannotPartiallyMigrate() throws Exception {
        java.io.File file=java.io.File.createTempFile("favorites-no-write",".db",getInstrumentation().getTargetContext().getCacheDir());
        file.delete();
        try {
            try(SQLiteDatabase writable=SQLiteDatabase.openOrCreateDatabase(file,null)) {
                try(FriendsDatabase helper=new FriendsDatabase(getInstrumentation().getTargetContext())) {helper.onCreate(writable);}
                new ShopCollectionStore(writable).setTarget("crown");
            }
            try(SQLiteDatabase readOnly=SQLiteDatabase.openDatabase(file.getPath(),null,SQLiteDatabase.OPEN_READONLY)) {
                ShopCollectionStore favorites=new ShopCollectionStore(readOnly);
                try{favorites.favorites();fail("First migration must not write to a read-only database");}catch(SQLiteException expected){}
                assertEquals("crown",favorites.target());
                try(Cursor rows=readOnly.rawQuery("SELECT name FROM sqlite_master WHERE name='shop_favorites'",null)) {assertEquals(0,rows.getCount());}
                assertEquals(0L,android.database.DatabaseUtils.queryNumEntries(readOnly,"purchases"));
            }
        } finally {assertTrue(file.delete()||!file.exists());}
    }

    private int count(String table){
        try(Cursor cursor=database.rawQuery("SELECT COUNT(*) FROM "+table,null)){
            assertTrue(cursor.moveToFirst());return cursor.getInt(0);
        }
    }

    private void assertEconomicsUnchanged(){
        assertEquals(500,economics.balance());
        assertEquals(8,count("owned_items"));assertEquals(0,count("purchases"));
        assertEquals(0,count("appearance"));
    }
}
