package com.poldeco.propusk

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.File
import java.io.IOException

sealed interface Screen {
    data object Login : Screen
    data object List : Screen
    data object New : Screen
    data object Settings : Screen
    data class Card(val guid: String) : Screen
}

data class UiState(val screen: Screen = Screen.Login, val busy: Boolean = false, val error: String? = null, val server: String = "",
                   val login: String = "", val templates: List<Template> = emptyList(), val visits: List<Visit> = emptyList(),
                   val loaded: Boolean = false, val draft: Draft = Draft(), val message: String? = null, val name: String = "", val askName: Boolean = false, val splash: Photo? = null)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val store = Store(app)
    /** Ответы сервера видны только в отладочной сборке, в системном журнале. */
    private val log: (String) -> Unit = if (BuildConfig.DEBUG) { s -> Log.d("propusk", s) } else { _ -> }
    val updater = Updater(app, viewModelScope)
    private var client: TrassirClient? = null
    private var refreshed = 0L
    private var entry = TrassirClient.ENTRY
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state

    init {
        File(app.filesDir, "journal.txt").delete() // остался от версий 1.1.1–1.3.0
        _state.update { it.copy(name = store.visitorName, splash = Photo.now(store.nextLaunch())) }
        if (!store.signedOut) store.load()?.let { (l, p) ->
            client = TrassirClient(l, p, entry, log = log)
            _state.update { it.copy(screen = Screen.List, login = l) }
            refresh()
            askName()
        }
    }

    /** Обновление ставим только когда не пропадёт начатая заявка или вход. */
    fun left() = _state.value.let { updater.left(free = !it.busy && it.screen != Screen.New && it.screen != Screen.Login) }

    fun closeSplash() = _state.update { it.copy(splash = null) }
    fun saved(): Pair<String, String>? = store.load()

    /** Пока имя не задано, просим его при каждом открытии программы. */
    fun askName() = _state.update { it.copy(askName = it.name.isEmpty() && it.screen == Screen.List) }
    fun closeName() = _state.update { it.copy(askName = false) }
    fun saveName(name: String) {
        val n = name.trim()
        if (n.isEmpty()) return
        store.visitorName = n
        _state.update { it.copy(name = n, askName = false, message = "Имя сохранено") }
    }

    /** Возврат в программу: обновляем только заявки и не чаще раза в 30 секунд. */
    fun resumed() {
        askName()
        val c = client ?: return
        if (_state.value.screen != Screen.List || System.currentTimeMillis() - refreshed < 30_000) return
        run({ c.visits() }) { v -> refreshed = System.currentTimeMillis(); _state.update { it.copy(visits = v) } }
    }

    fun signIn(login: String, password: String) {
        val l = login.trim()
        if (l.isEmpty() || password.isEmpty()) { _state.update { it.copy(error = "Введите логин и пароль") }; return }
        val c = TrassirClient(l, password, entry, log = log)
        run({ c.templates() to c.visits() }) { (t, v) ->
            store.save(l, password)
            client = c
            _state.update { it.copy(screen = Screen.List, login = l, templates = t, visits = v, loaded = true, server = c.serverName) }
            refreshed = System.currentTimeMillis()
            askName()
        }
    }

    fun refresh() {
        val c = client ?: return
        run({ c.templates() to c.visits() }) { (t, v) -> refreshed = System.currentTimeMillis(); _state.update { it.copy(templates = t, visits = v, loaded = true, server = c.serverName) } }
    }

    fun startNew() = _state.update { it.copy(screen = Screen.New, error = null, draft = newDraft(it.templates, it.name)) }
    fun openSettings() = _state.update { it.copy(screen = Screen.Settings, error = null) }
    fun saveSettings(name: String) {
        store.visitorName = name.trim()
        _state.update { it.copy(screen = Screen.List, name = name.trim(), message = "Настройки сохранены") }
    }
    fun edit(d: Draft) = _state.update { it.copy(draft = d, error = null) }

    fun send() {
        val c = client ?: return
        val s = _state.value
        val t = s.templates.firstOrNull { it.id == s.draft.templateId }
        check(s.draft, t)?.let { e -> _state.update { it.copy(error = e) }; return }
        run({ c.add(s.draft, t!!) }) { v ->
            _state.update { it.copy(screen = Screen.List, draft = Draft(), visits = listOf(v) + it.visits.filter { o -> o.guid != v.guid }, message = "Заявка отправлена") }
        }
    }

    fun remove(v: Visit) {
        val c = client ?: return
        run({ c.remove(v) }) { _state.update { it.copy(screen = Screen.List, visits = it.visits.filter { o -> o.guid != v.guid }, message = "Заявка удалена") } }
    }

    fun open(guid: String) = _state.update { it.copy(screen = Screen.Card(guid), error = null) }
    fun back() { if (!_state.value.busy) _state.update { it.copy(screen = Screen.List, error = null) } }
    fun messageShown() = _state.update { it.copy(message = null) }

    fun signOut() {
        store.signedOut = true
        client = null
        _state.update { UiState(name = it.name) }
    }

    fun forget() = store.forget()

    private fun <T> run(work: () -> T, done: (T) -> Unit) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                done(withContext(Dispatchers.IO) { work() })
            } catch (e: TrassirException) {
                // Пароль сменили: просим новый, а не стучимся со старым
                if (e.badLogin) store.signedOut = true
                _state.update { it.copy(error = e.message, screen = if (e.badLogin) Screen.Login else it.screen) }
            } catch (_: IOException) {
                _state.update { it.copy(error = "Нет связи с облаком TRASSIR. Проверьте интернет.") }
            } catch (_: Exception) {
                _state.update { it.copy(error = "Не удалось разобрать ответ сервера") }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    /** Только в отладочной сборке: учебный сервер demo/fake_server.py вместо облака. */
    fun demoServer(url: String) { entry = url.toHttpUrl() }

    /** Только для снимков экрана в отладочной сборке: вымышленные данные, сеть не используется. */
    fun demo(screen: String, photo: String? = null) {
        client = null
        val t = Template(1, "Гость на автомобиле", true, true)
        fun v(i: Int, n: String, p: String, s: Status, c: String) = Visit("$i", n, c, listOf(p), s, 1, "Иванов И.", System.currentTimeMillis() - i * 5_400_000L, "{}")
        val list = listOf(v(1, "Петров Пётр", "А123ВС77", Status.ISSUED, "Доставка документов"), v(2, "Курьер", "К456МН50", Status.APPROVED, ""), v(3, "Сидорова Анна", "Т789ОР99", Status.REJECTED, "Собеседование"))
        _state.value = UiState(when (screen) { "login" -> Screen.Login; "new" -> Screen.New; "settings" -> Screen.Settings; "card" -> Screen.Card("1"); else -> Screen.List },
            server = "Проходная", login = "demo", templates = listOf(t), visits = list, loaded = true, draft = Draft(1),
            splash = photo?.let { Photo.valueOf(it) }, askName = screen == "name")
    }
}
