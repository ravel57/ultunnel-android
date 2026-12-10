package ru.ravel.ultunnel.bg

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ru.ravel.ultunnel.R
import ru.ravel.ultunnel.compose.screen.profileoverride.PerAppProxyScanner
import ru.ravel.ultunnel.database.Settings
import ru.ravel.ultunnel.vendor.PackageQueryManager

class AppChangeReceiver : BroadcastReceiver() {

	companion object {
		private const val TAG = "AppChangeReceiver"
	}

	override fun onReceive(context: Context, intent: Intent) {
		Log.d(TAG, "onReceive: ${intent.action}")
		PackageQueryManager.invalidateCache()
		if (intent.action == Intent.ACTION_PACKAGE_REMOVED) return
		val pendingResult = goAsync()
		CoroutineScope(Dispatchers.IO).launch {
			try {
				if (!Settings.perAppProxyEnabled) {
					Log.d(TAG, "per app proxy disabled")
					return@launch
				}
				if (!Settings.perAppProxyManagedMode) {
					Log.d(TAG, "managed mode disabled")
					return@launch
				}
				rescanAllApps()
				Settings.dataStore.flush()
			} catch (e: Exception) {
				Log.e(TAG, "Failed to rescan apps", e)
				withContext(Dispatchers.Main) {
					Toast.makeText(context, R.string.error_title, Toast.LENGTH_SHORT).show()
				}
			} finally {
				pendingResult.finish()
			}
		}
	}

	private suspend fun rescanAllApps() {
		Log.d(TAG, "rescanning all apps")
		val chinaApps = PerAppProxyScanner.scanAllChinaApps()
		Settings.perAppProxyManagedList = chinaApps
		Log.d(TAG, "rescan complete, found ${chinaApps.size} china apps")
	}
}