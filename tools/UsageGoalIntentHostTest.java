import kr.example.haliltalk.data.UsageGoalIntent;

/** Run with javac and java; uses no Android runtime, network, or account data. */
public final class UsageGoalIntentHostTest {
    public static void main(String[] args) {
        int checks = 0;
        for (String text : new String[]{"강의 하나만 더 볼래", "문제 세 개 더 풀래", "책 열 쪽 읽을래",
                "과제 마무리할래", "운동 십 분 더 할래", "공부하고 싶어"}) {
            require(text.equals(UsageGoalIntent.goal(text)), "Goal was not proposed: " + text);
            checks++;
        }
        for (String text : new String[]{"응", "아니", "네", "좋아", "오늘 뭐 했어?", "강의 재밌어?",
                "강의 볼래?", "강의가 재밌어", "뭘 더 볼래", "뭐 볼래", "강의 안 볼래", "강의 안볼래",
                "강의 보지 않을래", "조금 더 할래", "다 했어", "다 봤어", "모르겠어",
                "그냥 더 볼래", "책\n읽을래", "책 \uD800 읽을래", "안 할래"}) {
            require(UsageGoalIntent.goal(text) == null, "Casual/invalid text became a goal: " + text);
            checks++;
        }
        require(UsageGoalIntent.done("다 봤어"), "Done not recognized");
        require(UsageGoalIntent.noGoal("아직 모르겠어"), "No intent not recognized");
        require(UsageGoalIntent.goal(null) == null, "Null became a goal");
        checks += 3;
        System.out.println("UsageGoalIntentHostTest passed: " + checks + " checks");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
