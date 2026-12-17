package ru.ravel.ultunnel.utils.speedtest

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.IOException
import java.net.URI

/** The API is a sibling of the subscription id, preserving the published scheme, port and path. */
object IperfSessionEndpoint {
	fun resolve(baseUrl: String?, subscriptionUrl: String?, sni: String? = null): String {
		if (!baseUrl.isNullOrBlank()) return fromBase(baseUrl)
		if (!subscriptionUrl.isNullOrBlank()) return fromSubscription(subscriptionUrl)
		if (!sni.isNullOrBlank()) return fromSni(sni)
		throw IOException(ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.iperf_no_sni))
	}

	fun fromSni(sni: String): String {
		val source = sni.trim().let { if ("://" in it) it else "https://$it" }
		val url = try {
			URI(source)
		} catch (_: Exception) {
			throw IOException(ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.iperf_invalid_sni))
		}
		if (url.scheme?.lowercase() !in setOf("http", "https") || url.host.isNullOrBlank() || url.rawUserInfo != null ||
			url.rawQuery != null || url.rawFragment != null || url.rawPath.orEmpty() !in setOf("", "/") ||
			(url.port != -1 && url.port !in 1..65535)
		) {
			throw IOException(ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.iperf_invalid_sni))
		}
		return fromBase("${url.scheme}://${url.rawAuthority}/sub")
	}

	fun serverKey(profileName: String): String = profileName.substringBeforeLast('-', profileName).lowercase()

	fun siblingSnis(profiles: List<Pair<String, String?>>): Map<String, String> = profiles
		.mapNotNull { (name, sni) ->
			val endpoint = sni?.let { runCatching { URI(fromSni(it)) }.getOrNull() } ?: return@mapNotNull null
			val scheme = endpoint.scheme.lowercase()
			val port = endpoint.port.takeIf { it != -1 && it != if (scheme == "https") 443 else 80 }
			serverKey(name) to "$scheme://${endpoint.host.lowercase()}${port?.let { ":$it" }.orEmpty()}"
		}
		.groupBy({ it.first }, { it.second })
		.mapNotNull { (key, origins) -> origins.distinct().singleOrNull()?.let { key to it } }.toMap()

	fun sniFromConfig(content: String): String? = runCatching {
		val config = JsonParser.parseString(content).asJsonObject
		val nodes = listOf("endpoints", "outbounds").flatMap { section ->
			config.getAsJsonArray(section)?.mapNotNull { it.takeIf { value -> value.isJsonObject }?.asJsonObject } ?: emptyList()
		}

		fun JsonObject.text(key: String): String? =
			get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString?.takeIf { it.isNotBlank() }

		fun JsonObject.proxy(): Boolean = text("type") !in setOf("direct", "block", "dns")
		val final = config.getAsJsonObject("route")?.text("final")
		var node = nodes.firstOrNull { it.text("tag") == "proxy" }
			?: nodes.firstOrNull { final != null && it.text("tag") == final && it.proxy() }
			?: nodes.firstOrNull { it.proxy() } ?: return@runCatching null
		val visited = mutableSetOf<String>()
		repeat(32) {
			val tls = node.getAsJsonObject("tls")
			// Camouflage SNI is unrelated to the panel's address.
			if (node.text("type") == "shadowtls" || tls?.getAsJsonObject("reality")?.get("enabled")?.asBoolean == true ||
				tls?.get("enabled")?.asBoolean == false
			) return@runCatching null
			tls?.text("server_name")?.let { return@runCatching it }
			val next = node.text("default")
				?: node.getAsJsonArray("outbounds")?.mapNotNull { it.takeIf { value -> value.isJsonPrimitive }?.asString }
					?.firstOrNull { tag -> nodes.any { it.text("tag") == tag && it.proxy() } }
				?: node.text("detour") ?: return@runCatching null
			if (!visited.add(next)) return@runCatching null
			node = nodes.firstOrNull { it.text("tag") == next } ?: return@runCatching null
		}
		null
	}.getOrNull()

	fun fromBase(baseUrl: String): String {
		val source = baseUrl.trim()
		val url = try {
			URI(source)
		} catch (_: Exception) {
			throw IOException(ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.iperf_invalid_panel_url))
		}
		if (url.scheme?.lowercase() !in setOf("http", "https") || url.host.isNullOrBlank() ||
			url.rawUserInfo != null || url.rawQuery != null || url.rawFragment != null ||
			(url.port != -1 && url.port !in 1..65535)
		) {
			throw IOException(ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.iperf_invalid_panel_url))
		}
		return "${url.scheme}://${url.rawAuthority}${url.rawPath.orEmpty().trimEnd('/')}/speedtest/iperf/session"
	}

	fun fromSubscription(subscriptionUrl: String?): String {
		val source = subscriptionUrl?.takeIf { it.isNotBlank() }
			?: throw IOException(ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.iperf_no_subscription_url))
		val url = try {
			URI(source)
		} catch (_: Exception) {
			throw IOException(ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.iperf_invalid_subscription_url))
		}
		val path = url.rawPath.orEmpty().trimEnd('/')
		if (url.scheme?.lowercase() !in setOf("http", "https") || url.host.isNullOrBlank() ||
			url.rawUserInfo != null || path.isEmpty()
		) {
			throw IOException(ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.iperf_invalid_subscription_url))
		}
		val parent = path.substringBeforeLast('/', "")
		return "${url.scheme}://${url.rawAuthority}$parent/speedtest/iperf/session"
	}
}
