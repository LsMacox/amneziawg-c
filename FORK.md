# amneziawg-c — форк amneziawg-android с auto-pull обфускации

Форк официального [amnezia-vpn/amneziawg-android](https://github.com/amnezia-vpn/amneziawg-android).
Добавляет **авто-подтягивание obfs-параметров** с сервера: при суточной ротации обфускации
на VPS телефон сам обновляет Jc/Jmin/Jmax/S/H/I активного туннеля и переподключается — без
ручного ре-импорта конфига.

## Зачем

На сервере включена суточная ротация обфускации AmneziaWG (каждый день меняются
junk/header параметры, чтобы DPI не выучил фингерпринт). Статичный конфиг после ротации
перестаёт подходить → handshake падает. Этот форк решает это на клиенте: тянет актуальные
параметры и применяет их сам. PSK НЕ ротируется на телефоне (это делается только для роутера).

## Что изменено относительно upstream

Один новый файл + один хук — больше ничего:

- **`ui/src/main/java/org/amnezia/awg/util/AwgParamsSync.kt`** — фетчит `params.json`
  (HTTP GET, CF-домен), парсит obfs, заменяет соответствующие строки в конфиге активного
  туннеля (`Config.toAwgQuickString()` → замена `Jc=/Jmin=/.../I1=` → `Config.parse()`),
  и вызывает `TunnelManager.setTunnelConfig()` (переустанавливает туннель с новым obfs).
- **`ui/src/main/java/org/amnezia/awg/Application.kt`** — хук в `onCreate`: корутина,
  `AwgParamsSync.sync()` раз в 15 мин (живёт пока поднят VPN-сервис).

### ⚙️ Настройка под свой инстанс

В `AwgParamsSync.kt` поменяй `PARAMS_URL` на свой subscription-эндпоинт:
```kotlin
const val PARAMS_URL = "https://<твой-домен>/sub/<token>-params.json"
```
Формат `params.json` (отдаёт сервер): `{"version":..,"jc":N,"jmin":N,...,"h1":"..","i1":".."}`.

## Сборка

Стандартно:
```sh
git submodule update --init --recursive
./gradlew :ui:assembleDebug -Pandroid.injected.build.abi=arm64-v8a   # только нужный ABI
```
APK → `ui/build/outputs/apk/debug/` (или intermediates). Debug-сборка ставится как
«AmneziaWG β» (`org.amnezia.awg.debug`) — отдельно от официального приложения.

### Сборка в обход троттлинга (RU / docker)

Если `services.gradle.org` и Google SDK-репо задушены (а `maven`/`dl.google.com/go` нет):
1. **gradle**: скачать `gradle-8.5-bin.zip` с `mirrors.cloud.tencent.com/gradle/`,
   распаковать, собирать распакованным бинарём (не `./gradlew`).
2. **NDK**: проект пинит `26.1.10909125` (`settings.gradle.kts`). Если качается вечно —
   либо скачать r26b с зеркала и подсунуть в `$ANDROID_SDK/ndk/26.1.10909125`, либо
   переключить `ndkVersion` на доступный (напр. NDK 30) + добавить в
   `tunnel/tools/CMakeLists.txt` к `add_compile_options(... -Wno-error=deprecated-declarations)`
   (NDK 30 деприкейтит `strtok`, а проект собирает с `-Werror`).
3. **Go**: предкачать `go1.24.2.<platform>.tar.gz` с `dl.google.com/go` в
   `$GRADLE_USER_HOME/caches/golang/`.
4. `-Pandroid.injected.build.abi=arm64-v8a` — собирать только под нужный ABI (~4x быстрее).
