package ru.ravel.ultunnel.utils

import android.content.Context
import android.os.SystemClock
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import ru.ravel.ultunnel.Application
import ru.ravel.ultunnel.R
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.security.MessageDigest

object DeviceLicense {
    private const val BASE = "https://admin.ultunnel.ru/api/v1/license"
    private const val PROFILE_REFRESH_TIMEOUT = 90_000L

    class LicenseException(val status: Int, message: String) : IOException(message)

    private data class Response(val body: String, val retryAfterMillis: Long? = null)

    data class Device(val id: String, val platform: String, val activatedAt: String, val current: Boolean,
                      val revocationPending: Boolean)
    data class Status(val used: Int, val limit: Int, val devices: List<Device>)

    fun hasMigratedProfiles(context: Context): Boolean =
        File(context.noBackupFilesDir, "device-license-profiles").isFile

    fun markMigratedProfiles(context: Context) {
        File(context.noBackupFilesDir, "device-license-profiles").createNewFile()
    }

    suspend fun status(context: Context, key: String, revoke: String? = null): Status =
        withContext(Dispatchers.IO) {
            val path = if (revoke == null) "status" else "activations/${java.util.UUID.fromString(revoke)}"
            val response = request(key, deviceKey(context), path, if (revoke == null) "GET" else "DELETE")
            Gson().fromJson(response.body, Status::class.java)
        }

    suspend fun profiles(context: Context, key: String): String {
        val device = deviceKey(context)
        val deadline = SystemClock.elapsedRealtime() + PROFILE_REFRESH_TIMEOUT
        while (true) {
            val remaining = deadline - SystemClock.elapsedRealtime()
            if (remaining <= 0) throw IOException(Application.localizedString(R.string.profiles_updater_timeout))
            val response = try {
                request(key, device, "profiles?platform=android", "POST",
                    profileTimeout = remaining.coerceAtMost(12_000).toInt())
            } catch (_: SocketTimeoutException) {
                throw IOException(Application.localizedString(R.string.profiles_updater_timeout))
            }
            val retryAfter = response.retryAfterMillis ?: return response.body
            delay(retryAfter.coerceAtMost((deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0)))
        }
    }

    private fun deviceKey(context: Context): String {
        val identifier = android.provider.Settings.Secure.getString(
            context.contentResolver, android.provider.Settings.Secure.ANDROID_ID,
        ) ?: throw IOException(Application.localizedString(R.string.license_unavailable))
        return MessageDigest.getInstance("SHA-256")
            .digest("ultunnel:android:$identifier".toByteArray()).joinToString("") { "%02x".format(it) }
    }

    private fun request(
        key: String, device: String, path: String, method: String, profileTimeout: Int? = null,
    ): Response {
        val connection = URL("$BASE/$path").openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.requestMethod = method
            connection.connectTimeout = profileTimeout?.coerceAtMost(10_000) ?: 10_000
            connection.readTimeout = profileTimeout ?: 60_000
            connection.setRequestProperty("X-Access-Key", key.trim())
            connection.setRequestProperty("X-Device-Key", device)
            if (profileTimeout != null) connection.setRequestProperty("Prefer", "respond-async")

            val status = connection.responseCode
            if (status == HttpURLConnection.HTTP_OK) {
                return Response(connection.inputStream.bufferedReader().use { it.readText() })
            }
            if (status == HttpURLConnection.HTTP_ACCEPTED && profileTimeout != null) {
                val seconds = connection.getHeaderField("Retry-After")?.toLongOrNull()?.coerceIn(1, 5) ?: 2
                return Response("", retryAfterMillis = seconds * 1000)
            }
            throw when (status) {
                409 -> LicenseException(status, Application.localizedString(R.string.license_limit))
                410 -> LicenseException(status, Application.localizedString(R.string.license_revoked))
                502 -> IOException(nodeError(connection))
                else -> IOException(Application.localizedString(R.string.profiles_updater_http_error, status))
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun nodeError(connection: HttpURLConnection): String {
        val server = runCatching {
            connection.errorStream?.bufferedReader()?.use { reader ->
                val buffer = CharArray(2048)
                val count = reader.read(buffer)
                if (count < 1) return@use null
                val error = JSONObject(String(buffer, 0, count))
                if (error.optString("error") != "VPN_NODE_UNAVAILABLE") return@use null
                error.optString("server").trim().take(100).ifBlank { null }
            }
        }.getOrNull()
        return if (server != null) Application.localizedString(R.string.profiles_updater_node_error, server)
        else Application.localizedString(R.string.profiles_updater_gateway_error)
    }
}
