package com.fatix.faticode

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import io.github.rosemoe.sora.event.ContentChangeEvent
import io.github.rosemoe.sora.langs.textmate.TextMateColorScheme
import io.github.rosemoe.sora.langs.textmate.TextMateLanguage
import io.github.rosemoe.sora.langs.textmate.registry.FileProviderRegistry
import io.github.rosemoe.sora.langs.textmate.registry.GrammarRegistry
import io.github.rosemoe.sora.langs.textmate.registry.ThemeRegistry
import io.github.rosemoe.sora.langs.textmate.registry.model.ThemeModel
import io.github.rosemoe.sora.langs.textmate.registry.provider.AssetsFileResolver
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.EditorSearcher
import org.eclipse.tm4e.core.registry.IThemeSource

class EditorActivity : Activity() {
    private class Tab(val uri: Uri, val name: String, val editor: CodeEditor, val button: Button) {
        var saved: String? = null
        fun dirty() = saved != null && editor.text.toString() != saved
        fun mark() { button.text = if (dirty()) "• $name" else name }
    }

    private val tabs = ArrayList<Tab>()
    private var active: Tab? = null
    private lateinit var tabBar: LinearLayout
    private lateinit var holder: FrameLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setupTextMate()
        val bar = LinearLayout(this)
        fun button(label: String, action: (Tab) -> Unit) = bar.addView(Button(this).apply {
            text = label
            setOnClickListener { active?.let(action) }
        })
        button("Simpan") { save(it) }
        button("Undo") { it.editor.undo() }
        button("Redo") { it.editor.redo() }
        button("Cari") { tab -> ask("Cari teks") { find(tab.editor, it) } }
        button("Ganti") { tab ->
            ask("Cari teks") { old -> ask("Ganti dengan") { new -> replaceAll(tab.editor, old, new) } }
        }
        button("Baris") { tab -> ask("Ke baris") { line -> line.toIntOrNull()?.let { jump(tab.editor, it) } } }
        button("Wrap") { it.editor.isWordwrap = !it.editor.isWordwrap }
        button("Tutup") { close(it) }
        button("Desain") { tab ->
            if (!tab.name.endsWith(".xml")) toast("Desain hanya untuk layout XML")
            else if (tabs.any { it.dirty() }) toast("Simpan semua tab dulu")
            else if (tab.saved != null) {
                startActivity(Intent(this, DesignerActivity::class.java).setData(tab.uri).putExtra("name", tab.name))
                finish()
            }
        }
        tabBar = LinearLayout(this)
        holder = FrameLayout(this)
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            addView(HorizontalScrollView(context).apply { addView(tabBar) })
            addView(HorizontalScrollView(context).apply { addView(bar) })
            addView(holder, LinearLayout.LayoutParams(-1, 0, 1f))
        })
        val target = intent.data!!
        val targetName = intent.getStringExtra("name")!!
        val line = intent.getIntExtra("line", 0)
        for ((uri, name) in recent.filter { it.first != target }.takeLast(4)) open(uri, name, 0)
        select(open(target, targetName, line))
    }

    private fun setupTextMate() {
        val files = FileProviderRegistry.getInstance()
        files.addFileProvider(AssetsFileResolver(applicationContext.assets))
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        val theme = if (night == Configuration.UI_MODE_NIGHT_YES) "dark" else "light"
        val path = "textmate/$theme.json"
        val themes = ThemeRegistry.getInstance()
        themes.loadTheme(ThemeModel(IThemeSource.fromInputStream(files.tryGetInputStream(path)!!, path, null), theme))
        themes.setTheme(theme)
        GrammarRegistry.getInstance().loadGrammars("textmate/languages.json")
    }

    private fun open(uri: Uri, name: String, line: Int): Tab {
        val editor = CodeEditor(this).apply {
            typefaceText = Typeface.MONOSPACE
            setTextSize(14f)
            isEditable = false
            colorScheme = TextMateColorScheme.create(ThemeRegistry.getInstance())
        }
        val scope = when (name.substringAfterLast('.')) {
            "java" -> "source.java"
            "kt", "kts" -> "source.kotlin"
            "xml" -> "text.xml"
            else -> null
        }
        if (scope != null) editor.setEditorLanguage(TextMateLanguage.create(scope, true))
        val tab = Tab(uri, name, editor, Button(this))
        tab.button.isAllCaps = false
        tab.button.setOnClickListener { select(tab) }
        tabs += tab
        tabBar.addView(tab.button)
        holder.addView(editor)
        tab.mark()
        editor.visibility = View.GONE
        editor.subscribeEvent(ContentChangeEvent::class.java) { _, _ -> tab.mark() }
        background({
            val text = contentResolver.openInputStream(uri)!!.use { input ->
                val bytes = input.readBytesLimited(1_000_000)
                val decoded = bytes.decodeToString()
                require('\u0000' !in decoded && decoded.encodeToByteArray().contentEquals(bytes)) { "$name bukan teks UTF-8" }
                decoded
            }
            text
        }) {
            editor.setText(it)
            tab.saved = editor.text.toString()
            editor.isEditable = true
            if (line > 0) jump(editor, line)
        }
        return tab
    }

    private fun select(tab: Tab) {
        active = tab
        tabs.forEach {
            it.editor.visibility = if (it === tab) View.VISIBLE else View.GONE
            it.button.alpha = if (it === tab) 1f else 0.5f
        }
        title = tab.name
        recent.removeAll { it.first == tab.uri }
        recent += tab.uri to tab.name
    }

    private fun close(tab: Tab) {
        fun remove() {
            recent.removeAll { it.first == tab.uri }
            tabs -= tab
            tabBar.removeView(tab.button)
            holder.removeView(tab.editor)
            tab.editor.release()
            if (tabs.isEmpty()) finish() else select(tabs.last())
        }
        if (!tab.dirty()) remove()
        else AlertDialog.Builder(this).setMessage("Buang perubahan di ${tab.name}?")
            .setPositiveButton("Buang") { _, _ -> remove() }
            .setNegativeButton("Batal", null).show()
    }

    private fun jump(editor: CodeEditor, line: Int) =
        editor.setSelection(line.coerceIn(1, editor.text.lineCount) - 1, 0)

    private fun find(editor: CodeEditor, query: String) {
        editor.searcher.search(query, EditorSearcher.SearchOptions(false, false))
        editor.postDelayed({ if (editor.searcher.hasQuery()) editor.searcher.gotoNext() }, 300)
    }

    private fun replaceAll(editor: CodeEditor, old: String, new: String) {
        if (!editor.isEditable) return
        val text = editor.text.toString()
        val count = text.split(old).size - 1
        if (count > 0) {
            // A single edit, so one Undo restores everything.
            val last = editor.text.lineCount - 1
            editor.text.replace(0, 0, last, editor.text.getColumnCount(last), text.replace(old, new))
        }
        toast("$count diganti")
    }

    private fun save(tab: Tab, after: () -> Unit = {}) {
        if (tab.saved == null) return
        val text = tab.editor.text.toString()
        background({
            contentResolver.openOutputStream(tab.uri, "wt")!!.use { it.write(text.encodeToByteArray()) }
        }) {
            tab.saved = text
            tab.mark()
            toast("Tersimpan")
            after()
        }
    }

    private fun saveAll() {
        val next = tabs.firstOrNull { it.dirty() } ?: return finish()
        save(next) { saveAll() }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.isCtrlPressed && event.keyCode == KeyEvent.KEYCODE_S) {
            if (event.action == KeyEvent.ACTION_DOWN) active?.let { save(it) }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onDestroy() {
        tabs.forEach { it.editor.release() }
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (tabs.none { it.dirty() }) return finish()
        AlertDialog.Builder(this).setMessage("Ada perubahan yang belum disimpan.")
            .setPositiveButton("Simpan semua") { _, _ -> saveAll() }
            .setNegativeButton("Buang") { _, _ -> finish() }
            .setNeutralButton("Batal", null).show()
    }

    private companion object {
        /** Open tabs, remembered while the app process lives. */
        val recent = ArrayList<Pair<Uri, String>>()
    }
}
