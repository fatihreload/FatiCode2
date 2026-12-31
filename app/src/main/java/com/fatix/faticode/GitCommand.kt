package com.fatix.faticode

import java.io.ByteArrayOutputStream
import java.io.File
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.storage.file.FileRepositoryBuilder
import org.eclipse.jgit.transport.URIish
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider

/** The subset of git that the terminal supports, backed by JGit. */
object GitCommand {
    private const val HELP = "git init | clone <url> [folder] | status | add <path> | commit -m \"pesan\" | " +
        "log | diff [--cached] | branch [nama] | checkout <nama> | pull | push | " +
        "remote add <nama> <url> | config user.name|user.email <nilai>"

    // The GitHub token is only ever offered to https://github.com.
    private fun login(url: String?, token: String?) =
        if (token != null && url?.startsWith("https://github.com/") == true)
            UsernamePasswordCredentialsProvider("x-access-token", token) else null

    fun run(args: List<String>, cwd: File, token: String?): String {
        val arg = args.getOrNull(1)
        when (args.firstOrNull()) {
            null, "help" -> return HELP
            "init" -> {
                Git.init().setDirectory(cwd).call().close()
                return "Repository dibuat di $cwd"
            }
            "clone" -> {
                requireNotNull(arg) { HELP }
                val name = args.getOrNull(2) ?: arg.trimEnd('/').substringAfterLast('/').removeSuffix(".git")
                Git.cloneRepository().setURI(arg).setDirectory(File(cwd, name))
                    .setCredentialsProvider(login(arg, token)).call().close()
                return "Selesai clone ke $name"
            }
        }
        val builder = FileRepositoryBuilder().findGitDir(cwd)
        requireNotNull(builder.gitDir) { "Bukan repository Git. Jalankan: git init" }
        return builder.build().use { repo ->
            val git = Git(repo)
            fun url(key: String) = repo.config.getString("remote", "origin", key)
            val push = url("pushurl") ?: url("url")
            when (args[0]) {
                "status" -> {
                    val s = git.status().call()
                    val groups = listOf("Baru (staged)" to s.added, "Diubah (staged)" to s.changed,
                        "Dihapus (staged)" to s.removed, "Diubah" to s.modified, "Hilang" to s.missing,
                        "Belum dilacak" to s.untracked, "Konflik" to s.conflicting)
                    "Branch ${repo.branch}\n" + groups.filter { it.second.isNotEmpty() }.joinToString("\n") {
                        "${it.first}:\n  " + it.second.sorted().joinToString("\n  ")
                    }.ifEmpty { "Bersih" }
                }
                "add" -> {
                    val path = requireNotNull(arg) { HELP }
                    git.add().addFilepattern(path).call()
                    git.add().setUpdate(true).addFilepattern(path).call()
                    "OK"
                }
                "commit" -> {
                    require(arg == "-m" && args.size > 2) { HELP }
                    git.commit().setMessage(args[2]).call().name.take(7)
                }
                "log" -> git.log().setMaxCount(20).call().joinToString("\n") {
                    "${it.name.take(7)} ${it.authorIdent.name}: ${it.shortMessage}"
                }
                "diff" -> ByteArrayOutputStream().also {
                    git.diff().setCached(arg == "--cached").setOutputStream(it).call()
                }.toString("UTF-8").ifEmpty { "Tidak ada perbedaan" }
                "branch" -> if (arg == null) {
                    git.branchList().call().joinToString("\n") { it.name.removePrefix("refs/heads/") }
                } else {
                    git.branchCreate().setName(arg).call()
                    "Branch $arg dibuat"
                }
                "checkout" -> {
                    git.checkout().setName(requireNotNull(arg) { HELP }).call()
                    "Pindah ke $arg"
                }
                "pull" -> {
                    val ok = git.pull().setCredentialsProvider(login(url("url"), token)).call().isSuccessful
                    if (ok) "Pull berhasil" else "Pull gagal atau konflik, cek git status"
                }
                "push" -> git.push().setCredentialsProvider(login(push, token)).call()
                    .flatMap { it.remoteUpdates }
                    .joinToString("\n") { "${it.remoteName}: ${it.status} ${it.message.orEmpty()}" }
                "remote" -> {
                    require(arg == "add" && args.size > 3) { HELP }
                    git.remoteAdd().setName(args[2]).setUri(URIish(args[3])).call()
                    "OK"
                }
                "config" -> {
                    require(args.size > 2 && arg in setOf("user.name", "user.email")) { HELP }
                    repo.config.setString("user", null, arg!!.substringAfter('.'), args[2])
                    repo.config.save()
                    "OK"
                }
                else -> HELP
            }
        }
    }
}
