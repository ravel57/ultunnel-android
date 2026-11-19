package ru.ravel.ultunnel.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UltunnelUpdaterTest {
	@Test
	fun comparesVersionsLikeDesktop() {
		assertTrue(UltunnelUpdater.compareVersions("0.6.0", "0.5.9") > 0)
		assertEquals(0, UltunnelUpdater.compareVersions("1.4", "1.4.0"))
		assertTrue(UltunnelUpdater.compareVersions("1.4.0", "1.4.0-rc1") > 0)
		assertTrue(UltunnelUpdater.compareVersions("1.10", "1.9") > 0)
		assertTrue(UltunnelUpdater.compareVersions("v2.0", "1.99") > 0)
	}

	@Test
	fun validatesVersionPath() {
		assertTrue(UltunnelUpdater.validVersion("1.4.2-beta+5"))
		assertFalse(UltunnelUpdater.validVersion("../etc"))
		assertFalse(UltunnelUpdater.validVersion(""))
	}

	@Test
	fun parsesServerResponse() {
		val empty = """{"platform":"android","version":null,"versionCode":null,"sha256":null,"updateAvailable":false}"""
		assertNull(UltunnelUpdater.parseRelease(empty))
		val release = UltunnelUpdater.parseRelease(
			"""{"platform":"android","version":"9.9.9","versionCode":999,"fileName":"ultunnel.apk",
			   "sizeBytes":123,"sha256":"ab","releaseNotes":null,"mandatory":false,"publishedAt":null}""",
		)!!
		assertEquals("9.9.9", release.version)
		assertEquals(999, release.versionCode)
		assertEquals(123L, release.sizeBytes)
		assertNull(release.releaseNotes)
		assertTrue(UltunnelUpdater.isNewer(release))
		assertFalse(UltunnelUpdater.isNewer(release.copy(versionCode = 1)))
		assertFalse(UltunnelUpdater.isNewer(release.copy(version = "0.0.1", versionCode = null)))
	}
}
