package school.fennec

import android.content.Context
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Pin
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private const val USER_PROFILE_FILE = "user_profile.json"
private const val MIN_NICKNAME_LENGTH = 2
private const val MAX_NICKNAME_LENGTH = 20

private val ALLOWED_NICKNAME_REGEX = Regex("^[\\p{L}\\p{N} _-]+$")

private val AvailabilityGreenColor = Color(0xFF2E7D32)
private val AvailabilityRedColor = Color(0xFFD32F2F)

enum class NicknameAvailabilityUiState {
    PENDING,
    AVAILABLE,
    UNAVAILABLE,
    ERROR,
}

private enum class NicknameCardMode {
    OVERVIEW,
    EDIT_OR_CREATE,
    CLAIM_EXISTING,
}

fun loadUserNickname(context: Context): String {
    val file = File(context.filesDir, USER_PROFILE_FILE)
    if (!file.exists()) return ""
    return try {
        val obj = JSONObject(file.readText())
        obj.optString("nickname", "").trim()
    } catch (_: Exception) {
        ""
    }
}

fun saveUserNickname(context: Context, nickname: String) {
    try {
        val file = File(context.filesDir, USER_PROFILE_FILE)
        val obj = if (file.exists()) {
            try {
                JSONObject(file.readText())
            } catch (_: Exception) {
                JSONObject()
            }
        } else {
            JSONObject()
        }
        obj.put("nickname", nickname.trim())
        val formatted = obj.toString(2)
        val tempFile = File(context.filesDir, "$USER_PROFILE_FILE.tmp")
        tempFile.writeText(formatted)
        if (!tempFile.renameTo(file)) {
            file.writeText(formatted)
            tempFile.delete()
        }
    } catch (e: Exception) {
        e.printStackTrace()
    }
}

fun clearUserNicknameFile(context: Context) {
    try {
        val file = File(context.filesDir, USER_PROFILE_FILE)
        val tempFile = File(context.filesDir, "$USER_PROFILE_FILE.tmp")
        if (!file.exists()) {
            tempFile.delete()
            return
        }
        val obj = try {
            JSONObject(file.readText())
        } catch (_: Exception) {
            JSONObject()
        }
        obj.remove("nickname")
        if (obj.length() == 0) {
            file.delete()
            tempFile.delete()
        } else {
            val formatted = obj.toString(2)
            tempFile.writeText(formatted)
            if (!tempFile.renameTo(file)) {
                file.writeText(formatted)
                tempFile.delete()
            }
        }
    } catch (e: Exception) {
        e.printStackTrace()
    }
}

fun validateNickname(rawInput: String): String? {
    val normalized = normalizeNicknameInput(rawInput)
    return when {
        normalized.isEmpty() -> "Wpisz swoją ksywkę."
        normalized.length < MIN_NICKNAME_LENGTH -> "Ksywka musi mieć co najmniej $MIN_NICKNAME_LENGTH znaki."
        normalized.length > MAX_NICKNAME_LENGTH -> "Ksywka może mieć maksymalnie $MAX_NICKNAME_LENGTH znaków."
        !ALLOWED_NICKNAME_REGEX.matches(normalized) -> "Użyj tylko liter, cyfr, spacji, „-” lub „_”."
        else -> null
    }
}

private fun nicknameInitials(nickname: String): String {
    val parts = nickname.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    return when {
        parts.isEmpty() -> ""
        parts.size == 1 -> parts[0].take(2).uppercase()
        else -> (parts[0].take(1) + parts[1].take(1)).uppercase()
    }
}

@Composable
fun NicknameSaveStatusIcon(
    isConfirmedAvailable: Boolean,
    modifier: Modifier = Modifier,
) {
    if (isConfirmedAvailable) {
        Box(
            modifier = modifier
                .size(20.dp)
                .clip(CircleShape)
                .background(AvailabilityGreenColor),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = "Ksywka dostępna",
                tint = Color.White,
                modifier = Modifier.size(14.dp),
            )
        }
    } else {
        Icon(
            imageVector = Icons.Rounded.Block,
            contentDescription = "Ksywka niedostępna lub oczekuje na potwierdzenie",
            tint = AvailabilityRedColor,
            modifier = modifier.size(20.dp),
        )
    }
}

@Composable
fun MenuScreen(
    onHomeClicked: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val nicknameFocusRequester = remember { FocusRequester() }
    val claimNicknameFocusRequester = remember { FocusRequester() }
    val claimCodeFocusRequester = remember { FocusRequester() }

    // --- Stan ksywki i klucza na urządzeniu ---
    var savedNickname by remember { mutableStateOf(loadUserNickname(context)) }
    var hasLocalUserKey by remember { mutableStateOf(UserAccountKeyStore.hasUserKey(context)) }
    var nicknameCardMode by remember {
        mutableStateOf(
            if (savedNickname.isEmpty()) NicknameCardMode.EDIT_OR_CREATE else NicknameCardMode.OVERVIEW
        )
    }
    var nicknameDraft by remember {
        mutableStateOf(
            TextFieldValue(
                text = savedNickname,
                selection = TextRange(savedNickname.length),
            )
        )
    }
    var nicknameValidationError by remember { mutableStateOf<String?>(null) }
    var nicknameAvailability by remember { mutableStateOf(NicknameAvailabilityUiState.PENDING) }
    var nicknameServerHint by remember { mutableStateOf<String?>(null) }
    var isSavingNickname by remember { mutableStateOf(false) }
    var nicknameBannerMessage by remember { mutableStateOf<String?>(null) }
    var installNonce by remember { mutableStateOf(generateRandomBase64Url32()) }

    // --- Dialog usuwania ksywki i konta ---
    var showDeleteNicknameDialog by remember { mutableStateOf(false) }
    var isDeletingNickname by remember { mutableStateOf(false) }
    var deleteNicknameError by remember { mutableStateOf<String?>(null) }

    // --- Urządzenie A: dialog z jednorazowym 6-cyfrowym kodem parowania (ważnym 15 minut) ---
    var showGeneratePairCodeDialog by remember { mutableStateOf(false) }
    var isGeneratingPairCode by remember { mutableStateOf(false) }
    var generatedPairCode by remember { mutableStateOf<String?>(null) }
    var pairCodeRemainingSeconds by remember { mutableIntStateOf(0) }
    var generatePairCodeError by remember { mutableStateOf<String?>(null) }

    // --- Urządzenie B: formularz podłączenia do istniejącej ksywki ---
    var claimNicknameDraft by remember { mutableStateOf(TextFieldValue("")) }
    var claimCodeDraft by remember { mutableStateOf(TextFieldValue("")) }
    var claimError by remember { mutableStateOf<String?>(null) }
    var isClaimingDevice by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        purgeLegacyApiKeyPrefs(context)
    }

    val normalizedNicknameDraft = normalizeNicknameInput(nicknameDraft.text)
    val isEditingNickname = nicknameCardMode == NicknameCardMode.EDIT_OR_CREATE

    // Odliczanie ważności 6-cyfrowego kodu parowania na Urządzeniu A (15 minut -> 00:00)
    LaunchedEffect(showGeneratePairCodeDialog, generatedPairCode) {
        if (!showGeneratePairCodeDialog || generatedPairCode == null) return@LaunchedEffect
        while (pairCodeRemainingSeconds > 0) {
            delay(1.seconds)
            pairCodeRemainingSeconds = (pairCodeRemainingSeconds - 1).coerceAtLeast(0)
        }
    }

    // Weryfikacja dostępności ksywki na serwerze podczas wpisywania oraz edycji
    LaunchedEffect(isEditingNickname, normalizedNicknameDraft) {
        if (!isEditingNickname) return@LaunchedEffect

        val formatError = validateNickname(normalizedNicknameDraft)
        if (formatError != null) {
            nicknameAvailability = NicknameAvailabilityUiState.PENDING
            nicknameServerHint = null
            return@LaunchedEffect
        }

        nicknameAvailability = NicknameAvailabilityUiState.PENDING
        nicknameServerHint = "Sprawdzanie dostępności ksywki…"
        delay(350.milliseconds)

        when (val result = UserAccountApiClient.checkNicknameAvailability(normalizedNicknameDraft)) {
            NicknameAvailabilityResult.Available -> {
                nicknameAvailability = NicknameAvailabilityUiState.AVAILABLE
                nicknameServerHint = "Ksywka jest dostępna"
            }
            NicknameAvailabilityResult.Unavailable -> {
                nicknameAvailability = NicknameAvailabilityUiState.UNAVAILABLE
                nicknameServerHint = "Ta ksywka jest już zajęta"
            }
            is NicknameAvailabilityResult.Error -> {
                nicknameAvailability = NicknameAvailabilityUiState.ERROR
                nicknameServerHint = result.message
            }
        }
    }

    LaunchedEffect(nicknameCardMode) {
        when (nicknameCardMode) {
            NicknameCardMode.EDIT_OR_CREATE -> {
                nicknameFocusRequester.requestFocus()
                keyboardController?.show()
            }
            NicknameCardMode.CLAIM_EXISTING -> {
                claimNicknameFocusRequester.requestFocus()
                keyboardController?.show()
            }
            NicknameCardMode.OVERVIEW -> Unit
        }
    }

    LaunchedEffect(nicknameBannerMessage) {
        if (nicknameBannerMessage != null) {
            delay(3000.milliseconds)
            nicknameBannerMessage = null
        }
    }

    fun startEditingNickname() {
        nicknameDraft = TextFieldValue(
            text = savedNickname,
            selection = TextRange(savedNickname.length),
        )
        nicknameValidationError = null
        nicknameAvailability = NicknameAvailabilityUiState.PENDING
        nicknameServerHint = null
        nicknameBannerMessage = null
        nicknameCardMode = NicknameCardMode.EDIT_OR_CREATE
    }

    fun cancelEditingNickname() {
        if (isSavingNickname) return
        nicknameDraft = TextFieldValue(
            text = savedNickname,
            selection = TextRange(savedNickname.length),
        )
        nicknameValidationError = null
        nicknameAvailability = NicknameAvailabilityUiState.PENDING
        nicknameServerHint = null
        nicknameCardMode = NicknameCardMode.OVERVIEW
        focusManager.clearFocus()
        keyboardController?.hide()
    }

    fun startClaimingExistingNickname() {
        claimNicknameDraft = TextFieldValue("")
        claimCodeDraft = TextFieldValue("")
        claimError = null
        nicknameBannerMessage = null
        nicknameCardMode = NicknameCardMode.CLAIM_EXISTING
    }

    fun cancelClaimingExistingNickname() {
        if (isClaimingDevice) return
        claimError = null
        nicknameCardMode = NicknameCardMode.OVERVIEW
        focusManager.clearFocus()
        keyboardController?.hide()
    }

    fun submitNickname() {
        if (isSavingNickname) return
        val normalized = normalizeNicknameInput(nicknameDraft.text)
        val error = validateNickname(normalized)
        if (error != null) {
            nicknameValidationError = error
            return
        }
        if (nicknameAvailability != NicknameAvailabilityUiState.AVAILABLE) {
            return
        }

        isSavingNickname = true
        nicknameValidationError = null

        coroutineScope.launch {
            val result = UserAccountApiClient.registerOrUpdateNickname(
                context = context,
                rawNickname = normalized,
                installNonce = installNonce,
            )
            isSavingNickname = false

            when (result) {
                is SaveNicknameResult.Success -> {
                    savedNickname = result.nickname
                    hasLocalUserKey = UserAccountKeyStore.hasUserKey(context)
                    nicknameDraft = TextFieldValue(
                        text = result.nickname,
                        selection = TextRange(result.nickname.length),
                    )
                    installNonce = generateRandomBase64Url32()
                    nicknameValidationError = null
                    nicknameCardMode = NicknameCardMode.OVERVIEW
                    nicknameBannerMessage = "Zapisano ksywkę"
                    focusManager.clearFocus()
                    keyboardController?.hide()
                }
                SaveNicknameResult.NicknameTaken -> {
                    nicknameAvailability = NicknameAvailabilityUiState.UNAVAILABLE
                    nicknameServerHint = "Ta ksywka jest już zajęta"
                    nicknameValidationError = "Ta ksywka została właśnie zajęta. Wybierz inną."
                }
                is SaveNicknameResult.Error -> {
                    nicknameValidationError = result.message
                }
            }
        }
    }

    fun fetchNewPairingCode() {
        if (isGeneratingPairCode) return
        isGeneratingPairCode = true
        generatePairCodeError = null
        generatedPairCode = null
        pairCodeRemainingSeconds = 0

        coroutineScope.launch {
            val result = UserAccountApiClient.requestPairingCode(context)
            isGeneratingPairCode = false

            when (result) {
                is GeneratePairingCodeResult.Success -> {
                    generatedPairCode = result.pairCode
                    pairCodeRemainingSeconds = result.expiresInSeconds
                }
                GeneratePairingCodeResult.MissingLocalAccountKey -> {
                    hasLocalUserKey = false
                    generatePairCodeError =
                        "Brak klucza konta na tym urządzeniu. Wejdź w „Edytuj ksywkę” i zapisz ją na serwerze."
                }
                is GeneratePairingCodeResult.Error -> {
                    generatePairCodeError = result.message
                }
            }
        }
    }

    fun openPairSecondDeviceDialog() {
        showGeneratePairCodeDialog = true
        fetchNewPairingCode()
    }

    fun submitClaimPairedDevice() {
        if (isClaimingDevice) return
        val normalizedNick = normalizeNicknameInput(claimNicknameDraft.text)
        val nickError = validateNickname(normalizedNick)
        if (nickError != null) {
            claimError = nickError
            return
        }

        val cleanCode = filterPairingCodeDigits(claimCodeDraft.text)
        val codeError = validatePairingCode(cleanCode)
        if (codeError != null) {
            claimError = codeError
            return
        }

        isClaimingDevice = true
        claimError = null

        coroutineScope.launch {
            val result = UserAccountApiClient.claimPairedAccount(
                context = context,
                rawNickname = normalizedNick,
                rawPairCode = cleanCode,
            )
            isClaimingDevice = false

            when (result) {
                is ClaimPairingCodeResult.Success -> {
                    savedNickname = result.nickname
                    hasLocalUserKey = UserAccountKeyStore.hasUserKey(context)
                    nicknameDraft = TextFieldValue(
                        text = result.nickname,
                        selection = TextRange(result.nickname.length),
                    )
                    claimNicknameDraft = TextFieldValue("")
                    claimCodeDraft = TextFieldValue("")
                    claimError = null
                    nicknameCardMode = NicknameCardMode.OVERVIEW
                    nicknameBannerMessage = "Podłączono urządzenie do ksywki ${result.nickname}"
                    focusManager.clearFocus()
                    keyboardController?.hide()
                }
                ClaimPairingCodeResult.InvalidOrExpiredCode -> {
                    claimError = "Nieprawidłowa ksywka lub kod parowania (albo kod już wygasł)."
                }
                is ClaimPairingCodeResult.Error -> {
                    claimError = result.message
                }
            }
        }
    }

    fun confirmDeleteNickname() {
        if (isDeletingNickname) return
        isDeletingNickname = true
        deleteNicknameError = null

        coroutineScope.launch {
            val result = UserAccountApiClient.deleteAccountEverywhere(context)
            isDeletingNickname = false

            when (result) {
                DeleteNicknameResult.Success -> {
                    showDeleteNicknameDialog = false
                    deleteNicknameError = null
                    savedNickname = ""
                    hasLocalUserKey = false
                    nicknameDraft = TextFieldValue("")
                    nicknameValidationError = null
                    nicknameAvailability = NicknameAvailabilityUiState.PENDING
                    nicknameServerHint = null
                    nicknameCardMode = NicknameCardMode.OVERVIEW
                    installNonce = generateRandomBase64Url32()
                    nicknameBannerMessage = "Usunięto ksywkę i konto z serwera (tryb lokalny)"
                }
                is DeleteNicknameResult.Error -> {
                    deleteNicknameError = result.message
                }
            }
        }
    }

    // --- Dialog: Urządzenie A pokazuje jednorazowy 6-cyfrowy kod ważny 15 minut ---
    if (showGeneratePairCodeDialog) {
        val isExpired = generatedPairCode != null && pairCodeRemainingSeconds <= 0
        AlertDialog(
            onDismissRequest = {
                if (!isGeneratingPairCode) {
                    showGeneratePairCodeDialog = false
                }
            },
            icon = {
                Icon(
                    imageVector = Icons.Rounded.Devices,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
            },
            title = {
                Text(
                    text = "Połącz drugie urządzenie",
                    fontWeight = FontWeight.Bold,
                )
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "Na drugim urządzeniu otwórz Menu → „Podłącz urządzenie do istniejącej ksywki”, wpisz ksywkę „$savedNickname” oraz poniższy jednorazowy kod:",
                        style = MaterialTheme.typography.bodyMedium,
                    )

                    when {
                        isGeneratingPairCode -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 16.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator()
                            }
                        }
                        generatedPairCode != null -> {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(16.dp),
                                color = if (isExpired) {
                                    MaterialTheme.colorScheme.surfaceVariant
                                } else {
                                    MaterialTheme.colorScheme.primaryContainer
                                },
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 16.dp, horizontal = 12.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = formatPairingCodeForDisplay(generatedPairCode.orEmpty()),
                                        style = MaterialTheme.typography.headlineLarge,
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = 3.sp,
                                        textAlign = TextAlign.Center,
                                        color = if (isExpired) {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        } else {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        },
                                    )
                                    Text(
                                        text = if (isExpired) {
                                            "Kod wygasł — wygeneruj nowy"
                                        } else {
                                            "Jednorazowy kod ważny jeszcze: ${formatCountdownMmSs(pairCodeRemainingSeconds)}"
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (isExpired) {
                                            MaterialTheme.colorScheme.error
                                        } else {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        },
                                    )
                                }
                            }
                        }
                        generatePairCodeError != null -> {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.errorContainer,
                            ) {
                                Text(
                                    text = generatePairCodeError.orEmpty(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.padding(12.dp),
                                )
                            }
                        }
                    }
                }
            },
            dismissButton = {
                if (!isGeneratingPairCode && (isExpired || generatePairCodeError != null)) {
                    TextButton(onClick = { fetchNewPairingCode() }) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Nowy kod")
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { showGeneratePairCodeDialog = false },
                    enabled = !isGeneratingPairCode,
                ) {
                    Text("Zamknij")
                }
            },
        )
    }

    if (showDeleteNicknameDialog) {
        AlertDialog(
            onDismissRequest = {
                if (!isDeletingNickname) {
                    showDeleteNicknameDialog = false
                    deleteNicknameError = null
                }
            },
            icon = {
                Icon(
                    imageVector = Icons.Rounded.WarningAmber,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                )
            },
            title = {
                Text(
                    text = "Usunąć ksywkę?",
                    fontWeight = FontWeight.Bold,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Usunięcie ksywki wykasuje ją na tym urządzeniu oraz trwale usunie Twoje konto wraz ze wszystkimi informacjami zapisanymi na serwerze.",
                    )
                    Text(
                        text = "Uwaga: spowoduje to brak możliwości przesyłania raportów na serwer oraz brak synchronizacji postępu pomiędzy różnymi urządzeniami. Aplikacja będzie działać wyłącznie lokalnie na tym urządzeniu.",
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    if (deleteNicknameError != null) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.errorContainer,
                        ) {
                            Text(
                                text = deleteNicknameError.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(10.dp),
                            )
                        }
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showDeleteNicknameDialog = false
                        deleteNicknameError = null
                    },
                    enabled = !isDeletingNickname,
                ) {
                    Text("Anuluj")
                }
            },
            confirmButton = {
                Button(
                    onClick = { confirmDeleteNickname() },
                    enabled = !isDeletingNickname,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    Text(
                        text = if (isDeletingNickname) "Usuwanie…" else "Usuń ksywkę",
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            },
        )
    }

    val previewName = when (nicknameCardMode) {
        NicknameCardMode.EDIT_OR_CREATE -> nicknameDraft.text.trim()
        NicknameCardMode.CLAIM_EXISTING -> claimNicknameDraft.text.trim().ifEmpty { savedNickname }
        NicknameCardMode.OVERVIEW -> savedNickname
    }
    val initials = nicknameInitials(previewName)

    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Nagłówek ekranu Menu
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = "Menu",
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.Bold,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Twój profil i konfiguracja",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // Nowoczesna karta profilu z ksywką, edycją i parowaniem drugiego urządzenia
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (initials.isNotEmpty()) {
                            Text(
                                text = initials,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Person,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(30.dp),
                            )
                        }
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Ksywka",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = savedNickname.ifEmpty { "Nie ustawiono" },
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (savedNickname.isNotEmpty()) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (savedNickname.isEmpty()) {
                            Text(
                                text = "Tryb lokalny — brak raportów i synchronizacji",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                AnimatedContent(
                    targetState = nicknameCardMode,
                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                    label = "nickname_mode_transition",
                ) { mode ->
                    when (mode) {
                        NicknameCardMode.OVERVIEW -> {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                AnimatedVisibility(visible = nicknameBannerMessage != null) {
                                    Surface(
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(12.dp),
                                        color = MaterialTheme.colorScheme.secondaryContainer,
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Check,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                                modifier = Modifier.size(18.dp),
                                            )
                                            Text(
                                                text = nicknameBannerMessage.orEmpty(),
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Medium,
                                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                            )
                                        }
                                    }
                                }

                                if (savedNickname.isNotEmpty()) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        FilledTonalButton(
                                            onClick = { startEditingNickname() },
                                            modifier = Modifier.weight(1f),
                                            shape = RoundedCornerShape(14.dp),
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Edit,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp),
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = "Edytuj ksywkę",
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }

                                        OutlinedButton(
                                            onClick = {
                                                deleteNicknameError = null
                                                showDeleteNicknameDialog = true
                                            },
                                            modifier = Modifier.weight(1f),
                                            shape = RoundedCornerShape(14.dp),
                                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
                                            colors = ButtonDefaults.outlinedButtonColors(
                                                contentColor = MaterialTheme.colorScheme.error,
                                            ),
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.DeleteOutline,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp),
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = "Usuń ksywkę",
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }

                                    // Urządzenie A (które ma już ksywkę i ukryty klucz): parowanie drugiego urządzenia
                                    if (hasLocalUserKey) {
                                        OutlinedButton(
                                            onClick = { openPairSecondDeviceDialog() },
                                            modifier = Modifier.fillMaxWidth(),
                                            shape = RoundedCornerShape(14.dp),
                                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Devices,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp),
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = "Połącz drugie urządzenie",
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                        }
                                    } else {
                                        OutlinedButton(
                                            onClick = { startClaimingExistingNickname() },
                                            modifier = Modifier.fillMaxWidth(),
                                            shape = RoundedCornerShape(14.dp),
                                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Link,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp),
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = "Podłącz urządzenie do istniejącej ksywki",
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                        }
                                    }
                                } else {
                                    FilledTonalButton(
                                        onClick = { startEditingNickname() },
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(14.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Edit,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = "Ustaw nową ksywkę",
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }

                                    OutlinedButton(
                                        onClick = { startClaimingExistingNickname() },
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(14.dp),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Link,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = "Podłącz urządzenie do istniejącej ksywki",
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                            }
                        }

                        NicknameCardMode.EDIT_OR_CREATE -> {
                            val trimmedLength = nicknameDraft.text.trim().length
                            val localFormatError = validateNickname(nicknameDraft.text)
                            val isConfirmedAvailable =
                                localFormatError == null &&
                                    nicknameAvailability == NicknameAvailabilityUiState.AVAILABLE
                            val canSave = isConfirmedAvailable && !isSavingNickname

                            val supportingMessage = when {
                                nicknameValidationError != null -> nicknameValidationError.orEmpty()
                                nicknameDraft.text.isNotBlank() && localFormatError != null -> localFormatError
                                nicknameServerHint != null -> nicknameServerHint.orEmpty()
                                else -> "Od $MIN_NICKNAME_LENGTH do $MAX_NICKNAME_LENGTH znaków"
                            }

                            val isFieldError = nicknameValidationError != null ||
                                nicknameAvailability == NicknameAvailabilityUiState.UNAVAILABLE ||
                                nicknameAvailability == NicknameAvailabilityUiState.ERROR

                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                OutlinedTextField(
                                    value = nicknameDraft,
                                    onValueChange = { newValue ->
                                        val filtered = newValue.text.replace("\n", "").replace("\r", "")
                                        if (filtered.length <= MAX_NICKNAME_LENGTH) {
                                            val nextValue = if (filtered == newValue.text) {
                                                newValue
                                            } else {
                                                TextFieldValue(
                                                    text = filtered,
                                                    selection = TextRange(filtered.length),
                                                )
                                            }
                                            val textChanged =
                                                normalizeNicknameInput(nextValue.text) != normalizedNicknameDraft
                                            nicknameDraft = nextValue
                                            if (textChanged) {
                                                nicknameAvailability = NicknameAvailabilityUiState.PENDING
                                                nicknameServerHint = null
                                                nicknameValidationError = null
                                            }
                                        }
                                    },
                                    enabled = !isSavingNickname,
                                    label = { Text("Twoja ksywka") },
                                    placeholder = { Text("np. BystryLisek") },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Rounded.Person,
                                            contentDescription = null,
                                        )
                                    },
                                    trailingIcon = {
                                        if (nicknameDraft.text.isNotEmpty() && !isSavingNickname) {
                                            IconButton(
                                                onClick = {
                                                    nicknameDraft = TextFieldValue("")
                                                    nicknameAvailability = NicknameAvailabilityUiState.PENDING
                                                    nicknameServerHint = null
                                                    nicknameValidationError = null
                                                }
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Close,
                                                    contentDescription = "Wyczyść pole",
                                                )
                                            }
                                        }
                                    },
                                    supportingText = {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Text(
                                                text = supportingMessage,
                                                color = when {
                                                    isFieldError -> MaterialTheme.colorScheme.error
                                                    isConfirmedAvailable -> AvailabilityGreenColor
                                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                                },
                                                modifier = Modifier.weight(1f),
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = "$trimmedLength / $MAX_NICKNAME_LENGTH",
                                                fontSize = 12.sp,
                                            )
                                        }
                                    },
                                    isError = isFieldError,
                                    singleLine = true,
                                    shape = RoundedCornerShape(14.dp),
                                    keyboardOptions = KeyboardOptions(
                                        capitalization = KeyboardCapitalization.Words,
                                        imeAction = ImeAction.Done,
                                    ),
                                    keyboardActions = KeyboardActions(
                                        onDone = {
                                            if (canSave) {
                                                submitNickname()
                                            }
                                        },
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .focusRequester(nicknameFocusRequester),
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    OutlinedButton(
                                        onClick = { cancelEditingNickname() },
                                        enabled = !isSavingNickname,
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(14.dp),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                    ) {
                                        Text(text = "Anuluj")
                                    }

                                    Button(
                                        onClick = { submitNickname() },
                                        enabled = canSave,
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(14.dp),
                                    ) {
                                        NicknameSaveStatusIcon(
                                            isConfirmedAvailable = isConfirmedAvailable && !isSavingNickname,
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = if (isSavingNickname) "Zapisywanie…" else "Zapisz",
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }

                                // Na Urządzeniu B (szczególnie po świeżej instalacji) szybkie przejście do parowania
                                if (!hasLocalUserKey) {
                                    HorizontalDivider(modifier = Modifier.padding(top = 4.dp))
                                    OutlinedButton(
                                        onClick = { startClaimingExistingNickname() },
                                        enabled = !isSavingNickname,
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(14.dp),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Link,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = "Podłącz urządzenie do istniejącej ksywki",
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                            }
                        }

                        NicknameCardMode.CLAIM_EXISTING -> {
                            val claimNickValid = validateNickname(claimNicknameDraft.text) == null
                            val claimDigits = filterPairingCodeDigits(claimCodeDraft.text)
                            val canClaim =
                                claimNickValid &&
                                    claimDigits.length == PAIRING_CODE_LENGTH &&
                                    !isClaimingDevice

                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text(
                                    text = "Podłącz urządzenie do istniejącej ksywki",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary,
                                )

                                OutlinedTextField(
                                    value = claimNicknameDraft,
                                    onValueChange = { newValue ->
                                        val filtered = newValue.text.replace("\n", "").replace("\r", "")
                                        if (filtered.length <= MAX_NICKNAME_LENGTH) {
                                            claimNicknameDraft = if (filtered == newValue.text) {
                                                newValue
                                            } else {
                                                TextFieldValue(
                                                    text = filtered,
                                                    selection = TextRange(filtered.length),
                                                )
                                            }
                                            claimError = null
                                        }
                                    },
                                    enabled = !isClaimingDevice,
                                    label = { Text("Istniejąca ksywka") },
                                    placeholder = { Text("np. BystryLisek") },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Rounded.Person,
                                            contentDescription = null,
                                        )
                                    },
                                    trailingIcon = {
                                        if (claimNicknameDraft.text.isNotEmpty() && !isClaimingDevice) {
                                            IconButton(
                                                onClick = {
                                                    claimNicknameDraft = TextFieldValue("")
                                                    claimError = null
                                                }
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Close,
                                                    contentDescription = "Wyczyść ksywkę",
                                                )
                                            }
                                        }
                                    },
                                    singleLine = true,
                                    shape = RoundedCornerShape(14.dp),
                                    keyboardOptions = KeyboardOptions(
                                        capitalization = KeyboardCapitalization.Words,
                                        imeAction = ImeAction.Next,
                                    ),
                                    keyboardActions = KeyboardActions(
                                        onNext = { claimCodeFocusRequester.requestFocus() },
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .focusRequester(claimNicknameFocusRequester),
                                )

                                OutlinedTextField(
                                    value = claimCodeDraft,
                                    onValueChange = { newValue ->
                                        val digitsOnly = filterPairingCodeDigits(newValue.text)
                                        claimCodeDraft = TextFieldValue(
                                            text = digitsOnly,
                                            selection = TextRange(digitsOnly.length),
                                        )
                                        claimError = null
                                    },
                                    enabled = !isClaimingDevice,
                                    label = { Text("6-cyfrowy kod parowania") },
                                    placeholder = { Text("000000") },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Rounded.Pin,
                                            contentDescription = null,
                                        )
                                    },
                                    trailingIcon = {
                                        if (claimCodeDraft.text.isNotEmpty() && !isClaimingDevice) {
                                            IconButton(
                                                onClick = {
                                                    claimCodeDraft = TextFieldValue("")
                                                    claimError = null
                                                }
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Close,
                                                    contentDescription = "Wyczyść kod",
                                                )
                                            }
                                        }
                                    },
                                    supportingText = {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Text(
                                                text = claimError
                                                    ?: "Wygeneruj kod na pierwszym urządzeniu (ważny 15 min)",
                                                color = if (claimError != null) {
                                                    MaterialTheme.colorScheme.error
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                },
                                                modifier = Modifier.weight(1f),
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = "${claimDigits.length} / $PAIRING_CODE_LENGTH",
                                                fontSize = 12.sp,
                                            )
                                        }
                                    },
                                    isError = claimError != null,
                                    singleLine = true,
                                    shape = RoundedCornerShape(14.dp),
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.NumberPassword,
                                        imeAction = ImeAction.Done,
                                    ),
                                    keyboardActions = KeyboardActions(
                                        onDone = {
                                            if (canClaim) {
                                                submitClaimPairedDevice()
                                            }
                                        },
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .focusRequester(claimCodeFocusRequester),
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    OutlinedButton(
                                        onClick = { cancelClaimingExistingNickname() },
                                        enabled = !isClaimingDevice,
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(14.dp),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                    ) {
                                        Text(text = "Anuluj")
                                    }

                                    Button(
                                        onClick = { submitClaimPairedDevice() },
                                        enabled = canClaim,
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(14.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Link,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = if (isClaimingDevice) "Łączenie…" else "Podłącz",
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.weight(1f, fill = false))

        // Klawisz powrotu do strony głównej aplikacji
        Button(
            onClick = {
                focusManager.clearFocus()
                keyboardController?.hide()
                onHomeClicked()
            },
            modifier = Modifier.padding(top = 4.dp, bottom = 16.dp),
        ) {
            Icon(
                painter = painterResource(id = R.drawable.baseline_home_24),
                contentDescription = "Ekran główny",
            )
        }
    }
}
