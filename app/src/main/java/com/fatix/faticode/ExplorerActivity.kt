package com.fatix.faticode

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.provider.DocumentsContract as Docs
import android.text.format.Formatter
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ListView

class ExplorerActivity : Activity() {
    private class Entry(val id: String, val name: String, val dir: Boolean, val size: Long)

    private val tree by lazy { intent.data!! }
    private val path = ArrayList<String>()
    private var entries = listOf<Entry>()
    private lateinit var list: ListView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        path += savedInstanceState?.getStringArrayList("path")
            ?: arrayListOf(intent.getStringExtra("dir")!!)
        list = ListView(this)
        val add = Button(this).apply { text = "+ Baru"; setOnClickListener { create() } }
        val cloud = Button(this).apply {
            text = "GitHub Build"
            setOnClickListener {
                startActivity(Intent(context, GitHubActivity::class.java).setData(tree).putExtra("dir", path.first()))
            }
        }
        val terminal = Button(this).apply {
            text = "Terminal / Git"
            setOnClickListener {
                startActivity(Intent(context, TerminalActivity::class.java).putExtra("dir", path.first()))
            }
        }
        val local = Button(this).apply {
            text = "Local Build (Java)"
            setOnClickListener {
                startActivity(Intent(context, BuildActivity::class.java).setData(tree).putExtra("dir", path.first()))
            }
        }
        val export = Button(this).apply {
            text = "Export ZIP"
            setOnClickListener {
                startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("application/zip")
                    .putExtra(Intent.EXTRA_TITLE, path.first().substringAfterLast('/').substringAfterLast(':') + ".zip"), 1)
            }
        }
        val paste = Button(this).apply { text = "Tempel"; setOnClickListener { paste() } }
        val search = Button(this).apply { text = "Cari di file"; setOnClickListener { search() } }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            val bar = LinearLayout(context)
            for (button in listOf(search, local, cloud, terminal, add, export, paste)) bar.addView(button)
            addView(android.widget.HorizontalScrollView(context).apply { addView(bar) })
            addView(list)
        })
        list.setOnItemClickListener { _, _, i, _ ->
            val e = entries[i]
            if (e.dir) { path += e.id; load() } else startActivity(
                Intent(this, EditorActivity::class.java)
                    .setData(Docs.buildDocumentUriUsingTree(tree, e.id))
                    .putExtra("name", e.name))
        }
        list.setOnItemLongClickListener { _, _, i, _ -> actions(entries[i]); true }
    }

    override fun onResume() { super.onResume(); load() }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList("path", path)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (path.size > 1) { path.removeAt(path.lastIndex); load() } else finish()
    }

    private fun load() {
        val dir = path.last()
        background({
            val columns = arrayOf(Docs.Document.COLUMN_DOCUMENT_ID, Docs.Document.COLUMN_DISPLAY_NAME,
                Docs.Document.COLUMN_MIME_TYPE, Docs.Document.COLUMN_SIZE)
            val out = ArrayList<Entry>()
            contentResolver.query(Docs.buildChildDocumentsUriUsingTree(tree, dir), columns, null, null, null)
                ?.use {
                    while (it.moveToNext()) out += Entry(it.getString(0), it.getString(1),
                        it.getString(2) == Docs.Document.MIME_TYPE_DIR, it.getLong(3))
                }
            out.sortedWith(compareBy<Entry> { !it.dir }.thenBy { it.name.lowercase() })
        }) { result ->
            if (dir != path.last()) return@background
            entries = result
            title = dir.substringAfterLast('/').substringAfterLast(':')
            list.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, result.map {
                if (it.dir) "📁  ${it.name}"
                else "📄  ${it.name}  (${Formatter.formatShortFileSize(this, it.size)})"
            })
        }
    }

    private fun create() {
        AlertDialog.Builder(this).setItems(arrayOf("File baru", "Folder baru")) { _, which ->
            ask("Nama") { name ->
                val mime = if (which == 1) Docs.Document.MIME_TYPE_DIR else "application/octet-stream"
                val parent = Docs.buildDocumentUriUsingTree(tree, path.last())
                background({ checkNotNull(Docs.createDocument(contentResolver, parent, mime, name)) }) { load() }
            }
        }.show()
    }

    private fun actions(e: Entry) {
        val uri = Docs.buildDocumentUriUsingTree(tree, e.id)
        AlertDialog.Builder(this).setTitle(e.name)
            .setItems(arrayOf("Salin", "Pindahkan", "Ganti nama", "Hapus")) { _, which ->
                when (which) {
                    0, 1 -> {
                        clip = Clip(tree, Files.Item(e.id, e.name, e.dir), which == 1)
                        toast("Buka folder tujuan, lalu ketuk Tempel")
                    }
                    2 -> ask("Nama baru", e.name) { name ->
                        background({ Docs.renameDocument(contentResolver, uri, name) }) { load() }
                    }
                    else -> AlertDialog.Builder(this).setMessage("Hapus ${e.name}? Tidak bisa dibatalkan.")
                        .setPositiveButton("Hapus") { _, _ ->
                            background({ check(Docs.deleteDocument(contentResolver, uri)) }) { load() }
                        }.setNegativeButton("Batal", null).show()
                }
            }.show()
    }

    private fun search() = ask("Cari di semua file") { query ->
        toast("Mencari...")
        background({ Files(contentResolver, tree).search(path.first(), query) }) { hits ->
            val labels = hits.map { "${it.name}:${it.line}  ${it.text}" }.toTypedArray()
            if (hits.isEmpty()) toast("Tidak ditemukan")
            else AlertDialog.Builder(this).setTitle("${hits.size} hasil").setItems(labels) { _, i ->
                startActivity(Intent(this, EditorActivity::class.java)
                    .setData(Docs.buildDocumentUriUsingTree(tree, hits[i].id))
                    .putExtra("name", hits[i].name).putExtra("line", hits[i].line))
            }.show()
        }
    }

    private fun paste() {
        val c = clip ?: return toast("Belum ada yang disalin")
        val target = path.last()
        if (c.item.dir && c.tree == tree && (target == c.item.id || target.startsWith("${c.item.id}/")))
            return toast("Folder tidak bisa ditempel ke dalam dirinya sendiri")
        clip = null
        background({
            val files = Files(contentResolver, tree)
            files.copy(Files(contentResolver, c.tree), c.item, Docs.buildDocumentUriUsingTree(tree, target))
            // The original is removed only after the whole copy has succeeded.
            if (c.move) check(Docs.deleteDocument(contentResolver,
                Docs.buildDocumentUriUsingTree(c.tree, c.item.id))) { "Tersalin, tetapi asli gagal dihapus" }
        }) { load(); toast("Selesai") }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val target = data?.data ?: return
        if (resultCode != RESULT_OK) return
        val root = path.first()
        toast("Mengekspor...")
        background({ Files(contentResolver, tree).export(root, target) }) { toast("ZIP tersimpan") }
    }

    private class Clip(val tree: android.net.Uri, val item: Files.Item, val move: Boolean)

    private companion object { var clip: Clip? = null }
}
