package com.poldeco.propusk

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.IntentCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

enum class Stage { None, Checking, Latest, Available, Loading, Ready, Installing, Failed }
/** ask: пора показать окно, потому что без согласия пользователя обновление не поставить. */
data class Update(val stage: Stage = Stage.None, val version: String = "", val percent: Int = 0, val error: String = "", val ask: Boolean = false)

/**
 * Обновление программы. По безлимитной сети новая версия скачивается сама и ставится, когда из программы вышли
 * (Android 12+, если разрешена установка). В остальных случаях показываем окно «Обновить».
 * Файл с чужой подписью Android поверх программы не поставит.
 */
class Updater(private val ctx: Context, private val scope: CoroutineScope, private var releases: Releases = Releases()) {
    private val file = File(ctx.cacheDir, "update.apk")
    private val _state = MutableStateFlow(Update())
    val state: StateFlow<Update> = _state
    private var checked = 0L
    private var visible = true
    private var free = false           // вышли из программы, не бросив начатую заявку
    private var later = false           // «Позже»: до следующего запуска больше не спрашиваем
    private var wanted = false         // пользователь нажал «Обновить» и ушёл выдавать разрешение
    private var mustAsk = false        // тихая установка не удалась

    init { active = this }

    fun source(url: String) { releases = Releases(url); checked = 0; auto() }

    /** При запуске и возврате в программу, не чаще раза в 6 часов. Сбои молча пропускаем: проверим в следующий раз. */
    fun auto() {
        visible = true
        if (wanted) { wanted = false; if (allowed()) { install(); return } }
        if (_state.value.stage == Stage.Ready) { offer(); return }
        if (System.currentTimeMillis() - checked > 6 * 3600_000L) check(manual = false)
    }

    fun check(manual: Boolean) {
        if (busy()) return
        checked = System.currentTimeMillis()
        if (manual) { later = false; _state.value = Update(Stage.Checking) }
        scope.launch {
            try {
                val v = withContext(Dispatchers.IO) { releases.latest() }
                when {
                    v == null -> if (manual) fail("Не удалось проверить обновления. Попробуйте позже.")
                    !newer(v, installed().versionName.orEmpty()) -> { file.delete(); if (manual) _state.value = Update(Stage.Latest) }
                    manual || metered() -> { _state.value = Update(Stage.Available, v); offer(manual) }
                    else -> { load(v); offer(); if (!visible) left(free) }
                }
            } catch (e: IOException) {
                Log.w(TAG, "проверка обновления", e); checked = 0
                if (manual) fail("Не удалось проверить обновления. Проверьте интернет.") else _state.value = Update()
            }
        }
    }

    /** Кнопка «Обновить». */
    fun accept() {
        val s = _state.value
        if (busy() || s.version.isEmpty()) return
        scope.launch {
            try { if (!ready(s.version)) load(s.version, ask = true) } catch (e: IOException) { Log.w(TAG, "загрузка", e); fail("Не удалось скачать обновление. Проверьте интернет.", s.version); return@launch }
            _state.update { it.copy(ask = true) }
            if (allowed()) install() else {
                wanted = true
                runCatching { ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure { fail("Разрешите этой программе устанавливать приложения в настройках телефона", s.version) }
            }
        }
    }

    fun postpone() { later = true; wanted = false; _state.update { it.copy(ask = false) } }

    /** Из программы вышли. free: на экране нет незаконченной работы. */
    fun left(free: Boolean) {
        visible = false; this.free = free
        if (!free || wanted || !silent() || _state.value.stage != Stage.Ready) return
        scope.launch { delay(2000); if (!visible && _state.value.stage == Stage.Ready) install() }
    }

    private fun busy() = _state.value.stage in setOf(Stage.Checking, Stage.Loading, Stage.Installing)
    private fun allowed() = ctx.packageManager.canRequestPackageInstalls()
    private fun silent() = Build.VERSION.SDK_INT >= 31 && allowed() && !mustAsk
    private fun metered() = (ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).isActiveNetworkMetered
    private fun offer(manual: Boolean = false) { if (manual || !later && !(silent() && _state.value.stage == Stage.Ready)) _state.update { it.copy(ask = true) } }
    private fun fail(text: String, version: String = "") { _state.update { Update(Stage.Failed, version, error = text, ask = it.ask) } }

    /** Установленную версию спрашиваем у системы: константа BuildConfig может остаться от прошлой сборки. */
    private fun installed(): PackageInfo = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
    private fun code(p: PackageInfo) = if (Build.VERSION.SDK_INT >= 28) p.longVersionCode else @Suppress("DEPRECATION") p.versionCode.toLong()
    private fun ready(v: String): Boolean {
        val p = (if (file.exists()) ctx.packageManager.getPackageArchiveInfo(file.path, 0) else null) ?: return false
        return p.packageName == ctx.packageName && p.versionName == v && code(p) > code(installed())
    }

    private suspend fun load(v: String, ask: Boolean = false) = withContext(Dispatchers.IO) {
        if (!ready(v)) {
            _state.value = Update(Stage.Loading, v, ask = ask)
            releases.download(v, file) { p -> _state.update { it.copy(percent = p) } }
            if (!ready(v)) { file.delete(); throw IOException("в файле не та версия") }
        }
        _state.value = Update(Stage.Ready, v, ask = ask)
    }

    private fun install() {
        val v = _state.value.version
        _state.update { it.copy(stage = Stage.Installing) }
        scope.launch(Dispatchers.IO) {
            try {
                val installer = ctx.packageManager.packageInstaller
                installer.mySessions.forEach { s -> runCatching { installer.abandonSession(s.sessionId) } } // остались от прерванных попыток
                val id = installer.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                    setAppPackageName(ctx.packageName); setSize(file.length())
                    if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                })
                installer.openSession(id).use { s ->
                    s.openWrite("base.apk", 0, file.length()).use { out -> file.inputStream().use { it.copyTo(out) }; s.fsync(out) }
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                    s.commit(PendingIntent.getBroadcast(ctx, id, Intent(ctx, InstallResult::class.java), flags).intentSender)
                }
            } catch (e: Exception) { Log.w(TAG, "установка", e); mustAsk = true; fail("Не удалось установить обновление", v) }
        }
    }

    private fun result(status: Int, confirm: Intent?) {
        val v = _state.value.version
        when (status) {
            PackageInstaller.STATUS_SUCCESS -> Unit // система сама закрыла программу и заменила её
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                mustAsk = true
                // Из фона окно открыть нельзя: спросим, когда программу откроют
                if (visible && confirm != null) runCatching { ctx.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                _state.value = Update(Stage.Ready, v)
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> { mustAsk = true; later = visible; _state.value = Update(Stage.Ready, v) }
            else -> { mustAsk = true; file.delete(); fail("Не удалось установить обновление", v) }
        }
    }

    class InstallResult : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            Log.i(TAG, "установка: ${intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -99)} ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
            active?.result(intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE), IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java))
        }
    }

    companion object {
        private const val TAG = "propusk-update"
        /** Ответ установщика приходит отдельному приёмнику, ему нужен текущий экземпляр. Контекст здесь только контекст приложения. */
        @Volatile private var active: Updater? = null
    }
}
