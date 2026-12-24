package dev.texto.privacy

/**
 * 100% offline SMS conversation auto-classifier.
 * Categorizes conversations into built-in smart groups (Personal, Finance, Codes, Carrier & Ads, Updates)
 * while respecting manual user overrides stored in SmsGroupStore / SmsGroups.
 */
object SmsClassifier {

    const val GROUP_ALL = "all"
    const val GROUP_PERSONAL = "personal"
    const val GROUP_FINANCE = "finance"
    const val GROUP_OTP = "otp"
    const val GROUP_PROMOS = "promos"
    const val GROUP_UPDATES = "updates"

    private val financeSenderRegex = Regex(
        """(?i)\b(?:bank|bk|equity|m-?money|momo|m-?pesa|mpesa|mofaya|mokash|airtel\s*money|paypal|visa|mastercard|stripe|wise|revolut|rra|tax|kcb|i&m|cogebanque|ecobank|absa|stanbic|gtbank|zenith|chase|amex|cards?)\b|bank$"""
    )

    private val financeBodyRegex = Regex(
        """(?i)(?:\b(?:rwf|frw|kes|ugx|tzs|usd|eur|gbp|ngn|zar|inr)\s*[\d,.]+|[\d,.]+\s*(?:rwf|frw|kes|ugx|tzs)\b|\b(?:balance|solde|transaction\s*id|payment|paiement|transfer(?:red)?|envoy[eé]|re[cç]u|debited|credited|account|compte|invoice|facture|withdrawal|deposit|frais|co[uû]t\s+de\s+la\s+transaction|loan|k'avance|savings)\b)"""
    )

    private val carrierSenderRegex = Regex(
        """(?i)(?:\b(?:mtn|airtel|orange|vodacom|vodafone|safaricom|tigo|t-?mobile|at&t|verizon|jio|telkom|o2|ee|three|3uk|lyca|lebara|etisalat|stc|zain|movistar|claro|tim|sfr|bouygues|free\s*mobile|canal\+?|startimes|promo|offers?|deals?|ads?|bonus|info-?promo|mtn-?rw|mtn-?info|airtel-?rw)\b|^(?:100|111|121|123|131|140|141|151|182|444|555|777|888|8080)$)"""
    )

    private val carrierAdBodyRegex = Regex(
        """(?i)(?:\*\d{2,4}(?:\*\d+)*#|\b(?:promo(?:tion)?|special\s+offer|exclusive\s+offer|limited\s+offer|discount|%\s*off|data\s+bundle|internet\s+bundle|voice\s+bundle|sms\s+pack|roaming\s+pack|airtime\s+bonus|recharge\s+(?:now|bonus|offer)|caller\s*tune|ringback|win\s+(?:up\s+to|big|cash|a\s+prize)|free\s+(?:mb|gb|mins?|minutes|sms|data)|dial\s+\*|composez\s+\*|forfait|illimit[eé]|bonus\s+de|offre\s+sp[eé]ciale|r[eé]duction|profitez|abonnez|d[eé]sabonner|unsubscribe|reply\s+stop|stop\s+to\s+opt|opt-?out|gamification)\b)"""
    )

    private val promoOrUpdateBodyRegex = Regex(
        """(?i)\b(?:promo(?:tion)?|offer|discount|%\s*off|subscribe|unsubscribe|stop\s+to\s+opt|bundle|top-?up|expires?\s+(?:today|tomorrow|on)|bonus|win\s+|ticket\s+created|order\s+#|shipped|delivery|tracking|alert|reminder|update|newsletter|gamification|valid\s+for)\b"""
    )

    private val numericPhoneRegex = Regex("""^\+?[0-9\s\-().]{7,18}$""")

    fun classify(
        addresses: List<String>,
        title: String,
        snippet: String,
        hasContact: Boolean,
        carrierAdsEnabled: Boolean = true
    ): String {
        val cleanSnippet = snippet.trim()
        val cleanTitle = title.trim()
        val combinedSender = (addresses + cleanTitle).joinToString(" ")

        // 1. Verification / OTP / 2FA codes take priority when the latest message is an OTP
        if (cleanSnippet.isNotEmpty() && OtpDetector.extract(cleanSnippet) != null) {
            return GROUP_OTP
        }

        // 2. Finance / Banking / Mobile Money (kept above carrier ads so MoMo/Airtel Money stay in Finance)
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

        // 4. Carrier ads & promotional campaigns (carrier senders or USSD/bundle/promo offers)
        if (carrierAdsEnabled) {
            val isCarrierSender = carrierSenderRegex.containsMatchIn(combinedSender)
            val isAdBody = cleanSnippet.isNotEmpty() && carrierAdBodyRegex.containsMatchIn(cleanSnippet)
            if (isCarrierSender || isAdBody) {
                return GROUP_PROMOS
            }
        }

        // 5. Alphanumeric senders, shortcodes (<7 digits), or general service updates -> Updates
        val isServiceOrShortcode = addresses.isNotEmpty() && addresses.any { addr ->
            val t = addr.trim()
            t.any { it.isLetter() } || t.count { it.isDigit() } in 1..6
        }
        if (isServiceOrShortcode || (cleanSnippet.isNotEmpty() && promoOrUpdateBodyRegex.containsMatchIn(cleanSnippet))) {
            return GROUP_UPDATES
        }

        // 6. Default fallback for standard numeric numbers
        return GROUP_PERSONAL
    }
}
