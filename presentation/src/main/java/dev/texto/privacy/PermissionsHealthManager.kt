package dev.texto.privacy

import android.Manifest
import android.app.Activity
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.provider.Telephony
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

/**
 * Checks all Android SMS/Contacts/Notification/Battery permissions and provides one-tap
 * shortcuts for OEM-specific permission managers (MIUI/HyperOS, ColorOS/OxygenOS, Vivo, etc.)
 * known to block opening or reading SMS unless OEM security toggles are enabled.
 */
object PermissionsHealthManager {

    private const val REQ_CODE_PERMS = 4891

    data class CheckItem(
        val label: String,
        val granted: Boolean,
        val required: Boolean = true
    )

    fun isDefaultSmsApp(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val rm = context.getSystemService(RoleManager::class.java)
            rm?.isRoleHeld(RoleManager.ROLE_SMS) == true
        } else {
            Telephony.Sms.getDefaultSmsPackage(context) == context.packageName
        }
    }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun isMiuiOrHyperOs(): Boolean {
        val m = Build.MANUFACTURER.orEmpty().lowercase()
        val b = Build.BRAND.orEmpty().lowercase()
        return m.contains("xiaomi") || b.contains("xiaomi") || b.contains("redmi") || b.contains("poco")
    }

    fun isOppoFamily(): Boolean {
        val m = Build.MANUFACTURER.orEmpty().lowercase()
        val b = Build.BRAND.orEmpty().lowercase()
        return m.contains("oppo") || m.contains("oneplus") || m.contains("realme") ||
            b.contains("oppo") || b.contains("oneplus") || b.contains("realme")
    }

    fun checkAll(context: Context): List<CheckItem> {
        fun has(p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
        val items = mutableListOf(
            CheckItem("Default SMS app", isDefaultSmsApp(context), required = true),
            CheckItem("Read SMS", has(Manifest.permission.READ_SMS), required = true),
            CheckItem("Send SMS", has(Manifest.permission.SEND_SMS), required = true),
            CheckItem("Receive SMS", has(Manifest.permission.RECEIVE_SMS), required = true),
            CheckItem("Contacts", has(Manifest.permission.READ_CONTACTS), required = true),
            CheckItem("Phone / SIM state", has(Manifest.permission.READ_PHONE_STATE), required = false)
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            items += CheckItem("Notifications", has(Manifest.permission.POST_NOTIFICATIONS), required = true)
        }
        items += CheckItem("Unrestricted battery", isIgnoringBatteryOptimizations(context), required = false)
        return items
    }

    fun summary(context: Context): String {
        val checks = checkAll(context)
        val missingRequired = checks.count { it.required && !it.granted }
        val missingOptional = checks.count { !it.required && !it.granted }
        return when {
            missingRequired > 0 -> "$missingRequired required missing · Tap to fix"
            missingOptional > 0 -> "Core OK · $missingOptional recommended"
            else -> "All permissions healthy"
        }
    }

    fun showDialog(activity: Activity, onUpdated: (() -> Unit)? = null) {
        val checks = checkAll(activity)
        val statusText = checks.joinToString("\n") { item ->
            val icon = if (item.granted) "✓" else if (item.required) "✕" else "•"
            "$icon  ${item.label}: ${if (item.granted) "Allowed" else "Not granted"}"
        }
        val oemHint = when {
            isMiuiOrHyperOs() ->
                "\n\nMIUI / HyperOS tip: In MIUI Permissions, also allow \"Service SMS\", \"Display pop-up windows while running in background\", and \"Autostart\" so conversations never close when opened."
            isOppoFamily() ->
                "\n\nColorOS / OxygenOS tip: Allow background activity & disable App Lock restrictions if conversations fail to open."
            else -> ""
        }

        val actions = mutableListOf<Pair<String, () -> Unit>>()
        val missingRuntime = missingRuntimePermissions(activity)
        if (missingRuntime.isNotEmpty()) {
            actions += "Request missing permissions (${missingRuntime.size})" to {
                ActivityCompat.requestPermissions(activity, missingRuntime.toTypedArray(), REQ_CODE_PERMS)
                onUpdated?.invoke()
            }
        }
        if (!isDefaultSmsApp(activity)) {
            actions += "Set Texto as Default SMS app" to {
                requestDefaultSms(activity)
                onUpdated?.invoke()
            }
        }
        if (isMiuiOrHyperOs()) {
            actions += "Open MIUI / HyperOS Permissions Editor" to { openMiuiPermissions(activity) }
            actions += "Open MIUI Autostart" to { openMiuiAutostart(activity) }
        } else if (isOppoFamily()) {
            actions += "Open OEM App Permissions" to { openAppInfo(activity) }
        }
        if (!isIgnoringBatteryOptimizations(activity)) {
            actions += "Disable battery restrictions" to { openBatterySettings(activity) }
        }
        actions += "Open Android App Info" to { openAppInfo(activity) }

        TextoDialogs.builder(activity)
            .setTitle("Permissions & OEM health")
            .setMessage(statusText + oemHint)
            .setPositiveButton("Fix / Configure") { _, _ ->
                TextoDialogs.builder(activity)
                    .setTitle("Permission actions")
                    .setItems(actions.map { it.first }.toTypedArray()) { _, which ->
                        actions[which].second()
                    }
                    .setNegativeButton("Close", null)
                    .show()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun missingRuntimePermissions(context: Context): List<String> {
        val wanted = mutableListOf(
            Manifest.permission.READ_SMS,
            Manifest.permission.SEND_SMS,
            Manifest.permission.RECEIVE_SMS,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.READ_PHONE_STATE
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            wanted += Manifest.permission.POST_NOTIFICATIONS
        }
        return wanted.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
    }

    private fun requestDefaultSms(activity: Activity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val rm = activity.getSystemService(RoleManager::class.java)
            if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_SMS)) {
                runCatching { activity.startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_SMS), REQ_CODE_PERMS) }
                return
            }
        }
        val intent = Intent(Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT)
            .putExtra(Telephony.Sms.Intents.EXTRA_PACKAGE_NAME, activity.packageName)
        runCatching { activity.startActivity(intent) }.onFailure { openAppInfo(activity) }
    }

    private fun openMiuiPermissions(activity: Activity) {
        val intent = Intent("miui.intent.action.APP_PERM_EDITOR").apply {
            setClassName("com.miui.securitycenter", "com.miui.permcenter.permissions.PermissionsEditorActivity")
            putExtra("extra_pkgname", activity.packageName)
        }
        val fallback = Intent("miui.intent.action.APP_PERM_EDITOR").apply {
            putExtra("extra_pkgname", activity.packageName)
        }
        runCatching { activity.startActivity(intent) }
            .recoverCatching { activity.startActivity(fallback) }
            .onFailure { openAppInfo(activity) }
    }

    private fun openMiuiAutostart(activity: Activity) {
        val intent = Intent().apply {
            component = ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")
        }
        runCatching { activity.startActivity(intent) }.onFailure { openAppInfo(activity) }
    }

    private fun openBatterySettings(activity: Activity) {
        runCatching {
            activity.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }.onFailure { openAppInfo(activity) }
    }

    private fun openAppInfo(activity: Activity) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${activity.packageName}"))
        runCatching { activity.startActivity(intent) }
            .onFailure { Toast.makeText(activity, "Open Settings → Apps → Texto to review permissions.", Toast.LENGTH_LONG).show() }
    }
}
