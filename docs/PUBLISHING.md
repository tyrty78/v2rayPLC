# Публикация проекта на GitHub

Памятка для владельца репозитория: как выложить этот форк, оформить его и выпустить APK. Все команды — из корня
репозитория, если не сказано иное. Замените `<owner>` на свой логин GitHub, `v2rayPLC` — на окончательное имя
репозитория. В примерах каталог с готовыми файлами релиза указан как `F:\v2rayng-release\v2rayPLC-2.4.4` —
подставьте свой путь.

Репозиторий уже опубликован по этой памятке: `https://github.com/tyrty78/v2rayPLC` (public, ветка `master`, Actions
отключены), релиз `v2.4.4` со всеми APK — `https://github.com/tyrty78/v2rayPLC/releases/tag/v2.4.4`. Шаги 1–3 и 5
ниже описывают, как это сделано, и пригодятся при повторной публикации или переносе на другой аккаунт.


## 0. Что публикуем

- исходный код приложения (`V2rayNG/`) и трёх плагинов, которые живут в этом дереве (`plugin-csqtt/`,
  `plugin-olcrtc/`, `plugin-trusttunnel/`);
- `docs/` — дизайн и инструкции;
- APK — не в git, а вложениями к релизу (см. шаг 4): `*.apk`, `*.aar`, `*.so` в `.gitignore` намеренно.

Плагин NaiveProxy (пакет `io.nekohasekai.sagernet.plugin.naive`) собирается не здесь, а в
[klzgrad/naiveproxy](https://github.com/klzgrad/naiveproxy): его APK **не** выкладывается в релизы этого репозитория,
в описании релиза даётся ссылка на [их страницу релизов](https://github.com/klzgrad/naiveproxy/releases). Исходники
этого плагина в дерево тоже не входят — об этом сказано в `README.md` и `docs/BUILDING.md`.

## 1. Создать пустой репозиторий

На github.com: **New repository**.

- Repository name: `v2rayPLC`
- Owner: свой аккаунт
- Public
- **Ничего не инициализировать** — ни README, ни .gitignore, ни лицензию: иначе первый `git push` конфликтует с
  историей, которая уже есть локально.
- Описание: `Android V2Ray/Xray client with NaiveProxy, TrustTunnel, OlcRTC, CSQTT and automatic failover`
- Topics (после создания, кнопка ⚙ рядом с About): `android`, `v2ray`, `xray`, `vpn`, `naiveproxy`,
  `trusttunnel`, `webrtc`, `csqtt`, `kotlin`, `jetpack-compose`.

## 2. Переключить remotes

Сейчас `origin` указывает на репозиторий 2dust, а `upstream` — на тот же проект. Достаточно перенаправить
`origin` на свой репозиторий, а `upstream` оставить как источник обновлений (на него опираются и правила
`AGENTS.md`):

```sh
git remote set-url origin https://github.com/<owner>/v2rayPLC.git
git remote -v
# origin    https://github.com/<owner>/v2rayPLC.git (fetch/push)
# upstream  https://github.com/2dust/v2rayNG.git   (fetch/push)
```

## 3. Первый push

Аутентификация — любой из способов:

- `gh auth login` (GitHub CLI) — проще всего, он же сам настроит credential helper;
- HTTPS + personal access token (classic, scope `repo`) в роли пароля;
- SSH-ключ: `git remote set-url origin git@github.com:<owner>/v2rayPLC.git`.

```sh
git push -u origin master
```

Учтите объём: история апстрима весит около 260 МБ (крупнейший файл — `libv2ray.aar` ~50 МБ, лимит GitHub —
100 МБ на файл), первый push идёт несколько минут. Теги апстрима (их больше трёхсот) пушить не обязательно;
полезны только свои релизные:

```sh
git push origin master v2.4.4    # тег появится на шаге 5
```

## 4. Подписать APK релизным ключом

Публиковать APK, подписанные отладочным ключом (`CN=Android Debug`), нельзя: такой ключ свой на каждой машине,
а обновление поверх установленной копии с другой подписью Android отклонит — придётся удалять приложение.

Ключ лежит вне репозитория: `F:\v2rayng-keystore\v2rayPLC-release.jks`, реквизиты — `F:\v2rayng-keystore\CREDENTIALS.txt`.
Gradle читает их из `signing.properties` в корне репозитория (файл в `.gitignore`):

```properties
storeFile=F:/v2rayng-keystore/v2rayPLC-release.jks
storePassword=<пароль>
keyAlias=v2rayplc
keyPassword=<пароль>
```

Приложение и три плагина (`V2rayNG`, `plugin-csqtt`, `plugin-olcrtc`, `plugin-trusttunnel`) ищут этот файл
уровнем выше своего проекта, поэтому подпись включается без правок сборки:

```powershell
cd D:\!\Git\v2rayng\V2rayNG
.\gradlew.bat :app:assemblePlaystoreRelease
.\gradlew.bat -p ..\plugin-csqtt assembleRelease
.\gradlew.bat -p ..\plugin-olcrtc assembleRelease
.\gradlew.bat -p ..\plugin-trusttunnel assembleRelease
```

Проверка (ожидается `Verifies` и DN `CN=v2rayPLC`):

```powershell
F:\AndroidSdk\build-tools\37.0.0\apksigner.bat verify --print-certs <файл>.apk
```

Плагин NaiveProxy собирается в отдельном репозитории ([klzgrad/naiveproxy](https://github.com/klzgrad/naiveproxy)) и
подписан ключом его автора — в этот релиз он не входит, в описании релиза стоит ссылка на их релизы.

При первом переходе с отладочной подписи на релизную приложение придётся один раз удалить (настройки и профили
при этом пропадут — сделайте экспорт). Дальше обновления ставятся поверх. Потеря ключа или пароля означает,
что обновить установленное приложение больше нельзя: держите резервную копию вне этого компьютера.

## 5. Оформить релиз с APK

Сначала создать тег на нужном коммите и запушить его:

```sh
git tag -a v2.4.4 -m "v2rayPLC 2.4.4" master
git push origin v2.4.4
```

Затем на GitHub: **Releases → Draft a new release**.

- Choose a tag: `v2.4.4` → Release title: `v2rayPLC 2.4.4`
- Описание: файл `RELEASE-NOTES.md` из подготовленного бандла (или его текст).
- Вложения, все файлы из каталога `F:\v2rayng-release\v2rayPLC-2.4.4\`:
  - `v2rayPLC_2.4.4_arm64-v8a.apk`, `..._armeabi-v7a.apk`, `..._x86.apk`, `..._x86_64.apk`;
  - `v2rayPLC_2.4.4_universal.apk`;
  - плагины — по одному APK на ABI плюс универсальный: `plugin-csqtt_1.0.0_<abi>.apk`,
    `plugin-olcrtc_1.0.0_<abi>.apk`, `plugin-trusttunnel_1.3.1_<abi>.apk` и их `_universal.apk`
    (`<abi>` — `arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`);
  - `SHA256SUMS.txt`.

APK плагинов получаются из `plugin-*/build/outputs/apk/release/` (`<project>-<abi>-release.apk`) и переименовываются
в `plugin-<name>_<version>_<abi>.apk`; ABI-сплиты настроены в `defaultConfig` каждого плагина, поэтому одного
`assembleRelease` достаточно для всех ABI.

Перетаскивать файлы в браузере удобнее, чем через `gh release create`, но и то и другое работает:

```sh
gh release create v2.4.4 F:/v2rayng-release/v2rayPLC-2.4.4/*.apk \
  F:/v2rayng-release/v2rayPLC-2.4.4/SHA256SUMS.txt \
  --title "v2rayPLC 2.4.4" --notes-file F:/v2rayng-release/v2rayPLC-2.4.4/RELEASE-NOTES.md
```

## 6. Настройки репозитория

- **Actions.** В дереве лежат рабочие процессы апстрима (`.github/workflows/build.yml`, `test.yml`,
  `fastlane.yml`). Они запускаются на push в `master` и ждут секреты апстрима (`APP_KEYSTORE_BASE64`,
  `APP_KEYSTORE_PASSWORD`, `APP_KEYSTORE_ALIAS`, `APP_KEY_PASSWORD`) и собранные нативные библиотеки. Без секретов
  сборка упадёт. Варианты: **Settings → Actions → General → Disable actions** для этого репозитория, либо удалить
  `.github/workflows/` из своего форка, либо завести свои секреты и подправить шаги. Свой ключ в base64 для
  `APP_KEYSTORE_BASE64`:
  `[Convert]::ToBase64String([IO.File]::ReadAllBytes('F:\v2rayng-keystore\v2rayPLC-release.jks'))`,
  пароли и alias — из `CREDENTIALS.txt`. Секреты храните только в настройках GitHub, не в файлах репозитория.
- **About.** Description + topics из шага 1; при желании — ссылка на страницу релизов вместо Website.
- **License.** GitHub сам определит GPL-3.0 по `LICENSE`. Лицензия апстрима обязательна к сохранению: это
  производная работа (GPL-3.0), плюс в `README.md` перечислены лицензии всех вложенных проектов. Важно:
  **csqtt распространяется по PolyForm Noncommercial 1.0.0** — релиз с этим плагином нельзя продавать, и текст
  лицензии нужно держать рядом с бинарниками.
- **Submodules.** `AndroidLibXrayLite`, `hev-socks5-tunnel`, `TrustTunnelClient` остаются ссылками на
  вышестоящие проекты; клонировать с `--recursive`. Менять URL в `.gitmodules` не нужно.

## 7. Дальнейшая синхронизация с апстримом

`upstream` остаётся источником обновлений:

```sh
git fetch upstream master
git merge upstream/master          # конфликты решаются в пользу кода форка
```

При прошлом слиянии (`6b00b30c`) текстовых конфликтов не было, но после мержа проверяйте швы форка: `applicationId`,
строки плагинов, пакеты `com.v2ray.ang.{naive,trusttunnel,olcrtc,csqtt}` и failover в `CoreServiceManager`.
Ветка `backup/pre-upstream-merge-20261205` — резервная точка перед тем слиянием.
