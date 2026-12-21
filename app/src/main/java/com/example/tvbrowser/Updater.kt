package com.example.tvbrowser

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Safe self-update from GitHub Releases.
 *  - only https, only this repository's release assets;
 *  - the download is checked against the SHA-256 published by GitHub (when present);
 *  - the APK is installed only if it has our package name, a higher version code and
 *    the SAME signing certificate as the installed app.
 */
object Updater {
    class Release(val tag: String, val url: String, val sha256: String?, val size: Long)
    class HttpError(val code: Int) : IOException("HTTP $code")

    private const val UA = "AvMaTvBrowser-Updater"

    /** Newest release of the repository, or null when it has no APK. */
    fun latest(repo: String): Release? {
        if (!Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+").matches(repo)) return null
        val c = URL("https://api.github.com/repos/$repo/releases/latest").openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15000
            c.readTimeout = 20000
            c.setRequestProperty("Accept", "application/vnd.github+json")
            c.setRequestProperty("User-Agent", UA)
            if (c.responseCode != 200) throw HttpError(c.responseCode)
            val o = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            val tag = o.optString("tag_name")
            val assets = o.optJSONArray("assets") ?: return null
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                val name = a.optString("name")
                val url = a.optString("browser_download_url")
                if (name.endsWith(".apk", true) && url.startsWith("https://github.com/$repo/releases/download/")) {
                    val d = a.optString("digest")
                    val sha = if (d.startsWith("sha256:")) d.substring(7).lowercase() else null
                    return Release(tag, url, sha, a.optLong("size", 0))
                }
            }
            return null
        } finally {
            c.disconnect()
        }
    }

    /** True when [tag] ("v2.15") is a higher version than [current] ("2.14"). */
    fun isNewer(tag: String, current: String): Boolean {
        fun parts(s: String) = s.trim().removePrefix("v").removePrefix("V").split('.', '-')
            .map { it.takeWhile { ch -> ch.isDigit() }.toIntOrNull() ?: 0 }
        val a = parts(tag)
        val b = parts(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** Downloads to [dest] (through a .part file). Returns false when the SHA-256 does not match. */
    fun download(rel: Release, dest: File, onProgress: (Int) -> Unit): Boolean {
        val part = File(dest.path + ".part")
        val c = URL(rel.url).openConnection() as HttpURLConnection
        try {
            c.instanceFollowRedirects = true
            c.connectTimeout = 15000
            c.readTimeout = 30000
            c.setRequestProperty("User-Agent", UA)
            if (c.responseCode != 200) throw HttpError(c.responseCode)
            val total = if (c.contentLengthLong > 0) c.contentLengthLong else rel.size
            val md = MessageDigest.getInstance("SHA-256")
            var done = 0L
            var shown = -1
            c.inputStream.use { inp ->
                part.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = inp.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        md.update(buf, 0, n)
                        done += n
                        if (total > 0) {
                            val p = (done * 100 / total).toInt().coerceIn(0, 100)
                            if (p / 10 != shown / 10) { shown = p; onProgress(p) }
                        }
                    }
                }
            }
            val hex = md.digest().joinToString("") { "%02x".format(it) }
            if (rel.sha256 != null && rel.sha256 != hex) { part.delete(); return false }
            dest.delete()
            if (!part.renameTo(dest)) { part.delete(); throw IOException("rename") }
            return true
        } catch (e: Exception) {
            part.delete()
            throw e
        } finally {
            c.disconnect()
        }
    }

    private fun code(p: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= 28) p.longVersionCode else @Suppress("DEPRECATION") p.versionCode.toLong()

    private fun certs(p: PackageInfo): Set<String> {
        val sigs = (if (Build.VERSION.SDK_INT >= 28) p.signingInfo?.apkContentsSigners else null)
            ?: @Suppress("DEPRECATION") p.signatures
        return sigs?.map { s -> MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) } }?.toSet()
            ?: emptySet()
    }

    /** The downloaded APK is the companion app [pkg], signed with exactly the pinned certificate [certSha256]. */
    @Suppress("DEPRECATION")
    fun trustedCompanion(ctx: Context, apk: File, pkg: String, certSha256: String): Boolean {
        return try {
            val flags = if (Build.VERSION.SDK_INT >= 28) (PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES) else PackageManager.GET_SIGNATURES
            val arch = ctx.packageManager.getPackageArchiveInfo(apk.path, flags) ?: return false
            arch.packageName == pkg && certs(arch) == setOf(certSha256)
        } catch (e: Exception) {
            false
        }
    }

    /** The downloaded APK is ours, newer, and signed with the same key as the installed app. */
    @Suppress("DEPRECATION")
    fun trusted(ctx: Context, apk: File): Boolean {
        return try {
            val pm = ctx.packageManager
            val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
            val arch = pm.getPackageArchiveInfo(apk.path, flags) ?: return false
            if (arch.packageName != ctx.packageName) return false
            val cur = pm.getPackageInfo(ctx.packageName, flags)
            val a = certs(arch)
            a.isNotEmpty() && a == certs(cur) && code(arch) > code(cur)
        } catch (e: Exception) {
            false
        }
    }
}
