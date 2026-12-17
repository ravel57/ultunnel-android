package ru.ravel.ultunnel.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import ru.ravel.ultunnel.R
import ru.ravel.ultunnel.bg.EventNotifier
import ru.ravel.ultunnel.utils.AppLifecycleObserver

/** Результат установки обновления из [UltunnelUpdater.install]. */
class UpdateInstallReceiver : BroadcastReceiver() {

	companion object {
		const val ACTION = "ru.ravel.ultunnel.UPDATE_INSTALL_RESULT"
		private const val TAG = "UpdateInstallReceiver"
	}

	override fun onReceive(context: Context, intent: Intent) {
		if (intent.action != ACTION) return
		val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
		val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
		Log.i(TAG, "install result: status=$status, message=$message")
		when (status) {
			PackageInstaller.STATUS_PENDING_USER_ACTION -> {
				val confirm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
					intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
				} else {
					@Suppress("DEPRECATION")
					intent.getParcelableExtra(Intent.EXTRA_INTENT)
				} ?: return UltunnelUpdater.onInstallFinished(message ?: ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.updater_install_not_confirmed))
				confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
				if (AppLifecycleObserver.isForeground.value) {
					runCatching { context.startActivity(confirm) }
						.onFailure { askViaNotification(context, confirm) }
				} else {
					// Из фона окно установки открыть нельзя — просим нажать на уведомление.
					askViaNotification(context, confirm)
				}
				UltunnelUpdater.onInstallFinished(null)
			}

			PackageInstaller.STATUS_SUCCESS -> UltunnelUpdater.onInstallFinished(null)

			else -> UltunnelUpdater.onInstallFinished(message ?: ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.updater_install_failed_code, status))
		}
	}

	private fun askViaNotification(context: Context, confirm: Intent) {
		val pending = PendingIntent.getActivity(
			context,
			EventNotifier.ID_UPDATE,
			confirm,
			PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
		)
		EventNotifier.notify(
			EventNotifier.ID_UPDATE,
			context.getString(R.string.app_update_confirm_title),
			context.getString(R.string.app_update_confirm_text),
			onlyInBackground = false,
			contentIntent = pending,
		)
	}
}
