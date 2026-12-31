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
private val WORKFLOW = """
name: FatiCode Cloud Build
on:
  push:
    branches: [faticode]
jobs:
  build:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: '17'
      - uses: gradle/actions/setup-gradle@v4
        with:
          gradle-version: '8.9'
      - run: if [ -f gradlew ]; then sh gradlew assembleDebug; else gradle assembleDebug; fi
      - uses: actions/upload-artifact@v4
        with:
          name: apk
          path: '**/build/outputs/apk/debug/*.apk'
          if-no-files-found: error
""".trimStart()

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
        button("Push & Build") { choose() }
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

    private fun choose() = ask("Nama repository", prefs.getString(dir, "").orEmpty()) { repo ->
        if (!repo.matches(Regex("[A-Za-z0-9._-]+"))) return@ask toast("Nama repository tidak valid")
        background({ collect() }) { files ->
            AlertDialog.Builder(this)
                .setMessage("Kirim ${files.size} file ke repository $repo, branch $BRANCH?")
                .setPositiveButton("Kirim") { _, _ -> prefs.edit().putString(dir, repo).apply(); push(repo, files) }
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

    private fun push(repo: String, files: List<Source>) = run({ gh ->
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
        files.forEachIndexed { i, file ->
            runOnUiThread { output.text = "Mengunggah ${i + 1}/${files.size}. Tetap di layar ini." }
            val uri = Docs.buildDocumentUriUsingTree(tree, file.id)
            add(file.path, contentResolver.openInputStream(uri)!!.use { it.readBytes() })
        }
        if (files.none { it.path == WORKFLOW_PATH }) add(WORKFLOW_PATH, WORKFLOW.encodeToByteArray())
        val newTree = gh.json("POST", "$base/git/trees", JSONObject().put("tree", entries)).getString("sha")
        val commit = gh.json("POST", "$base/git/commits", JSONObject().put("message", "Build dari FatiCode")
            .put("tree", newTree).put("parents", JSONArray().put(parent))).getString("sha")
        if (old == null) gh.json("POST", "$base/git/refs", JSONObject().put("ref", "refs/heads/$BRANCH").put("sha", commit))
        else gh.json("PATCH", "$base/git/refs/heads/$BRANCH", JSONObject().put("sha", commit))
        "Terkirim. Build dimulai. Ketuk Status / Riwayat beberapa saat lagi."
    }) { output.text = it }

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
        val errors = lines.filter { "e: " in it || "error:" in it || "FAILURE" in it || "What went wrong" in it }
        "ERROR:\n" + errors.take(40).joinToString("\n") + "\n\nAKHIR LOG:\n" + lines.takeLast(80).joinToString("\n")
    }) { output.text = it }

    private fun apk() = File(cacheDir, "build.apk")

    private fun download() = run({ gh ->
        val base = repoPath(gh)
        val good = checkNotNull(runs(gh, base, "&status=success").firstOrNull()) { "Belum ada build yang berhasil" }
        val list = gh.json("GET", "$base/actions/runs/${good.getLong("id")}/artifacts").getJSONArray("artifacts")
        check(list.length() > 0) { "Artifact tidak ada atau sudah kedaluwarsa" }
        val zip = gh.bytes("GET", "$base/actions/artifacts/${list.getJSONObject(0).getLong("id")}/zip")
        ZipInputStream(zip.inputStream()).use { input ->
            var entry = input.nextEntry
            while (entry != null && !entry.name.endsWith(".apk")) entry = input.nextEntry
            checkNotNull(entry) { "APK tidak ditemukan" }
            // Fixed destination name: the zip entry path is never used on disk.
            apk().outputStream().use { input.copyTo(it) }
        }
        good.getInt("run_number")
    }) { number ->
        output.text = "APK build #$number siap. Pilih lokasi simpan."
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/vnd.android.package-archive")
            .putExtra(Intent.EXTRA_TITLE, "faticode-build-$number.apk"), 1)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val target = data?.data ?: return
        if (resultCode != RESULT_OK) return
        background({
            contentResolver.openOutputStream(target)!!.use { out -> apk().inputStream().use { it.copyTo(out) } }
        }) {
            output.text = "APK tersimpan (${apk().length() / 1024} KB). Buka lewat file manager untuk memasang."
        }
    }
}
