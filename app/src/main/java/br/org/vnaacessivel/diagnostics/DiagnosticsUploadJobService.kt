package br.org.vnaacessivel.diagnostics

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import br.org.vnaacessivel.VnaApplication
import java.util.concurrent.Executors

class DiagnosticsUploadJobService : JobService() {
    override fun onStartJob(params: JobParameters?): Boolean {
        val application = application as? VnaApplication ?: return false
        Executors.newSingleThreadExecutor().execute {
            try {
                application.diagnostics.uploadPending(forceAll = false)
            } catch (_: Exception) {
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean = false
}

object DiagnosticsScheduler {
    private const val PERIODIC_JOB_ID = 4101
    private const val IMMEDIATE_JOB_ID = 4102

    fun schedulePeriodic(context: Context) {
        val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
        val component = ComponentName(context, DiagnosticsUploadJobService::class.java)
        val info = JobInfo.Builder(PERIODIC_JOB_ID, component)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPeriodic(6 * 60 * 60 * 1000L)
            .setPersisted(true)
            .build()
        try {
            scheduler.schedule(info)
        } catch (_: Exception) {
        }
    }

    fun scheduleImmediate(context: Context) {
        val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
        if (scheduler.getPendingJob(IMMEDIATE_JOB_ID) != null) return
        val component = ComponentName(context, DiagnosticsUploadJobService::class.java)
        val info = JobInfo.Builder(IMMEDIATE_JOB_ID, component)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setMinimumLatency(1_000L)
            .setOverrideDeadline(15_000L)
            .build()
        try {
            scheduler.schedule(info)
        } catch (_: Exception) {
        }
    }
}
