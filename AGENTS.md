# BannerHub Phantom — правила разработки

## Инварианты

- Корень проекта: `/mnt/data/Projects/BannerHubPhantom`. Исходники, Git/LFS-объекты, инструменты, кэши, временные данные и скачанные артефакты хранить только на `/mnt/data`.
- На этом ПК запрещены Gradle, javac, d8, apktool decode/build и любая локальная сборка APK. Сборка и проверка ошибок выполняются только в GitHub Actions.
- Сохранять Java/smali-пакеты, имена классов и JNI-контракты GameHub: `com.xj.*`, `com.winemu.*`, `com.winlator.*`, `app.revanced.*` и остальные upstream-пространства имён.
- Весь новый код ИИ размещать исключительно в пакете `com.phantom.ai`. Не создавать пустой модуль заранее.
- Не изменять закрытые `.so`, драйверы, тяжёлые ассеты и LFS-объекты. Phantom workflow проверяет неизменность содержимого `lib/`, `assets/` и исходного `classes12.dex`.
- Не добавлять дублирующие сборщики, временные пробы и лишние зависимости. Секреты, локальную авторизацию и кэши не коммитить.
- Этап 2 начинается только после успешной базовой облачной сборки: запуск Android-приложений → Mali-пресеты → ИИ. После каждого крупного изменения требуется успешная сборка Actions.

## Фактическая структура проекта

Upstream: <https://github.com/The412Banner/BannerHub>. Это репозиторий smali/XML-патчей и Java-расширений к базовому APK GameHub 5.3.5, а не полный Gradle-проект. `build.gradle` и полных исходников приложения здесь нет; не создавать фиктивный Gradle-scaffold.

Пользовательский fork: <https://github.com/TrueliPE/BannerHubPhantom> (`origin`); исходный BannerHub подключён как `upstream`.

| Задача | Файл / каталог | Точки входа и особенности |
|---|---|---|
| Идентификатор и регистрация компонентов | `patches/AndroidManifest.xml` | Установочный package `com.phantom.bannerhub`, собственные authorities/permissions, `android:label="@string/app_name"`. Имена классов остаются upstream. |
| Название приложения | `patches/res/values/strings.xml`, `patches/res/values-ja/strings.xml` | `app_name = BannerHub Phantom`. Workflow также обновляет локализованные `app_name`, унаследованные от базового APK. |
| Сборка Phantom | `.github/workflows/build_apk.yml` | Адаптированный upstream Quick-конвейер, перемещённый, а не скопированный. Debug APK для `main` и ручного запуска. |
| Старый upstream release-конвейер | `.github/workflows/build.yml` | Исторические варианты/релизы upstream; для Phantom использовать только `build_apk.yml`. |
| Новые Java-расширения upstream | `extension/*.java` | Компилируются только на runner и добавляются как `classes18.dex`. Java-файлы используют собственные package-декларации. |
| XML и smali-патчи | `patches/res/`, `patches/smali*/` | Копируются поверх декодированного базового APK; это не полное дерево классов. |
| Карты базового приложения | `BANNERHUB_MASTER_MAP.md`, `migration/INJECTION_MAP.md`, `gamehub_reports/` | Использовать целевые фрагменты. Отчёты про 6.x не являются схемой текущего APK 5.3.5; пути сверять с реальными патчами. |

## Контейнеры, компоненты и графика

- `patches/smali_classes4/com/xj/winemu/settings/PcGameSettingOperations.smali`: `c0()` получает игровые preferences через базовый `PcGameSettingDataHelper`; `B1(...)` переключает конфигурацию транслятора; `z1(...)` сериализует Box64-конфигурацию.
- `extension/BhSettingsExporter.java`: экспорт/импорт SharedPreferences `pc_g_setting<gameId>`; `buildComponentsArray()`, `applyConfig()`, `injectAndRegister()`, `fixGpuDriverName()`. Значения выбранных компонентов — JSON-строки, не просто версии.
- Основные ключи: `pc_ls_CONTAINER_LIST`, `pc_ls_GPU_DRIVER_`, `pc_ls_DXVK`, `pc_ls_VK3k`, `pc_set_constant_94`, `pc_set_constant_95`, `pc_ls_boot_option`, `pc_ls_environment_variable`. Написание `pc_ls_VK3k` сохранять.
- `extension/BhGameConfigsActivity.java`: просмотр community-конфигов и применение через `BhSettingsExporter.applyConfig()`. Определение SoC для подбора конфигов не равно проверке Vulkan-возможностей GPU.
- `patches/smali_classes16/com/xj/landscape/launcher/ui/menu/ComponentManagerActivity.smali`: список, импорт и удаление компонентов; каталог `filesDir/usr/home/components`, реестр `sp_winemu_all_components12`, маркер `.bh_injected`.
- Соседние `ComponentInjectorHelper.smali`, `ComponentDownloadActivity.smali`, `WcpExtractor.smali`: метаданные `profile.json`, загрузка, извлечение и регистрация через `EmuComponents.D(...)`. `profile.json` архива не является игровым конфигом.
- `patches/smali_classes3/com/xj/winemu/settings/GameSettingViewModel$fetchList$1.smali`: добавляет локальные компоненты в dropdown через `appendLocalComponents(...)`.
- `patches/smali_classes6/com/winemu/core/controller/EnvironmentController.smali`: `c(...)` — Box64 и `Box64Config.export(EnvVars)`; `e()` — GPU driver, `GAMESCOPE_DRIVER_PATH`, Turnip-путь `libvulkan_freedreno.so` и `TU_DEBUG`; `f(...)` — DXVK, `dxvk.conf`, `DXVK_CONFIG_FILE`; `g(...)` — сборка окружения и пользовательские переменные.
- `extension/BhFrameGenSettings.java`, `BhFrameGenDialog.java`, `BhFrameGenWiring.java`, `BhFrameGenWriter.java`: существующая FrameGen-интеграция. Не считать её совместимой с Mali без проверки.
- Полные реализации `GPUInfoQuery`, `Box64Config`, `Box64TranslatorConfig`, `EnvVars`, `Config`, `Container` находятся в базовом APK, а не в checked-in исходниках. Отчёт описывает native API `getGPUDeviceName/getGPUVendor/getGPUDriverVersion/getGPUId`; при использовании учитывать требование главного потока из отчёта.
- Vortek/panvk не обнаружены в текущем открытом дереве; не обещать существующий переключатель или готовую Mali-совместимость. Сначала проверить фактические возможности базового APK и компонентов.
- `extension/PhantomMaliGpu.java`, `PhantomMaliRuntime.java`, `PhantomMaliComponents.java` (`com.phantom.mali`): определение Mali/Immortalis по GL renderer, launch-only политика окружения и фильтрация явно Adreno-специфичных компонентов. Не определять GPU по модели телефона/SoC; неизвестный renderer оставляет прежнее поведение. Сохранённые пользовательские настройки не заменять массово.
- На подтверждённом Mali использовать системный GPU driver вместо Adreno replacement path; не подставлять отсутствующий Vortek/panvk. FrameGen выключен в UI и writer, сохранённые quality/preset остаются. Импорт пропускает явно несовместимые графические компоненты, остальные настройки сохраняет.
- `tests/mali/` выполняются в облачном Android harness вместе с регрессией запуска: production DEX, ресурсы UI из собранного APK, управляемые renderer fixtures Mali/Adreno/unknown. Снимок `mali-controls.png` подтверждает отображение ограничений, но не измеряет FPS и не доказывает Vulkan-совместимость реального Mali.

## Добавленные Android-приложения

- В manifest уже есть `QUERY_ALL_PACKAGES` и `<queries>` с `MAIN`/`VIEW`; дополнительные разрешения для этого фикса не требуются.
- Импорт: `MobileGameV4Activity.b2(...)` → `MobileManageVM.t(...)` / `s(...)` и `addOrRemove` → `GameLibraryDao`. Сохраняются `GameLibraryTable.packageName`, launch type **1502** (`0x5de`), JSON `GameDetailEntity` с пакетом и `GameType.MOBILE_INSTALL_APP`; локальный ID имеет префикс `mobile_install_`. Это не таблица `StarterGame` для PC-игр.
- Первопричина: базовый `AppLauncher` направлял тип 1502 в `MobilePlayLaunchStrategy`, которая возвращала Failure при пустом ID контроллера до запуска Android-пакета.
- Исправление: workflow точечно переключает только тип 1502 на `patches/smali/com/xj/landscape/launcher/launcher/strategy/InstalledAppLaunchStrategy.smali`. Она открывает сохранённый `LauncherConfig.j()` через PackageManager и сохраняет уведомление `SendStartGameEvent` после успешного запуска. Переимпорт и миграция записей не нужны; другие launch types сохраняют свои стратегии.
- Общий `AppLauncher.v(Context,String)` делегирует тому же launcher: проверка null/пустого пакета, `getLaunchIntentForPackage`, `FLAG_ACTIVITY_NEW_TASK`, Failure для отсутствующей Activity, `ActivityNotFoundException` и `SecurityException`. При ошибке импортированной игры выводятся Toast и запись `PhantomAndroidLauncher` в logcat; переключение режимов контроллера не требуется.
- Кнопка главного экрана: `MyGamesView$launchGame$1` → `GameAppLauncherHelper.w(...)`. Для типа 1502 workflow направляет её в `InstalledAppLaunchStrategy.launchFromLibrary(...)` до coroutine/проверок серверных `GameStartupParams` и HID-подмены. Импорт не сохраняет startup params; пакет и название читаются из существующей записи, переимпорт не требуется. История и ошибки общие с Play в деталях.
- `tests/android-launch/` запускается только в Actions: реальный DEX собранного APK проверяется в Android 29 emulator в изолированном Java-only test APK без native GameHub Application. Покрытие: стратегия типа 1502 и главный entry `GameAppLauncherHelper.w` без контроллера/серверных startup params, пустые/устаревшие параметры, отсутствие сетевых callback, Activity/Application context, null/пустой/удалённый пакет, пакет без launcher, ошибка между resolve/start и SecurityException; результат и снимок реально открытых Settings сохраняются в артефакте. Полный UI импорта/главного меню и реальный ARM/Mali-телефон требуют отдельной проверки на устройстве.

## Игровой sidebar и оверлей

- Wine UI: `patches/smali_classes3/com/xj/winemu/sidebar/WineActivityDrawerContent.smali`, `U(String)`; навигация в `patches/res/layout/winemu_activitiy_settings_layout.xml`.
- Controls: `patches/smali_classes14/com/xj/winemu/sidebar/SidebarControlsFragment.smali`, `onResume()` → `BhFrameGenWiring.bind(View)`; layout `winemu_sidebar_controls_fragment.xml`.
- Жизненный цикл Wine: `patches/smali_classes15/com/xj/winemu/WineActivity.smali`, `onResume()` → `BhHudInjector.injectOrUpdate(Activity)` и `BhVoiceOverlay.attach(Activity)`, `onDestroy()` → detach.
- HUD: `patches/smali_classes16/com/xj/winemu/sidebar/BhHudInjector.smali`, preferences `bh_prefs`; Java-реализации `extension/BhFrameRating.java`, `BhDetailedHud.java`, `BhKonkrHud.java`.
- `extension/BhVoiceOverlay.java` показывает существующий attach/detach-паттерн. `smali_classes16/.../sidebar/BhTaskManagerFragment.smali` — Wine-процессы/файлы, не picker Android-приложений.
- Android mapping overlay — отдельные базовые services из manifest (`com.xj.mapping.*`), не Wine sidebar. Новый ИИ вызывать из реального lifecycle/UI, не смешивая эти поверхности.

## Встроенный ИИ и оформление

- `extension/PhantomAiSettings.java`, `PhantomAiClient.java`, `PhantomAiSession.java`: пакет `com.phantom.ai`, OpenAI-совместимый HTTPS API, URL/модель, ключ с AES-GCM в Android Keystore, ограниченный контекст и отмена запросов. Backup приложения отключён; ключ не включать в игровые экспорты и логи.
- `extension/PhantomAiActivity.java`, `PhantomAiTools.java`, `PhantomAiGameMenu.java`: вход «Phantom AI» из меню игры и штатного Wine-sidebar → управления. Плавающей кнопки ИИ нет. Экран открывается горизонтально (`sensorLandscape`); оформление использует палитру и фон штатного sidebar. Инструменты читают характеристики, игровые настройки и ограниченные фрагменты логов; запись разрешённых настроек требует подтверждения конкретных правок пользователем. Контейнер читается без переключения; произвольные команды и файлы не редактируются.
- `extension/PhantomAiHistory.java`: история сохраняется локально отдельно для каждой игры, зашифрована Android Keystore AES-GCM и исключена из backup. «Новый чат» очищает её. Смена провайдера/модели/ключа сохраняет видимую переписку, но сбрасывает контекст модели и согласие на отправку. Инструменты и подтверждения не воспроизводятся из истории.
- `tests/ai/` исполняются только в Actions через существующий Android harness: транспортные ошибки, ключи, Tool Calling, изоляция игр, отмена, реальные кнопки подтверждения/отклонения, повторное открытие истории и штатный пункт sidebar. `ai-assistant.png` — снимок реальной Activity в изолированном harness; проверка живого провайдера и ARM-игры остаётся отдельной проверкой устройства.
- `patches/res/drawable-nodpi/phantom_logo.jpg`: предоставленный пользователем логотип и иконка приложения; исходный JPEG сохраняется без перекодирования.

## Облачная сборка и проверки

На этой машине перед сетевыми командами:

```bash
cd /mnt/data/Projects/BannerHubPhantom
export TMPDIR="$PWD/.tmp" XDG_CACHE_HOME="$PWD/.cache"
export GH_CONFIG_DIR="$PWD/.local/gh"
export GIT_CONFIG_GLOBAL="$PWD/.local/gitconfig"
export PATH="$PWD/.tools/bin:$PATH"
```

1. Проверить `gh auth status`; для push workflow требуется GitHub scope `workflow`. Авторизацию хранить только в игнорируемом `.local/gh`.
2. Коммитить только относящиеся к задаче изменения; push в пользовательский fork, не в upstream. Перед любым diff проверить staged paths; diff ограничивать конкретными файлами.
3. `git push origin main` запускает `.github/workflows/build_apk.yml`. Для повторного ручного запуска: `gh workflow run build_apk.yml --ref main`.
4. Найти нужный run: `gh run list --workflow build_apk.yml --limit 5`; сопоставить commit SHA, затем `gh run watch RUN_ID --exit-status`.
5. При падении: `gh run view RUN_ID --log-failed`, исправить причину, commit/push и снова дождаться зелёного run. Не запускать локальную сборку или компилятор для диагностики.
6. Скачать артефакт на `/mnt/data`: `gh run download RUN_ID --dir artifacts/RUN_ID`.

Runner использует `actions/checkout` с `lfs: true`, Java 17, apktool 2.9.3 и Android SDK/build-tools runner. Базовый APK загружается из upstream release `base-apk`, не из релизов форка, и проверяется по закреплённому SHA-256 `42939c989f4206311f3bdd969279158e567b12222dc165f82670728d7580fd54`.

Проверки перед публикацией артефакта: Phantom manifest/название/authorities/debug flag, успешная сборка XML/smali и Java→DEX, `apksigner verify`, `zipalign -c`, package/label/debuggable из итогового APK, SHA-256 каждого исходного `lib/` и `assets/` entry, исходного `classes12.dex`, наличие `classes18.dex`. Дополнительный `bundled/libGameScopeVK.so` в Phantom не добавляется.

Артефакт `BannerHub-Phantom-Debug-<run_number>` содержит APK, `.sha256` и `apk-badging.txt`; срок хранения 14 дней. Используется публичный upstream test key: только для debug, не production. Успешная сборка не доказывает запуск на устройстве, работу JNI, Android-игр или Mali; такие проверки отдельно обозначать как непроведённые до фактического теста.
