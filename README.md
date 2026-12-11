# AchieveHelper

Android-приложение, которое помогает добивать достижения Steam: показывает прогресс по библиотеке,
находит самые простые ачивки, подсказывает, как их получить, и само замечает, когда цель выполнена.

> Индивидуальный проект · Астапов Дмитрий, группа 403ИС-23

![Kotlin](https://img.shields.io/badge/Kotlin-2.2-7F52FF?logo=kotlin&logoColor=white)
![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)
![Steam Web API](https://img.shields.io/badge/Steam-Web%20API-1B2838?logo=steam&logoColor=white)

---

## Содержание

- [Возможности](#возможности)
- [Экраны](#экраны) · [Макеты в Figma](#макеты-в-figma)
- [Технологии](#технологии)
- [Требования](#требования)
- [Установка и запуск](#установка-и-запуск)
- [Настройка ключей API](#настройка-ключей-api)
- [Сборка APK](#сборка-apk)
- [Структура проекта](#структура-проекта)
- [Используемые API](#используемые-api)
- [Автор](#автор)

## Возможности

- **Вход без пароля** — по SteamID64, имени из ссылки профиля или самой ссылке; недавние аккаунты запоминаются.
- **Библиотека с прогрессом** — поиск по названию, фильтры «Все / В процессе / 100%».
- **Редкость достижений** — цветной бейдж по глобальной статистике Steam, фильтр «Редкие».
- **Советы нейросети** — Алиса AI (Yandex AI Studio) ищет способ получить ачивку в интернете
  и руководствах Steam; есть подробный режим и ссылки на гайды и видео.
- **План добивания** — свои цели, отметка «Сейчас делаю», подборка самых простых ачивок по играм.
- **Автоотслеживание целей** — пока приложение открыто, Steam проверяется каждые 10 секунд
  (звук + анимация); в фоне — примерно раз в 15 минут с уведомлением «🏆 Цель выполнена».
- **Статистика** — общие цифры, редкие трофеи, распределение по редкости, сравнение с другом.
- **Оформление** — 7 готовых тем, редактор своих тем, выбор звука получения ачивки.

## Экраны

| # | Экран | Activity | Что делает |
|---|-------|----------|------------|
| 1 | Вход | `LoginActivity` | Ввод SteamID64 / имени / ссылки на профиль. Список недавних аккаунтов: нажатие — вход, крестик — удалить. |
| 2 | Библиотека | `LibraryActivity` | Игры с прогрессом, поиск, фильтры, смена аккаунта. |
| 3 | Достижения игры | `GameActivity` | Фильтры «Все / Не получено / Редкие». Карточка раскрывается: описание, совет Алисы AI, кнопки «Гайды», «Видео», «Добавить в план». |
| 4 | План добивания | `PlanActivity` | «Мои цели» с прогрессом и автоотметкой выполненных, «Что первым» — простые ачивки по играм, «Очистить план». |
| 5 | Статистика | `StatsActivity` | Плитки с числами, карусель редких трофеев, распределение по редкости, недавно полученные, сравнение с другом. |
| 6 | Настройки | `SettingsActivity` | Профиль, тема, звук получения ачивки (4 встроенных, системный или свой файл), очистка кэша. |
| 7 | Редактор темы | `ThemeEditorActivity` | Название, фон (тёмный / чёрный / синий / светлый), один из 12 основных цветов, живое превью. |

Экраны 2, 4, 5 и 6 переключаются нижним меню.

### Макеты в Figma

Все 7 экранов в теме «Классика»: **[открыть в Figma](https://www.figma.com/design/j7rkk3bM846nIh4f130QoQ)**

Ссылки на отдельные экраны:
[1 · Вход](https://www.figma.com/design/j7rkk3bM846nIh4f130QoQ/?node-id=2-105) ·
[2 · Библиотека](https://www.figma.com/design/j7rkk3bM846nIh4f130QoQ/?node-id=2-143) ·
[3 · Достижения игры](https://www.figma.com/design/j7rkk3bM846nIh4f130QoQ/?node-id=4-88) ·
[4 · План добивания](https://www.figma.com/design/j7rkk3bM846nIh4f130QoQ/?node-id=4-159) ·
[5 · Статистика](https://www.figma.com/design/j7rkk3bM846nIh4f130QoQ/?node-id=5-118) ·
[6 · Настройки](https://www.figma.com/design/j7rkk3bM846nIh4f130QoQ/?node-id=5-248) ·
[7 · Редактор темы](https://www.figma.com/design/j7rkk3bM846nIh4f130QoQ/?node-id=5-377)

## Технологии

- **Язык:** Kotlin 2.2, разметка — XML
- **UI:** AndroidX AppCompat, Material Components, RecyclerView
- **Сеть:** `HttpURLConnection` + `org.json` (без сторонних сетевых библиотек)
- **Фон:** `JobScheduler` (`GoalCheckJob`), уведомления через `NotificationChannel`
- **Хранение:** `SharedPreferences` (пользователь, план, кэш достижений, темы)
- **Сборка:** Gradle 8.11.1, Android Gradle Plugin 8.7.3, R8 в release

## Требования

| | Версия |
|---|---|
| Android Studio | Ladybug или новее |
| JDK для Gradle | 17–21 |
| minSdk / targetSdk / compileSdk | 26 (Android 8.0) / 34 / 35 |
| Устройство | эмулятор или телефон с интернетом |

Профиль Steam и раздел «Игры» в настройках приватности должны быть **открытыми** — иначе
Steam Web API не отдаёт библиотеку и достижения.

## Установка и запуск

1. Клонировать репозиторий или распаковать архив.
2. Android Studio → **File → Open** → папка `AchieveHelper`, дождаться Gradle Sync.
3. При необходимости указать JDK: **Settings → Build, Execution, Deployment → Build Tools → Gradle → Gradle JDK**.
4. Запустить конфигурацию `app` на эмуляторе или телефоне.
5. Ввести SteamID64, имя из ссылки (`steamcommunity.com/id/<имя>`) или ссылку на профиль.

## Настройка ключей API

Все ключи находятся в объекте `Config` в [`Models.kt`](app/src/main/kotlin/ru/astapov/achievehelper/Models.kt):

| Константа | Назначение | Где получить |
|-----------|------------|--------------|
| `API_KEY` | Steam Web API | <https://steamcommunity.com/dev/apikey> |
| `YANDEX_API_KEY` | Yandex AI Studio (Алиса AI) | Консоль Yandex Cloud → сервисный аккаунт → API-ключ |
| `YANDEX_FOLDER_ID` | ID каталога Yandex Cloud | Консоль Yandex Cloud |
| `AI_MODEL` | Модель нейросети | по умолчанию `aliceai-llm` |

Сервисному аккаунту Yandex Cloud нужны роли `ai.languageModels.user`, `ai.assistants.editor`
и `search-api.webSearch.user`.

> ⚠️ Ключи зашиты в исходный код, чтобы проект собирался и работал сразу после скачивания.

## Сборка APK

| Вариант | Команда | Результат | Размер |
|---------|---------|-----------|--------|
| Release | `gradlew assembleRelease` | `app/build/outputs/apk/release/` | ~2 МБ |
| Debug | `gradlew assembleDebug` | `app/build/outputs/apk/debug/` | ~6 МБ |

В Android Studio: **Build → Build App Bundle(s) / APK(s) → Build APK(s)**, вариант выбирается в **Build Variants**.

В release включены R8 (`minifyEnabled`, `shrinkResources`); APK подписан отладочным ключом,
поэтому ставится на телефон сразу. Для публикации в магазине нужен свой ключ
(**Build → Generate Signed App Bundle / APK**).

Папки `build`, `app/build`, `.gradle`, `.kotlin` в архив для сдачи можно не включать — они пересоздаются при сборке.

## Структура проекта

```
app/src/main/
├── AndroidManifest.xml
├── kotlin/ru/astapov/achievehelper/
│   ├── Models.kt             # модели данных, Config (ключи API) и Prefs (хранение на телефоне)
│   ├── Network.kt            # Http, SteamApi, SteamGuides, AiApi (Алиса AI)
│   ├── Goals.kt              # App, GoalWatcher, GoalCheckJob, GoalNotifier, SoundManager
│   ├── Themes.kt             # ThemeManager, BaseActivity, ThemeEditorActivity
│   ├── Utils.kt              # Ui, Rarity, ImageLoader, AppExecutors, Links, Nav
│   ├── Adapters.kt           # GameAdapter, AchievementAdapter
│   ├── Screens.kt            # LoginActivity, LibraryActivity, GameActivity, PlanActivity
│   └── StatsSettings.kt      # StatsActivity, SettingsActivity
└── res/
    ├── layout/               # разметка экранов и элементов списков
    ├── values/               # строки, цвета, attrs.xml, theme_overlays.xml
    ├── drawable/             # векторные иконки и фоны
    └── raw/                  # звуки получения ачивки
```

Цвета интерфейса задаются атрибутами `?attr/app…` (`attrs.xml`); тема — это сочетание
фона `Bg.*` и основного цвета `Accent.*` из `theme_overlays.xml`.

## Используемые API

**Steam Web API** (`api.steampowered.com`):

- `ISteamUser/ResolveVanityURL` — имя из ссылки → SteamID64
- `ISteamUser/GetPlayerSummaries`, `ISteamUser/GetFriendList` — профиль и друзья
- `IPlayerService/GetOwnedGames` — библиотека игр
- `ISteamUserStats/GetSchemaForGame`, `GetPlayerAchievements`, `GetUserStatsForGame` — достижения
- `ISteamUserStats/GetGlobalAchievementPercentagesForApp` — редкость

**Yandex AI Studio** — Responses API (`ai.api.cloud.yandex.net/v1/responses`) с инструментом `web_search`.

**Steam Community** — чтение страниц руководств для поиска способа получения ачивки.

### Разрешения

| Разрешение | Зачем |
|------------|-------|
| `INTERNET` | запросы к Steam и Yandex AI Studio |
| `ACCESS_NETWORK_STATE` | фоновая проверка только при наличии сети |
| `POST_NOTIFICATIONS` | уведомление «Цель выполнена» (Android 13+) |
| `RECEIVE_BOOT_COMPLETED` | фоновая проверка продолжается после перезагрузки |

## Автор

**Астапов Дмитрий**, группа 403ИС-23.
