package com.poldeco.propusk

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** badLogin: повторять вход без нового пароля нельзя, иначе облако заблокирует учётную запись. */
class TrassirException(message: String, val badLogin: Boolean = false) : Exception(message)

/** СКУД TRASSIR через веб-доступ облака. Порядок запросов описан в docs/protocol.md. */
class TrassirClient(private val login: String, private val password: String, private val entry: HttpUrl = ENTRY,
                    private val http: OkHttpClient = HTTP,
                    private val pause: Long = 1000, private val log: (String) -> Unit = {}) {
    private class Session(val root: HttpUrl, val sid: String) { var templates: Any = "" }
    private class Reply(val code: Int, val text: String)

    @Volatile private var session: Session? = null
    @Volatile private var known = emptySet<String>() // заявки, которые уже видели
    @Volatile var serverName = ""; private set

    fun templates(): List<Template> = parseTemplates(read(TEMPLATES, JSONObject()) as? JSONArray ?: throw unexpected())

    fun visits(): List<Visit> = (read("visitor-requests-list", JSONObject().put("timeout_s", 20)) as? JSONObject ?: throw unexpected())
        .getJSONArray("updated_items").objects().map(::parseVisit).sortedByDescending { it.createdMs }.also { l -> known = l.mapTo(HashSet()) { it.guid } }

    fun add(d: Draft, t: Template): Visit {
        val json = draftJson(d, t)
        val started = System.currentTimeMillis()
        val before = known
        val want = parseVisit(JSONObject(json.toString()).put("guid", ""))
        for (attempt in 1..TRIES) {
            val r = write("visitor-request-add", json)
            r.visitor?.let { v -> return parseVisit(v).also { known = known + it.guid } }
            // Ответ непонятен: смотрим, появилась ли заявка на самом деле. 10 минут запаса на разницу часов.
            Thread.sleep(pause * attempt)
            val list = try { visits() } catch (_: Exception) { null }
                ?: throw TrassirException("Связь прервалась, неизвестно, создана ли заявка. Обновите список и проверьте. Причина: ${r.reason}.")
            list.firstOrNull { it.guid !in before && it.name == want.name && it.comment == want.comment && it.plates == want.plates &&
                it.templateId == want.templateId && it.createdMs > started - 600_000 }?.let { return it }
            // Код 500 бывает временным. Повтор безопасен: сервер сам сообщил об отказе, и в списке заявки нет.
            // При обрыве связи и кодах шлюза не повторяем: запрос мог ещё выполняться.
            if (!r.refused || attempt == TRIES) throw TrassirException("Заявка не создана: в списке её нет. Причина: ${r.reason}.")
            session = null
        }
        error("недостижимо")
    }

    fun remove(v: Visit) {
        for (attempt in 1..TRIES) {
            val r = write("visitor-request-remove", JSONObject(v.raw))
            if (r.visitor != null) return
            Thread.sleep(pause * attempt)
            val list = try { visits() } catch (_: Exception) { null }
                ?: throw TrassirException("Связь прервалась, неизвестно, удалена ли заявка. Обновите список и проверьте. Причина: ${r.reason}.")
            if (list.none { it.guid == v.guid }) return
            if (!r.refused || attempt == TRIES) throw TrassirException("Заявка не удалена. Причина: ${r.reason}.")
        }
    }

    private class Written(val visitor: JSONObject?, val reason: String, val refused: Boolean = false)

    private fun write(method: String, visitor: JSONObject): Written {
        val body = JSONObject().put("visitors", JSONArray().put(visitor)).put("language", "ru")
        val r = try {
            // Повтор только при отвергнутой сессии: тогда сервер точно ничего не выполнял.
            // В остальных случаях заявка могла пройти, и повтор создал бы вторую.
            pacs(live(), method, body).let { if (expired(it)) pacs(connect(), method, body) else it }
        } catch (_: IOException) { return Written(null, "нет ответа от сервера") }
        if (r.code != 200) return Written(null, "сервер ответил кодом ${r.code}", r.code == 500)
        val o = json(r) as? JSONObject ?: return Written(null, "ответ сервера не распознан")
        text(o, "error_message")?.let { throw TrassirException(it) }
        if (o.optInt("error_code") == 11) throw TrassirException("Сервер СКУД работает в демонстрационном режиме и больше не принимает заявки")
        text(o, "error_code")?.let { return Written(null, "сервер сообщил «$it»") }
        return Written(o.optJSONArray("visitors")?.optJSONObject(0)?.takeIf { it.optString("guid").isNotEmpty() }, "сервер вернул пустой ответ")
    }

    private fun text(o: JSONObject, name: String) = if (o.isNull(name)) null else o.optString(name).ifEmpty { null }

    /** Об истёкшей сессии сервер сообщает с кодом 200: {"error_code":"no session","success":0}. Устаревший адрес даёт 403. */
    private fun expired(r: Reply) = r.code == 403 || r.code == 200 && (json(r) as? JSONObject)
        ?.let { it.optString("error_code") == "no session" || it.optBoolean("login_required") } == true

    /** Соединение через облако после простоя устаревает, и первый запрос получает код 500.
     *  Перед записью проверяем его лёгким чтением, чтобы под отказ не попала сама заявка. */
    private fun live(): Session {
        val s = session ?: return connect()
        val r = try { pacs(s, TEMPLATES, JSONObject()) } catch (_: IOException) { null }
        return if (r?.code == 200 && !expired(r)) s else connect()
    }

    private fun read(method: String, body: JSONObject): Any {
        session?.let { s ->
            val r = try { pacs(s, method, body) } catch (_: IOException) { null }
            if (r?.code == 200 && !expired(r)) return json(r)
        }
        val fresh = connect()
        if (method == TEMPLATES) return fresh.templates // уже получены при входе, второй раз не спрашиваем
        var r = pacs(fresh, method, body)
        if (r.code == 500) { Thread.sleep(pause); r = pacs(connect(), method, body) }
        if (expired(r)) throw TrassirException("У этой учётной записи нет доступа к заявкам на пропуск")
        if (r.code != 200) throw TrassirException("Сервер СКУД не ответил (код ${r.code}). Попробуйте позже.")
        return json(r)
    }

    private fun pacs(s: Session, method: String, body: JSONObject) =
        call(s.root.newBuilder().addPathSegments("s/pacs/$method").build(), body.toString().toRequestBody(JSON), s.sid)

    /** Вход: свой узел облака, узлы владельцев расшаренных серверов, затем сам сервер. */
    @Synchronized private fun connect(): Session {
        session = null
        val home = obj(call(entry.path("home-find"), jsonBody(JSONObject().put("user", login))))
            .optJSONArray("homes")?.optJSONObject(0) ?: throw TrassirException("Учётная запись не найдена. Проверьте логин.", true)
        val own = node(home.getString("node"))
        val me = obj(call(own.path("weblogin"), form("login" to login, "password" to password)))
        if (me.optBoolean("need_captcha")) throw TrassirException("Облако TRASSIR просит подтвердить вход. Войдите один раз на ru.cloud.trassir.com в браузере и повторите.", true)
        if (me.optInt("two_fa_required") == 1) throw TrassirException("В учётной записи включён вход с кодом подтверждения. Программа его не поддерживает.", true)
        if (me.optInt("success") != 1 || me.optString("sid").isEmpty()) throw TrassirException("Неверный логин или пароль", true)

        val nodes = mutableListOf<Pair<HttpUrl, String>>()
        val shares = me.optJSONObject("shares_shortcut")
        shares?.optJSONArray("shares")?.objects()?.forEach { s ->
            val url = node(s.getString("home_node"))
            val r = obj(call(url.path("weblogin"), form("recaptcha" to "", "client" to "Mobile Trassir Client for Android",
                "guest_key" to (shares.optJSONObject("guest_key") ?: JSONObject()).toString(), "oauth_key" to "",
                "login" to s.getString("owner"), "password" to "")))
            r.optString("sid").takeIf { it.isNotEmpty() }?.let { nodes += url to it }
        }
        nodes += own to me.getString("sid")

        var found = false
        for ((url, sid) in nodes) for (d in devices(url, sid)) {
            found = true
            val s = try { open(url, sid, d.getString("device_guid")) } catch (_: IOException) { null } ?: continue
            // Серверов может быть несколько, нужен тот, где этой записи доступны заявки
            val check = { pacs(s, TEMPLATES, JSONObject()) }
            val r = try { check().let { if (it.code == 500) { Thread.sleep(pause); check() } else it } } catch (_: IOException) { continue }
            if (r.code != 200 || json(r) !is JSONArray) continue
            serverName = d.optString("device_name")
            s.templates = json(r)
            session = s
            return s
        }
        throw TrassirException(if (found) "Сервер СКУД сейчас недоступен или у вас нет прав на заявки" else "В учётной записи нет ни одного сервера TRASSIR")
    }

    private fun devices(url: HttpUrl, sid: String): List<JSONObject> {
        val q = JSONObject().put("category", "devices").put("fields", JSONArray(listOf("device_name", "device_id", "device_guid", "device_type")))
        return obj(call(url.path("get/", "sid" to sid), jsonBody(q))).optJSONArray("records_selected")?.objects().orEmpty()
            .filter { it.optString("device_type") == "Trassir" }
    }

    private fun open(url: HttpUrl, sid: String, guid: String): Session? {
        var at = url
        var a = json(call(url.path("want-backend", "trassir_guid" to guid, "sid" to sid))) as? JSONObject ?: return null
        val pass = a.optJSONObject("present_this_to_authorize")
        if (pass != null && a.optString("redirect").isNotEmpty()) {
            at = node(a.getString("redirect"))
            a = json(call(at.path("want-backend"), jsonBody(pass))) as? JSONObject ?: return null
        }
        val key = a.optString("XXXYYY").ifEmpty { return null }
        val root = at.path("t/$key")
        fun signIn() = call(root.newBuilder().addPathSegment("login").build(), form("password" to "CLOUDPLAINSID $sid", "username" to login))
        var reply = signIn()
        if (reply.code == 500) { Thread.sleep(pause); reply = signIn() } // сервер временами отвечает так и на верный вход
        val r = json(reply) as? JSONObject
        return r?.optString("sid")?.takeIf { it.isNotEmpty() }?.let { Session(root, it) }
    }

    /** Пароль и сессии уходят только на узлы TRASSIR и только по HTTPS. */
    private fun node(host: String): HttpUrl {
        if (entry != ENTRY) return entry
        val url = "https://${host.substringAfter("://").trim('/')}/".toHttpUrl()
        if (!url.host.endsWith(".trassir.com")) throw TrassirException("Облако указало неизвестный адрес, вход остановлен")
        return url
    }

    private fun call(url: HttpUrl, body: RequestBody? = null, cookie: String? = null): Reply {
        val b = Request.Builder().url(url)
        body?.let { b.post(it) }
        cookie?.let { b.header("Cookie", "sid=$it") }
        // В журнал идут только имя запроса и код; текст ответа лишь при ошибке. Адрес содержит ключ сессии, его не пишем.
        val name = url.pathSegments.last { it.isNotEmpty() }
        val t0 = System.nanoTime()
        fun note(s: String) = log("$name: $s, ${(System.nanoTime() - t0) / 1_000_000} мс")
        return try {
            http.newCall(b.build()).execute().use { Reply(it.code, it.body!!.string()) }
                .also { r -> note("код ${r.code}" + if (r.code != 200 || r.text.contains("\"error_")) " " + r.text.replace(Regex("\\s+"), " ").take(300) else "") }
        } catch (e: IOException) { note("нет ответа (${e.javaClass.simpleName})"); throw e }
    }

    private fun json(r: Reply): Any = try { JSONTokener(r.text).nextValue() } catch (_: JSONException) { "" }
    private fun obj(r: Reply) = json(r) as? JSONObject ?: throw TrassirException("Облако TRASSIR не ответило (код ${r.code}). Попробуйте позже.")
    private fun unexpected() = TrassirException("Сервер ответил в неизвестном виде. Возможно, TRASSIR обновили, программе нужна доработка.")
    private fun jsonBody(o: JSONObject) = o.toString().toRequestBody(JSON)

    /** Пробел обязательно %20: «+» сервер TRASSIR не понимает и отвечает «неверный пароль». */
    private fun form(vararg p: Pair<String, String>) =
        p.joinToString("&") { (k, v) -> k + "=" + URLEncoder.encode(v, "UTF-8").replace("+", "%20") }.toRequestBody(FORM)

    private fun HttpUrl.path(p: String, vararg q: Pair<String, String>) =
        newBuilder().encodedPath("/$p").apply { q.forEach { (k, v) -> addQueryParameter(k, v) } }.build()

    companion object {
        private const val TRIES = 3
        private const val TEMPLATES = "available-visitor-templates"
        val ENTRY = "https://ru.cloud.trassir.com/".toHttpUrl()
        private val JSON = "application/json;charset=utf-8".toMediaType()
        private val FORM = "application/x-www-form-urlencoded".toMediaType()
        // Без автоповтора: иначе создание заявки при обрыве могло бы уйти дважды
        val HTTP: OkHttpClient = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false).build()
    }
}
