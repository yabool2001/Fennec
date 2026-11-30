package school.fennec

import android.content.Context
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

private const val MAX_WHATSAPP_NUMBERS = 3
private const val WHATSAPP_NUMBERS_FILE = "whatsapp_numbers.json"

data class CountryDialOption(
    val name: String,
    val isoCode: String,
    val flag: String,
    val dialCode: String
)

private val supportedCountries = listOf(
    CountryDialOption("Polska", "PL", "🇵🇱", "+48"),
    CountryDialOption("Niemcy", "DE", "🇩🇪", "+49"),
    CountryDialOption("Wielka Brytania", "GB", "🇬🇧", "+44"),
    CountryDialOption("USA / Kanada", "US", "🇺🇸", "+1"),
    CountryDialOption("Ukraina", "UA", "🇺🇦", "+380"),
    CountryDialOption("Czechy", "CZ", "🇨🇿", "+420"),
    CountryDialOption("Słowacja", "SK", "🇸🇰", "+421"),
    CountryDialOption("Francja", "FR", "🇫🇷", "+33"),
    CountryDialOption("Hiszpania", "ES", "🇪🇸", "+34"),
    CountryDialOption("Włochy", "IT", "🇮🇹", "+39"),
    CountryDialOption("Holandia", "NL", "🇳🇱", "+31"),
    CountryDialOption("Norwegia", "NO", "🇳🇴", "+47"),
    CountryDialOption("Szwecja", "SE", "🇸🇪", "+46"),
    CountryDialOption("Irlandia", "IE", "🇮🇪", "+353"),
    CountryDialOption("Austria", "AT", "🇦🇹", "+43"),
    CountryDialOption("Szwajcaria", "CH", "🇨🇭", "+41")
)

data class WhatsAppNumberEntry(
    val phone: String,
    val notificationsEnabled: Boolean = true,
)

private val countriesByLongestDialCode = supportedCountries.sortedByDescending { it.dialCode.length }

fun loadWhatsAppNumbers(context: Context): List<WhatsAppNumberEntry> {
    val file = File(context.filesDir, WHATSAPP_NUMBERS_FILE)
    if (!file.exists()) return emptyList()
    return try {
        val arr = JSONArray(file.readText())
        val list = mutableListOf<WhatsAppNumberEntry>()
        val seenPhones = mutableSetOf<String>()
        for (i in 0 until arr.length()) {
            val rawItem = arr.opt(i) ?: continue
            val entry = when (rawItem) {
                is JSONObject -> {
                    val phone = rawItem.optString("phone", "").trim()
                    val enabled = rawItem.optBoolean("notificationsEnabled", true)
                    if (phone.isNotEmpty()) WhatsAppNumberEntry(phone, enabled) else null
                }
                is String -> {
                    val phone = rawItem.trim()
                    if (phone.isNotEmpty()) WhatsAppNumberEntry(phone, true) else null
                }
                else -> null
            }
            if (entry != null && seenPhones.add(entry.phone) && list.size < MAX_WHATSAPP_NUMBERS) {
                list.add(entry)
            }
        }
        list
    } catch (_: Exception) {
        emptyList()
    }
}

fun saveWhatsAppNumbers(context: Context, entries: List<WhatsAppNumberEntry>) {
    try {
        val arr = JSONArray()
        entries.take(MAX_WHATSAPP_NUMBERS).forEach { entry ->
            arr.put(
                JSONObject().apply {
                    put("phone", entry.phone)
                    put("notificationsEnabled", entry.notificationsEnabled)
                }
            )
        }
        val file = File(context.filesDir, WHATSAPP_NUMBERS_FILE)
        file.writeText(arr.toString(2))
    } catch (e: Exception) {
        e.printStackTrace()
    }
}

private fun detectCountryByPrefix(phone: String): CountryDialOption? {
    val compact = phone.trim().replace(" ", "").replace("-", "")
    if (!compact.startsWith("+")) return null
    return countriesByLongestDialCode.firstOrNull { compact.startsWith(it.dialCode) }
}

private fun formatPhoneForDisplay(canonicalPhone: String): String {
    val country = detectCountryByPrefix(canonicalPhone) ?: return canonicalPhone
    val localPart = canonicalPhone.removePrefix(country.dialCode)
    if (localPart.isEmpty()) return canonicalPhone
    val groupedLocal = localPart.chunked(3).joinToString(" ")
    return "${country.dialCode} $groupedLocal"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MenuScreen(
    onHomeClicked: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    var savedNumbers by remember { mutableStateOf(loadWhatsAppNumbers(context)) }
    var selectedCountry by remember { mutableStateOf<CountryDialOption?>(null) }
    var countryMenuExpanded by remember { mutableStateOf(false) }
    var phoneInput by remember { mutableStateOf(TextFieldValue("")) }

    var feedbackMessage by remember { mutableStateOf<String?>(null) }
    var isFeedbackError by remember { mutableStateOf(false) }

    val isLimitReached = savedNumbers.size >= MAX_WHATSAPP_NUMBERS

    fun submitPhoneNumber() {
        if (savedNumbers.size >= MAX_WHATSAPP_NUMBERS) {
            feedbackMessage = "Osiągnięto limit $MAX_WHATSAPP_NUMBERS numerów. Usuń istniejący numer, aby dodać nowy."
            isFeedbackError = true
            return
        }

        val rawInput = phoneInput.text.trim()
        if (rawInput.isEmpty()) {
            feedbackMessage = "Wprowadź numer telefonu."
            isFeedbackError = true
            return
        }

        val cleaned = rawInput.replace(Regex("[\\s\\-()]"), "")
        val normalized = when {
            cleaned.startsWith("+") -> cleaned
            cleaned.startsWith("00") -> "+" + cleaned.substring(2)
            selectedCountry != null -> selectedCountry!!.dialCode + cleaned.trimStart('0')
            else -> {
                feedbackMessage = "Wpisz numer z kodem kraju (np. +48123456789) lub wybierz kraj z listy."
                isFeedbackError = true
                return
            }
        }

        val digitsOnly = normalized.removePrefix("+")
        val matchedCountry = detectCountryByPrefix(normalized)
        val localDigitsCount = if (matchedCountry != null) {
            normalized.removePrefix(matchedCountry.dialCode).length
        } else {
            digitsOnly.length
        }

        if (!normalized.startsWith("+") || !digitsOnly.all { it.isDigit() } || digitsOnly.length !in 8..15 || localDigitsCount < 5) {
            feedbackMessage = "Nieprawidłowy format numeru telefonu (np. +48123456789)."
            isFeedbackError = true
            return
        }

        if (savedNumbers.any { it.phone == normalized }) {
            feedbackMessage = "Ten numer jest już na liście dodanych numerów."
            isFeedbackError = true
            return
        }

        val updated = savedNumbers + WhatsAppNumberEntry(phone = normalized, notificationsEnabled = true)
        savedNumbers = updated
        saveWhatsAppNumbers(context, updated)

        phoneInput = TextFieldValue("")
        selectedCountry = null
        feedbackMessage = "Dodano numer ${formatPhoneForDisplay(normalized)}"
        isFeedbackError = false

        if (updated.size >= MAX_WHATSAPP_NUMBERS) {
            focusManager.clearFocus()
            keyboardController?.hide()
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Nagłówek ekranu Menu
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "Menu",
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Zarządzanie numerami WhatsApp",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        // Karta dodawania nowego numeru
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .background(Color(0xFF25D366), CircleShape)
                    )
                    Text(
                        text = "Dodaj numer WhatsApp",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }

                // Wybór kraju (opcjonalny - automatycznie wpisuje kod kraju np. +48)
                ExposedDropdownMenuBox(
                    expanded = countryMenuExpanded && !isLimitReached,
                    onExpandedChange = {
                        if (!isLimitReached) {
                            countryMenuExpanded = !countryMenuExpanded
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedTextField(
                        value = selectedCountry?.let { "${it.flag}  ${it.name} (${it.dialCode})" }
                            ?: "Wybierz kraj (opcjonalnie)",
                        onValueChange = {},
                        readOnly = true,
                        enabled = !isLimitReached,
                        label = { Text("Kraj i kod kierunkowy") },
                        trailingIcon = {
                            ExposedDropdownMenuDefaults.TrailingIcon(expanded = countryMenuExpanded && !isLimitReached)
                        },
                        singleLine = true,
                        modifier = Modifier
                            .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                            .fillMaxWidth()
                    )

                    ExposedDropdownMenu(
                        expanded = countryMenuExpanded && !isLimitReached,
                        onDismissRequest = { countryMenuExpanded = false }
                    ) {
                        supportedCountries.forEach { country ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = "${country.flag}  ${country.name} (${country.dialCode})",
                                        style = MaterialTheme.typography.bodyLarge
                                    )
                                },
                                onClick = {
                                    val previousText = phoneInput.text.trim()
                                    val existingPrefix = detectCountryByPrefix(previousText)
                                    val localRemainder = when {
                                        existingPrefix != null -> previousText.removePrefix(existingPrefix.dialCode).trim()
                                        previousText.startsWith("+") -> ""
                                        else -> previousText
                                    }
                                    val newText = country.dialCode + localRemainder
                                    selectedCountry = country
                                    phoneInput = TextFieldValue(
                                        text = newText,
                                        selection = TextRange(newText.length)
                                    )
                                    feedbackMessage = null
                                    countryMenuExpanded = false
                                }
                            )
                        }
                    }
                }

                // Pole wpisywania numeru + przycisk OK
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = phoneInput,
                        onValueChange = { newValue ->
                            val filteredText = newValue.text.filter { it.isDigit() || it == '+' || it == ' ' || it == '-' }
                            val updatedValue = if (filteredText == newValue.text) {
                                newValue
                            } else {
                                TextFieldValue(
                                    text = filteredText,
                                    selection = TextRange(filteredText.length)
                                )
                            }
                            phoneInput = updatedValue
                            val detected = detectCountryByPrefix(filteredText)
                            if (detected != null) {
                                selectedCountry = detected
                            } else if (filteredText.startsWith("+") || filteredText.isEmpty()) {
                                selectedCountry = null
                            }
                            if (feedbackMessage != null) {
                                feedbackMessage = null
                            }
                        },
                        enabled = !isLimitReached,
                        label = { Text("Numer telefonu") },
                        placeholder = {
                            Text(
                                if (selectedCountry != null) "${selectedCountry!!.dialCode}123456789"
                                else "+48123456789"
                            )
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Phone,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = { submitPhoneNumber() }
                        ),
                        modifier = Modifier.weight(1f)
                    )

                    Button(
                        onClick = { submitPhoneNumber() },
                        enabled = !isLimitReached,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF25D366),
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 16.dp)
                    ) {
                        Text(
                            text = "OK",
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Text(
                    text = if (isLimitReached) {
                        "Osiągnięto limit $MAX_WHATSAPP_NUMBERS numerów. Usuń numer z listy poniżej, aby dodać inny."
                    } else {
                        "Wpisz cały numer z kodem kraju (np. +48123456789) albo wybierz kraj powyżej."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // Komunikat zwrotny
                val message = feedbackMessage
                if (message != null) {
                    val bannerBg = if (isFeedbackError) {
                        MaterialTheme.colorScheme.errorContainer
                    } else {
                        Color(0xFFE6F7ED)
                    }
                    val bannerTextColor = if (isFeedbackError) {
                        MaterialTheme.colorScheme.onErrorContainer
                    } else {
                        Color(0xFF145A32)
                    }

                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        color = bannerBg
                    ) {
                        Text(
                            text = message,
                            color = bannerTextColor,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }
            }
        }

        // Estetyczne pole z dodanymi numerami WhatsApp
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Dodane numery WhatsApp",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )

                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = if (isLimitReached) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        }
                    ) {
                        Text(
                            text = "${savedNumbers.size} / $MAX_WHATSAPP_NUMBERS",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (isLimitReached) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }

                if (savedNumbers.isEmpty()) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Text(
                            text = "Brak dodanych numerów.\nMożesz dodać maksymalnie $MAX_WHATSAPP_NUMBERS numery telefonów.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 20.dp, horizontal = 12.dp)
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        savedNumbers.forEach { entry ->
                            val country = detectCountryByPrefix(entry.phone)
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = country?.flag ?: "📱",
                                        fontSize = 20.sp
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = formatPhoneForDisplay(entry.phone),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        if (country != null) {
                                            Text(
                                                text = country.name,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    IconButton(
                                        onClick = {
                                            val newEnabled = !entry.notificationsEnabled
                                            val updated = savedNumbers.map { item ->
                                                if (item.phone == entry.phone) {
                                                    item.copy(notificationsEnabled = newEnabled)
                                                } else {
                                                    item
                                                }
                                            }
                                            savedNumbers = updated
                                            saveWhatsAppNumbers(context, updated)
                                            feedbackMessage = if (newEnabled) {
                                                "Włączono raporty dla ${formatPhoneForDisplay(entry.phone)}"
                                            } else {
                                                "Wyłączono raporty dla ${formatPhoneForDisplay(entry.phone)}"
                                            }
                                            isFeedbackError = false
                                        },
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        Icon(
                                            painter = painterResource(
                                                id = if (entry.notificationsEnabled) {
                                                    R.drawable.outline_notifications_24
                                                } else {
                                                    R.drawable.outline_notifications_off_24
                                                }
                                            ),
                                            contentDescription = if (entry.notificationsEnabled) {
                                                "Wyłącz powiadomienia z raportami"
                                            } else {
                                                "Włącz powiadomienia z raportami"
                                            },
                                            tint = if (entry.notificationsEnabled) {
                                                Color(0xFF1E9E50)
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(16.dp))
                                    IconButton(
                                        onClick = {
                                            val updated = savedNumbers.filterNot { it.phone == entry.phone }
                                            savedNumbers = updated
                                            saveWhatsAppNumbers(context, updated)
                                            feedbackMessage = "Usunięto numer ${formatPhoneForDisplay(entry.phone)}"
                                            isFeedbackError = false
                                        },
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        Icon(
                                            painter = painterResource(id = R.drawable.outline_delete_24),
                                            contentDescription = "Usuń numer",
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(20.dp)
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
            modifier = Modifier.padding(top = 4.dp, bottom = 16.dp)
        ) {
            Icon(
                painter = painterResource(id = R.drawable.baseline_home_24),
                contentDescription = "Ekran główny"
            )
        }
    }
}
