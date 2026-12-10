package ru.ravel.ultunnel.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class RoutingTransferTest {

	private val base = RoutingTransfer.State(
		bypassLan = true,
		domainSplit = false,
		proxyDomains = setOf("google.com"),
		directDomains = setOf("ya.ru"),
		perAppEnabled = true,
		perAppMode = 2,
		perAppList = setOf("org.telegram.messenger"),
	)

	@Test
	fun exportImportRoundtrip() {
		val empty = base.copy(bypassLan = false, proxyDomains = emptySet(), directDomains = emptySet(), perAppEnabled = false, perAppMode = 1, perAppList = emptySet())
		assertEquals(base, RoutingTransfer.import(RoutingTransfer.export(base), empty))
	}

	@Test
	fun readsDesktopFileAndKeepsMissingFields() {
		val desktop = """
			{"format":"ultunnel-routing","version":1,
			 "splitRouting":{"enabled":true,"bypassApps":["chrome.exe"],"proxyApps":[],
			   "bypassDomains":["Example.org"],"proxyDomains":["youtube.com"],
			   "proxyOutbound":"proxy","directOutbound":"direct"},
			 "bypassLan":false,"socks5Inbound":true,"dnsServers":["1.1.1.1"]}
		""".trimIndent()
		val next = RoutingTransfer.import(desktop, base)
		assertEquals(false, next.bypassLan)
		assertEquals(true, next.domainSplit)
		assertEquals(setOf("youtube.com"), next.proxyDomains)
		assertEquals(setOf("example.org"), next.directDomains)
		// блока androidPerApp нет — настройки приложений не тронуты
		assertEquals(base.perAppList, next.perAppList)
		assertEquals(base.perAppEnabled, next.perAppEnabled)
	}

	@Test
	fun rejectsForeignOrBrokenFiles() {
		assertThrows(IllegalArgumentException::class.java) { RoutingTransfer.import("not json", base) }
		assertThrows(IllegalArgumentException::class.java) { RoutingTransfer.import("""{"format":"x","version":1}""", base) }
		assertThrows(IllegalArgumentException::class.java) {
			RoutingTransfer.import("""{"format":"ultunnel-routing","version":2}""", base)
		}
		assertThrows(IllegalArgumentException::class.java) {
			RoutingTransfer.import("""{"format":"ultunnel-routing","version":1,"bypassLan":"yes"}""", base)
		}
	}
}
