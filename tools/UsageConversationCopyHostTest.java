package kr.example.haliltalk;

import kr.example.haliltalk.data.UsageConversationCopy;

/** Focused copy checks; Android's Context type is on the compile classpath but never instantiated. */
public final class UsageConversationCopyHostTest {
    public static void main(String[] args) {
        int checks = 0;
        String[][] apps = {
            {"com.sec.android.gallery3d", "찾았어", "조금 더 볼래", "갤러리"},
            {"com.android.gallery3d", "찾았어", "조금 더 볼래", "갤러리"},
            {"com.google.android.apps.photos", "찾았어", "조금 더 볼래", "갤러리"},
            {"com.sec.android.app.clockpackage", "확인했어", "조금 더 쓸래", "시계"},
            {"com.google.android.deskclock", "확인했어", "조금 더 쓸래", "시계"},
            {"com.android.deskclock", "확인했어", "조금 더 쓸래", "시계"},
            {"com.sec.android.app.popupcalculator", "계산 끝났어", "조금 더 할래", "계산기"},
            {"com.google.android.calculator", "계산 끝났어", "조금 더 할래", "계산기"},
            {"com.android.calculator2", "계산 끝났어", "조금 더 할래", "계산기"},
            {"com.google.android.youtube", "다 봤어", "조금 더 볼래", "유튜브"},
            {"qa.unknown", "다 했어", "조금 더 할래", "이 앱"}
        };
        for (String[] app : apps) {
            require(app[1].equals(UsageConversationCopy.done(app[0])), "Wrong done label");
            require(app[2].equals(UsageConversationCopy.more(app[0])), "Wrong more label");
            require(UsageConversationCopy.question(app[0]).contains(app[3]), "Question lacks app context");
            require(UsageConversationCopy.isDone(app[0], app[1]), "Displayed done label is not accepted");
            require(UsageConversationCopy.isMore(app[0], app[2]), "Displayed more label is not accepted");
            require(UsageCheckInText.question(app[0]).equals(UsageConversationCopy.question(app[0])),
                    "Notification and conversation questions differ");
            String measured = UsageCheckInText.body(null, app[0], app[3], "2026-11-30", 35 * 60_000L + 59_999);
            require(measured.equals(UsageCheckInText.question(app[0]) + "\n오늘 " + app[3] + " 사용 35분"),
                    "Measured usage must remain factual and separate from the question");
            require(UsageCheckInText.extensionFollowUp(app[0], "").equals(
                    UsageConversationCopy.extensionFollowUp(app[0], null)), "Empty extension invented a goal");
            require(!UsageCheckInText.extensionFollowUp(app[0], "").contains("‘"), "Empty goal is quoted");
            require(UsageCheckInText.extensionFollowUp(app[0], "강의 하나만 보기").contains("강의 하나만 보기"),
                    "Explicit goal is missing from follow-up");
            require(UsageConversationCopy.neutralReply(app[0]).contains("알 수 없어"), "Casual reply claims contents");
            checks += 11;
        }
        require("그냥 보는 중이야".equals(UsageConversationCopy.leisure("com.sec.android.gallery3d")),
                "Gallery leisure choice missing");
        require(UsageConversationCopy.leisure("com.google.android.deskclock").isEmpty(), "Unexpected clock leisure");
        require(UsageConversationCopy.isMute("오늘은 그만 묻기"), "Visible mute label is not accepted");
        require(UsageConversationCopy.isMore("com.sec.android.gallery3d", "아직 좀 할 게 남은거같아"),
                "Unfinished reply is not accepted");
        require(UsageCheckInText.body(null, null, "이 앱", "", -1).endsWith("0분"), "Negative use displayed");
        require(UsageConversationCopy.question(null).equals(UsageConversationCopy.question("unknown")),
                "Null package lacks generic copy");
        checks += 6;
        System.out.println("UsageConversationCopyHostTest passed: " + checks + " checks");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
