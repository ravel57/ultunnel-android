package ru.ravel.ultunnel.utils

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class OlcrtcDocumentClientTest {

    private fun olcrtcConfig(room: String?, provider: String = "mtslink"): String {
        val outbound = JSONObject()
            .put("type", "olcrtc")
            .put("tag", "proxy")
            .put("provider", provider)
            .put("transport", "vp8channel")
            .put("key", "a1".repeat(32))
            .put("udp", false)
        if (room != null) outbound.put("room", room)
        return JSONObject()
            .put("inbounds", org.json.JSONArray().put(JSONObject().put("type", "tun").put("tag", "tun-in")))
            .put("outbounds", org.json.JSONArray().put(outbound).put(JSONObject().put("type", "direct").put("tag", "direct")))
            .put("route", JSONObject().put("final", "proxy"))
            .toString()
    }

    private fun vlessConfig(): String = JSONObject(
        """
        {
          "inbounds": [{ "type": "tun", "tag": "tun-in" }],
          "outbounds": [
            {
              "type": "vless",
              "tag": "proxy",
              "server": "vpn.example.com",
              "server_port": 443,
              "uuid": "11111111-1111-1111-1111-111111111111"
            },
            { "type": "direct", "tag": "direct" }
          ],
          "route": { "final": "proxy" }
        }
        """.trimIndent(),
    ).toString()

    private fun buildDocx(documentXml: String, relsXml: String? = null): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("word/document.xml"))
            zip.write(documentXml.toByteArray(StandardCharsets.UTF_8))
            zip.closeEntry()
            if (relsXml != null) {
                zip.putNextEntry(ZipEntry("word/_rels/document.xml.rels"))
                zip.write(relsXml.toByteArray(StandardCharsets.UTF_8))
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    @Test
    fun extractsRoomFromYandexDocxWithSplitRuns() {
        val docx = buildDocx(
            """
            <?xml version="1.0" encoding="UTF-8"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body>
                <w:p><w:r><w:t>Комната для подключения:</w:t></w:r></w:p>
                <w:p>
                  <w:r><w:t>https://my.mts-link.ru/j/</w:t></w:r>
                  <w:r><w:t>198196543/30776853270?ice=udp</w:t></w:r>
                </w:p>
              </w:body>
            </w:document>
            """.trimIndent(),
        )
        assertEquals(
            "https://my.mts-link.ru/j/198196543/30776853270?ice=udp",
            OlcrtcDocumentClient.extractRoom(docx),
        )
    }

    @Test
    fun extractsRoomFromDocxHyperlinkRelationship() {
        val docx = buildDocx(
            documentXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"
                        xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <w:body>
                <w:p>
                  <w:hyperlink r:id="rId7"><w:r><w:t>Открыть комнату</w:t></w:r></w:hyperlink>
                </w:p>
              </w:body>
            </w:document>
            """.trimIndent(),
            relsXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId7"
                Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/hyperlink"
                Target="https://my.mts-link.ru/j/999/888?ice=udp"
                TargetMode="External"/>
            </Relationships>
            """.trimIndent(),
        )
        assertEquals(
            "https://my.mts-link.ru/j/999/888?ice=udp",
            OlcrtcDocumentClient.extractRoom(docx),
        )
    }

    @Test
    fun extractsRoomFromPlainTextDocument() {
        val bytes = "\uFEFF\n  https://meet.example.org/room-42  \n".toByteArray(StandardCharsets.UTF_8)
        assertEquals("https://meet.example.org/room-42", OlcrtcDocumentClient.extractRoom(bytes))
    }

    @Test
    fun applyRoomUpdatesOnlyOlcrtcConfigsAndRejectsOtherProtocols() {
        val updated = OlcrtcDocumentClient.applyRoomIfOlcrtc(
            olcrtcConfig("https://old.example.org/room"),
            "https://my.mts-link.ru/j/198196543/30776853270?ice=udp",
        )
        val outbound = JSONObject(updated!!).getJSONArray("outbounds").getJSONObject(0)
        assertEquals("https://my.mts-link.ru/j/198196543/30776853270?ice=udp", outbound.getString("room"))

        assertNull(
            OlcrtcDocumentClient.applyRoomIfOlcrtc(
                vlessConfig(),
                "https://my.mts-link.ru/j/198196543/30776853270?ice=udp",
            ),
        )
    }

    @Test
    fun fetchDataAndDocumentEnrichmentApplyOnlyToOlcrtcProfileOnSameServer() {
        val docUrl = "https://disk.yandex.ru/i/m9KmGs_wSuy5kQ"
        val payload = JSONObject().put(
            "data",
            org.json.JSONArray().put(
                JSONObject()
                    .put("server", "NL-1")
                    .put("olcrtcDocUrl", docUrl)
                    .put(
                        "configs",
                        org.json.JSONArray()
                            .put(vlessConfig())
                            .put(olcrtcConfig("https://server.example.org/old-room")),
                    ),
            ),
        ).toString()

        val parsed = ProfileConfigsUpdater.fetchData(payload)
        assertEquals(2, parsed.size)
        val vless = parsed.first { it.name == "NL-1-vless" }
        val olcrtc = parsed.first { it.name == "NL-1-olcrtc" }

        assertNull(vless.olcrtcDocUrl)
        assertEquals(docUrl, olcrtc.olcrtcDocUrl)

        val enriched = ProfileConfigsUpdater.applyOlcrtcDocumentRooms(
            parsed,
            mapOf(docUrl to "https://my.mts-link.ru/j/198196543/30776853270?ice=udp"),
        )
        val enrichedVless = enriched.first { it.name == "NL-1-vless" }
        val enrichedOlcrtc = enriched.first { it.name == "NL-1-olcrtc" }

        assertEquals(vless.content, enrichedVless.content)
        val updatedRoom = JSONObject(enrichedOlcrtc.content)
            .getJSONArray("outbounds")
            .getJSONObject(0)
            .getString("room")
        assertEquals("https://my.mts-link.ru/j/198196543/30776853270?ice=udp", updatedRoom)
    }

    @Test
    fun appendsIceUdpAutomaticallyOnlyForMtslinkWhenMissing() {
        assertEquals(
            "https://my.mts-link.ru/j/198196543/30776853270?ice=udp",
            OlcrtcDocumentClient.normalizeRoomForProvider("https://my.mts-link.ru/j/198196543/30776853270", "mtslink"),
        )
        assertEquals(
            "https://my.mts-link.ru/j/198196543/30776853270?x=1&ice=udp",
            OlcrtcDocumentClient.normalizeRoomForProvider("https://my.mts-link.ru/j/198196543/30776853270?x=1", "MTSLINK"),
        )
        assertEquals(
            "https://my.mts-link.ru/j/198196543/30776853270?ice=tcp",
            OlcrtcDocumentClient.normalizeRoomForProvider("https://my.mts-link.ru/j/198196543/30776853270?ice=tcp", "mtslink"),
        )
        assertEquals(
            "https://my.mts-link.ru/j/198196543/30776853270?ice=both",
            OlcrtcDocumentClient.normalizeRoomForProvider("https://my.mts-link.ru/j/198196543/30776853270?ice=both", "mtslink"),
        )
        assertEquals(
            "https://my.mts-link.ru/j/198196543/30776853270?x=1&ice=udp",
            OlcrtcDocumentClient.normalizeRoomForProvider("https://my.mts-link.ru/j/198196543/30776853270?x=1&ice=udp", "mtslink"),
        )
        assertEquals(
            "https://meet.example.org/room-42",
            OlcrtcDocumentClient.normalizeRoomForProvider("https://meet.example.org/room-42", "jitsi"),
        )

        val updatedMts = OlcrtcDocumentClient.applyRoomIfOlcrtc(
            olcrtcConfig(room = null, provider = "mtslink"),
            "https://my.mts-link.ru/j/198196543/30776853270",
        )!!
        assertEquals(
            "https://my.mts-link.ru/j/198196543/30776853270?ice=udp",
            JSONObject(updatedMts).getJSONArray("outbounds").getJSONObject(0).getString("room"),
        )

        val updatedJitsi = OlcrtcDocumentClient.applyRoomIfOlcrtc(
            olcrtcConfig(room = null, provider = "jitsi"),
            "https://meet.example.org/room-42",
        )!!
        assertEquals(
            "https://meet.example.org/room-42",
            JSONObject(updatedJitsi).getJSONArray("outbounds").getJSONObject(0).getString("room"),
        )
    }

    @Test
    fun preservesCachedRoomWhenServerHidesRoomAndDocFetchFailed() {
        val incomingWithoutRoom = olcrtcConfig(room = null, provider = "mtslink")
        val existingWithRoom = olcrtcConfig(room = "https://my.mts-link.ru/j/198196543/30776853270", provider = "mtslink")
        val preserved = OlcrtcDocumentClient.preserveRoomIfMissing(incomingWithoutRoom, existingWithRoom)
        assertEquals(
            "https://my.mts-link.ru/j/198196543/30776853270?ice=udp",
            JSONObject(preserved).getJSONArray("outbounds").getJSONObject(0).getString("room"),
        )
    }
}
