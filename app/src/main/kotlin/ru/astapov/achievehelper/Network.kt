package ru.astapov.achievehelper

import android.text.Html
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

// Сеть: HTTP-запросы, Steam Web API, руководства Steam и нейросеть Алиса AI.

// ==================== Http ====================

/**
 * Единое место для сетевых запросов: Steam Web API, страницы Steam Community,
 * картинки и нейросеть. Методы блокирующие — вызывать только из фонового потока.
 */
object Http {

    /** Ответ сервера: код и тело в байтах (картинка) или текстом. */
    class Response(val code: Int, val bytes: ByteArray) {
        val ok: Boolean get() = code == 200
        val text: String get() = String(bytes, Charsets.UTF_8)
    }

    /**
     * GET-запрос, или POST, если передано тело [body].
     * Бросает IOException, если нет сети; код ответа не проверяет — это делает вызывающий.
     */
    fun request(
        url: String,
        headers: Map<String, String> = emptyMap(),
        body: String? = null,
        timeoutMs: Int = 15_000,
    ): Response {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = timeoutMs
            conn.useCaches = false
            for ((name, value) in headers) conn.setRequestProperty(name, value)
            if (body != null) {
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val bytes = stream?.use { it.readBytes() } ?: ByteArray(0)
            return Response(code, bytes)
        } finally {
            conn.disconnect()
        }
    }
}

// ==================== SteamApi ====================

/**
 * Запросы к Steam Web API. Все методы блокирующие — вызывать только из фонового потока.
 */
object SteamApi {
    private const val BASE = "https://api.steampowered.com/"
    private const val KEY = "?key=" + Config.API_KEY

    /** Профиль пользователя. null — профиль не найден. */
    fun getPlayer(steamId: String): Player? = getPlayers(listOf(steamId)).firstOrNull()

    /** Профили сразу нескольких пользователей (не больше 100 за запрос). */
    fun getPlayers(steamIds: List<String>): MutableList<Player> {
        val result = ArrayList<Player>()
        if (steamIds.isEmpty()) return result
        val ids = steamIds.take(100).joinToString(",")
        val json = get(BASE + "ISteamUser/GetPlayerSummaries/v2/" + KEY + "&steamids=" + ids)
        val players = json.optJSONObject("response")?.optJSONArray("players") ?: return result
        for (i in 0 until players.length()) {
            val o = players.optJSONObject(i)
            result.add(Player(o.optString("steamid"), o.optString("personaname"), o.optString("avatarfull")))
        }
        return result
    }

    /**
     * Превращает имя из ссылки steamcommunity.com/id/ИМЯ в SteamID64.
     * null — такого имени нет.
     */
    fun resolveVanity(name: String): String? {
        val encoded = URLEncoder.encode(name, "UTF-8")
        val json = get(BASE + "ISteamUser/ResolveVanityURL/v1/" + KEY + "&vanityurl=" + encoded)
        val response = json.optJSONObject("response")
        if (response == null || response.optInt("success") != 1) return null
        return response.optString("steamid")
    }

    /** Друзья пользователя. Если список скрыт, Steam отвечает ошибкой 401. */
    fun getFriends(steamId: String): MutableList<Player> {
        val json = get(BASE + "ISteamUser/GetFriendList/v1/" + KEY +
                "&steamid=" + steamId + "&relationship=friend")
        val arr = json.optJSONObject("friendslist")?.optJSONArray("friends")
        val ids = ArrayList<String>()
        if (arr != null) {
            for (i in 0 until arr.length()) ids.add(arr.optJSONObject(i).optString("steamid"))
        }
        val friends = getPlayers(ids)
        friends.sortWith { a, b -> a.name.compareTo(b.name, ignoreCase = true) }
        return friends
    }

    /** Библиотека игр, отсортированная по времени в игре. */
    fun getOwnedGames(steamId: String): MutableList<Game> {
        val json = get(BASE + "IPlayerService/GetOwnedGames/v1/" + KEY +
                "&steamid=" + steamId + "&include_appinfo=1&include_played_free_games=1")
        val games = ArrayList<Game>()
        val arr = json.optJSONObject("response")?.optJSONArray("games") ?: return games
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i)
            val appId = o.optInt("appid")
            games.add(Game(
                appId = appId,
                name = o.optString("name", "App $appId"),
                iconHash = o.optString("img_icon_url"),
                playtimeMinutes = o.optInt("playtime_forever"),
            ))
        }
        games.sortWith { a, b -> b.playtimeMinutes.compareTo(a.playtimeMinutes) }
        return games
    }

    /**
     * Достижения игры: прогресс пользователя + иконки + глобальная редкость.
     * Пустой список — у игры нет достижений.
     */
    fun getAchievements(steamId: String, appId: Int, gameName: String): MutableList<Achievement> {
        val list = ArrayList<Achievement>()
        val arr = getPlayerAchievements(steamId, appId, true) ?: return list

        val icons = getIcons(appId)
        val percents = getGlobalPercents(appId)

        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i)
            val a = Achievement()
            a.appId = appId
            a.gameName = gameName
            a.apiName = o.optString("apiname")
            a.title = o.optString("name", a.apiName)
            a.description = o.optString("description")
            a.achieved = o.optInt("achieved") == 1
            a.unlockTime = o.optLong("unlocktime")
            icons[a.apiName]?.let {
                a.iconUrl = it[0]
                a.iconGrayUrl = it[1]
            }
            percents[a.apiName]?.let { a.percent = it }
            list.add(a)
        }
        return list
    }

    /** Быстрый подсчёт: [0] — получено, [1] — всего. {0, 0} — достижений нет. */
    fun getProgress(steamId: String, appId: Int): IntArray {
        val arr = getPlayerAchievements(steamId, appId, false) ?: return intArrayOf(0, 0)
        var unlocked = 0
        for (i in 0 until arr.length()) {
            if (arr.optJSONObject(i).optInt("achieved") == 1) unlocked++
        }
        return intArrayOf(unlocked, arr.length())
    }

    /**
     * Лёгкий запрос для проверки плана: полученные достижения игры (имя -> время получения)
     * и общее число достижений в ключе "" (пустая строка), если оно известно.
     *
     * Steam отдаёт эти данные с кэшем на 5 минут (заголовок Expires). Чтобы новая ачивка
     * появилась быстрее, спрашиваем сразу два метода — у них разный кэш, засчитываем то,
     * что нашлось хотя бы в одном, — и добавляем к адресу уникальный параметр против кэша.
     */
    fun getUnlocked(steamId: String, appId: Int): MutableMap<String, Long> {
        val map = HashMap<String, Long>()
        val noCache = "&_=" + System.currentTimeMillis()
        var anyOk = false

        // 1) GetPlayerAchievements: все достижения с временем получения
        try {
            val json = get(BASE + "ISteamUserStats/GetPlayerAchievements/v1/" + KEY +
                    "&steamid=" + steamId + "&appid=" + appId + noCache)
            val arr = json.optJSONObject("playerstats")?.optJSONArray("achievements")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i)
                    if (o.optInt("achieved") == 1) map[o.optString("apiname")] = o.optLong("unlocktime")
                }
                map[""] = arr.length().toLong()
            }
            anyOk = true
        } catch (e: ApiException) {
            if (e.code == 400) return map   // у игры нет достижений
        }

        // 2) GetUserStatsForGame: только полученные, без времени — берём текущее
        try {
            val json = get(BASE + "ISteamUserStats/GetUserStatsForGame/v2/" + KEY +
                    "&steamid=" + steamId + "&appid=" + appId + noCache)
            val arr = json.optJSONObject("playerstats")?.optJSONArray("achievements")
            if (arr != null) {
                val now = System.currentTimeMillis() / 1000
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i)
                    val name = o.optString("name")
                    if (o.optInt("achieved") == 1 && !map.containsKey(name)) map[name] = now
                }
            }
            anyOk = true
        } catch (ignored: ApiException) {
        }

        if (!anyOk) throw ApiException(0)   // оба запроса не прошли — нет сети
        return map
    }

    /** null — у игры нет достижений. */
    private fun getPlayerAchievements(steamId: String, appId: Int, withTexts: Boolean): JSONArray? {
        var url = BASE + "ISteamUserStats/GetPlayerAchievements/v1/" + KEY +
                "&steamid=" + steamId + "&appid=" + appId
        if (withTexts) url += "&l=russian"
        return try {
            get(url).optJSONObject("playerstats")?.optJSONArray("achievements")
        } catch (e: ApiException) {
            // 400 Steam отвечает для игр без достижений и статистики
            if (e.code == 400) null else throw e
        }
    }

    /** Иконки достижений: имя -> [цветная, серая]. Ошибка не критична — будет заглушка. */
    private fun getIcons(appId: Int): Map<String, Array<String>> {
        val map = HashMap<String, Array<String>>()
        try {
            val json = get(BASE + "ISteamUserStats/GetSchemaForGame/v2/" + KEY +
                    "&appid=" + appId + "&l=russian")
            val arr = json.optJSONObject("game")?.optJSONObject("availableGameStats")
                ?.optJSONArray("achievements") ?: return map
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i)
                map[o.optString("name")] = arrayOf(o.optString("icon"), o.optString("icongray"))
            }
        } catch (ignored: ApiException) {
        }
        return map
    }

    /**
     * Английские название и описание достижения — для поиска гайдов.
     * Схема игры отдаёт описание даже скрытых достижений. null — не удалось получить.
     */
    fun getEnglishInfo(appId: Int, apiName: String): Array<String>? {
        val schema = ENGLISH_SCHEMAS[appId] ?: try {
            val json = get(BASE + "ISteamUserStats/GetSchemaForGame/v2/" + KEY +
                    "&appid=" + appId + "&l=english")
            val arr = json.optJSONObject("game")?.optJSONObject("availableGameStats")
                ?.optJSONArray("achievements") ?: return null
            val map = HashMap<String, Array<String>>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i)
                map[o.optString("name")] =
                    arrayOf(o.optString("displayName").trim(), o.optString("description").trim())
            }
            map.also { ENGLISH_SCHEMAS[appId] = it }
        } catch (e: ApiException) {
            return null
        }
        return schema[apiName]
    }

    /** Английские схемы игр, уже скачанные в этом запуске: второй вопрос по игре — быстрее. */
    private val ENGLISH_SCHEMAS = java.util.concurrent.ConcurrentHashMap<Int, Map<String, Array<String>>>()

    /** Процент игроков, получивших каждое достижение. Ошибка не критична. */
    private fun getGlobalPercents(appId: Int): Map<String, Double> {
        val map = HashMap<String, Double>()
        try {
            val json = get(BASE + "ISteamUserStats/GetGlobalAchievementPercentagesForApp/v2/?gameid=" + appId)
            val arr = json.optJSONObject("achievementpercentages")?.optJSONArray("achievements") ?: return map
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i)
                val percent = o.optDouble("percent", -1.0)
                if (percent >= 0) map[o.optString("name")] = percent
            }
        } catch (ignored: ApiException) {
        }
        return map
    }

    private fun get(url: String): JSONObject {
        try {
            // no-cache: Steam и прокси кэшируют ответы, а нам нужны свежие данные
            val response = Http.request(url, NO_CACHE)
            if (!response.ok) throw ApiException(response.code)
            return JSONObject(response.text)
        } catch (e: IOException) {
            throw ApiException(0)
        } catch (e: JSONException) {
            throw ApiException(0)
        }
    }

    private val NO_CACHE = mapOf("Cache-Control" to "no-cache", "Pragma" to "no-cache")
}

// ==================== SteamGuides ====================

/**
 * Поиск ачивки в руководствах Steam Community.
 * У Steam нет API для руководств, поэтому читаем обычные страницы сайта:
 * список руководств игры → каждое руководство → ищем в тексте название ачивки
 * и вырезаем кусок вокруг него. Этот кусок потом пересказывает нейросеть.
 * Методы блокирующие — вызывать только из фонового потока.
 */
object SteamGuides {

    /** Сколько руководств просматривать, пока не найдётся упоминание ачивки. */
    private const val MAX_GUIDES = 6

    /** Сколько текста брать до и после упоминания. */
    private const val BEFORE = 300
    private const val AFTER = 1500

    private val GUIDE_ID = Regex("filedetails/\\?id=(\\d+)")
    private val BODY = Regex(
        "<div class=\"guide subSections\">(.*?)<div class=\"commentthread",
        RegexOption.DOT_MATCHES_ALL
    )

    /**
     * Ищет ачивку в руководствах игры по любому из названий (английскому, русскому)
     * и возвращает кусок текста вокруг упоминания.
     * null — ни в одном руководстве ачивка не упоминается или Steam недоступен.
     */
    fun find(appId: Int, vararg names: String?): String? {
        val ids = try {
            guideIds(appId)
        } catch (e: IOException) {
            return null
        }
        for (id in ids) {
            val url = "https://steamcommunity.com/sharedfiles/filedetails/?id=$id"
            try {
                val page = download(url)
                val body = BODY.find(page) ?: continue
                val text = toText(body.groupValues[1])
                return snippet(text, *names) ?: continue
            } catch (ignored: IOException) {
                // Страница не загрузилась — пробуем следующее руководство
            }
        }
        return null
    }

    /** Руководства игры про достижения, самые популярные первыми. */
    private fun guideIds(appId: Int): List<String> {
        val query = URLEncoder.encode("achievement", "UTF-8")
        val page = download(
            "https://steamcommunity.com/app/$appId/guides/?searchText=$query&browsefilter=trend"
        )
        val ids = LinkedHashSet<String>()
        for (m in GUIDE_ID.findAll(page)) {
            if (ids.size >= MAX_GUIDES) break
            ids.add(m.groupValues[1])
        }
        return ArrayList(ids)
    }

    /** HTML руководства → обычный текст с переносами строк. */
    fun toText(html: String): String {
        // Переносы размечаем тегом <br>: обычный \n в HTML превратился бы в пробел
        val withBreaks = html.replace(Regex("(?i)</(div|p|li|h\\d)>"), "<br>")
        val text = Html.fromHtml(withBreaks, Html.FROM_HTML_MODE_LEGACY).toString()
        return text.replace('\u00A0', ' ')
            .replace(Regex("[ \\t]+"), " ")
            .replace(Regex(" ?\\n ?"), "\n")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
    }

    /**
     * Кусок текста вокруг первого упоминания любого из названий (без учёта регистра,
     * целым словом). null — названия в тексте нет.
     */
    fun snippet(text: String, vararg names: String?): String? {
        val lower = text.lowercase(Locale.ROOT)
        var best = -1
        var length = 0
        for (name in names) {
            if (name == null) continue
            val n = name.trim().lowercase(Locale.ROOT)
            if (n.length < 3) continue   // слишком короткое название даёт ложные совпадения
            var from = 0
            while (true) {
                val i = lower.indexOf(n, from)
                if (i < 0) break
                val startOk = i == 0 || !Character.isLetterOrDigit(lower[i - 1])
                val end = i + n.length
                val endOk = end >= lower.length || !Character.isLetterOrDigit(lower[end])
                if (startOk && endOk) {
                    if (best < 0 || i < best) {
                        best = i
                        length = n.length
                    }
                    break
                }
                from = i + 1
            }
        }
        if (best < 0) return null
        val start = maxOf(0, best - BEFORE)
        val end = minOf(text.length, best + length + AFTER)
        return text.substring(start, end).trim()
    }

    /** Страница Steam Community; язык — английский, как у большинства руководств. */
    private fun download(url: String): String {
        val response = Http.request(url, HEADERS, timeoutMs = 10_000)
        if (!response.ok) throw IOException("HTTP " + response.code)
        return response.text
    }

    private val HEADERS = mapOf(
        "User-Agent" to "Mozilla/5.0 (Android) AchieveHelper",
        "Accept-Language" to "en,ru;q=0.8",
    )
}

// ==================== AiApi ====================

/**
 * Совет нейросети Алиса AI (Yandex AI Studio, Responses API), как получить достижение.
 * Цепочка, пока не найдётся конкретный ответ:
 * 1. Алиса ищет в интернете (инструмент web_search).
 * 2. Не нашла — ищем ачивку в руководствах Steam (SteamGuides), Алиса пересказывает кусок.
 * 3. И там нет — Алиса советует по описанию ачивки и своим знаниям об игре.
 *
 * Ответ — только шаги, без ссылок. Отказы модерации («не могу обсуждать эту тему»)
 * и ответы «ничего не нашлось» считаются пустыми, и цепочка идёт дальше.
 * Методы блокирующие — вызывать только из фонового потока.
 */
object AiApi {
    private const val ENDPOINT = "https://ai.api.cloud.yandex.net/v1/responses"

    /** Этим словом Алиса отвечает, если в источниках нет нужной ачивки. */
    private const val NO_DATA = "НЕТ_ДАННЫХ"

    /** Отказы и «ничего не нашлось» — такой ответ бесполезен, идём дальше по цепочке. */
    private val USELESS = Regex(
        "не могу (обсуждать|ответить|помочь)|давайте поговорим|поговорим о ч[её]м-нибудь" +
                "|не удалось найти|не нашл|информации [^.]{0,60}не (найдено|нашлось)" +
                "|нет (точной |конкретной )?информации",
        RegexOption.IGNORE_CASE
    )

    private const val SHORT = "Формат: от 3 до 6 коротких пронумерованных шагов — " +
            "конкретно что сделать: какой уровень или миссию пройти, куда нажать, в каком " +
            "порядке."
    private const val DETAILED = "Формат: подробная инструкция из 6–10 пронумерованных " +
            "шагов. Объясни, где это находится, что подготовить заранее (предметы, уровень, " +
            "оружие), в каком порядке действовать, и в конце дай 1–2 совета, как не ошибиться."
    private const val STYLE = " Отвечай по-русски, обычным текстом без таблиц, " +
            "звёздочек и markdown. Никаких ссылок, адресов сайтов и списка источников."

    /** detailed = true — подробная инструкция (кнопка «Подробнее»). */
    fun ask(a: Achievement, detailed: Boolean): String {
        val format = (if (detailed) DETAILED else SHORT) + STYLE

        // Английское название и описание: почти все гайды на английском,
        // а у скрытых ачивок русского описания нет
        val english = SteamApi.getEnglishInfo(a.appId, a.apiName)
        val titleEn = english?.get(0)?.trim() ?: ""
        val descEn = english?.get(1)?.trim() ?: ""
        val question = question(a, titleEn, descEn)

        // 1. Поиск в интернете
        var answer = request(
            "Ты помощник по достижениям в играх Steam. Найди в интернете, " +
                    "как получить указанное достижение. Ищи конкретное условие именно этой " +
                    "ачивки в гайдах и прохождениях. Опирайся только на найденное: если страница " +
                    "про другую игру или другое достижение, не используй её. Не пиши общих советов " +
                    "вроде «пройдите все уровни». " + format + " Если в найденных источниках нет " +
                    "конкретного условия именно этой ачивки (какой уровень, миссия, действие), " +
                    "а есть только общие слова или список достижений без объяснений, ответь ровно " +
                    "одним словом: " + NO_DATA,
            question, true
        )
        if (useful(answer)) return answer

        // 2. Руководства Steam
        val guide = SteamGuides.find(a.appId, titleEn, a.title.trim())
        if (guide != null) {
            answer = request(
                "Ты помощник по достижениям в играх Steam. Тебе дан фрагмент " +
                        "руководства игроков из Steam Community (часто на английском). Найди в нём " +
                        "условие получения указанного достижения и перескажи его. Опирайся только " +
                        "на этот фрагмент, ничего не придумывай. " + format + " Если во фрагменте " +
                        "нет информации именно об этом достижении, ответь ровно одним словом: " +
                        NO_DATA,
                question + "\n\nФрагмент руководства:\n" + guide, false
            )
            if (useful(answer)) return answer
        }

        // 3. По описанию и знаниям модели — лучше, чем «ничего не нашлось»
        answer = request(
            "Ты помощник по достижениям в играх Steam. Точных гайдов по этому " +
                    "достижению найти не удалось. Дай самый полезный совет, опираясь на название, " +
                    "описание достижения и свои знания об игре. Начни ответ с фразы «Точного гайда " +
                    "нет, но судя по описанию:» и дальше дай шаги. Не выдумывай названия уровней, " +
                    "предметов и персонажей, которых нет в описании, если не уверен в них. " +
                    format, question, false
        )
        if (useful(answer)) return answer

        // Совсем ничего — хотя бы описание и куда смотреть дальше
        val desc = a.description.ifEmpty { descEn }
        return if (desc.isEmpty()) {
            "Точного гайда нет. Загляните в гайды или видео ниже."
        } else {
            "Точного гайда нет. Условие из описания: " + desc +
                    "\nПодробности ищите в гайдах или видео ниже."
        }
    }

    /** Ответ годится, если это не отказ, не «нет данных» и не «ничего не нашлось». */
    fun useful(answer: String?): Boolean {
        if (answer.isNullOrEmpty() || answer.contains(NO_DATA)) return false
        // «Точного гайда нет, но судя по описанию: …» — это наш полезный запасной ответ
        if (answer.lowercase(Locale.ROOT).startsWith("точного гайда нет")) return true
        return !USELESS.containsMatchIn(answer)
    }

    private fun question(a: Achievement, titleEn: String, descEn: String): String = buildString {
        append("Игра: ").append(a.gameName).append('\n')
        append("Достижение: «").append(a.title.trim()).append("»")
        if (titleEn.isNotEmpty() && titleEn != a.title.trim()) {
            append(" (англ. «").append(titleEn).append("»)")
        }
        append('\n')
        if (a.description.isNotEmpty()) append("Описание: ").append(a.description).append('\n')
        if (descEn.isNotEmpty() && descEn != a.description) {
            append("Описание на английском: ").append(descEn).append('\n')
        }
        append("Как получить это достижение?")
    }

    /**
     * Один запрос к модели. Ошибки сети и ключа пробрасываются, а ошибки сервиса
     * (например, 5xx) превращаются в пустой ответ, чтобы цепочка шла дальше.
     */
    private fun request(instructions: String, input: String, withSearch: Boolean): String {
        try {
            val body = JSONObject()
            body.put("model", "gpt://" + Config.YANDEX_FOLDER_ID + "/" + Config.AI_MODEL)
            body.put("instructions", instructions)
            body.put("input", input)
            body.put("temperature", 0.2)
            body.put("max_output_tokens", 2000)
            if (withSearch) {
                body.put(
                    "tools", JSONArray().put(
                        JSONObject()
                            .put("type", "web_search")
                            .put("search_context_size", "medium")
                    )
                )
            }

            val response = Http.request(
                ENDPOINT,
                mapOf(
                    "Authorization" to "Api-Key " + Config.YANDEX_API_KEY,
                    "Content-Type" to "application/json",
                ),
                body.toString(),
                timeoutMs = 90_000,
            )
            if (response.code >= 500) return ""      // сбой сервиса — пробуем следующий шаг
            if (!response.ok) throw ApiException(response.code)
            return parse(JSONObject(response.text))
        } catch (e: IOException) {
            throw ApiException(0)
        } catch (e: JSONException) {
            throw ApiException(0)
        }
    }

    /** Текст ответа Responses API: сообщения (type = message) из массива output. */
    fun parse(response: JSONObject): String {
        val text = StringBuilder()
        val output = response.optJSONArray("output")
        if (output != null) {
            for (i in 0 until output.length()) {
                val item = output.optJSONObject(i)
                if (item == null || "message" != item.optString("type")) continue
                val content = item.optJSONArray("content") ?: continue
                for (j in 0 until content.length()) {
                    content.optJSONObject(j)?.let { text.append(it.optString("text")) }
                }
            }
        }
        return clean(text.toString())
    }

    /** Убирает markdown, ссылки и строки «Источники», если модель их всё же добавила. */
    fun clean(text: String): String = text
        .replace(Regex("\\(?\\[([^\\]]*)]\\(https?://[^)]*\\)\\)?"), "$1")  // [текст](url)
        .replace(Regex("\\(?https?://\\S+\\)?"), "")
        .replace(Regex("(?im)^\\s*(Источники|Ссылки|Источник)\\s*:.*$"), "")
        .replace("**", "")
        .replace(Regex("(?m)^#+\\s*"), "")
        .replace(Regex("[ \\t]+(?=\\n)"), "")
        .replace(Regex("\\n{3,}"), "\n\n")
        .trim()
}
