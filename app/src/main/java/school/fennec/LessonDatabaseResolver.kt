package school.fennec

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

const val DEFAULT_LESSON_DATABASE_ID = 1
const val LESSON_ARRAY_KEY = "lekcje"

private val NON_LESSON_ASSET_FILES = setOf(
    "podreczniki.json",
    "ustawienia.json",
)

data class ResolvedLessonDatabase(
    val databaseId: Int,
    val assetFilename: String,
    val rootJsonObject: JSONObject?,
    val lessonsArray: JSONArray,
)

/**
 * Wyodrębnia tablicę lekcji ("lekcje") z treści pliku JSON bazy lekcji.
 * Obsługuje:
 * 1) pojedynczy nadrzędny obiekt `{ "id": X, "lekcje": [ ... ] }`,
 * 2) tablicę takich obiektów `[ { "id": X, "lekcje": [ ... ] }, ... ]`,
 * 3) starszy format z bezpośrednią tablicą lekcji `[ { "id": 1, "title": ... }, ... ]` (np. w istniejących plikach z `context.filesDir`).
 */
internal fun extractLessonsArrayFromJson(
    jsonString: String,
    expectedDatabaseId: Int? = null,
): Pair<JSONObject?, JSONArray>? {
    val trimmed = jsonString.trim()
    if (trimmed.isEmpty()) return null
    val parsed = try {
        JSONTokener(trimmed).nextValue()
    } catch (_: Exception) {
        return null
    }

    return when (parsed) {
        is JSONObject -> {
            val lessons = parsed.optJSONArray(LESSON_ARRAY_KEY) ?: return null
            if (expectedDatabaseId != null) {
                val objId = parsed.optInt("id", -1)
                if (objId != expectedDatabaseId) return null
            }
            Pair(parsed, lessons)
        }
        is JSONArray -> {
            val firstObj = parsed.optJSONObject(0)
            if (firstObj != null && firstObj.has(LESSON_ARRAY_KEY)) {
                for (i in 0 until parsed.length()) {
                    val container = parsed.optJSONObject(i) ?: continue
                    val containerLessons = container.optJSONArray(LESSON_ARRAY_KEY) ?: continue
                    if (expectedDatabaseId == null || container.optInt("id", -1) == expectedDatabaseId) {
                        return Pair(container, containerLessons)
                    }
                }
                null
            } else {
                // Starszy format: bezpośrednia tablica obiektów lekcji
                if (expectedDatabaseId != null) null else Pair(null, parsed)
            }
        }
        else -> null
    }
}

/**
 * Odczytuje identyfikator bazy lekcji z obiektu poziomu ("podstawy" / "rozszerzenie") w `podreczniki.json`.
 * Obsługuje numeryczne `"database": 1`, tekstowe `"database": "1"`, a także awaryjnie nazwę pliku.
 */
internal fun parseLessonDatabaseId(
    context: Context,
    levelObj: JSONObject?,
    defaultDatabaseId: Int = DEFAULT_LESSON_DATABASE_ID,
): Int {
    if (levelObj == null) return defaultDatabaseId
    val rawValue = when {
        levelObj.has("database") && !levelObj.isNull("database") -> levelObj.opt("database")
        levelObj.has("databse") && !levelObj.isNull("databse") -> levelObj.opt("databse")
        else -> null
    } ?: return defaultDatabaseId

    return when (rawValue) {
        is Number -> rawValue.toInt().takeIf { it > 0 } ?: defaultDatabaseId
        is String -> {
            val cleaned = rawValue.trim()
            val parsedInt = cleaned.toIntOrNull()
            if (parsedInt != null && parsedInt > 0) {
                parsedInt
            } else if (cleaned.endsWith(".json", ignoreCase = true)) {
                LessonDatabaseCatalog.findDatabaseIdByFilename(context, cleaned) ?: defaultDatabaseId
            } else {
                defaultDatabaseId
            }
        }
        else -> defaultDatabaseId
    }
}

object LessonDatabaseCatalog {
    @Volatile
    private var cachedIdToAssetFilename: Map<Int, String>? = null

    private fun getOrScanMapping(context: Context): Map<Int, String> {
        cachedIdToAssetFilename?.let { return it }
        synchronized(this) {
            cachedIdToAssetFilename?.let { return it }
            val mapping = scanAssetsForLessonDatabases(context)
            if (mapping.isNotEmpty()) {
                cachedIdToAssetFilename = mapping
            }
            return mapping
        }
    }

    private fun scanAssetsForLessonDatabases(context: Context): Map<Int, String> {
        val result = mutableMapOf<Int, String>()
        val assetFiles = try {
            context.assets.list("")?.toList().orEmpty()
        } catch (_: Exception) {
            emptyList()
        }

        for (filename in assetFiles.sorted()) {
            if (!filename.endsWith(".json", ignoreCase = true)) continue
            if (filename in NON_LESSON_ASSET_FILES) continue

            val content = try {
                context.assets.open(filename).bufferedReader().use { it.readText() }
            } catch (_: Exception) {
                continue
            }

            val parsed = try {
                JSONTokener(content.trim()).nextValue()
            } catch (_: Exception) {
                continue
            }

            when (parsed) {
                is JSONObject -> {
                    val id = parsed.optInt("id", -1)
                    if (id > 0 && parsed.optJSONArray(LESSON_ARRAY_KEY) != null) {
                        result[id] = filename
                    }
                }
                is JSONArray -> {
                    for (i in 0 until parsed.length()) {
                        val item = parsed.optJSONObject(i) ?: continue
                        val id = item.optInt("id", -1)
                        if (id > 0 && item.optJSONArray(LESSON_ARRAY_KEY) != null) {
                            result[id] = filename
                        }
                    }
                }
            }
        }
        return result
    }

    fun getAllDatabaseMappings(context: Context): Map<Int, String> =
        getOrScanMapping(context)

    fun resolveAssetFilename(context: Context, databaseId: Int): String? =
        getOrScanMapping(context)[databaseId]

    fun findDatabaseIdByFilename(context: Context, filename: String): Int? =
        getOrScanMapping(context).entries
            .firstOrNull { it.value.equals(filename, ignoreCase = true) }
            ?.key

    fun openLessonDatabaseFromAssets(
        context: Context,
        databaseId: Int,
    ): ResolvedLessonDatabase? {
        val assetFilename = resolveAssetFilename(context, databaseId) ?: return null
        val jsonString = try {
            context.assets.open(assetFilename).bufferedReader().use { it.readText() }
        } catch (_: Exception) {
            return null
        }
        val (rootObj, lessonsArray) = extractLessonsArrayFromJson(
            jsonString = jsonString,
            expectedDatabaseId = databaseId,
        ) ?: return null

        return ResolvedLessonDatabase(
            databaseId = databaseId,
            assetFilename = assetFilename,
            rootJsonObject = rootObj,
            lessonsArray = lessonsArray,
        )
    }
}
