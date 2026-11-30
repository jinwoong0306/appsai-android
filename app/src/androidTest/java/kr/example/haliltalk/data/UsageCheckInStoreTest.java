package kr.example.haliltalk.data;

import android.database.Cursor;
import android.database.sqlite.SQLiteConstraintException;
import android.database.sqlite.SQLiteDatabase;
import android.test.InstrumentationTestCase;
import java.io.File;

/** Local SQLite checks do not need usage access, notification permission or an AI connection. */
public final class UsageCheckInStoreTest extends InstrumentationTestCase {
    private SQLiteDatabase db;
    private UsageCheckInStore store;

    @Override protected void setUp() throws Exception {
        super.setUp();
        db = SQLiteDatabase.create(null);
        createFixture(db);
        store = new UsageCheckInStore(db);
    }

    @Override protected void tearDown() throws Exception {
        try { db.close(); } finally { super.tearDown(); }
    }

    public void testSavesExactlyOneIncomingAndLeavesXpAndReadsAlone() {
        UsageCheckInStore.Saved saved = store.save(7, "qa.usage", "2026-11-29", "Local check-in", 123);
        assertTrue(saved.created);
        assertTrue(saved.message > 0);
        assertTrue(UsageCheckInStore.isCheckIn(db, saved.message));
        UsageCheckInStore.Saved repeated = store.save(7, "qa.usage", "2026-11-29", "Different body", 124);
        assertFalse(repeated.created);
        assertEquals(saved.message, repeated.message);
        assertEquals(1, scalar(db, "SELECT COUNT(*) FROM messages"));
        try (Cursor row = db.rawQuery("SELECT friend,content,is_user,created FROM messages", null)) {
            assertTrue(row.moveToFirst());
            assertEquals(7, row.getInt(0));
            assertEquals("Local check-in", row.getString(1));
            assertEquals(0, row.getInt(2));
            assertEquals(123L, row.getLong(3));
        }
        assertEquals(41, scalar(db, "SELECT xp FROM friends WHERE id=7"));
        assertEquals(0, scalar(db, "SELECT COUNT(*) FROM chat_requests"));
        assertEquals(0, scalar(db, "SELECT COUNT(*) FROM message_reads"));
        MessageReadStore reads = new MessageReadStore(db);
        assertEquals(1, reads.unreadCount(7));
        reads.markReadThrough(7, saved.message);
        assertEquals(0, reads.unreadCount(7));
        assertFalse(store.save(7, "qa.usage", "2026-11-29", "Another", 125).created);
        assertEquals(0, reads.unreadCount(7));
    }

    public void testDayPackageAndAccountBoundaries() {
        assertTrue(store.save(7, "qa.usage", "2026-11-29", "First", 123).created);
        assertTrue(store.save(7, "qa.usage", "2026-11-30", "Next day", 124).created);
        assertTrue(store.save(9, "qa.other", "2026-11-29", "Other package", 125).created);
        assertEquals(3, scalar(db, "SELECT COUNT(*) FROM usage_checkins"));
        try (SQLiteDatabase other = SQLiteDatabase.create(null)) {
            createFixture(other);
            UsageCheckInStore isolated = new UsageCheckInStore(other);
            assertTrue(isolated.save(7, "qa.usage", "2026-11-29", "Other account", 123).created);
            assertEquals(1, scalar(other, "SELECT COUNT(*) FROM messages"));
            assertEquals(3, scalar(db, "SELECT COUNT(*) FROM messages"));
        }
    }

    public void testFollowUpHasSeparateDailyReceiptAndIncomingMessage() {
        UsageCheckInStore.Saved initial = store.save(7, "qa.usage", "2026-11-30", "Initial", 123);
        UsageCheckInStore.Saved followUp = store.saveFollowUp(7, "qa.usage", "2026-11-30",
                "Remember our agreed goal?", 124);
        assertTrue(initial.created);
        assertTrue(followUp.created);
        assertTrue(initial.message != followUp.message);
        assertTrue(UsageCheckInStore.isCheckIn(db, followUp.message));
        assertFalse(store.saveFollowUp(7, "qa.usage", "2026-11-30", "Duplicate", 125).created);
        assertEquals(2, scalar(db, "SELECT COUNT(*) FROM messages"));
        assertEquals(1, scalar(db, "SELECT COUNT(*) FROM usage_checkins"));
        assertEquals(1, scalar(db, "SELECT COUNT(*) FROM usage_followups"));
        assertEquals(0, scalar(db, "SELECT COUNT(*) FROM chat_requests"));
        assertEquals(41, scalar(db, "SELECT xp FROM friends WHERE id=7"));
    }

    public void testFollowUpReceiptDeletionAndFriendReuseCannotResendOrRelabel() {
        UsageCheckInStore.Saved saved = store.saveFollowUp(7, "qa.usage", "2026-11-30", "Follow-up", 124);
        db.delete("messages", "id=?", new String[]{"" + saved.message});
        assertFalse(store.saveFollowUp(7, "qa.usage", "2026-11-30", "Deleted duplicate", 125).created);
        db.execSQL("INSERT INTO messages(id,friend,content,is_user,created) VALUES(?,7,'Unrelated',0,126)",
                new Object[]{saved.message});
        assertFalse(UsageCheckInStore.isCheckIn(db, saved.message));
        db.delete("friends", "id=7", null);
        db.execSQL("INSERT INTO friends(id,package,name) VALUES(7,'qa.usage','Recreated')");
        assertFalse(store.saveFollowUp(7, "qa.usage", "2026-11-30", "Recreated duplicate", 127).created);
        assertTrue(store.saveFollowUp(7, "qa.usage", "2026-12-01", "Next day", 128).created);
        assertForeignKeysClean(db);
    }

    public void testCallerTransactionRollsBackFollowUpBubbleAndReceiptTogether() {
        db.beginTransaction();
        try {
            assertTrue(store.saveFollowUp(7, "qa.usage", "2026-11-30", "Rolled back", 124).created);
            // A failed agreement sent mark must roll back both local delivery records.
        } finally { db.endTransaction(); }
        assertEquals(0, scalar(db, "SELECT COUNT(*) FROM messages"));
        assertEquals(0, scalar(db, "SELECT COUNT(*) FROM usage_followups"));
        assertTrue(store.saveFollowUp(7, "qa.usage", "2026-11-30", "Retry", 125).created);
    }

    public void testFollowUpFriendDeletionRemovesIncomingButRetainsReceipt() {
        store.saveFollowUp(7, "qa.usage", "2026-11-30", "Follow-up", 124);
        db.delete("friends", "id=7", null);
        assertEquals(0, scalar(db, "SELECT COUNT(*) FROM messages"));
        assertEquals(1, scalar(db, "SELECT COUNT(*) FROM usage_followups"
                + " WHERE friend IS NULL AND message IS NULL"));
        assertForeignKeysClean(db);
    }

    public void testReopeningDatabaseRetainsDailyReceiptWithoutPreferences() throws Exception {
        File file = File.createTempFile("usage-checkin-", ".db",
                getInstrumentation().getTargetContext().getCacheDir());
        try {
            long message;
            try (SQLiteDatabase first = SQLiteDatabase.openOrCreateDatabase(file, null)) {
                createFixture(first);
                message = new UsageCheckInStore(first)
                        .save(7, "qa.usage", "2026-11-29", "Persisted", 123).message;
            }
            try (SQLiteDatabase reopened = SQLiteDatabase.openOrCreateDatabase(file, null)) {
                reopened.setForeignKeyConstraintsEnabled(true);
                UsageCheckInStore.Saved saved = new UsageCheckInStore(reopened)
                        .save(7, "qa.usage", "2026-11-29", "After restart", 124);
                assertFalse(saved.created);
                assertEquals(message, saved.message);
                assertEquals(1, scalar(reopened, "SELECT COUNT(*) FROM messages"));
                assertTrue(UsageCheckInStore.isCheckIn(reopened, message));
            }
        } finally {
            assertTrue(SQLiteDatabase.deleteDatabase(file));
        }
    }

    public void testReceiptFailureRollsBackIncomingAndAllowsOneRetry() {
        db.execSQL("CREATE TABLE usage_failure_probe(value INTEGER)");
        db.execSQL("CREATE TRIGGER reject_checkin AFTER INSERT ON usage_checkins BEGIN"
                + " INSERT INTO usage_failure_probe VALUES(1); SELECT RAISE(FAIL,'qa rejected'); END");
        try {
            store.save(7, "qa.usage", "2026-11-29", "Rolled back", 123);
            fail("Receipt failure was hidden");
        } catch (SQLiteConstraintException expected) { }
        assertFalse(db.inTransaction());
        assertEquals(0, scalar(db, "SELECT COUNT(*) FROM messages"));
        assertEquals(0, scalar(db, "SELECT COUNT(*) FROM usage_checkins"));
        assertEquals(0, scalar(db, "SELECT COUNT(*) FROM usage_failure_probe"));
        db.execSQL("DROP TRIGGER reject_checkin");
        assertTrue(store.save(7, "qa.usage", "2026-11-29", "Retry", 124).created);
        assertFalse(store.save(7, "qa.usage", "2026-11-29", "Repeated retry", 125).created);
        assertEquals(1, scalar(db, "SELECT COUNT(*) FROM messages"));
    }

    public void testMessageFailureCannotLeaveReceipt() {
        db.execSQL("CREATE TRIGGER reject_usage_message BEFORE INSERT ON messages BEGIN"
                + " SELECT RAISE(ABORT,'qa rejected'); END");
        try {
            store.save(7, "qa.usage", "2026-11-29", "Rejected", 123);
            fail("Incoming failure was hidden");
        } catch (SQLiteConstraintException expected) { }
        assertFalse(db.inTransaction());
        assertEquals(0, scalar(db, "SELECT COUNT(*) FROM messages"));
        assertEquals(0, scalar(db, "SELECT COUNT(*) FROM usage_checkins"));
        db.execSQL("DROP TRIGGER reject_usage_message");
        assertTrue(store.save(7, "qa.usage", "2026-11-29", "Retry", 124).created);
    }

    public void testDeletedMessageKeepsReceiptAndNeverMarksReusedMessageId() {
        UsageCheckInStore.Saved saved = store.save(7, "qa.usage", "2026-11-29", "Original", 123);
        db.delete("messages", "id=?", new String[]{Long.toString(saved.message)});
        assertEquals(1, scalar(db, "SELECT COUNT(*) FROM usage_checkins WHERE message IS NULL"));
        db.execSQL("INSERT INTO messages(id,friend,content,is_user,created) VALUES(?,7,'Unrelated',0,124)",
                new Object[]{saved.message});
        assertFalse(UsageCheckInStore.isCheckIn(db, saved.message));
        UsageCheckInStore.Saved repeated = store.save(7, "qa.usage", "2026-11-29", "Duplicate", 125);
        assertFalse(repeated.created);
        assertEquals(0L, repeated.message);
        assertEquals(1, scalar(db, "SELECT COUNT(*) FROM messages"));
        assertForeignKeysClean(db);
    }

    public void testDeletedFriendClearsBothLinksBeforeFriendIdReuse() {
        UsageCheckInStore.Saved saved = store.save(7, "qa.usage", "2026-11-29", "Original", 123);
        db.delete("friends", "id=7", null);
        assertEquals(0, scalar(db, "SELECT COUNT(*) FROM messages"));
        assertEquals(1, scalar(db, "SELECT COUNT(*) FROM usage_checkins"
                + " WHERE friend IS NULL AND message IS NULL"));
        db.execSQL("INSERT INTO friends(id,package,name,xp) VALUES(7,'qa.reused','New friend',5)");
        assertFalse(UsageCheckInStore.isCheckIn(db, saved.message));
        UsageCheckInStore.Saved newFriend = store.save(7, "qa.reused", "2026-11-29", "New package", 124);
        assertTrue(newFriend.created);
        assertTrue(UsageCheckInStore.isCheckIn(db, newFriend.message));
        db.delete("friends", "id=7", null);
        db.execSQL("INSERT INTO friends(id,package,name) VALUES(7,'qa.usage','Recreated original')");
        assertFalse(store.save(7, "qa.usage", "2026-11-29", "Already consumed", 125).created);
        assertTrue(store.save(7, "qa.usage", "2026-11-30", "Next day", 126).created);
        assertForeignKeysClean(db);
    }

    public void testInvalidFriendOrPackageCannotCreateMessage() {
        assertFalse(store.save(100, "qa.usage", "2026-11-29", "Missing friend", 123).created);
        assertFalse(store.save(7, "qa.other", "2026-11-29", "Wrong package", 123).created);
        assertEquals(0, scalar(db, "SELECT COUNT(*) FROM usage_checkins"));
        assertEquals(0, scalar(db, "SELECT COUNT(*) FROM messages"));
    }

    public void testLongMessageIdsAndUniqueMetadata() {
        db.execSQL("INSERT INTO messages(id,friend,content,is_user,created)"
                + " VALUES(2147483650,7,'Prior incoming',0,122)");
        UsageCheckInStore.Saved saved = store.save(7, "qa.usage", "2026-11-29", "Long ID", 123);
        assertTrue(saved.message > Integer.MAX_VALUE);
        assertTrue(UsageCheckInStore.isCheckIn(db, saved.message));
        assertFalse(UsageCheckInStore.isCheckIn(db, 2147483650L));
        try {
            db.execSQL("INSERT INTO usage_checkins(day,package,friend,message)"
                    + " VALUES('2026-11-30','qa.usage',7,?)", new Object[]{saved.message});
            fail("One message cannot represent two check-ins");
        } catch (SQLiteConstraintException expected) { }
    }

    public void testAdditiveSchemaPreservesVersionMessagesAndReadState() {
        db.execSQL("INSERT INTO messages VALUES(10,7,'Existing incoming',0,122)");
        new MessageReadStore(db).markReadThrough(7, 10);
        db.setVersion(10);
        UsageCheckInStore.ensureSchema(db);
        UsageCheckInStore.ensureSchema(db);
        assertEquals(10, db.getVersion());
        assertEquals(1, scalar(db, "SELECT COUNT(*) FROM messages"));
        assertEquals(1, scalar(db, "SELECT COUNT(*) FROM message_reads"));
        assertEquals(0, scalar(db, "SELECT COUNT(*) FROM usage_checkins"));
        assertFalse(UsageCheckInStore.isCheckIn(db, 10));
    }

    public void testReadOnlyQueriesWithoutSchemaDoNotWrite() throws Exception {
        File file = File.createTempFile("usage-checkin-legacy-", ".db",
                getInstrumentation().getTargetContext().getCacheDir());
        try {
            try (SQLiteDatabase writable = SQLiteDatabase.openOrCreateDatabase(file, null)) {
                createFixture(writable);
            }
            try (SQLiteDatabase readOnly = SQLiteDatabase.openDatabase(file.getAbsolutePath(), null,
                    SQLiteDatabase.OPEN_READONLY)) {
                assertFalse(UsageCheckInStore.isCheckIn(readOnly, 1));
                assertEquals(0, scalar(readOnly, "SELECT COUNT(*) FROM sqlite_master"
                        + " WHERE type='table' AND name='usage_checkins'"));
            }
            try (SQLiteDatabase writable = SQLiteDatabase.openOrCreateDatabase(file, null)) {
                new UsageCheckInStore(writable).save(7, "qa.usage", "2026-11-29", "Saved", 123);
            }
            try (SQLiteDatabase readOnly = SQLiteDatabase.openDatabase(file.getAbsolutePath(), null,
                    SQLiteDatabase.OPEN_READONLY)) {
                UsageCheckInStore.ensureSchema(readOnly);
                assertTrue(UsageCheckInStore.isCheckIn(readOnly, 1));
            }
        } finally {
            assertTrue(SQLiteDatabase.deleteDatabase(file));
        }
    }

    private void createFixture(SQLiteDatabase database) {
        database.setForeignKeyConstraintsEnabled(true);
        try (FriendsDatabase helper = new FriendsDatabase(getInstrumentation().getTargetContext())) {
            helper.onCreate(database);
        }
        database.execSQL("INSERT INTO friends(id,package,name,personality,xp)"
                + " VALUES(7,'qa.usage','Friend','calm',41)");
        database.execSQL("INSERT INTO friends(id,package,name,personality,xp)"
                + " VALUES(9,'qa.other','Other','kind',3)");
    }

    private int scalar(SQLiteDatabase database, String sql) {
        try (Cursor row = database.rawQuery(sql, null)) {
            assertTrue(row.moveToFirst());
            return row.getInt(0);
        }
    }

    private void assertForeignKeysClean(SQLiteDatabase database) {
        try (Cursor rows = database.rawQuery("PRAGMA foreign_key_check", null)) {
            assertEquals(0, rows.getCount());
        }
    }
}
