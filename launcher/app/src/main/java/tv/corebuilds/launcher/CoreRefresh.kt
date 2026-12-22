package tv.corebuilds.launcher

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * Keeps Home's data fresh while Home is closed: scores for followed leagues, the Live TV
 * lineup and app updates, about every half hour while the TV has a network. Home then opens
 * with them already read instead of fetching while you wait.
 */
class CoreRefresh : JobService() {
    private val ui = Handler(Looper.getMainLooper())

    override fun onStartJob(params: JobParameters): Boolean {
        if (params.jobId == REPAIR_JOB_ID) return repair(params)
        if (params.jobId == HOLD_JOB_ID) return hold(params)
        if (params.jobId == COMPILE_JOB_ID) return compile(params)
        Log.i(TAG, "refreshing in the background")
        try {
            Scores.refresh(applicationContext)
            LiveTv.refresh(applicationContext)
            AppUpdates.checkQuietly(applicationContext)
        } catch (e: RuntimeException) {
            Log.w(TAG, "refresh failed", e)
        }
        // The reads run on their own threads; give them time before letting the job go.
        ui.postDelayed({ jobFinished(params, false) }, WAIT_MS)
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        // A repair cut short by Android goes again; adb finishes or names why it stopped.
        if (params.jobId == REPAIR_JOB_ID || params.jobId == COMPILE_JOB_ID) return true
        if (params.jobId == HOLD_JOB_ID) return false
        ui.removeCallbacksAndMessages(null)
        return false
    }

    /**
     * After a restart or an update, the adb commands it undid ([AdbCommands.repair]), put back on
     * a thread of the job's own: adb may wait on the network, mDNS and the TV's adbd for a minute.
     */
    private fun repair(params: JobParameters): Boolean {
        Thread({
            try {
                val result = AdbCommands.repair(applicationContext)
                Log.i(TAG, "adb repair: " + (result?.let { (done, of) -> "$done of $of in effect" } ?: "nothing missing"))
            } catch (e: RuntimeException) {
                Log.w(TAG, "adb repair failed", e)
            } finally {
                jobFinished(params, false)
            }
        }, "core-adb-repair").start()
        return true
    }

    /** Every half hour, network or not: Core Keys still running ([HomeHold]); then Core's compile, if an update is waiting for it. */
    private fun hold(params: JobParameters): Boolean {
        Thread({
            try {
                HomeHold.check(applicationContext, "every 30 min")
                if (Optimise.due(applicationContext)) Optimise.run(applicationContext)
            } catch (e: RuntimeException) {
                Log.w(TAG, "home check failed", e)
            } finally {
                jobFinished(params, false)
            }
        }, "core-home-hold-job").start()
        return true
    }

    /** After an update: Core and Core Keys compiled for this TV now, not at Android's overnight pass ([Optimise]). */
    private fun compile(params: JobParameters): Boolean {
        Thread({
            try {
                Optimise.run(applicationContext)
            } catch (e: RuntimeException) {
                Log.w(TAG, "compile failed", e)
            } finally {
                jobFinished(params, false)
            }
        }, "core-compile").start()
        return true
    }

    companion object {
        private const val TAG = "CoreRefresh"
        private const val HOLD_JOB_ID = 0xC0DE3
        private const val COMPILE_JOB_ID = 0xC0DE4
        private const val JOB_ID = 0xC0DE1
        private const val REPAIR_JOB_ID = 0xC0DE2
        private const val WAIT_MS = 30_000L
        private const val EVERY_MS = 30 * 60_000L

        /** Once is enough: the schedule survives restarts. Asked again on start-up in case it was dropped. */
        fun schedule(context: Context) {
            val jobs = context.getSystemService(JobScheduler::class.java) ?: return
            if (jobs.getPendingJob(JOB_ID) != null) return
            val job = JobInfo.Builder(JOB_ID, ComponentName(context, CoreRefresh::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(EVERY_MS)
                .setPersisted(true)
                .build()
            val ok = try { jobs.schedule(job) == JobScheduler.RESULT_SUCCESS } catch (e: RuntimeException) { false }
            Log.i(TAG, "scheduled: $ok")
        }

        /** The half-hourly Home check: no network needed, survives restarts. */
        fun scheduleHold(context: Context) {
            val jobs = context.getSystemService(JobScheduler::class.java) ?: return
            if (jobs.getPendingJob(HOLD_JOB_ID) != null) return
            val job = JobInfo.Builder(HOLD_JOB_ID, ComponentName(context, CoreRefresh::class.java))
                .setPeriodic(EVERY_MS)
                .setPersisted(true)
                .build()
            val ok = try { jobs.schedule(job) == JobScheduler.RESULT_SUCCESS } catch (e: RuntimeException) { false }
            Log.i(TAG, "home check scheduled: $ok")
        }

        /** One compile, a minute after an update: Core has run by then, so its startup profile is written. */
        fun scheduleCompile(context: Context) {
            val jobs = context.getSystemService(JobScheduler::class.java) ?: return
            val job = JobInfo.Builder(COMPILE_JOB_ID, ComponentName(context, CoreRefresh::class.java))
                .setMinimumLatency(COMPILE_AFTER_MS)
                .setOverrideDeadline(COMPILE_BY_MS)
                .build()
            val ok = try { jobs.schedule(job) == JobScheduler.RESULT_SUCCESS } catch (e: RuntimeException) { false }
            Log.i(TAG, "compile scheduled: $ok")
        }

        private const val COMPILE_AFTER_MS = 60_000L
        private const val COMPILE_BY_MS = 10 * 60_000L

        /**
         * One repair, a few seconds after the request so the TV's network is up, at most a
         * minute later whatever the network. A second request while one waits replaces it.
         */
        fun scheduleRepair(context: Context) {
            val jobs = context.getSystemService(JobScheduler::class.java) ?: return
            val job = JobInfo.Builder(REPAIR_JOB_ID, ComponentName(context, CoreRefresh::class.java))
                .setMinimumLatency(REPAIR_AFTER_MS)
                .setOverrideDeadline(REPAIR_BY_MS)
                .build()
            val ok = try { jobs.schedule(job) == JobScheduler.RESULT_SUCCESS } catch (e: RuntimeException) { false }
            Log.i(TAG, "adb repair scheduled: $ok")
        }

        private const val REPAIR_AFTER_MS = 5_000L
        private const val REPAIR_BY_MS = 60_000L
    }
}
