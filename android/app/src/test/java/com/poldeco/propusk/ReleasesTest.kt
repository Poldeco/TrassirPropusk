package com.poldeco.propusk

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.IOException

class ReleasesTest {
    private val srv = MockWebServer()
    private val rel by lazy { Releases(srv.url("/r").toString()) }
    private val file = File.createTempFile("upd", ".apk")
    @After fun end() { srv.shutdown(); file.delete() }

    @Test fun `сравнение версий по числам`() {
        assertTrue(newer("1.10.0", "1.9.9")); assertTrue(newer("2.0", "1.9.9")); assertTrue(newer("1.6.1", "1.6"))
        assertFalse(newer("1.6.0", "1.6.0")); assertFalse(newer("1.6", "1.6.0")); assertFalse(newer("1.5.9", "1.6.0"))
    }
    @Test fun `последняя версия берётся из адреса перехода`() {
        srv.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "https://github.com/Poldeco/TrassirPropusk/releases/tag/v1.7.2"))
        assertEquals("1.7.2", rel.latest()); assertEquals("/r/latest", srv.takeRequest().path)
    }
    @Test fun `непонятный ответ не считается обновлением`() {
        srv.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "https://evil.example/releases/tag/v9.9.9/../x")); assertNull(rel.latest())
        srv.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "https://github.com/login")); assertNull(rel.latest())
        srv.enqueue(MockResponse().setResponseCode(404)); assertNull(rel.latest())
    }
    @Test fun `файл скачивается целиком и с ходом загрузки`() {
        val seen = mutableListOf<Int>()
        srv.enqueue(MockResponse().setBody("x".repeat(300_000)))
        rel.download("1.7.2", file) { seen += it }
        assertEquals(300_000L, file.length()); assertEquals(100, seen.last()); assertEquals("/r/download/v1.7.2/ZakazPropuskov.apk", srv.takeRequest().path)
    }
    @Test fun `оборванная загрузка и ошибка не дают файла`() {
        srv.enqueue(MockResponse().setBody("x".repeat(300_000)).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))
        assertThrows(IOException::class.java) { rel.download("1.7.2", file) {} }; assertFalse(file.exists())
        srv.enqueue(MockResponse().setResponseCode(404))
        assertThrows(IOException::class.java) { rel.download("1.7.2", file) {} }; assertFalse(file.exists())
    }
}
