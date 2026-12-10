package ru.ravel.ultunnel.utils

import org.json.JSONArray
import org.json.JSONObject
import ru.ravel.ultunnel.database.Settings
import java.net.IDN

/**
 * Правила маршрутизации поверх профиля с сервера (как в десктопной версии, routing.rs):
 * локальная сеть мимо VPN, домены мимо VPN и режим «через VPN только выбранные домены».
 *
 * Применяется только к конфигу, которым запускается сервис; файлы профилей не меняются.
 * Повторное применение не дублирует правила.
 */
object RoutingConfig {

	data class Options(
		val bypassLan: Boolean = false,
		val domainSplit: Boolean = false,
		val proxyDomains: Collection<String> = emptyList(),
		val directDomains: Collection<String> = emptyList(),
	)

	fun current() = Options(
		bypassLan = Settings.bypassLan,
		domainSplit = Settings.domainSplitEnabled,
		proxyDomains = Settings.proxyDomains,
		directDomains = Settings.directDomains,
	)

	fun apply(content: String, options: Options = current()): String {
		val proxyDomains = cleanDomains(options.proxyDomains)
		val directDomains = cleanDomains(options.directDomains)
		if (!options.bypassLan && !options.domainSplit && directDomains.isEmpty()) return content
		val config = JSONObject(content)
		apply(config, options.copy(proxyDomains = proxyDomains, directDomains = directDomains))
		return config.toString()
	}

	fun apply(config: JSONObject, options: Options) {
		val proxyDomains = cleanDomains(options.proxyDomains)
		val directDomains = cleanDomains(options.directDomains)
		if (!options.bypassLan && !options.domainSplit && directDomains.isEmpty()) return

		val directTag = ensureDirectOutbound(config)
		val route = config.optJSONObject("route") ?: JSONObject().also { config.put("route", it) }
		val rules = objects(route.optJSONArray("rules")).toMutableList()

		val proxyTag = proxyTag(config)
		if (options.domainSplit && proxyTag != null) {
			route.put("final", directTag)
			// Правила «всё остальное → прокси» без условий сделали бы режим бессмысленным.
			rules.removeAll { isCatchAllRoute(it) && it.optString("outbound") != directTag }
		}
		// Каждое правило встаёт сразу после sniff, поэтому вставленное позже срабатывает раньше:
		// «через VPN» важнее «мимо VPN» (исключение из широкого домена), локальная сеть — важнее всего.
		if (directDomains.isNotEmpty()) {
			insertAfterSniff(rules, domainRule(directDomains, directTag), needSniff = true)
			applyDirectDns(config, directDomains)
		}
		if (proxyDomains.isNotEmpty() && proxyTag != null && (options.domainSplit || directDomains.isNotEmpty())) {
			insertAfterSniff(rules, domainRule(proxyDomains, proxyTag), needSniff = true)
		}
		if (options.bypassLan) {
			insertAfterSniff(rules, JSONObject().put("ip_is_private", true).put("outbound", directTag), needSniff = false)
		}
		route.put("rules", JSONArray(rules))
	}

	/**
	 * Приводит ввод пользователя к домену для domain_suffix: «https://WWW.Example.com:443/a» → «www.example.com».
	 * null — не домен (пусто, IP-адрес, недопустимые символы).
	 */
	fun normalizeDomain(input: String): String? {
		var s = input.trim().lowercase()
		s = s.substringAfter("://")
		s = s.substringBefore('/').substringBefore('?').substringBefore('#')
		s = s.substringAfterLast('@')
		if (s.startsWith("[") || s.count { it == ':' } > 1) return null // IPv6
		s = s.substringBefore(':')
		s = s.removePrefix("*.").trim('.')
		if (s.isEmpty()) return null
		s = runCatching { IDN.toASCII(s) }.getOrNull()?.lowercase() ?: return null
		if (isIpLiteral(s)) return null
		if (!DOMAIN.matches(s)) return null
		return s
	}

	/** Домен подпадает под одну из записей domain_suffix. */
	fun matches(host: String, domains: Collection<String>): Boolean {
		val h = host.lowercase().trimEnd('.')
		return domains.any { d ->
			val suffix = d.lowercase()
			h == suffix || h.endsWith(".$suffix")
		}
	}

	fun isIpLiteral(host: String): Boolean {
		val h = host.trim('[', ']')
		return IPV4.matches(h) || (h.contains(':') && h.all { it.isLetterOrDigit() || it == ':' || it == '.' })
	}

	private val DOMAIN = Regex("^[a-z0-9_]([a-z0-9_-]*[a-z0-9_])?(\\.[a-z0-9_]([a-z0-9_-]*[a-z0-9_])?)*$")
	private val IPV4 = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")
	private val NON_PROXY_TYPES = setOf("direct", "block", "dns", "selector", "urltest")

	private fun cleanDomains(domains: Collection<String>): List<String> =
		domains.mapNotNull { normalizeDomain(it) }.distinct().sorted()

	private fun domainRule(domains: List<String>, outbound: String) =
		JSONObject().put("domain_suffix", JSONArray(domains)).put("outbound", outbound)

	/** Тег прокси, которым профиль выходит в сеть: route.final, затем «proxy», затем первый узел-прокси. */
	private fun proxyTag(config: JSONObject): String? {
		val nodes = objects(config.optJSONArray("outbounds")) + objects(config.optJSONArray("endpoints"))
		val final = config.optJSONObject("route")?.optString("final").orEmpty()
		fun usable(o: JSONObject) = o.optString("tag").isNotEmpty() && o.optString("type") !in setOf("direct", "block", "dns")
		return (
			nodes.firstOrNull { it.optString("tag") == final && usable(it) }
				?: nodes.firstOrNull { it.optString("tag") == "proxy" && usable(it) }
				?: nodes.firstOrNull { usable(it) && it.optString("type") !in NON_PROXY_TYPES }
			)?.optString("tag")
	}

	/** Тег direct-outbound'а; если его нет — добавляет `direct` (или `direct-bypass`, если тег занят). */
	private fun ensureDirectOutbound(config: JSONObject): String {
		val outbounds = config.optJSONArray("outbounds") ?: JSONArray().also { config.put("outbounds", it) }
		objects(outbounds).firstOrNull { it.optString("type") == "direct" && it.optString("tag").isNotEmpty() }
			?.let { return it.optString("tag") }
		val taken = (objects(outbounds) + objects(config.optJSONArray("endpoints"))).map { it.optString("tag") }.toSet()
		val tag = if ("direct" in taken) "direct-bypass" else "direct"
		outbounds.put(JSONObject().put("type", "direct").put("tag", tag))
		return tag
	}

	/** Правило маршрутизации без условий: только inbound/outbound/action=route. */
	private fun isCatchAllRoute(rule: JSONObject): Boolean {
		if (!rule.has("outbound")) return false
		val action = rule.optString("action", "route")
		if (action != "route") return false
		return rule.keys().asSequence().all { it in setOf("inbound", "outbound", "action") }
	}

	/**
	 * Ставит [rule] после sniff/hijack-dns и общего запрета IPv6, убирая его
	 * прежнюю копию. [needSniff] — добавить sniff в начало, если его нет: без него домен
	 * соединения из TUN неизвестен и domain_suffix не сработает.
	 */
	private fun insertAfterSniff(rules: MutableList<JSONObject>, rule: JSONObject, needSniff: Boolean) {
		rules.removeAll { sameJson(it, rule) }
		if (needSniff && rules.none { it.optString("action") == "sniff" }) {
			rules.add(0, JSONObject().put("action", "sniff"))
		}
		val at = rules.indexOfLast {
			val action = it.optString("action")
			action in setOf("sniff", "hijack-dns") || (action == "reject" && it.length() == 2 && it.optInt("ip_version") == 6)
		} + 1
		rules.add(at, rule)
	}

	/**
	 * Домены мимо VPN резолвим напрямую, а не через DNS в туннеле. Патчим только существующий
	 * список серверов: создание dns-секции с нуля поменяло бы резолвер для всего трафика.
	 */
	private fun applyDirectDns(config: JSONObject, domains: List<String>) {
		val dns = config.optJSONObject("dns") ?: return
		val servers = dns.optJSONArray("servers") ?: return
		if (servers.length() == 0) return
		val list = objects(servers)
		fun isDirect(o: JSONObject, tag: String) = o.optString("tag") == tag && !o.has("detour")
		val tag = when {
			list.any { isDirect(it, "bootstrap") } -> "bootstrap"
			list.any { isDirect(it, "direct-dns") } -> "direct-dns"
			else -> {
				val t = if (list.any { it.optString("tag") == "bootstrap" }) "direct-dns" else "bootstrap"
				servers.put(JSONObject().put("type", "udp").put("tag", t).put("server", "1.1.1.1"))
				t
			}
		}
		val rule = JSONObject().put("domain_suffix", JSONArray(domains)).put("server", tag)
		val rules = objects(dns.optJSONArray("rules")).filterNot { sameJson(it, rule) }
		dns.put("rules", JSONArray(listOf(rule) + rules))
	}

	/** Глубокое сравнение JSON без учёта порядка ключей (в android org.json нет similar()). */
	internal fun sameJson(a: Any?, b: Any?): Boolean = when {
		a is JSONObject && b is JSONObject -> {
			val keys = a.keys().asSequence().toSet()
			keys == b.keys().asSequence().toSet() && keys.all { sameJson(a.opt(it), b.opt(it)) }
		}
		a is JSONArray && b is JSONArray ->
			a.length() == b.length() && (0 until a.length()).all { sameJson(a.opt(it), b.opt(it)) }
		a is Number && b is Number -> a.toDouble() == b.toDouble()
		else -> a == b
	}

	private fun objects(array: JSONArray?): List<JSONObject> =
		if (array == null) emptyList() else (0 until array.length()).mapNotNull { array.optJSONObject(it) }
}
