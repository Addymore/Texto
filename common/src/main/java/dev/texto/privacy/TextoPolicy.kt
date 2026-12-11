package dev.texto.privacy

import android.content.Context
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

class TextoPolicy(context: Context) {
    private val app = context.applicationContext
    val preferences = app.getSharedPreferences("texto_privacy", Context.MODE_PRIVATE)
    private val country: String
        get() {
            val now = System.currentTimeMillis()
            val cached = cachedCountry
            if (cached.isNotEmpty() && now - cachedCountryAt < 60_000L) return cached
            val resolved = runCatching {
                (app.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager).networkCountryIso
            }.getOrDefault("").ifBlank { Locale.getDefault().country }.uppercase(Locale.ROOT)
            cachedCountry = resolved
            cachedCountryAt = now
            return resolved
        }

    fun normalize(value: String): String {
        val raw = value.trim()
        if (raw.any { it.isLetter() }) return raw.lowercase(Locale.ROOT)
        return PhoneNumberUtils.formatNumberToE164(raw, country)
            ?: PhoneNumberUtils.normalizeNumber(raw).let { if (it.startsWith("00")) "+" + it.drop(2) else it }
    }
    fun entries(key: String): Set<String> = snapshot().setFor(key) ?: preferences.getStringSet(key, emptySet())!!.toSet()
    fun save(key: String, values: Collection<String>) {
        val normalized = values.map { if (key == "words") it.trim() else if (key == "prefixes")
            PhoneNumberUtils.normalizeNumber(it.trim()) else normalize(it) }.filter { it.isNotBlank() }.toSet()
        check(preferences.edit().putStringSet(key, normalized).commit())
        invalidateCache()
    }
    fun decision(address: String, body: String = ""): RuleEngine.Decision {
        val s = snapshot()
        return RuleEngine.decide(
            normalize(address), body, s.locked, s.archived, s.blocked,
            s.allowed, s.prefixes, s.words
        )
    }
    fun hasLocks() = snapshot().locked.isNotEmpty()
    private fun snapshot(): RulesSnapshot {
        ensureListener(preferences)
        val cur = cachedSnapshot
        val rev = revision
        if (cur != null && cur.prefs === preferences && cur.rev == rev) return cur
        val fresh = RulesSnapshot(
            prefs = preferences,
            rev = rev,
            locked = preferences.getStringSet("locked", emptySet())!!.toSet(),
            archived = preferences.getStringSet("archived", emptySet())!!.toSet(),
            blocked = preferences.getStringSet("blocked", emptySet())!!.toSet(),
            allowed = preferences.getStringSet("allowed", emptySet())!!.toSet(),
            prefixes = preferences.getStringSet("prefixes", emptySet())!!.toSet(),
            words = preferences.getStringSet("words", emptySet())!!.toSet()
        )
        cachedSnapshot = fresh
        return fresh
    }

    private data class RulesSnapshot(
        val prefs: android.content.SharedPreferences,
        val rev: Int,
        val locked: Set<String>,
        val archived: Set<String>,
        val blocked: Set<String>,
        val allowed: Set<String>,
        val prefixes: Set<String>,
        val words: Set<String>
    ) {
        fun setFor(key: String): Set<String>? = when (key) {
            "locked" -> locked
            "archived" -> archived
            "blocked" -> blocked
            "allowed" -> allowed
            "prefixes" -> prefixes
            "words" -> words
            else -> null
        }
    }

    companion object {
        @Volatile var revision: Int = 1
            private set
        @Volatile private var cachedCountry: String = ""
        @Volatile private var cachedCountryAt: Long = 0L
        @Volatile private var cachedSnapshot: RulesSnapshot? = null
        @Volatile private var observedPrefs: android.content.SharedPreferences? = null
        private val prefListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            invalidateCache()
        }

        private fun ensureListener(prefs: android.content.SharedPreferences) {
            if (observedPrefs !== prefs) {
                synchronized(this) {
                    if (observedPrefs !== prefs) {
                        observedPrefs?.unregisterOnSharedPreferenceChangeListener(prefListener)
                        prefs.registerOnSharedPreferenceChangeListener(prefListener)
                        observedPrefs = prefs
                        invalidateCache()
                    }
                }
            }
        }

        fun invalidateCache() {
            cachedSnapshot = null
            revision++
        }
    }
    fun hasPin() = preferences.contains("pin_hash")
    fun setPin(pin: String) {
        require(pin.matches(Regex("[0-9]{6,12}")))
        val salt = ByteArray(32).also { SecureRandom().nextBytes(it) }
        check(preferences.edit().putString("pin_salt", encode(salt))
            .putString("pin_hash", encode(derive(pin, salt))).putInt("attempts", 0)
            .putLong("retry_at", 0).commit())
    }
    fun retrySeconds(): Long = ((preferences.getLong("retry_at", 0) - System.currentTimeMillis() + 999) / 1000).coerceAtLeast(0)
    @Synchronized fun verifyPin(pin: String): Boolean {
        if (!hasPin() || retrySeconds() > 0) return false
        val valid = pin.matches(Regex("[0-9]{6,12}")) && runCatching {
            val actual = derive(pin, decode(preferences.getString("pin_salt", "")!!))
            MessageDigest.isEqual(actual, decode(preferences.getString("pin_hash", "")!!))
        }.getOrDefault(false)
        val attempts = if (valid) 0 else preferences.getInt("attempts", 0) + 1
        preferences.edit().putInt("attempts", attempts).putLong("retry_at",
            if (attempts >= 5) System.currentTimeMillis() + (30_000L * (1L shl (attempts - 5).coerceAtMost(6))) else 0).commit()
        return valid
    }
    private fun derive(pin: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, 210_000, 256)
        return try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).encoded }
        finally { spec.clearPassword() }
    }
    private fun encode(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.NO_WRAP)
    private fun decode(value: String) = Base64.decode(value, Base64.NO_WRAP)
}
