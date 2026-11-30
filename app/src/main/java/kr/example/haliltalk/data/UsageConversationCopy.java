package kr.example.haliltalk.data;

/** Local app-aware questions. Package names select wording, never infer viewed content. */
public final class UsageConversationCopy {
    private UsageConversationCopy() {}

    public static String question(String pkg) {
        if (gallery(pkg)) return "갤러리에서 찾던 사진이 있다면 찾았어? 아니면 그냥 보는 중이야?";
        if (clock(pkg)) return "시계에서 알람이나 타이머 확인은 끝났어? 아직 쓰는 중이야?";
        if (calculator(pkg)) return "계산기에서 하려던 계산은 끝났어? 조금 더 필요해?";
        if (youtube(pkg)) return "보던 영상이 남았어, 아니면 이제 끄고 싶은데 계속 보게 돼?";
        return "하던 게 남았어, 아니면 이제 그만하고 싶은데 계속 쓰게 돼?";
    }

    public static String done(String pkg) {
        if (gallery(pkg)) return "찾았어";
        if (clock(pkg)) return "확인했어";
        if (calculator(pkg)) return "계산 끝났어";
        return youtube(pkg) ? "이제 끌게" : "다 했어";
    }

    public static String more(String pkg) {
        if (gallery(pkg) || youtube(pkg)) return "조금 더 볼래";
        return clock(pkg) ? "조금 더 쓸래" : "조금 더 할래";
    }

    /** Optional initial choice; an empty label means no extra button. */
    public static String leisure(String pkg) {
        return gallery(pkg) || youtube(pkg) ? "그냥 보는 중이야" : "";
    }

    public static String mute() { return "오늘은 그만 묻기"; }

    public static String unansweredFollowUp() {
        return "아까 한 번 물어봤는데 그 뒤로도 좀 더 썼네. 하던 게 남은 거면 말해 줘. 이제 그만하고 싶다면 같이 다음에 할 일부터 생각해 볼까?";
    }

    public static boolean isDone(String pkg, String text) {
        return done(pkg).equals(text) || UsageGoalIntent.done(text);
    }

    public static boolean isMore(String pkg, String text) {
        return more(pkg).equals(text) || UsageGoalIntent.MORE.equals(text)
                || "아직 좀 할 게 남은거같아".equals(text)
                || "아직 좀 할 게 남은 것 같아".equals(text);
    }

    public static boolean isLeisure(String pkg, String text) {
        return !leisure(pkg).isEmpty() && leisure(pkg).equals(text);
    }

    public static boolean isMute(String text) { return mute().equals(text); }

    public static String extensionFollowUp(String pkg, String goal) {
        String reminder = goal == null || goal.trim().isEmpty() ? "" : "아까 말한 ‘" + goal.trim() + "’, ";
        if (gallery(pkg)) return reminder + "갤러리는 더 보고 나니 어때? 이제 마무리할까?";
        if (clock(pkg)) return reminder + "시계를 조금 더 썼네. 이제 확인은 끝났어?";
        if (calculator(pkg)) return reminder + "계산기를 조금 더 썼네. 이제 계산은 끝났어?";
        if (youtube(pkg)) return reminder + "유튜브를 조금 더 봤네. 이제 마무리할까?";
        return reminder + "앱을 조금 더 썼네. 이제 마무리할까?";
    }

    /** A casual turn stays local without interpreting it as a goal or inspecting app contents. */
    public static String neutralReply(String pkg) {
        if (gallery(pkg)) return "그렇구나. 갤러리에서 뭘 봤는지는 내가 알 수 없어. 편하게 보고, 더 필요하면 시간을 골라 줘.";
        if (clock(pkg)) return "그렇구나. 어떤 알람이나 타이머를 쓰는지는 내가 알 수 없어. 더 필요하면 시간을 골라 줘.";
        if (calculator(pkg)) return "그렇구나. 어떤 계산을 하는지는 내가 알 수 없어. 더 필요하면 시간을 골라 줘.";
        if (youtube(pkg)) return "그렇구나. 어떤 영상을 봤는지는 내가 알 수 없어. 편하게 보고, 더 필요하면 시간을 골라 줘.";
        return "그렇구나. 앱에서 무엇을 했는지는 내가 알 수 없어. 더 필요하면 시간을 골라 줘.";
    }

    private static boolean gallery(String pkg) {
        return "com.sec.android.gallery3d".equals(pkg) || "com.android.gallery3d".equals(pkg)
                || "com.android.gallery".equals(pkg) || "com.google.android.apps.photos".equals(pkg);
    }

    private static boolean clock(String pkg) {
        return "com.sec.android.app.clockpackage".equals(pkg) || "com.google.android.deskclock".equals(pkg)
                || "com.android.deskclock".equals(pkg);
    }

    private static boolean calculator(String pkg) {
        return "com.sec.android.app.popupcalculator".equals(pkg)
                || "com.google.android.calculator".equals(pkg) || "com.android.calculator2".equals(pkg);
    }

    private static boolean youtube(String pkg) { return "com.google.android.youtube".equals(pkg); }
}
