package ru.ravel.ultunnel.utils

import org.json.JSONArray
import org.json.JSONObject
import ru.ravel.ultunnel.database.Settings

/**
 * Импорт/экспорт настроек маршрутизации. Формат общий с десктопной версией
 * (`ultunnel-routing`, routing_io.rs): файл с телефона читается на компьютере и наоборот,
 * незнакомые поля каждая платформа пропускает.
 */
object RoutingTransfer {

	const val FORMAT = "ultunnel-routing"
	const val VERSION = 1

	data class State(
		val bypassLan: Boolean,
		val domainSplit: Boolean,
		val proxyDomains: Set<String>,
		val directDomains: Set<String>,
		val perAppEnabled: Boolean,
		val perAppMode: Int,
		val perAppList: Set<String>,
	)

	fun current() = State(
		bypassLan = Settings.bypassLan,
		domainSplit = Settings.domainSplitEnabled,
		proxyDomains = Settings.proxyDomains,
		directDomains = Settings.directDomains,
		perAppEnabled = Settings.perAppProxyEnabled,
		perAppMode = Settings.perAppProxyMode,
		perAppList = Settings.perAppProxyList,
	)

	fun save(state: State) {
		Settings.bypassLan = state.bypassLan
		Settings.domainSplitEnabled = state.domainSplit
		Settings.proxyDomains = state.proxyDomains
		Settings.directDomains = state.directDomains
		Settings.perAppProxyEnabled = state.perAppEnabled
		Settings.perAppProxyMode = state.perAppMode
		Settings.perAppProxyList = state.perAppList
	}

	fun export(state: State): String = JSONObject()
		.put("format", FORMAT)
		.put("version", VERSION)
		.put("bypassLan", state.bypassLan)
		.put(
			"splitRouting",
			JSONObject()
				.put("enabled", state.domainSplit)
				.put("proxyDomains", JSONArray(state.proxyDomains.sorted()))
				.put("bypassDomains", JSONArray(state.directDomains.sorted())),
		)
		.put(
			"androidPerApp",
			JSONObject()
				.put("enabled", state.perAppEnabled)
				.put("mode", if (state.perAppMode == Settings.PER_APP_PROXY_INCLUDE) "include" else "exclude")
				.put("packages", JSONArray(state.perAppList.sorted())),
		)
		.toString(2)

	/**
	 * Применяет файл к [state]. Отсутствующие поля не трогает; при любой ошибке бросает
	 * [IllegalArgumentException] с понятным текстом, и настройки остаются прежними.
	 */
	fun import(content: String, state: State): State {
		val root = try {
			JSONObject(content)
		} catch (e: Exception) {
			throw IllegalArgumentException(ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.routing_transfer_invalid_json))
		}
		require(root.optString("format") == FORMAT) { ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.routing_transfer_wrong_format) }
		val version = root.optInt("version", 0)
		require(version in 1..VERSION) { ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.routing_transfer_unsupported_version, version) }

		var next = state
		root.flag("bypassLan")?.let { next = next.copy(bypassLan = it) }
		root.opt("splitRouting")?.let { value ->
			val split = value as? JSONObject ?: throw IllegalArgumentException(ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.routing_transfer_invalid_split))
			split.flag("enabled")?.let { next = next.copy(domainSplit = it) }
			split.domains("proxyDomains")?.let { next = next.copy(proxyDomains = it) }
			split.domains("bypassDomains")?.let { next = next.copy(directDomains = it) }
		}
		root.opt("androidPerApp")?.let { value ->
			val perApp = value as? JSONObject ?: throw IllegalArgumentException(ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.routing_transfer_invalid_per_app))
			perApp.flag("enabled")?.let { next = next.copy(perAppEnabled = it) }
			if (perApp.has("mode")) {
				next = next.copy(
					perAppMode = when (perApp.optString("mode")) {
						"include" -> Settings.PER_APP_PROXY_INCLUDE
						"exclude" -> Settings.PER_APP_PROXY_EXCLUDE
						else -> throw IllegalArgumentException(ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.routing_transfer_invalid_mode))
					},
				)
			}
			perApp.strings("packages")?.let { next = next.copy(perAppList = it.toSet()) }
		}
		return next
	}

	private fun JSONObject.flag(key: String): Boolean? {
		if (!has(key)) return null
		return opt(key) as? Boolean ?: throw IllegalArgumentException(ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.routing_transfer_expected_bool, key))
	}

	private fun JSONObject.strings(key: String): List<String>? {
		if (!has(key)) return null
		val array = opt(key) as? JSONArray ?: throw IllegalArgumentException(ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.routing_transfer_expected_list, key))
		return (0 until array.length()).map {
			array.opt(it) as? String ?: throw IllegalArgumentException(ru.ravel.ultunnel.Application.localizedString(ru.ravel.ultunnel.R.string.routing_transfer_expected_strings, key))
		}.map { it.trim() }.filter { it.isNotEmpty() }
	}

	private fun JSONObject.domains(key: String): Set<String>? =
		strings(key)?.mapNotNull { RoutingConfig.normalizeDomain(it) }?.toSet()
}
