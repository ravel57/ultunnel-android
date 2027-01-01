package ru.ravel.ultunnel.utils.speedtest

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.json.JSONArray
import org.json.JSONObject
import ru.ravel.ultunnel.bg.DefaultNetworkMonitor
import ru.ravel.ultunnel.database.ProfileManager
import ru.ravel.ultunnel.database.Settings
import ru.ravel.ultunnel.utils.CheckServiceRunner
import ru.ravel.ultunnel.utils.OlcrtcDocumentClient
import ru.ravel.ultunnel.utils.ProfileCheckConfigBuilder
import ru.ravel.ultunnel.utils.ProfileRanking
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

enum class MeasureState { Idle, Measuring, Done, Failed }

enum class MeasurePhase { Prepare, Ping, WaitingSpeed, Download, Upload }

/** Результат замера одного сервера (профиля). Профили сопоставляются по имени — id меняются при обновлении. */
data class ServerMeasurement(
	val profileId: Long,
	val name: String,
	val state: MeasureState = MeasureState.Idle,
	val phase: MeasurePhase? = null,
	val error: String? = null,
	val ip: String? = null,
	val country: String? = null,
	val city: String? = null,
	val org: String? = null,
	val pingMs: Int? = null,
	val jitterMs: Int? = null,
	val connectMs: Int? = null,
	val downloadMbps: Double? = null,
	val uploadMbps: Double? = null,
	val speedError: String? = null,
	/** Текущая скорость во время замера. */
	val liveMbps: Double? = null,
	val measuredAt: Long? = null,
	val speedMeasuredAt: Long? = null,
) {
	val available: Boolean get() = state != MeasureState.Failed && pingMs != null
	internal val speedMeasurementOrder: Int get() = when {
		speedError != null -> 2
		downloadMbps == null -> 1
		else -> 0
	}

	/** Итоговый балл 0–100, null — сервер недоступен или ещё не измерялся. */
	val score: Int? get() = ServerScore.of(this)
}

internal val serverRatingOrder = compareBy<ServerMeasurement> { it.speedMeasurementOrder }
	.thenByDescending { it.score }
	.thenBy { it.pingMs }

/**
 * Балл = взвешенное среднее доступных компонент:
 * пинг 40% (30 мс → 1, 600 мс → 0), загрузка 40% и отдача 20% (логарифмическая шкала,
 * 300 и 150 Мбит/с → 1). Если скорость не измерялась, балл считается по пингу.
 */
object ServerScore {
	private const val PING_BEST_MS = 30.0
	private const val PING_WORST_MS = 600.0
	private const val DOWNLOAD_TOP_MBPS = 300.0
	private const val UPLOAD_TOP_MBPS = 150.0

	fun of(m: ServerMeasurement): Int? {
		if (!m.available) return null
		val ping = 1 - ((m.pingMs!! - PING_BEST_MS) / (PING_WORST_MS - PING_BEST_MS)).coerceIn(0.0, 1.0)
		val parts = mutableListOf(ping to 0.4)
		m.downloadMbps?.let { parts += logScale(it, DOWNLOAD_TOP_MBPS) to 0.4 }
		m.uploadMbps?.let { parts += logScale(it, UPLOAD_TOP_MBPS) to 0.2 }
		val weight = parts.sumOf { it.second }
		return (parts.sumOf { it.first * it.second } / weight * 100).roundToInt()
	}

	private fun logScale(value: Double, top: Double) = (ln(1 + value.coerceAtLeast(0.0)) / ln(1 + top)).coerceIn(0.0, 1.0)
}

/**
 * Замер пинга и скорости всех серверов. Живёт на уровне процесса, чтобы замер не обрывался
 * при уходе с экрана; результаты сохраняются в [Settings.serverRatingResults].
 */
object ServerRatingManager {

	private const val TAG = "ServerRating"
	private const val EXIT_LOOKUP_TIMEOUT_MS = 12_000L
	private const val SPEED_TIMEOUT_MS = 45_000L

	enum class Mode { Ping, Full }

	data class State(
		val loaded: Boolean = false,
		val running: Boolean = false,
		val stopping: Boolean = false,
		val mode: Mode? = null,
		val results: List<ServerMeasurement> = emptyList(),
		val lastRunAt: Long? = null,
		val error: String? = null,
	)

	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
	private val _state = MutableStateFlow(State())
	val state: StateFlow<State> = _state.asStateFlow()
	private var job: Job? = null

	/** Подтягивает текущий список профилей и сохранённые результаты. */
	fun refresh() {
		if (_state.value.running) return
		scope.launch {
			val profiles = ProfileManager.list()
			val stored = if (_state.value.loaded) {
				_state.value.results.associateBy { it.name }
			} else {
				loadStored()
			}
			_state.update { current ->
				if (current.running) return@update current
				current.copy(
					loaded = true,
					results = profiles.map { profile ->
						stored[profile.name]?.copy(profileId = profile.id, phase = null, liveMbps = null)
							?: ServerMeasurement(profile.id, profile.name)
					},
					lastRunAt = current.lastRunAt ?: stored.values.mapNotNull { it.measuredAt }.maxOrNull(),
				)
			}
		}
	}

	@Synchronized
	fun start(mode: Mode, selectedProfileIds: Set<Long>? = null) {
		if (_state.value.running || CheckServiceRunner.busy.value) {
			_state.update { it.copy(error = if (it.running) null else ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.rating_wait_profile_check)) }
			return
		}
		_state.update { it.copy(running = true, mode = mode, error = null) }
		job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
			try {
				yield()
				measure(mode, selectedProfileIds)
			} finally {
				withContext(NonCancellable) {
					_state.update { current ->
						current.copy(
							results = current.results.map {
								if (it.state == MeasureState.Measuring) {
									// Прервано: возвращаем «готово», если пинг уже есть.
									it.copy(
										state = if (it.pingMs != null) MeasureState.Done else MeasureState.Idle,
										phase = null,
										liveMbps = null,
									)
								} else {
									it.copy(phase = null, liveMbps = null)
								}
							},
						)
					}
					try {
						persist()
						updateRanking()
					} finally {
						_state.update { it.copy(running = false, stopping = false) }
					}
				}
			}
		}
	}

	/** Рейтинг для автовыбора лучшего сервера: доступные серверы по баллу, от лучшего. */
	private fun updateRanking() {
		val ranked = _state.value.results
			.filter { it.state == MeasureState.Done && it.score != null }
			.sortedWith(serverRatingOrder)
			.map { it.name }
		runCatching { ProfileRanking.update(ranked) }
	}

	/** Uses the existing rating, or measures ping in the application-owned scope. */
	suspend fun bestProfileOrMeasure(): ru.ravel.ultunnel.database.Profile? {
		val profiles = ProfileManager.list()
		if (profiles.isEmpty()) return null
		ru.ravel.ultunnel.utils.ProfileRanking.best(profiles)?.let { return it }
		start(Mode.Ping)
		job?.join()
		return ru.ravel.ultunnel.utils.ProfileRanking.best(ProfileManager.list())
	}

	@Synchronized
	fun cancel() {
		if (!_state.value.running || _state.value.stopping) return
		_state.update { it.copy(stopping = true) }
		job?.cancel()
	}

	fun clearError() {
		_state.update { it.copy(error = null) }
	}

	private suspend fun measure(mode: Mode, selectedProfileIds: Set<Long>? = null) {
		val allProfiles = ProfileManager.list()
		if (allProfiles.isEmpty()) {
			_state.update { it.copy(error = ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.rating_no_profiles)) }
			return
		}
		val targetIds = selectedProfileIds?.takeIf { it.isNotEmpty() }
		val profiles = if (targetIds == null) allProfiles else allProfiles.filter { it.id in targetIds }
		if (profiles.isEmpty()) return
		val targetIdSet = profiles.map { it.id }.toSet()
		val previous = _state.value.results.associateBy { it.name }.ifEmpty { loadStored() }
		_state.update { current ->
			current.copy(
				loaded = true,
				lastRunAt = System.currentTimeMillis(),
				results = allProfiles.map { profile ->
					val base = (previous[profile.name] ?: ServerMeasurement(profile.id, profile.name)).copy(profileId = profile.id)
					if (profile.id in targetIdSet) {
						base.copy(
							state = MeasureState.Measuring,
							phase = MeasurePhase.Prepare,
							error = null,
							liveMbps = null,
						)
					} else {
						base
					}
				},
			)
		}

		try {
			val context = currentCoroutineContext()
			OlcrtcDocumentClient.refreshProfiles(profiles, DefaultNetworkMonitor.defaultNetwork)
			context.ensureActive()
			val config = ProfileCheckConfigBuilder.build(profiles, context::ensureActive)
			context.ensureActive()
			config.errors.forEach { (id, message) -> fail(id, message) }
			if (config.content == null) return
            val panelSnis = IperfSessionEndpoint.siblingSnis(profiles.map { it.name to config.panelSNIs[it.id] })

			CheckServiceRunner.run(config) { ports ->
				// 1. Параллельно: IP/геолокация выхода и пинг через туннель.
				coroutineScope {
					ports.forEach { (id, port) ->
						launch { measurePing(id, port, continueToSpeed = mode == Mode.Full) }
					}
				}

				if (mode == Mode.Full) {
					// 2. Последовательно (канал общий): скорость, начиная с самых быстрых по пингу.
					val queue = _state.value.results
						.filter { it.profileId in ports && it.state == MeasureState.Measuring && it.pingMs != null }
						.sortedBy { it.pingMs }
					for (item in queue) {
						val profile = profiles.first { it.id == item.profileId }.typed
						measureSpeed(item.profileId, ports.getValue(item.profileId), profile.speedtestBaseURL,
							profile.subscriptionURL.ifBlank { profile.remoteURL },
							config.panelSNIs[item.profileId] ?: panelSnis[IperfSessionEndpoint.serverKey(item.name)])
					}
				}
				// Сохраняем рейтинг до завершения проверки.
				updateRanking()
			}
		} catch (e: CancellationException) {
			throw e
		} catch (e: Exception) {
			Log.w(TAG, "measurement failed", e)
			val message = e.message ?: ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.rating_failed)
			_state.update { current ->
				current.copy(
					error = message,
					results = current.results.map {
						if (it.state == MeasureState.Measuring && it.pingMs == null) {
							it.copy(state = MeasureState.Failed, phase = null, error = message)
						} else {
							it
						}
					},
				)
			}
		}
	}

	private suspend fun measurePing(id: Long, port: Int, continueToSpeed: Boolean) {
		update(id) { copy(phase = MeasurePhase.Ping) }
		try {
			val exit = withTimeout(EXIT_LOOKUP_TIMEOUT_MS.milliseconds) { ServerSpeedTester.lookupExit(port) }
			val ping = ServerSpeedTester.measurePing(port)
			update(id) {
				copy(
					state = if (continueToSpeed) MeasureState.Measuring else MeasureState.Done,
					phase = if (continueToSpeed) MeasurePhase.WaitingSpeed else null,
					ip = exit.ip,
					country = exit.country ?: country.takeIf { exit.ip == ip },
					city = exit.city ?: city.takeIf { exit.ip == ip },
					org = exit.org ?: org.takeIf { exit.ip == ip },
					pingMs = ping.pingMs,
					jitterMs = ping.jitterMs,
					connectMs = ping.connectMs,
					measuredAt = System.currentTimeMillis(),
				)
			}
		} catch (e: TimeoutCancellationException) {
			fail(id, ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.rating_no_response_seconds, EXIT_LOOKUP_TIMEOUT_MS / 1000))
		} catch (e: CancellationException) {
			throw e
		} catch (e: Exception) {
			fail(id, e.message ?: ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.rating_server_unavailable))
		}
	}

	private suspend fun measureSpeed(id: Long, port: Int, baseUrl: String?, subscriptionUrl: String?, sni: String?) {
		update(id) { copy(phase = MeasurePhase.Download, liveMbps = null) }
		try {
			val result = withTimeout(SPEED_TIMEOUT_MS.milliseconds) {
				ServerSpeedTester.measureSpeed(port, IperfSessionEndpoint.resolve(baseUrl, subscriptionUrl, sni)) { direction, mbps ->
					if (!_state.value.stopping) update(id) {
						copy(
							phase = if (direction == ServerSpeedTester.Direction.Download) MeasurePhase.Download else MeasurePhase.Upload,
							liveMbps = mbps,
						)
					}
				}
			}
			update(id) {
				copy(
					state = MeasureState.Done,
					phase = null,
					liveMbps = null,
					downloadMbps = result.downloadMbps,
					uploadMbps = result.uploadMbps,
					speedError = result.uploadError,
					speedMeasuredAt = System.currentTimeMillis(),
				)
			}
		} catch (e: CancellationException) {
			if (e !is TimeoutCancellationException) throw e
			speedFailed(id, ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.rating_speed_timeout, SPEED_TIMEOUT_MS / 1000))
		} catch (e: Exception) {
			speedFailed(id, e.message ?: ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.rating_speed_failed))
		}
	}

	private fun speedFailed(id: Long, message: String) = update(id) {
		copy(
			state = MeasureState.Done,
			phase = null,
			liveMbps = null,
			downloadMbps = null,
			uploadMbps = null,
			speedError = message,
			speedMeasuredAt = System.currentTimeMillis(),
		)
	}

	private fun fail(id: Long, message: String) = update(id) {
		copy(
			state = MeasureState.Failed,
			phase = null,
			liveMbps = null,
			error = message,
			measuredAt = System.currentTimeMillis(),
		)
	}

	private inline fun update(id: Long, crossinline transform: ServerMeasurement.() -> ServerMeasurement) {
		_state.update { current ->
			current.copy(results = current.results.map { if (it.profileId == id) it.transform() else it })
		}
	}

	// region Persistence

	private fun persist() {
		val array = JSONArray()
		_state.value.results
			.filter { it.state == MeasureState.Done || it.state == MeasureState.Failed }
			.forEach { array.put(it.toJson()) }
		runCatching { Settings.serverRatingResults = array.toString() }
			.onFailure { Log.w(TAG, "persist failed", it) }
	}

	private fun loadStored(): Map<String, ServerMeasurement> = runCatching {
		val raw = Settings.serverRatingResults
		if (raw.isBlank()) return@runCatching emptyMap()
		val array = JSONArray(raw)
		(0 until array.length()).mapNotNull { array.optJSONObject(it)?.toMeasurement() }.associateBy { it.name }
	}.getOrElse {
		Log.w(TAG, "load failed", it)
		emptyMap()
	}

	private fun ServerMeasurement.toJson() = JSONObject().apply {
		put("name", name)
		put("state", state.name)
		error?.let { put("error", it) }
		ip?.let { put("ip", it) }
		country?.let { put("country", it) }
		city?.let { put("city", it) }
		org?.let { put("org", it) }
		pingMs?.let { put("pingMs", it) }
		jitterMs?.let { put("jitterMs", it) }
		connectMs?.let { put("connectMs", it) }
		downloadMbps?.let { put("downloadMbps", it) }
		uploadMbps?.let { put("uploadMbps", it) }
		speedError?.let { put("speedError", it) }
		measuredAt?.let { put("measuredAt", it) }
		speedMeasuredAt?.let { put("speedMeasuredAt", it) }
	}

	private fun JSONObject.toMeasurement(): ServerMeasurement? {
		val name = optString("name").takeIf { it.isNotEmpty() } ?: return null
		fun str(key: String) = if (has(key)) optString(key) else null
		fun int(key: String) = if (has(key)) optInt(key) else null
		fun dbl(key: String) = if (has(key)) optDouble(key) else null
		fun lng(key: String) = if (has(key)) optLong(key) else null
		return ServerMeasurement(
			profileId = -1L,
			name = name,
			state = runCatching { MeasureState.valueOf(optString("state")) }.getOrDefault(MeasureState.Idle),
			error = str("error"),
			ip = str("ip"),
			country = str("country"),
			city = str("city"),
			org = str("org"),
			pingMs = int("pingMs"),
			jitterMs = int("jitterMs"),
			connectMs = int("connectMs"),
			downloadMbps = dbl("downloadMbps"),
			uploadMbps = dbl("uploadMbps"),
			speedError = str("speedError"),
			measuredAt = lng("measuredAt"),
			speedMeasuredAt = lng("speedMeasuredAt"),
		)
	}

	// endregion
}
