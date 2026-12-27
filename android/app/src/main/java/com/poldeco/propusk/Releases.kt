package com.poldeco.propusk

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Новее ли версия: сравниваем числа, иначе 1.10 окажется старше 1.9. */
fun newer(a: String, b: String): Boolean {
    val x = a.split("."); val y = b.split(".")
    for (i in 0 until maxOf(x.size, y.size)) {
        val d = (x.getOrNull(i)?.toIntOrNull() ?: 0) - (y.getOrNull(i)?.toIntOrNull() ?: 0)
        if (d != 0) return d > 0
    }
    return false
}

/** «Выпуски» проекта на GitHub. Номер берём из адреса перехода: у такого запроса нет ограничения по числу обращений, как у API. */
class Releases(private val base: String = "https://github.com/Poldeco/TrassirPropusk/releases") {
    private val http = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).callTimeout(15, TimeUnit.MINUTES).build()
    private val direct = http.newBuilder().followRedirects(false).callTimeout(30, TimeUnit.SECONDS).build()

    fun latest(): String? = direct.newCall(Request.Builder().url("$base/latest").build()).execute().use { r ->
        r.header("Location")?.let { Regex("/releases/tag/v(\\d+(?:\\.\\d+){1,3})$").find(it)?.groupValues?.get(1) }
    }

    /** При любой неудаче недокачанного файла не остаётся. */
    fun download(version: String, to: File, progress: (Int) -> Unit) {
        val part = File(to.path + ".part")
        to.delete()
        try {
            http.newCall(Request.Builder().url("$base/download/v$version/ZakazPropuskov.apk").build()).execute().use { r ->
                if (!r.isSuccessful) throw IOException("код ${r.code}")
                val body = r.body ?: throw IOException("пустой ответ")
                val total = body.contentLength()
                var done = 0L; var last = -1
                part.outputStream().use { out ->
                    val input = body.byteStream(); val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf); if (n < 0) break
                        out.write(buf, 0, n); done += n
                        if (total > 0) (done * 100 / total).toInt().let { if (it != last) { last = it; progress(it) } }
                    }
                }
                if (total > 0 && done != total) throw IOException("файл скачан не полностью")
            }
            if (!part.renameTo(to)) throw IOException("не удалось сохранить файл")
        } finally { part.delete() }
    }
}
