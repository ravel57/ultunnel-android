package ru.ravel.ultunnel.utils

import org.junit.Assert.assertEquals
import org.junit.Test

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
}
