package com.example.embytv.feature.login

import com.example.embytv.R
import org.junit.Assert.assertEquals
import org.junit.Test

class SavedServerLabelTest {

    private val day = DAY_MILLIS
    private val now = 10 * day

    @Test
    fun labelRes_distinguishesTodayYesterdayAndNDays() {
        assertEquals(R.string.login_saved_server_last_today, lastConnectedLabelRes(now, now))
        assertEquals(
            R.string.login_saved_server_last_today,
            lastConnectedLabelRes(now, now - day + 1_000L),
        )
        assertEquals(R.string.login_saved_server_last_yesterday, lastConnectedLabelRes(now, now - day))
        assertEquals(
            R.string.login_saved_server_last_days,
            lastConnectedLabelRes(now, now - 2 * day),
        )
        assertEquals(
            R.string.login_saved_server_last_days,
            lastConnectedLabelRes(now, now - 9 * day),
        )
    }

    @Test
    fun unsetOrFutureTimestampTreatedAsToday() {
        assertEquals(R.string.login_saved_server_last_today, lastConnectedLabelRes(now, 0L))
        assertEquals(R.string.login_saved_server_last_today, lastConnectedLabelRes(now, -5L))
        assertEquals(R.string.login_saved_server_last_today, lastConnectedLabelRes(now, now + day))
        assertEquals(0L, lastConnectedDayCount(now, 0L))
        assertEquals(0L, lastConnectedDayCount(now, now + 1000L))
    }

    @Test
    fun dayCountAndFormattedText_passTheDayArgument() {
        assertEquals(1L, lastConnectedDayCount(now, now - day))
        assertEquals(3L, lastConnectedDayCount(now, now - 3 * day - 100L))

        var formatterArg: Int? = null
        val text = lastConnectedLabelText(
            nowEpochMs = now,
            connectedAtEpochMs = now - 4 * day,
            today = "today",
            yesterday = "yesterday",
            formatDays = { days ->
                formatterArg = days
                "last $days days ago"
            },
        )
        assertEquals(4, formatterArg)
        assertEquals("last 4 days ago", text)
        assertEquals(
            "today",
            lastConnectedLabelText(now, now, "today", "yesterday") { "x" },
        )
        assertEquals(
            "yesterday",
            lastConnectedLabelText(now, now - day, "today", "yesterday") { "x" },
        )
    }
}
