package ru.astapov.achievehelper

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.util.UUID
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

// Темы оформления: менеджер тем, общий родитель экранов и редактор своей темы.

// ==================== ThemeManager ====================

/**
 * Темы оформления. Тема = фон (тёмный, чёрный, тёмно-синий, светлый) + основной цвет.
 * Есть готовые темы, а свои пользователь собирает в редакторе (ThemeEditorActivity).
 * Цвета лежат в накладках Bg.* и Accent.* (res/values/theme_overlays.xml).
 */
object ThemeManager {

    /** Тема: id, название, номер фона и номер основного цвета. */
    class AppTheme(
        val id: String,
        var name: String,
        var bg: Int,
        var accent: Int,
        val custom: Boolean,
    )

    // ---------- Фоны ----------
    const val BG_DARK = 0
    const val BG_AMOLED = 1
    const val BG_NAVY = 2
    const val BG_LIGHT = 3
    private val BG_STYLES = intArrayOf(
        R.style.Bg_Dark, R.style.Bg_Amoled, R.style.Bg_Navy, R.style.Bg_Light
    )

    val BG_NAMES = intArrayOf(
        R.string.bg_dark, R.string.bg_amoled, R.string.bg_navy, R.string.bg_light
    )

    /** Цвета фона и карточки — для образцов в настройках. */
    val BG_SAMPLES = arrayOf(
        intArrayOf(0xFF121212.toInt(), 0xFF1C1C1E.toInt()),
        intArrayOf(0xFF000000.toInt(), 0xFF111113.toInt()),
        intArrayOf(0xFF0B1220.toInt(), 0xFF131C2E.toInt()),
        intArrayOf(0xFFF2F3F7.toInt(), 0xFFFFFFFF.toInt()),
    )

    // ---------- Основные цвета ----------
    private val ACCENT_STYLES = intArrayOf(
        R.style.Accent_Blue, R.style.Accent_Sky, R.style.Accent_Teal, R.style.Accent_Green,
        R.style.Accent_Lime, R.style.Accent_Yellow, R.style.Accent_Orange, R.style.Accent_Red,
        R.style.Accent_Pink, R.style.Accent_Purple, R.style.Accent_Indigo, R.style.Accent_Gray
    )

    val ACCENT_SAMPLES = longArrayOf(
        0xFF2F7BE0, 0xFF0EA5E9, 0xFF14B8A6, 0xFF22C55E, 0xFF84CC16, 0xFFEAB308,
        0xFFF97316, 0xFFEF4444, 0xFFEC4899, 0xFF8B5CF6, 0xFF6366F1, 0xFF78808C
    ).map { it.toInt() }.toIntArray()

    private const val A_BLUE = 0
    private const val A_TEAL = 2
    private const val A_ORANGE = 6
    private const val A_PINK = 8
    private const val A_PURPLE = 9

    private const val FILE = "achieve_helper_theme"
    private const val DEFAULT_ID = "classic"

    /** Растёт при каждой смене темы: открытые экраны по нему понимают, что пора перерисоваться. */
    private var version = 0

    /** Готовые темы. Названия берутся из строк, поэтому нужен Context. */
    fun presets(c: Context): MutableList<AppTheme> = mutableListOf(
        AppTheme("classic", c.getString(R.string.theme_classic), BG_DARK, A_BLUE, false),
        AppTheme("steam", c.getString(R.string.theme_steam), BG_NAVY, A_BLUE, false),
        AppTheme("emerald", c.getString(R.string.theme_emerald), BG_DARK, A_TEAL, false),
        AppTheme("sunset", c.getString(R.string.theme_sunset), BG_DARK, A_ORANGE, false),
        AppTheme("neon", c.getString(R.string.theme_neon), BG_AMOLED, A_PINK, false),
        AppTheme("amethyst", c.getString(R.string.theme_amethyst), BG_NAVY, A_PURPLE, false),
        AppTheme("light", c.getString(R.string.theme_light), BG_LIGHT, A_BLUE, false),
    )

    /** Готовые + свои темы — для списка в настройках. */
    fun all(c: Context): MutableList<AppTheme> = presets(c).apply { addAll(customThemes(c)) }

    fun current(c: Context): AppTheme {
        val id = sp(c).getString("current", DEFAULT_ID) ?: DEFAULT_ID
        return find(c, id) ?: presets(c)[0]
    }

    fun find(c: Context, id: String?): AppTheme? = all(c).firstOrNull { it.id == id }

    fun select(c: Context, id: String) {
        sp(c).edit().putString("current", id).apply()
        version++
    }

    fun version(): Int = version

    // ---------- Свои темы (создание, изменение, удаление) ----------
    fun customThemes(c: Context): MutableList<AppTheme> {
        val arr = try {
            JSONArray(sp(c).getString("custom", "[]"))
        } catch (e: JSONException) {
            JSONArray()
        }
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.map { o ->
            AppTheme(
                o.optString("id"), o.optString("name"),
                clamp(o.optInt("bg"), BG_STYLES.size),
                clamp(o.optInt("accent"), ACCENT_STYLES.size), true
            )
        }.toMutableList()
    }

    /** Сохраняет свою тему: новую (id == null) или изменённую. Возвращает её id. */
    fun saveCustom(c: Context, id: String?, name: String, bg: Int, accent: Int): String {
        val list = customThemes(c)
        var theme = list.lastOrNull { it.id == id }
        if (theme == null) {
            theme = AppTheme("custom_" + UUID.randomUUID(), name, bg, accent, true)
            list.add(theme)
        } else {
            theme.name = name
            theme.bg = bg
            theme.accent = accent
        }
        writeCustom(c, list)
        // Изменили тему, которая сейчас включена, — экраны должны перерисоваться
        if (theme.id == sp(c).getString("current", DEFAULT_ID)) version++
        return theme.id
    }

    fun deleteCustom(c: Context, id: String) {
        val list = customThemes(c)
        list.removeAll { it.id == id }
        writeCustom(c, list)
        // Удалили включённую тему — возвращаемся к теме по умолчанию
        if (id == sp(c).getString("current", DEFAULT_ID)) select(c, DEFAULT_ID)
    }

    private fun writeCustom(c: Context, list: List<AppTheme>) {
        val arr = JSONArray(list.map {
            JSONObject().put("id", it.id).put("name", it.name).put("bg", it.bg).put("accent", it.accent)
        })
        sp(c).edit().putString("custom", arr.toString()).apply()
    }

    // ---------- Применение ----------

    /** Вызывается в BaseActivity до super.onCreate: базовая тема + фон + основной цвет. */
    fun apply(activity: Activity) {
        val t = current(activity)
        activity.setTheme(baseStyle(t.bg))
        activity.theme.applyStyle(BG_STYLES[t.bg], true)
        activity.theme.applyStyle(ACCENT_STYLES[t.accent], true)
    }

    /** Светлые значки строки состояния на тёмном фоне и тёмные — на светлом. */
    fun applySystemBars(activity: Activity) {
        val light = current(activity).bg == BG_LIGHT
        val window = activity.window
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        bars.isAppearanceLightStatusBars = light
        bars.isAppearanceLightNavigationBars = light
    }

    /** Context с произвольной темой — для превью в редакторе и образцов. */
    fun wrap(base: Context, bg: Int, accent: Int): Context {
        val wrapper = ContextThemeWrapper(base, baseStyle(bg))
        wrapper.theme.applyStyle(BG_STYLES[bg], true)
        wrapper.theme.applyStyle(ACCENT_STYLES[accent], true)
        return wrapper
    }

    fun accentCount(): Int = ACCENT_STYLES.size

    private fun baseStyle(bg: Int): Int =
        if (bg == BG_LIGHT) R.style.Theme_AchieveHelper_Base_Light
        else R.style.Theme_AchieveHelper_Base_Dark

    private fun clamp(value: Int, size: Int): Int = if (value < 0 || value >= size) 0 else value

    private fun sp(c: Context): SharedPreferences =
        c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}

// ==================== BaseActivity ====================

/**
 * Общий родитель всех экранов: включает выбранную тему оформления
 * и перерисовывает экран, если тему сменили, пока он был открыт.
 */
abstract class BaseActivity : AppCompatActivity() {

    private var themeVersion = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.apply(this)
        themeVersion = ThemeManager.version()
        super.onCreate(savedInstanceState)
        ThemeManager.applySystemBars(this)
    }

    override fun onResume() {
        super.onResume()
        // Тему поменяли в настройках — пересоздаём экран с новыми цветами
        if (themeVersion != ThemeManager.version()) recreate()
    }

    /**
     * Код для главного потока после фоновой работы. Выполняется, только если экран
     * ещё открыт: пока шёл запрос, пользователь мог его закрыть.
     */
    protected fun onUi(block: () -> Unit) {
        AppExecutors.main { if (!isFinishing && !isDestroyed) block() }
    }

    /** Текст ошибки Steam: 401/403 — [forbidden] (ключ или скрытый профиль), иначе «нет сети». */
    protected fun apiErrorText(e: ApiException, forbidden: Int): String =
        getString(if (e.code == 401 || e.code == 403) forbidden else R.string.err_network)

    /** Показывает сообщение в текстовом поле экрана. */
    protected fun TextView.showText(text: String) {
        this.text = text
        visibility = View.VISIBLE
    }
}

// ==================== ThemeEditorActivity ====================

/**
 * Экран 7. Редактор своей темы: название, фон и основной цвет.
 * Превью сверху сразу показывает, как будет выглядеть приложение.
 * Открывается для новой темы или для изменения своей (EXTRA_THEME_ID).
 */
class ThemeEditorActivity : BaseActivity() {

    private lateinit var previewContainer: FrameLayout
    private lateinit var bgRow: LinearLayout
    private lateinit var accentGrid: LinearLayout
    private lateinit var nameInput: EditText
    private var editingId: String? = null   // null — новая тема
    private var bg = 0
    private var accent = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_theme_editor)

        previewContainer = findViewById(R.id.previewContainer)
        bgRow = findViewById(R.id.bgRow)
        accentGrid = findViewById(R.id.accentGrid)
        nameInput = findViewById(R.id.name)
        findViewById<View>(R.id.back).setOnClickListener { finish() }

        // Начальные значения: редактируемая тема или текущая (удобно взять её за основу)
        editingId = intent.getStringExtra(EXTRA_THEME_ID)
        val editing = editingId?.let { ThemeManager.find(this, it) }?.takeIf { it.custom }
        if (editing == null) {
            editingId = null
            val current = ThemeManager.current(this)
            bg = current.bg
            accent = current.accent
        } else {
            bg = editing.bg
            accent = editing.accent
            nameInput.setText(editing.name)
        }
        if (savedInstanceState != null) {
            bg = savedInstanceState.getInt("bg", bg)
            accent = savedInstanceState.getInt("accent", accent)
        }

        findViewById<TextView>(R.id.title)
            .setText(if (editingId == null) R.string.theme_new else R.string.theme_edit)
        findViewById<View>(R.id.save).setOnClickListener { save() }
        val delete = findViewById<View>(R.id.delete)
        delete.visibility = if (editingId == null) View.GONE else View.VISIBLE
        if (editing != null) {
            delete.setOnClickListener { confirmDelete(this, editing) { finish() } }
        }

        refresh()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("bg", bg)
        outState.putInt("accent", accent)
    }

    /** Перерисовывает превью и отметки выбранных образцов. */
    private fun refresh() {
        // Превью надувается с Context выбранной темы — так оно берёт её цвета
        val themed = ThemeManager.wrap(this, bg, accent)
        previewContainer.removeAllViews()
        val preview = LayoutInflater.from(themed)
            .inflate(R.layout.view_theme_preview, previewContainer, false)
        Rarity.bind(preview.findViewById(R.id.previewBadge), 3.2, true)
        previewContainer.addView(preview)

        // Фоны
        bgRow.removeAllViews()
        for (i in ThemeManager.BG_SAMPLES.indices) {
            val column = LinearLayout(this)
            column.orientation = LinearLayout.VERTICAL
            column.gravity = Gravity.CENTER_HORIZONTAL
            column.addView(swatch(ThemeManager.BG_SAMPLES[i][0], true, i == bg))
            val label = TextView(this)
            label.setText(ThemeManager.BG_NAMES[i])
            label.textSize = 12f
            label.gravity = Gravity.CENTER
            label.setTextColor(Ui.color(this, if (i == bg) R.attr.appText else R.attr.appTextSecondary))
            column.addView(label)
            column.setOnClickListener {
                bg = i
                refresh()
            }
            bgRow.addView(column, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }

        // Основные цвета: строки по ACCENTS_PER_ROW кружков
        accentGrid.removeAllViews()
        var row: LinearLayout? = null
        for (i in 0 until ThemeManager.accentCount()) {
            if (i % ACCENTS_PER_ROW == 0) {
                row = LinearLayout(this)
                row.orientation = LinearLayout.HORIZONTAL
                accentGrid.addView(row)
            }
            val cell = FrameLayout(this)
            val sw = swatch(ThemeManager.ACCENT_SAMPLES[i], false, i == accent)
            sw.setOnClickListener {
                accent = i
                refresh()
            }
            val size = Ui.dp(this, 46f)
            cell.addView(sw, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
            val params = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            params.bottomMargin = Ui.dp(this, 6f)
            row!!.addView(cell, params)
        }
    }

    /** Кружок цвета; выбранный обведён кольцом. Фоны — с тонкой рамкой, чтобы чёрный был виден. */
    private fun swatch(color: Int, outlined: Boolean, selected: Boolean): View {
        val frame = FrameLayout(this)
        val size = Ui.dp(this, 46f)
        frame.layoutParams = LinearLayout.LayoutParams(size, size)
        frame.minimumWidth = size
        frame.minimumHeight = size

        if (selected) {
            val ring = View(this)
            val ringShape = GradientDrawable()
            ringShape.shape = GradientDrawable.OVAL
            ringShape.setStroke(Ui.dp(this, 2f), Ui.color(this, R.attr.appText))
            ring.background = ringShape
            frame.addView(ring, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
        }

        val dot = View(this)
        val shape = GradientDrawable()
        shape.shape = GradientDrawable.OVAL
        shape.setColor(color)
        if (outlined) shape.setStroke(Ui.dp(this, 1f), Ui.color(this, R.attr.appStroke))
        dot.background = shape
        val inner = Ui.dp(this, 34f)
        frame.addView(dot, FrameLayout.LayoutParams(inner, inner, Gravity.CENTER))

        frame.foreground = ContextCompat.getDrawable(this, android.R.drawable.list_selector_background)
        return frame
    }

    private fun save() {
        val name = nameInput.text.toString().trim().ifEmpty { getString(R.string.theme_default_name) }
        val id = ThemeManager.saveCustom(this, editingId, name, bg, accent)
        ThemeManager.select(this, id)
        finish()
    }

    companion object {
        const val EXTRA_THEME_ID = "themeId"
        private const val ACCENTS_PER_ROW = 6

        /** Подтверждение удаления своей темы (вызывается и из настроек). */
        fun confirmDelete(activity: Activity, theme: ThemeManager.AppTheme, afterDelete: Runnable) {
            MaterialAlertDialogBuilder(activity)
                .setTitle(activity.getString(R.string.theme_delete_title, theme.name))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.theme_actions_delete) { _, _ ->
                    ThemeManager.deleteCustom(activity, theme.id)
                    afterDelete.run()
                }
                .show()
        }
    }
}
