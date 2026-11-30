package kr.example.haliltalk;

import android.app.job.JobParameters;
import android.app.job.JobService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Persisted periodic work continues when no app Activity is open. */
public final class UsageThresholdJobService extends JobService {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private Future<?> running;

    @Override public boolean onStartJob(JobParameters parameters) {
        running = worker.submit(() -> {
            try {
                UsageThresholdNotifications.check(this,
                        parameters.getExtras().getString(UsageThresholdNotifications.ACCOUNT));
            } finally {
                jobFinished(parameters, false);
            }
        });
        return true;
    }

    @Override public boolean onStopJob(JobParameters parameters) {
        if (running != null) running.cancel(true);
        return false;
    }

    @Override public void onDestroy() {
        worker.shutdownNow();
        super.onDestroy();
    }
}
