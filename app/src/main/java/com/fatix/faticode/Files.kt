package com.fatix.faticode

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract as Docs
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Recursive copy and ZIP operations on a storage tree. */
class Files(private val resolver: ContentResolver, private val tree: Uri) {
    class Item(val id: String, val name: String, val dir: Boolean)

    private fun uri(id: String) = Docs.buildDocumentUriUsingTree(tree, id)

    private fun create(parent: Uri, name: String, dir: Boolean) = checkNotNull(Docs.createDocument(resolver, parent,
        if (dir) Docs.Document.MIME_TYPE_DIR else "application/octet-stream", name)) { "Tidak bisa membuat $name" }

    private fun children(id: String): List<Item> {
        val columns = arrayOf(Docs.Document.COLUMN_DOCUMENT_ID, Docs.Document.COLUMN_DISPLAY_NAME,
            Docs.Document.COLUMN_MIME_TYPE)
        val out = ArrayList<Item>()
        checkNotNull(resolver.query(Docs.buildChildDocumentsUriUsingTree(tree, id), columns, null, null, null)) {
            "Folder tidak bisa dibaca"
        }.use {
            while (it.moveToNext()) out += Item(it.getString(0), it.getString(1),
                it.getString(2) == Docs.Document.MIME_TYPE_DIR)
        }
        return out
    }

    /** The source may belong to another tree; existing names are never overwritten. */
    fun copy(source: Files, item: Item, parent: Uri) {
        val target = create(parent, item.name, item.dir)
        if (item.dir) {
            source.children(item.id).forEach { copy(source, it, target) }
        } else {
            resolver.openInputStream(source.uri(item.id))!!.use { input ->
                resolver.openOutputStream(target)!!.use { input.copyTo(it) }
            }
        }
    }

    class Hit(val id: String, val name: String, val line: Int, val text: String)

    fun search(root: String, query: String): List<Hit> {
        val types = setOf("kt", "kts", "java", "xml", "gradle", "json", "md", "txt", "properties", "sh", "js", "html", "css")
        val hits = ArrayList<Hit>()
        fun walk(id: String) {
            for (item in children(id)) {
                if (hits.size >= 200) return
                if (item.dir) {
                    if (item.name !in setOf(".git", ".gradle", "build")) walk(item.id)
                } else if (item.name.substringAfterLast('.') in types) {
                    runCatching {
                        resolver.openInputStream(uri(item.id))!!.use { it.readBytesLimited(1_000_000) }
                    }.getOrNull()?.decodeToString()?.lineSequence()?.forEachIndexed { i, line ->
                        if (hits.size < 200 && line.contains(query, ignoreCase = true))
                            hits += Hit(item.id, item.name, i + 1, line.trim().take(80))
                    }
                }
            }
        }
        walk(root)
        return hits
    }

    /** XML files in every res/layout* folder, named "folder/file". */
    fun layouts(root: String): List<Item> {
        val out = ArrayList<Item>()
        fun walk(id: String, folder: String) {
            for (item in children(id)) {
                if (item.dir) {
                    if (item.name !in setOf(".git", ".gradle", "build")) walk(item.id, item.name)
                } else if (folder.startsWith("layout") && item.name.endsWith(".xml")) {
                    out += Item(item.id, "$folder/${item.name}", false)
                }
            }
        }
        walk(root, "")
        return out.sortedBy { it.name }
    }

    fun export(root: String, target: Uri) {
        val skip = Docs.getDocumentId(target)
        ZipOutputStream(resolver.openOutputStream(target, "wt")!!).use { zip ->
            fun walk(id: String, prefix: String) {
                val list = children(id)
                val module = list.any { it.name.startsWith("build.gradle") }
                for (item in list) {
                    if (item.id == skip) continue
                    if (item.dir) {
                        if (item.name != ".gradle" && !(module && item.name == "build"))
                            walk(item.id, "$prefix${item.name}/")
                    } else {
                        zip.putNextEntry(ZipEntry(prefix + item.name))
                        resolver.openInputStream(uri(item.id))!!.use { it.copyTo(zip) }
                        zip.closeEntry()
                    }
                }
            }
            walk(root, "")
        }
    }

    /** Validates the whole archive first, then extracts it into a new folder. */
    fun import(zip: Uri, name: String): String {
        fun read(action: (ZipInputStream, ZipEntry) -> Unit) =
            ZipInputStream(resolver.openInputStream(zip)!!).use { input ->
                while (true) action(input, input.nextEntry ?: break)
            }

        val names = ArrayList<String>()
        var total = 0L
        val buffer = ByteArray(65536)
        read { input, entry ->
            val path = entry.name.removeSuffix("/")
            require('\\' !in path && path.split('/').none { it.isEmpty() || it == "." || it == ".." }) {
                "ZIP berisi path berbahaya: ${entry.name}"
            }
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                total += n
                require(total <= 500_000_000) { "Isi ZIP lebih dari 500 MB" }
            }
            names += entry.name
            require(names.size <= 5000) { "ZIP berisi lebih dari 5000 entri" }
        }
        require(names.isNotEmpty()) { "ZIP kosong atau rusak" }
        // Drop a single wrapping folder such as MyProject/.
        val top = names.first().substringBefore('/') + "/"
        val strip = if (names.all { it.startsWith(top) }) top.length else 0

        val parent = uri(Docs.getTreeDocumentId(tree))
        val root = create(parent, name, true)
        try {
            val dirs = HashMap<String, Uri>()
            read { input, entry ->
                val path = entry.name.drop(strip).removeSuffix("/")
                if (path.isNotEmpty()) {
                    var dir = root
                    var key = ""
                    val parts = path.split('/')
                    for (part in if (entry.isDirectory) parts else parts.dropLast(1)) {
                        key += "$part/"
                        dir = dirs.getOrPut(key) { create(dir, part, true) }
                    }
                    if (!entry.isDirectory) {
                        resolver.openOutputStream(create(dir, parts.last(), false))!!.use { input.copyTo(it) }
                    }
                }
            }
        } catch (e: Exception) {
            // Only the folder created above is removed.
            runCatching { Docs.deleteDocument(resolver, root) }
            throw e
        }
        return Docs.getDocumentId(root)
    }
}
