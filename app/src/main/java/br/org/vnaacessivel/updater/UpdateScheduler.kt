package br.org.vnaacessivel.updater

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import java.util.concurrent.TimeUnit

object UpdateScheduler {

    private const val PERIODIC_JOB_ID = 7301
    private const val IMMEDIATE_JOB_ID = 7302
    private const val PERIOD_HOURS = 6L

    fun schedule(context: Context) {
        if (UpdateManager.manifestUrl().isBlank()) return
        val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
        val component = ComponentName(context, UpdateJobService::class.java)
        if (scheduler.getPendingJob(PERIODIC_JOB_ID) == null) {
            val periodic = JobInfo.Builder(PERIODIC_JOB_ID, component)
                .setPeriodic(TimeUnit.HOURS.toMillis(PERIOD_HOURS))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setRequiresBatteryNotLow(true)
                .setPersisted(true)
                .build()
            scheduler.schedule(periodic)
        }
        if (scheduler.getPendingJob(IMMEDIATE_JOB_ID) == null) {
            val immediate = JobInfo.Builder(IMMEDIATE_JOB_ID, component)
                .setMinimumLatency(3_000)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setRequiresBatteryNotLow(true)
                .build()
            scheduler.schedule(immediate)
        }
    }
}
