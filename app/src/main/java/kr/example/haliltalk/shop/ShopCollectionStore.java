package kr.example.haliltalk.shop;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import kr.example.haliltalk.character.CharacterCatalog;

/** Local favorites and a legacy wishlist target per account database; never changes the wallet. */
public final class ShopCollectionStore {
    private final SQLiteDatabase database;

    /** The database owner creates the schema and retains ownership of the connection. */
    public ShopCollectionStore(SQLiteDatabase database) {
        this.database = database;
    }

    public static void createTables(SQLiteDatabase database) {
        database.execSQL("CREATE TABLE IF NOT EXISTS shop_wishlist("
                + "singleton INTEGER PRIMARY KEY CHECK(singleton=1),item TEXT NOT NULL)");
    }

    public String target() {
        try (Cursor cursor = database.rawQuery(
                "SELECT item FROM shop_wishlist WHERE singleton=1", null)) {
            if (!cursor.moveToFirst()) return null;
            String item = cursor.getString(0);
            validate(item);
            return item;
        }
    }

    /** Roll back even a trigger that rejects the write after changing the row. */
    public void setTarget(String item) {
        validate(item);
        database.beginTransaction();
        try {
            database.execSQL("INSERT OR REPLACE INTO shop_wishlist(singleton,item) VALUES(1,?)",
                    new Object[] {item});
            database.setTransactionSuccessful();
        } finally {
            database.endTransaction();
        }
    }

    public void clear() {
        database.beginTransaction();
        try {
            database.execSQL("DELETE FROM shop_wishlist WHERE singleton=1");
            database.setTransactionSuccessful();
        } finally {
            database.endTransaction();
        }
    }

    /** A detached snapshot; later writes cannot change a caller's current selection. */
    public Set<String> favorites() {
        initializeFavorites();
        Set<String> items = new LinkedHashSet<>();
        try (Cursor cursor = database.rawQuery("SELECT item FROM shop_favorites ORDER BY item", null)) {
            while (cursor.moveToNext()) {
                String item = cursor.getString(0);
                validate(item);
                items.add(item);
            }
        }
        return Collections.unmodifiableSet(items);
    }

    public void setFavorite(String item, boolean favorite) {
        validate(item);
        initializeFavorites();
        database.beginTransaction();
        try {
            if (favorite) {
                database.execSQL("INSERT OR IGNORE INTO shop_favorites(item) VALUES(?)",
                        new Object[] {item});
            } else {
                database.execSQL("DELETE FROM shop_favorites WHERE item=?", new Object[] {item});
            }
            database.setTransactionSuccessful();
        } finally {
            database.endTransaction();
        }
    }

    /**
     * Public v11/v12 already belong to other migrations. Create this table on first use.
     * Its existence, even when empty, marks the completed backfill so removed hearts stay removed.
     * Table creation and the legacy copy commit together, including across database connections.
     */
    private void initializeFavorites() {
        if (hasFavoritesTable()) return;
        database.beginTransaction();
        try {
            if (!hasFavoritesTable()) {
                String legacy = target();
                database.execSQL("CREATE TABLE shop_favorites(item TEXT NOT NULL PRIMARY KEY)");
                if (legacy != null) {
                    database.execSQL("INSERT INTO shop_favorites(item) VALUES(?)",
                            new Object[] {legacy});
                }
            }
            database.setTransactionSuccessful();
        } finally {
            database.endTransaction();
        }
    }

    private boolean hasFavoritesTable() {
        try (Cursor cursor = database.rawQuery(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name='shop_favorites'", null)) {
            return cursor.moveToFirst();
        }
    }

    private static void validate(String item) {
        for (String id : CharacterCatalog.allAccessoryIds()) if (id.equals(item)) return;
        throw new IllegalArgumentException("Unknown collection item");
    }
}
