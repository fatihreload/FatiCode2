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
import android.widget.Toast

class MainActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("projects", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        findViewById<TextView>(R.id.open).setOnClickListener {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), PICK)
        }
        val stat = StatFs(Environment.getDataDirectory().path)
        findViewById<TextView>(R.id.storage).text = getString(
            R.string.storage,
            Formatter.formatFileSize(this, stat.availableBytes),
            Formatter.formatFileSize(this, stat.totalBytes),
        )
        showRecent()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (requestCode != PICK || resultCode != RESULT_OK) return
        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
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
                    Toast.makeText(context, R.string.explorer_later, Toast.LENGTH_SHORT).show()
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

    private companion object { const val PICK = 1 }
}
