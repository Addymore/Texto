package dev.texto.privacy

/**
 * 100% offline SMS conversation auto-classifier.
 * Categorizes conversations into built-in smart groups (Personal, Finance, Codes, Updates)
 * while respecting manual user overrides stored in SmsGroups.
 */
object SmsClassifier {

    const val GROUP_ALL = "all"
    const val GROUP_PERSONAL = "personal"
    const val GROUP_FINANCE = "finance"
    const val GROUP_OTP = "otp"
    const val GROUP_UPDATES = "updates"

    private val financeSenderRegex = Regex(
        """(?i)\b(?:bank|bk|equity|m-?money|momo|m-?pesa|mpesa|mofaya|mokash|airtel\s*money|paypal|visa|mastercard|stripe|wise|revolut|rra|tax|kcb|i&m|cogebanque|ecobank|absa|stanbic|gtbank|zenith|chase|amex|cards?)\b|bank$"""
    )

    private val financeBodyRegex = Regex(
        """(?i)(?:\b(?:rwf|frw|kes|ugx|tzs|usd|eur|gbp|ngn|zar|inr)\s*[\d,.]+|[\d,.]+\s*(?:rwf|frw|kes|ugx|tzs)\b|\b(?:balance|solde|transaction\s*id|payment|paiement|transfer(?:red)?|envoy[eé]|re[cç]u|debited|credited|account|compte|invoice|facture|withdrawal|deposit|frais|co[uû]t\s+de\s+la\s+transaction|loan|k'avance|savings)\b)"""
    )

    private val promoOrUpdateBodyRegex = Regex(
        """(?i)\b(?:promo(?:tion)?|offer|discount|%\s*off|subscribe|unsubscribe|stop\s+to\s+opt|bundle|top-?up|expires?\s+(?:today|tomorrow|on)|bonus|win\s+|ticket\s+created|order\s+#|shipped|delivery|tracking|alert|reminder|update|newsletter|gamification|valid\s+for)\b"""
    )

    private val numericPhoneRegex = Regex("""^\+?[0-9\s\-().]{7,18}$""")

    fun classify(
        addresses: List<String>,
        title: String,
        snippet: String,
        hasContact: Boolean
    ): String {
        val cleanSnippet = snippet.trim()
        val cleanTitle = title.trim()
        val combinedSender = (addresses + cleanTitle).joinToString(" ")

        // 1. Verification / OTP / 2FA codes take priority when the latest message is an OTP
        if (cleanSnippet.isNotEmpty() && OtpDetector.extract(cleanSnippet) != null) {
            return GROUP_OTP
        }

        // 2. Finance / Banking / Mobile Money
        if (financeSenderRegex.containsMatchIn(combinedSender) ||
            (cleanSnippet.isNotEmpty() && financeBodyRegex.containsMatchIn(cleanSnippet))
        ) {
            return GROUP_FINANCE
        }

        // 3. Saved personal contacts with real phone numbers stay Personal
        val allNumericPhones = addresses.isNotEmpty() && addresses.all { addr ->
            val t = addr.trim()
            numericPhoneRegex.matches(t) && t.count { it.isDigit() } >= 7
        }
        if (hasContact && allNumericPhones) {
            return GROUP_PERSONAL
        }

        // 4. Alphanumeric senders, shortcodes (<7 digits), or promotional/service messages -> Updates
        val isServiceOrShortcode = addresses.isNotEmpty() && addresses.any { addr ->
            val t = addr.trim()
            t.any { it.isLetter() } || t.count { it.isDigit() } in 1..6
        }
        if (isServiceOrShortcode || (cleanSnippet.isNotEmpty() && promoOrUpdateBodyRegex.containsMatchIn(cleanSnippet))) {
            return GROUP_UPDATES
        }

        // 5. Default fallback for standard numeric numbers
        return GROUP_PERSONAL
    }
}
