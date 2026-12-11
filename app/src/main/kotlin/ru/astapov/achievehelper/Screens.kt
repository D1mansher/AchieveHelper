package ru.astapov.achievehelper

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.widget.doOnTextChanged
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder

// Экраны: вход, библиотека, достижения игры, план добивания.

// ==================== LoginActivity ====================

/**
 * Экран 1. Вход по SteamID64, имени из ссылки профиля или самой ссылке.
 * Ниже — аккаунты, в которые уже входили: нажатие входит сразу, крестик убирает из списка.
 */
class LoginActivity : BaseActivity() {

    private lateinit var steamIdInput: EditText
    private lateinit var errorText: TextView
    private lateinit var loginButton: Button
    private lateinit var loading: ProgressBar
    private lateinit var accountsList: LinearLayout
    private lateinit var accountsLabel: View

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val switching = intent.getBooleanExtra(EXTRA_SWITCH, false)
        if (!switching && Prefs.isLoggedIn(this)) {
            openLibrary()
            return
        }

        setContentView(R.layout.activity_login)
        steamIdInput = findViewById(R.id.steamIdInput)
        errorText = findViewById(R.id.errorText)
        loginButton = findViewById(R.id.loginButton)
        loading = findViewById(R.id.loading)
        accountsList = findViewById(R.id.accountsList)
        accountsLabel = findViewById(R.id.accountsLabel)

        loginButton.setOnClickListener { login() }
        showAccounts()
    }

    /** Список недавних аккаунтов. */
    private fun showAccounts() {
        val accounts = Prefs.getAccounts(this)
        accountsList.removeAllViews()
        accountsLabel.visibility = if (accounts.isEmpty()) View.GONE else View.VISIBLE

        val inflater = LayoutInflater.from(this)
        for (account in accounts) {
            val row = inflater.inflate(R.layout.item_account, accountsList, false)
            row.findViewById<TextView>(R.id.name).text = account.name
            row.findViewById<TextView>(R.id.steamId).text = account.steamId
            ImageLoader.load(account.avatar, row.findViewById<ImageView>(R.id.avatar))
            // Нажатие на строку — вход без повторного ввода
            row.setOnClickListener { enter(account) }
            // Крестик — убрать аккаунт из списка
            row.findViewById<View>(R.id.remove).setOnClickListener {
                Prefs.removeAccount(this, account.steamId)
                showAccounts()
            }
            accountsList.addView(row)
        }
    }

    private fun login() {
        val input = steamIdInput.text.toString().trim()

        // Разбираем, что ввёл пользователь: SteamID64, ссылку или имя из ссылки
        var id: String? = null
        var vanity: String? = null
        val profile = PROFILE_LINK.find(input)
        val custom = VANITY_LINK.find(input)
        when {
            profile != null -> id = profile.groupValues[1]
            custom != null -> vanity = custom.groupValues[1]
            input.matches(Regex("\\d{17}")) -> id = input
            input.matches(Regex("[A-Za-z0-9_.-]{2,64}")) -> vanity = input
            else -> {
                errorText.showText(getString(R.string.err_input))
                return
            }
        }

        setLoading(true)
        AppExecutors.io {
            try {
                // Имя из ссылки сначала превращаем в SteamID64
                val steamId = id ?: SteamApi.resolveVanity(vanity!!)
                val player = steamId?.let { SteamApi.getPlayer(it) }
                onUi {
                    if (player == null) {
                        setLoading(false)
                        errorText.showText(getString(R.string.err_no_user))
                        return@onUi
                    }
                    enter(player)
                }
            } catch (e: ApiException) {
                onUi {
                    setLoading(false)
                    errorText.showText(apiErrorText(e, R.string.err_bad_key))
                }
            }
        }
    }

    /** Запоминает аккаунт и открывает библиотеку. */
    private fun enter(player: Player) {
        Prefs.saveUser(this, player.steamId, player.name, player.avatar)
        Prefs.addAccount(this, player)
        openLibrary()
    }

    private fun openLibrary() {
        val intent = Intent(this, LibraryActivity::class.java)
        // Очищаем стек, чтобы «Назад» из библиотеки не возвращал на вход
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        startActivity(intent)
        finish()
    }

    private fun setLoading(on: Boolean) {
        loading.visibility = if (on) View.VISIBLE else View.GONE
        loginButton.isEnabled = !on
        if (on) errorText.visibility = View.GONE
    }

    companion object {
        /** true — экран открыт для смены пользователя, автоматически в библиотеку не переходим. */
        const val EXTRA_SWITCH = "switch"

        private val PROFILE_LINK = Regex("profiles/(\\d{17})")
        private val VANITY_LINK = Regex("/id/([^/?#\\s]+)")
    }
}

// ==================== LibraryActivity ====================

/**
 * Экран 2. Библиотека игр пользователя с прогрессом по достижениям.
 * Сверху — профиль с кнопкой «Сменить аккаунт», поиск и фильтры.
 */
class LibraryActivity : BaseActivity() {

    private lateinit var adapter: GameAdapter
    private lateinit var loading: ProgressBar
    private lateinit var message: TextView
    private lateinit var summary: TextView
    private lateinit var bottomNav: BottomNavigationView
    private var games: List<Game> = ArrayList()
    private var loaded = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_library)

        loading = findViewById(R.id.loading)
        message = findViewById(R.id.message)
        summary = findViewById(R.id.summary)

        // Профиль
        findViewById<TextView>(R.id.userName).text = Prefs.getName(this)
        ImageLoader.load(Prefs.getAvatar(this), findViewById<ImageView>(R.id.avatar))
        // Смена аккаунта: кнопка справа или нажатие на сам профиль
        findViewById<View>(R.id.profileHeader).setOnClickListener { switchAccount() }
        findViewById<View>(R.id.switchButton).setOnClickListener { switchAccount() }

        // Поиск по названию
        findViewById<EditText>(R.id.search).doOnTextChanged { s, _, _, _ ->
            adapter.setQuery(s?.toString() ?: "")
            updateEmptyMessage()
        }

        // Список игр
        adapter = GameAdapter { game ->
            val intent = Intent(this, GameActivity::class.java)
            intent.putExtra(GameActivity.EXTRA_APP_ID, game.appId)
            intent.putExtra(GameActivity.EXTRA_NAME, game.name)
            startActivity(intent)
        }
        val list = findViewById<RecyclerView>(R.id.list)
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = adapter

        // Фильтры
        val filters = findViewById<ChipGroup>(R.id.filters)
        filters.setOnCheckedStateChangeListener { group, _ ->
            adapter.setFilter(
                when (group.checkedChipId) {
                    R.id.filterInProgress -> GameAdapter.FILTER_IN_PROGRESS
                    R.id.filterComplete -> GameAdapter.FILTER_COMPLETE
                    else -> GameAdapter.FILTER_ALL
                }
            )
            updateEmptyMessage()
        }

        bottomNav = findViewById(R.id.bottomNav)
        Nav.setup(this, bottomNav, R.id.nav_library)

        loadGames()
        askNotificationPermission()
    }

    /** Android 13+: один раз спрашиваем разрешение на уведомления о выполненных целях. */
    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED) return
        ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
    }

    override fun onResume() {
        super.onResume()
        // После возврата с других экранов: актуальный прогресс и своя вкладка в меню
        adapter.setProgress(Prefs.getProgress(this))
        bottomNav.selectedItemId = R.id.nav_library
        updateSummary()
        updateEmptyMessage()
    }

    private fun switchAccount() {
        val intent = Intent(this, LoginActivity::class.java)
        intent.putExtra(LoginActivity.EXTRA_SWITCH, true)
        startActivity(intent)
    }

    private fun loadGames() {
        val steamId = Prefs.getSteamId(this)
        loading.visibility = View.VISIBLE

        AppExecutors.io {
            try {
                val result = SteamApi.getOwnedGames(steamId)
                onUi {
                    loading.visibility = View.GONE
                    loaded = true
                    games = result
                    Session.games = result
                    updateSummary()
                    if (games.isEmpty()) {
                        message.showText(getString(R.string.err_library_empty))
                        return@onUi
                    }
                    adapter.setGames(games)
                    updateEmptyMessage()
                    loadProgress(steamId)
                }
            } catch (e: ApiException) {
                onUi {
                    loading.visibility = View.GONE
                    message.showText(apiErrorText(e, R.string.err_bad_key))
                }
            }
        }
    }

    /** В фоне считает прогресс для самых наигранных игр, которых ещё нет в кэше. */
    private fun loadProgress(steamId: String) {
        val cached = Prefs.getProgress(this)
        for (game in games.take(AUTO_PROGRESS_LIMIT)) {
            val appId = game.appId
            if (game.playtimeMinutes == 0 || cached.containsKey(appId)) continue
            AppExecutors.io {
                if (isFinishing || isDestroyed) return@io
                try {
                    val p = SteamApi.getProgress(steamId, appId)
                    Prefs.putProgress(this, appId, p[0], p[1])
                    onUi {
                        adapter.updateProgress(appId, p)
                        updateSummary()
                        updateEmptyMessage()
                    }
                } catch (ignored: ApiException) {
                    // Прогресс этой игры появится, когда пользователь её откроет
                }
            }
        }
    }

    /** Строка под именем: «48 игр, 312 достижений». */
    private fun updateSummary() {
        val unlocked = Prefs.getProgress(this).values.sumOf { it[0] }
        val gamesText = resources.getQuantityString(R.plurals.games, games.size, games.size)
        val achievementsText = resources.getQuantityString(R.plurals.achievements, unlocked, unlocked)
        summary.text = getString(R.string.profile_summary, gamesText, achievementsText)
    }

    private fun updateEmptyMessage() {
        if (!loaded || games.isEmpty()) return
        if (adapter.isEmpty()) {
            message.showText(getString(R.string.list_empty))
        } else {
            message.visibility = View.GONE
        }
    }

    companion object {
        /** Для скольких самых наигранных игр прогресс подгружается автоматически. */
        private const val AUTO_PROGRESS_LIMIT = 150
    }
}

// ==================== GameActivity ====================

/**
 * Экран 3. Достижения выбранной игры с фильтрами «Все / Не получено / Редкие».
 * «Не получено» отсортировано от самых простых к редким.
 * Нажатие на достижение раскрывает подробности: совет нейросети, ссылки
 * и кнопку «Добавить в план».
 */
class GameActivity : BaseActivity() {

    private val all = ArrayList<Achievement>()
    private lateinit var adapter: AchievementAdapter
    private lateinit var filters: ChipGroup
    private lateinit var loading: ProgressBar
    private lateinit var progressBar: ProgressBar
    private lateinit var message: TextView
    private lateinit var progressText: TextView
    private var appId = 0
    private var gameName = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_game)

        appId = intent.getIntExtra(EXTRA_APP_ID, 0)
        gameName = intent.getStringExtra(EXTRA_NAME) ?: ""

        findViewById<TextView>(R.id.title).text = gameName
        findViewById<View>(R.id.back).setOnClickListener { finish() }
        loading = findViewById(R.id.loading)
        progressBar = findViewById(R.id.progressBar)
        progressText = findViewById(R.id.progressText)
        message = findViewById(R.id.message)

        adapter = AchievementAdapter(AchievementAdapter.MODE_GAME, null)
        val list = findViewById<RecyclerView>(R.id.list)
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = adapter

        filters = findViewById(R.id.filters)
        filters.setOnCheckedStateChangeListener { _, _ -> showFiltered() }

        load()
    }

    private fun load() {
        val steamId = Prefs.getSteamId(this)

        AppExecutors.io {
            try {
                val result = SteamApi.getAchievements(steamId, appId, gameName)
                // Кэш нужен экранам «План» и «Статистика»
                Prefs.saveAchievements(this, appId, result)
                onUi {
                    loading.visibility = View.GONE
                    all.clear()
                    all.addAll(result)
                    onLoaded()
                }
            } catch (e: ApiException) {
                onUi {
                    loading.visibility = View.GONE
                    message.showText(apiErrorText(e, R.string.err_private))
                }
            }
        }
    }

    private fun onLoaded() {
        val unlocked = all.count { it.achieved }
        // Запоминаем прогресс для библиотеки; цели, уже полученные в Steam, станут выполненными
        Prefs.putProgress(this, appId, unlocked, all.size)
        GoalWatcher.announce(this, Prefs.syncGoals(this, all))

        if (all.isEmpty()) {
            progressText.text = ""
            message.showText(getString(R.string.no_achievements))
            return
        }
        progressText.text = getString(R.string.count_fmt, unlocked, all.size)
        progressBar.progress = unlocked * 100 / all.size
        showFiltered()
    }

    /** Показывает список для выбранного фильтра. */
    private fun showFiltered() {
        if (all.isEmpty()) return
        val id = filters.checkedChipId
        val lockedOnly = id == R.id.filterLocked
        val rareOnly = id == R.id.filterRare

        val shown = all.filter { a ->
            !(lockedOnly && a.achieved) && !(rareOnly && (a.percent < 0 || a.percent >= Rarity.RARE))
        }.toMutableList()
        if (rareOnly) {
            // Сначала самые редкие
            shown.sortWith { a, b -> a.percent.compareTo(b.percent) }
        } else {
            // Сначала те, что есть у большинства игроков, — их получить проще всего
            shown.sortWith { a, b -> b.percent.compareTo(a.percent) }
        }
        adapter.setItems(shown, AchievementAdapter.MODE_GAME)

        if (shown.isEmpty()) {
            message.showText(getString(if (lockedOnly) R.string.all_done else R.string.list_empty))
        } else {
            message.visibility = View.GONE
        }
    }

    companion object {
        const val EXTRA_APP_ID = "appId"
        const val EXTRA_NAME = "name"
    }
}

// ==================== PlanActivity ====================

/**
 * Экран 4. План добивания.
 * «Мои цели» — достижения, добавленные пользователем. Отметка «Сейчас делаю» поднимает
 * цель наверх; выполненной цель становится сама, когда достижение получено в Steam
 * (пока приложение открыто, GoalWatcher проверяет это раз в 10 секунд).
 * Когда выполнены все цели, появляется кнопка «Очистить план».
 * «Что первым» — подсказка: самые простые достижения в играх, ближе всего к 100%,
 * сгруппированные по играм.
 * Нажатие на достижение раскрывает его прямо здесь, как на экране игры.
 */
class PlanActivity : BaseActivity(), GoalWatcher.Listener {

    private lateinit var adapter: AchievementAdapter
    private lateinit var progressBlock: View
    private lateinit var hint: View
    private lateinit var allDoneBlock: View
    private lateinit var doneText: TextView
    private lateinit var donePercent: TextView
    private lateinit var message: TextView
    private lateinit var doneBar: ProgressBar
    private lateinit var loading: ProgressBar
    private var goalsMode = true
    private var requestId = 0   // чтобы не показать устаревший результат после смены вкладки

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_plan)

        progressBlock = findViewById(R.id.progressBlock)
        hint = findViewById(R.id.hint)
        allDoneBlock = findViewById(R.id.allDoneBlock)
        findViewById<View>(R.id.clearButton).setOnClickListener { confirmClear() }
        doneText = findViewById(R.id.doneText)
        donePercent = findViewById(R.id.donePercent)
        doneBar = findViewById(R.id.doneBar)
        message = findViewById(R.id.message)
        loading = findViewById(R.id.loading)

        // Когда цель отметили или убрали, обновляем список и счётчик «Выполнено»
        adapter = AchievementAdapter(AchievementAdapter.MODE_GOALS) {
            if (goalsMode) showGoals()
        }
        val list = findViewById<RecyclerView>(R.id.list)
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = adapter

        val modes = findViewById<MaterialButtonToggleGroup>(R.id.modes)
        modes.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            goalsMode = checkedId == R.id.modeGoals
            refresh()
        }

        val bottomNav = findViewById<BottomNavigationView>(R.id.bottomNav)
        Nav.setup(this, bottomNav, R.id.nav_plan)

        refresh()
    }

    override fun onStart() {
        super.onStart()
        GoalWatcher.addListener(this)
        // Цели могли выполниться, пока экран был закрыт
        if (goalsMode) showGoals()
        GoalWatcher.checkNow()
    }

    override fun onStop() {
        GoalWatcher.removeListener(this)
        super.onStop()
    }

    /** GoalWatcher нашёл новые полученные цели: анимируем их и обновляем список. */
    override fun onGoalsUnlocked(unlocked: List<Achievement>) {
        adapter.markUnlocked(unlocked)
        if (goalsMode) showGoals()
    }

    private fun confirmClear() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.plan_clear_title)
            .setMessage(R.string.plan_clear_text)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.plan_clear_ok) { _, _ ->
                Prefs.clearGoals(this)
                showGoals()
            }
            .show()
    }

    private fun refresh() {
        progressBlock.visibility = if (goalsMode) View.VISIBLE else View.GONE
        hint.visibility = if (goalsMode) View.GONE else View.VISIBLE
        if (goalsMode) showGoals() else showFirst()
    }

    /** Вкладка «Мои цели». */
    private fun showGoals() {
        requestId++
        loading.visibility = View.GONE
        val goals = Prefs.getGoals(this)
        val done = goals.count { it.achieved }
        // Сверху «Сейчас делаю», потом остальные невыполненные, выполненные — внизу
        goals.sortBy { order(it) }
        adapter.setItems(goals, AchievementAdapter.MODE_GOALS)

        val percent = if (goals.isEmpty()) 0 else done * 100 / goals.size
        doneText.text = getString(R.string.plan_done_fmt, done, goals.size)
        donePercent.text = getString(R.string.percent_fmt, percent)
        doneBar.progress = percent
        allDoneBlock.visibility =
            if (goals.isNotEmpty() && done == goals.size) View.VISIBLE else View.GONE

        if (goals.isEmpty()) {
            message.showText(getString(R.string.plan_goals_empty))
        } else {
            message.visibility = View.GONE
        }
    }

    /**
     * Вкладка «Что первым»: считается в фоне, достижения игр берутся из кэша или из Steam.
     * Результат — группы: заголовок с игрой, под ним её самые простые достижения.
     */
    private fun showFirst() {
        val request = ++requestId
        val games = ArrayList(Session.games)
        val progress = Prefs.getProgress(this)
        val steamId = Prefs.getSteamId(this)

        adapter.setRows(ArrayList(), AchievementAdapter.MODE_FIRST)
        message.visibility = View.GONE
        loading.visibility = View.VISIBLE

        AppExecutors.io {
            // Начатые, но не законченные игры — от самых близких к 100%
            val candidates = games.filter { g ->
                val p = progress[g.appId]
                p != null && p[0] > 0 && p[0] < p[1]
            }.sortedByDescending { ratio(progress, it) }

            val rows = ArrayList<Any>()
            for (g in candidates.take(FIRST_GAMES)) {
                val list = Prefs.loadOrFetchAchievements(this, steamId, g) ?: continue
                // Самые простые (есть у большинства игроков) — первыми
                val locked = list.filter { !it.achieved }.sortedByDescending { it.percent }
                if (locked.isEmpty()) continue

                val p = progress.getValue(g.appId)
                rows.add(AchievementAdapter.GroupHeader(g.name, getString(R.string.count_fmt, p[0], p[1])))
                rows.addAll(locked.take(FIRST_PER_GAME))
            }

            onUi {
                if (request != requestId) return@onUi
                loading.visibility = View.GONE
                adapter.setRows(rows, AchievementAdapter.MODE_FIRST)
                if (rows.isEmpty()) {
                    message.showText(getString(R.string.plan_first_empty))
                }
            }
        }
    }

    companion object {
        /** Сколько игр и сколько достижений из каждой показывается во вкладке «Что первым». */
        private const val FIRST_GAMES = 5
        private const val FIRST_PER_GAME = 5

        private fun order(a: Achievement): Int = when {
            a.achieved -> 2
            a.focus -> 0
            else -> 1
        }

        private fun ratio(progress: Map<Int, IntArray>, g: Game): Float {
            val p = progress[g.appId]
            return if (p == null || p[1] == 0) 0f else p[0].toFloat() / p[1]
        }
    }
}
