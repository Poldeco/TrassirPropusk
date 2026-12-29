package com.poldeco.propusk

import org.json.JSONArray
import org.json.JSONObject

/** Шаблон посетителя. plate = в пропуске есть госномер, plateRequired = без номера заявку не примут. */
data class Template(val id: Int, val name: String, val plate: Boolean, val plateRequired: Boolean)

enum class Status(val code: String, val title: String) {
    CREATED("VRS_CREATED", "Создана"),
    APPROVED("VRS_APPROVED", "Одобрена, ждёт выдачи"),
    REJECTED("VRS_REJECTED", "Отклонена"),
    ISSUED("VRS_ISSUED", "Пропуск выдан"),
    ARCHIVED("VRS_ARCHIVED", "В архиве"),
    ERROR("VRS_ACTIVATION_ERROR", "Ошибка активации"),
    UNKNOWN("VRS_UNKNOWN", "Статус неизвестен");

    companion object { fun of(code: String) = entries.firstOrNull { it.code == code } ?: UNKNOWN }
}

/** raw хранится целиком: сервер ждёт заявку при удалении в том же виде, в каком прислал. */
data class Visit(val guid: String, val name: String, val comment: String, val plates: List<String>, val status: Status,
                 val templateId: Int, val author: String, val createdMs: Long, val raw: String)

data class Draft(val templateId: Int = 0, val name: String = "", val plate: String = "", val comment: String = "")

/** Новая заявка: имя из настроек, вид пропуска выбран сразу, если он один. */
fun newDraft(templates: List<Template>, name: String) = Draft(templates.singleOrNull()?.id ?: 0, name.trim())

fun parseTemplates(a: JSONArray): List<Template> = a.objects().map {
    val ids = it.optJSONObject("allowed_ids") ?: JSONObject()
    Template(it.getInt("id"), it.optString("name"), ids.has("plate"), ids.has("plate") && !ids.has("card"))
}

fun parseVisit(o: JSONObject): Visit {
    val p = o.optJSONObject("pacs") ?: JSONObject()
    val ids = p.optJSONArray("visitor_ids") ?: JSONArray()
    return Visit(o.getString("guid"), o.optString("name"), o.optString("comment"),
        ids.objects().filter { it.optString("type") == "plate" }.map { it.optString("value").uppercase() },
        Status.of(p.optString("visitor_request_status")), p.optInt("visitor_template_id"),
        p.optString("visitor_creator_name"), toMillis(o.optLong("created_ts")), o.toString())
}

fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }

/** Сервер может отдавать время в секундах, миллисекундах или микросекундах. */
fun toMillis(ts: Long): Long = when {
    ts > 100_000_000_000_000 -> ts / 1000
    ts > 100_000_000_000 -> ts
    else -> ts * 1000
}

fun cleanPlate(raw: String): String = raw.filterNot { it.isWhitespace() || it == '-' }.uppercase()

/** Как в самом TRASSIR, включая маски: * один или несколько неизвестных знаков, ? ровно один. */
private val PLATE = Regex("^[A-Z0-9АВЕКМНОРСТХУ*?]+$")

/** Помощь по номеру машины: что вводить и пояснение. Тот же текст в web/site/trassir.js. */
val PLATE_HELP = listOf(
    "Буквы" to "Русские А В Е К М Н О Р С Т У Х или любые латинские. Заглавные или строчные, неважно.",
    "Цифры" to "От 0 до 9. Код региона вводите вместе с номером: А123ВС77.",
    "?  Один неизвестный знак" to "А123ВС?? подойдёт для А123ВС77 и А123ВС99, но не для А123ВС777.",
    "*  Один или несколько неизвестных знаков" to "А123ВС* подойдёт и для А123ВС77, и для А123ВС777.",
    "Пробелы и дефисы" to "Можно ставить, программа уберёт их сама.",
    "Нельзя" to "Другие русские буквы (Б, Г, Ж, Я и прочие), точки, запятые, косая черта и остальные знаки.",
)
const val PLATE_WARNING = "Чем больше неизвестных знаков, тем больше машин подойдёт под пропуск. Если номер известен, вводите его полностью."

/** Текст ошибки или null, если заявку можно отправлять. */
fun check(d: Draft, t: Template?): String? {
    val plate = cleanPlate(d.plate)
    return when {
        t == null -> "Выберите вид пропуска"
        d.name.isBlank() -> "Укажите имя посетителя"
        t.plateRequired && plate.isEmpty() -> "Укажите номер машины"
        t.plate && plate.isNotEmpty() && !PLATE.matches(plate) -> "Проверьте номер машины: допустимы цифры и буквы А В Е К М Н О Р С Т У Х или латинские, а также * и ?"
        d.comment.length > 300 -> "Примечание длиннее 300 знаков"
        else -> null
    }
}

fun draftJson(d: Draft, t: Template): JSONObject {
    val ids = JSONArray()
    val plate = cleanPlate(d.plate)
    if (t.plate && plate.isNotEmpty()) ids.put(JSONObject().put("type", "plate").put("value", plate))
    return JSONObject().put("name", d.name.trim()).put("comment", d.comment.trim()).put("pacs", JSONObject()
        .put("visitor_template_id", t.id).put("visitor_request_status", "VRS_UNKNOWN").put("visitor_ids", ids))
}

fun List<Visit>.search(q: String): List<Visit> {
    val s = q.trim().lowercase()
    if (s.isEmpty()) return this
    val plate = latin(cleanPlate(q))
    return filter { v -> v.name.lowercase().contains(s) || v.comment.lowercase().contains(s) || plate.isNotEmpty() && v.plates.any { latin(it).contains(plate) } }
}

private fun latin(s: String) = s.map { c -> "АВЕКМНОРСТХУ".indexOf(c).let { if (it < 0) c else "ABEKMHOPCTXY"[it] } }.joinToString("")
