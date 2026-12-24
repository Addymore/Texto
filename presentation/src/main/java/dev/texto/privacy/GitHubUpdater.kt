package dev.texto.privacy

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import dev.octoshrimpy.quik.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Checks GitHub Releases for Addymore/Texto and proposes an in-app download & install
 * when a newer version is published.
 */
object GitHubUpdater {

    private const val REPO_LATEST_URL = "https://api.github.com/repos/Addymore/Texto/releases/latest"
    private const val REPO_RELEASES_URL = "https://api.github.com/repos/Addymore/Texto/releases?per_page=5"
    private const val REPO_WEB_RELEASES = "https://github.com/Addymore/Texto/releases"

    private const val KEY_AUTO_CHECK = "github_auto_update_check"
    private const val KEY_LAST_CHECK_AT = "github_update_last_check_at"
    private const val KEY_SKIPPED_VERSION = "github_update_skipped_version"
    private const val CHECK_INTERVAL_MS = 24L * 60L * 60L * 1000L

    private val checking = AtomicBoolean(false)

    data class ReleaseInfo(
        val version: String,
        val title: String,
        val notes: String,
        val htmlUrl: String,
        val apkUrl: String?,
        val apkName: String?
    )

    fun autoCheckEnabled(context: Context): Boolean =
        TextoAppearance.prefs(context).getBoolean(KEY_AUTO_CHECK, true)

    fun setAutoCheckEnabled(context: Context, enabled: Boolean) {
        TextoAppearance.prefs(context).edit().putBoolean(KEY_AUTO_CHECK, enabled).apply()
    }

    fun checkIfDue(activity: Activity) {
        if (!autoCheckEnabled(activity)) return
        val last = TextoAppearance.prefs(activity).getLong(KEY_LAST_CHECK_AT, 0L)
        if (System.currentTimeMillis() - last < CHECK_INTERVAL_MS) return
        checkNow(activity, silent = true)
    }

    fun checkNow(activity: Activity, silent: Boolean = false) {
        if (!checking.compareAndSet(false, true)) {
            if (!silent) {
                Toast.makeText(activity, "Already checking for updates…", Toast.LENGTH_SHORT).show()
            }
            return
        }
        val appCtx = activity.applicationContext
        if (!silent) {
            Toast.makeText(activity, "Checking GitHub for updates…", Toast.LENGTH_SHORT).show()
        }
        Thread {
            val result = runCatching { fetchLatestRelease() }
            TextoAppearance.prefs(appCtx).edit().putLong(KEY_LAST_CHECK_AT, System.currentTimeMillis()).apply()
            checking.set(false)

            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                val release = result.getOrNull()
                if (release == null) {
                    if (!silent) {
                        Toast.makeText(activity, "Could not reach GitHub releases. Check your connection.", Toast.LENGTH_LONG).show()
                    }
                    return@runOnUiThread
                }

                val current = BuildConfig.VERSION_NAME
                val hasNewer = isNewerVersion(release.version, current)
                if (!hasNewer) {
                    if (!silent) {
                        Toast.makeText(activity, "Texto $current is up to date", Toast.LENGTH_SHORT).show()
                    }
                    return@runOnUiThread
                }

                val skipped = TextoAppearance.prefs(appCtx).getString(KEY_SKIPPED_VERSION, null)
                if (silent && skipped == release.version) return@runOnUiThread

                showUpdateDialog(activity, release, silent)
            }
        }.start()
    }

    private fun fetchLatestRelease(): ReleaseInfo? {
        val direct = fetchJsonObject(REPO_LATEST_URL)?.let { parseRelease(it) }
        if (direct != null) return direct
        val list = fetchJsonArray(REPO_RELEASES_URL) ?: return null
        for (i in 0 until list.length()) {
            val obj = list.optJSONObject(i) ?: continue
            if (obj.optBoolean("draft", false)) continue
            parseRelease(obj)?.let { return it }
        }
        return null
    }

    private fun parseRelease(obj: JSONObject): ReleaseInfo? {
        val tag = obj.optString("tag_name").trim()
        if (tag.isEmpty()) return null
        val cleanVersion = normalizeVersion(tag)
        val title = obj.optString("name").ifBlank { "Texto $cleanVersion" }
        val notes = obj.optString("body").trim()
        val htmlUrl = obj.optString("html_url").ifBlank { REPO_WEB_RELEASES }
        var apkUrl: String? = null
        var apkName: String? = null
        val assets = obj.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name")
                val url = asset.optString("browser_download_url")
                if (name.endsWith(".apk", ignoreCase = true) && url.isNotBlank()) {
                    apkUrl = url
                    apkName = name
                    break
                }
            }
        }
        return ReleaseInfo(cleanVersion, title, notes, htmlUrl, apkUrl, apkName)
    }

    private fun fetchJsonObject(endpoint: String): JSONObject? {
        val text = httpGetText(endpoint) ?: return null
        return runCatching { JSONObject(text) }.getOrNull()
    }

    private fun fetchJsonArray(endpoint: String): JSONArray? {
        val text = httpGetText(endpoint) ?: return null
        return runCatching { JSONArray(text) }.getOrNull()
    }

    private fun httpGetText(endpoint: String): String? {
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 10_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "Texto/${BuildConfig.VERSION_NAME}")
        }
        return try {
            if (conn.responseCode in 200..299) {
                conn.inputStream.bufferedReader().use { it.readText() }
            } else {
                null
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun showUpdateDialog(activity: Activity, release: ReleaseInfo, allowSkip: Boolean) {
        val notesPreview = release.notes
            .take(600)
            .ifBlank { "A new version of Texto is available on GitHub." }
        val msg = "Installed: ${BuildConfig.VERSION_NAME}\nAvailable: ${release.version}\n\n$notesPreview"

        val builder = TextoDialogs.builder(activity)
            .setTitle("Update available · ${release.version}")
            .setMessage(msg)
            .setNegativeButton("Later", null)

        if (release.apkUrl != null) {
            builder.setPositiveButton("Update now") { _, _ ->
                downloadAndInstall(activity, release)
            }
            builder.setNeutralButton(if (allowSkip) "Skip version" else "GitHub") { _, _ ->
                if (allowSkip) {
                    TextoAppearance.prefs(activity).edit().putString(KEY_SKIPPED_VERSION, release.version).apply()
                } else {
                    openUrl(activity, release.htmlUrl)
                }
            }
        } else {
            builder.setPositiveButton("Open GitHub") { _, _ ->
                openUrl(activity, release.htmlUrl)
            }
            if (allowSkip) {
                builder.setNeutralButton("Skip version") { _, _ ->
                    TextoAppearance.prefs(activity).edit().putString(KEY_SKIPPED_VERSION, release.version).apply()
                }
            }
        }
        builder.show()
    }

    private fun downloadAndInstall(activity: Activity, release: ReleaseInfo) {
        val apkUrl = release.apkUrl ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !activity.packageManager.canRequestPackageInstalls()) {
            TextoDialogs.builder(activity)
                .setTitle("Allow app installs")
                .setMessage("Enable \"Install unknown apps\" for Texto so it can install updates downloaded from GitHub.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Open settings") { _, _ ->
                    val intent = Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${activity.packageName}")
                    )
                    activity.startActivity(intent)
                }
                .show()
            return
        }

        val d = activity.resources.displayMetrics.density
        val statusText = TextView(activity).apply {
            text = "Downloading ${release.apkName ?: "Texto-${release.version}.apk"}…"
            setTextColor(TextoAppearance.readableText(activity))
            textSize = 14f
        }
        val bar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            max = 100
        }
        val wrap = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((22 * d).toInt(), (16 * d).toInt(), (22 * d).toInt(), (8 * d).toInt())
            addView(statusText)
            addView(bar, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (12 * d).toInt() })
        }
        val progressDialog = TextoDialogs.builder(activity)
            .setTitle("Updating Texto")
            .setView(wrap)
            .setCancelable(false)
            .show()

        Thread {
            val fileResult = runCatching {
                val dir = File(activity.cacheDir, "updates").apply { mkdirs() }
                dir.listFiles()?.forEach { it.delete() }
                val target = File(dir, "Texto-${release.version}.apk")
                val conn = (URL(apkUrl).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = true
                    connectTimeout = 15_000
                    readTimeout = 30_000
                    setRequestProperty("User-Agent", "Texto/${BuildConfig.VERSION_NAME}")
                }
                try {
                    if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode}")
                    val total = conn.contentLengthLong
                    conn.inputStream.use { input ->
                        FileOutputStream(target).use { output ->
                            val buf = ByteArray(16 * 1024)
                            var downloaded = 0L
                            while (true) {
                                val read = input.read(buf)
                                if (read <= 0) break
                                output.write(buf, 0, read)
                                downloaded += read
                                if (total > 0) {
                                    val pct = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                                    activity.runOnUiThread {
                                        if (!activity.isDestroyed) {
                                            bar.isIndeterminate = false
                                            bar.progress = pct
                                            statusText.text = "Downloading… $pct%"
                                        }
                                    }
                                }
                            }
                        }
                    }
                    target
                } finally {
                    conn.disconnect()
                }
            }

            activity.runOnUiThread {
                runCatching { progressDialog.dismiss() }
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                val apkFile = fileResult.getOrNull()
                if (apkFile == null || !apkFile.exists()) {
                    Toast.makeText(activity, "Download failed. Opening GitHub release instead.", Toast.LENGTH_LONG).show()
                    openUrl(activity, release.htmlUrl)
                    return@runOnUiThread
                }
                launchInstaller(activity, apkFile)
            }
        }.start()
    }

    private fun launchInstaller(activity: Activity, apkFile: File) {
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.update_provider", apkFile)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { activity.startActivity(intent) }
            .onFailure {
                Toast.makeText(activity, "Could not launch installer.", Toast.LENGTH_LONG).show()
            }
    }

    private fun openUrl(activity: Activity, url: String) {
        runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    }

    private fun normalizeVersion(raw: String): String {
        val stripped = raw.trim().removePrefix("v").removePrefix("V")
        return stripped.substringBefore('-')
    }

    internal fun isNewerVersion(remoteRaw: String, currentRaw: String): Boolean {
        val remoteParts = normalizeVersion(remoteRaw).split('.').mapNotNull { it.toIntOrNull() }
        val currentParts = normalizeVersion(currentRaw).split('.').mapNotNull { it.toIntOrNull() }
        if (remoteParts.isEmpty() || currentParts.isEmpty()) return false
        val maxLen = maxOf(remoteParts.size, currentParts.size)
        for (i in 0 until maxLen) {
            val r = remoteParts.getOrElse(i) { 0 }
            val c = currentParts.getOrElse(i) { 0 }
            if (r != c) return r > c
        }
        return false
    }
}
