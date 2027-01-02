package com.fatix.faticode

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.provider.DocumentsContract as Docs
import android.text.InputType
import android.util.Base64
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.util.zip.ZipInputStream
import org.json.JSONArray
import org.json.JSONObject

private const val BRANCH = "faticode"
private const val WORKFLOW_PATH = ".github/workflows/faticode.yml"
class GitHubActivity : Activity() {
    private class Source(val path: String, val id: String)

    private val tree by lazy { intent.data!! }
    private val dir by lazy { intent.getStringExtra("dir")!! }
    private val prefs by lazy { getSharedPreferences("github", MODE_PRIVATE) }
    private lateinit var output: TextView
    private val buttons = ArrayList<Button>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "GitHub Build"
        output = TextView(this).apply { setTextIsSelectable(true); setPadding(32, 32, 32, 32) }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; fitsSystemWindows = true }
        fun button(label: String, action: () -> Unit) {
            val b = Button(this).apply { text = label; setOnClickListener { action() } }
            buttons += b
            root.addView(b)
        }
        button("Token GitHub") { editToken() }
        button("Pratinjau tampilan") { preview() }
        button("Push & Build") { choose() }
        button("Setup signing release") { signingSetup() }
        button("Status / Riwayat") { history() }
        button("Log build terakhir") { log() }
        button("Unduh APK") { download() }
        root.addView(ScrollView(this).apply { addView(output) })
        setContentView(root)
        output.text = "Token classic dengan scope repo dan workflow. Proyek dikirim ke branch $BRANCH."
    }

    private fun <T> run(work: (GitHub) -> T, done: (T) -> Unit) {
        val token = Secret.load(this) ?: return editToken()
        buttons.forEach { it.isEnabled = false }
        output.text = "Memproses..."
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        Thread {
            val result = runCatching { work(GitHub(token)) }
            runOnUiThread {
                buttons.forEach { it.isEnabled = true }
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                result.fold(done) { output.text = "Gagal: ${it.message}" }
            }
        }.start()
    }

    private fun editToken() {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        AlertDialog.Builder(this).setTitle("Personal Access Token").setView(input)
            .setPositiveButton("Simpan") { _, _ ->
                val value = input.text.toString().trim()
                if (value.isNotEmpty()) Secret.save(this, value)
            }
            .setNeutralButton("Hapus token") { _, _ -> Secret.clear(this) }
            .setNegativeButton("Batal", null).show()
    }

    private fun preview() {
        output.text = "Mencari layout..."
        background({ Files(contentResolver, tree).layouts(dir) }) { layouts ->
            if (layouts.isEmpty()) {
                output.text = "Tidak ada layout XML. Tampilan yang dibuat lewat kode atau Compose " +
                    "baru terlihat setelah dibuild."
            } else {
                output.text = "${layouts.size} layout ditemukan."
                AlertDialog.Builder(this).setTitle("Pilih layout")
                    .setItems(layouts.map { it.name }.toTypedArray()) { _, i ->
                        startActivity(Intent(this, DesignerActivity::class.java)
                            .setData(Docs.buildDocumentUriUsingTree(tree, layouts[i].id))
                            .putExtra("name", layouts[i].name.substringAfterLast('/')))
                    }.show()
            }
        }
    }

    private fun choose() = ask("Nama repository", prefs.getString(dir, "").orEmpty()) { repo ->
        if (!repo.matches(Regex("[A-Za-z0-9._-]+"))) return@ask toast("Nama repository tidak valid")
        background({ collect() }) { files ->
            AlertDialog.Builder(this)
                .setMessage("Kirim ${files.size} file ke repository $repo, branch $BRANCH?")
                .setPositiveButton("Lanjut") { _, _ ->
                    AlertDialog.Builder(this).setItems(arrayOf("Debug APK", "Release APK", "Release AAB")) { _, kind ->
                        prefs.edit().putString(dir, repo).apply()
                        push(repo, files, kind)
                    }.show()
                }
                .setNegativeButton("Batal", null).show()
        }
    }

    private fun collect(): List<Source> {
        val out = ArrayList<Source>()
        fun walk(id: String, prefix: String) {
            val children = ArrayList<Array<String>>()
            val columns = arrayOf(Docs.Document.COLUMN_DOCUMENT_ID, Docs.Document.COLUMN_DISPLAY_NAME,
                Docs.Document.COLUMN_MIME_TYPE)
            checkNotNull(contentResolver.query(Docs.buildChildDocumentsUriUsingTree(tree, id), columns, null, null, null)) {
                "Folder tidak bisa dibaca"
            }.use { while (it.moveToNext()) children += arrayOf(it.getString(0), it.getString(1), it.getString(2)) }
            val module = children.any { it[1].startsWith("build.gradle") }
            for ((child, name, mime) in children) {
                if (mime == Docs.Document.MIME_TYPE_DIR) {
                    if (name !in setOf(".git", ".gradle", ".idea") && !(module && name == "build")) walk(child, "$prefix$name/")
                } else if (name != "local.properties" && !name.endsWith(".jks") && !name.endsWith(".keystore")) {
                    out += Source(prefix + name, child)
                    require(out.size <= 500) { "Lebih dari 500 file" }
                }
            }
        }
        walk(dir, "")
        require(out.any { it.path.startsWith("settings.gradle") }) { "Ini bukan folder utama proyek Gradle" }
        return out
    }

    private fun push(repo: String, files: List<Source>, kind: Int) = run({ gh ->
        val owner = gh.json("GET", "/user").getString("login")
        val base = "/repos/$owner/$repo"
        val info = try {
            gh.json("GET", base)
        } catch (e: HttpError) {
            if (e.code != 404) throw e
            gh.json("POST", "/user/repos", JSONObject().put("name", repo).put("private", true).put("auto_init", true))
        }
        fun head(branch: String) = try {
            gh.json("GET", "$base/git/ref/heads/$branch").getJSONObject("object").getString("sha")
        } catch (e: HttpError) {
            if (e.code != 404) throw e
            null
        }
        val old = head(BRANCH)
        val parent = old ?: checkNotNull(head(info.getString("default_branch"))) { "Repository masih kosong" }
        val entries = JSONArray()
        fun add(path: String, data: ByteArray) {
            require(data.size <= 10_000_000) { "$path lebih dari 10 MB" }
            val blob = gh.json("POST", "$base/git/blobs", JSONObject()
                .put("content", Base64.encodeToString(data, Base64.NO_WRAP)).put("encoding", "base64"))
            entries.put(JSONObject().put("path", path).put("type", "blob").put("sha", blob.getString("sha"))
                .put("mode", if (path == "gradlew") "100755" else "100644"))
        }
        // A project's own workflow is kept for debug builds only.
        val keep = kind == 0 && files.any { it.path == WORKFLOW_PATH }
        files.filter { keep || it.path != WORKFLOW_PATH }.forEachIndexed { i, file ->
            runOnUiThread { output.text = "Mengunggah ${i + 1}/${files.size}. Tetap di layar ini." }
            val uri = Docs.buildDocumentUriUsingTree(tree, file.id)
            add(file.path, contentResolver.openInputStream(uri)!!.use { it.readBytes() })
        }
        if (!keep) add(WORKFLOW_PATH, listOf(WORKFLOW_DEBUG, WORKFLOW_RELEASE, WORKFLOW_BUNDLE)[kind].encodeToByteArray())
        val newTree = gh.json("POST", "$base/git/trees", JSONObject().put("tree", entries)).getString("sha")
        val commit = gh.json("POST", "$base/git/commits", JSONObject().put("message", "Build dari FatiCode")
            .put("tree", newTree).put("parents", JSONArray().put(parent))).getString("sha")
        if (old == null) gh.json("POST", "$base/git/refs", JSONObject().put("ref", "refs/heads/$BRANCH").put("sha", commit))
        else gh.json("PATCH", "$base/git/refs/heads/$BRANCH", JSONObject().put("sha", commit))
        "Terkirim. Build dimulai. Ketuk Status / Riwayat beberapa saat lagi."
    }) {
        History.add(this, "GitHub ${listOf("Debug", "Release", "AAB")[kind]}: terkirim ke $repo")
        output.text = it
    }

    private fun repoPath(gh: GitHub): String {
        val repo = checkNotNull(prefs.getString(dir, null)) { "Lakukan Push & Build dulu" }
        return "/repos/${gh.json("GET", "/user").getString("login")}/$repo"
    }

    private fun runs(gh: GitHub, base: String, query: String = ""): List<JSONObject> {
        val array = gh.json("GET", "$base/actions/runs?branch=$BRANCH&per_page=5$query").getJSONArray("workflow_runs")
        return List(array.length()) { array.getJSONObject(it) }
    }

    private fun history() = run({ gh ->
        runs(gh, repoPath(gh)).joinToString("\n\n") {
            val result = if (it.getString("status") == "completed") it.getString("conclusion") else it.getString("status")
            "#${it.getInt("run_number")}  $result\n${it.getString("created_at")}"
        }.ifEmpty { "Belum ada build" }
    }) { output.text = it }

    private fun log() = run({ gh ->
        val base = repoPath(gh)
        val latest = checkNotNull(runs(gh, base).firstOrNull()) { "Belum ada build" }
        val jobs = gh.json("GET", "$base/actions/runs/${latest.getLong("id")}/jobs").getJSONArray("jobs")
        check(jobs.length() > 0) { "Job belum dimulai" }
        val job = jobs.getJSONObject(0)
        check(job.getString("status") == "completed") { "Log tersedia setelah build selesai" }
        val lines = gh.bytes("GET", "$base/actions/jobs/${job.getLong("id")}/logs").decodeToString().lines()
        lines.joinToString("\n") { it.replaceFirst(Regex("^\\S+Z "), "") }
    }) {
        output.text = "Log dibuka."
        LogActivity.show(this, tree, dir, it)
    }

    private fun apk() = File(cacheDir, "build.apk")

    private fun download() = run({ gh ->
        val base = repoPath(gh)
        val good = checkNotNull(runs(gh, base, "&status=success").firstOrNull()) { "Belum ada build yang berhasil" }
        val list = gh.json("GET", "$base/actions/runs/${good.getLong("id")}/artifacts").getJSONArray("artifacts")
        check(list.length() > 0) { "Artifact tidak ada atau sudah kedaluwarsa" }
        val zip = gh.bytes("GET", "$base/actions/artifacts/${list.getJSONObject(0).getLong("id")}/zip")
        ZipInputStream(zip.inputStream()).use { input ->
            var entry = input.nextEntry
            while (entry != null && !entry.name.endsWith(".apk") && !entry.name.endsWith(".aab")) entry = input.nextEntry
            val found = checkNotNull(entry) { "APK/AAB tidak ditemukan" }
            extension = found.name.substringAfterLast('.')
            // Fixed destination name: the zip entry path is never used on disk.
            apk().outputStream().use { input.copyTo(it) }
        }
        good.getInt("run_number")
    }) { number ->
        output.text = "Hasil build #$number siap. Pilih lokasi simpan."
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(if (extension == "apk") "application/vnd.android.package-archive" else "application/octet-stream")
            .putExtra(Intent.EXTRA_TITLE, "faticode-build-$number.$extension"), 1)
    }

    private var extension = "apk"
    private var keystore = ByteArray(0)
    private var secrets = mapOf<String, String>()

    private fun signingSetup() {
        if (prefs.getString(dir, null) == null) return toast("Lakukan Push & Build dulu, agar repository ada")
        AlertDialog.Builder(this).setItems(arrayOf("Buat keystore baru", "Pakai keystore yang ada")) { _, which ->
            if (which == 1) {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 3)
            } else form(listOf("Alias" to false, "Password (min. 6)" to true, "Ulangi password" to true)) { v ->
                if (v[0].isBlank() || v[1].length < 6 || v[1] != v[2]) return@form toast("Alias kosong atau password tidak cocok")
                background({ Signing.newKeystore(v[0], v[1].toCharArray(), "FatiCode") }) {
                    keystore = it
                    secrets = mapOf("KEY_ALIAS" to v[0], "KEYSTORE_PASSWORD" to v[1], "KEY_PASSWORD" to v[1])
                    toast("Simpan keystore ini baik-baik. Tanpanya aplikasi tidak bisa diperbarui.")
                    startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE).setType("application/octet-stream")
                        .putExtra(Intent.EXTRA_TITLE, "release-keystore.p12"), 2)
                }
            }
        }.show()
    }

    private fun form(fields: List<Pair<String, Boolean>>, done: (List<String>) -> Unit) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(48, 0, 48, 0) }
        val inputs = fields.map { (label, secret) ->
            EditText(this).apply {
                hint = label
                inputType = InputType.TYPE_CLASS_TEXT or
                    if (secret) InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                box.addView(this)
            }
        }
        AlertDialog.Builder(this).setTitle("Keystore").setView(box)
            .setPositiveButton("OK") { _, _ -> done(inputs.map { it.text.toString() }) }
            .setNegativeButton("Batal", null).show()
    }

    private fun askExisting() = form(listOf("Alias" to false, "Password keystore" to true,
        "Password key (kosong = sama)" to true)) { v ->
        val keyPassword = v[2].ifEmpty { v[1] }
        background({
            // Android cannot open JKS (magic FEEDFEED), so only other keystores are checked here.
            if (keystore[0] != 0xFE.toByte()) {
                val store = java.security.KeyStore.getInstance("PKCS12",
                    org.bouncycastle.jce.provider.BouncyCastleProvider())
                store.load(keystore.inputStream(), v[1].toCharArray())
                checkNotNull(store.getKey(v[0], keyPassword.toCharArray())) { "Alias tidak ditemukan" }
            }
        }) {
            secrets = mapOf("KEY_ALIAS" to v[0], "KEYSTORE_PASSWORD" to v[1], "KEY_PASSWORD" to keyPassword)
            uploadSecrets()
        }
    }

    private fun uploadSecrets() {
        val all = secrets + ("KEYSTORE_BASE64" to Base64.encodeToString(keystore, Base64.NO_WRAP))
        run({ gh ->
            val base = repoPath(gh)
            val key = gh.json("GET", "$base/actions/secrets/public-key")
            val recipient = Base64.decode(key.getString("key"), Base64.DEFAULT)
            for ((name, value) in all) {
                val sealed = Signing.seal(value.encodeToByteArray(), recipient)
                gh.bytes("PUT", "$base/actions/secrets/$name", JSONObject()
                    .put("encrypted_value", Base64.encodeToString(sealed, Base64.NO_WRAP))
                    .put("key_id", key.getString("key_id")))
            }
        }) {
            secrets = emptyMap()
            keystore = ByteArray(0)
            output.text = "Signing tersimpan di GitHub Secrets. Sekarang Push & Build lalu pilih Release."
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val target = data?.data ?: return
        if (resultCode != RESULT_OK) return
        when (requestCode) {
            1 -> background({
                contentResolver.openOutputStream(target)!!.use { out -> apk().inputStream().use { it.copyTo(out) } }
            }) { output.text = "Tersimpan (${apk().length() / 1024} KB)." }
            2 -> background({ contentResolver.openOutputStream(target)!!.use { it.write(keystore) } }) { uploadSecrets() }
            3 -> background({ contentResolver.openInputStream(target)!!.use { it.readBytesLimited(35_000) } }) {
                if (it.isEmpty()) toast("File keystore kosong") else { keystore = it; askExisting() }
            }
        }
    }
}
