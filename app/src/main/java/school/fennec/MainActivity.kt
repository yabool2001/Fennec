package school.fennec

import android.app.Activity
import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import java.io.File
import school.fennec.ui.theme.FennecTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            FennecTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    val configuration = LocalConfiguration.current
                    val screenWidth = configuration.screenWidthDp.dp
                    val screenHeight = configuration.screenHeightDp.dp
                    val isLandscape = screenWidth > screenHeight

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        val appModifier = if (isLandscape) {
                            val portraitWidth = (screenHeight * 0.62f)
                                .coerceAtLeast(minOf(412.dp, screenHeight))
                                .coerceAtMost(screenWidth)
                            Modifier
                                .width(portraitWidth)
                                .fillMaxHeight()
                        } else {
                            Modifier.fillMaxSize()
                        }
                        FennecApp(modifier = appModifier)
                    }
                }
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus && !isChangingConfigurations) {
            AppGlobalState.isWindowFocused = false
            SessionStatsTracker.endSession(this)
            SlideVisitTracker.exitCurrentSlide(this)
        } else if (hasFocus) {
            AppGlobalState.isWindowFocused = true
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            SlideVisitTracker.exitCurrentSlide(this)
        }
    }
}

object AppGlobalState {
    var currentState: AppState by mutableStateOf(AppState.MAIN_SETUP)
    var selectedClass: Int by mutableIntStateOf(6)
    var selectedSubject: String by mutableStateOf("Biologia")
    var selectedTextbook: Textbook? by mutableStateOf(null)
    var selectedChapter: Chapter? by mutableStateOf(null)
    var selectedLevel: String by mutableStateOf("Podstawy")
    var selectedMode: String by mutableStateOf("Nauka")
    var isWindowFocused: Boolean by mutableStateOf(true)
}

enum class AppState {
    MAIN_SETUP, CHAPTERS, LEARNING_OPTIONS, LABELLING_GAME, FAVORITES, MENU
}

@Composable
fun FennecApp(modifier: Modifier = Modifier) {
    var currentState by AppGlobalState::currentState
    
    // Obsługa sprzętowego/systemowego powrotu
    BackHandler(enabled = currentState != AppState.MAIN_SETUP) {
        currentState = when (currentState) {
            AppState.CHAPTERS -> AppState.MAIN_SETUP
            AppState.LEARNING_OPTIONS -> AppState.CHAPTERS
            AppState.LABELLING_GAME -> AppState.LEARNING_OPTIONS
            AppState.FAVORITES -> AppState.MAIN_SETUP
            AppState.MENU -> AppState.MAIN_SETUP
            AppState.MAIN_SETUP -> AppState.MAIN_SETUP
        }
    }

    when (currentState) {
        AppState.MAIN_SETUP -> {
            MainSetupScreen(
                onNextClicked = { currentState = AppState.CHAPTERS },
                onFavoritesClicked = { currentState = AppState.FAVORITES },
                onMenuClicked = { currentState = AppState.MENU },
                modifier = modifier
            )
        }
        AppState.CHAPTERS -> {
            ChapterSelectionScreen(
                onChapterSelected = { currentState = AppState.LEARNING_OPTIONS },
                onBackClicked = { currentState = AppState.MAIN_SETUP },
                modifier = modifier
            )
        }
        AppState.LEARNING_OPTIONS -> {
            LearningOptionsScreen(
                onBackClicked = { currentState = AppState.MAIN_SETUP },
                onStartGameClicked = { currentState = AppState.LABELLING_GAME },
                modifier = modifier
            )
        }
        AppState.LABELLING_GAME -> {
            LabellingGameScreen(
                onHomeClicked = { currentState = AppState.MAIN_SETUP },
                onBackToChapter = { currentState = AppState.CHAPTERS },
                modifier = modifier
            )
        }
        AppState.FAVORITES -> {
            FavoritesScreen(
                onChapterClick = { tb, ch ->
                    AppGlobalState.selectedClass = tb.classNum
                    AppGlobalState.selectedSubject = tb.subject
                    AppGlobalState.selectedTextbook = tb
                    AppGlobalState.selectedChapter = ch
                    currentState = AppState.LABELLING_GAME
                },
                onBackClicked = { currentState = AppState.MAIN_SETUP },
                modifier = modifier
            )
        }
        AppState.MENU -> {
            MenuScreen(
                onHomeClicked = { currentState = AppState.MAIN_SETUP },
                modifier = modifier
            )
        }
    }
}

data class Chapter(
    val id: Int,
    val chapterNum: String = "",
    val title: String,
    var isFavorite: Int = 0,
    val resFilename: String?,
    val imageResId: Int?,
    val podstawyDatabase: String = "bio_lekcje.json",
    val podstawyLessonIds: List<Int> = emptyList(),
    val rozszerzenieDatabase: String = "bio_lekcje.json",
    val rozszerzenieLessonIds: List<Int> = emptyList(),
    val textbookId: Int = 0,
    val textbookTitle: String = "",
    val subject: String = "",
    val classNum: Int = 6
)

data class Textbook(
    val id: Int = 0,
    val publisher: String,
    val title: String,
    val classNum: Int,
    val subject: String,
    val coverResFilename: String,
    val coverResId: Int?,
    val chapters: List<Chapter>
)

fun saveChapterFavorite(
    context: Context,
    textbookTitle: String,
    chapterId: Int,
    isFavorite: Int
) {
    val filename = "podreczniki.json"
    val file = File(context.filesDir, filename)

    val assetsJsonString = try {
        context.assets.open(filename).bufferedReader().use { it.readText() }
    } catch (e: Exception) {
        return
    }

    try {
        val jsonArray = try {
            if (file.exists()) JSONArray(file.readText()) else JSONArray(assetsJsonString)
        } catch (e: Exception) {
            JSONArray(assetsJsonString)
        }

        for (i in 0 until jsonArray.length()) {
            val tbObj = jsonArray.optJSONObject(i) ?: continue
            val tbTitle = tbObj.optString("tytul", "")
            if (tbTitle.equals(textbookTitle, ignoreCase = true) || textbookTitle.isEmpty()) {
                val chaptersArray = tbObj.optJSONArray("rozdzial") ?: tbObj.optJSONArray("rozdzialy")
                if (chaptersArray != null) {
                    for (j in 0 until chaptersArray.length()) {
                        val chObj = chaptersArray.optJSONObject(j) ?: continue
                        val chId = chObj.optInt("id", j + 1)
                        if (chId == chapterId) {
                            chObj.put("ulubiony", isFavorite)
                            break
                        }
                    }
                }
            }
        }
        file.writeText(jsonArray.toString(2))
    } catch (e: Exception) {
        e.printStackTrace()
    }
}

fun loadAllTextbooks(context: Context): List<Textbook> {
    val filename = "podreczniki.json"
    val file = File(context.filesDir, filename)

    val assetsJsonString = try {
        context.assets.open(filename).bufferedReader().use { it.readText() }
    } catch (e: Exception) {
        return emptyList()
    }

    val savedFavorites = mutableMapOf<Pair<String, Int>, Int>()
    if (file.exists()) {
        try {
            val savedJsonArray = JSONArray(file.readText())
            for (i in 0 until savedJsonArray.length()) {
                val tbObj = savedJsonArray.optJSONObject(i) ?: continue
                val tbTitle = tbObj.optString("tytul", "")
                val chArray = tbObj.optJSONArray("rozdzial") ?: tbObj.optJSONArray("rozdzialy")
                if (chArray != null) {
                    for (j in 0 until chArray.length()) {
                        val chObj = chArray.optJSONObject(j) ?: continue
                        val chId = chObj.optInt("id", j + 1)
                        val fav = chObj.optInt("ulubiony", 0)
                        savedFavorites[Pair(tbTitle, chId)] = fav
                    }
                }
            }
        } catch (_: Exception) {}
    }

    val jsonArray = JSONArray(assetsJsonString)
    val result = mutableListOf<Textbook>()

    for (i in 0 until jsonArray.length()) {
        val obj = jsonArray.optJSONObject(i) ?: continue
        val textbookId = obj.optInt("id", i + 1)
        val itemKlasa = obj.optInt("klasa", -1)
        val itemPrzedmiot = obj.optString("przedmiot", "")
        val tbTitle = obj.optString("tytul", "")
        val publisher = obj.optString("wydawnictwo", "")

        val coverFilename = obj.optString("okladka_res_filename", "")
            .ifEmpty { obj.optString("okladka_res", "") }

        val resId = if (coverFilename.isNotEmpty()) {
            context.resources.getIdentifier(coverFilename, "drawable", context.packageName)
        } else 0

        val chaptersList = mutableListOf<Chapter>()
        val chaptersArray = obj.optJSONArray("rozdzial") ?: obj.optJSONArray("rozdzialy")
        if (chaptersArray != null) {
            for (j in 0 until chaptersArray.length()) {
                val chObj = chaptersArray.optJSONObject(j) ?: continue
                val chId = chObj.optInt("id", j + 1)
                val chNum = chObj.optString("nr", chId.toString())
                val chTitle = chObj.optString("tytul", "")
                val isFav = savedFavorites[Pair(tbTitle, chId)] ?: chObj.optInt("ulubiony", 0)
                val chResFilename = chObj.optString("res_filename", "")
                    .ifEmpty { chObj.optString("grafika_res", "") }

                val chResId = if (chResFilename.isNotEmpty()) {
                    context.resources.getIdentifier(chResFilename, "drawable", context.packageName)
                } else 0

                val podstawyObj = chObj.optJSONObject("podstawy")
                val rozszerzenieObj = chObj.optJSONObject("rozszerzenie")

                var podstawyDb = "bio_lekcje.json"
                val podstawyLessonIds = mutableListOf<Int>()
                if (podstawyObj != null) {
                    val db = podstawyObj.optString("database", "").ifEmpty { podstawyObj.optString("databse", "") }
                    if (db.isNotEmpty()) podstawyDb = db
                    val arr = podstawyObj.optJSONArray("lekcje")
                    if (arr != null) {
                        for (k in 0 until arr.length()) {
                            podstawyLessonIds.add(arr.optInt(k))
                        }
                    }
                }

                var rozszerzenieDb = "bio_lekcje.json"
                val rozszerzenieLessonIds = mutableListOf<Int>()
                if (rozszerzenieObj != null) {
                    val db = rozszerzenieObj.optString("database", "").ifEmpty { rozszerzenieObj.optString("databse", "") }
                    if (db.isNotEmpty()) rozszerzenieDb = db
                    val arr = rozszerzenieObj.optJSONArray("lekcje")
                    if (arr != null) {
                        for (k in 0 until arr.length()) {
                            rozszerzenieLessonIds.add(arr.optInt(k))
                        }
                    }
                }

                chaptersList.add(
                    Chapter(
                        id = chId,
                        chapterNum = chNum,
                        title = chTitle,
                        isFavorite = isFav,
                        resFilename = chResFilename.ifEmpty { null },
                        imageResId = if (chResId != 0) chResId else null,
                        podstawyDatabase = podstawyDb,
                        podstawyLessonIds = podstawyLessonIds,
                        rozszerzenieDatabase = rozszerzenieDb,
                        rozszerzenieLessonIds = rozszerzenieLessonIds,
                        textbookId = textbookId,
                        textbookTitle = tbTitle,
                        subject = itemPrzedmiot,
                        classNum = itemKlasa
                    )
                )
            }
        }

        result.add(
            Textbook(
                id = textbookId,
                publisher = publisher,
                title = tbTitle,
                classNum = itemKlasa,
                subject = itemPrzedmiot,
                coverResFilename = coverFilename,
                coverResId = if (resId != 0) resId else null,
                chapters = chaptersList
            )
        )
    }

    return result
}

fun loadTextbooks(context: Context, classNum: Int, subject: String): List<Textbook> {
    val all = loadAllTextbooks(context)
    return all.filter { it.classNum == classNum && it.subject.equals(subject, ignoreCase = true) }
}

@Composable
fun MainSetupScreen(
    onNextClicked: () -> Unit,
    onFavoritesClicked: () -> Unit,
    onMenuClicked: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val textbooks = remember(AppGlobalState.selectedClass, AppGlobalState.selectedSubject) {
        loadTextbooks(context, AppGlobalState.selectedClass, AppGlobalState.selectedSubject)
    }

    LaunchedEffect(textbooks) {
        if (AppGlobalState.selectedTextbook !in textbooks) {
            AppGlobalState.selectedTextbook = textbooks.firstOrNull()
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp, bottom = 6.dp, start = 16.dp, end = 16.dp)
        ) {
            Text(
                text = "Fenek",
                style = MaterialTheme.typography.displayLarge,
                modifier = Modifier.align(Alignment.Center)
            )
            androidx.compose.material3.FilledTonalIconButton(
                onClick = onMenuClicked,
                modifier = Modifier.align(Alignment.CenterStart)
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.outline_menu_24),
                    contentDescription = "Menu"
                )
            }
        }

        // 1 & 2. Wybór klasy i przedmiotu
        Text(
            text = "Wybierz klasę i przedmiot",
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(top = 4.dp, bottom = 8.dp)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(6 to "Klasa 6", 7 to "Klasa 7", 8 to "Klasa 8").forEach { (classNum, className) ->
                SelectionCard(
                    title = className,
                    isSelected = AppGlobalState.selectedClass == classNum,
                    onClick = { AppGlobalState.selectedClass = classNum },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf("Biologia", "Geografia", "Historia").forEach { subject ->
                SelectionCard(
                    title = subject,
                    isSelected = AppGlobalState.selectedSubject == subject,
                    onClick = { AppGlobalState.selectedSubject = subject },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // 3. Wybór podręcznika
        Text(
            text = "Wybierz podręcznik",
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(top = 14.dp, bottom = 6.dp)
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 32.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            items(textbooks) { textbook ->
                val isSelected = AppGlobalState.selectedTextbook == textbook
                Card(
                    modifier = Modifier
                        .height(if (isSelected) 215.dp else 185.dp)
                        .scale(if (isSelected) 1.08f else 0.95f)
                        .clickable { AppGlobalState.selectedTextbook = textbook },
                    shape = RectangleShape,
                    elevation = CardDefaults.cardElevation(defaultElevation = if (isSelected) 12.dp else 2.dp),
                    // Zaznaczony podręcznik otrzymuje wyraźną, kolorową ramkę!
                    border = if (isSelected) BorderStroke(4.dp, MaterialTheme.colorScheme.primary) else null
                ) {
                    if (textbook.coverResId != null) {
                        Image(
                            painter = painterResource(id = textbook.coverResId),
                            contentDescription = textbook.title,
                            modifier = Modifier.fillMaxHeight(),
                            contentScale = ContentScale.FillHeight
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .width(130.dp)
                                .fillMaxHeight()
                                .padding(16.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = textbook.title,
                                textAlign = TextAlign.Center,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }
            }
        }

        // Dolne przyciski w jednym wierszu: Power Off | ★ | Dalej
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = { (context as? Activity)?.finish() },
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = Color.White
                )
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.baseline_power_settings_new_24),
                    contentDescription = "Wyłącz"
                )
            }

            Button(
                onClick = onFavoritesClicked,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                )
            ) {
                Icon(
                    imageVector = Icons.Rounded.Star,
                    contentDescription = "Ulubione",
                    tint = Color(0xFFFFC107)
                )
            }

            Button(
                onClick = onNextClicked,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF4CAF50),
                    contentColor = Color.White
                )
            ) {
                Text(text = "Dalej", textAlign = TextAlign.Center)
                Spacer(modifier = Modifier.width(6.dp))
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                    contentDescription = "Dalej"
                )
            }
        }
    }
}

@Composable
fun ChapterSelectionScreen(
    onChapterSelected: () -> Unit,
    onBackClicked: () -> Unit,
    modifier: Modifier = Modifier
) {
    val selectedTextbook = AppGlobalState.selectedTextbook
    val chapters = selectedTextbook?.chapters ?: emptyList()

    Column(
        modifier = modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "Wybierz rozdział",
            style = MaterialTheme.typography.displaySmall,
            modifier = Modifier.padding(top = 48.dp, bottom = 32.dp)
        )

        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
        ) {
            items(chapters) { chapter ->
                Card(
                    modifier = Modifier
                        .height(140.dp)
                        .clickable { 
                            AppGlobalState.selectedChapter = chapter
                            onChapterSelected() 
                        },
                    elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        if (chapter.imageResId != null) {
                            Image(
                                painter = painterResource(id = chapter.imageResId),
                                contentDescription = chapter.title,
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop
                            )
                        }

                        Text(
                            text = chapter.title,
                            textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier
                                .align(Alignment.Center)
                                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f))
                                .padding(8.dp)
                        )
                    }
                }
            }
        }

        Button(
            onClick = onBackClicked,
            modifier = Modifier.padding(top = 8.dp, bottom = 24.dp)
        ) {
            Icon(
                painter = painterResource(id = R.drawable.baseline_home_24),
                contentDescription = "Ekran główny"
            )
        }
    }
}

fun resetChapterProgress(context: Context, databaseFilename: String) {
    val filename = if (databaseFilename.isNotEmpty()) databaseFilename else "bio_lekcje.json"
    val file = File(context.filesDir, filename)

    val assetsJsonString = try {
        context.assets.open(filename).bufferedReader().use { it.readText() }
    } catch (e: Exception) {
        return
    }

    synchronized(lessonFileLock) {
        try {
            val jsonArray = JSONArray(assetsJsonString)
            for (i in 0 until jsonArray.length()) {
                val lessonObj = jsonArray.optJSONObject(i) ?: continue
                lessonObj.remove(LAST_VISIT_END_TIME_KEY)
                val qArray = lessonObj.optJSONArray("questions") ?: lessonObj.optJSONArray("answers")
                if (qArray != null) {
                    for (j in 0 until qArray.length()) {
                        val qObj = qArray.optJSONObject(j) ?: continue
                        qObj.put("status", 0)
                    }
                }
            }
            writeLessonFileAtomically(file, jsonArray.toString(2))
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
}

@Composable
fun LearningOptionsScreen(
    onBackClicked: () -> Unit,
    onStartGameClicked: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "Wybierz poziom trudności",
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(top = 48.dp, bottom = 16.dp)
        )
        
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            SelectionCard(
                title = "Podstawy",
                isSelected = AppGlobalState.selectedLevel == "Podstawy",
                onClick = { AppGlobalState.selectedLevel = "Podstawy" },
                modifier = Modifier.weight(1f)
            )
            SelectionCard(
                title = "Rozszerzenie",
                isSelected = AppGlobalState.selectedLevel == "Rozszerzenie",
                onClick = { AppGlobalState.selectedLevel = "Rozszerzenie" },
                modifier = Modifier.weight(1f)
            )
        }

        Text(
            text = "i co robimy",
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(top = 32.dp, bottom = 16.dp)
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            SelectionCard(
                title = "Nauka",
                isSelected = AppGlobalState.selectedMode == "Nauka",
                onClick = { AppGlobalState.selectedMode = "Nauka" },
                modifier = Modifier.weight(1f)
            )
            SelectionCard(
                title = "Test",
                isSelected = AppGlobalState.selectedMode == "Test",
                onClick = { AppGlobalState.selectedMode = "Test" },
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(modifier = Modifier.height(32.dp))

        // Row with Home on left and Play on right
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = onBackClicked
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.baseline_home_24),
                    contentDescription = "Ekran główny"
                )
            }

            Spacer(modifier = Modifier.weight(1f))

            Button(
                onClick = onStartGameClicked,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF4CAF50),
                    contentColor = Color.White
                )
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.outline_play_arrow_24),
                    contentDescription = "Zaczynamy"
                )
            }
        }

        Spacer(modifier = Modifier.height(32.dp))

        // Reset Progres Button
        Button(
            onClick = {
                val chapter = AppGlobalState.selectedChapter
                val isPodstawy = AppGlobalState.selectedLevel.equals("Podstawy", ignoreCase = true)
                val dbFilename = if (isPodstawy) {
                    chapter?.podstawyDatabase ?: "bio_lekcje.json"
                } else {
                    chapter?.rozszerzenieDatabase ?: "bio_lekcje.json"
                }
                resetChapterProgress(context, dbFilename)
            },
            modifier = Modifier
                .padding(bottom = 32.dp)
                .fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer
            )
        ) {
            Icon(
                painter = painterResource(id = R.drawable.outline_replay_24),
                contentDescription = "Resetuj progres"
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(text = "Resetuj progres")
        }
    }
}

@Composable
fun SelectionCard(
    title: String,
    subtitle: String? = null,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier
            .padding(vertical = 4.dp)
            .clickable { onClick() },
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Column(
            modifier = Modifier
                .padding(12.dp)
                .fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
                color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                    color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

data class FavoriteItemData(
    val textbook: Textbook,
    val chapter: Chapter,
    val progressPercent: Int
)

@Composable
fun FavoritesScreen(
    onChapterClick: (Textbook, Chapter) -> Unit,
    onBackClicked: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var refreshKey by remember { mutableIntStateOf(0) }

    val favoriteItems = remember(refreshKey) {
        val allTextbooks = loadAllTextbooks(context)
        val list = mutableListOf<FavoriteItemData>()
        for (tb in allTextbooks) {
            for (ch in tb.chapters) {
                if (ch.isFavorite == 1) {
                    val db = ch.podstawyDatabase.ifEmpty { "bio_lekcje.json" }
                    val lessons = loadLessons(context, db)
                    val allowed = if (ch.podstawyLessonIds.isNotEmpty()) {
                        val lessonsById = lessons.associateBy { it.id }
                        ch.podstawyLessonIds.mapNotNull { id -> lessonsById[id] }
                    } else lessons
                    val prog = calculateChapterProgress(allowed)
                    list.add(FavoriteItemData(tb, ch, prog))
                }
            }
        }
        list
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "Ulubione rozdziały",
            style = MaterialTheme.typography.displaySmall,
            modifier = Modifier.padding(top = 32.dp, bottom = 24.dp)
        )

        if (favoriteItems.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Brak ulubionych rozdziałów.\nDodaj je klikając gwiazdkę w nagłówku lekcji!",
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                favoriteItems.forEach { item ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                        shape = RoundedCornerShape(16.dp),
                        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onChapterClick(item.textbook, item.chapter)
                            }
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            // Wiersz 1: Przedmiot | Klasa
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(item.textbook.subject, fontWeight = FontWeight.Bold)
                                Text("Klasa ${item.textbook.classNum}", fontWeight = FontWeight.Bold)
                            }

                            // Wiersz 2: Nazwa rozdziału
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.Start
                            ) {
                                Text(item.chapter.title, fontWeight = FontWeight.SemiBold)
                            }

                            // Wiersz 3: Gwiazdka | Progres
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Star,
                                    contentDescription = "Usuń z ulubionych",
                                    tint = Color(0xFFFFC107),
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clickable {
                                            item.chapter.isFavorite = 0
                                            saveChapterFavorite(
                                                context = context,
                                                textbookTitle = item.textbook.title,
                                                chapterId = item.chapter.id,
                                                isFavorite = 0
                                            )
                                            refreshKey++
                                        }
                                )
                                Text("Progres: ${item.progressPercent}%", fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        Button(
            onClick = onBackClicked,
            modifier = Modifier
                .padding(bottom = 24.dp)
                .width(200.dp)
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "Wróć"
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(text = "Wróć")
        }
    }
}

@Preview(showBackground = true)
@Composable
fun FennecAppPreview() {
    FennecTheme {
        FennecApp()
    }
}
