package dev.texto.privacy

import org.junit.Assert.assertEquals
import org.junit.Test

class SmsClassifierTest {

    @Test
    fun classifiesFinanceOtpUpdatesAndPersonalAccurately() {
        assertEquals(
            SmsClassifier.GROUP_FINANCE,
            SmsClassifier.classify(
                addresses = listOf("EQUITYBANK"),
                title = "EQUITYBANK",
                snippet = "Argent envoyé avec succès. Votre nouveau solde EMMA : RWF 140,880.00",
                hasContact = false
            )
        )
        assertEquals(
            SmsClassifier.GROUP_FINANCE,
            SmsClassifier.classify(
                addresses = listOf("M-Money"),
                title = "M-Money",
                snippet = "TransactionId: 32548741972 Your payment of 500 RWF to GRACE",
                hasContact = false
            )
        )
        assertEquals(
            SmsClassifier.GROUP_OTP,
            SmsClassifier.classify(
                addresses = listOf("WeChat"),
                title = "WeChat",
                snippet = "[WeChat] Use the code (860304) to change your linked mobile number.",
                hasContact = false
            )
        )
        assertEquals(
            SmsClassifier.GROUP_UPDATES,
            SmsClassifier.classify(
                addresses = listOf("Liquid-RW"),
                title = "Liquid-RW",
                snippet = "Dear Client, your current top-up will expire today 10th Dec.",
                hasContact = false
            )
        )
        assertEquals(
            SmsClassifier.GROUP_PERSONAL,
            SmsClassifier.classify(
                addresses = listOf("+250788627286"),
                title = "mum",
                snippet = "Ndabwira Ephrem amubwire ube uretse",
                hasContact = true
            )
        )
        assertEquals(
            SmsClassifier.GROUP_PERSONAL,
            SmsClassifier.classify(
                addresses = listOf("+250789263251"),
                title = "+250 789 263 251",
                snippet = "Hey are we still meeting at 5?",
                hasContact = false
            )
        )
    }

    @Test
    fun classifiesCarrierAdsAndPromotionsWithoutCatchingFinanceOrOtp() {
        assertEquals(
            SmsClassifier.GROUP_PROMOS,
            SmsClassifier.classify(
                addresses = listOf("MTN"),
                title = "MTN",
                snippet = "Dial *140# now for a 5GB data bundle bonus and 50% off weekend calls!",
                hasContact = false
            )
        )
        assertEquals(
            SmsClassifier.GROUP_PROMOS,
            SmsClassifier.classify(
                addresses = listOf("Airtel-RW"),
                title = "Airtel-RW",
                snippet = "Offre speciale: composez *255# pour profiter de votre forfait illimite.",
                hasContact = false
            )
        )
        assertEquals(
            SmsClassifier.GROUP_PROMOS,
            SmsClassifier.classify(
                addresses = listOf("121"),
                title = "121",
                snippet = "Recharge now and get free 500MB bonus valid 24h. Reply STOP to opt-out.",
                hasContact = false
            )
        )
        // Finance & OTP must still win over carrier names
        assertEquals(
            SmsClassifier.GROUP_FINANCE,
            SmsClassifier.classify(
                addresses = listOf("Airtel Money"),
                title = "Airtel Money",
                snippet = "You received 10,000 RWF from John. New balance: 25,000 RWF.",
                hasContact = false
            )
        )
        assertEquals(
            SmsClassifier.GROUP_OTP,
            SmsClassifier.classify(
                addresses = listOf("MTN"),
                title = "MTN",
                snippet = "Your verification code is 492817. Do not share it.",
                hasContact = false
            )
        )
        // Disabling carrier ads filter falls back to Updates
        assertEquals(
            SmsClassifier.GROUP_UPDATES,
            SmsClassifier.classify(
                addresses = listOf("MTN"),
                title = "MTN",
                snippet = "Dial *140# now for a 5GB data bundle bonus!",
                hasContact = false,
                carrierAdsEnabled = false
            )
        )
    }
}
