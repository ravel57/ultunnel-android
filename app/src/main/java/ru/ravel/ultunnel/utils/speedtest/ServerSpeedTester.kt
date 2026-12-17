package ru.ravel.ultunnel.utils.speedtest

import com.google.common.net.InetAddresses
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds

/**
 * Замеры через локальный mixed-инбаунд профиля (127.0.0.1:port), т.е. внутри VPN-туннеля:
 * - [lookupExit] — внешний IP и геолокация выхода;
 * - [measurePing] — задержка HTTP-запроса через туннель (как url-test в sing-box, но по
 *   уже установленному соединению: медиана нескольких запросов после «прогрева»);
 * - [measureSpeed] — скорость загрузки/отдачи: iperf3 до адреса одноразовой сессии API
 *   (сторонние сервисы для замера скорости не используются).
 */
object ServerSpeedTester {

	private const val IPERF_DURATION_SECONDS = 4
	private const val IPERF_STREAMS = 4

	private const val HTTP_TIMEOUT_MS = 8_000
	private const val PING_SAMPLES = 5
	private const val PING_TIMEOUT_MS = 5_000
	private const val USER_AGENT = "Ultunnel/AndroidSpeedTest"

	private val PING_URLS = listOf(
		"https://www.gstatic.com/generate_204",
		"https://cp.cloudflare.com/generate_204",
	)

	data class ExitInfo(
		val ip: String,
		val country: String?,
		val city: String?,
		val org: String?,
	)

	data class PingResult(
		/** Медиана RTT по установленному соединению, мс. */
		val pingMs: Int,
		/** Среднее отклонение соседних замеров, мс. */
		val jitterMs: Int,
		/** Первый запрос: подключение к серверу + TLS + запрос, мс. */
		val connectMs: Int,
	)

	data class SpeedResult(
		val downloadMbps: Double,
		val uploadMbps: Double?,
		val uploadError: String? = null,
	)

	enum class Direction { Download, Upload }

	private fun httpProxy(port: Int) = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", port))

	// region Exit / geo

	suspend fun lookupExit(port: Int): ExitInfo {
		val errors = mutableListOf<String>()
		try {
			val json = JSONObject(httpGetText(port, "https://ipinfo.io/json"))
			val ip = json.optString("ip")
			if (InetAddresses.isInetAddress(ip)) {
				return ExitInfo(
					ip = ip,
					country = json.optString("country").takeIf { it.length == 2 },
					city = json.optString("city").takeIf { it.isNotBlank() },
					org = json.optString("org").takeIf { it.isNotBlank() },
				)
			}
			errors.add(ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.speedtest_ipinfo_empty))
		} catch (e: CancellationException) {
			throw e
		} catch (e: Exception) {
			errors.add("ipinfo.io: ${e.message ?: e.javaClass.simpleName}")
		}
		try {
			val ip = httpGetText(port, "https://api.ipify.org").trim()
			if (InetAddresses.isInetAddress(ip)) return ExitInfo(ip, null, null, null)
			errors.add(ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.speedtest_ipify_empty))
		} catch (e: CancellationException) {
			throw e
		} catch (e: Exception) {
			errors.add("ipify: ${e.message ?: e.javaClass.simpleName}")
		}
		throw IOException(errors.joinToString("; "))
	}

	private suspend fun httpGetText(port: Int, url: String): String = withHttp(port, url, HTTP_TIMEOUT_MS) { connection ->
		val code = connection.responseCode
		if (code !in 200..299) throw IOException("HTTP $code")
		connection.inputStream.bufferedReader().use { it.readText() }
	}

	// endregion

	// region Ping

	suspend fun measurePing(port: Int): PingResult {
		var lastError: Exception? = null
		for (url in PING_URLS) {
			try {
				return measurePingWith(port, url)
			} catch (e: CancellationException) {
				currentCoroutineContext().ensureActive()
				lastError = IOException(ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.speedtest_ping_timeout, PING_TIMEOUT_MS / 1000))
			} catch (e: Exception) {
				lastError = e
			}
		}
		throw lastError ?: IOException(ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.speedtest_ping_failed))
	}

	private suspend fun measurePingWith(port: Int, url: String): PingResult = withContext(Dispatchers.IO) {
		val proxy = httpProxy(port)
		val samples = mutableListOf<Long>()
		var connectMs = 0L
		// Первый запрос открывает туннель (TCP/TLS до VPN-сервера и до сайта), остальные идут
		// по тому же keep-alive соединению и показывают чистый RTT через сервер.
		repeat(PING_SAMPLES + 1) { attempt ->
			ensureActive()
			val elapsed = withTimeout((PING_TIMEOUT_MS + 500L).milliseconds) {
				timedRequest(url, proxy)
			}
			if (attempt == 0) connectMs = elapsed else samples.add(elapsed)
		}
		val sorted = samples.sorted()
		val median = sorted[sorted.size / 2]
		val jitter = samples.zipWithNext { a, b -> abs(a - b) }.average().takeIf { !it.isNaN() } ?: 0.0
		PingResult(pingMs = median.toInt(), jitterMs = jitter.toInt(), connectMs = connectMs.toInt())
	}

	private suspend fun timedRequest(url: String, proxy: Proxy): Long {
		val connection = URL(url).openConnection(proxy) as HttpURLConnection
		return interruptibleIO(onCancel = connection::disconnect) {
			connection.connectTimeout = PING_TIMEOUT_MS
			connection.readTimeout = PING_TIMEOUT_MS
			connection.useCaches = false
			connection.instanceFollowRedirects = false
			connection.setRequestProperty("User-Agent", USER_AGENT)
			val start = System.nanoTime()
			val code = connection.responseCode
			// Тело дочитываем и закрываем поток (без disconnect), чтобы соединение вернулось в пул.
			(if (code >= 400) connection.errorStream else connection.inputStream)?.use { it.readBytes() }
			val elapsed = (System.nanoTime() - start) / 1_000_000
			if (code !in 200..399) throw IOException("HTTP $code")
			elapsed
		}
	}

	// endregion

	// region Speed

	/** Each direction gets its own one-shot session, requested through the profile tunnel. */
	suspend fun measureSpeed(
		port: Int,
		sessionUrl: String,
		onProgress: (Direction, Double) -> Unit,
	): SpeedResult {
		val download = runIperf(port, sessionUrl, true, IPERF_DURATION_SECONDS, IPERF_STREAMS) { onProgress(Direction.Download, it) }
		if (download.bytes <= 0) throw IOException(ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.speedtest_no_data))
		val upload = try {
			runIperf(port, sessionUrl, false, IPERF_DURATION_SECONDS, IPERF_STREAMS) { onProgress(Direction.Upload, it) }
		} catch (e: CancellationException) {
			throw e
		} catch (e: Exception) {
			return SpeedResult(download.mbps, null, e.message ?: ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.speedtest_upload_failed))
		}
		return SpeedResult(download.mbps, upload.mbps)
	}

	internal suspend fun measureRecoveryDownload(port: Int, sessionUrl: String): Double =
		runIperf(port, sessionUrl, reverse = true, durationSeconds = 5, streams = 1).mbps

	private suspend fun runIperf(
		port: Int,
		sessionUrl: String,
		reverse: Boolean,
		durationSeconds: Int,
		streams: Int,
		onProgress: (Double) -> Unit = {},
	): IperfClient.Result {
		currentCoroutineContext().ensureActive()
		val requestedAt = System.nanoTime()
		val session = openSession(port, sessionUrl)
		val remainingMs = session.expiresInSeconds * 1000L - (System.nanoTime() - requestedAt) / 1_000_000
		if (remainingMs <= 0) throw IOException(ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.speedtest_session_expired))
		val target = if (InetAddresses.isInetAddress(session.host)) {
			InetSocketAddress(InetAddress.getByName(session.host), session.port)
		} else {
			InetSocketAddress.createUnresolved(session.host, session.port)
		}
		val client = IperfClient(
			socketFactory = { Socket(Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", port))) },
			connect = { it.connect(target, HTTP_TIMEOUT_MS) },
		)
		return withTimeout(minOf(remainingMs, 20_000L).milliseconds) {
			client.run(reverse, durationSeconds, streams, onProgress)
		}
	}

	private data class IperfSession(val host: String, val port: Int, val expiresInSeconds: Int)

	private suspend fun openSession(port: Int, sessionUrl: String): IperfSession {
		for (attempt in 0 until 2) {
			var retryWaitSeconds: Int? = null
			val result = withHttp(port, sessionUrl, HTTP_TIMEOUT_MS) { connection ->
				connection.requestMethod = "POST"
				connection.doOutput = true
				connection.setFixedLengthStreamingMode(0)
				connection.instanceFollowRedirects = false
				connection.setRequestProperty("Accept", "application/json")
				connection.outputStream.use { }
				val code = connection.responseCode
				val body = (if (code in 200..299) connection.inputStream else connection.errorStream)
					?.bufferedReader()?.use { it.readText() }.orEmpty()
				val json = runCatching { JSONObject(body) }.getOrNull()
				if (code == 429 && attempt == 0) {
					val retry = connection.getHeaderField("Retry-After")?.toIntOrNull()?.takeIf { it > 0 }
					retryWaitSeconds = (retry ?: 2).coerceIn(1, 5)
					return@withHttp null
				}
				if (code != 200) {
					val message = json?.optString("error")?.takeIf { it.isNotBlank() } ?: "HTTP $code"
					val retry = if (code == 429) connection.getHeaderField("Retry-After")?.toIntOrNull()?.takeIf { it > 0 } else null
					throw IOException(
						ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.speedtest_session_error, message) +
							(retry?.let { ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.speedtest_session_retry, it) } ?: ""),
					)
				}
				val host = json?.optString("host").orEmpty()
				val targetPort = json?.optDouble("port", Double.NaN) ?: Double.NaN
				val expires = json?.optDouble("expiresInSeconds", Double.NaN) ?: Double.NaN
				if (host.isBlank() || host.any { it.isWhitespace() || it in "/?#@[]" } ||
					targetPort !in 1.0..65535.0 || targetPort % 1.0 != 0.0 ||
					!expires.isFinite() || expires < 1 || expires > Int.MAX_VALUE || expires % 1.0 != 0.0) {
					throw IOException(ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.speedtest_invalid_api_response))
				}
				IperfSession(host, targetPort.toInt(), expires.toInt())
			}
			if (result != null) return result
			kotlinx.coroutines.delay((retryWaitSeconds ?: 2) * 1000L)
		}
		throw IOException(ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.iperf_server_busy))
	}

	// endregion

	/** HTTP-запрос через прокси профиля; при отмене корутины соединение рвётся. */
	private suspend fun <T> withHttp(
		port: Int,
		url: String,
		timeoutMs: Int,
		block: (HttpURLConnection) -> T,
	): T {
		val connection = URL(url).openConnection(httpProxy(port)) as HttpURLConnection
		return interruptibleIO(onCancel = connection::disconnect) {
			connection.connectTimeout = timeoutMs
			connection.readTimeout = timeoutMs
			connection.useCaches = false
			connection.setRequestProperty("Cache-Control", "no-cache")
			connection.setRequestProperty("User-Agent", USER_AGENT)
			try {
				block(connection)
			} finally {
				connection.disconnect()
			}
		}
	}
}

/**
 * Выполняет блокирующий [block] на Dispatchers.IO. Блокирующий ввод-вывод не реагирует на
 * отмену корутины, поэтому при отмене вызывается [onCancel] (закрыть сокет/соединение).
 * При нормальном завершении [onCancel] не вызывается — keep-alive соединения остаются в пуле.
 */
internal suspend fun <T> interruptibleIO(onCancel: () -> Unit, block: () -> T): T = coroutineScope {
	val finished = AtomicBoolean(false)
	val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
		try {
			awaitCancellation()
		} finally {
			if (!finished.get()) runCatching(onCancel)
		}
	}
	try {
		withContext(Dispatchers.IO) { block() }
	} catch (e: Exception) {
		// Ошибка ввода-вывода из-за закрытия по отмене — отдаём наружу именно отмену.
		currentCoroutineContext().ensureActive()
		throw e
	} finally {
		finished.set(true)
		watcher.cancel()
	}
}
