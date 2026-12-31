package com.fatix.faticode

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Typeface
import android.os.Bundle
import android.view.KeyEvent
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import io.github.rosemoe.sora.event.ContentChangeEvent
import io.github.rosemoe.sora.langs.java.JavaLanguage
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.EditorSearcher
import io.github.rosemoe.sora.widget.schemes.SchemeDarcula

class EditorActivity : Activity() {
    private lateinit var editor: CodeEditor
    private var saved: String? = null
    private val name by lazy { intent.getStringExtra("name")!! }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = name
        editor = CodeEditor(this).apply { typefaceText = Typeface.MONOSPACE; setTextSize(14f) }
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        if (night == Configuration.UI_MODE_NIGHT_YES) editor.colorScheme = SchemeDarcula()
        if (name.endsWith(".java")) editor.setEditorLanguage(JavaLanguage())
        editor.isEditable = false

        val bar = LinearLayout(this)
        fun button(label: String, action: () -> Unit) =
            bar.addView(Button(this).apply { text = label; setOnClickListener { action() } })
        button("Simpan") { save() }
        if (name.endsWith(".xml")) button("Desain") {
            // Save first, then close: only one screen holds the file at a time.
            fun open() {
                startActivity(Intent(this, DesignerActivity::class.java).setData(intent.data).putExtra("name", name))
                finish()
            }
            if (dirty()) save { open() } else if (saved != null) open()
        }
        button("Undo") { editor.undo() }
        button("Redo") { editor.redo() }
        button("Cari") { ask("Cari teks") { find(it) } }
        button("Baris") {
            ask("Ke baris") {
                val line = it.toIntOrNull() ?: return@ask
                editor.setSelection(line.coerceIn(1, editor.text.lineCount) - 1, 0)
            }
        }
        button("Wrap") { editor.isWordwrap = !editor.isWordwrap }

        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            addView(HorizontalScrollView(context).apply { addView(bar) })
            addView(editor, LinearLayout.LayoutParams(-1, 0, 1f))
        })
        editor.subscribeEvent(ContentChangeEvent::class.java) { _, _ ->
            title = if (dirty()) "• $name" else name
        }

        background({
            val bytes = contentResolver.openInputStream(intent.data!!)!!.use { input ->
                val buffer = ByteArray(1_000_001)
                var n = 0
                while (n < buffer.size) {
                    val read = input.read(buffer, n, buffer.size - n)
                    if (read < 0) break
                    n += read
                }
                require(n < buffer.size) { "File lebih dari 1 MB" }
                buffer.copyOf(n)
            }
            val text = bytes.decodeToString()
            require('\u0000' !in text && text.encodeToByteArray().contentEquals(bytes)) { "Bukan file teks UTF-8" }
            text
        }) {
            editor.setText(it)
            saved = editor.text.toString()
            editor.isEditable = true
        }
    }

    private fun dirty() = saved != null && editor.text.toString() != saved

    private fun find(query: String) {
        editor.searcher.search(query, EditorSearcher.SearchOptions(false, false))
        editor.postDelayed({ if (editor.searcher.hasQuery()) editor.searcher.gotoNext() }, 300)
    }

    private fun save(after: () -> Unit = {}) {
        if (saved == null) return
        val text = editor.text.toString()
        background({
            contentResolver.openOutputStream(intent.data!!, "wt")!!.use { it.write(text.encodeToByteArray()) }
        }) {
            saved = text
            title = if (dirty()) "• $name" else name
            toast("Tersimpan")
            after()
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.isCtrlPressed && event.keyCode == KeyEvent.KEYCODE_S) {
            if (event.action == KeyEvent.ACTION_DOWN) save()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!dirty()) return finish()
        AlertDialog.Builder(this).setMessage("Simpan perubahan?")
            .setPositiveButton("Simpan") { _, _ -> save { finish() } }
            .setNegativeButton("Buang") { _, _ -> finish() }
            .setNeutralButton("Batal", null).show()
    }
}
