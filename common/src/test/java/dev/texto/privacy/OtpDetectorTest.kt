package dev.texto.privacy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OtpDetectorTest {

    @Test
    fun extractsStandardVerificationCodes() {
        assertEquals("482910", OtpDetector.extract("G-482910 is your Google verification code."))
        assertEquals("123456", OtpDetector.extract("<#> Your WhatsApp code: 123-456\nDon't share this code with others.\n4sgLq1p5sV6"))
        assertEquals("839201", OtpDetector.extract("Your verification code is 839201. It expires in 5 minutes."))
        assertEquals("5920", OtpDetector.extract("Votre code de vérification est 5920."))
        assertEquals("774129", OtpDetector.extract("774129 is your one-time passcode for login."))
        assertEquals("904215", OtpDetector.extract("Use OTP 904215 to complete your sign-in."))
    }

    @Test
    fun ignoresTransactionsUrlsPhonesAndNormalChats() {
        assertNull(OtpDetector.extract("Confirmed. KES 2,500.00 sent to JOHN DOE 0712345678 on 11/12/2026 at 09:30 AM. New balance KES 14,200.00."))
        assertNull(OtpDetector.extract("Hey, call me back on +250788123456 or meet at 14:30 in room 2026!"))
        assertNull(OtpDetector.extract("Check out https://example.com/reset?token=482910 for details."))
        assertNull(OtpDetector.extract("Your package #482910 has shipped and arrives tomorrow."))
    }
}
