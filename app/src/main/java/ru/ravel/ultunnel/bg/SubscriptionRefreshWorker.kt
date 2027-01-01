package ru.ravel.ultunnel.bg

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import ru.ravel.ultunnel.database.Settings
import ru.ravel.ultunnel.utils.CheckServiceRunner
import ru.ravel.ultunnel.utils.DeviceLicense
import ru.ravel.ultunnel.utils.ProfileConfigsUpdater
import java.util.concurrent.TimeUnit

/** Фоновое обновление списка серверов с admin.ultunnel.ru (как subscription_auto_update на десктопе). */
class SubscriptionRefreshWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {

	override suspend fun doWork(): Result {
		Settings.dataStore.initialize()
		if (Settings.accessKey.isBlank() || (DeviceLicense.hasMigratedProfiles(applicationContext) && !Settings.subscriptionAutoUpdate)) return Result.success()
		// Во время проверки/замера серверов запущен временный конфиг — не мешаем ему.
		if (CheckServiceRunner.busy.value) return Result.retry()
		return try {
			val result = ProfileConfigsUpdater.sync(applicationContext)
			Log.i(TAG, "subscription synced: $result")
			Result.success()
		} catch (e: CancellationException) {
			throw e
		} catch (e: Exception) {
			Log.w(TAG, "subscription sync failed: ${e.message}")
			if (runAttemptCount < 3) Result.retry() else Result.success()
		}
	}

	companion object {
		private const val TAG = "SubscriptionRefresh"
		private const val WORK_NAME = "SubscriptionRefresh"
		val INTERVAL_HOURS = listOf(1, 3, 6, 12, 24)

		fun schedule(context: Context) {
			val workManager = WorkManager.getInstance(context.applicationContext)
			if (!DeviceLicense.hasMigratedProfiles(context) && Settings.accessKey.isNotBlank()) {
				val migration = OneTimeWorkRequestBuilder<SubscriptionRefreshWorker>()
					.setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
					.build()
				workManager.enqueueUniqueWork("DeviceLicenseMigration", ExistingWorkPolicy.KEEP, migration)
			}
			if (!Settings.subscriptionAutoUpdate || Settings.accessKey.isBlank()) {
				workManager.cancelUniqueWork(WORK_NAME)
				return
			}
			val hours = Settings.subscriptionUpdateHours.coerceIn(1, 168).toLong()
			val sinceLast = System.currentTimeMillis() - Settings.subscriptionUpdatedAt
			val initialDelay = (TimeUnit.HOURS.toMillis(hours) - sinceLast).coerceIn(0, TimeUnit.HOURS.toMillis(hours))
			val request = PeriodicWorkRequestBuilder<SubscriptionRefreshWorker>(hours, TimeUnit.HOURS)
				.setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
				.setInitialDelay(initialDelay, TimeUnit.MILLISECONDS)
				.setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
				.build()
			workManager.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
		}
	}
}
