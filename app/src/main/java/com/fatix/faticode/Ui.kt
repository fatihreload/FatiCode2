package com.fatix.faticode

import android.app.Activity
import android.app.AlertDialog
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import java.io.File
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
    window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    Thread {
        val result = runCatching(work)
        runOnUiThread {
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            if (!isDestroyed) result.fold(done) { toast("Gagal: ${it.message}") }
        }
    }.start()
}

/** Maps a storage-provider document id to a real path, or null for other providers. */
fun projectPath(id: String): File? {
    if (':' !in id) return null
    val volume = id.substringBefore(':')
    val base = if (volume == "primary") Environment.getExternalStorageDirectory() else File("/storage/$volume")
    return if (volume == "primary" || base.exists()) File(base, id.substringAfter(':')) else null
}

fun Activity.hasStorage() = if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
else checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

fun Activity.askStorage() {
    AlertDialog.Builder(this)
        .setMessage("Terminal, Git, dan Local Build membutuhkan izin akses file untuk membaca folder proyek.")
        .setPositiveButton("Beri izin") { _, _ ->
            if (Build.VERSION.SDK_INT >= 30) startActivity(Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
            else requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), 1)
        }
        .setNegativeButton("Nanti", null).show()
}

fun java.io.InputStream.readBytesLimited(limit: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val n = read(buffer)
        if (n < 0) return out.toByteArray()
        out.write(buffer, 0, n)
        require(out.size() <= limit) { "File lebih dari 1 MB" }
    }
}
