package ru.ravel.ultunnel.utils

import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.ParcelFileDescriptor
import io.nekohasekai.libbox.CommandServer
import io.nekohasekai.libbox.CommandServerHandler
import io.nekohasekai.libbox.InterfaceUpdateListener
import io.nekohasekai.libbox.Notification
import io.nekohasekai.libbox.OverrideOptions
import io.nekohasekai.libbox.SystemProxyStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import ru.ravel.ultunnel.Application
import ru.ravel.ultunnel.bg.DefaultNetworkListener
import ru.ravel.ultunnel.bg.PlatformInterfaceWrapper
import ru.ravel.ultunnel.bg.VPNService
import ru.ravel.ultunnel.constant.Status
import java.io.IOException
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import kotlin.time.Duration.Companion.milliseconds

/** Owns the loopback-only sing-box instance used for profile measurements. */
object CheckServiceRunner {

	private const val START_TIMEOUT_MS = 15_000L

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
	 * @throws IllegalStateException если сервис проверки не поднялся.
	 */
	suspend fun <T> run(
		config: ProfileCheckConfigBuilder.Result,
		block: suspend (ports: Map<Long, Int>) -> T,
	): T {
		val content = requireNotNull(config.content) { ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.check_runner_no_profiles) }
		if (!mutex.tryLock()) throw BusyException()
		_busy.value = true

		val platform = CheckPlatform()
		try {
			return withContext(Dispatchers.IO) {
				Application.application.setupLibbox()
				try {
					DefaultNetworkListener.start(platform, platform::updateNetwork)
					withTimeoutOrNull(START_TIMEOUT_MS.milliseconds) { platform.networkReady.await() }
						?: error("No network available for the profile check")
					val server = CommandServer(CheckHandler, platform)
					try {
						coroutineScope {
							// Close the proxy as soon as the owner cancels, even while a worker is
							// blocked in HTTPS or iperf I/O and has not unwound yet.
							val closeOnCancellation = launch(start = CoroutineStart.UNDISPATCHED) {
								try {
									awaitCancellation()
								} finally {
									server.closeService()
								}
							}
							try {
								ensureActive()
								// No command listener: the active VPN owns the app's command socket.
								server.startOrReloadService(content, OverrideOptions())
								ensureActive()
								waitLocalPortOpen(config.ports.values.firstOrNull(), START_TIMEOUT_MS)
								block(config.ports)
							} finally {
								closeOnCancellation.cancel()
							}
						}
					} finally {
						// The cancellation handler can run before native startup enters libbox.
						try {
							server.closeService()
						} finally {
							server.close()
						}
					}
				} finally {
					withContext(NonCancellable) {
						DefaultNetworkListener.stop(platform)
					}
				}
			}
		} finally {
			_busy.value = false
			mutex.unlock()
		}
	}

	private class CheckPlatform : PlatformInterfaceWrapper {
		val networkReady = CompletableDeferred<Unit>()
		@Volatile
		private var network: Network? = null
		private var listener: InterfaceUpdateListener? = null

		@Synchronized
		fun updateNetwork(network: Network?) {
			this.network = network
			if (network != null) networkReady.complete(Unit)
			val name = network?.let { Application.connectivity.getLinkProperties(it)?.interfaceName }
			val index = name?.let { runCatching { NetworkInterface.getByName(it)?.index }.getOrNull() }
			listener?.updateDefaultInterface(name.orEmpty(), index ?: -1, false, false)
		}

		@Synchronized
		override fun startDefaultInterfaceMonitor(listener: InterfaceUpdateListener) {
			this.listener = listener
			updateNetwork(network)
		}

		@Synchronized
		override fun closeDefaultInterfaceMonitor(listener: InterfaceUpdateListener) {
			this.listener = null
		}

		override fun sendNotification(notification: Notification) = Unit

		override fun cancelNotification(identifier: String, typeID: Int) = Unit

		override fun autoDetectInterfaceControl(fd: Int) {
			VPNService.protectCheckSocket(fd)
			if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
				val underlying = checkNotNull(network) { "No network available for the profile check" }
				val caps = Application.connectivity.getNetworkCapabilities(underlying)
				check(caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == false) {
					"No underlying network available for the profile check"
				}
				ParcelFileDescriptor.fromFd(fd).use { underlying.bindSocket(it.fileDescriptor) }
			}
		}
	}

	private object CheckHandler : CommandServerHandler {
		override fun serviceStop() = Unit
		override fun serviceReload() = Unit
		override fun getSystemProxyStatus(): SystemProxyStatus? = null
		override fun setSystemProxyEnabled(enabled: Boolean) = Unit
		override fun triggerNativeCrash() = Unit
		override fun writeDebugMessage(message: String?) = Unit
		override fun connectSSHAgent(): Int = -1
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

	private fun isLocalPortOpen(port: Int): Boolean = try {
		Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 200) }
		true
	} catch (_: IOException) {
		false
	}
}
