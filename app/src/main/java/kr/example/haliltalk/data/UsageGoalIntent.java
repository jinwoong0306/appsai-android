package kr.example.haliltalk.data;

/** Conservative local intent matching. Questions and bare agreement never become a plan. */
public final class UsageGoalIntent {
    private UsageGoalIntent() {}

    public static final String DONE = "다 했어/다 봤어";
    public static final String MORE = "조금 더 할래";
    public static final String CONFIRM = "이대로 저장할래";
    public static final String CANCEL = "저장 안 할래";
    public static final String FINISHED = "마쳤어";
    public static final String NOT_YET = "아직이야";
    public static final String MUTE = "오늘은 그만 묻기";
    public static final String FIVE_MINUTES = "5분 더";
    public static final String TEN_MINUTES = "10분 더";
    public static final String ASK_THEN = "그때 물어봐";
    public static final String DECLINE_REMINDER = "아니, 괜찮아";
    private static final java.util.regex.Pattern REMINDER_TIME = java.util.regex.Pattern.compile(
            "(?<!\\d)([1-9][0-9]?)\\s*분(?:\\s*(?:정도|쯤))?\\s*(?:남았|남아|뒤에|있다가|후에|더\\s*(?:봐야|볼래|보고|필요|쓰고|쓸래))");
    private static final java.util.regex.Pattern SHORT_TIME = java.util.regex.Pattern.compile(
            "(?:응,?\\s*)?([1-9][0-9]?)\\s*분(?:\\s*(?:정도|쯤))?[.!]?");

    public static boolean done(String text) {
        return matches(text, DONE, "이제 끌게", "이제 그만할게", "다 했어", "다 봤어", "찾았어", "확인했어", "계산 끝났어",
                "다했어", "다봤어", "끝났어", "끝냈어", "이제 다 했어", "이제 다 봤어");
    }

    public static boolean more(String text) {
        return matches(text, MORE, "조금 더 볼래", "조금 더 쓸래", "아직 좀 할 게 남은거같아",
                "아직 좀 할게 남은거같아", "아직 좀 할 게 남은 것 같아", "아직 좀 할게 남은 것 같아",
                "아직 좀 할 게 남은 거 같아", "아직 좀 할게 남은 거 같아", "아직 할 게 남았어",
                "아직 할게 남았어", "아직 좀 남았어", "조금 남았어", "좀 더 할래",
                "아직 다 못했어", "아직 다 못 했어", "아직 덜 했어", "조금만 더", "조금만 더 할래",
                "아직 쓰는 중이야", "조금 더 필요해", "아직 보는 중이야", "아직 보고 있어");
    }

    public static boolean leisure(String text) {
        return matches(text, "그냥 보는 중이야", "그냥 보고 있어", "그냥 구경 중이야",
                "그냥 구경하고 있어", "그냥 쉬는 중이야", "그냥 더 볼래", "목표 없어");
    }

    public static boolean mute(String text) {
        return matches(text, MUTE, "오늘은 그만 물어봐", "오늘은 더 묻지 마", "그만 물어봐",
                "오늘은 그만", "오늘은 안 물어봐도 돼", "오늘은 더 안 물어봤으면 좋겠어",
                "그냥 쉬는 중이야. 오늘은 더 안 물어봤으면 좋겠어");
    }

    public static int minutes(String text) {
        if (FIVE_MINUTES.equals(text)) return 5;
        if (TEN_MINUTES.equals(text)) return 10;
        return 0;
    }

    /** A duration in free text is a proposal, never authorization to schedule. */
    static int proposedMinutes(String text) {
        if (text.contains("?") || text.contains("？") || text.contains("안 남") || text.contains("않")
                || text.contains("말고") || text.contains("아니라") || text.contains("지났")
                || text.contains("못 끄") || text.contains("그만")) return 0;
        java.util.regex.Matcher match = REMINDER_TIME.matcher(text);
        if (!match.find()) {
            java.util.regex.Matcher shortTime = SHORT_TIME.matcher(text);
            if (!shortTime.matches()) return 0;
            int minutes = Integer.parseInt(shortTime.group(1));
            return minutes <= 60 ? minutes : 0;
        }
        int minutes = Integer.parseInt(match.group(1));
        return minutes <= 60 && !match.find() ? minutes : 0;
    }

    /** Brief observations about the selected app, never a catch-all for ordinary conversation. */
    public static boolean casual(String pkg, String text) {
        if (pkg == null) return false;
        switch (pkg) {
            case "com.sec.android.gallery3d":
            case "com.android.gallery3d":
            case "com.android.gallery":
            case "com.google.android.apps.photos":
                return matches(text, "사진이 많네", "사진 많네", "사진이 많아", "사진 많아",
                        "사진 보고 있어");
            case "com.sec.android.app.clockpackage":
            case "com.google.android.deskclock":
            case "com.android.deskclock":
                return matches(text, "시간이 벌써 이렇게 됐네", "벌써 시간이 이렇게 됐네",
                        "벌써 시간이 이렇게 됐어", "시간이 빠르네", "시간이 빠르다");
            case "com.sec.android.app.popupcalculator":
            case "com.google.android.calculator":
            case "com.android.calculator2":
                return matches(text, "계산이 좀 복잡하네", "계산이 복잡하네");
            case "com.google.android.youtube":
                return matches(text, "영상이 많네", "볼 게 많네", "영상이 재밌네");
            default:
                return false;
        }
    }

    private static boolean matches(String text, String... choices) {
        for (String choice : choices) if (choice.equals(text)) return true;
        return false;
    }

    public static boolean noGoal(String text) {
        return CANCEL.equals(text) || "취소".equals(text) || "모르겠어".equals(text)
                || "아직 모르겠어".equals(text) || "그냥 더 볼래".equals(text)
                || "목표 없어".equals(text) || "괜찮아".equals(text);
    }

    public static String goal(String text) {
        if (text == null) return null;
        text = text.trim();
        if (text.isEmpty() || text.length() > 120 || text.contains("?") || text.contains("？")
                || text.contains("\n") || text.contains("\r") || more(text)
                || done(text) || noGoal(text) || leisure(text) || mute(text)
                || minutes(text) > 0) return null;
        // Require both a concrete action and the user's own intention, not a question or "yes".
        boolean intention = text.endsWith("할래") || text.endsWith("볼래") || text.endsWith("읽을래")
                || text.endsWith("들을래") || text.endsWith("끝낼래") || text.endsWith("풀래")
                || text.endsWith("할 거야") || text.endsWith("볼 거야") || text.endsWith("끝낼 거야")
                || text.endsWith("하고 싶어") || text.endsWith("보고 싶어");
        if (!intention || text.matches(".*(뭐|무엇|어떻게|왜|할까|볼까|해도 돼|아니|않|안\\s*(할|볼|읽|들|풀|끝|하|보)).*"))
            return null;
        if (!(text.contains("강의") || text.contains("영상") || text.contains("문제")
                || text.contains("페이지") || text.contains("쪽") || text.contains("챕터")
                || text.contains("책") || text.contains("운동") || text.contains("공부")
                || text.contains("과제") || text.contains("정리") || text.contains("연습")
                || text.contains("읽") || text.contains("듣") || text.contains("끝내")
                || text.contains("마무리"))) return null;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (Character.isISOControl(ch)) return null;
            if (Character.isHighSurrogate(ch)) {
                if (++i >= text.length() || !Character.isLowSurrogate(text.charAt(i))) return null;
            } else if (Character.isLowSurrogate(ch)) return null;
        }
        return text;
    }
}
