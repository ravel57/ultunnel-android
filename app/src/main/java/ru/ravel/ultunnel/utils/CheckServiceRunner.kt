package ru.ravel.ultunnel.utils

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import ru.ravel.ultunnel.bg.BoxService
import ru.ravel.ultunnel.constant.Status
import ru.ravel.ultunnel.database.Settings
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.time.Duration.Companion.milliseconds

/**
 * Запускает sing-box с конфигом проверки профилей (см. [ProfileCheckConfigBuilder]) на время
 * выполнения блока и затем возвращает VPN в исходное состояние.
 *
 * Одновременно может работать только один запуск: проверка профилей и рейтинг серверов
 * используют один и тот же сервис.
 */
object CheckServiceRunner {

	private const val START_TIMEOUT_MS = 15_000L
	private const val STOP_TIMEOUT_MS = 10_000L
	private const val VPN_STOP_TIMEOUT_MS = 15_000L

	private val mutex = Mutex()
	private val _busy = MutableStateFlow(false)
	val busy: StateFlow<Boolean> = _busy.asStateFlow()

	private val _serviceStatus = MutableStateFlow(Status.Stopped)

	/** Статус основного сервиса; обновляется из MainActivity. */
	val serviceStatus: StateFlow<Status> = _serviceStatus.asStateFlow()

	fun updateServiceStatus(status: Status) {
		_serviceStatus.value = status
	}

	class BusyException : IllegalStateException(ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.check_runner_busy))

	/**
	 * Выполняет [block], когда локальные порты проверки открыты; ports — profileId → порт.
	 * @throws BusyException если другой запуск ещё не закончился.
	 * @throws IllegalStateException если VPN не остановился или сервис проверки не поднялся.
	 */
	suspend fun <T> run(
		config: ProfileCheckConfigBuilder.Result,
		block: suspend (ports: Map<Long, Int>) -> T,
	): T {
		val content = requireNotNull(config.content) { ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.check_runner_no_profiles) }
		if (!mutex.tryLock()) throw BusyException()
		_busy.value = true

		val originalStatus = _serviceStatus.value
		val shouldRestoreService = originalStatus == Status.Started || originalStatus == Status.Starting

		try {
			stopServiceAndWait()

			BoxService.configCheckContent = content
			BoxService.start()

			// Готовность определяем по локальным портам, а не по статусу сервиса:
			// экран может быть привязан к другому классу сервиса (VPN/Proxy).
			waitLocalPortOpen(config.ports.values.firstOrNull(), START_TIMEOUT_MS)

			return block(config.ports)
		} finally {
			withContext(NonCancellable) {
				if (BoxService.configCheckMode) {
					runCatching {
						BoxService.stop()
						waitLocalPortClosed(config.ports.values.firstOrNull(), STOP_TIMEOUT_MS)
					}
					BoxService.configCheckContent = null

					if (shouldRestoreService && Settings.selectedProfile != -1L) {
						BoxService.start()
					}
				}
				_busy.value = false
				mutex.unlock()
			}
		}
	}

	private suspend fun stopServiceAndWait() {
		if (_serviceStatus.value == Status.Stopped) return
		BoxService.stop()
		withTimeoutOrNull(VPN_STOP_TIMEOUT_MS.milliseconds) {
			_serviceStatus.first { it == Status.Stopped }
		} ?: throw IllegalStateException(
			ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.check_runner_vpn_stop_timeout, VPN_STOP_TIMEOUT_MS / 1000, _serviceStatus.value.toString()),
		)
	}

	private suspend fun waitLocalPortOpen(port: Int?, timeoutMs: Long) {
		port ?: return
		try {
			withTimeout(timeoutMs.milliseconds) {
				while (!isLocalPortOpen(port)) delay(100L)
			}
		} catch (e: TimeoutCancellationException) {
			throw IllegalStateException(ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.check_runner_start_timeout, timeoutMs / 1000))
		}
	}

	private suspend fun waitLocalPortClosed(port: Int?, timeoutMs: Long) {
		port ?: return
		withTimeoutOrNull(timeoutMs.milliseconds) {
			while (isLocalPortOpen(port)) delay(100L)
		}
	}

	private fun isLocalPortOpen(port: Int): Boolean = try {
		Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 200) }
		true
	} catch (_: IOException) {
		false
	}
}
