package kr.example.haliltalk.data;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.test.InstrumentationTestCase;
import java.time.LocalDate;

public final class UsageRewardStoreTest extends InstrumentationTestCase {
    private static final LocalDate DAY = LocalDate.of(2026, 11, 29);
    private static final LocalDate TODAY = DAY.plusDays(1);
    private static final String ZONE = "Asia/Seoul";
    private SQLiteDatabase db;
    private UsageRewardStore rewards;

    @Override protected void setUp() throws Exception {
        super.setUp();
        db = SQLiteDatabase.create(null);
        db.setForeignKeyConstraintsEnabled(true);
        try (FriendsDatabase helper = new FriendsDatabase(getInstrumentation().getTargetContext())) {
            helper.onCreate(db);
        }
        db.execSQL("INSERT INTO friends(id,package,name) VALUES(7,'watched.one','First'),(8,'watched.two','Second')");
        rewards = new UsageRewardStore(db);
    }

    @Override protected void tearDown() throws Exception {
        db.close();
        super.tearDown();
    }

    public void testChangingLimitDoesNotRetroactivelyRaiseRewardThreshold() {
        rewards.setTomorrow(7,"watched.one",DAY.minusDays(1),ZONE,30);
        rewards.setTomorrow(7,"watched.one",DAY,ZONE,60);
        assertEquals(30,rewards.target(7,"watched.one",DAY,ZONE));
        assertEquals(60,rewards.target(7,"watched.one",TODAY,ZONE));
        assertEquals(UsageRewardStore.Result.OVER,result(1_800_001));
        assertEquals(UsageRewardStore.Result.AVAILABLE,result(1_800_000));
        assertEquals(UsageRewardStore.Result.NOT_ENROLLED,
                rewards.result(7,"watched.one",TODAY,TODAY,ZONE,0));
    }

    public void testUnknownGapWrongFriendAndFirstPartialDayCannotClaim() {
        rewards.setTomorrow(7,"watched.one",DAY,ZONE,30);
        assertEquals(UsageRewardStore.Result.NOT_ENROLLED,result(0));
        rewards.setTomorrow(7,"watched.one",DAY.minusDays(1),ZONE,30);
        assertEquals(UsageRewardStore.Result.UNKNOWN,result(-1));
        assertFalse(rewards.claim(8,"watched.one",TODAY,DAY,ZONE,10));
        assertFalse(rewards.claim(7,"watched.one",TODAY,DAY,"UTC",10));
        rewards.markGap("watched.one",DAY);
        assertEquals(UsageRewardStore.Result.UNKNOWN,result(10));
        assertFalse(rewards.claim(7,"watched.one",TODAY,DAY,ZONE,10));
        assertEquals(500,scalar("SELECT balance FROM demo_wallet"));
    }

    public void testTwoFriendsAndRepeatedClaimsShareOneReceiptAndPreserveLedger() {
        db.execSQL("ALTER TABLE coin_ledger RENAME TO current_ledger");
        db.execSQL("CREATE TABLE coin_ledger(id INTEGER PRIMARY KEY,event_key TEXT UNIQUE NOT NULL,"
                +"source TEXT NOT NULL CHECK(source IN ('opening','starter','purchase','quest')),"
                +"amount INTEGER,balance INTEGER,created_at INTEGER,item_id TEXT,day TEXT)");
        db.execSQL("INSERT INTO coin_ledger SELECT * FROM current_ledger");
        db.execSQL("DROP TABLE current_ledger");
        rewards.setTomorrow(7,"watched.one",DAY.minusDays(1),ZONE,30);
        rewards.setTomorrow(8,"watched.two",DAY.minusDays(1),ZONE,30);
        assertTrue(rewards.claim(7,"watched.one",TODAY,DAY,ZONE,23*60_000L));
        assertEquals(UsageRewardStore.Result.CLAIMED,result(0));
        assertFalse(rewards.claim(8,"watched.two",TODAY,DAY,ZONE,0));
        db.delete("friends","id=7",null);
        assertFalse(rewards.claim(8,"watched.two",TODAY,DAY,ZONE,0));
        assertEquals(520,scalar("SELECT balance FROM demo_wallet"));
        assertEquals(1,scalar("SELECT COUNT(*) FROM coin_ledger WHERE source='usage' AND amount=20"));
        assertEquals(1,scalar("SELECT COUNT(*) FROM coin_ledger WHERE event_key='opening'"));
    }

    private UsageRewardStore.Result result(long measured) {
        return rewards.result(7,"watched.one",TODAY,DAY,ZONE,measured);
    }

    private int scalar(String query) {
        try(Cursor row=db.rawQuery(query,null)) {
            assertTrue(row.moveToFirst()); return row.getInt(0);
        }
    }
}
