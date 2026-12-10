package ru.ravel.ultunnel.utils

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutingConfigTest {

	/** Форма профиля, приходящего с сервера (как в тестах десктопа). */
	private fun serverProfile() = JSONObject(
		"""
		{
		  "inbounds": [{ "type": "tun", "tag": "tun-in" }],
		  "outbounds": [
		    { "type": "vless", "tag": "proxy" },
		    { "type": "direct", "tag": "direct" },
		    { "type": "block", "tag": "block" }
		  ],
		  "route": {
		    "final": "proxy",
		    "rules": [
		      { "inbound": ["tun-in"], "action": "sniff" },
		      { "protocol": ["dns"], "action": "hijack-dns" },
		      { "ip_version": 6, "action": "reject" },
		      { "inbound": ["tun-in"], "outbound": "proxy" }
		    ]
		  },
		  "dns": {
		    "servers": [
		      { "type": "udp", "tag": "bootstrap", "server": "1.1.1.1" },
		      { "type": "https", "tag": "remote-dns", "server": "1.1.1.1", "detour": "proxy" }
		    ],
		    "final": "remote-dns"
		  }
		}
		""".trimIndent(),
	)

	private fun rules(cfg: JSONObject): List<JSONObject> {
		val array = cfg.getJSONObject("route").getJSONArray("rules")
		return (0 until array.length()).map { array.getJSONObject(it) }
	}

	private fun JSONObject.strings(key: String): List<String> {
		val array: JSONArray = getJSONArray(key)
		return (0 until array.length()).map { array.getString(it) }
	}

	@Test
	fun nothingEnabledLeavesConfigUntouched() {
		val content = serverProfile().toString()
		assertEquals(content, RoutingConfig.apply(content, RoutingConfig.Options()))
	}

	@Test
	fun lanBypassGoesAfterIpv6RejectionAndBeforeCatchAll() {
		val cfg = serverProfile()
		RoutingConfig.apply(cfg, RoutingConfig.Options(bypassLan = true))
		val r = rules(cfg)
		assertEquals(5, r.size)
		assertEquals("hijack-dns", r[1].optString("action"))
		assertEquals("reject", r[2].optString("action"))
		assertEquals(6, r[2].getInt("ip_version"))
		assertTrue(r[3].getBoolean("ip_is_private"))
		assertEquals("direct", r[3].getString("outbound"))
		// direct-outbound уже был — новых не добавляем
		assertEquals(3, cfg.getJSONArray("outbounds").length())
		// повторное применение не дублирует правило
		RoutingConfig.apply(cfg, RoutingConfig.Options(bypassLan = true))
		assertEquals(5, rules(cfg).size)
	}

	@Test
	fun directDomainsAddRouteAndDirectDnsRules() {
		val cfg = serverProfile()
		RoutingConfig.apply(cfg, RoutingConfig.Options(directDomains = listOf("Example.COM", "https://www.ya.ru/path")))
		val rule = rules(cfg)[3]
		assertEquals(listOf("example.com", "www.ya.ru"), rule.strings("domain_suffix"))
		assertEquals("direct", rule.getString("outbound"))
		val dnsRule = cfg.getJSONObject("dns").getJSONArray("rules").getJSONObject(0)
		assertEquals("bootstrap", dnsRule.getString("server"))
		assertEquals("proxy", cfg.getJSONObject("route").getString("final"))
	}

	@Test
	fun splitModeSendsOnlyListedDomainsThroughProxy() {
		val cfg = serverProfile()
		RoutingConfig.apply(
			cfg,
			RoutingConfig.Options(bypassLan = true, domainSplit = true, proxyDomains = listOf("google.com")),
		)
		assertEquals("direct", cfg.getJSONObject("route").getString("final"))
		val r = rules(cfg)
		// catch-all на прокси убран, reject остался
		assertFalse(r.any { it.optString("outbound") == "proxy" && !it.has("domain_suffix") })
		assertEquals(6, r[2].getInt("ip_version"))
		val proxyRule = r.single { it.has("domain_suffix") }
		assertEquals("proxy", proxyRule.getString("outbound"))
		assertEquals(listOf("google.com"), proxyRule.strings("domain_suffix"))
		// локальная сеть важнее всего
		assertTrue(r.indexOfFirst { it.has("ip_is_private") } < r.indexOf(proxyRule))
	}

	@Test
	fun proxyListWinsOverDirectList() {
		val cfg = serverProfile()
		RoutingConfig.apply(
			cfg,
			RoutingConfig.Options(directDomains = listOf("ru"), proxyDomains = listOf("example.ru")),
		)
		val r = rules(cfg)
		val proxyAt = r.indexOfFirst { it.optString("outbound") == "proxy" && it.has("domain_suffix") }
		val directAt = r.indexOfFirst { it.optString("outbound") == "direct" && it.has("domain_suffix") }
		assertTrue(proxyAt in 0 until directAt)
	}

	@Test
	fun addsDirectOutboundAndSniffWhenMissing() {
		val cfg = JSONObject(
			"""{"outbounds":[{"type":"vless","tag":"direct"}],"route":{"final":"direct","rules":[]}}""",
		)
		RoutingConfig.apply(cfg, RoutingConfig.Options(directDomains = listOf("a.com")))
		val outbounds = cfg.getJSONArray("outbounds")
		assertEquals("direct-bypass", outbounds.getJSONObject(1).getString("tag"))
		val r = rules(cfg)
		assertEquals("sniff", r[0].getString("action"))
		assertEquals("direct-bypass", r[1].getString("outbound"))
	}

	@Test
	fun normalizesDomains() {
		assertEquals("example.com", RoutingConfig.normalizeDomain(" *.Example.com. "))
		assertEquals("example.com", RoutingConfig.normalizeDomain("http://user@example.com:8080/x?y"))
		assertEquals("xn--d1acufc.xn--p1ai", RoutingConfig.normalizeDomain("домен.рф"))
		assertNull(RoutingConfig.normalizeDomain("192.168.1.1"))
		assertNull(RoutingConfig.normalizeDomain("2001:db8::1"))
		assertNull(RoutingConfig.normalizeDomain("bad domain"))
		assertNull(RoutingConfig.normalizeDomain(""))
		assertTrue(RoutingConfig.matches("mail.google.com", listOf("google.com")))
		assertFalse(RoutingConfig.matches("notgoogle.com", listOf("google.com")))
	}
}
