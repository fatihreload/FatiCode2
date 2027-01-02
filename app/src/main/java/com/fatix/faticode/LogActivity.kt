package com.fatix.faticode

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract as Docs
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView

private val LOCATION = Regex("(/[^:()\\n]+?\\.(?:java|kts|kt|xml))(?::(\\d+)| \\(at line (\\d+)\\))")

/** Filterable build log; tapping a line with a file location opens the editor there. */
class LogActivity : Activity() {
    private var shown = listOf<String>()

    private fun level(line: String) = when {
        line.startsWith("e: ") || line.contains("error:", true) || line.contains("ERROR") ||
            line.contains("FAILURE") || line.contains("gagal", true) || line.contains("Exception") -> 1
        line.startsWith("w: ") || line.contains("warning", true) -> 2
        else -> 3
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Build Log"
        val list = ListView(this)
        fun filter(wanted: Int) {
            shown = lines.filter { wanted == 0 || level(it) == wanted }
            title = "Build Log (${shown.size} baris)"
            list.adapter = object : ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, shown) {
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                    (super.getView(position, convertView, parent) as TextView).apply {
                        typeface = Typeface.MONOSPACE
                        textSize = 12f
                        minHeight = 0
                        minimumHeight = 0
                        setTextColor(when (level(shown[position])) {
                            1 -> Color.rgb(229, 72, 77)
                            2 -> Color.rgb(201, 138, 0)
                            else -> getColor(R.color.text)
                        })
                    }
            }
        }
        val bar = LinearLayout(this)
        listOf("Semua", "Error", "Warning", "Info").forEachIndexed { i, label ->
            bar.addView(Button(this).apply { text = label; setOnClickListener { filter(i) } },
                LinearLayout.LayoutParams(0, -2, 1f))
        }
        val copy = Button(this).apply {
            text = "Salin yang tampil"
            setOnClickListener {
                getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText("log", shown.joinToString("\n").take(100_000)))
            }
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            addView(bar)
            addView(copy)
            addView(list)
        })
        list.setOnItemClickListener { _, _, i, _ -> openLocation(shown[i]) }
        filter(if (lines.any { level(it) == 1 }) 1 else 0)
    }

    private fun openLocation(line: String) {
        val match = LOCATION.find(line) ?: return toast("Baris ini tidak menunjuk ke file")
        val path = match.groupValues[1]
        val root = intent.getStringExtra("dir")!!
        val local = projectPath(root)?.path
        val relative = when {
            local != null && "$local/" in path -> path.substringAfter("$local/")
            "/home/runner/work/" in path ->
                path.substringAfter("/home/runner/work/").split('/').drop(2).joinToString("/")
            else -> return toast("File ada di luar proyek")
        }
        val number = match.groupValues[2].ifEmpty { match.groupValues[3] }.toIntOrNull() ?: 1
        val uri = Docs.buildDocumentUriUsingTree(intent.data, "$root/$relative")
        startActivity(Intent(this, EditorActivity::class.java).setData(uri)
            .putExtra("name", relative.substringAfterLast('/')).putExtra("line", number))
    }

    companion object {
        private var lines = listOf<String>()

        fun show(context: Context, tree: Uri, dir: String, log: String) {
            lines = log.lines().takeLast(3000)
            context.startActivity(Intent(context, LogActivity::class.java).setData(tree).putExtra("dir", dir))
        }
    }
}
