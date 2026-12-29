package com.poldeco.propusk

import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class ModelsTest {
    private val auto = Template(1, "Авто", true, true)

    @Test fun splashPhotoFollowsSeasonAndDaylight() {
        for (m in listOf(12, 1, 2)) for (h in 0..23) assertEquals(Photo.WINTER, Photo.pick(m, h * 60, h))
        for (m in 3..11) {
            assertEquals(Photo.NIGHT, Photo.pick(m, 0, 0)); assertEquals(Photo.NIGHT, Photo.pick(m, 23 * 60, 1))
            assertEquals(Photo.DAY1, Photo.pick(m, 12 * 60, 0)); assertEquals(Photo.DAY2, Photo.pick(m, 12 * 60, 1))
        }
        assertEquals(Photo.DAY1, Photo.pick(6, 20 * 60, 0)); assertEquals(Photo.NIGHT, Photo.pick(11, 17 * 60, 0))
    }

    @Test fun nameFromSettingsGoesToNewDraft() {
        val a = Template(1, "Гость", true, true); val b = a.copy(id = 2)
        assertEquals(Draft(1, "Павел"), newDraft(listOf(a), " Павел "))
        assertEquals(Draft(0, "Павел"), newDraft(listOf(a, b), "Павел"))
        assertEquals("Укажите имя посетителя", check(newDraft(listOf(a), ""), a))
    }

    @Test fun templates() {
        val t = parseTemplates(JSONArray("""[{"id":1,"name":"a","allowed_ids":{"plate":{}}},{"id":2,"name":"b","allowed_ids":{"plate":{},"card":{}}},{"id":3,"name":"c","allowed_ids":{"card":{}}}]"""))
        assertEquals(listOf(true to true, true to false, false to false), t.map { it.plate to it.plateRequired })
    }

    @Test fun formRules() {
        assertNotNull(check(Draft(1, "Имя", "А123ВС77"), null))
        assertNotNull(check(Draft(1, " ", "А123ВС77"), auto))
        assertNotNull(check(Draft(1, "Имя", ""), auto))
        assertNotNull(check(Draft(1, "Имя", "Я123ЖЖ77"), auto))
        assertNull(check(Draft(1, "Имя", "а123 вс 77"), auto))
        assertNull(check(Draft(1, "Имя", ""), auto.copy(plateRequired = false)))
        assertNull(check(Draft(1, "Имя", ""), Template(3, "Карта", false, false)))
    }

    /** Решение заказчика: маски разрешены, как в самом TRASSIR. */
    @Test fun masksAreAllowed() {
        for (p in listOf("*", "А???ВС77", "*777*")) {
            assertNull(p, check(Draft(1, "Имя", p), auto))
            assertEquals(p, draftJson(Draft(1, "Имя", p), auto).getJSONObject("pacs").getJSONArray("visitor_ids").getJSONObject(0).getString("value"))
        }
    }

    /** Помощь не должна расходиться с проверкой: всё обещанное принимается, запрещённое нет. */
    @Test fun plateHelpIsTrue() {
        fun ok(p: String) = check(Draft(1, "Имя", p), auto) == null
        val plates = PLATE_HELP.flatMap { Regex("А123ВС[0-9*?]+").findAll(it.second).map { m -> m.value }.toList() }
        assertTrue(plates.containsAll(listOf("А123ВС77", "А123ВС??", "А123ВС*")))
        for (p in plates + "АВЕКМНОРСТУХ".map { it.toString() } + ('A'..'Z').map { it.toString() } + ('0'..'9').map { it.toString() } + listOf("а123вс77", "А 123 ВС-77")) assertTrue(p, ok(p))
        for (p in listOf("Б1", "Г1", "Ж1", "Я1", "А.1", "А,1", "А/1", "А_1", "А#1")) assertFalse(p, ok(p))
    }

    @Test fun plateIsNotSentWithoutField() =
        assertEquals(0, draftJson(Draft(3, "Имя", "А1"), Template(3, "Карта", false, false)).getJSONObject("pacs").getJSONArray("visitor_ids").length())

    @Test fun time() { for (x in listOf(1_700_000_000L, 1_700_000_000_000L, 1_700_000_000_000_000L)) assertEquals(1_700_000_000_000L, toMillis(x)) }

    @Test fun search() {
        val v = Visit("1", "Пётр", "", listOf("А123ВС77"), Status.ISSUED, 1, "", 0, "{}")
        assertEquals(1, listOf(v).search("a123bc").size); assertEquals(1, listOf(v).search("пёт").size); assertEquals(0, listOf(v).search("анна").size)
    }

    /** Настоящий сервер, только чтение. Запускается, если заданы TRASSIR_LOGIN и TRASSIR_PASSWORD. */
    @Test fun live() {
        val l = System.getenv("TRASSIR_LOGIN"); val p = System.getenv("TRASSIR_PASSWORD")
        assumeTrue(l != null && p != null)
        val c = TrassirClient(l!!, p!!)
        val t = c.templates(); val v = c.visits()
        println("LIVE сервер=${c.serverName} шаблонов=${t.size} номер=${t.map { it.plate to it.plateRequired }} заявок=${v.size} статусы=${v.map { it.status }} год=${v.map { java.text.SimpleDateFormat("yyyy").format(it.createdMs) }}")
        assertTrue(t.isNotEmpty())
    }
}
