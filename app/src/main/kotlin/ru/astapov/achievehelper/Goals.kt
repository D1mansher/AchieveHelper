package ru.astapov.achievehelper

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

// Цели плана: класс приложения, проверка целей, фоновая задача, уведомления и звук.

// ==================== App ====================

/** Класс приложения: запускает слежение за целями плана и фоновую проверку с уведомлениями. */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        GoalWatcher.init(this)
        GoalNotifier.createChannel(this)
        GoalCheckJob.schedule(this)
    }
}

// ==================== GoalWatcher ====================

/**
 * Следит за целями плана, пока приложение открыто на экране.
 * Раз в 10 секунд спрашивает Steam, какие достижения из плана уже получены.
 * Если цель выполнена — играет звук, показывает сообщение и уведомление
 * и сообщает открытому экрану плана.
 * Когда приложение свёрнуто, цели проверяет фоновая задача [GoalCheckJob].
 */
object GoalWatcher {

    /** Экран, которому нужно знать о новых выполненных целях (план). */
    fun interface Listener {
        fun onGoalsUnlocked(unlocked: List<Achievement>)
    }

    /**
     * Раз в 10 секунд, пока приложение на экране. Сам Steam отдаёт новые ачивки
     * с задержкой до нескольких минут, частая проверка лишь быстрее это замечает.
     */
    private const val INTERVAL_MS = 10_000L
    private const val FIRST_DELAY_MS = 3_000L

    private val HANDLER = Handler(Looper.getMainLooper())
    private val LISTENERS = LinkedHashSet<Listener>()
    private var app: Context? = null
    private var startedActivities = 0
    private val checking = AtomicBoolean(false)

    private val TICK: Runnable = object : Runnable {
        override fun run() {
            checkNow()
            HANDLER.postDelayed(this, INTERVAL_MS)
        }
    }

    /** Вызывается один раз из App: считаем видимые экраны приложения. */
    fun init(application: Application) {
        app = application.applicationContext
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                if (startedActivities++ == 0) {
                    HANDLER.removeCallbacks(TICK)
                    HANDLER.postDelayed(TICK, FIRST_DELAY_MS)
                }
            }

            override fun onActivityStopped(activity: Activity) {
                if (--startedActivities == 0) HANDLER.removeCallbacks(TICK)
            }

            override fun onActivityCreated(activity: Activity, state: Bundle?) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
    }

    fun addListener(listener: Listener) {
        LISTENERS.add(listener)
    }

    fun removeListener(listener: Listener) {
        LISTENERS.remove(listener)
    }

    /** Открыт ли сейчас на экране хоть один экран приложения. */
    fun isAppVisible(): Boolean = startedActivities > 0

    /** Проверка прямо сейчас (по таймеру и при открытии плана). */
    fun checkNow() {
        val app = app ?: return
        if (checking.get()) return
        AppExecutors.io {
            val unlocked = checkBlocking(app)
            AppExecutors.main {
                if (unlocked.isNotEmpty()) announce(app, unlocked)
            }
        }
    }

    /**
     * Спрашивает Steam про невыполненные цели и отмечает полученные.
     * Возвращает цели, которые выполнены только что (каждая — один раз).
     * Используется и открытым приложением, и фоновой проверкой [GoalCheckJob].
     * Блокирующий: вызывать из фонового потока.
     */
    fun checkBlocking(c: Context): List<Achievement> {
        val app = c.applicationContext
        if (!Prefs.isLoggedIn(app)) return emptyList()
        // Игры, в которых есть невыполненные цели
        val byGame = Prefs.getGoals(app).filter { !it.achieved }.groupBy { it.appId }
        if (byGame.isEmpty()) return emptyList()
        // Одна проверка за раз: таймер и фоновая задача не должны идти одновременно
        if (!checking.compareAndSet(false, true)) return emptyList()

        val steamId = Prefs.getSteamId(app)
        val unlocked = ArrayList<Achievement>()
        try {
            for ((appId, goals) in byGame) {
                val got = try {
                    SteamApi.getUnlocked(steamId, appId)
                } catch (e: ApiException) {
                    continue   // нет сети — попробуем в следующий раз
                }
                val fresh = goals.mapNotNull { g ->
                    val time = got[g.apiName] ?: return@mapNotNull null
                    g.copy().apply {
                        achieved = true
                        unlockTime = time
                    }
                }
                if (fresh.isEmpty()) continue
                unlocked.addAll(Prefs.syncGoals(app, fresh))
                updateCaches(app, appId, got)
            }
        } finally {
            checking.set(false)
        }
        return unlocked
    }

    /** Обновляет прогресс игры и кэш достижений, чтобы остальные экраны не отставали. */
    private fun updateCaches(app: Context, appId: Int, got: Map<String, Long>) {
        val total = got[""]
        if (total != null) Prefs.putProgress(app, appId, got.size - 1, total.toInt())
        // total == null: первый метод Steam не ответил, общее число неизвестно — прогресс не трогаем
        val cached = Prefs.loadAchievements(app, appId) ?: return
        for (a in cached) {
            val time = got[a.apiName]
            if (time != null) {
                a.achieved = true
                a.unlockTime = time
            }
        }
        Prefs.saveAchievements(app, appId, cached)
    }

    /** Звук + сообщение + обновление открытого плана. Вызывать из главного потока. */
    fun announce(c: Context, unlocked: List<Achievement>) {
        if (unlocked.isEmpty()) return
        val context = c.applicationContext
        SoundManager.playUnlock(context)   // звук выбирается в настройках
        val text = if (unlocked.size == 1) {
            context.getString(R.string.goal_unlocked_one, unlocked[0].title)
        } else {
            context.getString(R.string.goal_unlocked_many, unlocked.size)
        }
        Toast.makeText(context, text, Toast.LENGTH_LONG).show()
        // Уведомление остаётся в шторке; без звука — звук уже сыграли выше
        GoalNotifier.show(context, unlocked, silent = true)
        for (l in ArrayList(LISTENERS)) l.onGoalsUnlocked(unlocked)
    }
}

// ==================== GoalCheckJob ====================

/**
 * Фоновая проверка целей плана, когда приложение закрыто.
 * Android запускает её примерно раз в 15 минут (чаще система не разрешает)
 * и только при наличии интернета. Полученная цель — уведомление со звуком.
 */
class GoalCheckJob : JobService() {

    override fun onStartJob(params: JobParameters): Boolean {
        // Приложение открыто — цели и так проверяются каждые 10 секунд
        if (GoalWatcher.isAppVisible()) return false
        AppExecutors.io {
            val unlocked = GoalWatcher.checkBlocking(this)
            GoalNotifier.showBlocking(this, unlocked, silent = false)
            jobFinished(params, false)
        }
        return true   // работа идёт в фоновом потоке
    }

    override fun onStopJob(params: JobParameters): Boolean = true   // прервали — повторить позже

    companion object {
        private const val JOB_ID = 1001
        private const val INTERVAL_MS = 15 * 60 * 1000L

        /** Ставит периодическую проверку (один раз; повторный вызов ничего не меняет). */
        fun schedule(c: Context) {
            val scheduler = c.getSystemService(JobScheduler::class.java)
            if (scheduler.getPendingJob(JOB_ID) != null) return
            val job = JobInfo.Builder(JOB_ID, ComponentName(c, GoalCheckJob::class.java))
                .setPeriodic(INTERVAL_MS)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)   // переживает перезагрузку телефона
                .build()
            try {
                scheduler.schedule(job)
            } catch (e: RuntimeException) {
                // Система отказала — приложение работает и без фоновой проверки
            }
        }
    }
}

// ==================== GoalNotifier ====================

/**
 * Уведомление «Цель выполнена» в шторке телефона.
 * Нажатие на уведомление открывает план добивания.
 */
object GoalNotifier {

    private const val CHANNEL_ID = "goals"

    /** Канал уведомлений (Android 8+). Создаётся один раз при запуске приложения. */
    fun createChannel(c: Context) {
        val channel = NotificationChannel(
            CHANNEL_ID,
            c.getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_HIGH,   // всплывает сверху экрана, как SMS
        )
        channel.description = c.getString(R.string.notif_channel_desc)
        c.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    /** Можно ли показывать уведомления: на Android 13+ нужно разрешение пользователя. */
    fun canNotify(c: Context): Boolean {
        if (!NotificationManagerCompat.from(c).areNotificationsEnabled()) return false
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    /** Показывает уведомление из главного потока: иконка ачивки грузится в фоне. */
    fun show(c: Context, unlocked: List<Achievement>, silent: Boolean) {
        if (unlocked.isEmpty()) return
        val app = c.applicationContext
        AppExecutors.io { showBlocking(app, unlocked, silent) }
    }

    /**
     * Показывает уведомления о выполненных целях: по одному на каждую.
     * [silent] — без звука (когда приложение открыто, звук уже играет само приложение).
     * Блокирующий (скачивает иконку): вызывать из фонового потока.
     */
    fun showBlocking(c: Context, unlocked: List<Achievement>, silent: Boolean) {
        if (unlocked.isEmpty() || !canNotify(c)) return

        // Нажатие открывает план
        val intent = Intent(c, PlanActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        val open = PendingIntent.getActivity(
            c, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val manager = NotificationManagerCompat.from(c)
        for (a in unlocked) {
            val builder = NotificationCompat.Builder(c, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(c.getString(R.string.notif_title, a.title))
                .setContentText(a.gameName)
                .setStyle(NotificationCompat.BigTextStyle().bigText(
                    // У скрытых достижений описания нет — тогда только название игры
                    if (a.description.isBlank()) a.gameName
                    else c.getString(R.string.notif_text, a.gameName, a.description)))
                .setColor(ContextCompat.getColor(c, R.color.notif_accent))
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(open)
                .setAutoCancel(true)
                .setSilent(silent)
            // Иконка самой ачивки справа, если удалось скачать
            ImageLoader.download(a.iconUrl)?.let { builder.setLargeIcon(it) }
            try {
                // Одно уведомление на достижение: id — от его ключа
                manager.notify(a.key().hashCode(), builder.build())
            } catch (e: SecurityException) {
                return   // разрешение отозвали прямо сейчас
            }
        }
    }
}

// ==================== SoundManager ====================

/**
 * Звук при получении достижения из плана. Варианты:
 * встроенный звук приложения, системный звук телефона (уведомления, СМС),
 * свой аудиофайл с телефона или без звука.
 */
object SoundManager {

    const val TYPE_BUILTIN = "builtin"
    const val TYPE_SYSTEM = "system"
    const val TYPE_FILE = "file"

    /** Встроенные звуки (res/raw) и их названия. */
    val BUILTIN_SOUNDS = intArrayOf(
        R.raw.achievement_unlock, R.raw.sound_fanfare, R.raw.sound_bell, R.raw.sound_coin
    )

    val BUILTIN_NAMES = intArrayOf(
        R.string.sound_arpeggio, R.string.sound_fanfare, R.string.sound_bell, R.string.sound_coin
    )

    private const val FILE = "achieve_helper_sound"
    private var ringtone: Ringtone? = null   // системный звук, который сейчас играет

    // ---------- Настройки ----------
    fun isEnabled(c: Context): Boolean = sp(c).getBoolean("enabled", true)

    fun setEnabled(c: Context, enabled: Boolean) {
        sp(c).edit().putBoolean("enabled", enabled).apply()
    }

    fun type(c: Context): String = sp(c).getString("type", TYPE_BUILTIN) ?: TYPE_BUILTIN

    /** Встроенный звук по номеру. */
    fun setBuiltin(c: Context, index: Int) {
        sp(c).edit().putString("type", TYPE_BUILTIN).putInt("builtin", index).apply()
    }

    fun builtinIndex(c: Context): Int {
        val i = sp(c).getInt("builtin", 0)
        return if (i < 0 || i >= BUILTIN_SOUNDS.size) 0 else i
    }

    /** Системный звук или свой файл: ссылка и название для показа. */
    fun setUri(c: Context, type: String, uri: Uri, name: String) {
        sp(c).edit().putString("type", type).putString("uri", uri.toString())
            .putString("name", name).apply()
    }

    /** Название выбранного звука для экрана настроек. */
    fun currentName(c: Context): String {
        if (TYPE_BUILTIN == type(c)) return c.getString(BUILTIN_NAMES[builtinIndex(c)])
        val name = sp(c).getString("name", "") ?: ""
        return name.ifEmpty { c.getString(R.string.sound_unknown) }
    }

    fun currentUri(c: Context): Uri? {
        val uri = sp(c).getString("uri", "") ?: ""
        return if (uri.isEmpty() || TYPE_BUILTIN == type(c)) null else Uri.parse(uri)
    }

    // ---------- Воспроизведение ----------

    /** Звук получения достижения — если звук включён. */
    fun playUnlock(c: Context) {
        if (isEnabled(c)) play(c.applicationContext)
    }

    /** Проиграть выбранный звук (кнопка «Прослушать» тоже вызывает это). */
    fun play(c: Context) {
        val type = type(c)
        val uri = currentUri(c)
        try {
            when {
                TYPE_SYSTEM == type && uri != null -> playSystem(c, uri)
                TYPE_FILE == type && uri != null -> playUri(c, uri)
                else -> playRaw(c, BUILTIN_SOUNDS[builtinIndex(c)])
            }
        } catch (e: RuntimeException) {
            // Файл удалили или звук недоступен — играем встроенный, чтобы не было тишины
            playRaw(c, BUILTIN_SOUNDS[0])
        }
    }

    /** Проиграть встроенный звук по номеру — для предпрослушивания в списке. */
    fun preview(c: Context, index: Int) {
        playRaw(c, BUILTIN_SOUNDS[index])
    }

    private fun attributes(): AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    private fun playRaw(c: Context, resId: Int) {
        val player = MediaPlayer.create(c, resId, attributes(), AudioManager.AUDIO_SESSION_ID_GENERATE)
            ?: return
        player.setOnCompletionListener { it.release() }
        player.start()
    }

    /** Свой файл: доступ к нему сохранён при выборе (takePersistableUriPermission). */
    private fun playUri(c: Context, uri: Uri) {
        val player = MediaPlayer()
        player.setAudioAttributes(attributes())
        try {
            player.setDataSource(c, uri)
        } catch (e: IOException) {
            player.release()
            throw IllegalStateException(e)
        } catch (e: SecurityException) {
            player.release()
            throw IllegalStateException(e)
        }
        player.setOnPreparedListener { it.start() }
        player.setOnCompletionListener { it.release() }
        player.setOnErrorListener { mp, _, _ ->
            mp.release()
            true
        }
        player.prepareAsync()
    }

    /** Системный звук играет сама система — разрешения на файлы не нужны. */
    private fun playSystem(c: Context, uri: Uri) {
        ringtone?.stop()
        val r = RingtoneManager.getRingtone(c, uri) ?: throw IllegalStateException("no ringtone")
        ringtone = r
        r.audioAttributes = attributes()
        r.play()
    }

    // ---------- Названия ----------
    fun systemName(c: Context, uri: Uri): String {
        val r = RingtoneManager.getRingtone(c, uri)
        return r?.getTitle(c) ?: c.getString(R.string.sound_unknown)
    }

    fun fileName(c: Context, uri: Uri): String {
        try {
            c.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val name: String? = cursor.getString(0)
                        if (name != null) return name
                    }
                }
        } catch (ignored: RuntimeException) {
        }
        return c.getString(R.string.sound_unknown)
    }

    private fun sp(c: Context): SharedPreferences =
        c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
