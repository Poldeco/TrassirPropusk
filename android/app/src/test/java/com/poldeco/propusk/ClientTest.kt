package com.poldeco.propusk

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.Collections
import java.util.concurrent.TimeUnit

/** Имитатор облака и сервера: форматы ответов сняты с настоящего сервера. */
class ClientTest {
    private val srv = MockWebServer()
    private val seen: MutableList<Pair<String, String>> = Collections.synchronizedList(mutableListOf())
    private val visits = linkedMapOf<String, JSONObject>()
    private var logins = 0
    @Volatile private var valid = ""
    private var addMode = ""
    private var expiry = 200
    private val broken = HashMap<String, Int>() // сколько раз запрос ответит кодом 500
    private val journal: MutableList<String> = Collections.synchronizedList(mutableListOf())

    @Before fun up() {
        srv.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl!!.encodedPath
                val body = request.body.readUtf8()
                seen += path to body
                val name = path.trimEnd('/').substringAfterLast('/')
                broken[name]?.takeIf { it > 0 }?.let { broken[name] = it - 1; return MockResponse().setResponseCode(500).setBody("<h1>500 Internal Server Error</h1>") }
                fun ok(s: String) = MockResponse().setBody(s)
                return when (path) {
                    "/home-find" -> ok(if ("u@x" in body) """{"success":1,"homes":[{"node":"n"}]}""" else """{"success":0}""")
                    "/weblogin" -> when {
                        "login=owner" in body && "guest_key=%7B" in body -> ok("""{"success":1,"sid":"G"}""")
                        "password=p%20%2B1" in body -> ok("""{"success":1,"sid":"O","shares_shortcut":{"guest_key":{"d":"1","r":"2"},"shares":[{"home_node":"n","owner":"owner"}]}}""")
                        else -> ok("""{"success":0,"need_captcha":false,"description":"bad"}""")
                    }
                    "/get/" -> ok("""{"records_selected":[{"device_type":"Camera","device_guid":"C","device_name":"cam"},{"device_type":"Trassir","device_guid":"D","device_name":"KPP"}]}""")
                    "/want-backend" -> ok(if (request.method == "GET") """{"redirect":"n2","present_this_to_authorize":{"d":"1","r":"2"},"server":"D"}""" else """{"XXXYYY":"tok","server":"D"}""")
                    "/t/tok/login" -> if ("password=CLOUDPLAINSID%20G&username=u%40x" in body) { valid = "S${++logins}"; ok("{\n\"sid\":\"$valid\",\n\"success\" : 1\n}\n") } else ok("""{"success":0,"error_code":"invalid username or password"}""")
                    else -> pacs(path, body, request.getHeader("Cookie"))
                }
            }
        }
        srv.start()
    }

    private fun pacs(path: String, body: String, cookie: String?): MockResponse {
        if (cookie != "sid=$valid") return if (expiry == 403) MockResponse().setResponseCode(403).setBody("<html>403 Forbidden</html>")
            else MockResponse().setBody("""{"error_code":"no session","help":"Use login","success":0}""") // так отвечает настоящий сервер
        return when (path.substringAfter("/t/tok/s/pacs/")) {
            "available-visitor-templates" -> MockResponse().setBody("""[{"id":5,"name":"Авто","allowed_ids":{"plate":{"exp_details":{"minutes":60}}}}]""")
            "visitor-requests-list" -> MockResponse().setBody(JSONObject().put("updated_items", visits.values.toList()).toString())
            "visitor-request-add" -> when (addMode) {
                "error" -> MockResponse().setBody("""{"error_code":2,"error_message":"Номер уже занят"}""")
                "drop" -> MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
                "empty" -> MockResponse().setBody("""{"visitors": []}""")
                "lost" -> { store(body); MockResponse().setResponseCode(502) }
                "stored500" -> { store(body); MockResponse().setResponseCode(500) }
                "502" -> MockResponse().setResponseCode(502)
                else -> MockResponse().setBody(JSONObject().put("visitors", listOf(store(body))).toString())
            }
            "visitor-request-remove" -> { val v = JSONObject(body).getJSONArray("visitors").getJSONObject(0); visits.remove(v.getString("guid")); MockResponse().setBody(JSONObject().put("visitors", listOf(v)).toString()) }
            else -> MockResponse().setResponseCode(404)
        }
    }

    private fun store(body: String): JSONObject {
        val v = JSONObject(body).getJSONArray("visitors").getJSONObject(0).put("guid", "g${visits.size + 1}").put("created_ts", System.currentTimeMillis() / 1000)
        v.getJSONObject("pacs").put("visitor_request_status", "VRS_ISSUED"); visits[v.getString("guid")] = v
        return v
    }

    @After fun down() = srv.shutdown()

    private fun client(p: String = "p +1", l: String = "u@x") = TrassirClient(l, p, srv.url("/"),
        OkHttpClient.Builder().readTimeout(3, TimeUnit.SECONDS).retryOnConnectionFailure(false).build(), 0) { journal += it }
    private fun count(s: String) = seen.count { it.first.endsWith(s) }
    private fun fails(f: () -> Unit): TrassirException = try { f(); throw AssertionError("ошибки не было") } catch (e: TrassirException) { e }
    private val draft = Draft(5, " Пётр ", "а123 вс-77", "документы")

    @Test fun fullCycle() {
        val c = client(); val t = c.templates().single()
        assertEquals(Template(5, "Авто", true, true), t); assertEquals("KPP", c.serverName)
        val v = c.add(draft, t)
        assertEquals("Пётр", v.name); assertEquals(listOf("А123ВС77"), v.plates); assertEquals(Status.ISSUED, v.status)
        assertEquals(listOf(v.guid), c.visits().map { it.guid })
        c.remove(v); assertTrue(c.visits().isEmpty())
        assertEquals(1, logins)
    }

    @Test fun wrongPasswordStopsAtOnce() { assertTrue(fails { client("x").templates() }.badLogin); assertEquals(1, count("/weblogin")) }
    @Test fun unknownLogin() { assertTrue(fails { client(l = "zz").templates() }.badLogin); assertEquals(0, count("/weblogin")) }

    @Test fun expiredSessionIsRenewed() {
        for (code in listOf(200, 403)) {
            expiry = code; visits.clear(); logins = 0
            val c = client(); val t = c.templates().single()
            valid = "other"; assertTrue(c.visits().isEmpty()); assertEquals(2, logins)
            valid = "other"; assertEquals("Пётр", c.add(draft, t).name); assertEquals(3, logins); assertEquals(1, visits.size)
            valid = "other"; c.remove(c.visits().single()); assertTrue(visits.isEmpty())
        }
    }

    @Test fun addIsNeverRepeatedWhenUnsure() {
        val c = client(); val t = c.templates().single()
        for ((m, why) in listOf("drop" to "нет ответа", "502" to "502", "empty" to "пустой")) {
            seen.clear(); addMode = m
            val e = fails { c.add(draft, t) }.message!!
            assertTrue(e, e.contains("не создана") && e.contains(why)); assertEquals(m, 1, count("visitor-request-add"))
        }
    }

    @Test fun temporary500IsRepeatedOnlyWhenRequestIsAbsent() {
        val c = client(); val t = c.templates().single(); broken["visitor-request-add"] = 2
        assertEquals("Пётр", c.add(draft, t).name); assertEquals(3, count("visitor-request-add")); assertEquals(1, visits.size); assertEquals(3, logins)
    }

    @Test fun permanent500StopsAfterThreeTries() {
        val c = client(); val t = c.templates().single(); broken["visitor-request-add"] = 99
        val e = fails { c.add(draft, t) }.message!!
        assertTrue(e, "не создана" in e && "500" in e); assertEquals(3, count("visitor-request-add")); assertTrue(visits.isEmpty())
    }

    @Test fun createdDespite500IsNotRepeated() {
        val c = client(); val t = c.templates().single(); addMode = "stored500"
        assertEquals("g1", c.add(draft, t).guid); assertEquals(1, count("visitor-request-add"))
    }

    @Test fun oldSameRequestIsNotTakenForNew() {
        val c = client(); val t = c.templates().single(); c.add(draft, t); addMode = "502"
        assertTrue("не создана" in fails { c.add(draft, t) }.message!!)
    }

    @Test fun temporary500OnLoginAndReading() {
        broken["login"] = 1; broken["available-visitor-templates"] = 1
        val c = client(); assertEquals(1, c.templates().size)
        broken["visitor-requests-list"] = 2; assertTrue(c.visits().isEmpty())
    }

    @Test fun openingMakesNoExtraRequests() {
        val c = client(); c.templates(); c.visits()
        assertEquals(listOf("login", "available-visitor-templates", "visitor-requests-list"), seen.map { it.first }.filter { it.startsWith("/t/") }.map { it.substringAfterLast('/') })
    }

    @Test fun staleConnectionIsRenewedBeforeWriting() {
        val c = client(); val t = c.templates().single()
        broken["available-visitor-templates"] = 1; val v = c.add(draft, t)
        assertEquals(1, count("visitor-request-add")); assertEquals(2, logins)
        broken["available-visitor-templates"] = 1; c.remove(v)
        assertEquals(1, count("visitor-request-remove")); assertEquals(3, logins); assertTrue(visits.isEmpty())
    }

    @Test fun removeIsRepeatedAfter500() {
        val c = client(); val v = c.add(draft, c.templates().single()); broken["visitor-request-remove"] = 1
        c.remove(v); assertTrue(visits.isEmpty()); assertEquals(2, count("visitor-request-remove"))
        c.add(draft, c.templates().single()); broken["visitor-request-remove"] = 99
        assertTrue("не удалена" in fails { c.remove(c.visits().single()) }.message!!)
    }

    @Test fun journalHasNoSecrets() {
        val c = client(); val t = c.templates().single(); broken["visitor-request-add"] = 1; c.add(draft, t)
        val all = journal.joinToString("\n")
        assertTrue(all, "visitor-request-add: код 500 <h1>500" in all)
        for (s in listOf("+1", "u@x", "tok", "sid", "Пётр")) assertFalse(s, s in all)
    }

    @Test fun createdButReplyLostIsFoundInList() {
        val c = client(); val t = c.templates().single(); addMode = "lost"
        assertEquals("g1", c.add(draft, t).guid); assertEquals(1, count("visitor-request-add"))
    }

    @Test fun serverErrorIsShown() { val c = client(); val t = c.templates().single(); addMode = "error"; assertEquals("Номер уже занят", fails { c.add(draft, t) }.message) }
    @Test fun doorsAreNeverTouched() { fullCycle(); assertFalse(seen.any { "access-point" in it.first }) }
}
