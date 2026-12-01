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
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.io.File
import kotlin.time.Duration.Companion.milliseconds

private const val USER_PROFILE_FILE = "user_profile.json"
private const val MIN_NICKNAME_LENGTH = 2
private const val MAX_NICKNAME_LENGTH = 20

private val ALLOWED_NICKNAME_REGEX = Regex("^[\\p{L}\\p{N} _-]+$")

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

fun validateNickname(rawInput: String): String? {
    val normalized = rawInput.trim().replace(Regex("\\s+"), " ")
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
fun MenuScreen(
    onHomeClicked: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val nicknameFocusRequester = remember { FocusRequester() }
    val apiKeyFocusRequester = remember { FocusRequester() }

    // --- Stan ksywki ---
    var savedNickname by remember { mutableStateOf(loadUserNickname(context)) }
    var isEditingNickname by remember { mutableStateOf(savedNickname.isEmpty()) }
    var nicknameDraft by remember {
        mutableStateOf(
            TextFieldValue(
                text = savedNickname,
                selection = TextRange(savedNickname.length),
            )
        )
    }
    var nicknameValidationError by remember { mutableStateOf<String?>(null) }
    var nicknameSavedBannerVisible by remember { mutableStateOf(false) }

    // --- Stan API_KEY ---
    var savedMenuApiKey by remember { mutableStateOf(loadSavedMenuApiKey(context)) }
    val hasBuildConfigApiKey = remember { BuildConfig.FENNEC_API_KEY.isNotBlank() }
    var isEditingApiKey by remember { mutableStateOf(false) }
    var apiKeyDraft by remember { mutableStateOf(TextFieldValue("")) }
    var apiKeyValidationError by remember { mutableStateOf<String?>(null) }
    var apiKeySavedBannerMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(isEditingNickname) {
        if (isEditingNickname) {
            nicknameFocusRequester.requestFocus()
            keyboardController?.show()
        }
    }

    LaunchedEffect(isEditingApiKey) {
        if (isEditingApiKey) {
            apiKeyFocusRequester.requestFocus()
            keyboardController?.show()
        }
    }

    LaunchedEffect(nicknameSavedBannerVisible) {
        if (nicknameSavedBannerVisible) {
            delay(2500.milliseconds)
            nicknameSavedBannerVisible = false
        }
    }

    LaunchedEffect(apiKeySavedBannerMessage) {
        if (apiKeySavedBannerMessage != null) {
            delay(2500.milliseconds)
            apiKeySavedBannerMessage = null
        }
    }

    fun startEditingNickname() {
        nicknameDraft = TextFieldValue(
            text = savedNickname,
            selection = TextRange(savedNickname.length),
        )
        nicknameValidationError = null
        nicknameSavedBannerVisible = false
        isEditingApiKey = false
        isEditingNickname = true
    }

    fun cancelEditingNickname() {
        nicknameDraft = TextFieldValue(
            text = savedNickname,
            selection = TextRange(savedNickname.length),
        )
        nicknameValidationError = null
        isEditingNickname = false
        focusManager.clearFocus()
        keyboardController?.hide()
    }

    fun submitNickname() {
        val normalized = nicknameDraft.text.trim().replace(Regex("\\s+"), " ")
        val error = validateNickname(normalized)
        if (error != null) {
            nicknameValidationError = error
            return
        }

        savedNickname = normalized
        saveUserNickname(context, normalized)
        nicknameDraft = TextFieldValue(
            text = normalized,
            selection = TextRange(normalized.length),
        )
        nicknameValidationError = null
        isEditingNickname = false
        nicknameSavedBannerVisible = true
        focusManager.clearFocus()
        keyboardController?.hide()
    }

    fun startEditingApiKey() {
        apiKeyDraft = TextFieldValue("")
        apiKeyValidationError = null
        apiKeySavedBannerMessage = null
        if (savedNickname.isNotEmpty()) {
            isEditingNickname = false
        }
        isEditingApiKey = true
    }

    fun cancelEditingApiKey() {
        apiKeyDraft = TextFieldValue("")
        apiKeyValidationError = null
        isEditingApiKey = false
        focusManager.clearFocus()
        keyboardController?.hide()
    }

    fun submitApiKey() {
        val cleaned = apiKeyDraft.text.trim()
        val error = validateApiKey(cleaned)
        if (error != null) {
            apiKeyValidationError = error
            return
        }

        saveMenuApiKey(context, cleaned)
        savedMenuApiKey = cleaned
        apiKeyDraft = TextFieldValue("")
        apiKeyValidationError = null
        isEditingApiKey = false
        apiKeySavedBannerMessage = "Zapisano klucz API"
        focusManager.clearFocus()
        keyboardController?.hide()
    }

    val previewName = if (isEditingNickname) nicknameDraft.text.trim() else savedNickname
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

        // Nowoczesna karta profilu z ksywką i trybem edycji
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
                    }
                }

                AnimatedContent(
                    targetState = isEditingNickname,
                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                    label = "nickname_edit_transition",
                ) { editing ->
                    if (!editing) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            AnimatedVisibility(visible = nicknameSavedBannerVisible) {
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
                                            text = "Zapisano ksywkę",
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        )
                                    }
                                }
                            }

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
                                    text = "Edytuj ksywkę",
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    } else {
                        val trimmedLength = nicknameDraft.text.trim().length
                        val hasChanged = nicknameDraft.text.trim().replace(Regex("\\s+"), " ") != savedNickname
                        val canSave = validateNickname(nicknameDraft.text) == null && (savedNickname.isEmpty() || hasChanged)

                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            OutlinedTextField(
                                value = nicknameDraft,
                                onValueChange = { newValue ->
                                    val filtered = newValue.text.replace("\n", "").replace("\r", "")
                                    if (filtered.length <= MAX_NICKNAME_LENGTH) {
                                        nicknameDraft = if (filtered == newValue.text) {
                                            newValue
                                        } else {
                                            TextFieldValue(
                                                text = filtered,
                                                selection = TextRange(filtered.length),
                                            )
                                        }
                                        nicknameValidationError = null
                                    }
                                },
                                label = { Text("Twoja ksywka") },
                                placeholder = { Text("np. BystryLisek") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.Person,
                                        contentDescription = null,
                                    )
                                },
                                trailingIcon = {
                                    if (nicknameDraft.text.isNotEmpty()) {
                                        IconButton(
                                            onClick = {
                                                nicknameDraft = TextFieldValue("")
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
                                            text = nicknameValidationError
                                                ?: "Od $MIN_NICKNAME_LENGTH do $MAX_NICKNAME_LENGTH znaków",
                                            modifier = Modifier.weight(1f),
                                        )
                                        Text(
                                            text = "$trimmedLength / $MAX_NICKNAME_LENGTH",
                                            fontSize = 12.sp,
                                        )
                                    }
                                },
                                isError = nicknameValidationError != null,
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                keyboardOptions = KeyboardOptions(
                                    capitalization = KeyboardCapitalization.Words,
                                    imeAction = ImeAction.Done,
                                ),
                                keyboardActions = KeyboardActions(
                                    onDone = { submitNickname() },
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(nicknameFocusRequester),
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                if (savedNickname.isNotEmpty()) {
                                    OutlinedButton(
                                        onClick = { cancelEditingNickname() },
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(14.dp),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                    ) {
                                        Text(text = "Anuluj")
                                    }
                                }

                                Button(
                                    onClick = { submitNickname() },
                                    enabled = canSave,
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(14.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Zapisz",
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Karta konfiguracji API_KEY (dokładnie 25 znaków, maskowany gwiazdkami)
        val hasMenuApiKey = savedMenuApiKey.length == API_KEY_REQUIRED_LENGTH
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
                            .background(MaterialTheme.colorScheme.secondaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Key,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(28.dp),
                        )
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Klucz API (raporty)",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = when {
                                hasMenuApiKey -> maskApiKey(API_KEY_REQUIRED_LENGTH)
                                hasBuildConfigApiKey -> maskApiKey(API_KEY_REQUIRED_LENGTH)
                                else -> "Nie ustawiono"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (hasMenuApiKey || hasBuildConfigApiKey) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = when {
                                hasMenuApiKey -> "Zapisany w aplikacji ($API_KEY_REQUIRED_LENGTH znaków)"
                                hasBuildConfigApiKey -> "Używany domyślny klucz z konfiguracji"
                                else -> "Wymagany klucz o długości $API_KEY_REQUIRED_LENGTH znaków"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                AnimatedContent(
                    targetState = isEditingApiKey,
                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                    label = "api_key_edit_transition",
                ) { editing ->
                    if (!editing) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            AnimatedVisibility(visible = apiKeySavedBannerMessage != null) {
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
                                            text = apiKeySavedBannerMessage.orEmpty(),
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        )
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                FilledTonalButton(
                                    onClick = { startEditingApiKey() },
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(14.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Edit,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = if (hasMenuApiKey) "Zmień klucz" else "Dodaj klucz API",
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }

                                if (hasMenuApiKey) {
                                    OutlinedButton(
                                        onClick = {
                                            clearMenuApiKey(context)
                                            savedMenuApiKey = ""
                                            apiKeySavedBannerMessage = "Usunięto klucz z aplikacji"
                                        },
                                        shape = RoundedCornerShape(14.dp),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                    ) {
                                        Text(text = "Usuń")
                                    }
                                }
                            }
                        }
                    } else {
                        val trimmedLength = apiKeyDraft.text.trim().length
                        val canSaveKey = validateApiKey(apiKeyDraft.text) == null

                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            OutlinedTextField(
                                value = apiKeyDraft,
                                onValueChange = { newValue ->
                                    val filtered = newValue.text
                                        .replace("\n", "")
                                        .replace("\r", "")
                                        .filterNot { it.isWhitespace() }
                                    if (filtered.length <= API_KEY_REQUIRED_LENGTH) {
                                        apiKeyDraft = if (filtered == newValue.text) {
                                            newValue
                                        } else {
                                            TextFieldValue(
                                                text = filtered,
                                                selection = TextRange(filtered.length),
                                            )
                                        }
                                        apiKeyValidationError = null
                                    }
                                },
                                label = { Text("API_KEY ($API_KEY_REQUIRED_LENGTH znaków)") },
                                placeholder = { Text(maskApiKey(API_KEY_REQUIRED_LENGTH)) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.Key,
                                        contentDescription = null,
                                    )
                                },
                                trailingIcon = {
                                    if (apiKeyDraft.text.isNotEmpty()) {
                                        IconButton(
                                            onClick = {
                                                apiKeyDraft = TextFieldValue("")
                                                apiKeyValidationError = null
                                            }
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Close,
                                                contentDescription = "Wyczyść klucz",
                                            )
                                        }
                                    }
                                },
                                visualTransformation = PasswordVisualTransformation('*'),
                                supportingText = {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(
                                            text = apiKeyValidationError
                                                ?: "Dokładnie $API_KEY_REQUIRED_LENGTH znaków (zakryty gwiazdkami)",
                                            modifier = Modifier.weight(1f),
                                        )
                                        Text(
                                            text = "$trimmedLength / $API_KEY_REQUIRED_LENGTH",
                                            fontSize = 12.sp,
                                        )
                                    }
                                },
                                isError = apiKeyValidationError != null,
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Password,
                                    imeAction = ImeAction.Done,
                                ),
                                keyboardActions = KeyboardActions(
                                    onDone = { submitApiKey() },
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(apiKeyFocusRequester),
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                OutlinedButton(
                                    onClick = { cancelEditingApiKey() },
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(14.dp),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                ) {
                                    Text(text = "Anuluj")
                                }

                                Button(
                                    onClick = { submitApiKey() },
                                    enabled = canSaveKey,
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(14.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Zapisz",
                                        fontWeight = FontWeight.SemiBold,
                                    )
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
