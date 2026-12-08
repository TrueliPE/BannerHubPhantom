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

## Добавленные Android-приложения

- В manifest уже есть `QUERY_ALL_PACKAGES` и `<queries>` с `MAIN`/`VIEW`; отсутствие package visibility пока не установлено как причина бага.
- Ресурс импорта: `llImportMobileGame` (`0x7f0a0746`), подпись `llauncher_home_add_mobile_game`. Реализация picker/add/persist не включена в checked-in патчи.
- Базовые классы для целевого облачного изучения: `com.xj.landscape.launcher.ui.mobilegame.MobileGameV4Activity`, `com.xj.game.ui.game_library.GameLibraryActivity`, `com.xj.landscape.launcher.launcher.AppLauncher`, `launcher.strategy.OtherAppLaunchStrategy`, `HidLaunchStrategy`, `MobilePlayLaunchStrategy` и модель/DAO `StarterGame`.
- Checked-in граница: `patches/smali_classes11/com/xj/landscape/launcher/ui/main/LandscapeLauncherMainActivity.smali`, `J2(...)` → `AppLauncher.k(LauncherConfig)`. Этот конкретный caller использует тип 12, а не доказывает путь запуска Android-пакетов.
- `extension/BhGameConfigsActivity.java` читает `ux_db` / `StarterGame` (`gameId`, `gameName`, `filePath`, fallback по `id`); это не writer Android-packageName/componentName. Не переносить сюда схему `db_game_library.db` из отчётов 6.x.
- По отчёту, launch type 1001 ведёт к `OtherAppLaunchStrategy`. Причину сбоя устанавливать по актуальному base-коду: сохранённый package/component → dispatch → launcher Intent → `startActivity` и обработка ошибок. До такого изучения не объявлять баг исправленным.

## Игровой sidebar и оверлей

- Wine UI: `patches/smali_classes3/com/xj/winemu/sidebar/WineActivityDrawerContent.smali`, `U(String)`; навигация в `patches/res/layout/winemu_activitiy_settings_layout.xml`.
- Controls: `patches/smali_classes14/com/xj/winemu/sidebar/SidebarControlsFragment.smali`, `onResume()` → `BhFrameGenWiring.bind(View)`; layout `winemu_sidebar_controls_fragment.xml`.
- Жизненный цикл Wine: `patches/smali_classes15/com/xj/winemu/WineActivity.smali`, `onResume()` → `BhHudInjector.injectOrUpdate(Activity)` и `BhVoiceOverlay.attach(Activity)`, `onDestroy()` → detach.
- HUD: `patches/smali_classes16/com/xj/winemu/sidebar/BhHudInjector.smali`, preferences `bh_prefs`; Java-реализации `extension/BhFrameRating.java`, `BhDetailedHud.java`, `BhKonkrHud.java`.
- `extension/BhVoiceOverlay.java` показывает существующий attach/detach-паттерн. `smali_classes16/.../sidebar/BhTaskManagerFragment.smali` — Wine-процессы/файлы, не picker Android-приложений.
- Android mapping overlay — отдельные базовые services из manifest (`com.xj.mapping.*`), не Wine sidebar. Новый ИИ вызывать из реального lifecycle/UI, не смешивая эти поверхности.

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
