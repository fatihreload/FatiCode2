package com.fatix.faticode

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File

private const val MARK = "__FATICODE_CWD__"

/** Lives outside the Activity so output and running commands survive leaving the screen. */
private class Session(@Volatile var cwd: File) {
    val text = StringBuffer()
    val history = ArrayList<String>()
    @Volatile var process: Process? = null
    @Volatile var busy = false

    fun print(line: String) {
        text.append(line).append('\n')
        if (text.length > 100_000) text.delete(0, text.length - 80_000)
    }
}

private val sessions = ArrayList<Session>()

class TerminalActivity : Activity() {
    private var index = 0
    private val session get() = sessions[index]
    private lateinit var output: TextView
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText
    private var shown = ""
    private var cursor = 0
    private val ui = Handler(Looper.getMainLooper())
    private val refresh = object : Runnable {
        override fun run() {
            val now = "[${index + 1}/${sessions.size}] ${session.cwd}\n${session.text}"
            if (now != shown) {
                shown = now
                output.text = now
                scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
            }
            ui.postDelayed(this, 250)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Terminal"
        System.setProperty("user.home", filesDir.path)
        val start = projectDir()
        if (sessions.none { it.cwd == start }) sessions += Session(start)
        index = sessions.indexOfFirst { it.cwd == start }

        output = TextView(this).apply { typeface = Typeface.MONOSPACE; textSize = 13f; setTextIsSelectable(true) }
        scroll = ScrollView(this).apply { addView(output) }
        input = EditText(this).apply {
            hint = "Ketik perintah, lalu Enter"
            typeface = Typeface.MONOSPACE
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setOnEditorActionListener { _, _, event ->
                if (event == null || event.action == KeyEvent.ACTION_DOWN) submit(text.toString())
                true
            }
            setOnKeyListener { _, code, event ->
                val step = when (code) { KeyEvent.KEYCODE_DPAD_UP -> -1; KeyEvent.KEYCODE_DPAD_DOWN -> 1; else -> 0 }
                if (step != 0 && event.action == KeyEvent.ACTION_DOWN && session.history.isNotEmpty()) {
                    cursor = (cursor + step).coerceIn(0, session.history.lastIndex)
                    setText(session.history[cursor])
                }
                step != 0
            }
        }
        val bar = LinearLayout(this)
        fun button(label: String, action: () -> Unit) =
            bar.addView(Button(this).apply { text = label; setOnClickListener { action() } })
        button("git status") { submit("git status") }
        button("git diff") { submit("git diff") }
        button("git log") { submit("git log") }
        button("Riwayat") {
            val items = session.history.toTypedArray()
            AlertDialog.Builder(this).setItems(items) { _, i -> input.setText(items[i]) }.show()
        }
        button("Salin") {
            getSystemService(ClipboardManager::class.java)
                .setPrimaryClip(ClipData.newPlainText("terminal", session.text.toString()))
        }
        button("Bersihkan") { session.text.setLength(0) }
        button("Stop") { session.process?.destroy() }
        button("+ Sesi") { sessions += Session(session.cwd); index = sessions.lastIndex }
        button("Ganti sesi") { index = (index + 1) % sessions.size }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            addView(HorizontalScrollView(context).apply { addView(bar) })
            addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(input)
        })
        if (!hasStorage()) askStorage()
    }

    override fun onResume() { super.onResume(); shown = ""; ui.post(refresh) }
    override fun onPause() { ui.removeCallbacks(refresh); super.onPause() }

    private fun projectDir(): File {
        val id = intent.getStringExtra("dir").orEmpty()
        val volume = id.substringBefore(':')
        val base = if (volume == "primary") Environment.getExternalStorageDirectory() else File("/storage/$volume")
        val dir = File(base, id.substringAfter(':', ""))
        return if (':' in id && (volume == "primary" || base.exists())) dir else filesDir
    }

    private fun hasStorage() = if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
    else checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    private fun askStorage() {
        AlertDialog.Builder(this)
            .setMessage("Terminal dan Git membutuhkan izin akses file untuk membaca folder proyek.")
            .setPositiveButton("Beri izin") { _, _ ->
                if (Build.VERSION.SDK_INT >= 30) startActivity(Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
                else requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), 1)
            }
            .setNegativeButton("Nanti", null).show()
    }

    private fun submit(line: String) {
        val s = session
        input.setText("")
        if (s.busy) {
            // A command is running: the line is its standard input.
            val process = s.process ?: return
            Thread { runCatching { process.outputStream.apply { write("$line\n".encodeToByteArray()); flush() } } }.start()
            return
        }
        if (line.isBlank()) return
        s.history += line
        cursor = s.history.size
        s.print("$ $line")
        s.busy = true
        val token = Secret.load(this)
        val home = filesDir.path
        Thread {
            try {
                val words = Regex("\"([^\"]*)\"|(\\S+)").findAll(line)
                    .map { it.groups[1]?.value ?: it.value }.toList()
                if (words.firstOrNull() == "git") s.print(GitCommand.run(words.drop(1), s.cwd, token))
                else shell(s, line, home)
            } catch (e: Throwable) {
                s.print("Gagal: ${e.message}")
            } finally {
                s.process = null
                s.busy = false
            }
        }.start()
    }

    private fun shell(s: Session, line: String, home: String) {
        val builder = ProcessBuilder("/system/bin/sh", "-c", "$line\nprintf '\\n$MARK'; pwd")
            .directory(s.cwd).redirectErrorStream(true)
        builder.environment()["HOME"] = home
        val process = builder.start()
        s.process = process
        process.inputStream.bufferedReader().forEachLine {
            if (it.startsWith(MARK)) s.cwd = File(it.removePrefix(MARK)) else if (it.isNotEmpty()) s.print(it)
        }
        val code = process.waitFor()
        if (code != 0) s.print("[exit $code]")
    }
}
