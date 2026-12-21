package org.telegram.messenger.mirrly;

import android.app.job.JobParameters;
import android.app.job.JobService;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.SharedConfig;

/**
 * JobService scheduled with {@code NETWORK_TYPE_ANY} so deferred bot channel
 * posts wake up promptly when device connectivity returns.
 */
public class MirrlyBotScheduleJobService extends JobService {

    @Override
    public boolean onStartJob(JobParameters params) {
        try {
            ApplicationLoader.postInitApplication();
            SharedConfig.loadConfig();
        } catch (Throwable t) {
            FileLog.e(t);
        }
        MirrlyBotPostScheduler.initAndRecover(this);
        MirrlyBotPostScheduler.processDuePosts(this, "job_network", () -> {
            try {
                jobFinished(params, false);
            } catch (Throwable ignore) {
            }
        });
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return true;
    }
}
