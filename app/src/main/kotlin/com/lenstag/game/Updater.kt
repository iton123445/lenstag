package com.lenstag.game

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import com.lenstag.core.Updates
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Checks the game's GitHub Releases page for a newer build, downloads its APK
 * and hands it to Android's installer. Your name and outfit scan are kept,
 * because the new version installs over the old one (same signing key).
 */
class Updater(private val activity: Activity) {
    data class Release(val tag: String, val build: Int, val apkUrl: String, val sizeBytes: Long)

    companion object {
        private const val TAG = "Updater"
        private const val APK_NAME = "LensTag.apk"
    }

    private val main = Handler(Looper.getMainLooper())

    /** Calls [onNewer] on the main thread only when a newer build than this one exists. */
    fun checkForUpdate(onNewer: (Release) -> Unit) {
        Thread({
            try {
                val json = httpGet("https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases/latest")
                val obj = JSONObject(json)
                val tag = obj.getString("tag_name")
                if (!Updates.isNewer(tag, BuildConfig.VERSION_CODE)) return@Thread
                val assets = obj.getJSONArray("assets")
                for (i in 0 until assets.length()) {
                    val a = assets.getJSONObject(i)
                    if (a.getString("name") == APK_NAME) {
                        val release = Release(
                            tag, Updates.buildNumber(tag) ?: 0,
                            a.getString("browser_download_url"), a.optLong("size"),
                        )
                        main.post { onNewer(release) }
                        return@Thread
                    }
                }
            } catch (e: Exception) {
                // No internet, GitHub busy...: just try again next time the app opens.
                Log.i(TAG, "update check failed: ${e.message}")
            }
        }, "update-check").start()
    }

    /** True when Android lets this app install updates; otherwise opens the setting to allow it. */
    fun ensureInstallAllowed(): Boolean {
        if (Build.VERSION.SDK_INT < 26 || activity.packageManager.canRequestPackageInstalls()) return true
        activity.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}")),
        )
        return false
    }

    /** Downloads the APK, reporting 0..100 progress, then opens the installer. */
    fun downloadAndInstall(release: Release, onProgress: (Int) -> Unit, onError: (String) -> Unit) {
        Thread({
            try {
                val dir = File(activity.cacheDir, "updates").apply { mkdirs() }
                dir.listFiles()?.forEach { it.delete() }
                val file = File(dir, "LensTag-${release.build}.apk")
                download(release.apkUrl, file, release.sizeBytes) { p -> main.post { onProgress(p) } }
                main.post { install(file) }
            } catch (e: Exception) {
                Log.w(TAG, "download failed", e)
                main.post { onError(e.message ?: "download failed") }
            }
        }, "update-download").start()
    }

    private fun install(file: File) {
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.files", file)
        activity.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    private fun open(url: String): HttpURLConnection {
        // Follow GitHub's redirects to its file servers by hand, so they always work.
        var current = url
        repeat(5) {
            val c = URL(current).openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 10_000
            c.readTimeout = 20_000
            c.setRequestProperty("User-Agent", "LensTag-Android")
            c.setRequestProperty("Accept", "application/vnd.github+json, application/octet-stream")
            val code = c.responseCode
            if (code in 300..399) {
                current = c.getHeaderField("Location") ?: throw IllegalStateException("redirect without location")
                c.disconnect()
            } else if (code == 200) {
                return c
            } else {
                c.disconnect()
                throw IllegalStateException("server answered $code")
            }
        }
        throw IllegalStateException("too many redirects")
    }

    private fun httpGet(url: String): String = open(url).let { c ->
        try {
            c.inputStream.bufferedReader().readText()
        } finally {
            c.disconnect()
        }
    }

    private fun download(url: String, target: File, expected: Long, onProgress: (Int) -> Unit) {
        val c = open(url)
        try {
            val total = if (c.contentLengthLong > 0) c.contentLengthLong else expected
            var done = 0L
            var lastPct = -1
            c.inputStream.use { input ->
                target.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (total > 0) {
                            val pct = (done * 100 / total).toInt()
                            if (pct != lastPct) { lastPct = pct; onProgress(pct) }
                        }
                    }
                }
            }
            if (total > 0 && done < total) throw IllegalStateException("download incomplete")
        } finally {
            c.disconnect()
        }
    }
}
