package kr.example.haliltalk;

import android.content.Context;
import kr.example.haliltalk.data.UsageConversationCopy;

/** Local check-ins ask a question; elapsed use alone cannot tell what the user did. */
final class UsageCheckInText {
    private UsageCheckInText() {}

    static String body(Context context, String pkg, String day) {
        return body(context, pkg, "이 앱", day, 0);
    }

    static String body(Context context, String pkg, String day, long usedMillis) {
        return body(context, pkg, "이 앱", day, usedMillis);
    }

    static String body(Context context, String pkg, String name, String day, long usedMillis) {
        long minutes = Math.max(0, usedMillis / 60_000L);
        return question(pkg) + "\n오늘 " + name + " 사용 " + minutes + "분";
    }

    static String question(String pkg) { return UsageConversationCopy.question(pkg); }

    static String extensionFollowUp(String pkg, String goal) {
        return UsageConversationCopy.extensionFollowUp(pkg, goal);
    }

    static String followUp(String goal) {
        return extensionFollowUp("", goal);
    }
}
