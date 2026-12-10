package ru.ravel.ultunnel.update

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import ru.ravel.ultunnel.database.Settings
import java.util.concurrent.TimeUnit

/** Периодическая проверка обновлений приложения (раз в 6 часов, как на десктопе). */
class AppUpdateWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {

	override suspend fun doWork(): Result {
		Settings.dataStore.initialize()
		return try {
			UltunnelUpdater.backgroundCheck(applicationContext)
			Result.success()
		} catch (e: Exception) {
			Log.w(TAG, "background update failed: ${e.message}")
			if (runAttemptCount < 2) Result.retry() else Result.success()
		}
	}

	companion object {
		private const val TAG = "AppUpdateWorker"
		private const val WORK_NAME = "UltunnelAppUpdate"

		fun schedule(context: Context) {
			val workManager = WorkManager.getInstance(context.applicationContext)
			if (!UltunnelUpdater.supported) {
				workManager.cancelUniqueWork(WORK_NAME)
				return
			}
			val request = PeriodicWorkRequestBuilder<AppUpdateWorker>(6, TimeUnit.HOURS)
				.setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
				.setInitialDelay(10, TimeUnit.MINUTES)
				.setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.HOURS)
				.build()
			workManager.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
		}
	}
}
