package dev.texto.privacy

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import dev.octoshrimpy.quik.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Checks GitHub Releases for Addymore/Texto and notifies the user with release notes
 * and a one-tap link to download the update (F-Droid compliant: no REQUEST_INSTALL_PACKAGES).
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
        val apkUrl: String?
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
                if (!isNewerVersion(release.version, current)) {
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
        val assets = obj.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name")
                val url = asset.optString("browser_download_url")
                if (name.endsWith(".apk", ignoreCase = true) && url.isNotBlank()) {
                    apkUrl = url
                    break
                }
            }
        }
        return ReleaseInfo(cleanVersion, title, notes, htmlUrl, apkUrl)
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
            .ifBlank { "A new version of Texto is available on GitHub and F-Droid." }
        val msg = "Installed: ${BuildConfig.VERSION_NAME}\nAvailable: ${release.version}\n\n$notesPreview"

        val builder = TextoDialogs.builder(activity)
            .setTitle("Update available · ${release.version}")
            .setMessage(msg)
            .setNegativeButton("Later", null)
            .setPositiveButton("Download update") { _, _ ->
                openUrl(activity, release.apkUrl ?: release.htmlUrl)
            }

        if (allowSkip) {
            builder.setNeutralButton("Skip version") { _, _ ->
                TextoAppearance.prefs(activity).edit().putString(KEY_SKIPPED_VERSION, release.version).apply()
            }
        } else if (release.apkUrl != null) {
            builder.setNeutralButton("Release notes") { _, _ ->
                openUrl(activity, release.htmlUrl)
            }
        }
        builder.show()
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
