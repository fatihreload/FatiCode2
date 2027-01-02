package com.fatix.faticode

import android.app.Activity
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File

class BuildActivity : Activity() {
    private lateinit var output: TextView
    private lateinit var build: Button
    private lateinit var install: Button
    private lateinit var export: Button
    private var apk: File? = null
    private lateinit var logButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Local Build"
        output = TextView(this).apply { setTextIsSelectable(true); setPadding(32, 32, 32, 32) }
        output.text = "APK Debug untuk proyek Java + XML tanpa library."
        build = Button(this).apply { text = "Assemble Debug"; setOnClickListener { start() } }
        install = Button(this).apply { text = "Install"; isEnabled = false; setOnClickListener { install() } }
        export = Button(this).apply {
            text = "Export APK"
            isEnabled = false
            setOnClickListener {
                startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("application/vnd.android.package-archive")
                    .putExtra(Intent.EXTRA_TITLE, apk!!.name), 1)
            }
        }
        logButton = Button(this).apply {
            text = "Lihat log"
            isEnabled = false
            setOnClickListener {
                LogActivity.show(context, this@BuildActivity.intent.data!!, this@BuildActivity.intent.getStringExtra("dir")!!,
                    output.text.toString())
            }
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            addView(build)
            addView(install)
            addView(export)
            addView(logButton)
            addView(ScrollView(context).apply { addView(output) })
        })
        if (!hasStorage()) askStorage()
    }

    private fun start() {
        if (!hasStorage()) return askStorage()
        val project = projectPath(intent.getStringExtra("dir").orEmpty())
            ?: return toast("Proyek harus berada di penyimpanan perangkat")
        build.isEnabled = false
        install.isEnabled = false
        export.isEnabled = false
        logButton.isEnabled = false
        output.text = ""
        val app = applicationContext
        Thread {
            // Throwable: running out of memory must be reported, not crash the app.
            val result = runCatching {
                LocalBuild(app, project) { line -> runOnUiThread { output.append("$line\n") } }.run()
            }
            runOnUiThread {
                build.isEnabled = true
                logButton.isEnabled = true
                result.fold({
                    apk = it
                    History.add(app, "Local: berhasil, ${it.name}")
                    install.isEnabled = true
                    export.isEnabled = true
                    output.append("\nBuild Successful\n${it.name}\n${it.length() / 1024} KB\n${it.path}")
                }) { History.add(app, "Local: gagal, ${project.name}"); output.append("\nBuild gagal\n${it.message ?: it.toString()}") }
            }
        }.start()
    }

    private fun install() {
        val file = apk ?: return
        background({
            val installer = packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            val id = installer.createSession(params)
            installer.openSession(id).use { session ->
                session.openWrite("app.apk", 0, file.length()).use { out ->
                    file.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                val flags = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                val status = PendingIntent.getActivity(this, id, Intent(this, BuildActivity::class.java), flags)
                session.commit(status.intentSender)
            }
        }) {}
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, Int.MIN_VALUE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)?.let { startActivity(it) }
        } else if (status != Int.MIN_VALUE) {
            output.append(if (status == PackageInstaller.STATUS_SUCCESS) "\nTerpasang"
                else "\nInstall gagal: ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val target = data?.data ?: return
        val file = apk ?: return
        if (resultCode != RESULT_OK) return
        background({ contentResolver.openOutputStream(target)!!.use { out -> file.inputStream().use { it.copyTo(out) } } }) {
            toast("APK diekspor")
        }
    }
}
