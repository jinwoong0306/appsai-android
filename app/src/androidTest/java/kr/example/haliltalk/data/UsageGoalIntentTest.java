package kr.example.haliltalk.data;

import junit.framework.TestCase;

/** Pure local intent checks; also runs on a host JVM without an Android runtime. */
public final class UsageGoalIntentTest extends TestCase {
    public void testVagueAndLeisureRepliesNeverBecomeGoals() {
        for (String text : new String[]{"아직 좀 할 게 남은거같아", "아직 좀 할게 남은거같아",
                "아직 좀 할 게 남은 것 같아", "아직 좀 할게 남은 것 같아",
                "아직 좀 할 게 남은 거 같아", "아직 좀 할게 남은 거 같아",
                "아직 할 게 남았어", "아직 할게 남았어", "조금 남았어", "조금 더 할래",
                "조금 더 볼래", "조금 더 쓸래", "아직 쓰는 중이야", "조금 더 필요해"}) {
            assertTrue(text, UsageGoalIntent.more(text));
            assertNull(text, UsageGoalIntent.goal(text));
        }
        for (String text : new String[]{"그냥 보는 중이야", "그냥 보고 있어", "그냥 구경 중이야",
                "그냥 쉬는 중이야", "그냥 더 볼래", "목표 없어"}) {
            assertTrue(text, UsageGoalIntent.leisure(text));
            assertNull(text, UsageGoalIntent.goal(text));
        }
    }

    public void testOnlyExplicitDurationChoicesAndMuteAliasesAreRecognized() {
        assertEquals(5, UsageGoalIntent.minutes("5분 더"));
        assertEquals(10, UsageGoalIntent.minutes("10분 더"));
        for (String text : new String[]{"5분", "15분 더", "5분 더 할까?", "10분 더는 어때?", "응", ""}) {
            assertEquals(text, 0, UsageGoalIntent.minutes(text));
        }
        for (String text : new String[]{"오늘은 그만 묻기", "오늘은 더 묻지 마", "그만 물어봐"}) {
            assertTrue(text, UsageGoalIntent.mute(text));
            assertNull(text, UsageGoalIntent.goal(text));
        }
    }

    public void testAppSpecificButtonsHaveExplicitSemanticAliases() {
        for (String pkg : new String[]{"com.sec.android.gallery3d", "com.android.gallery3d",
                "com.android.gallery", "com.google.android.apps.photos",
                "com.sec.android.app.clockpackage", "com.google.android.deskclock", "com.android.deskclock",
                "com.sec.android.app.popupcalculator", "com.google.android.calculator",
                "com.android.calculator2", "com.google.android.youtube", "qa.generic"}) {
            assertTrue(pkg, UsageGoalIntent.done(UsageConversationCopy.done(pkg)));
            assertTrue(pkg, UsageGoalIntent.more(UsageConversationCopy.more(pkg)));
            assertTrue(pkg, UsageGoalIntent.mute(UsageConversationCopy.mute()));
            if (!UsageConversationCopy.leisure(pkg).isEmpty())
                assertTrue(pkg, UsageGoalIntent.leisure(UsageConversationCopy.leisure(pkg)));
        }
    }

    public void testConcreteSelfOfferedGoalsStillRequireIntentionAndAction() {
        for (String text : new String[]{"사진 정리만 마저 할래", "강의 하나만 더 볼래",
                "문제 세 개 더 풀래", "책 열 쪽 읽을래", "과제 마무리할래"}) {
            assertEquals(text, UsageGoalIntent.goal(text));
        }
        for (String text : new String[]{"응", "고마워", "재밌네", "사진이 예쁘네", "정리할까?",
                "강의 안 볼래", "강의 보지 않을래", "뭘 더 볼래", "그냥 보는 중이야",
                "아직 좀 할게 남은거같아", "사진 정리\n할래", "책 \uD800 읽을래"}) {
            assertNull(text, UsageGoalIntent.goal(text));
        }
    }

    public void testBriefCasualObservationsAreScopedToAppAndExcludeQuestions() {
        assertTrue(UsageGoalIntent.casual("com.sec.android.gallery3d", "사진이 많네"));
        assertTrue(UsageGoalIntent.casual("com.google.android.apps.photos", "사진이 많네"));
        assertTrue(UsageGoalIntent.casual("com.sec.android.app.clockpackage", "시간이 벌써 이렇게 됐네"));
        assertTrue(UsageGoalIntent.casual("com.android.deskclock", "시간이 벌써 이렇게 됐네"));
        assertFalse(UsageGoalIntent.casual("com.sec.android.gallery3d", "시간이 벌써 이렇게 됐네"));
        assertFalse(UsageGoalIntent.casual("com.sec.android.app.clockpackage", "사진이 많네"));
        assertFalse(UsageGoalIntent.casual("qa.generic", "사진이 많네"));
        assertFalse(UsageGoalIntent.casual(null, "사진이 많네"));
        for (String text : new String[]{"오늘 뭐 했어?", "사진이 많네?", "사진이 많네. 뭐부터 지울까?",
                "시간이 벌써 이렇게 됐네?", "내일 몇 시에 일어날까?", "배고프네", "응", "고마워"}) {
            assertFalse(text, UsageGoalIntent.casual("com.sec.android.gallery3d", text));
            assertFalse(text, UsageGoalIntent.casual("com.sec.android.app.clockpackage", text));
        }
    }
}
