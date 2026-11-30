package kr.example.haliltalk.data;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.time.LocalDate;
import kr.example.haliltalk.shop.CoinLedger;

/** Account-local dates, frozen usage targets and explicit coin claims. */
public final class UsageRewardStore {
    public static final int COINS = 20;
    private final SQLiteDatabase db;

    public UsageRewardStore(SQLiteDatabase db) {
        this.db = db;
        db.execSQL("CREATE TABLE IF NOT EXISTS usage_reward_targets("
                + "package TEXT NOT NULL,friend INTEGER NOT NULL REFERENCES friends(id) ON DELETE CASCADE,"
                + "day TEXT NOT NULL,zone TEXT NOT NULL,minutes INTEGER NOT NULL CHECK(minutes BETWEEN 0 AND 1439),"
                + "PRIMARY KEY(package,day))");
        db.execSQL("CREATE TABLE IF NOT EXISTS usage_reward_gaps("
                + "package TEXT NOT NULL,day TEXT NOT NULL,PRIMARY KEY(package,day))");
    }

    public void setTomorrow(long friend, String pkg, LocalDate today, String zone, int minutes) {
        db.execSQL("INSERT OR REPLACE INTO usage_reward_targets VALUES(?,?,?,?,?)",
                new Object[]{pkg, friend, today.plusDays(1).toString(), zone, minutes});
    }

    public boolean hasTarget(long friend, String pkg) {
        try (Cursor row = db.rawQuery("SELECT 1 FROM usage_reward_targets WHERE friend=? AND package=?",
                new String[]{""+friend, pkg})) {
            return row.moveToFirst();
        }
    }

    public void markGap(String pkg, LocalDate day) {
        db.execSQL("INSERT OR IGNORE INTO usage_reward_gaps VALUES(?,?)", new Object[]{pkg, day.toString()});
    }

    /** Zero = not enrolled on that day; negative = evidence is not usable. */
    public int target(long friend, String pkg, LocalDate day, String zone) {
        try (Cursor row = db.rawQuery("SELECT t.minutes,t.zone,EXISTS(SELECT 1 FROM usage_reward_gaps g"
                + " WHERE g.day=? AND g.package=t.package) FROM usage_reward_targets t"
                + " JOIN friends f ON f.id=t.friend AND f.package=t.package"
                + " WHERE t.package=? AND t.friend=? AND t.day<=? ORDER BY t.day DESC LIMIT 1",
                new String[]{day.toString(), pkg, ""+friend, day.toString()})) {
            if (!row.moveToFirst() || row.getInt(0) == 0) return 0;
            return row.getInt(2) != 0 || !zone.equals(row.getString(1)) ? -1 : row.getInt(0);
        }
    }

    public boolean claimed(LocalDate day) {
        try (Cursor row = db.rawQuery("SELECT 1 FROM coin_ledger WHERE event_key=?",
                new String[]{"usage:"+day})) {
            return row.moveToFirst();
        }
    }

    public enum Result { NOT_ENROLLED, UNKNOWN, OVER, AVAILABLE, CLAIMED, BALANCE_LIMIT }

    public Result result(long friend, String pkg, LocalDate today, LocalDate day, String zone, long measured) {
        if (!day.equals(today.minusDays(1))) return Result.NOT_ENROLLED;
        int minutes = target(friend, pkg, day, zone);
        if (minutes == 0) return Result.NOT_ENROLLED;
        if (minutes < 0 || measured < 0) return Result.UNKNOWN;
        if (measured > minutes * 60_000L) return Result.OVER;
        if (claimed(day)) return Result.CLAIMED;
        try (Cursor wallet = db.rawQuery("SELECT balance FROM demo_wallet WHERE id=1", null)) {
            if (!wallet.moveToFirst() || wallet.getLong(0) > Integer.MAX_VALUE - COINS)
                return Result.BALANCE_LIMIT;
        }
        return Result.AVAILABLE;
    }

    public boolean claim(long friend, String pkg, LocalDate today, LocalDate day, String zone, long measured) {
        db.beginTransaction();
        try {
            if (result(friend, pkg, today, day, zone, measured) != Result.AVAILABLE) return false;
            db.execSQL("UPDATE demo_wallet SET balance=balance+? WHERE id=1", new Object[]{COINS});
            try (Cursor wallet = db.rawQuery("SELECT balance FROM demo_wallet WHERE id=1", null)) {
                if (!wallet.moveToFirst()) throw new IllegalStateException("Coin wallet is missing");
                CoinLedger.usageReward(db, day.toString(), COINS, wallet.getInt(0));
            }
            db.setTransactionSuccessful();
            return true;
        } finally {
            db.endTransaction();
        }
    }
}
