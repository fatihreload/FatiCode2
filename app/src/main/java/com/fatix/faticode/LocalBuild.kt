package com.fatix.faticode

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.android.apksig.ApkSigner
import com.android.tools.r8.CompilationMode
import com.android.tools.r8.D8
import com.android.tools.r8.D8Command
import com.android.tools.r8.OutputMode
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.eclipse.jdt.core.compiler.batch.BatchCompiler

/** Debug APK builder for Java + XML projects without external libraries. */
class LocalBuild(private val context: Context, private val project: File, private val log: (String) -> Unit) {
    fun run(): File {
        val main = File(project, "app/src/main")
        val manifest = File(main, "AndroidManifest.xml")
        require(manifest.isFile) { "app/src/main/AndroidManifest.xml tidak ditemukan" }
        val gradle = listOf("app/build.gradle.kts", "app/build.gradle")
            .map { File(project, it) }.firstOrNull { it.isFile }?.readText().orEmpty()
        require(!Regex("(?m)^\\s*(implementation|api)\\b").containsMatchIn(gradle)) {
            "Library belum didukung Local Build. Gunakan GitHub Build."
        }
        val sources = File(main, "java").walk().filter { it.isFile }.toList()
        require(sources.none { it.extension == "kt" }) { "Kotlin belum didukung Local Build. Gunakan GitHub Build." }

        fun value(key: String) = Regex("\\b$key\\s*=?\\s*[\"']?([\\w.]+)").find(gradle)?.groupValues?.get(1)
        var xml = manifest.readText()
        val declared = Regex("<manifest[^>]*\\spackage=\"([^\"]+)\"").find(xml)?.groupValues?.get(1)
        val pkg = requireNotNull(value("applicationId") ?: value("namespace") ?: declared) { "applicationId tidak ditemukan" }

        val work = File(context.cacheDir, "build")
        work.deleteRecursively()
        val gen = File(work, "gen").apply { mkdirs() }
        val classes = File(work, "classes").apply { mkdirs() }
        val dex = File(work, "dex").apply { mkdirs() }
        val androidJar = File(context.filesDir, "android.jar")
        context.assets.open("android.jar").use { input -> androidJar.outputStream().use { input.copyTo(it) } }

        val packaged = File(work, "AndroidManifest.xml")
        if (declared == null) xml = xml.replaceFirst("<manifest", "<manifest package=\"${value("namespace") ?: pkg}\"")
        packaged.writeText(xml)

        log("1/4 Resource (aapt2)")
        val base = File(work, "base.apk")
        val link = mutableListOf("link", "-I", androidJar.path, "--manifest", packaged.path, "-o", base.path,
            "--java", gen.path, "--debug-mode", "--rename-manifest-package", pkg,
            "--min-sdk-version", "26", "--target-sdk-version", value("targetSdk") ?: "34",
            "--version-code", value("versionCode") ?: "1", "--version-name", value("versionName") ?: "1.0")
        val res = File(main, "res")
        if (res.isDirectory) {
            val compiled = File(work, "res.zip")
            aapt2("compile", "--dir", res.path, "-o", compiled.path)
            link += compiled.path
        }
        File(main, "assets").let { if (it.isDirectory) link += listOf("-A", it.path) }
        aapt2(*link.toTypedArray())

        log("2/4 Kompilasi Java (ECJ)")
        val java = (sources + gen.walk()).filter { it.isFile && it.extension == "java" }.map { it.path }
        require(java.isNotEmpty()) { "Tidak ada file Java" }
        val messages = StringWriter()
        val writer = PrintWriter(messages)
        val args = listOf("-1.8", "-proc:none", "-nowarn", "-encoding", "UTF-8",
            "-bootclasspath", androidJar.path, "-d", classes.path) + java
        val ok = BatchCompiler.compile(args.toTypedArray(), writer, writer, null)
        writer.flush()
        check(ok) { "Kompilasi gagal:\n$messages" }

        log("3/4 DEX (D8)")
        D8.run(D8Command.builder()
            .addProgramFiles(classes.walk().filter { it.extension == "class" }.map { it.toPath() }.toList())
            .addLibraryFiles(androidJar.toPath())
            .setMinApiLevel(26)
            .setMode(CompilationMode.DEBUG)
            .setOutput(dex.toPath(), OutputMode.DexIndexed)
            .build())

        log("4/4 Packaging dan signing")
        val unsigned = File(work, "unsigned.apk")
        ZipOutputStream(unsigned.outputStream()).use { zip ->
            fun put(name: String, data: ByteArray) {
                val entry = ZipEntry(name)
                // resources.arsc must stay uncompressed; apksig aligns it.
                if (name == "resources.arsc") {
                    entry.method = ZipEntry.STORED
                    entry.size = data.size.toLong()
                    entry.crc = CRC32().apply { update(data) }.value
                }
                zip.putNextEntry(entry)
                zip.write(data)
                zip.closeEntry()
            }
            ZipFile(base).use { source ->
                for (e in source.entries()) put(e.name, source.getInputStream(e).use { it.readBytes() })
            }
            dex.listFiles().orEmpty().forEach { put(it.name, it.readBytes()) }
        }
        val out = File(context.filesDir, "builds/$pkg-debug.apk")
        out.parentFile!!.mkdirs()
        sign(unsigned, out)
        return out
    }

    private fun aapt2(vararg args: String) {
        val binary = context.applicationInfo.nativeLibraryDir + "/libaapt2.so"
        val process = ProcessBuilder(listOf(binary) + args).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor() == 0) { "aapt2 ${args[0]} gagal:\n$output" }
    }

    private fun sign(input: File, output: File) {
        val alias = "faticode_debug"
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!store.containsAlias(alias)) {
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore").run {
                initialize(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                    .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA512)
                    .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1).build())
                generateKeyPair()
            }
        }
        val signer = ApkSigner.SignerConfig.Builder("debug", store.getKey(alias, null) as PrivateKey,
            listOf(store.getCertificate(alias) as X509Certificate)).build()
        ApkSigner.Builder(listOf(signer)).setInputApk(input).setOutputApk(output).setMinSdkVersion(26)
            .setV1SigningEnabled(false).setV2SigningEnabled(true).build().sign()
    }
}
