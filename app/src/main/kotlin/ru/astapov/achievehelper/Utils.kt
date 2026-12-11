package ru.astapov.achievehelper

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.util.TypedValue
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.google.android.material.bottomnavigation.BottomNavigationView
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.roundToInt

// Помощники интерфейса: цвета, редкость, картинки, потоки, ссылки, нижнее меню.

// ==================== Ui ====================

/** Мелкие помощники интерфейса: цвета текущей темы. */
object Ui {

    /** Цвет из текущей темы по атрибуту, например R.attr.appAccent. */
    fun color(c: Context, attr: Int): Int {
        val value = TypedValue()
        if (!c.theme.resolveAttribute(attr, value, true)) return 0xFF888888.toInt()
        if (value.resourceId != 0 && value.type < TypedValue.TYPE_FIRST_COLOR_INT) {
            return ContextCompat.getColor(c, value.resourceId)
        }
        return value.data
    }

    /** Тот же цвет, но полупрозрачный (alpha 0–255) — для фона бейджей. */
    fun faded(color: Int, alpha: Int): Int = ColorUtils.setAlphaComponent(color, alpha)

    fun dp(c: Context, dp: Float): Int = (dp * c.resources.displayMetrics.density).roundToInt()
}

// ==================== Rarity ====================

/** Бейдж редкости достижения: зелёный — лёгкое, оранжевый — среднее, красный — редкое. */
object Rarity {
    /** Порог, ниже которого достижение считается редким (процент игроков). */
    const val RARE = 5.0
    private const val EASY = 20.0

    /** Порог «легендарных» достижений — меньше 1% игроков. */
    const val LEGENDARY = 1.0

    /** withLabel = true — «Редкое 3%», false — просто «3%». */
    fun bind(badge: TextView, percent: Double, withLabel: Boolean) {
        if (percent < 0) {
            badge.visibility = View.GONE
            return
        }
        badge.visibility = View.VISIBLE
        val c = badge.context
        val (label, colorAttr) = when {
            percent >= EASY -> R.string.diff_easy to R.attr.appGreen
            percent >= RARE -> R.string.diff_medium to R.attr.appOrange
            else -> R.string.diff_rare to R.attr.appRed
        }
        val value = format(percent) + "%"
        badge.text = if (withLabel) c.getString(label) + " " + value else value
        // Цвет текста из темы, фон — тот же цвет, но полупрозрачный: читается на любом фоне
        val color = Ui.color(c, colorAttr)
        badge.setTextColor(color)
        badge.backgroundTintList = ColorStateList.valueOf(Ui.faded(color, 0x33))
    }

    /**
     * Уровень редкости для статистики: 0 — лёгкое, 1 — среднее, 2 — редкое, 3 — легендарное.
     */
    fun tier(percent: Double): Int = when {
        percent >= EASY -> 0
        percent >= RARE -> 1
        percent >= LEGENDARY -> 2
        else -> 3
    }

    /** Цвет уровня редкости (атрибут темы). */
    fun tierColor(tier: Int): Int = when (tier) {
        0 -> R.attr.appGreen
        1 -> R.attr.appOrange
        2 -> R.attr.appRed
        else -> R.attr.appPurple
    }

    fun format(percent: Double): String =
        String.format(Locale.US, if (percent >= 10) "%.0f" else "%.1f", percent)
}

// ==================== ImageLoader ====================

/** Простая загрузка картинок по ссылке с кэшем в памяти. */
object ImageLoader {
    private val CACHE = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 8).toInt()) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun load(url: String?, view: ImageView) {
        view.tag = url
        if (url.isNullOrEmpty()) {
            view.setImageResource(R.drawable.placeholder)
            return
        }
        val cached = CACHE.get(url)
        if (cached != null) {
            view.setImageBitmap(cached)
            return
        }
        view.setImageResource(R.drawable.placeholder)
        AppExecutors.io {
            val bitmap = download(url) ?: return@io
            CACHE.put(url, bitmap)
            AppExecutors.main {
                // view мог быть переиспользован списком под другую картинку
                if (url == view.tag) view.setImageBitmap(bitmap)
            }
        }
    }

    /** Скачивает картинку без кэша (для уведомлений). Блокирующий: только из фонового потока. */
    fun download(url: String): Bitmap? = if (url.isEmpty()) null else try {
        val response = Http.request(url)
        if (response.ok) BitmapFactory.decodeByteArray(response.bytes, 0, response.bytes.size) else null
    } catch (e: Exception) {
        null
    }
}

// ==================== AppExecutors ====================

/** Фоновые потоки для сети и переход обратно в главный поток. */
object AppExecutors {
    private val IO: ExecutorService = Executors.newFixedThreadPool(4)
    private val MAIN = Handler(Looper.getMainLooper())

    fun io(task: Runnable) {
        IO.execute(task)
    }

    fun main(task: Runnable) {
        MAIN.post(task)
    }
}

// ==================== Links ====================

/** Ссылки «Как получить»: гайды Steam и видео. */
object Links {

    fun guides(c: Context, a: Achievement) {
        open(c, "https://steamcommunity.com/app/${a.appId}/guides/?searchText=" + Uri.encode(a.title))
    }

    fun video(c: Context, a: Achievement) {
        open(c, "https://www.youtube.com/results?search_query=" +
                Uri.encode("${a.gameName} ${a.title} достижение"))
    }

    private fun open(c: Context, url: String) {
        try {
            c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(c, R.string.no_browser, Toast.LENGTH_SHORT).show()
        }
    }
}

// ==================== Nav ====================

/**
 * Нижнее меню: Библиотека, План, Статистика, Настройки.
 * Библиотека всегда лежит в основании стека, остальные экраны открываются поверх неё.
 */
object Nav {

    fun setup(activity: Activity, nav: BottomNavigationView, currentId: Int) {
        nav.selectedItemId = currentId
        nav.setOnItemSelectedListener { item ->
            val id = item.itemId
            if (id == currentId) return@setOnItemSelectedListener true

            when (id) {
                R.id.nav_plan -> activity.startActivity(Intent(activity, PlanActivity::class.java))
                R.id.nav_stats -> activity.startActivity(Intent(activity, StatsActivity::class.java))
                R.id.nav_settings -> activity.startActivity(Intent(activity, SettingsActivity::class.java))
            }
            // Уходя с вкладки (кроме Библиотеки), закрываем экран: под ним остаётся Библиотека
            if (currentId != R.id.nav_library) activity.finish()
            @Suppress("DEPRECATION")
            activity.overridePendingTransition(0, 0)
            true
        }
    }
}
