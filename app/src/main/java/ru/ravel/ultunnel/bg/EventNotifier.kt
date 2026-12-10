package ru.ravel.ultunnel.bg

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import ru.ravel.ultunnel.Application
import ru.ravel.ultunnel.R
import ru.ravel.ultunnel.compose.MainActivity
import ru.ravel.ultunnel.database.Settings
import ru.ravel.ultunnel.utils.AppLifecycleObserver

/**
 * Уведомления о событиях (как notify() на десктопе): смена сервера, обрыв VPN, обновления.
 * Отключаются в настройках сервиса. Пока приложение на экране, о событиях, которые и так
 * видны в интерфейсе, не уведомляем.
 */
object EventNotifier {

	private const val TAG = "EventNotifier"
	private const val CHANNEL = "events"

	const val ID_SERVER_SWITCHED = 0x7710
	const val ID_VPN_STOPPED = 0x7711
	const val ID_UPDATE = 0x7712

	fun notify(id: Int, title: String, text: String, onlyInBackground: Boolean = true, contentIntent: PendingIntent? = null) {
		if (!Settings.eventNotifications) return
		if (onlyInBackground && AppLifecycleObserver.isForeground.value) return
		val context = Application.application
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
			ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
		) {
			return
		}
		try {
			if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
				Application.notification.createNotificationChannel(
					NotificationChannel(CHANNEL, context.getString(R.string.event_notifications_channel), NotificationManager.IMPORTANCE_DEFAULT),
				)
			}
			val intent = contentIntent ?: PendingIntent.getActivity(
				context,
				id,
				Intent(context, MainActivity::class.java).setFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
				PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
			)
			val notification = NotificationCompat.Builder(context, CHANNEL)
				.setSmallIcon(R.drawable.ic_menu)
				.setContentTitle(title)
				.setContentText(text)
				.setStyle(NotificationCompat.BigTextStyle().bigText(text))
				.setCategory(NotificationCompat.CATEGORY_STATUS)
				.setContentIntent(intent)
				.setAutoCancel(true)
				.build()
			Application.notification.notify(id, notification)
		} catch (e: Exception) {
			Log.w(TAG, "notify failed: ${e.message}")
		}
	}
}
