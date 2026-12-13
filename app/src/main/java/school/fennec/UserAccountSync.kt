package school.fennec

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.KeyStore
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

const val USER_ACCOUNT_TAG = "FennecUserAccount"
const val USER_SECRET_KEY_LENGTH = 32
const val PAIRING_CODE_LENGTH = 6
const val DEFAULT_PAIRING_TTL_SECONDS = 15 * 60

private const val ANDROID_KEYSTORE_PROVIDER = "AndroidKeyStore"
private const val KEYSTORE_KEY_ALIAS = "fennec_user_account_aes_v1"
private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
private const val GCM_TAG_LENGTH_BITS = 128
private const val USER_SECRET_FILE_NAME = "user_account_secret.json"

private const val ACCOUNT_HTTP_TIMEOUT_SECONDS = 12L
const val HEADER_USER_KEY = "X-User-Key"

private val USER_SECRET_KEY_REGEX = Regex("^[A-Za-z0-9_-]{$USER_SECRET_KEY_LENGTH}$")
private val PAIRING_CODE_REGEX = Regex("^\\d{$PAIRING_CODE_LENGTH}$")

fun normalizeNicknameInput(rawInput: String): String =
    rawInput.trim().replace(Regex("\\s+"), " ")

fun isValidUserSecretKey(candidate: String): Boolean =
    USER_SECRET_KEY_REGEX.matches(candidate)

fun filterPairingCodeDigits(rawInput: String): String =
    rawInput.filter { it.isDigit() }.take(PAIRING_CODE_LENGTH)

fun validatePairingCode(rawInput: String): String? {
    val cleaned = rawInput.trim().replace(" ", "")
    return when {
        cleaned.isEmpty() -> "Wpisz 6-cyfrowy kod parowania."
        !PAIRING_CODE_REGEX.matches(cleaned) ->
            "Kod parowania musi składać się z dokładnie $PAIRING_CODE_LENGTH cyfr."
        else -> null
    }
}

fun formatPairingCodeForDisplay(code: String): String {
    val digits = filterPairingCodeDigits(code)
    return if (digits.length == PAIRING_CODE_LENGTH) {
        "${digits.substring(0, 3)} ${digits.substring(3, 6)}"
    } else {
        digits
    }
}

fun formatCountdownMmSs(remainingSeconds: Int): String {
    val clamped = remainingSeconds.coerceAtLeast(0)
    val minutes = clamped / 60
    val seconds = clamped % 60
    return "%02d:%02d".format(java.util.Locale.US, minutes, seconds)
}

fun generateRandomBase64Url32(secureRandom: SecureRandom = SecureRandom()): String {
    // 24 losowe bajty (192 bity entropii) dają dokładnie 32 znaki Base64URL bez paddingu '='
    val bytes = ByteArray(24)
    secureRandom.nextBytes(bytes)
    return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
}

fun resolveUserApiBaseUrl(reportApiUrl: String = resolveEffectiveApiUrl()): String {
    val trimmed = reportApiUrl.trim().trimEnd('/')
    return when {
        trimmed.endsWith("/api/raport", ignoreCase = true) ->
            trimmed.dropLast("/raport".length)
        trimmed.endsWith("/raport", ignoreCase = true) ->
            trimmed.dropLast("/raport".length)
        else -> trimmed
    }
}

fun parseAvailabilityResponseJson(statusCode: Int, responseBody: String): NicknameAvailabilityResult {
    if (statusCode == 409) return NicknameAvailabilityResult.Unavailable
    if (statusCode !in 200..299) {
        return NicknameAvailabilityResult.Error("Błąd serwera (HTTP $statusCode).")
    }
    return try {
        val json = JSONObject(responseBody)
        if (!json.has("available")) {
            NicknameAvailabilityResult.Error("Nieprawidłowa odpowiedź serwera.")
        } else if (json.optBoolean("available", false)) {
            NicknameAvailabilityResult.Available
        } else {
            NicknameAvailabilityResult.Unavailable
        }
    } catch (_: Exception) {
        NicknameAvailabilityResult.Error("Nie udało się odczytać odpowiedzi serwera.")
    }
}

sealed interface NicknameAvailabilityResult {
    data object Available : NicknameAvailabilityResult
    data object Unavailable : NicknameAvailabilityResult
    data class Error(val message: String) : NicknameAvailabilityResult
}

sealed interface SaveNicknameResult {
    data class Success(val nickname: String) : SaveNicknameResult
    data object NicknameTaken : SaveNicknameResult
    data class Error(val message: String) : SaveNicknameResult
}

sealed interface DeleteNicknameResult {
    data object Success : DeleteNicknameResult
    data class Error(val message: String) : DeleteNicknameResult
}

sealed interface GeneratePairingCodeResult {
    data class Success(
        val pairCode: String,
        val expiresInSeconds: Int,
    ) : GeneratePairingCodeResult
    data object MissingLocalAccountKey : GeneratePairingCodeResult
    data class Error(val message: String) : GeneratePairingCodeResult
}

sealed interface ClaimPairingCodeResult {
    data class Success(val nickname: String) : ClaimPairingCodeResult
    data object InvalidOrExpiredCode : ClaimPairingCodeResult
    data class Error(val message: String) : ClaimPairingCodeResult
}

/**
 * Przechowuje 32-znakowy tajny klucz użytkownika na urządzeniu w pliku wykluczonym z backupu
 * (`noBackupFilesDir`), zaszyfrowanym kluczem sprzętowym AES-256-GCM z Android Keystore.
 * Klucz nigdy nie jest pokazywany w UI ani wypisywany w logach.
 */
object UserAccountKeyStore {

    @Synchronized
    fun saveUserKey(context: Context, userKey: String): Boolean {
        val cleaned = userKey.trim()
        if (!isValidUserSecretKey(cleaned)) {
            Log.e(USER_ACCOUNT_TAG, "Odrzucono zapis klucza o nieprawidłowym formacie.")
            return false
        }

        return try {
            val secretKey = getOrCreateAesKey()
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            val iv = cipher.iv
            val ciphertext = cipher.doFinal(cleaned.toByteArray(Charsets.UTF_8))

            val payload = JSONObject().apply {
                put("v", 1)
                put("iv", Base64.encodeToString(iv, Base64.NO_WRAP))
                put("ct", Base64.encodeToString(ciphertext, Base64.NO_WRAP))
            }.toString()

            val dir = context.applicationContext.noBackupFilesDir
            val targetFile = File(dir, USER_SECRET_FILE_NAME)
            val tempFile = File(dir, "$USER_SECRET_FILE_NAME.tmp")
            tempFile.writeText(payload, Charsets.UTF_8)
            if (!tempFile.renameTo(targetFile)) {
                targetFile.writeText(payload, Charsets.UTF_8)
                tempFile.delete()
            }
            true
        } catch (e: Exception) {
            Log.e(USER_ACCOUNT_TAG, "Nie udało się zaszyfrować klucza konta: ${e.javaClass.simpleName}")
            false
        }
    }

    @Synchronized
    fun loadUserKey(context: Context): String? {
        return try {
            val targetFile = File(context.applicationContext.noBackupFilesDir, USER_SECRET_FILE_NAME)
            if (!targetFile.exists()) return null

            val json = JSONObject(targetFile.readText(Charsets.UTF_8))
            val ivBase64 = json.optString("iv", "")
            val ctBase64 = json.optString("ct", "")
            if (ivBase64.isEmpty() || ctBase64.isEmpty()) return null

            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE_PROVIDER).apply { load(null) }
            val secretKey = keyStore.getKey(KEYSTORE_KEY_ALIAS, null) as? SecretKey ?: return null

            val iv = Base64.decode(ivBase64, Base64.NO_WRAP)
            val ciphertext = Base64.decode(ctBase64, Base64.NO_WRAP)

            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
            val decrypted = String(cipher.doFinal(ciphertext), Charsets.UTF_8).trim()
            decrypted.takeIf { isValidUserSecretKey(it) }
        } catch (e: Exception) {
            Log.e(USER_ACCOUNT_TAG, "Nie udało się odszyfrować klucza konta: ${e.javaClass.simpleName}")
            null
        }
    }

    fun hasUserKey(context: Context): Boolean = loadUserKey(context) != null

    @Synchronized
    fun clearUserKey(context: Context) {
        try {
            val dir = context.applicationContext.noBackupFilesDir
            File(dir, USER_SECRET_FILE_NAME).delete()
            File(dir, "$USER_SECRET_FILE_NAME.tmp").delete()
        } catch (e: Exception) {
            Log.e(USER_ACCOUNT_TAG, "Nie udało się usunąć pliku klucza konta: ${e.javaClass.simpleName}")
        }

        try {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE_PROVIDER).apply { load(null) }
            if (keyStore.containsAlias(KEYSTORE_KEY_ALIAS)) {
                keyStore.deleteEntry(KEYSTORE_KEY_ALIAS)
            }
        } catch (e: Exception) {
            Log.e(USER_ACCOUNT_TAG, "Nie udało się usunąć wpisu Keystore: ${e.javaClass.simpleName}")
        }
    }

    private fun getOrCreateAesKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE_PROVIDER).apply { load(null) }
        (keyStore.getKey(KEYSTORE_KEY_ALIAS, null) as? SecretKey)?.let { return it }

        val keyGenerator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            ANDROID_KEYSTORE_PROVIDER,
        )
        val spec = KeyGenParameterSpec.Builder(
            KEYSTORE_KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }
}

fun clearLocalUserAccount(context: Context) {
    val appContext = context.applicationContext
    clearUserNicknameFile(appContext)
    UserAccountKeyStore.clearUserKey(appContext)
    purgeLegacyApiKeyPrefs(appContext)
    SessionReportScheduler.cancelPendingReports(appContext)
    UserProgressSyncManager.cancelPendingSyncWork(appContext)
    UserProgressSyncStore.resetServerSyncCursor(
        context = appContext,
        markExistingNonDefaultAsDirty = true,
    )
}

object UserAccountApiClient {
    private val JSON_UTF8_MEDIA_TYPE = "application/json; charset=UTF-8".toMediaType()

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(ACCOUNT_HTTP_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(ACCOUNT_HTTP_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .writeTimeout(ACCOUNT_HTTP_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
    }

    suspend fun checkNicknameAvailability(rawNickname: String): NicknameAvailabilityResult =
        withContext(Dispatchers.IO) {
            val normalized = normalizeNicknameInput(rawNickname)
            if (validateNickname(normalized) != null) {
                return@withContext NicknameAvailabilityResult.Unavailable
            }

            val baseUrl = resolveUserApiBaseUrl().toHttpUrlOrNull()
                ?: return@withContext NicknameAvailabilityResult.Error("Nieprawidłowy adres serwera.")

            val checkUrl = baseUrl.newBuilder()
                .addPathSegments("user/check")
                .addQueryParameter("nickname", normalized)
                .build()

            val request = Request.Builder()
                .url(checkUrl)
                .header("Accept", "application/json")
                .get()
                .build()

            try {
                httpClient.newCall(request).execute().use { response ->
                    val body = response.body.string()
                    parseAvailabilityResponseJson(response.code, body)
                }
            } catch (_: IOException) {
                NicknameAvailabilityResult.Error("Brak połączenia z serwerem.")
            } catch (_: Exception) {
                NicknameAvailabilityResult.Error("Błąd podczas sprawdzania ksywki.")
            }
        }

    suspend fun registerOrUpdateNickname(
        context: Context,
        rawNickname: String,
        installNonce: String,
    ): SaveNicknameResult = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val normalized = normalizeNicknameInput(rawNickname)
        val validationError = validateNickname(normalized)
        if (validationError != null) {
            return@withContext SaveNicknameResult.Error(validationError)
        }

        val baseUrl = resolveUserApiBaseUrl().toHttpUrlOrNull()
            ?: return@withContext SaveNicknameResult.Error("Nieprawidłowy adres serwera.")

        val existingUserKey = UserAccountKeyStore.loadUserKey(appContext)
        if (existingUserKey != null) {
            val renameResult = tryRenameExistingAccount(
                appContext = appContext,
                baseUrl = baseUrl,
                existingUserKey = existingUserKey,
                newNickname = normalized,
            )
            if (renameResult != null) {
                return@withContext renameResult
            }
            // Gdy konto o starym kluczu już nie istnieje na serwerze (HTTP 404/401),
            // czyścimy nieaktualny klucz i rejestrujemy nową ksywkę ze świeżym 32-znakowym kluczem.
            UserAccountKeyStore.clearUserKey(appContext)
        }

        registerNewAccount(
            appContext = appContext,
            baseUrl = baseUrl,
            nickname = normalized,
            installNonce = installNonce,
        )
    }

    suspend fun deleteAccountEverywhere(context: Context): DeleteNicknameResult =
        withContext(Dispatchers.IO) {
            val appContext = context.applicationContext
            val existingUserKey = UserAccountKeyStore.loadUserKey(appContext)

            // Jeśli ksywka była tylko lokalna (np. ze starszej wersji apki przed rejestracją klucza),
            // usuwamy od razu dane lokalne bez blokowania użytkownika.
            if (existingUserKey == null) {
                clearLocalUserAccount(appContext)
                return@withContext DeleteNicknameResult.Success
            }

            val baseUrl = resolveUserApiBaseUrl().toHttpUrlOrNull()
                ?: return@withContext DeleteNicknameResult.Error("Nieprawidłowy adres serwera.")

            val deleteUrl = baseUrl.newBuilder()
                .addPathSegments("user")
                .build()

            val request = Request.Builder()
                .url(deleteUrl)
                .header("Accept", "application/json")
                .header(HEADER_USER_KEY, existingUserKey)
                .delete()
                .build()

            try {
                httpClient.newCall(request).execute().use { response ->
                    when {
                        response.code in 200..299 || response.code == 404 -> {
                            clearLocalUserAccount(appContext)
                            DeleteNicknameResult.Success
                        }
                        else -> {
                            DeleteNicknameResult.Error(
                                "Serwer nie potwierdził usunięcia konta (HTTP ${response.code}). Spróbuj ponownie."
                            )
                        }
                    }
                }
            } catch (_: IOException) {
                DeleteNicknameResult.Error(
                    "Brak połączenia z serwerem. Połącz się z internetem, aby usunąć konto również z serwera."
                )
            } catch (_: Exception) {
                DeleteNicknameResult.Error("Nie udało się usunąć konta z serwera.")
            }
        }

    suspend fun requestPairingCode(context: Context): GeneratePairingCodeResult =
        withContext(Dispatchers.IO) {
            val appContext = context.applicationContext
            val existingUserKey = UserAccountKeyStore.loadUserKey(appContext)
                ?: return@withContext GeneratePairingCodeResult.MissingLocalAccountKey

            val baseUrl = resolveUserApiBaseUrl().toHttpUrlOrNull()
                ?: return@withContext GeneratePairingCodeResult.Error("Nieprawidłowy adres serwera.")

            val pairCodeUrl = baseUrl.newBuilder()
                .addPathSegments("user/pair-code")
                .build()

            val request = Request.Builder()
                .url(pairCodeUrl)
                .header("Content-Type", "application/json; charset=UTF-8")
                .header("Accept", "application/json")
                .header(HEADER_USER_KEY, existingUserKey)
                .post("{}".toByteArray(Charsets.UTF_8).toRequestBody(JSON_UTF8_MEDIA_TYPE))
                .build()

            try {
                httpClient.newCall(request).execute().use { response ->
                    val body = response.body.string()
                    when (response.code) {
                        in 200..299 -> {
                            val json = runCatching { JSONObject(body) }.getOrNull()
                                ?: return@withContext GeneratePairingCodeResult.Error(
                                    "Nieprawidłowa odpowiedź serwera."
                                )
                            val pairCode = json.optString("pair_code", "").trim()
                            if (validatePairingCode(pairCode) != null) {
                                return@withContext GeneratePairingCodeResult.Error(
                                    "Serwer nie zwrócił prawidłowego 6-cyfrowego kodu."
                                )
                            }
                            val ttl = json.optInt("expires_in_seconds", DEFAULT_PAIRING_TTL_SECONDS)
                                .coerceAtLeast(1)
                            GeneratePairingCodeResult.Success(
                                pairCode = pairCode,
                                expiresInSeconds = ttl,
                            )
                        }
                        401, 404 -> GeneratePairingCodeResult.Error(
                            "Konto nie zostało odnalezione na serwerze. Zapisz ksywkę ponownie w trybie edycji."
                        )
                        else -> GeneratePairingCodeResult.Error(
                            "Błąd serwera podczas generowania kodu (HTTP ${response.code})."
                        )
                    }
                }
            } catch (_: IOException) {
                GeneratePairingCodeResult.Error("Brak połączenia z serwerem.")
            } catch (_: Exception) {
                GeneratePairingCodeResult.Error("Nie udało się wygenerować kodu parowania.")
            }
        }

    suspend fun claimPairedAccount(
        context: Context,
        rawNickname: String,
        rawPairCode: String,
    ): ClaimPairingCodeResult = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val normalizedNickname = normalizeNicknameInput(rawNickname)
        val nicknameError = validateNickname(normalizedNickname)
        if (nicknameError != null) {
            return@withContext ClaimPairingCodeResult.Error(nicknameError)
        }

        val cleanCode = rawPairCode.trim().replace(" ", "")
        val codeError = validatePairingCode(cleanCode)
        if (codeError != null) {
            return@withContext ClaimPairingCodeResult.Error(codeError)
        }

        val baseUrl = resolveUserApiBaseUrl().toHttpUrlOrNull()
            ?: return@withContext ClaimPairingCodeResult.Error("Nieprawidłowy adres serwera.")

        val claimUrl = baseUrl.newBuilder()
            .addPathSegments("user/pair-claim")
            .build()

        val payload = JSONObject().apply {
            put("nickname", normalizedNickname)
            put("pair_code", cleanCode)
        }.toString()

        val request = Request.Builder()
            .url(claimUrl)
            .header("Content-Type", "application/json; charset=UTF-8")
            .header("Accept", "application/json")
            .post(payload.toByteArray(Charsets.UTF_8).toRequestBody(JSON_UTF8_MEDIA_TYPE))
            .build()

        try {
            httpClient.newCall(request).execute().use { response ->
                val body = response.body.string()
                when (response.code) {
                    in 200..299 -> {
                        val json = runCatching { JSONObject(body) }.getOrNull()
                            ?: return@withContext ClaimPairingCodeResult.Error(
                                "Nieprawidłowa odpowiedź serwera."
                            )
                        val issuedUserKey = json.optString("user_key", "").trim()
                        if (!isValidUserSecretKey(issuedUserKey)) {
                            return@withContext ClaimPairingCodeResult.Error(
                                "Serwer nie zwrócił prawidłowego 32-znakowego klucza."
                            )
                        }
                        if (!UserAccountKeyStore.saveUserKey(appContext, issuedUserKey)) {
                            return@withContext ClaimPairingCodeResult.Error(
                                "Nie udało się bezpiecznie zapisać klucza w Android Keystore."
                            )
                        }
                        val confirmedNickname = normalizeNicknameInput(
                            json.optString("nickname", normalizedNickname)
                        ).ifEmpty { normalizedNickname }
                        saveUserNickname(appContext, confirmedNickname)
                        UserProgressSyncStore.resetServerSyncCursor(
                            context = appContext,
                            markExistingNonDefaultAsDirty = true,
                        )
                        UserProgressSyncManager.syncNow(
                            context = appContext,
                            forceFullPull = true,
                        )
                        ClaimPairingCodeResult.Success(confirmedNickname)
                    }
                    401, 404, 410 -> ClaimPairingCodeResult.InvalidOrExpiredCode
                    else -> ClaimPairingCodeResult.Error(
                        "Błąd serwera podczas podłączania urządzenia (HTTP ${response.code})."
                    )
                }
            }
        } catch (_: IOException) {
            ClaimPairingCodeResult.Error("Brak połączenia z serwerem.")
        } catch (_: Exception) {
            ClaimPairingCodeResult.Error("Nie udało się podłączyć urządzenia do ksywki.")
        }
    }

    private fun tryRenameExistingAccount(
        appContext: Context,
        baseUrl: okhttp3.HttpUrl,
        existingUserKey: String,
        newNickname: String,
    ): SaveNicknameResult? {
        val renameUrl = baseUrl.newBuilder()
            .addPathSegments("user/nickname")
            .build()

        val payload = JSONObject().apply {
            put("nickname", newNickname)
        }.toString()

        val request = Request.Builder()
            .url(renameUrl)
            .header("Content-Type", "application/json; charset=UTF-8")
            .header("Accept", "application/json")
            .header(HEADER_USER_KEY, existingUserKey)
            .put(payload.toByteArray(Charsets.UTF_8).toRequestBody(JSON_UTF8_MEDIA_TYPE))
            .build()

        return try {
            httpClient.newCall(request).execute().use { response ->
                val body = response.body.string()
                when {
                    response.code in 200..299 -> {
                        val json = runCatching { JSONObject(body) }.getOrNull()
                        val maybeRotatedKey = json?.optString("user_key", "")?.trim().orEmpty()
                        if (maybeRotatedKey.isNotEmpty()) {
                            if (!UserAccountKeyStore.saveUserKey(appContext, maybeRotatedKey)) {
                                return SaveNicknameResult.Error("Nie udało się zapisać klucza konta na urządzeniu.")
                            }
                        }
                        val confirmedName = json?.optString("nickname", newNickname)
                            ?.let { normalizeNicknameInput(it) }
                            ?.takeIf { it.isNotEmpty() }
                            ?: newNickname
                        saveUserNickname(appContext, confirmedName)
                        SaveNicknameResult.Success(confirmedName)
                    }
                    response.code == 409 -> SaveNicknameResult.NicknameTaken
                    response.code == 401 || response.code == 404 -> null
                    else -> SaveNicknameResult.Error("Błąd serwera podczas zmiany ksywki (HTTP ${response.code}).")
                }
            }
        } catch (_: IOException) {
            SaveNicknameResult.Error("Brak połączenia z serwerem — ksywka nie została zapisana.")
        } catch (_: Exception) {
            SaveNicknameResult.Error("Nie udało się zaktualizować ksywki na serwerze.")
        }
    }

    private fun registerNewAccount(
        appContext: Context,
        baseUrl: okhttp3.HttpUrl,
        nickname: String,
        installNonce: String,
    ): SaveNicknameResult {
        val registerUrl = baseUrl.newBuilder()
            .addPathSegments("user/register")
            .build()

        val payload = JSONObject().apply {
            put("nickname", nickname)
            put("install_nonce", installNonce)
        }.toString()

        val request = Request.Builder()
            .url(registerUrl)
            .header("Content-Type", "application/json; charset=UTF-8")
            .header("Accept", "application/json")
            .post(payload.toByteArray(Charsets.UTF_8).toRequestBody(JSON_UTF8_MEDIA_TYPE))
            .build()

        return try {
            httpClient.newCall(request).execute().use { response ->
                val body = response.body.string()
                when {
                    response.code in 200..299 -> {
                        val json = runCatching { JSONObject(body) }.getOrNull()
                            ?: return SaveNicknameResult.Error("Nieprawidłowa odpowiedź rejestracji z serwera.")
                        val issuedUserKey = json.optString("user_key", "").trim()
                        if (!isValidUserSecretKey(issuedUserKey)) {
                            return SaveNicknameResult.Error("Serwer nie zwrócił prawidłowego 32-znakowego klucza.")
                        }
                        if (!UserAccountKeyStore.saveUserKey(appContext, issuedUserKey)) {
                            return SaveNicknameResult.Error("Nie udało się bezpiecznie zapisać klucza na urządzeniu.")
                        }
                        val confirmedName = normalizeNicknameInput(json.optString("nickname", nickname))
                            .ifEmpty { nickname }
                        saveUserNickname(appContext, confirmedName)
                        UserProgressSyncStore.resetServerSyncCursor(
                            context = appContext,
                            markExistingNonDefaultAsDirty = true,
                        )
                        UserProgressSyncManager.triggerBackgroundSync(
                            context = appContext,
                            forceFullPull = true,
                        )
                        SaveNicknameResult.Success(confirmedName)
                    }
                    response.code == 409 -> SaveNicknameResult.NicknameTaken
                    else -> SaveNicknameResult.Error("Błąd rejestracji na serwerze (HTTP ${response.code}).")
                }
            }
        } catch (_: IOException) {
            SaveNicknameResult.Error("Brak połączenia z serwerem — ksywka nie została zapisana.")
        } catch (_: Exception) {
            SaveNicknameResult.Error("Nie udało się zarejestrować ksywki na serwerze.")
        }
    }
}
