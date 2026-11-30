package kr.example.haliltalk.data;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteConstraintException;
import android.database.sqlite.SQLiteDatabase;
import android.test.InstrumentationTestCase;
import java.io.File;
import java.time.LocalDate;

/** Synthetic account-local checks. Never queries device usage or calls an AI provider. */
public final class UsageGoalConversationStoreTest extends InstrumentationTestCase {
    private SQLiteDatabase db;
    private UsageGoalConversationStore store;
    private String today;
    private long source;

    @Override protected void setUp() throws Exception {
        super.setUp();
        today = LocalDate.now().toString();
        db = SQLiteDatabase.create(null);
        fixture(db);
        source = new UsageCheckInStore(db).save(7, "qa.goal", today, "Local question", 100).message;
        store = new UsageGoalConversationStore(db);
    }

    @Override protected void tearDown() throws Exception {
        try { db.close(); } finally { super.tearDown(); }
    }

    public void testDoneClosesWithoutPlanOrRewardAndCannotBeReopened() {
        assertTrue(reply(UsageGoalIntent.DONE, 101));
        assertEquals("closed", store.state(7, today, source).stage);
        assertFalse(reply(UsageGoalIntent.MORE, 102));
        assertFalse(reply("강의 하나만 더 볼래", 103));
        assertNull(new JourneyStore(db).entry(7, today));
        assertNull(store.pendingFollowUpText(7, today));
        assertEquals(-1L, store.confirmedAt(7, today));
        assertUnchangedLegacy();
        assertEquals(3, scalar("SELECT COUNT(*) FROM messages"));
    }

    public void testMoreOffersDurationWithoutPlanAndOnlyExplicitConfirmationSaves() {
        assertTrue(reply(UsageGoalIntent.MORE, 101));
        assertEquals("choose_duration", store.state(7, today, source).stage);
        assertNull(new JourneyStore(db).entry(7, today));
        assertTrue(reply("강의 하나만 더 볼래", 102));
        assertEquals("proposed", store.state(7, today, source).stage);
        assertNull(new JourneyStore(db).entry(7, today));
        assertNull(store.pendingFollowUpText(7, today));
        assertFalse(reply("응", 103));
        assertNull(new JourneyStore(db).entry(7, today));
        assertTrue(reply(UsageGoalIntent.CONFIRM, 104));
        JourneyStore.Entry plan = new JourneyStore(db).entry(7, today);
        assertEquals("강의 하나만 더 볼래", plan.action);
        assertEquals("planned", plan.outcome);
        assertEquals("", plan.note);
        assertEquals(104L, store.confirmedAt(7, today));
        assertEquals(plan.action, store.pendingFollowUpText(7, today));
        assertFalse(reply(UsageGoalIntent.CONFIRM, 105));
        assertFalse(reply(UsageGoalIntent.MORE, 106));
        assertEquals(7, scalar("SELECT COUNT(*) FROM messages"));
        assertEquals(1, scalar("SELECT COUNT(*) FROM journey_entries"));
        assertUnchangedLegacy();
    }

    public void testUnselectedZeroSourceFindsInitialAskingAndProposalAfterReopen() {
        assertNotNull(store.state(7, today, 0));
        assertEquals("initial", store.state(7, today, 0).stage);
        assertTrue(store.reply(7, today, 0, UsageGoalIntent.MORE, 101, true));
        store = new UsageGoalConversationStore(db);
        assertEquals("choose_duration", store.state(7, today, 0).stage);
        assertTrue(store.reply(7, today, 0, "강의 하나만 더 볼래", 102, true));
        store = new UsageGoalConversationStore(db);
        assertEquals("proposed", store.state(7, today, 0).stage);
        assertTrue(store.reply(7, today, 0, UsageGoalIntent.CONFIRM, 103, true));
        assertEquals("confirmed", store.state(7, today, 0).stage);
    }

    public void testDirectGoalReplyCanProposeAndCancelDoesNotSave() {
        assertTrue(reply("강의 하나만 더 볼래", 101));
        assertEquals("proposed", store.state(7, today, source).stage);
        assertNull(new JourneyStore(db).entry(7, today));
        assertTrue(reply(UsageGoalIntent.CANCEL, 102));
        assertEquals("closed", store.state(7, today, source).stage);
        assertNull(new JourneyStore(db).entry(7, today));
        assertFalse(reply(UsageGoalIntent.CONFIRM, 103));
    }

    public void testNoIntentAndCasualQuestionsNeverBecomeGoals() {
        assertTrue(reply(UsageGoalIntent.MORE, 101));
        for (String text : new String[]{"응", "아니", "고마워", "오늘 뭐 했어?", "강의가 재밌어?",
                "뭘 더 볼래", "강의 보지 않을래", "강의 안 볼래", "강의 안볼래"}) {
            assertFalse(text, reply(text, 102));
        }
        assertEquals("choose_duration", store.state(7, today, source).stage);
        assertNull(new JourneyStore(db).entry(7, today));
        assertTrue(reply("아직 모르겠어", 103));
        assertEquals("closed", store.state(7, today, source).stage);
        assertNull(new JourneyStore(db).entry(7, today));
        assertUnchangedLegacy();
    }

    public void testExistingPlanAndItsReviewAreNeverOverwritten() {
        JourneyStore journey = new JourneyStore(db);
        journey.savePlan(7, today, "Existing plan", "Cue", "", 50);
        journey.review(7, today, "partial", "Kept review", 51);
        assertTrue(reply("강의 하나만 더 볼래", 101));
        assertTrue(reply(UsageGoalIntent.CONFIRM, 102));
        JourneyStore.Entry entry = journey.entry(7, today);
        assertEquals("Existing plan", entry.action);
        assertEquals("Cue", entry.cue);
        assertEquals("partial", entry.outcome);
        assertEquals("Kept review", entry.note);
        assertEquals(51L, entry.updatedAt);
        assertNull(store.pendingFollowUpText(7, today));
        assertEquals(-1L, store.confirmedAt(7, today));
    }

    public void testDisabledHistoricalWrongFriendAndUnselectedOldReplyDoNothing() {
        assertFalse(store.reply(7, today, source, UsageGoalIntent.MORE, 101, false));
        String yesterday = LocalDate.now().minusDays(1).toString();
        long old = new UsageCheckInStore(db).save(7, "qa.goal", yesterday, "Old", 1).message;
        assertNull(store.state(7, today, old));
        assertFalse(store.reply(7, yesterday, old, "강의 하나만 더 볼래", 102, true));
        assertFalse(store.reply(9, today, source, UsageGoalIntent.MORE, 102, true));
        assertFalse(store.reply(7, today, old, UsageGoalIntent.MORE, 102, true));
        // Another ordinary conversation followed the check-in: do not infer a goal reply.
        db.execSQL("INSERT INTO messages(friend,content,is_user,created) VALUES(7,'Ordinary user',1,103)");
        assertFalse(store.reply(7, today, 0, "강의 하나만 더 볼래", 104, true));
        assertEquals(0, scalar("SELECT COUNT(*) FROM usage_goal_conversations"));
        assertNull(new JourneyStore(db).entry(7, today));
        // Explicitly selecting today's original check-in is still allowed.
        assertTrue(reply("강의 하나만 더 볼래", 105));
    }

    public void testFollowUpRequiresTransactionAndMatchingIncomingAndIsConsumedOnce() {
        confirm();
        long incoming = incoming(7, 105);
        try {
            store.markFollowUpSent(7, today, incoming);
            fail("Follow-up needs one receipt transaction");
        } catch (IllegalStateException expected) { }
        db.beginTransaction();
        try {
            try {
                store.markFollowUpSent(9, today, incoming);
                fail("Wrong friend accepted");
            } catch (IllegalStateException expected) { }
            try {
                store.markFollowUpSent(7, today, source);
                fail("Old message accepted");
            } catch (IllegalArgumentException expected) { }
            store.markFollowUpSent(7, today, incoming);
            assertNull(store.pendingFollowUpText(7, today));
            try {
                store.markFollowUpSent(7, today, incoming);
                fail("Repeated follow-up accepted");
            } catch (IllegalStateException expected) { }
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
        db.delete("messages", "id=?", new String[]{"" + incoming});
        assertNull(store.pendingFollowUpText(7, today));
        assertEquals(102L, store.confirmedAt(7, today));
        assertEquals("planned", new JourneyStore(db).entry(7, today).outcome);
        assertUnchangedLegacy();
    }

    public void testFollowUpRollbackRestoresReceiptAndNoIncomingRemains() {
        confirm();
        db.beginTransaction();
        try {
            store.markFollowUpSent(7, today, incoming(7, 105));
            assertNull(store.pendingFollowUpText(7, today));
        } finally { db.endTransaction(); }
        assertEquals("강의 하나만 더 볼래", store.pendingFollowUpText(7, today));
        assertEquals(5, scalar("SELECT COUNT(*) FROM messages"));
        assertEquals(0, scalar("SELECT followed_up FROM usage_goal_conversations"));
    }

    public void testMessageFailureRollsBackPlanAndStageTogether() {
        assertTrue(reply("강의 하나만 더 볼래", 101));
        db.execSQL("CREATE TRIGGER reject_goal_message BEFORE INSERT ON messages BEGIN"
                + " SELECT RAISE(ABORT,'qa rejected'); END");
        try {
            reply(UsageGoalIntent.CONFIRM, 102);
            fail("Message error hidden");
        } catch (SQLiteConstraintException expected) { }
        assertFalse(db.inTransaction());
        assertNull(new JourneyStore(db).entry(7, today));
        assertEquals("proposed", store.state(7, today, source).stage);
        assertEquals(-1L, store.confirmedAt(7, today));
        assertEquals(3, scalar("SELECT COUNT(*) FROM messages"));
        db.execSQL("DROP TRIGGER reject_goal_message");
        assertTrue(reply(UsageGoalIntent.CONFIRM, 103));
        assertEquals(103L, store.confirmedAt(7, today));
    }

    public void testRestartPreservesAskingProposalConfirmationAndAccountIsolation() throws Exception {
        File file = File.createTempFile("usage-goal-", ".db",
                getInstrumentation().getTargetContext().getCacheDir());
        try {
            long checkIn;
            long followUp;
            try (SQLiteDatabase first = SQLiteDatabase.openOrCreateDatabase(file, null)) {
                fixture(first);
                checkIn = new UsageCheckInStore(first).save(7, "qa.goal", today, "Question", 100).message;
                assertTrue(new UsageGoalConversationStore(first).reply(7, today, checkIn,
                        UsageGoalIntent.MORE, 101, true));
            }
            try (SQLiteDatabase second = SQLiteDatabase.openOrCreateDatabase(file, null)) {
                second.setForeignKeyConstraintsEnabled(true);
                UsageGoalConversationStore reopened = new UsageGoalConversationStore(second);
                assertEquals("choose_duration", reopened.state(7, today, 0).stage);
                assertTrue(reopened.reply(7, today, 0, "강의 하나만 더 볼래", 102, true));
            }
            try (SQLiteDatabase third = SQLiteDatabase.openOrCreateDatabase(file, null)) {
                third.setForeignKeyConstraintsEnabled(true);
                UsageGoalConversationStore reopened = new UsageGoalConversationStore(third);
                assertEquals("proposed", reopened.state(7, today, 0).stage);
                assertTrue(reopened.reply(7, today, 0, UsageGoalIntent.CONFIRM, 103, true));
            }
            try (SQLiteDatabase fourth = SQLiteDatabase.openOrCreateDatabase(file, null)) {
                fourth.setForeignKeyConstraintsEnabled(true);
                UsageGoalConversationStore reopened = new UsageGoalConversationStore(fourth);
                assertEquals("confirmed", reopened.state(7, today, 0).stage);
                assertEquals(103L, reopened.confirmedAt(7, today));
                assertEquals("강의 하나만 더 볼래", reopened.pendingFollowUpText(7, today));
                assertEquals("planned", new JourneyStore(fourth).entry(7, today).outcome);
                fourth.beginTransaction();
                try {
                    ContentValues values = new ContentValues();
                    values.put("friend", 7); values.put("content", "Follow-up");
                    values.put("is_user", 0); values.put("created", 104);
                    followUp = fourth.insertOrThrow("messages", null, values);
                    reopened.markFollowUpSent(7, today, followUp);
                    fourth.setTransactionSuccessful();
                } finally { fourth.endTransaction(); }
            }
            try (SQLiteDatabase fifth = SQLiteDatabase.openOrCreateDatabase(file, null)) {
                fifth.setForeignKeyConstraintsEnabled(true);
                UsageGoalConversationStore reopened = new UsageGoalConversationStore(fifth);
                assertEquals("followup", reopened.state(7, today, followUp).stage);
                assertEquals("planned", new JourneyStore(fifth).entry(7, today).outcome);
                assertTrue(reopened.reply(7, today, followUp, UsageGoalIntent.FINISHED, 105, true));
            }
            try (SQLiteDatabase sixth = SQLiteDatabase.openOrCreateDatabase(file, null)) {
                sixth.setForeignKeyConstraintsEnabled(true);
                UsageGoalConversationStore reopened = new UsageGoalConversationStore(sixth);
                assertNull(reopened.state(7, today, followUp));
                assertNull(reopened.pendingFollowUpText(7, today));
                assertFalse(reopened.reply(7, today, followUp, UsageGoalIntent.NOT_YET, 106, true));
                assertEquals("done", new JourneyStore(sixth).entry(7, today).outcome);
            }
            assertEquals(0, scalar("SELECT COUNT(*) FROM usage_goal_conversations"));
            assertNull(store.pendingFollowUpText(7, today));
        } finally { assertTrue(SQLiteDatabase.deleteDatabase(file)); }
    }

    public void testDeletedFriendAndDeletedCheckInNeverAttachToReusedIds() {
        confirm();
        db.delete("messages", "id=?", new String[]{"" + source});
        assertNull(store.pendingFollowUpText(7, today));
        db.delete("friends", "id=7", null);
        db.execSQL("INSERT INTO friends(id,package,name) VALUES(7,'qa.reused','New friend')");
        assertNull(store.pendingFollowUpText(7, today));
        assertEquals(-1L, store.confirmedAt(7, today));
        assertEquals(0, scalar("SELECT COUNT(*) FROM usage_goal_conversations"));
        assertEquals(0, scalar("SELECT COUNT(*) FROM usage_goal_messages"));
        try (Cursor check = db.rawQuery("PRAGMA foreign_key_check", null)) {
            assertEquals(0, check.getCount());
        }
    }

    public void testHistoricalConfirmationCannotProduceFollowUp() {
        confirm();
        String yesterday = LocalDate.now().minusDays(1).toString();
        ContentValues day = new ContentValues();
        day.put("day", yesterday);
        db.update("usage_checkins", day, "message=?", new String[]{"" + source});
        db.update("usage_goal_conversations", day, "friend=7", null);
        assertEquals(102L, store.confirmedAt(7, yesterday));
        assertNull(store.pendingFollowUpText(7, yesterday));
        db.beginTransaction();
        try {
            try {
                store.markFollowUpSent(7, yesterday, incoming(7, 105));
                fail("Historical goal accepted");
            } catch (IllegalStateException expected) { }
        } finally { db.endTransaction(); }
        assertEquals(0, scalar("SELECT followed_up FROM usage_goal_conversations"));
    }

    public void testPackageChangeCannotRebindExistingDailyConversation() {
        confirm();
        db.execSQL("UPDATE friends SET package='qa.changed' WHERE id=7");
        long otherSource = new UsageCheckInStore(db)
                .save(7, "qa.changed", today, "Different app check-in", 103).message;
        assertTrue(otherSource > 0);
        assertNull(store.state(7, today, otherSource));
        assertFalse(store.reply(7, today, otherSource, UsageGoalIntent.MORE, 104, true));
        assertNull(store.pendingFollowUpText(7, today));
        assertEquals("강의 하나만 더 볼래", new JourneyStore(db).entry(7, today).action);
        assertEquals(1, scalar("SELECT COUNT(*) FROM usage_goal_conversations"));
    }

    public void testFollowUpRejectsInitialQuickRepliesAndRecordsDoneOnlyOnExplicitChoice() {
        long followUp = followUp();
        assertEquals("followup", store.state(7, today, followUp).stage);
        assertEquals(followUp, store.state(7, today, 0).checkInMessage);
        for (String initial : new String[]{UsageGoalIntent.DONE, UsageGoalIntent.MORE,
                UsageGoalIntent.CONFIRM, "강의 하나만 더 볼래", "응"}) {
            assertFalse(store.reply(7, today, followUp, initial, 106, true));
        }
        assertEquals("planned", new JourneyStore(db).entry(7, today).outcome);
        assertEquals(0, scalar("SELECT COUNT(*) FROM usage_goal_outcomes"));
        assertTrue(store.reply(7, today, 0, UsageGoalIntent.FINISHED, 107, true));
        assertEquals("done", new JourneyStore(db).entry(7, today).outcome);
        assertEquals(1, scalar("SELECT COUNT(*) FROM usage_goal_outcomes WHERE choice='done'"));
        assertFalse(store.reply(7, today, followUp, UsageGoalIntent.FINISHED, 108, true));
        assertNull(store.state(7, today, followUp));
        assertNull(store.pendingFollowUpText(7, today));
        assertUnchangedLegacy();
    }

    public void testNotYetKeepsPlanUnreviewedConsumesPromptAndAllowsLaterManualCompletion() {
        long followUp = followUp();
        JourneyStore journey = new JourneyStore(db);
        long plannedAt = journey.entry(7, today).updatedAt;
        assertFalse(store.reply(7, today, followUp, UsageGoalIntent.NOT_YET, 106, false));
        assertEquals("planned", journey.entry(7, today).outcome);
        assertTrue(store.reply(7, today, followUp, UsageGoalIntent.NOT_YET, 107, true));
        assertEquals("planned", journey.entry(7, today).outcome);
        assertEquals("", journey.entry(7, today).note);
        assertEquals(plannedAt, journey.entry(7, today).updatedAt);
        assertEquals(1, scalar("SELECT COUNT(*) FROM usage_goal_outcomes WHERE choice='kept'"));
        assertEquals(0, scalar("SELECT COUNT(*) FROM usage_goal_outcomes WHERE choice='partial'"));
        assertNull(store.state(7, today, followUp));
        assertNull(store.pendingFollowUpText(7, today));
        assertFalse(store.reply(7, today, followUp, UsageGoalIntent.FINISHED, 108, true));
        assertEquals("planned", journey.entry(7, today).outcome);
        // Ending the reminder does not end the plan: the normal manual review remains available.
        journey.review(7, today, "done", "Finished later", 109);
        assertEquals("done", journey.entry(7, today).outcome);
        assertEquals("Finished later", journey.entry(7, today).note);
        assertEquals(1, scalar("SELECT COUNT(*) FROM usage_goal_outcomes"));
        assertUnchangedLegacy();
    }

    public void testFollowUpDoesNotOverwriteAnAlreadyReviewedPlan() {
        long followUp = followUp();
        JourneyStore journey = new JourneyStore(db);
        journey.review(7, today, "rest", "Manual review", 106);
        assertTrue(store.reply(7, today, followUp, UsageGoalIntent.FINISHED, 107, true));
        assertEquals("rest", journey.entry(7, today).outcome);
        assertEquals("Manual review", journey.entry(7, today).note);
        assertEquals(106L, journey.entry(7, today).updatedAt);
        assertEquals(1, scalar("SELECT COUNT(*) FROM usage_goal_outcomes WHERE choice='kept'"));
    }

    public void testFollowUpDoesNotReviewAChangedPlan() {
        long followUp = followUp();
        JourneyStore journey = new JourneyStore(db);
        journey.savePlan(7, today, "Different plan", "", "", 106);
        assertTrue(store.reply(7, today, followUp, UsageGoalIntent.FINISHED, 107, true));
        assertEquals("Different plan", journey.entry(7, today).action);
        assertEquals("planned", journey.entry(7, today).outcome);
        assertEquals(1, scalar("SELECT COUNT(*) FROM usage_goal_outcomes WHERE choice='kept'"));
    }

    public void testEditedOrReviewedPlansNeverPromptForTheOldGoal() {
        confirm();
        JourneyStore journey=new JourneyStore(db);
        String original=journey.entry(7,today).action;
        assertEquals(original,store.pendingFollowUpText(7,today));
        journey.savePlan(7,today,"다른 일","","",106);
        assertNull(store.pendingFollowUpText(7,today));
        journey.savePlan(7,today,original,"","",107);
        journey.review(7,today,"done","직접 완료",108);
        assertNull(store.pendingFollowUpText(7,today));
    }

    public void testOutcomeMessageFailureRollsBackReviewAndReceiptTogether() {
        long followUp = followUp();
        db.execSQL("CREATE TRIGGER reject_outcome_message BEFORE INSERT ON messages BEGIN"
                + " SELECT RAISE(ABORT,'qa rejected'); END");
        try {
            store.reply(7, today, followUp, UsageGoalIntent.FINISHED, 106, true);
            fail("Outcome message failure hidden");
        } catch (SQLiteConstraintException expected) { }
        assertEquals("planned", new JourneyStore(db).entry(7, today).outcome);
        assertEquals(0, scalar("SELECT COUNT(*) FROM usage_goal_outcomes"));
        assertEquals("followup", new UsageGoalConversationStore(db).state(7, today, followUp).stage);
        db.execSQL("DROP TRIGGER reject_outcome_message");
        assertTrue(store.reply(7, today, followUp, UsageGoalIntent.FINISHED, 107, true));
        assertEquals("done", new JourneyStore(db).entry(7, today).outcome);
    }

    public void testVagueRepliesAndLeisureOfferOnlyDurationWithoutCreatingGoal() {
        for (String text : new String[]{UsageGoalIntent.MORE, "아직 좀 할 게 남은거같아",
                "아직 좀 할게 남은거같아", "아직 좀 할 게 남은 것 같아",
                "아직 좀 할게 남은 것 같아", "아직 할 게 남았어", "조금 남았어",
                "그냥 보는 중이야", "그냥 보고 있어", "그냥 더 볼래"}) {
            db.delete("usage_goal_conversations", null, null);
            assertTrue(text, reply(text, 101));
            assertEquals("choose_duration", store.state(7, today, source).stage);
            assertEquals("choose_duration", store.dailyStage(7, today));
            assertNull(new JourneyStore(db).entry(7, today));
            assertNull(store.pendingFollowUpSpec(7, today));
            assertEquals("", string("SELECT goal FROM usage_goal_conversations WHERE friend=7"));
            String response = string("SELECT content FROM messages WHERE friend=7 ORDER BY id DESC LIMIT 1");
            assertTrue(response, response.contains("얼마나 남았는지"));
            assertFalse(response, response.contains("5분 더"));
            assertFalse(response, response.contains("10분 더"));
            assertFalse(response, response.contains("목표"));
            assertFalse(response, response.contains("저장"));
            assertEquals(text, string("SELECT content FROM messages WHERE friend=7 AND is_user=1"
                    + " ORDER BY id DESC LIMIT 1"));
        }
        assertUnchangedLegacy();
    }

    public void testLocalizedChoicesUseSharedCopyAndKeepMeaningfulClickedText() {
        for (String pkg : new String[]{"com.sec.android.gallery3d", "com.sec.android.app.clockpackage",
                "com.sec.android.app.popupcalculator", "com.google.android.youtube", "qa.generic"}) {
            db.delete("usage_goal_conversations", null, null);
            ContentValues packageName = new ContentValues();
            packageName.put("package", pkg);
            db.update("friends", packageName, "id=7", null);
            db.update("usage_checkins", packageName, "message=?", new String[]{"" + source});
            String more = UsageConversationCopy.more(pkg);
            assertTrue(reply(more, 101));
            assertEquals("choose_duration", store.dailyStage(7, today));
            assertEquals(more, string("SELECT content FROM messages WHERE is_user=1 ORDER BY id DESC LIMIT 1"));
            db.delete("usage_goal_conversations", null, null);
            String done = UsageConversationCopy.done(pkg);
            assertTrue(reply(done, 102));
            assertEquals("closed", store.dailyStage(7, today));
            assertEquals(done, string("SELECT content FROM messages WHERE is_user=1 ORDER BY id DESC LIMIT 1"));
            assertNull(store.pendingFollowUpSpec(7, today));
        }
        assertNull(new JourneyStore(db).entry(7, today));
        assertUnchangedLegacy();
    }

    public void testAppSpecificCasualObservationsStayLocalWithNeutralDurationReply() {
        String[] packages = {"com.sec.android.gallery3d", "com.sec.android.app.clockpackage"};
        String[] observations = {"사진이 많네", "시간이 벌써 이렇게 됐네"};
        for (int i = 0; i < packages.length; i++) {
            db.delete("usage_goal_conversations", null, null);
            ContentValues packageName = new ContentValues();
            packageName.put("package", packages[i]);
            db.update("friends", packageName, "id=7", null);
            db.update("usage_checkins", packageName, "message=?", new String[]{"" + source});
            assertTrue(reply(observations[i], 101));
            assertEquals("choose_duration", store.dailyStage(7, today));
            assertEquals("", store.state(7, today, source).goal);
            assertEquals(observations[i], string("SELECT content FROM messages"
                    + " WHERE is_user=1 ORDER BY id DESC LIMIT 1"));
            assertEquals(UsageConversationCopy.neutralReply(packages[i]),
                    string("SELECT content FROM messages WHERE is_user=0 ORDER BY id DESC LIMIT 1"));
            assertNull(new JourneyStore(db).entry(7, today));
            assertNull(store.pendingFollowUpSpec(7, today));
            assertUnchangedLegacy();
        }
    }

    public void testCasualAllowanceDoesNotConsumeUnrelatedQuestionsOrClosedAndScheduledConversation() {
        ContentValues packageName = new ContentValues();
        packageName.put("package", "com.sec.android.gallery3d");
        db.update("friends", packageName, "id=7", null);
        db.update("usage_checkins", packageName, "message=?", new String[]{"" + source});
        for (String text : new String[]{"오늘 뭐 했어?", "사진이 많네?", "사진이 많네. 뭐부터 지울까?",
                "시간이 벌써 이렇게 됐네", "배고프네", "고마워"}) {
            assertFalse(text, reply(text, 101));
        }
        assertNull(store.dailyStage(7, today));
        assertEquals(1, scalar("SELECT COUNT(*) FROM messages"));
        assertTrue(reply("사진이 많네", 102));
        assertFalse(reply("오늘 뭐 했어?", 103));
        assertTrue(reply(UsageGoalIntent.FIVE_MINUTES, 104));
        assertFalse(reply("사진이 많네", 105));
        assertEquals(104L, store.pendingFollowUpSpec(7, today).since);
        assertTrue(reply(UsageGoalIntent.MUTE, 106));
        assertFalse(reply("사진이 많네", 107));
        assertEquals("closed", store.dailyStage(7, today));
        assertNull(new JourneyStore(db).entry(7, today));
        assertUnchangedLegacy();
    }

    public void testDurationRecordsStartOnceAndKeepsExistingPlan() {
        JourneyStore journey = new JourneyStore(db);
        journey.savePlan(7, today, "Unrelated plan", "Cue", "", 50);
        assertTrue(reply("아직 좀 할게 남은거같아", 101));
        assertTrue(reply(UsageGoalIntent.FIVE_MINUTES, 102));
        UsageGoalConversationStore.FollowUpSpec spec = store.pendingFollowUpSpec(7, today);
        assertNotNull(spec);
        assertEquals(102L, spec.since);
        assertEquals(5, spec.minutes);
        assertEquals("", spec.goal);
        assertEquals("extension_set", store.dailyStage(7, today));
        assertFalse(reply(UsageGoalIntent.FIVE_MINUTES, 103));
        assertFalse(reply(UsageGoalIntent.TEN_MINUTES, 104));
        assertFalse(reply(UsageGoalIntent.CONFIRM, 105));
        store = new UsageGoalConversationStore(db);
        assertEquals(102L, store.pendingFollowUpSpec(7, today).since);
        assertEquals(5, store.pendingFollowUpSpec(7, today).minutes);
        assertEquals(1, scalar("SELECT COUNT(*) FROM usage_goal_conversations"));
        assertEquals(1, scalar("SELECT COUNT(*) FROM journey_entries"));
        assertEquals("Unrelated plan", journey.entry(7, today).action);
        assertEquals("planned", journey.entry(7, today).outcome);
        assertEquals(50L, journey.entry(7, today).updatedAt);
        assertNull(store.pendingFollowUpText(7, today));
        assertEquals(-1L, store.confirmedAt(7, today));
        assertUnchangedLegacy();
    }

    public void testUnselectedDurationSurvivesIntermediateOrdinaryChatWithoutMakingGoal() {
        assertTrue(reply("그냥 보는 중이야", 101));
        db.execSQL("INSERT INTO messages(friend,content,is_user,created) VALUES(7,'Ordinary chat',0,102)");
        store = new UsageGoalConversationStore(db);
        assertEquals("choose_duration", store.state(7, today, 0).stage);
        assertFalse(store.reply(7, today, 0, "응", 103, true));
        assertFalse(store.reply(7, today, 0, "사진이 예쁘네", 103, true));
        assertTrue(store.reply(7, today, 0, UsageGoalIntent.TEN_MINUTES, 104, true));
        assertEquals(10, store.pendingFollowUpSpec(7, today).minutes);
        assertEquals(104L, store.pendingFollowUpSpec(7, today).since);
        assertNull(new JourneyStore(db).entry(7, today));
        assertUnchangedLegacy();
    }

    public void testExplicitPhotoGoalStillRequiresConfirmationAndUsesOneMinuteFollowUp() {
        assertTrue(reply("사진 정리만 마저 할래", 101));
        assertEquals("proposed", store.dailyStage(7, today));
        assertNull(new JourneyStore(db).entry(7, today));
        assertNull(store.pendingFollowUpSpec(7, today));
        assertTrue(reply(UsageGoalIntent.CONFIRM, 102));
        UsageGoalConversationStore.FollowUpSpec spec = store.pendingFollowUpSpec(7, today);
        assertEquals(102L, spec.since);
        assertEquals(1, spec.minutes);
        assertEquals("사진 정리만 마저 할래", spec.goal);
        assertEquals("사진 정리만 마저 할래", new JourneyStore(db).entry(7, today).action);
    }

    public void testMuteBeforeAndAfterDurationAndConfirmedGoalPreventsDispatch() {
        assertTrue(reply(UsageGoalIntent.MUTE, 101));
        assertEquals("closed", store.dailyStage(7, today));
        assertNull(store.pendingFollowUpSpec(7, today));
        assertFalse(reply(UsageGoalIntent.FIVE_MINUTES, 102));
        db.delete("usage_goal_conversations", null, null);
        assertTrue(reply(UsageGoalIntent.MORE, 103));
        assertTrue(reply(UsageGoalIntent.TEN_MINUTES, 104));
        assertTrue(reply(UsageGoalIntent.MUTE, 105));
        assertEquals("closed", store.dailyStage(7, today));
        assertFalse(reply(UsageGoalIntent.MUTE, 106));
        assertNull(store.pendingFollowUpSpec(7, today));
        assertEquals(0, scalar("SELECT COUNT(*) FROM usage_followups"));
        db.beginTransaction();
        try {
            try {
                store.markFollowUpSent(7, today, incoming(7, 107));
                fail("Muted extension dispatched");
            } catch (IllegalStateException expected) { }
        } finally { db.endTransaction(); }
        db.delete("usage_goal_conversations", null, null);
        confirm();
        assertTrue(reply(UsageGoalIntent.MUTE, 108));
        assertNull(store.pendingFollowUpSpec(7, today));
        assertEquals("planned", new JourneyStore(db).entry(7, today).outcome);
        assertEquals("closed", store.dailyStage(7, today));
        assertUnchangedLegacy();
    }

    public void testDurationFollowUpSharesDailyReceiptRejectsStaleInitialAndNeverReviewsPlan() {
        JourneyStore journey = new JourneyStore(db);
        journey.savePlan(7, today, "Unrelated plan", "", "", 50);
        assertTrue(reply(UsageGoalIntent.MORE, 101));
        assertTrue(reply(UsageGoalIntent.FIVE_MINUTES, 102));
        long followUp;
        db.beginTransaction();
        try {
            UsageCheckInStore.Saved saved = new UsageCheckInStore(db)
                    .saveFollowUp(7, "qa.goal", today, "Local duration follow-up", 105);
            assertTrue(saved.created);
            followUp = saved.message;
            store.markFollowUpSent(7, today, followUp);
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
        assertNull(store.pendingFollowUpSpec(7, today));
        assertEquals("extension_followup", store.state(7, today, followUp).stage);
        assertEquals("extension_followup", store.dailyStage(7, today));
        assertNull(store.state(7, today, source));
        assertFalse(reply(UsageGoalIntent.MUTE, 106));
        assertFalse(reply(UsageGoalIntent.FIVE_MINUTES, 106));
        assertFalse(store.reply(7, today, followUp, UsageGoalIntent.TEN_MINUTES, 106, true));
        assertTrue(store.reply(7, today, followUp, UsageGoalIntent.FINISHED, 107, true));
        assertEquals("planned", journey.entry(7, today).outcome);
        assertEquals(50L, journey.entry(7, today).updatedAt);
        assertEquals(1, scalar("SELECT COUNT(*) FROM usage_goal_outcomes WHERE choice='kept'"));
        assertNull(store.state(7, today, followUp));
        assertEquals("closed", store.dailyStage(7, today));
        assertFalse(store.reply(7, today, followUp, UsageGoalIntent.FINISHED, 108, true));
        assertFalse(new UsageCheckInStore(db).saveFollowUp(7, "qa.goal", today, "Retry", 109).created);
        assertEquals(1, scalar("SELECT COUNT(*) FROM usage_followups"));
        assertUnchangedLegacy();
    }

    public void testDurationFollowUpMuteConsumesOnlyPromptWithoutSavingAnything() {
        assertTrue(reply(UsageGoalIntent.TEN_MINUTES, 101));
        long followUp;
        db.beginTransaction();
        try {
            followUp = incoming(7, 105);
            store.markFollowUpSent(7, today, followUp);
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
        assertTrue(store.reply(7, today, followUp, UsageGoalIntent.MUTE, 106, true));
        assertNull(new JourneyStore(db).entry(7, today));
        assertEquals("closed", store.dailyStage(7, today));
        assertNull(store.pendingFollowUpSpec(7, today));
        assertEquals(1, scalar("SELECT COUNT(*) FROM usage_followups"));
        assertUnchangedLegacy();
    }

    public void testDurationChoiceAndFollowUpFailuresRollbackForRetry() {
        assertTrue(reply(UsageGoalIntent.MORE, 101));
        db.execSQL("CREATE TRIGGER reject_duration_message BEFORE INSERT ON messages BEGIN"
                + " SELECT RAISE(ABORT,'qa rejected'); END");
        try {
            reply(UsageGoalIntent.FIVE_MINUTES, 102);
            fail("Duration message error hidden");
        } catch (SQLiteConstraintException expected) { }
        assertEquals("choose_duration", store.dailyStage(7, today));
        assertNull(store.pendingFollowUpSpec(7, today));
        db.execSQL("DROP TRIGGER reject_duration_message");
        assertTrue(reply(UsageGoalIntent.FIVE_MINUTES, 103));
        db.beginTransaction();
        try {
            UsageCheckInStore.Saved saved = new UsageCheckInStore(db)
                    .saveFollowUp(7, "qa.goal", today, "Rollback", 105);
            store.markFollowUpSent(7, today, saved.message);
        } finally { db.endTransaction(); }
        assertEquals(0, scalar("SELECT COUNT(*) FROM usage_followups"));
        assertEquals("extension_set", store.dailyStage(7, today));
        assertEquals(103L, store.pendingFollowUpSpec(7, today).since);
        assertTrue(reply(UsageGoalIntent.MUTE, 106));
        db.beginTransaction();
        try {
            long message = new UsageCheckInStore(db)
                    .saveFollowUp(7, "qa.goal", today, "Stale dispatch", 107).message;
            try {
                store.markFollowUpSent(7, today, message);
                fail("Dispatch accepted after mute");
            } catch (IllegalStateException expected) { }
        } finally { db.endTransaction(); }
        assertEquals(0, scalar("SELECT COUNT(*) FROM usage_followups"));
        assertEquals("closed", store.dailyStage(7, today));
        assertNull(new JourneyStore(db).entry(7, today));
    }

    public void testExistingDailyFollowUpReceiptBlocksBothPathsEvenAfterMessageDeletion() {
        long sent = new UsageCheckInStore(db).saveFollowUp(7, "qa.goal", today, "Earlier follow-up", 99).message;
        assertTrue(reply(UsageGoalIntent.FIVE_MINUTES, 101));
        assertNull(store.pendingFollowUpSpec(7, today));
        db.delete("messages", "id=?", new String[]{"" + sent});
        assertNull(store.pendingFollowUpSpec(7, today));
        db.delete("usage_goal_conversations", null, null);
        confirm();
        assertNull(store.pendingFollowUpSpec(7, today));
        assertNull(store.pendingFollowUpText(7, today));
        assertEquals(1, scalar("SELECT COUNT(*) FROM usage_followups"));
    }

    public void testDurationPackagesAndDatesAreIndependentAndPackageReplacementCannotRebind() {
        long other = new UsageCheckInStore(db).save(9, "qa.other", today, "Other question", 100).message;
        assertTrue(reply(UsageGoalIntent.FIVE_MINUTES, 101));
        assertTrue(store.reply(9, today, other, UsageGoalIntent.TEN_MINUTES, 102, true));
        assertEquals(5, store.pendingFollowUpSpec(7, today).minutes);
        assertEquals(10, store.pendingFollowUpSpec(9, today).minutes);
        assertFalse(store.reply(9, today, source, UsageGoalIntent.MUTE, 103, true));
        String yesterday = LocalDate.now().minusDays(1).toString();
        long old = new UsageCheckInStore(db).save(7, "qa.goal", yesterday, "Old question", 1).message;
        assertNull(store.dailyStage(7, yesterday));
        assertNull(store.pendingFollowUpSpec(7, yesterday));
        assertFalse(store.reply(7, yesterday, old, UsageGoalIntent.FIVE_MINUTES, 103, true));
        db.execSQL("UPDATE friends SET package='qa.changed' WHERE id=7");
        assertNull(store.dailyStage(7, today));
        assertNull(store.pendingFollowUpSpec(7, today));
        assertFalse(reply(UsageGoalIntent.MUTE, 104));
        assertEquals(10, store.pendingFollowUpSpec(9, today).minutes);
        assertUnchangedLegacy();
    }

    public void testDateRolloverNeverRevivesYesterdayAndAllowsNewDailyChoice() {
        assertTrue(reply(UsageGoalIntent.FIVE_MINUTES, 101));
        String yesterday = LocalDate.now().minusDays(1).toString();
        ContentValues oldDay = new ContentValues();
        oldDay.put("day", yesterday);
        db.update("usage_checkins", oldDay, "message=?", new String[]{"" + source});
        db.update("usage_goal_conversations", oldDay, "friend=7", null);
        assertNull(store.pendingFollowUpSpec(7, yesterday));
        assertNull(store.dailyStage(7, yesterday));
        assertFalse(store.reply(7, yesterday, source, UsageGoalIntent.MUTE, 102, true));
        long fresh = new UsageCheckInStore(db).save(7, "qa.goal", today, "Today's question", 103).message;
        assertNull(store.state(7, today, source));
        assertTrue(store.reply(7, today, fresh, UsageGoalIntent.TEN_MINUTES, 104, true));
        assertEquals(2, scalar("SELECT COUNT(*) FROM usage_goal_conversations"));
        assertEquals(10, store.pendingFollowUpSpec(7, today).minutes);
        assertEquals(104L, store.pendingFollowUpSpec(7, today).since);
        assertEquals("extension_set", store.dailyStage(7, today));
        assertNull(new JourneyStore(db).entry(7, today));
        assertUnchangedLegacy();
    }

    public void testDurationDiskRestartAndSeparateAccountKeepChoicesPrivate() throws Exception {
        File file = File.createTempFile("usage-duration-", ".db",
                getInstrumentation().getTargetContext().getCacheDir());
        try {
            long checkIn;
            try (SQLiteDatabase first = SQLiteDatabase.openOrCreateDatabase(file, null)) {
                fixture(first);
                checkIn = new UsageCheckInStore(first).save(7, "qa.goal", today, "Question", 100).message;
                UsageGoalConversationStore local = new UsageGoalConversationStore(first);
                assertTrue(local.reply(7, today, checkIn, "그냥 보는 중이야", 101, true));
                assertTrue(local.reply(7, today, checkIn, UsageGoalIntent.TEN_MINUTES, 102, true));
            }
            try (SQLiteDatabase second = SQLiteDatabase.openOrCreateDatabase(file, null)) {
                second.setForeignKeyConstraintsEnabled(true);
                UsageGoalConversationStore local = new UsageGoalConversationStore(second);
                assertEquals("extension_set", local.dailyStage(7, today));
                assertEquals(102L, local.pendingFollowUpSpec(7, today).since);
                assertEquals(10, local.pendingFollowUpSpec(7, today).minutes);
                assertFalse(local.reply(7, today, checkIn, UsageGoalIntent.FIVE_MINUTES, 103, true));
                assertTrue(local.reply(7, today, checkIn, UsageGoalIntent.MUTE, 104, true));
                assertNull(new JourneyStore(second).entry(7, today));
                try (Cursor check = second.rawQuery("PRAGMA foreign_key_check", null)) {
                    assertEquals(0, check.getCount());
                }
            }
            try (SQLiteDatabase third = SQLiteDatabase.openOrCreateDatabase(file, null)) {
                third.setForeignKeyConstraintsEnabled(true);
                UsageGoalConversationStore local = new UsageGoalConversationStore(third);
                assertEquals("closed", local.dailyStage(7, today));
                assertNull(local.pendingFollowUpSpec(7, today));
            }
            assertNull(store.dailyStage(7, today));
            assertNull(store.pendingFollowUpSpec(7, today));
            assertEquals(0, scalar("SELECT COUNT(*) FROM usage_goal_conversations"));
            assertEquals(1, scalar("SELECT COUNT(*) FROM messages"));
            assertUnchangedLegacy();
        } finally { assertTrue(SQLiteDatabase.deleteDatabase(file)); }
    }

    public void testLegacySchemaMigrationPreservesAskingConfirmedHistoricalOutcomeAndFollowUp() {
        db.execSQL("DROP TABLE usage_goal_outcomes");
        db.execSQL("DROP TABLE usage_goal_conversations");
        db.execSQL("CREATE TABLE usage_goal_conversations("
                + "friend INTEGER NOT NULL REFERENCES friends(id) ON DELETE CASCADE,"
                + "day TEXT NOT NULL,package TEXT NOT NULL,"
                + "checkin_message INTEGER REFERENCES messages(id) ON DELETE SET NULL,"
                + "stage TEXT NOT NULL CHECK(stage IN ('asking','proposed','confirmed','closed')),"
                + "goal TEXT NOT NULL DEFAULT '',confirmed_at INTEGER NOT NULL DEFAULT -1,"
                + "followed_up INTEGER NOT NULL DEFAULT 0 CHECK(followed_up IN (0,1)),"
                + "followup_message INTEGER REFERENCES messages(id) ON DELETE SET NULL,PRIMARY KEY(friend,day))");
        db.execSQL("CREATE TABLE usage_goal_outcomes(friend INTEGER NOT NULL,day TEXT NOT NULL,"
                + "choice TEXT NOT NULL CHECK(choice IN ('done','partial','kept')),created INTEGER NOT NULL,"
                + "PRIMARY KEY(friend,day),FOREIGN KEY(friend,day)"
                + " REFERENCES usage_goal_conversations(friend,day) ON DELETE CASCADE)");
        long other = new UsageCheckInStore(db).save(9, "qa.other", today, "Other", 70).message;
        String yesterday = LocalDate.now().minusDays(1).toString();
        long old = new UsageCheckInStore(db).save(7, "qa.goal", yesterday, "Historical", 1).message;
        db.execSQL("INSERT INTO usage_goal_conversations(friend,day,package,checkin_message,stage)"
                + " VALUES(7,?,'qa.goal',?,'asking')", new Object[]{today, source});
        db.execSQL("INSERT INTO usage_goal_conversations(friend,day,package,checkin_message,stage,goal,confirmed_at)"
                + " VALUES(9,?,'qa.other',?,'confirmed','사진 정리만 마저 할래',77)", new Object[]{today, other});
        db.execSQL("INSERT INTO usage_goal_conversations(friend,day,package,checkin_message,stage,goal,confirmed_at)"
                + " VALUES(7,?,'qa.goal',?,'confirmed','Old plan',2)", new Object[]{yesterday, old});
        db.execSQL("INSERT INTO usage_goal_outcomes VALUES(7,?,'kept',3)", new Object[]{yesterday});
        db.execSQL("INSERT INTO friends(id,package,name) VALUES(11,'qa.legacy-followup','Legacy follow-up')");
        db.execSQL("INSERT INTO friends(id,package,name) VALUES(12,'qa.legacy-proposed','Legacy proposal')");
        long legacySource = new UsageCheckInStore(db)
                .save(11, "qa.legacy-followup", today, "Legacy source", 40).message;
        long legacyFollowUp = new UsageCheckInStore(db)
                .saveFollowUp(11, "qa.legacy-followup", today, "Legacy follow-up", 50).message;
        long legacyProposal = new UsageCheckInStore(db)
                .save(12, "qa.legacy-proposed", today, "Legacy proposal", 60).message;
        db.execSQL("INSERT INTO usage_goal_conversations"
                + "(friend,day,package,checkin_message,stage,goal,confirmed_at,followed_up,followup_message)"
                + " VALUES(11,?,'qa.legacy-followup',?,'confirmed','Legacy goal',41,1,?)",
                new Object[]{today, legacySource, legacyFollowUp});
        db.execSQL("INSERT INTO usage_goal_conversations(friend,day,package,checkin_message,stage,goal)"
                + " VALUES(12,?,'qa.legacy-proposed',?,'proposed','사진 정리만 마저 할래')",
                new Object[]{today, legacyProposal});
        new JourneyStore(db).savePlan(9, today, "사진 정리만 마저 할래", "", "", 77);
        store = new UsageGoalConversationStore(db);
        assertEquals("choose_duration", store.state(7, today, source).stage);
        assertEquals("confirmed", store.dailyStage(9, today));
        assertEquals(77L, store.pendingFollowUpSpec(9, today).since);
        assertEquals(1, store.pendingFollowUpSpec(9, today).minutes);
        assertEquals("사진 정리만 마저 할래", store.pendingFollowUpSpec(9, today).goal);
        assertEquals(5, scalar("SELECT COUNT(*) FROM usage_goal_conversations"));
        assertEquals(1, scalar("SELECT COUNT(*) FROM usage_goal_outcomes"));
        assertEquals("followup", store.state(11, today, legacyFollowUp).stage);
        assertTrue(store.reply(11, today, legacyFollowUp, UsageGoalIntent.NOT_YET, 100, true));
        assertEquals("closed", store.dailyStage(11, today));
        assertEquals("proposed", store.state(12, today, legacyProposal).stage);
        assertTrue(store.reply(12, today, legacyProposal, UsageGoalIntent.CONFIRM, 100, true));
        assertEquals("사진 정리만 마저 할래", new JourneyStore(db).entry(12, today).action);
        assertTrue(reply(UsageGoalIntent.FIVE_MINUTES, 101));
        long followUp;
        db.beginTransaction();
        try {
            followUp = new UsageCheckInStore(db).saveFollowUp(9, "qa.other", today, "Follow-up", 105).message;
            store.markFollowUpSent(9, today, followUp);
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
        store = new UsageGoalConversationStore(db);
        assertEquals("followup", store.state(9, today, followUp).stage);
        assertTrue(store.reply(9, today, followUp, UsageGoalIntent.NOT_YET, 106, true));
        assertEquals("closed", store.dailyStage(9, today));
        assertEquals("planned", new JourneyStore(db).entry(9, today).outcome);
        try (Cursor check = db.rawQuery("PRAGMA foreign_key_check", null)) {
            assertEquals(0, check.getCount());
        }
    }

    private String string(String sql) {
        try (Cursor row = db.rawQuery(sql, null)) {
            assertTrue(row.moveToFirst()); return row.getString(0);
        }
    }

    private long followUp() {
        confirm();
        db.beginTransaction();
        try {
            long message = incoming(7, 105);
            store.markFollowUpSent(7, today, message);
            db.setTransactionSuccessful();
            return message;
        } finally { db.endTransaction(); }
    }

    private void confirm() {
        assertTrue(reply("강의 하나만 더 볼래", 101));
        assertTrue(reply(UsageGoalIntent.CONFIRM, 102));
    }

    private boolean reply(String text, long now) {
        return store.reply(7, today, source, text, now, true);
    }

    private long incoming(int friend, long now) {
        ContentValues values = new ContentValues();
        values.put("friend", friend); values.put("content", "Follow-up");
        values.put("is_user", 0); values.put("created", now);
        return db.insertOrThrow("messages", null, values);
    }

    private void fixture(SQLiteDatabase database) {
        database.setForeignKeyConstraintsEnabled(true);
        try (FriendsDatabase helper = new FriendsDatabase(getInstrumentation().getTargetContext())) {
            helper.onCreate(database);
        }
        database.execSQL("INSERT INTO friends(id,package,name,personality,xp) VALUES(7,'qa.goal','Friend','calm',41)");
        database.execSQL("INSERT INTO friends(id,package,name,personality,xp) VALUES(9,'qa.other','Other','kind',3)");
    }

    private int scalar(String sql) {
        try (Cursor row = db.rawQuery(sql, null)) {
            assertTrue(row.moveToFirst()); return row.getInt(0);
        }
    }

    private void assertUnchangedLegacy() {
        assertEquals(41, scalar("SELECT xp FROM friends WHERE id=7"));
        assertEquals(0, scalar("SELECT COUNT(*) FROM chat_requests"));
        assertEquals(0, scalar("SELECT COUNT(*) FROM goals"));
        assertEquals(0, scalar("SELECT COUNT(*) FROM message_reads"));
    }
}
