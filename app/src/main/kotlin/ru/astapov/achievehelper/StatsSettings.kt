package ru.astapov.achievehelper

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.imageview.ShapeableImageView
import com.google.android.material.materialswitch.MaterialSwitch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Экраны: статистика и настройки.

// ==================== StatsActivity ====================

/**
 * Экран 5. Статистика.
 * Сверху — плитки с числами. Ниже — карусель самых редких трофеев,
 * распределение достижений по редкости, недавно полученные достижения
 * и сравнение с другом: счёт по играм и полосы прогресса с аватарками.
 * Достижения берутся из кэша игр, которые уже загружались; самые наигранные
 * игры догружаются в фоне.
 */
class StatsActivity : BaseActivity() {

    /** Строка сравнения: название игры, мой процент, процент друга. */
    private class CompareRow(val name: String, val mine: Int, val theirs: Int)

    private lateinit var trophyList: LinearLayout
    private lateinit var rarityBar: LinearLayout
    private lateinit var rarityLegend: LinearLayout
    private lateinit var recentList: LinearLayout
    private lateinit var friendsList: LinearLayout
    private lateinit var compareList: LinearLayout
    private lateinit var rarestEmpty: TextView
    private lateinit var rarityTotal: TextView
    private lateinit var friendsMessage: TextView
    private lateinit var compareMessage: TextView
    private lateinit var rarityCard: View
    private lateinit var recentTitle: View
    private lateinit var recentCard: View
    private lateinit var friendsLoading: View
    private lateinit var compareLoading: View
    private lateinit var compareHeader: View
    private val dateFormat = SimpleDateFormat("dd.MM.yyyy", Locale.getDefault())
    private var selectedFriend: View? = null   // аватарка выбранного друга — с синей обводкой
    private var compareRequest = 0             // чтобы не показать сравнение с прошлым другом

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_stats)

        trophyList = findViewById(R.id.trophyList)
        rarestEmpty = findViewById(R.id.rarestEmpty)
        rarityCard = findViewById(R.id.rarityCard)
        rarityBar = findViewById(R.id.rarityBar)
        rarityLegend = findViewById(R.id.rarityLegend)
        rarityTotal = findViewById(R.id.rarityTotal)
        recentTitle = findViewById(R.id.recentTitle)
        recentCard = findViewById(R.id.recentCard)
        recentList = findViewById(R.id.recentList)
        friendsList = findViewById(R.id.friendsList)
        friendsLoading = findViewById(R.id.friendsLoading)
        friendsMessage = findViewById(R.id.friendsMessage)
        compareHeader = findViewById(R.id.compareHeader)
        compareList = findViewById(R.id.compareList)
        compareMessage = findViewById(R.id.compareMessage)
        compareLoading = findViewById(R.id.compareLoading)

        val bottomNav = findViewById<BottomNavigationView>(R.id.bottomNav)
        Nav.setup(this, bottomNav, R.id.nav_stats)

        showTotals()
        showAchievementStats()
        preloadAchievements()
        loadFriends()
    }

    // ---------- Плитки ----------

    /** Числа считаются из сохранённого прогресса по играм и библиотеки. */
    private fun showTotals() {
        var unlocked = 0
        var complete = 0
        var started = 0
        var percentSum = 0
        for (p in Prefs.getProgress(this).values) {
            unlocked += p[0]
            if (p[1] > 0 && p[0] == p[1]) complete++
            if (p[1] > 0 && p[0] > 0) {
                started++
                percentSum += p[0] * 100 / p[1]
            }
        }
        val minutes = Session.games.sumOf { it.playtimeMinutes }
        val average = if (started == 0) 0 else percentSum / started

        findViewById<TextView>(R.id.totalAchievements).text = unlocked.toString()
        findViewById<TextView>(R.id.completeGames).text = complete.toString()
        findViewById<TextView>(R.id.averageProgress).text = getString(R.string.percent_fmt, average)
        findViewById<TextView>(R.id.totalHours).text = (minutes / 60).toString()
    }

    // ---------- Трофеи, редкость, недавние ----------

    /** Три блока по полученным достижениям из кэша. */
    private fun showAchievementStats() {
        val mine = Prefs.loadAllAchievements(this).filter { it.achieved }
        showTrophies(mine)
        showRarity(mine)
        showRecent(mine)
    }

    /** Карусель: самые редкие полученные достижения, рамка иконки — цвет редкости. */
    private fun showTrophies(mine: List<Achievement>) {
        val rare = mine.filter { it.percent >= 0 }.sortedBy { it.percent }.take(TROPHY_ITEMS)

        trophyList.removeAllViews()
        val inflater = LayoutInflater.from(this)
        for (a in rare) {
            val color = Ui.color(this, Rarity.tierColor(Rarity.tier(a.percent)))
            val card = inflater.inflate(R.layout.item_trophy, trophyList, false)
            val icon = card.findViewById<ShapeableImageView>(R.id.icon)
            icon.strokeColor = ColorStateList.valueOf(color)
            ImageLoader.load(a.iconUrl, icon)
            val percent = card.findViewById<TextView>(R.id.percent)
            percent.text = Rarity.format(a.percent) + "%"
            percent.setTextColor(color)
            card.findViewById<TextView>(R.id.players).text =
                getString(R.string.stats_trophy_players, Rarity.format(a.percent))
            card.findViewById<TextView>(R.id.title).text = a.title
            card.findViewById<TextView>(R.id.game).text = a.gameName
            trophyList.addView(card)
        }
        rarestEmpty.visibility = if (rare.isEmpty()) View.VISIBLE else View.GONE
    }

    /** Цветная полоса: сколько лёгких, средних, редких и легендарных достижений. */
    private fun showRarity(mine: List<Achievement>) {
        val counts = IntArray(TIER_NAMES.size)
        var total = 0
        for (a in mine) {
            if (a.percent < 0) continue
            counts[Rarity.tier(a.percent)]++
            total++
        }
        rarityCard.visibility = if (total == 0) View.GONE else View.VISIBLE
        if (total == 0) return

        rarityTotal.text = getString(R.string.stats_rarity_total, total)
        rarityBar.removeAllViews()
        rarityLegend.removeAllViews()
        val inflater = LayoutInflater.from(this)
        for (tier in counts.indices) {
            val color = Ui.color(this, Rarity.tierColor(tier))
            if (counts[tier] > 0) {
                val segment = View(this)
                segment.setBackgroundColor(color)
                rarityBar.addView(
                    segment,
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, counts[tier].toFloat())
                )
            }
            val row = inflater.inflate(R.layout.item_legend, rarityLegend, false)
            row.findViewById<View>(R.id.dot).backgroundTintList = ColorStateList.valueOf(color)
            row.findViewById<TextView>(R.id.name).setText(TIER_NAMES[tier])
            row.findViewById<TextView>(R.id.count).text = counts[tier].toString()
            rarityLegend.addView(row)
        }
    }

    /** Последние полученные достижения с датой. */
    private fun showRecent(mine: List<Achievement>) {
        val recent = mine.filter { it.unlockTime > 0 }
            .sortedByDescending { it.unlockTime }
            .take(RECENT_ITEMS)

        recentList.removeAllViews()
        val visibility = if (recent.isEmpty()) View.GONE else View.VISIBLE
        recentTitle.visibility = visibility
        recentCard.visibility = visibility
        val inflater = LayoutInflater.from(this)
        for (a in recent) {
            val row = inflater.inflate(R.layout.item_recent, recentList, false)
            ImageLoader.load(a.iconUrl, row.findViewById<ImageView>(R.id.icon))
            row.findViewById<TextView>(R.id.title).text = a.title
            row.findViewById<TextView>(R.id.subtitle).text = a.gameName
            row.findViewById<TextView>(R.id.date).text = relativeDate(a.unlockTime)
            recentList.addView(row)
        }
    }

    /** «сегодня», «вчера», «5 дн. назад» или дата. */
    private fun relativeDate(unixSeconds: Long): String {
        val days = (System.currentTimeMillis() / 1000 - unixSeconds) / 86400
        return when {
            days <= 0 -> getString(R.string.today)
            days == 1L -> getString(R.string.yesterday)
            days < 30 -> getString(R.string.days_ago, days.toInt())
            else -> dateFormat.format(Date(unixSeconds * 1000L))
        }
    }

    /** Догружает достижения самых наигранных начатых игр, чтобы статистика была полнее. */
    private fun preloadAchievements() {
        val games = ArrayList(Session.games)
        val progress = Prefs.getProgress(this)
        val steamId = Prefs.getSteamId(this)

        AppExecutors.io {
            var added = false
            var checked = 0
            for (g in games) {
                if (checked >= PRELOAD_GAMES) break
                val p = progress[g.appId]
                if (p == null || p[0] == 0) continue
                checked++
                if (Prefs.loadAchievements(this, g.appId) != null) continue
                if (Prefs.loadOrFetchAchievements(this, steamId, g) != null) added = true
            }
            if (!added) return@io
            onUi {
                showAchievementStats()
            }
        }
    }

    // ---------- Друзья ----------
    private fun loadFriends() {
        val steamId = Prefs.getSteamId(this)
        AppExecutors.io {
            val friends = try {
                SteamApi.getFriends(steamId)
            } catch (e: ApiException) {
                emptyList()   // список друзей скрыт или нет сети
            }
            onUi {
                friendsLoading.visibility = View.GONE
                if (friends.isEmpty()) {
                    friendsMessage.showText(getString(R.string.friends_private))
                    return@onUi
                }
                val inflater = LayoutInflater.from(this)
                for (friend in friends) {
                    val item = inflater.inflate(R.layout.item_friend, friendsList, false)
                    item.findViewById<TextView>(R.id.name).text = friend.name
                    ImageLoader.load(friend.avatar, item.findViewById<ImageView>(R.id.avatar))
                    item.setOnClickListener {
                        selectFriend(item)
                        pickGames(friend)
                    }
                    friendsList.addView(item)
                }
            }
        }
    }

    /** Синяя обводка у выбранного друга, имя — белым. */
    private fun selectFriend(item: View) {
        selectedFriend?.let { highlight(it, false) }
        selectedFriend = item
        highlight(item, true)
    }

    private fun highlight(item: View, on: Boolean) {
        val avatar = item.findViewById<ShapeableImageView>(R.id.avatar)
        avatar.strokeColor = ColorStateList.valueOf(
            if (on) Ui.color(this, R.attr.appAccent) else Color.TRANSPARENT
        )
        item.findViewById<TextView>(R.id.name)
            .setTextColor(Ui.color(this, if (on) R.attr.appText else R.attr.appTextSecondary))
    }

    // ---------- Сравнение с другом ----------

    /** Шаг 1: находим общие игры и даём выбрать, по каким сравнивать. */
    private fun pickGames(friend: Player) {
        val request = ++compareRequest
        val myGames = ArrayList(Session.games)
        val progress = Prefs.getProgress(this)

        compareHeader.visibility = View.GONE
        compareList.removeAllViews()
        compareMessage.visibility = View.GONE
        if (myGames.isEmpty()) {
            compareMessage.showText(getString(R.string.compare_no_games))
            return
        }
        compareLoading.visibility = View.VISIBLE

        AppExecutors.io {
            // Библиотека друга; если она скрыта, сравниваем по своим играм
            val friendApps = HashSet<Int>()
            try {
                SteamApi.getOwnedGames(friend.steamId).mapTo(friendApps) { it.appId }
            } catch (ignored: ApiException) {
            }
            // Мои игры с достижениями (уже отсортированы по времени в игре)
            val common = myGames.asSequence()
                .filter { g ->
                    val p = progress[g.appId]
                    p != null && p[1] != 0 && (friendApps.isEmpty() || friendApps.contains(g.appId))
                }
                .take(COMPARE_CHOICES)
                .toList()
            onUi {
                if (request != compareRequest) return@onUi
                compareLoading.visibility = View.GONE
                if (common.isEmpty()) {
                    compareMessage.showText(getString(R.string.compare_empty))
                    return@onUi
                }
                showGamePicker(friend, common, progress)
            }
        }
    }

    /** Окно с галочками: какие игры сравнивать. */
    private fun showGamePicker(friend: Player, common: List<Game>, progress: Map<Int, IntArray>) {
        val names = Array(common.size) { common[it].name }
        val checked = BooleanArray(common.size) { it < COMPARE_PRESELECTED }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.compare_pick)
            .setMultiChoiceItems(names, checked) { _, which, isChecked -> checked[which] = isChecked }
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.compare_button) { _, _ ->
                val selected = common.filterIndexed { i, _ -> checked[i] }
                compare(friend, selected, progress)
            }
            .show()
    }

    /** Шаг 2: запрашиваем прогресс друга по выбранным играм и рисуем счёт и карточки. */
    private fun compare(friend: Player, selected: List<Game>, progress: Map<Int, IntArray>) {
        val request = ++compareRequest
        compareList.removeAllViews()
        compareHeader.visibility = View.GONE
        compareMessage.visibility = View.GONE
        compareLoading.visibility = View.VISIBLE

        AppExecutors.io {
            val rows = ArrayList<CompareRow>()
            for (g in selected) {
                val mine = progress[g.appId]
                if (mine == null || mine[1] == 0) continue
                try {
                    val theirs = SteamApi.getProgress(friend.steamId, g.appId)
                    if (theirs[1] == 0) continue   // у друга нет этой игры
                    rows.add(CompareRow(g.name, mine[0] * 100 / mine[1], theirs[0] * 100 / theirs[1]))
                } catch (ignored: ApiException) {
                    // Профиль друга скрыт или игра недоступна
                }
            }
            onUi {
                if (request != compareRequest) return@onUi
                compareLoading.visibility = View.GONE
                if (rows.isEmpty()) {
                    compareMessage.showText(getString(R.string.compare_empty))
                    return@onUi
                }
                showCompareResult(friend, rows)
            }
        }
    }

    private fun showCompareResult(friend: Player, rows: List<CompareRow>) {
        val myWins = rows.count { it.mine > it.theirs }
        val friendWins = rows.count { it.theirs > it.mine }

        // Шапка: аватарки и счёт побед по играм
        compareHeader.visibility = View.VISIBLE
        ImageLoader.load(Prefs.getAvatar(this), findViewById<ImageView>(R.id.myAvatar))
        ImageLoader.load(friend.avatar, findViewById<ImageView>(R.id.friendAvatar))
        findViewById<TextView>(R.id.friendName).text = friend.name
        findViewById<TextView>(R.id.compareScore).text =
            getString(R.string.compare_score_fmt, myWins, friendWins)
        val verdict = findViewById<TextView>(R.id.compareVerdict)
        when {
            myWins > friendWins -> {
                verdict.setText(R.string.compare_lead)
                verdict.setTextColor(Ui.color(this, R.attr.appGreen))
            }
            friendWins > myWins -> {
                verdict.text = getString(R.string.compare_behind, friend.name)
                verdict.setTextColor(Ui.color(this, R.attr.appOrange))
            }
            else -> {
                verdict.setText(R.string.compare_tie)
                verdict.setTextColor(Ui.color(this, R.attr.appTextSecondary))
            }
        }

        // Карточки игр: у кого больше — процент зелёный и жирный
        val inflater = LayoutInflater.from(this)
        for (r in rows) {
            val card = inflater.inflate(R.layout.item_compare, compareList, false)
            card.findViewById<TextView>(R.id.name).text = r.name
            ImageLoader.load(Prefs.getAvatar(this), card.findViewById<ImageView>(R.id.myAvatar))
            ImageLoader.load(friend.avatar, card.findViewById<ImageView>(R.id.friendAvatar))
            card.findViewById<ProgressBar>(R.id.myBar).progress = r.mine
            card.findViewById<ProgressBar>(R.id.friendBar).progress = r.theirs
            stylePercent(card.findViewById(R.id.myPercent), r.mine, r.mine > r.theirs)
            stylePercent(card.findViewById(R.id.friendPercent), r.theirs, r.theirs > r.mine)
            compareList.addView(card)
        }
    }

    private fun stylePercent(text: TextView, percent: Int, winner: Boolean) {
        text.text = getString(R.string.compare_percent, percent)
        text.setTextColor(Ui.color(this, if (winner) R.attr.appGreen else R.attr.appTextSecondary))
        text.setTypeface(null, if (winner) Typeface.BOLD else Typeface.NORMAL)
    }

    companion object {
        /** Сколько трофеев в карусели и сколько строк «Недавно получены». */
        private const val TROPHY_ITEMS = 10
        private const val RECENT_ITEMS = 5

        /** Сколько начатых игр догружать в фоне для статистики. */
        private const val PRELOAD_GAMES = 12

        /** Сколько общих игр предлагать для сравнения и сколько отмечать заранее. */
        private const val COMPARE_CHOICES = 30
        private const val COMPARE_PRESELECTED = 5

        private val TIER_NAMES = intArrayOf(
            R.string.rarity_easy, R.string.rarity_medium, R.string.rarity_rare, R.string.rarity_legend
        )
    }
}

// ==================== SettingsActivity ====================

/**
 * Экран 6. Настройки: профиль и смена аккаунта, тема оформления (готовые и свои),
 * звук получения ачивки (встроенный, системный или свой файл), очистка кэша.
 */
class SettingsActivity : BaseActivity() {

    private lateinit var themeGrid: GridLayout
    private lateinit var soundName: TextView

    /** Системное окно выбора звука телефона (уведомления, СМС). */
    private val pickSystemSound: ActivityResultLauncher<Intent> =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val data = result.data
            if (result.resultCode != RESULT_OK || data == null) return@registerForActivityResult
            val uri: Uri = (if (Build.VERSION.SDK_INT >= 33) {
                data.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                data.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
            }) ?: return@registerForActivityResult
            SoundManager.setUri(this, SoundManager.TYPE_SYSTEM, uri, SoundManager.systemName(this, uri))
            onSoundChanged()
        }

    /** Выбор своего аудиофайла через системный проводник. */
    private val pickFile: ActivityResultLauncher<Array<String>> =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@registerForActivityResult
            try {
                // Запоминаем доступ к файлу, чтобы он играл и после перезапуска
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: SecurityException) {
                Toast.makeText(this, R.string.sound_file_error, Toast.LENGTH_SHORT).show()
                return@registerForActivityResult
            }
            SoundManager.setUri(this, SoundManager.TYPE_FILE, uri, SoundManager.fileName(this, uri))
            onSoundChanged()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        // Профиль
        findViewById<TextView>(R.id.userName).text = Prefs.getName(this)
        findViewById<TextView>(R.id.steamId).text = Prefs.getSteamId(this)
        ImageLoader.load(Prefs.getAvatar(this), findViewById<ImageView>(R.id.avatar))
        findViewById<View>(R.id.switchButton).setOnClickListener {
            val intent = Intent(this, LoginActivity::class.java)
            intent.putExtra(LoginActivity.EXTRA_SWITCH, true)
            startActivity(intent)
        }

        // Тема
        themeGrid = findViewById(R.id.themeGrid)
        findViewById<View>(R.id.createTheme).setOnClickListener {
            startActivity(Intent(this, ThemeEditorActivity::class.java))
        }

        // Звук
        soundName = findViewById(R.id.soundName)
        val soundSwitch = findViewById<MaterialSwitch>(R.id.soundSwitch)
        soundSwitch.isChecked = SoundManager.isEnabled(this)
        soundSwitch.setOnCheckedChangeListener { _, checked ->
            SoundManager.setEnabled(this, checked)
            onSoundChanged()
        }
        findViewById<View>(R.id.soundRow).setOnClickListener { chooseSound() }
        findViewById<View>(R.id.soundTest).setOnClickListener { SoundManager.play(this) }
        onSoundChanged()

        // Данные
        findViewById<View>(R.id.clearCache).setOnClickListener { confirmClearCache() }
        findViewById<TextView>(R.id.version).text = getString(R.string.version_fmt, version())

        val bottomNav = findViewById<BottomNavigationView>(R.id.bottomNav)
        Nav.setup(this, bottomNav, R.id.nav_settings)
    }

    override fun onResume() {
        super.onResume()
        // Темы могли добавить или изменить в редакторе
        showThemes()
    }

    // ---------- Темы ----------
    private fun showThemes() {
        themeGrid.removeAllViews()
        val currentId = ThemeManager.current(this).id
        val inflater = LayoutInflater.from(this)
        for (t in ThemeManager.all(this)) {
            val item = inflater.inflate(R.layout.item_theme, themeGrid, false)
            bindThemeCard(item, t, t.id == currentId)
            item.setOnClickListener {
                if (t.id == ThemeManager.current(this).id) return@setOnClickListener
                ThemeManager.select(this, t.id)
                recreate()   // сразу перекрашиваем экран настроек
            }
            if (t.custom) {
                item.setOnLongClickListener {
                    showCustomThemeActions(t)
                    true
                }
            }
            val params = GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(GridLayout.UNDEFINED, 1f)
            )
            params.width = 0
            val m = Ui.dp(this, 4f)
            params.setMargins(m, m, m, m)
            themeGrid.addView(item, params)
        }
    }

    /** Мини-образец темы: цвет фона, карточка, кружок и полоска основного цвета. */
    private fun bindThemeCard(item: View, t: ThemeManager.AppTheme, selected: Boolean) {
        val bg = ThemeManager.BG_SAMPLES[t.bg]
        val accent = ThemeManager.ACCENT_SAMPLES[t.accent]
        item.findViewById<View>(R.id.sample).setBackgroundColor(bg[0])
        item.findViewById<View>(R.id.sampleSurface).backgroundTintList = ColorStateList.valueOf(bg[1])
        item.findViewById<View>(R.id.sampleAccent).backgroundTintList = ColorStateList.valueOf(accent)
        item.findViewById<View>(R.id.sampleBar).backgroundTintList = ColorStateList.valueOf(accent)

        val name = item.findViewById<TextView>(R.id.name)
        name.text = t.name
        name.setTextColor(Ui.color(this, if (selected) R.attr.appAccentText else R.attr.appText))

        val card = item.findViewById<MaterialCardView>(R.id.card)
        card.strokeWidth = Ui.dp(this, if (selected) 2f else 1f)
        card.strokeColor = Ui.color(this, if (selected) R.attr.appAccent else R.attr.appStroke)
    }

    private fun showCustomThemeActions(t: ThemeManager.AppTheme) {
        val actions = arrayOf(
            getString(R.string.theme_actions_edit),
            getString(R.string.theme_actions_delete)
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(t.name)
            .setItems(actions) { _, which ->
                if (which == 0) {
                    val intent = Intent(this, ThemeEditorActivity::class.java)
                    intent.putExtra(ThemeEditorActivity.EXTRA_THEME_ID, t.id)
                    startActivity(intent)
                } else {
                    ThemeEditorActivity.confirmDelete(this, t) { recreate() }
                }
            }
            .show()
    }

    // ---------- Звук ----------
    private fun onSoundChanged() {
        soundName.text = SoundManager.currentName(this)
        val enabled = SoundManager.isEnabled(this)
        val soundRow = findViewById<View>(R.id.soundRow)
        soundRow.alpha = if (enabled) 1f else 0.4f
        soundRow.isEnabled = enabled
        findViewById<View>(R.id.soundTest).isEnabled = enabled
    }

    /**
     * Окно выбора: встроенные звуки (сразу проигрываются при выборе),
     * системный звук телефона или свой файл.
     */
    private fun chooseSound() {
        val builtin = SoundManager.BUILTIN_SOUNDS.size
        val items = Array(builtin + 2) { i ->
            when {
                i < builtin -> getString(SoundManager.BUILTIN_NAMES[i])
                i == builtin -> getString(R.string.sound_system)
                else -> getString(R.string.sound_file)
            }
        }

        val checked = when (SoundManager.type(this)) {
            SoundManager.TYPE_SYSTEM -> builtin
            SoundManager.TYPE_FILE -> builtin + 1
            else -> SoundManager.builtinIndex(this)
        }

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.sound_dialog_title)
            .setSingleChoiceItems(items, checked) { dialog, which ->
                when {
                    which < builtin -> {
                        SoundManager.setBuiltin(this, which)
                        SoundManager.preview(this, which)
                        onSoundChanged()
                    }
                    which == builtin -> {
                        dialog.dismiss()
                        openSystemPicker()
                    }
                    else -> {
                        dialog.dismiss()
                        pickFile.launch(arrayOf("audio/*"))
                    }
                }
            }
            .setPositiveButton(R.string.ok, null)
            .show()
    }

    private fun openSystemPicker() {
        val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
        intent.putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_NOTIFICATION)
        intent.putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
        intent.putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
        intent.putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, getString(R.string.sound_dialog_title))
        if (SoundManager.TYPE_SYSTEM == SoundManager.type(this)) {
            intent.putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, SoundManager.currentUri(this))
        }
        try {
            pickSystemSound.launch(intent)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, R.string.sound_file_error, Toast.LENGTH_SHORT).show()
        }
    }

    // ---------- Данные ----------
    private fun confirmClearCache() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.cache_clear_title)
            .setMessage(R.string.cache_clear_text)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.cache_clear) { _, _ ->
                Prefs.clearCache(this)
                Toast.makeText(this, R.string.cache_cleared, Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun version(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: ""
    } catch (e: PackageManager.NameNotFoundException) {
        ""
    }
}
