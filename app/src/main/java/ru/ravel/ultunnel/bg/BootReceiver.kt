package ru.ravel.ultunnel.bg

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ru.ravel.ultunnel.database.Settings

class BootReceiver : BroadcastReceiver() {

	@OptIn(DelicateCoroutinesApi::class)
	override fun onReceive(context: Context, intent: Intent) {
		when (intent.action) {
			Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> {
			}

			else -> return
		}
		val pendingResult = goAsync()
		GlobalScope.launch(Dispatchers.IO) {
			try {
			// VPN работал перед установкой обновления — подключаемся снова (как на десктопе).
			val resumeAfterUpdate = intent.action == Intent.ACTION_MY_PACKAGE_REPLACED && Settings.resumeVpnAfterUpdate
			if (resumeAfterUpdate) Settings.resumeVpnAfterUpdate = false
			if (Settings.startedByUser || resumeAfterUpdate) {
					CrashReportManager.refresh()
					if (CrashReportManager.unreadCount.value > 0) {
						Settings.startedByUser = false
						return@launch
				}
					withContext(Dispatchers.Main) {
						BoxService.start().join()
					}
				}
			} finally {
				Settings.dataStore.flush()
				pendingResult.finish()
			}
		}
	}

}
