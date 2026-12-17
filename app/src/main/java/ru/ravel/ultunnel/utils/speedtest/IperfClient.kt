package ru.ravel.ultunnel.utils.speedtest

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/**
 * Минимальный клиент протокола iperf3 (TCP), совместимый с `iperf3 -s` 3.x.
 *
 * Делает то же, что `iperf3 -c host -p port [-R] -t duration -P streams`, но сокеты
 * создаёт [socketFactory] — так тест можно провести через локальный SOCKS-прокси профиля,
 * т.е. внутри VPN-туннеля до самого сервера.
 *
 * Как и в спецификации панели, пропускная способность — это цифра принимающей стороны:
 * при загрузке (reverse) её считает клиент, при отдаче — сервер (из его JSON-результатов).
 */
class IperfClient(
	private val socketFactory: () -> Socket,
	private val connect: (Socket) -> Unit,
) {

	data class Result(
		val mbps: Double,
		val bytes: Long,
		val seconds: Double,
		/** Ретрансмиты TCP при отдаче (их сообщает сервер), null — нет данных. */
		val retransmits: Int?,
	)

	/** Сервер уже обслуживает другого клиента («server is busy»). */
	class BusyException : IOException(ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.iperf_server_busy))

	/**
	 * @param reverse true — загрузка (сервер → клиент), false — отдача (клиент → сервер).
	 * @param progress вызывается примерно раз в 250 мс с текущей скоростью в Мбит/с.
	 */
	suspend fun run(
		reverse: Boolean,
		durationSeconds: Int,
		streams: Int,
		progress: (Double) -> Unit = {},
	): Result {
		val sockets = CopyOnWriteArrayList<Socket>()
		try {
			// При отмене закрываем сокеты — это прерывает блокирующие чтение/запись.
			return interruptibleIO(onCancel = { sockets.forEach { runCatching { it.close() } } }) {
				execute(reverse, durationSeconds, streams.coerceIn(1, 8), sockets, progress)
			}
		} finally {
			sockets.forEach { runCatching { it.close() } }
		}
	}

	private fun open(sockets: MutableList<Socket>): Socket {
		val socket = socketFactory()
		sockets.add(socket)
		connect(socket)
		socket.tcpNoDelay = true
		return socket
	}

	private fun execute(
		reverse: Boolean,
		durationSeconds: Int,
		streams: Int,
		sockets: MutableList<Socket>,
		progress: (Double) -> Unit,
	): Result {
		val cookie = makeCookie()
		val control = open(sockets)
		control.soTimeout = CONTROL_TIMEOUT_MS
		val input = DataInputStream(BufferedInputStream(control.getInputStream()))
		val output = DataOutputStream(control.getOutputStream())
		output.write(cookie)
		output.flush()

		val dataSockets = mutableListOf<Socket>()
		val counters = List(streams) { AtomicLong() }
		val stop = AtomicBoolean(false)
		var elapsedSeconds = 0.0
		var clientBytes = 0L
		var serverResults: JSONObject? = null

		try {
			while (true) {
				val state = try {
					input.readByte().toInt()
				} catch (e: EOFException) {
					throw IOException(ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.iperf_connection_closed), e)
				}
				when (state) {
					PARAM_EXCHANGE -> writeJson(output, parameters(reverse, durationSeconds, streams))

					CREATE_STREAMS -> repeat(streams) {
						val socket = open(sockets)
						socket.soTimeout = CONTROL_TIMEOUT_MS
						if (reverse) socket.receiveBufferSize = 1 shl 20 else socket.sendBufferSize = 1 shl 20
						socket.getOutputStream().apply {
							write(cookie)
							flush()
						}
						dataSockets.add(socket)
					}

					TEST_START -> Unit

					TEST_RUNNING -> {
						if (dataSockets.size != streams) throw IOException(ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.iperf_no_data_streams))
						val startNs = System.nanoTime()
						dataSockets.forEachIndexed { index, socket ->
							startWorker(socket, reverse, counters[index], stop)
						}
						// Время теста отсчитывает клиент: по его окончании он шлёт TEST_END.
						val endNs = startNs + durationSeconds * 1_000_000_000L
						var lastBytes = 0L
						var lastNs = startNs
						while (System.nanoTime() < endNs) {
							Thread.sleep(PROGRESS_INTERVAL_MS)
							// Сокеты закрываются при отмене — прекращаем ждать.
							if (control.isClosed) throw IOException(ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.iperf_test_aborted))
							val now = System.nanoTime()
							val total = counters.sumOf { it.get() }
							val dt = (now - lastNs) / 1e9
							if (dt > 0) progress((total - lastBytes) * 8 / dt / 1e6)
							lastBytes = total
							lastNs = now
						}
						clientBytes = counters.sumOf { it.get() }
						elapsedSeconds = (System.nanoTime() - startNs) / 1e9
						stop.set(true)
						output.writeByte(TEST_END)
						output.flush()
					}

					EXCHANGE_RESULTS -> {
						writeJson(output, clientResults(reverse, streams, counters, elapsedSeconds))
						serverResults = readJson(input)
					}

					DISPLAY_RESULTS -> {
						runCatching {
							output.writeByte(IPERF_DONE)
							output.flush()
						}
						break
					}

					ACCESS_DENIED -> throw BusyException()

					SERVER_ERROR -> {
						val code = runCatching { input.readInt() }.getOrDefault(0)
						throw IOException(ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.iperf_server_error_code, code))
					}

					SERVER_TERMINATE -> throw IOException(ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.iperf_server_terminated))

					// Прочие состояния (STREAM_*, IPERF_START) клиенту не важны.
					else -> Unit
				}
			}
		} catch (e: Exception) {
			stop.set(true)
			runCatching {
				output.writeByte(CLIENT_TERMINATE)
				output.flush()
			}
			throw e
		}

		if (elapsedSeconds <= 0.0) throw IOException(ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.iperf_test_not_started))

		return if (reverse) {
			Result(clientBytes * 8 / elapsedSeconds / 1e6, clientBytes, elapsedSeconds, null)
		} else {
			// Отдача: берём цифру получателя (сервера), если она есть.
			val serverStreams = serverResults?.optJSONArray("streams")
			val serverBytes = serverStreams?.let { list ->
				(0 until list.length()).sumOf { list.optJSONObject(it)?.optLong("bytes") ?: 0L }
			}
			val serverSeconds = serverStreams?.let { list ->
				(0 until list.length()).maxOfOrNull { list.optJSONObject(it)?.optDouble("end_time", 0.0) ?: 0.0 }
			}?.takeIf { it > 0.0 } ?: elapsedSeconds
			val retransmits = serverStreams?.let { list ->
				(0 until list.length()).sumOf { list.optJSONObject(it)?.optInt("retransmits", -1)?.coerceAtLeast(0) ?: 0 }
			}
			val bytes = serverBytes?.takeIf { it > 0 } ?: clientBytes
			val seconds = if (serverBytes != null && serverBytes > 0) serverSeconds else elapsedSeconds
			Result(bytes * 8 / seconds / 1e6, bytes, seconds, retransmits)
		}
	}

	private fun startWorker(socket: Socket, reverse: Boolean, counter: AtomicLong, stop: AtomicBoolean) {
		thread(isDaemon = true, name = "iperf-stream") {
			val buffer = ByteArray(BLOCK_SIZE)
			try {
				if (reverse) {
					val stream = socket.getInputStream()
					// Дочитываем и после TEST_END, пока сервер не закроет поток, иначе он может
					// зависнуть на отправке; в результат идут только байты до TEST_END.
					while (true) {
						val read = stream.read(buffer)
						if (read < 0) break
						if (!stop.get()) counter.addAndGet(read.toLong())
					}
				} else {
					SecureRandom().nextBytes(buffer)
					val stream = socket.getOutputStream()
					while (!stop.get()) {
						stream.write(buffer)
						counter.addAndGet(buffer.size.toLong())
					}
				}
			} catch (_: IOException) {
				// Сервер закрывает потоки данных по TEST_END — это нормальное завершение.
			}
		}
	}

	private fun parameters(reverse: Boolean, durationSeconds: Int, streams: Int) = JSONObject().apply {
		put("tcp", true)
		put("omit", 0)
		put("time", durationSeconds)
		put("num", 0)
		put("blockcount", 0)
		put("parallel", streams)
		put("len", BLOCK_SIZE)
		put("pacing_timer", 1000)
		put("client_version", "3.17.1")
		// Сервер проверяет только наличие ключа.
		if (reverse) put("reverse", true)
	}

	private fun clientResults(
		reverse: Boolean,
		streams: Int,
		counters: List<AtomicLong>,
		elapsedSeconds: Double,
	) = JSONObject().apply {
		put("cpu_util_total", 0.0)
		put("cpu_util_user", 0.0)
		put("cpu_util_system", 0.0)
		put("sender_has_retransmits", if (reverse) -1 else 0)
		put(
			"streams",
			JSONArray().apply {
				repeat(streams) { index ->
					put(
						JSONObject()
							.put("id", streamId(index))
							.put("bytes", counters[index].get())
							.put("retransmits", -1)
							.put("jitter", 0.0)
							.put("errors", 0)
							.put("omitted_errors", 0)
							.put("packets", 0)
							.put("omitted_packets", 0)
							.put("start_time", 0.0)
							.put("end_time", elapsedSeconds),
					)
				}
			},
		)
	}

	private fun writeJson(output: DataOutputStream, json: JSONObject) {
		val bytes = json.toString().toByteArray(Charsets.UTF_8)
		output.writeInt(bytes.size)
		output.write(bytes)
		output.flush()
	}

	private fun readJson(input: DataInputStream): JSONObject {
		val size = input.readInt()
		if (size !in 1..MAX_JSON_SIZE) throw IOException(ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.iperf_invalid_json_size, size))
		val bytes = ByteArray(size)
		input.readFully(bytes)
		return JSONObject(String(bytes, Charsets.UTF_8))
	}

	private fun makeCookie(): ByteArray {
		val random = SecureRandom()
		val cookie = ByteArray(COOKIE_SIZE)
		for (i in 0 until COOKIE_SIZE - 1) {
			cookie[i] = COOKIE_ALPHABET[random.nextInt(COOKIE_ALPHABET.length)].code.toByte()
		}
		cookie[COOKIE_SIZE - 1] = 0
		return cookie
	}

	private companion object {
		const val COOKIE_SIZE = 37
		const val COOKIE_ALPHABET = "abcdefghijklmnopqrstuvwxyz234567"
		const val BLOCK_SIZE = 128 * 1024
		const val CONTROL_TIMEOUT_MS = 15_000
		const val PROGRESS_INTERVAL_MS = 250L
		const val MAX_JSON_SIZE = 1 shl 20

		const val TEST_START = 1
		const val TEST_RUNNING = 2
		const val TEST_END = 4
		const val PARAM_EXCHANGE = 9
		const val CREATE_STREAMS = 10
		const val SERVER_TERMINATE = 11
		const val CLIENT_TERMINATE = 12
		const val EXCHANGE_RESULTS = 13
		const val DISPLAY_RESULTS = 14
		const val IPERF_DONE = 16
		const val ACCESS_DENIED = -1
		const val SERVER_ERROR = -2

		/** iperf3 нумерует потоки 1, 3, 4, 5, … (см. iperf_add_stream). */
		fun streamId(index: Int) = if (index == 0) 1 else index + 2
	}
}
