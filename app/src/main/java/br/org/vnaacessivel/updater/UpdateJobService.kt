package br.org.vnaacessivel.updater

import android.app.job.JobParameters
import android.app.job.JobService

/** Verificação periódica de atualizações em segundo plano. */
class UpdateJobService : JobService() {

    override fun onStartJob(params: JobParameters?): Boolean {
        val appContext = applicationContext
        Thread {
            try {
                UpdateManager.checkAndDownloadBlocking(appContext)
            } catch (_: Exception) {
            }
            jobFinished(params, false)
        }.start()
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean = false
}
