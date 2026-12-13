package school.fennec

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UserAccountSyncTest {

    @Test
    fun generateRandomBase64Url32_producesValidUnique32CharKeys() {
        val generated = (1..50).map { generateRandomBase64Url32() }
        for (key in generated) {
            assertEquals(USER_SECRET_KEY_LENGTH, key.length)
            assertTrue("Niepoprawny format klucza: $key", isValidUserSecretKey(key))
        }
        assertEquals(50, generated.toSet().size)
    }

    @Test
    fun isValidUserSecretKey_enforcesExact32Base64UrlCharacters() {
        assertTrue(isValidUserSecretKey("AbCdEfGhIjKlMnOpQrStUvWxYz0123_-"))
        assertFalse(isValidUserSecretKey(""))
        assertFalse(isValidUserSecretKey("AbCdEfGhIjKlMnOpQrStUvWxYz0123_")) // 31 znaków
        assertFalse(isValidUserSecretKey("AbCdEfGhIjKlMnOpQrStUvWxYz0123_-X")) // 33 znaki
        assertFalse(isValidUserSecretKey("AbCdEfGhIjKlMnOpQrStUvWxYz0123+=")) // '+' i '=' zabronione
        assertFalse(isValidUserSecretKey("AbCdEfGhIjKlMnOpQrStUvWxYz0123 9")) // spacja zabroniona
    }

    @Test
    fun resolveUserApiBaseUrl_stripsRaportSuffixCleanly() {
        assertEquals(
            "https://fennec.school/api",
            resolveUserApiBaseUrl("https://fennec.school/api/raport"),
        )
        assertEquals(
            "https://fennec.school/api",
            resolveUserApiBaseUrl("https://fennec.school/api/raport/"),
        )
        assertEquals(
            "https://staging.fennec.school/api",
            resolveUserApiBaseUrl("  https://staging.fennec.school/api  "),
        )
    }

    @Test
    fun normalizeAndValidateNickname_handlesWhitespaceAndPolishLetters() {
        assertEquals("Bystry Lisek", normalizeNicknameInput("  Bystry   Lisek  "))
        assertNull(validateNickname("Żółty_Lis-01"))
        assertEquals("Wpisz swoją ksywkę.", validateNickname("   "))
        assertEquals("Ksywka musi mieć co najmniej 2 znaki.", validateNickname("A"))
        assertEquals(
            "Ksywka może mieć maksymalnie 20 znaków.",
            validateNickname("123456789012345678901"),
        )
    }

    @Test
    fun pairingCodeHelpers_filterValidateAndFormat6DigitCodes() {
        assertEquals("123456", filterPairingCodeDigits("12a3 4-56789"))
        assertEquals("123 456", formatPairingCodeForDisplay("123456"))
        assertEquals("1234", formatPairingCodeForDisplay("1234"))

        assertNull(validatePairingCode("048291"))
        assertNull(validatePairingCode(" 048 291 "))
        assertEquals("Wpisz 6-cyfrowy kod parowania.", validatePairingCode("   "))
        assertEquals(
            "Kod parowania musi składać się z dokładnie 6 cyfr.",
            validatePairingCode("12345"),
        )
        assertEquals(
            "Kod parowania musi składać się z dokładnie 6 cyfr.",
            validatePairingCode("12345a"),
        )
    }

    @Test
    fun formatCountdownMmSs_formats15MinutesAndClampsZero() {
        assertEquals("15:00", formatCountdownMmSs(DEFAULT_PAIRING_TTL_SECONDS))
        assertEquals("01:05", formatCountdownMmSs(65))
        assertEquals("00:00", formatCountdownMmSs(0))
        assertEquals("00:00", formatCountdownMmSs(-10))
    }
}
