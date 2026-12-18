package pl.vistula.checker

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/** Local deadlines still matter offline and when background USOS synchronization is off. */
class DeadlineWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result = try {
        DeadlineReminders.check(applicationContext)
        Result.success()
    } catch (e: Exception) {
        Diagnostics.swallowed("DeadlineWorker", e)
        if (runAttemptCount < 2) Result.retry() else Result.failure()
    }

    companion object {
        fun schedule(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "deadline_checks", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequest.Builder(DeadlineWorker::class.java, 6, TimeUnit.HOURS).build()
            )
        }

        fun refresh(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                "deadline_refresh", ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequest.Builder(DeadlineWorker::class.java).build()
            )
        }
    }
}
