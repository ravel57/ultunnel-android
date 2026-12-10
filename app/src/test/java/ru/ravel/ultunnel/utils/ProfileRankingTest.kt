package ru.ravel.ultunnel.utils

import org.junit.Assert.assertEquals
import org.junit.Test
import ru.ravel.ultunnel.utils.speedtest.MeasureState
import ru.ravel.ultunnel.utils.speedtest.ServerMeasurement
import ru.ravel.ultunnel.utils.speedtest.serverRatingOrder

class ProfileRankingTest {
	@Test
	fun ordersRankedFirstThenOthersInOriginalOrder() {
		val items = listOf("A", "B", "C", "D")
		assertEquals(listOf("C", "A", "B", "D"), ProfileRanking.order(items, listOf("gone", "C", "A")) { it })
		assertEquals(items, ProfileRanking.order(items, emptyList()) { it })
	}

	@Test
	fun parsesStoredRanking() {
		assertEquals(listOf("A", "B"), ProfileRanking.parse("""["A","B"]"""))
		assertEquals(emptyList<String>(), ProfileRanking.parse(""))
		assertEquals(emptyList<String>(), ProfileRanking.parse("broken"))
	}

	@Test
	fun workingBandwidthRanksAheadOfPingOnlyAndFailedBandwidth() {
		val measured = ServerMeasurement(1, "measured", MeasureState.Done, pingMs = 150, downloadMbps = 12.0)
		val pingOnly = ServerMeasurement(2, "ping only", MeasureState.Done, pingMs = 30)
		val speedFailed = ServerMeasurement(3, "speed failed", MeasureState.Done, pingMs = 20, speedError = "timeout")
		assertEquals(listOf(measured, pingOnly, speedFailed), listOf(speedFailed, pingOnly, measured).sortedWith(serverRatingOrder))
	}
}
