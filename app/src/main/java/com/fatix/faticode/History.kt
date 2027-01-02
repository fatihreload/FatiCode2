package com.fatix.faticode

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The last ten builds started or checked from this device. */
object History {
    private fun prefs(c: Context) = c.getSharedPreferences("history", Context.MODE_PRIVATE)

    fun list(c: Context) = prefs(c).getString("items", "").orEmpty().lines().filter { it.isNotBlank() }

    fun add(c: Context, text: String) {
        val time = SimpleDateFormat("dd/MM HH:mm", Locale.US).format(Date())
        prefs(c).edit().putString("items", (listOf("$time  $text") + list(c)).take(10).joinToString("\n")).apply()
    }
}
