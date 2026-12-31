package com.fatix.faticode

import android.app.Activity
import android.app.AlertDialog
import android.widget.EditText
import android.widget.Toast

fun Activity.toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

fun Activity.ask(title: String, initial: String = "", done: (String) -> Unit) {
    val input = EditText(this).apply { setText(initial); setSingleLine() }
    AlertDialog.Builder(this).setTitle(title).setView(input)
        .setPositiveButton("OK") { _, _ ->
            val value = input.text.toString().trim()
            if (value.isEmpty() || '/' in value) toast("Nama tidak valid") else done(value)
        }
        .setNegativeButton("Batal", null).show()
}

fun <T> Activity.background(work: () -> T, done: (T) -> Unit) {
    Thread {
        val result = runCatching(work)
        runOnUiThread {
            if (!isDestroyed) result.fold(done) { toast("Gagal: ${it.message}") }
        }
    }.start()
}
