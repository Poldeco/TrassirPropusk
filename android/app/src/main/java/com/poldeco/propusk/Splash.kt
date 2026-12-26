package com.poldeco.propusk

import java.util.Calendar

/** Фото заставки: зимой зимнее, в тёмное время ночное, днём два дневных по очереди. */
enum class Photo(val image: Int) {
    DAY1(R.drawable.splash_day1), DAY2(R.drawable.splash_day2), NIGHT(R.drawable.splash_night), WINTER(R.drawable.splash_winter);

    companion object {
        /** Восход и закат в Москве в середине месяца, минуты от полуночи; зима не нужна. Ключ: месяц 1–12. */
        private val LIGHT = mapOf(3 to (400 to 1105), 4 to (320 to 1170), 5 to (255 to 1230), 6 to (225 to 1275), 7 to (245 to 1265),
            8 to (300 to 1205), 9 to (360 to 1125), 10 to (420 to 1050), 11 to (480 to 985))

        fun pick(month: Int, minute: Int, launch: Int): Photo {
            val (rise, set) = LIGHT[month] ?: return WINTER
            return if (minute < rise || minute >= set) NIGHT else if (launch % 2 == 0) DAY1 else DAY2
        }

        fun now(launch: Int): Photo = Calendar.getInstance().run { pick(get(Calendar.MONTH) + 1, get(Calendar.HOUR_OF_DAY) * 60 + get(Calendar.MINUTE), launch) }
    }
}
