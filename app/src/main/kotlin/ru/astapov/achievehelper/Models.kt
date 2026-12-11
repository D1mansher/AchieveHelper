package ru.astapov.achievehelper

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException

// Модели данных, ключи и хранение данных на телефоне.

// ==================== Game ====================

/** Игра из библиотеки пользователя. */
data class Game(
    val appId: Int,
    val name: String,
    val iconHash: String,
    val playtimeMinutes: Int,
) {
    /** Маленькая иконка игры с серверов Steam. */
    fun iconUrl(): String {
        if (iconHash.isEmpty()) return ""
        return "https://media.steampowered.com/steamcommunity/public/images/apps/$appId/$iconHash.jpg"
    }
}

// ==================== Achievement ====================

/** Достижение игры вместе с прогрессом пользователя и глобальной статистикой. */
data class Achievement(
    var appId: Int = 0,
    var gameName: String = "",
    var apiName: String = "",
    var title: String = "",
    var description: String = "",
    var iconUrl: String = "",
    var iconGrayUrl: String = "",
    var achieved: Boolean = false,
    var unlockTime: Long = 0L,      // секунды Unix, 0 — если не получено
    var percent: Double = -1.0,     // доля игроков с этим достижением, -1 — нет данных
    // Поле плана добивания: пользователь отметил, что занимается этим достижением сейчас.
    // Выполненной цель становится только когда достижение реально получено в Steam.
    var focus: Boolean = false,
) {
    /** Уникальный ключ достижения. */
    fun key(): String = "$appId:$apiName"

    /** Иконка с учётом того, получено достижение или нет. */
    fun currentIcon(): String = if (achieved || iconGrayUrl.isEmpty()) iconUrl else iconGrayUrl

    fun toJson(): JSONObject = JSONObject().apply {
        put("appId", appId)
        put("gameName", gameName)
        put("apiName", apiName)
        put("title", title)
        put("description", description)
        put("iconUrl", iconUrl)
        put("iconGrayUrl", iconGrayUrl)
        put("achieved", achieved)
        put("unlockTime", unlockTime)
        put("percent", percent)
        put("focus", focus)
    }

    companion object {
        fun fromJson(o: JSONObject) = Achievement(
            appId = o.optInt("appId"),
            gameName = o.optString("gameName"),
            apiName = o.optString("apiName"),
            title = o.optString("title"),
            description = o.optString("description"),
            iconUrl = o.optString("iconUrl"),
            iconGrayUrl = o.optString("iconGrayUrl"),
            achieved = o.optBoolean("achieved"),
            unlockTime = o.optLong("unlockTime"),
            percent = o.optDouble("percent", -1.0),
            focus = o.optBoolean("focus"),
        )
    }
}

// ==================== Player ====================

/** Профиль Steam: сам пользователь, сохранённый аккаунт или друг. */
data class Player(val steamId: String, val name: String, val avatar: String)

// ==================== ApiException ====================

/** Ошибка запроса к Steam. code — HTTP-код ответа, 0 — нет сети или ответ не разобран. */
class ApiException(val code: Int) : Exception("Steam API error $code")

// ==================== Session ====================

/** Данные текущего запуска: библиотека, загруженная на экране «Библиотека». */
object Session {
    var games: MutableList<Game> = ArrayList()
}

// ==================== Config ====================

/** Настройки приложения: ключи API и модель нейросети. */
object Config {
    /**
     * Ключ Steam Web API разработчика. Пользователь вводит только свой SteamID64.
     * Получить или перевыпустить ключ: https://steamcommunity.com/dev/apikey
     */
    const val API_KEY = "05094C353ED0D2241B8122B4FC15CED5"

    /**
     * API-ключ Yandex AI Studio — нейросеть Алиса AI для советов по достижениям.
     * Сервисному аккаунту ключа нужны роли ai.languageModels.user,
     * ai.assistants.editor (Responses API) и search-api.webSearch.user (поиск в интернете).
     */
    const val YANDEX_API_KEY = "AQVNxf9J0YtHh8q7a8-H-PcqVdMGGUFRmbKBaTpv"

    /** ID каталога Yandex Cloud, в котором создан ключ. */
    const val YANDEX_FOLDER_ID = "b1gjdv8lpb99rf0lgcer"

    /** Модель Yandex AI Studio. */
    const val AI_MODEL = "aliceai-llm"
}

// ==================== Prefs ====================

/**
 * Локальное хранилище: текущий пользователь, прогресс по играм,
 * план добивания и кэш достижений. Данные хранятся отдельно для каждого SteamID.
 * Сложные данные лежат в SharedPreferences строками JSON.
 */
object Prefs {
    private const val FILE = "achieve_helper"

    /** Ключ хранилища советов. Новое имя — старые ответы прежних нейросетей не показываются. */
    private const val ADVICE = "advice_v3"

    /** Подробный совет хранится рядом с коротким под ключом с этим окончанием. */
    private const val DETAILED_SUFFIX = "#detailed"

    private fun sp(c: Context): SharedPreferences =
        c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private fun str(c: Context, key: String): String = sp(c).getString(key, "") ?: ""

    // ---------- Чтение и запись JSON ----------

    /** JSON-массив по ключу; пустой, если ключа нет или данные испорчены. */
    private fun readArray(c: Context, key: String): JSONArray = try {
        JSONArray(str(c, key).ifEmpty { "[]" })
    } catch (e: JSONException) {
        JSONArray()
    }

    /** JSON-объект по ключу; пустой, если ключа нет или данные испорчены. */
    private fun readObject(c: Context, key: String): JSONObject = try {
        JSONObject(str(c, key).ifEmpty { "{}" })
    } catch (e: JSONException) {
        JSONObject()
    }

    private fun write(c: Context, key: String, json: Any) {
        sp(c).edit().putString(key, json.toString()).apply()
    }

    /** Объекты массива по порядку (испорченные элементы пропускаются). */
    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }

    private fun toAchievements(arr: JSONArray): MutableList<Achievement> =
        arr.objects().map { Achievement.fromJson(it) }.toMutableList()

    private fun toJson(list: List<Achievement>) = JSONArray(list.map { it.toJson() })

    // ---------- Пользователь ----------
    fun isLoggedIn(c: Context): Boolean = getSteamId(c).isNotEmpty()

    fun getSteamId(c: Context): String = str(c, "steamId")

    fun getName(c: Context): String = str(c, "name")

    fun getAvatar(c: Context): String = str(c, "avatar")

    fun saveUser(c: Context, steamId: String, name: String, avatar: String) {
        sp(c).edit()
            .putString("steamId", steamId)
            .putString("name", name)
            .putString("avatar", avatar)
            .apply()
    }

    // ---------- Недавние аккаунты (экран входа) ----------

    @Synchronized
    fun getAccounts(c: Context): MutableList<Player> = readArray(c, "accounts").objects()
        .map { Player(it.optString("id"), it.optString("name"), it.optString("avatar")) }
        .toMutableList()

    private fun saveAccounts(c: Context, accounts: List<Player>) {
        write(c, "accounts", JSONArray(accounts.map {
            JSONObject().put("id", it.steamId).put("name", it.name).put("avatar", it.avatar)
        }))
    }

    /** Запоминает аккаунт: последний вошедший — первый в списке, не больше 8. */
    @Synchronized
    fun addAccount(c: Context, player: Player) {
        val accounts = getAccounts(c)
        accounts.removeAll { it.steamId == player.steamId }
        accounts.add(0, player)
        saveAccounts(c, accounts.take(8))
    }

    @Synchronized
    fun removeAccount(c: Context, steamId: String) {
        saveAccounts(c, getAccounts(c).filter { it.steamId != steamId })
    }

    // ---------- Советы нейросети (чтобы не спрашивать одно и то же дважды) ----------

    /** Совет для показа: подробный, если его уже запросили, иначе короткий. null — нет. */
    @Synchronized
    fun getAdvice(c: Context, achievementKey: String): String? {
        val json = readObject(c, ADVICE)
        return json.optString(achievementKey + DETAILED_SUFFIX)
            .ifEmpty { json.optString(achievementKey) }
            .ifEmpty { null }
    }

    /** Есть ли уже подробный совет (тогда кнопка «Подробнее» не нужна). */
    @Synchronized
    fun hasDetailedAdvice(c: Context, achievementKey: String): Boolean =
        readObject(c, ADVICE).has(achievementKey + DETAILED_SUFFIX)

    @Synchronized
    fun saveAdvice(c: Context, achievementKey: String, text: String, detailed: Boolean) {
        val key = if (detailed) achievementKey + DETAILED_SUFFIX else achievementKey
        write(c, ADVICE, readObject(c, ADVICE).put(key, text))
    }

    // ---------- Прогресс по играм ----------
    private fun progressKey(c: Context) = "progress_" + getSteamId(c)

    /** appId -> [получено, всего]. */
    @Synchronized
    fun getProgress(c: Context): MutableMap<Int, IntArray> {
        val json = readObject(c, progressKey(c))
        val map = HashMap<Int, IntArray>()
        for (key in json.keys()) {
            val appId = key.toIntOrNull() ?: continue
            val pair = json.optJSONArray(key) ?: continue
            map[appId] = intArrayOf(pair.optInt(0), pair.optInt(1))
        }
        return map
    }

    @Synchronized
    fun putProgress(c: Context, appId: Int, unlocked: Int, total: Int) {
        val json = readObject(c, progressKey(c))
        write(c, progressKey(c), json.put(appId.toString(), JSONArray().put(unlocked).put(total)))
    }

    // ---------- План добивания (цели) ----------
    private fun goalsKey(c: Context) = "goals_" + getSteamId(c)

    @Synchronized
    fun getGoals(c: Context): MutableList<Achievement> = toAchievements(readArray(c, goalsKey(c)))

    private fun saveGoals(c: Context, goals: List<Achievement>) {
        write(c, goalsKey(c), toJson(goals))
    }

    @Synchronized
    fun isGoal(c: Context, a: Achievement): Boolean = getGoals(c).any { it.key() == a.key() }

    /** Полученное достижение в план не добавляется — добивать там уже нечего. */
    @Synchronized
    fun addGoal(c: Context, a: Achievement) {
        if (a.achieved || isGoal(c, a)) return
        a.focus = false
        saveGoals(c, getGoals(c) + a)
    }

    /** Убирает из плана все цели (кнопка «Очистить план»). */
    @Synchronized
    fun clearGoals(c: Context) {
        saveGoals(c, emptyList())
    }

    @Synchronized
    fun removeGoal(c: Context, a: Achievement) {
        saveGoals(c, getGoals(c).filter { it.key() != a.key() })
    }

    /** Сохраняет изменённую цель (отметку «Сейчас делаю»). */
    @Synchronized
    fun updateGoal(c: Context, a: Achievement) {
        val goals = getGoals(c)
        val i = goals.indexOfFirst { it.key() == a.key() }
        if (i >= 0) {
            goals[i] = a
            saveGoals(c, goals)
        }
    }

    /**
     * Обновляет цели свежими данными игры: если достижение получено в Steam,
     * цель становится выполненной.
     * Возвращает цели, которые были не выполнены и только что стали выполненными.
     */
    @Synchronized
    fun syncGoals(c: Context, fresh: List<Achievement>): MutableList<Achievement> {
        val goals = getGoals(c)
        val justUnlocked = ArrayList<Achievement>()
        var changed = false
        for (i in goals.indices) {
            val g = goals[i]
            val a = fresh.firstOrNull { it.key() == g.key() } ?: continue
            if (a.achieved && !g.achieved) justUnlocked.add(a)
            // Отметка «Сейчас делаю» нужна, только пока достижение не получено
            a.focus = g.focus && !a.achieved
            goals[i] = a
            changed = true
        }
        if (changed) saveGoals(c, goals)
        return justUnlocked
    }

    // ---------- Кэш достижений (файлы) ----------
    private fun cacheDir(c: Context): File {
        val dir = File(c.applicationContext.filesDir, "ach_" + getSteamId(c))
        dir.mkdirs()
        return dir
    }

    @Synchronized
    fun saveAchievements(c: Context, appId: Int, list: List<Achievement>) {
        try {
            File(cacheDir(c), "$appId.json").writeText(toJson(list).toString(), Charsets.UTF_8)
        } catch (ignored: IOException) {
        }
    }

    /** Очистка кэша из настроек: сохранённые достижения игр и советы нейросети. */
    @Synchronized
    fun clearCache(c: Context) {
        cacheDir(c).listFiles()?.forEach { it.delete() }
        sp(c).edit().remove(ADVICE).apply()
    }

    /** null — этой игры в кэше нет. */
    @Synchronized
    fun loadAchievements(c: Context, appId: Int): MutableList<Achievement>? =
        readFile(File(cacheDir(c), "$appId.json"))

    /**
     * Достижения игры из кэша, а если их там нет — из Steam (и сразу в кэш).
     * null — Steam недоступен. Блокирующий: вызывать из фонового потока.
     */
    fun loadOrFetchAchievements(c: Context, steamId: String, game: Game): List<Achievement>? {
        loadAchievements(c, game.appId)?.let { return it }
        return try {
            SteamApi.getAchievements(steamId, game.appId, game.name)
                .also { saveAchievements(c, game.appId, it) }
        } catch (e: ApiException) {
            null
        }
    }

    /** Достижения всех игр, которые уже загружались. */
    @Synchronized
    fun loadAllAchievements(c: Context): MutableList<Achievement> =
        cacheDir(c).listFiles().orEmpty().flatMap { readFile(it).orEmpty() }.toMutableList()

    private fun readFile(file: File): MutableList<Achievement>? {
        if (!file.exists()) return null
        return try {
            toAchievements(JSONArray(file.readText(Charsets.UTF_8)))
        } catch (e: IOException) {
            null
        } catch (e: JSONException) {
            null
        }
    }
}
