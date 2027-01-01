package ru.ravel.ultunnel.utils

import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.w3c.dom.Element
import org.w3c.dom.Node
import ru.ravel.ultunnel.Application
import ru.ravel.ultunnel.database.Profile
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.time.Duration.Companion.milliseconds

/**
 * Читает актуальную ссылку на комнату olcRTC из публичного Яндекс.Документа
 * и применяет её исключительно к профилям протокола olcRTC.
 */
object OlcrtcDocumentClient {

	private const val TAG = "OlcrtcDocumentClient"
	private const val YANDEX_PUBLIC_DOWNLOAD_API = "https://cloud-api.yandex.net/v1/disk/public/resources/download?public_key="
	private const val CONNECT_TIMEOUT_MS = 6_000
	private const val READ_TIMEOUT_MS = 8_000
	private const val BATCH_TIMEOUT_MS = 10_000L
	private const val SINGLE_TIMEOUT_MS = 8_000L
	private const val MAX_REDIRECTS = 5
	private const val MAX_DOC_BYTES = 2 * 1024 * 1024
	private const val HYPERLINK_REL_TYPE = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/hyperlink"
	private val URL_REGEX = Regex("https?://\\S+")

	/**
	 * Загружает публичный документ Яндекс.Диска (.docx или обычный текст) и извлекает из него комнату olcRTC.
	 */
	fun fetchRoom(docUrl: String, network: Network? = null): String {
		val trimmedUrl = docUrl.trim()
		require(trimmedUrl.startsWith("https://") || trimmedUrl.startsWith("http://")) {
			"Invalid Yandex document URL"
		}
		val apiUrl = YANDEX_PUBLIC_DOWNLOAD_API + URLEncoder.encode(trimmedUrl, "UTF-8")
		val metadataBody = String(httpGet(apiUrl, network, accept = "application/json"), StandardCharsets.UTF_8)
		val href = JSONObject(metadataBody).optString("href").trim()
		if (href.isEmpty() || (!href.startsWith("https://") && !href.startsWith("http://"))) {
			throw IOException("Yandex Disk API returned no download URL")
		}
		val fileBytes = httpGet(href, network)
		return extractRoom(fileBytes)
			?: throw IOException("Yandex document contains no valid olcRTC room")
	}

	/**
	 * Обновляет комнату в одном профиле из Яндекс.Документа, если (и только если) это профиль olcRTC
	 * с заданной ссылкой на документ. Также гарантирует `?ice=udp` для провайдера `mtslink`.
	 * Ошибки сети/парсинга не прерывают запуск — остаётся текущая комната.
	 */
	suspend fun refreshProfile(profile: Profile, network: Network? = null): Boolean {
		return withContext(Dispatchers.IO) {
			val file = File(profile.typed.path)
			val raw = runCatching { file.readText() }.getOrNull() ?: return@withContext false
			if (!MobileProfileConfig.isOlcrtc(raw)) return@withContext false
			val docUrl = profile.typed.olcrtcDocURL.trim()
			val room = if (docUrl.isNotEmpty()) {
				withTimeoutOrNull(SINGLE_TIMEOUT_MS.milliseconds) {
					try {
						fetchRoom(docUrl, network)
					} catch (e: CancellationException) {
						throw e
					} catch (e: Exception) {
						Log.w(TAG, "Failed to read olcRTC document for ${profile.name}: ${e.message}")
						null
					}
				}
			} else {
				null
			}
			val updated = if (room != null) {
				applyRoomIfOlcrtc(raw, room)
			} else {
				ensureIceHintIfOlcrtc(raw)
			} ?: return@withContext false
			if (updated == raw) return@withContext false
			file.writeText(updated)
			true
		}
	}

	/**
	 * Параллельно обновляет комнаты из Яндекс.Документов только для olcRTC-профилей из списка.
	 * Все остальные протоколы игнорируются. Также гарантирует `?ice=udp` для `mtslink`.
	 */
	suspend fun refreshProfiles(profiles: List<Profile>, network: Network? = null): Int {
		val targets = profiles.mapNotNull { profile ->
			val file = File(profile.typed.path)
			val raw = runCatching { file.readText() }.getOrNull() ?: return@mapNotNull null
			if (!MobileProfileConfig.isOlcrtc(raw)) return@mapNotNull null
			Triple(profile, file, profile.typed.olcrtcDocURL.trim() to raw)
		}
		if (targets.isEmpty()) return 0

		val roomsByUrl = fetchRoomsByUrl(
			targets.map { it.third.first }.filter { it.isNotEmpty() }.distinct(),
			network,
		)

		var updatedCount = 0
		withContext(Dispatchers.IO) {
			for ((_, file, pair) in targets) {
				val (docUrl, raw) = pair
				val room = if (docUrl.isNotEmpty()) roomsByUrl[docUrl] else null
				val updated = if (room != null) {
					applyRoomIfOlcrtc(raw, room)
				} else {
					ensureIceHintIfOlcrtc(raw)
				} ?: continue
				if (updated != raw) {
					file.writeText(updated)
					updatedCount++
				}
			}
		}
		return updatedCount
	}

	/**
	 * Параллельно загружает комнаты для уникальных ссылок на Яндекс.Документы.
	 * Ошибки по отдельным документам логируются и пропускаются.
	 */
	suspend fun fetchRoomsByUrl(docUrls: Collection<String>, network: Network? = null): Map<String, String> {
		val unique = docUrls.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
		if (unique.isEmpty()) return emptyMap()
		return withContext(Dispatchers.IO) {
			coroutineScope {
				unique.map { url ->
					async {
						val room = withTimeoutOrNull(BATCH_TIMEOUT_MS.milliseconds) {
							try {
								fetchRoom(url, network)
							} catch (e: CancellationException) {
								throw e
							} catch (e: Exception) {
								Log.w(TAG, "Failed to read olcRTC document $url: ${e.message}")
								null
							}
						}
						if (room != null) url to room else null
					}
				}.awaitAll().filterNotNull().toMap()
			}
		}
	}

	/**
	 * Для провайдера `mtslink` автоматически добавляет `?ice=udp` (или `&ice=udp`),
	 * если в ссылке комнаты ещё не указан параметр `ice=...`.
	 * Для всех остальных провайдеров возвращает ссылку без изменений.
	 */
	internal fun normalizeRoomForProvider(room: String, provider: String?): String {
		val trimmed = room.trim()
		if (trimmed.isEmpty() || !provider.orEmpty().trim().equals("mtslink", ignoreCase = true)) {
			return trimmed
		}
		val hashIndex = trimmed.indexOf('#')
		val base = if (hashIndex >= 0) trimmed.substring(0, hashIndex) else trimmed
		val fragment = if (hashIndex >= 0) trimmed.substring(hashIndex) else ""
		val queryIndex = base.indexOf('?')
		if (queryIndex >= 0) {
			val query = base.substring(queryIndex + 1)
			val hasIceParam = query.split('&').any { param ->
				param.startsWith("ice=", ignoreCase = true)
			}
			if (hasIceParam) return trimmed
			val sep = if (base.endsWith("?") || base.endsWith("&")) "" else "&"
			return "$base${sep}ice=udp$fragment"
		}
		return "$base?ice=udp$fragment"
	}

	/**
	 * Подставляет [room] только в outbound типа `olcrtc` и только если основной протокол профиля — `olcrtc`.
	 * Для `mtslink` автоматически добавляет `?ice=udp`, если параметр `ice=` отсутствует.
	 * Для любых других протоколов возвращает null.
	 */
	internal fun applyRoomIfOlcrtc(configJson: String, room: String): String? {
		val normalizedRoom = room.trim()
		if (normalizedRoom.isEmpty() || normalizedRoom.any { it.isWhitespace() }) return null
		val root = runCatching { JSONObject(configJson) }.getOrNull() ?: return null
		if (!MobileProfileConfig.isOlcrtc(root)) return null
		val outbounds = root.optJSONArray("outbounds") ?: return null
		var matched = false
		for (i in 0 until outbounds.length()) {
			val outbound = outbounds.optJSONObject(i) ?: continue
			if (outbound.optString("type") == "olcrtc") {
				val provider = outbound.optString("provider")
				outbound.put("room", normalizeRoomForProvider(normalizedRoom, provider))
				matched = true
			}
		}
		return if (matched) root.toString() else null
	}

	/**
	 * Применяет нормализацию `?ice=udp` к уже записанной комнате `olcrtc` (только для `mtslink`).
	 * Возвращает исходную строку без изменений, если профиль не `olcrtc` или менять нечего.
	 */
	internal fun ensureIceHintIfOlcrtc(configJson: String): String {
		val root = runCatching { JSONObject(configJson) }.getOrNull() ?: return configJson
		if (!MobileProfileConfig.isOlcrtc(root)) return configJson
		val outbounds = root.optJSONArray("outbounds") ?: return configJson
		var changed = false
		for (i in 0 until outbounds.length()) {
			val outbound = outbounds.optJSONObject(i) ?: continue
			if (outbound.optString("type") == "olcrtc") {
				val current = outbound.optString("room").trim()
				if (current.isNotEmpty() && current.none(Char::isWhitespace)) {
					val normalized = normalizeRoomForProvider(current, outbound.optString("provider"))
					if (normalized != outbound.optString("room")) {
						outbound.put("room", normalized)
						changed = true
					}
				}
			}
		}
		return if (changed) root.toString() else configJson
	}

	internal fun extractOlcrtcRoom(configJson: String?): String? {
		if (configJson.isNullOrBlank()) return null
		val root = runCatching { JSONObject(configJson) }.getOrNull() ?: return null
		if (!MobileProfileConfig.isOlcrtc(root)) return null
		val outbounds = root.optJSONArray("outbounds") ?: return null
		for (i in 0 until outbounds.length()) {
			val outbound = outbounds.optJSONObject(i) ?: continue
			if (outbound.optString("type") == "olcrtc") {
				val room = outbound.optString("room").trim()
				if (room.isNotEmpty() && room.none(Char::isWhitespace)) return room
			}
		}
		return null
	}

	/**
	 * Если сервер скрыл `room`, а Яндекс.Документ временно недоступен при обновлении профилей,
	 * сохраняет ранее кэшированную комнату из локального профиля (с нормализацией `?ice=udp`).
	 */
	internal fun preserveRoomIfMissing(incomingJson: String, existingJson: String?): String {
		val normalizedIncoming = ensureIceHintIfOlcrtc(incomingJson)
		if (extractOlcrtcRoom(normalizedIncoming) != null) return normalizedIncoming
		val previousRoom = extractOlcrtcRoom(existingJson) ?: return normalizedIncoming
		return applyRoomIfOlcrtc(normalizedIncoming, previousRoom) ?: normalizedIncoming
	}

	internal fun extractRoom(bytes: ByteArray): String? {
		if (bytes.isEmpty()) return null
		val lines = if (isZip(bytes)) {
			extractLinesFromDocx(bytes)
		} else {
			String(bytes, StandardCharsets.UTF_8).lines()
		}
		return extractRoomFromLines(lines)
	}

	internal fun extractLinesFromDocx(bytes: ByteArray): List<String> {
		var documentXml: ByteArray? = null
		var relsXml: ByteArray? = null
		ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
			while (true) {
				val entry = zip.nextEntry ?: break
				when (entry.name) {
					"word/document.xml" -> documentXml = readBounded(zip, MAX_DOC_BYTES)
					"word/_rels/document.xml.rels" -> relsXml = readBounded(zip, MAX_DOC_BYTES)
				}
				zip.closeEntry()
			}
		}
		val docBytes = documentXml ?: return emptyList()
		val hyperlinks = relsXml?.let(::parseHyperlinkTargets).orEmpty()
		return parseDocumentParagraphs(docBytes, hyperlinks)
	}

	internal fun extractRoomFromLines(lines: List<String>): String? {
		val cleaned = lines
			.flatMap { it.split('\r', '\n') }
			.map { it.trim().trimStart('\uFEFF') }
			.filter { it.isNotEmpty() }
		if (cleaned.isEmpty()) return null

		cleaned.firstOrNull { (it.startsWith("https://") || it.startsWith("http://")) && it.none(Char::isWhitespace) }
			?.let { return it }

		for (line in cleaned) {
			URL_REGEX.find(line)?.value?.let { return it }
		}

		return cleaned.firstOrNull { it.none(Char::isWhitespace) }
	}

	private fun parseHyperlinkTargets(relsBytes: ByteArray): Map<String, String> {
		val doc = newXmlBuilder().parse(ByteArrayInputStream(relsBytes))
		val nodes = doc.getElementsByTagName("*")
		val result = linkedMapOf<String, String>()
		for (i in 0 until nodes.length) {
			val el = nodes.item(i) as? Element ?: continue
			val name = el.localName ?: el.nodeName
			if (name != "Relationship") continue
			if (el.getAttribute("Type") != HYPERLINK_REL_TYPE) continue
			val id = el.getAttribute("Id").trim()
			val target = el.getAttribute("Target").trim()
			if (id.isNotEmpty() && target.isNotEmpty()) {
				result[id] = target
			}
		}
		return result
	}

	private fun parseDocumentParagraphs(docBytes: ByteArray, hyperlinks: Map<String, String>): List<String> {
		val doc = newXmlBuilder().parse(ByteArrayInputStream(docBytes))
		val paragraphs = mutableListOf<String>()
		val extraTargets = mutableListOf<String>()
		val allNodes = doc.getElementsByTagName("*")
		for (i in 0 until allNodes.length) {
			val el = allNodes.item(i) as? Element ?: continue
			val name = el.localName ?: el.nodeName
			if (name != "p") continue
			val text = StringBuilder()
			collectParagraphText(el, text, hyperlinks, extraTargets)
			val line = text.toString().trim()
			if (line.isNotEmpty()) paragraphs += line
		}
		for (target in extraTargets) {
			if (target !in paragraphs) paragraphs += target
		}
		return paragraphs
	}

	private fun collectParagraphText(
		node: Node,
		out: StringBuilder,
		hyperlinks: Map<String, String>,
		extraTargets: MutableList<String>,
	) {
		if (node is Element) {
			val name = node.localName ?: node.nodeName
			when (name) {
				"t" -> {
					out.append(node.textContent ?: "")
					return
				}

				"br" -> {
					out.append('\n')
					return
				}

				"tab" -> {
					out.append(' ')
					return
				}

				"hyperlink" -> {
					val attrs = node.attributes
					for (j in 0 until attrs.length) {
						val attr = attrs.item(j)
						if ((attr.localName ?: attr.nodeName) == "id") {
							hyperlinks[attr.nodeValue]?.let { extraTargets += it }
						}
					}
				}
			}
		}
		val children = node.childNodes
		for (i in 0 until children.length) {
			collectParagraphText(children.item(i), out, hyperlinks, extraTargets)
		}
	}

	private fun newXmlBuilder() = DocumentBuilderFactory.newInstance().apply {
		isNamespaceAware = true
		isValidating = false
		runCatching { isXIncludeAware = false }
		runCatching { isExpandEntityReferences = false }
		runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
		runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
		runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
	}.newDocumentBuilder()

	private fun isZip(bytes: ByteArray): Boolean =
		bytes.size >= 4 &&
				bytes[0] == 0x50.toByte() &&
				bytes[1] == 0x4B.toByte() &&
				bytes[2] == 0x03.toByte() &&
				bytes[3] == 0x04.toByte()

	private fun httpGet(url: String, network: Network?, accept: String? = null): ByteArray {
		var currentUrl = URL(url)
		repeat(MAX_REDIRECTS + 1) {
			val connection = openConnection(currentUrl, network)
			try {
				connection.instanceFollowRedirects = false
				connection.requestMethod = "GET"
				connection.connectTimeout = CONNECT_TIMEOUT_MS
				connection.readTimeout = READ_TIMEOUT_MS
				connection.setRequestProperty("User-Agent", "ultunnel-android")
				if (accept != null) connection.setRequestProperty("Accept", accept)

				val code = connection.responseCode
				if (code == HttpURLConnection.HTTP_OK) {
					return connection.inputStream.use { readBounded(it, MAX_DOC_BYTES) }
				}
				if (code in setOf(301, 302, 303, 307, 308)) {
					val location = connection.getHeaderField("Location")
						?: throw IOException("Redirect without Location header (HTTP $code)")
					currentUrl = URL(currentUrl, location)
					if (currentUrl.protocol != "https" && currentUrl.protocol != "http") {
						throw IOException("Unsupported redirect protocol: ${currentUrl.protocol}")
					}
					return@repeat
				}
				throw IOException("HTTP $code")
			} finally {
				connection.disconnect()
			}
		}
		throw IOException("Too many redirects")
	}

	private fun openConnection(url: URL, network: Network?): HttpURLConnection {
		val activeNetwork = resolveBypassNetwork(network)
		if (activeNetwork != null) {
			return activeNetwork.openConnection(url) as HttpURLConnection
		}
		return url.openConnection() as HttpURLConnection
	}

	private fun resolveBypassNetwork(candidate: Network?): Network? {
		if (candidate == null) return null
		return runCatching {
			val caps = Application.connectivity.getNetworkCapabilities(candidate)
			if (caps != null &&
				caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
				!caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
			) {
				candidate
			} else {
				null
			}
		}.getOrNull()
	}

	private fun readBounded(stream: InputStream, limit: Int): ByteArray {
		val out = ByteArrayOutputStream()
		val buffer = ByteArray(8192)
		var total = 0
		while (true) {
			val read = stream.read(buffer)
			if (read < 0) break
			total += read
			if (total > limit) throw IOException("Document exceeds size limit ($limit bytes)")
			out.write(buffer, 0, read)
		}
		return out.toByteArray()
	}
}
