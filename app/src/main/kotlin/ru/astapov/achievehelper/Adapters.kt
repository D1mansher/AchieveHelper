package ru.astapov.achievehelper

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Paint
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.widget.Button
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.card.MaterialCardView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Адаптеры списков: игры библиотеки и достижения.

// ==================== GameAdapter ====================

/** Список игр в библиотеке с поиском и фильтром «Все / В процессе / 100%». */
class GameAdapter(private val listener: OnGameClick) : RecyclerView.Adapter<GameAdapter.Holder>() {

    fun interface OnGameClick {
        fun onClick(game: Game)
    }

    private val all = ArrayList<Game>()
    private val shown = ArrayList<Game>()
    private var progress: MutableMap<Int, IntArray> = HashMap()
    private var filter = FILTER_ALL
    private var query = ""

    fun setGames(games: List<Game>) {
        all.clear()
        all.addAll(games)
        apply()
    }

    fun setProgress(progress: MutableMap<Int, IntArray>) {
        this.progress = progress
        apply()
    }

    /** Прогресс одной игры догрузился в фоне. */
    fun updateProgress(appId: Int, value: IntArray) {
        progress[appId] = value
        apply()
    }

    fun setFilter(filter: Int) {
        this.filter = filter
        apply()
    }

    /** Поиск по названию игры. */
    fun setQuery(text: String) {
        query = text.trim().lowercase(Locale.ROOT)
        apply()
    }

    fun isEmpty(): Boolean = shown.isEmpty()

    @SuppressLint("NotifyDataSetChanged")
    private fun apply() {
        shown.clear()
        for (g in all) {
            if (query.isNotEmpty() && !g.name.lowercase(Locale.ROOT).contains(query)) continue
            val p = progress[g.appId]
            val hasAchievements = p != null && p[1] > 0
            val complete = hasAchievements && p!![0] == p[1]
            val inProgress = hasAchievements && p!![0] > 0 && p[0] < p[1]
            if (filter == FILTER_ALL ||
                (filter == FILTER_IN_PROGRESS && inProgress) ||
                (filter == FILTER_COMPLETE && complete)
            ) {
                shown.add(g)
            }
        }
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_game, parent, false)
        return Holder(view)
    }

    override fun onBindViewHolder(h: Holder, position: Int) {
        val g = shown[position]
        val c = h.itemView.context
        h.name.text = g.name
        ImageLoader.load(g.iconUrl(), h.icon)

        val p = progress[g.appId]
        when {
            p == null -> {
                h.count.setText(R.string.progress_unknown)
                h.percent.text = ""
                h.progressBar.progress = 0
            }
            p[1] == 0 -> {
                h.count.setText(R.string.no_achievements)
                h.percent.text = ""
                h.progressBar.progress = 0
            }
            else -> {
                val percent = p[0] * 100 / p[1]
                h.count.text = c.getString(R.string.count_fmt, p[0], p[1])
                h.percent.text = c.getString(R.string.percent_fmt, percent)
                h.progressBar.progress = percent
            }
        }
        h.itemView.setOnClickListener { listener.onClick(g) }
    }

    override fun getItemCount(): Int = shown.size

    class Holder(v: View) : RecyclerView.ViewHolder(v) {
        val icon: ImageView = v.findViewById(R.id.icon)
        val name: TextView = v.findViewById(R.id.name)
        val count: TextView = v.findViewById(R.id.count)
        val percent: TextView = v.findViewById(R.id.percent)
        val progressBar: ProgressBar = v.findViewById(R.id.progressBar)
    }

    companion object {
        const val FILTER_ALL = 0
        const val FILTER_IN_PROGRESS = 1
        const val FILTER_COMPLETE = 2
    }
}

// ==================== AchievementAdapter ====================

/**
 * Список достижений. Используется на экране игры и в плане добивания.
 * Нажатие на достижение раскрывает его: описание, совет нейросети, ссылки
 * и кнопку «Добавить в план».
 * Строка списка — либо достижение (Achievement), либо заголовок группы (GroupHeader).
 */
@SuppressLint("NotifyDataSetChanged")
class AchievementAdapter(
    private var mode: Int,
    private val listener: OnPlanChanged?,
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    /** Заголовок группы: игра и её прогресс. */
    class GroupHeader(val title: String, val count: String)

    /** Сообщает экрану, что план изменился (цель отмечена или убрана). */
    fun interface OnPlanChanged {
        fun onPlanChanged()
    }

    private val rows = ArrayList<Any>()
    private val dateFormat = SimpleDateFormat("dd.MM.yyyy", Locale.getDefault())
    private val aiLoading = HashSet<String>()     // для каких достижений ждём ответ
    private val justUnlocked = HashSet<String>()  // только что получены — анимация
    private var expandedKey: String? = null       // ключ раскрытого достижения, null — все свёрнуты

    fun setItems(list: List<Achievement>, mode: Int) {
        setRows(ArrayList<Any>(list), mode)
    }

    /** rows — достижения и заголовки групп вперемешку. */
    fun setRows(list: List<Any>, mode: Int) {
        this.mode = mode
        rows.clear()
        rows.addAll(list)
        notifyDataSetChanged()
    }

    /**
     * Цели только что получены в Steam: при следующей отрисовке они проиграют анимацию,
     * а раскрытая карточка такой цели сама свернётся.
     */
    fun markUnlocked(unlocked: Collection<Achievement>) {
        for (a in unlocked) {
            justUnlocked.add(a.key())
            if (a.key() == expandedKey) expandedKey = null
        }
    }

    override fun getItemViewType(position: Int): Int =
        if (rows[position] is GroupHeader) TYPE_HEADER else TYPE_ITEM

    override fun getItemCount(): Int = rows.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        if (viewType == TYPE_HEADER) {
            return HeaderHolder(inflater.inflate(R.layout.item_group_header, parent, false))
        }
        return Holder(inflater.inflate(R.layout.item_achievement, parent, false))
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = rows[position]) {
            is GroupHeader -> {
                val hh = holder as HeaderHolder
                hh.title.text = row.title
                hh.count.text = row.count
            }
            is Achievement -> bindItem(holder as Holder, row)
        }
    }

    private fun bindItem(h: Holder, a: Achievement) {
        val c = h.itemView.context
        val expanded = a.key() == expandedKey
        val goals = mode == MODE_GOALS
        val done = goals && a.achieved
        val focus = goals && !a.achieved && a.focus

        // Сбрасываем следы анимации переиспользованной карточки
        h.card.animate().cancel()
        h.card.scaleX = 1f
        h.card.scaleY = 1f
        h.stateIcon.scaleX = 1f
        h.stateIcon.scaleY = 1f

        // ---------- Свёрнутая часть ----------
        h.title.text = a.title
        // Зачёркнуто только то, что реально получено в Steam
        h.title.paintFlags = if (done) {
            h.title.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
        } else {
            h.title.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
        }
        h.title.alpha = if (done) 0.5f else 1f
        h.icon.alpha = if (done) 0.6f else 1f

        h.status.setTextColor(Ui.color(c, R.attr.appTextSecondary))
        when {
            done -> {
                val date = dateFormat.format(Date(a.unlockTime * 1000L))
                h.status.text = c.getString(R.string.goal_done_fmt, a.gameName, date)
                h.status.setTextColor(Ui.color(c, R.attr.appGreen))
            }
            focus -> {
                h.status.text = c.getString(R.string.goal_focus_fmt, a.gameName)
                h.status.setTextColor(Ui.color(c, R.attr.appAccentText))
            }
            goals -> h.status.text = a.gameName
            a.achieved -> {
                val date = dateFormat.format(Date(a.unlockTime * 1000L))
                h.status.text = c.getString(R.string.status_done, date)
                h.status.setTextColor(Ui.color(c, R.attr.appGreen))
            }
            else -> h.status.setText(R.string.status_locked)
        }

        Rarity.bind(h.badge, a.percent, mode == MODE_GAME)
        ImageLoader.load(a.currentIcon(), h.icon)

        val stroke = when {
            expanded -> R.attr.appAccent
            focus -> R.attr.appFocusStroke
            else -> R.attr.appStroke
        }
        h.card.strokeColor = Ui.color(c, stroke)
        h.card.setCardBackgroundColor(Ui.color(c, if (focus) R.attr.appFocusBg else R.attr.appSurface))

        // Значок состояния цели: кружок → молния («Сейчас делаю») → галочка (получено)
        h.stateIcon.visibility = if (goals) View.VISIBLE else View.GONE
        h.stateIcon.setImageResource(
            when {
                done -> R.drawable.ic_done_circle
                focus -> R.drawable.ic_bolt
                else -> R.drawable.ic_target
            }
        )
        h.stateIcon.isClickable = goals && !done
        h.stateIcon.setOnClickListener(if (goals && !done) View.OnClickListener { toggleFocus(c, a) } else null)

        h.header.setOnClickListener {
            expandedKey = if (a.key() == expandedKey) null else a.key()
            notifyDataSetChanged()
        }

        h.card.tag = a.key()
        if (done && justUnlocked.remove(a.key())) playUnlocked(h, a.key())

        // ---------- Раскрытая часть ----------
        h.details.visibility = if (expanded) View.VISIBLE else View.GONE
        if (!expanded) return

        if (a.description.isEmpty()) {
            h.description.setText(R.string.hidden_desc)
        } else {
            h.description.text = a.description
        }

        // Совет нейросети: сохранённый ответ показываем сразу
        val advice = Prefs.getAdvice(c, a.key())
        val loading = aiLoading.contains(a.key())
        h.aiText.visibility = if (advice != null) View.VISIBLE else View.GONE
        if (advice != null) h.aiText.text = advice
        h.aiProgress.visibility = if (loading) View.VISIBLE else View.GONE
        // Нет совета — «Как получить?»; есть короткий — «Подробнее»; есть подробный — кнопки нет
        val detailed = Prefs.hasDetailedAdvice(c, a.key())
        h.aiButton.visibility = if (loading || detailed) View.GONE else View.VISIBLE
        h.aiButton.setText(if (advice != null) R.string.ai_more else R.string.ai_ask)
        val wantDetailed = advice != null
        h.aiButton.setOnClickListener { askAi(c, a, wantDetailed) }

        h.guides.setOnClickListener { Links.guides(c, a) }
        h.video.setOnClickListener { Links.video(c, a) }

        // «Сейчас делаю» — только для невыполненных целей плана
        h.focusButton.visibility = if (goals && !done) View.VISIBLE else View.GONE
        h.focusButton.setText(if (focus) R.string.focus_off else R.string.focus_on)
        h.focusButton.setOnClickListener { toggleFocus(c, a) }

        // Полученное достижение в план добавить нельзя; из плана его можно только убрать
        val inPlan = Prefs.isGoal(c, a)
        h.planButton.visibility = if (inPlan || !a.achieved) View.VISIBLE else View.GONE
        h.planButton.setText(if (inPlan) R.string.remove_plan else R.string.add_plan)
        h.planButton.setOnClickListener {
            if (Prefs.isGoal(c, a)) {
                Prefs.removeGoal(c, a)
            } else {
                Prefs.addGoal(c, a)
            }
            notifyDataSetChanged()
            listener?.onPlanChanged()
        }
    }

    private fun toggleFocus(c: Context, a: Achievement) {
        a.focus = !a.focus
        Prefs.updateGoal(c, a)
        listener?.onPlanChanged()
        notifyDataSetChanged()
    }

    /** Анимация выполненной цели: карточка вспыхивает зелёным, галочка «выпрыгивает». */
    private fun playUnlocked(h: Holder, key: String) {
        val c = h.itemView.context
        h.card.strokeColor = Ui.color(c, R.attr.appGreen)

        val iconX = ObjectAnimator.ofFloat(h.stateIcon, View.SCALE_X, 0f, 1f)
        val iconY = ObjectAnimator.ofFloat(h.stateIcon, View.SCALE_Y, 0f, 1f)
        iconX.interpolator = OvershootInterpolator(3f)
        iconY.interpolator = OvershootInterpolator(3f)
        val cardX = ObjectAnimator.ofFloat(h.card, View.SCALE_X, 1f, 1.04f, 1f)
        val cardY = ObjectAnimator.ofFloat(h.card, View.SCALE_Y, 1f, 1.04f, 1f)
        val fade = ObjectAnimator.ofFloat(h.title, View.ALPHA, 1f, 0.5f)

        AnimatorSet().apply {
            playTogether(iconX, iconY, cardX, cardY, fade)
            duration = 600
            start()
        }
        // Через пару секунд зелёная рамка гаснет
        h.card.postDelayed({
            // Карточка могла уже показывать другое достижение
            if (key == h.card.tag && key != expandedKey) {
                h.card.strokeColor = Ui.color(c, R.attr.appStroke)
            }
        }, 2500)
    }

    /** Запрос к нейросети в фоне; ответ сохраняется, чтобы не спрашивать повторно. */
    private fun askAi(c: Context, a: Achievement, detailed: Boolean) {
        val app = c.applicationContext
        aiLoading.add(a.key())
        notifyDataSetChanged()
        AppExecutors.io {
            var error = NO_ERROR
            try {
                Prefs.saveAdvice(app, a.key(), AiApi.ask(a, detailed), detailed)
            } catch (e: ApiException) {
                error = e.code
            }
            val errorCode = error
            AppExecutors.main {
                aiLoading.remove(a.key())
                if (errorCode != NO_ERROR) {
                    Toast.makeText(app, aiErrorText(app, errorCode), Toast.LENGTH_LONG).show()
                }
                notifyDataSetChanged()
            }
        }
    }

    class HeaderHolder(v: View) : RecyclerView.ViewHolder(v) {
        val title: TextView = v.findViewById(R.id.title)
        val count: TextView = v.findViewById(R.id.count)
    }

    class Holder(v: View) : RecyclerView.ViewHolder(v) {
        val card: MaterialCardView = v.findViewById(R.id.card)
        val header: View = v.findViewById(R.id.header)
        val details: View = v.findViewById(R.id.details)
        val stateIcon: ImageView = v.findViewById(R.id.stateIcon)
        val icon: ImageView = v.findViewById(R.id.icon)
        val title: TextView = v.findViewById(R.id.title)
        val status: TextView = v.findViewById(R.id.status)
        val badge: TextView = v.findViewById(R.id.badge)
        val description: TextView = v.findViewById(R.id.description)
        val aiText: TextView = v.findViewById(R.id.aiText)
        val aiProgress: ProgressBar = v.findViewById(R.id.aiProgress)
        val aiButton: Button = v.findViewById(R.id.aiButton)
        val guides: Button = v.findViewById(R.id.guides)
        val video: Button = v.findViewById(R.id.video)
        val focusButton: Button = v.findViewById(R.id.focusButton)
        val planButton: Button = v.findViewById(R.id.planButton)
    }

    companion object {
        /** Экран игры: под названием статус «Получено / Не получено». */
        const val MODE_GAME = 0

        /** План, «Мои цели»: отметка «Сейчас делаю», выполненные зачёркнуты. */
        const val MODE_GOALS = 1

        /** План, «Что первым»: достижения сгруппированы по играм. */
        const val MODE_FIRST = 2

        private const val TYPE_ITEM = 0
        private const val TYPE_HEADER = 1
        private const val NO_ERROR = Int.MIN_VALUE   // запрос к нейросети прошёл успешно

        private fun aiErrorText(c: Context, code: Int): String = when (code) {
            401 -> c.getString(R.string.ai_error_key)
            402, 403 -> c.getString(R.string.ai_error_credits)
            429 -> c.getString(R.string.ai_error_limit)
            else -> c.getString(R.string.ai_error, code)
        }
    }
}
