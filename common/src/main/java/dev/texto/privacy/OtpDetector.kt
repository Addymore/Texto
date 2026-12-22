package dev.texto.privacy

/**
 * 100% offline, zero-dependency verification code (OTP / 2FA) detector.
 * Designed to avoid false positives on currency amounts, dates, times, URLs, and phone numbers.
 */
object OtpDetector {

    private val urlOrEmailRegex = Regex("""(?i)(?:https?://\S+|www\.\S+|\S+@\S+\.\S+)""")
    private val currencyRegex = Regex(
        """(?i)(?:(?:\$|€|£|₹|₦|KES|RWF|UGX|TZS|USD|EUR|GBP|INR|NGN|ZAR|CAD|AUD|CHF)\s*\d[\d,.]*|\d[\d,]*\.\d{2}\b)"""
    )
    private val dateOrTimeRegex = Regex(
        """\b(?:\d{1,2}[:.]\d{2}(?:\s?[aApP][mM])?|\d{1,2}[/-]\d{1,2}[/-]\d{2,4}|\d{4}[/-]\d{1,2}[/-]\d{1,2})\b"""
    )
    private val longPhoneRegex = Regex("""(?:\+\d{7,15}|\b0\d{8,14}\b|\b\d{3}[-.\s]\d{3}[-.\s]\d{4}\b)""")

    // Prefixed provider codes like G-482910 or FB-12345
    private val prefixedOtpRegex = Regex("""\b(?:G|FB|IG|WA|MS|TG)-(\d{4,8})\b""")

    // Explicit keyword right next to the code, e.g. "code is: 482910", "code (860304)", "OTP: 123-456"
    private val explicitAdjacentRegex = Regex(
        """(?i)\b(?:code|otp|passcode|token|código|codigo|codice|bestätigungscode|tarakimu)\s*(?:de\s+v[eé]rification\s*)?(?:is|est|es|ni|:|=|-|#|\(|\[|\s){1,5}([0-9]{4,8}|[0-9]{3}-[0-9]{3,4})\b"""
    )

    // Code followed by keyword, e.g. "482910 is your verification code"
    private val leadingCodeRegex = Regex(
        """(?i)\b([0-9]{4,8}|[0-9]{3}-[0-9]{3,4})\s+(?:is\s+your|est\s+votre|es\s+tu|es\s+su)\b"""
    )

    private val strongCueRegex = Regex(
        """(?i)(?:<#>|\botp\b|\bpasscode\b|\b2fa\b|\bmfa\b|one[-\s]?time|verification|v[eé]rification|verifizierung|verify\b|auth(?:entication|entification)?\b|security\s+code|login\s+code|sign[-\s]?in\s+code|confirmation\s+code|use\s+(?:the\s+|this\s+)?code\b|c[oó]digo|bestätigungscode|\bcode\s*(?:is|est|:|\())"""
    )

    private val candidateDigitsRegex = Regex("""\b([0-9]{3}-[0-9]{3,4}|[0-9]{4,8})\b""")
    private val copyrightYearRegex = Regex("""(?i)(?:©|copyright|\b(?:jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\s+\d{1,2},?)\s*(20[2-3][0-9])\b""")

    fun extract(rawBody: CharSequence?): String? {
        val text = rawBody?.toString()?.trim() ?: return null
        if (text.length < 4 || text.length > 640) return null

        // 1. Fast path for Google / Meta prefixed codes (e.g., "G-482910 is your Google verification code")
        prefixedOtpRegex.find(text)?.groupValues?.getOrNull(1)?.let { return it }

        // 2. Scrub URLs, currency amounts, dates/times, and phone numbers so their digits cannot misfire
        var scrubbed = urlOrEmailRegex.replace(text, " ")
        scrubbed = currencyRegex.replace(scrubbed, " ")
        scrubbed = dateOrTimeRegex.replace(scrubbed, " ")
        scrubbed = longPhoneRegex.replace(scrubbed, " ")
        scrubbed = copyrightYearRegex.replace(scrubbed, " ")

        val hasStrongCue = strongCueRegex.containsMatchIn(scrubbed)

        // 3. Explicit "code: 123456" or "123456 is your ..." when OTP context is present
        if (hasStrongCue) {
            explicitAdjacentRegex.find(scrubbed)?.groupValues?.getOrNull(1)?.let {
                return normalizeCode(it)
            }
            leadingCodeRegex.find(scrubbed)?.groupValues?.getOrNull(1)?.let {
                return normalizeCode(it)
            }
        }

        if (!hasStrongCue) return null

        // 4. Fallback: pick best standalone 4-8 digit (or 123-456) candidate in an OTP-cued message
        val candidates = candidateDigitsRegex.findAll(scrubbed)
            .map { normalizeCode(it.groupValues[1]) }
            .filter { it.length in 4..8 }
            .toList()

        if (candidates.isEmpty()) return null
        if (candidates.size == 1) return candidates[0]

        // Prefer 5-8 digit codes over 4-digit numbers (which are more likely years/account suffixes)
        return candidates.firstOrNull { it.length in 5..8 } ?: candidates.first()
    }

    private fun normalizeCode(raw: String): String = raw.replace("-", "").trim()
}
