package com.fatix.faticode

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.StatFs
import android.provider.DocumentsContract
import android.text.format.Formatter
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File

class MainActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("projects", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        findViewById<TextView>(R.id.open).setOnClickListener {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), PICK)
        }
        findViewById<TextView>(R.id.create).setOnClickListener {
            ask("Nama proyek baru") { name ->
                newName = name
                android.app.AlertDialog.Builder(this)
                    .setItems(arrayOf("Java (bisa Local Build)", "Kotlin (GitHub Build)")) { _, which ->
                        java = which == 0
                        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), CREATE)
                    }.show()
            }
        }
        findViewById<TextView>(R.id.importZip).setOnClickListener {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), ZIP)
        }
        zip = savedInstanceState?.getString("zip")
        newName = savedInstanceState?.getString("name").orEmpty()
        java = savedInstanceState?.getBoolean("java") ?: false
        val stat = StatFs(Environment.getDataDirectory().path)
        findViewById<TextView>(R.id.storage).text = getString(
            R.string.storage,
            Formatter.formatFileSize(this, stat.availableBytes),
            Formatter.formatFileSize(this, stat.totalBytes),
        )
        showRecent()
    }

    override fun onResume() {
        super.onResume()
        val local = File(applicationInfo.nativeLibraryDir, "libaapt2.so").exists()
        val builds = History.list(this).take(5)
        findViewById<TextView>(R.id.env).text = listOf(
            "Local Build: " + if (local) "siap (Java + XML, alat bawaan)" else "tidak didukung di HP ini",
            "SDK / JDK / Gradle: tidak dipasang di HP, GitHub Build memakai milik server",
            "GitHub: " + if (Secret.load(this) == null) "belum terhubung" else "token tersimpan",
            "Build History:" + if (builds.isEmpty()) " belum ada build" else builds.joinToString("") { "\n$it" },
        ).joinToString("\n")
    }

    private var newName = ""
    private var java = false
    private var zip: String? = null

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("name", newName)
        outState.putBoolean("java", java)
        outState.putString("zip", zip)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (resultCode != RESULT_OK) return
        if (requestCode == ZIP) {
            zip = uri.toString()
            ask("Nama folder proyek") { name ->
                newName = name
                toast("Pilih folder tujuan")
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), EXTRACT)
            }
            return
        }
        contentResolver.takePersistableUriPermission(
            uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        if (requestCode == EXTRACT) {
            val source = Uri.parse(zip ?: return)
            val name = newName
            toast("Mengimpor...")
            background({ Files(contentResolver, uri).import(source, name) }) { open(uri, it) }
        } else if (requestCode == CREATE) {
            val name = newName
            background({ Template.create(contentResolver, uri, name, java) }) { open(uri, it) }
        } else {
            remember(uri)
            open(uri, DocumentsContract.getTreeDocumentId(uri))
        }
    }

    private fun open(tree: Uri, dir: String) {
        remember(tree)
        startActivity(Intent(this, ExplorerActivity::class.java).setData(tree).putExtra("dir", dir))
    }

    private fun remember(uri: Uri) {
        val list = (listOf(uri.toString()) + recent().filter { it != uri.toString() }).take(5)
        prefs.edit().putString("recent", list.joinToString("\n")).apply()
        showRecent()
    }

    private fun recent() = prefs.getString("recent", "").orEmpty().lines().filter { it.isNotBlank() }

    private fun showRecent() {
        val box = findViewById<LinearLayout>(R.id.recent)
        box.removeAllViews()
        val items = recent()
        if (items.isEmpty()) box.addView(row(getString(R.string.no_recent)))
        for (item in items) {
            val name = DocumentsContract.getTreeDocumentId(Uri.parse(item))
                .substringAfterLast(':').substringAfterLast('/').ifEmpty { item }
            box.addView(row(name).apply {
                setOnClickListener {
                    val tree = Uri.parse(item)
                    open(tree, DocumentsContract.getTreeDocumentId(tree))
                }
            })
        }
    }

    private fun row(label: String) = TextView(this).apply {
        text = label
        textSize = 16f
        setTextColor(getColor(R.color.text))
        setPadding(0, 20, 0, 20)
    }

    private companion object { const val PICK = 1; const val CREATE = 2; const val ZIP = 3; const val EXTRACT = 4 }
}
