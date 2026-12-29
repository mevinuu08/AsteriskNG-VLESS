<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/hero-ru-dark.webp">
  <img src="docs/images/hero-ru-light.webp" width="860" alt="AsteriskNG: VLESS для телефона и компьютера. Подключённое приложение на телефоне и компьютере.">
</picture>

<br><br>

Клиент VLESS для Android, Windows, macOS и Linux.<br>Работает на Xray, на Android — с root и без него.<br>Бесплатная альтернатива NetMod и приложениям V2Ray, таким как v2rayNG, для серверов VLESS.

<a href="https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-android-arm64.apk"><img src="docs/images/get-android.webp" width="160" alt="Скачать для Android"></a>
<a href="https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-windows-x64.zip"><img src="docs/images/get-windows.webp" width="160" alt="Скачать для Windows"></a>
<a href="https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-macos-arm64.zip"><img src="docs/images/get-mac-arm-ru.webp" width="160" alt="Скачать для Mac (Apple)"></a>
<a href="https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-macos-x64.zip"><img src="docs/images/get-mac-intel-ru.webp" width="160" alt="Скачать для Mac (Intel)"></a>
<a href="https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-linux-x64.deb"><img src="docs/images/get-linux.webp" width="160" alt="Скачать для Linux (.deb)"></a>

<sub><a href="https://mevinuu08.github.io/AsteriskNG-VLESS/ru/"><b>Сайт</b></a> &nbsp;·&nbsp; Linux на ARM: <a href="https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-linux-arm64.deb">.deb</a>, <a href="https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-linux-arm64.tar.gz">.tar.gz</a> &nbsp;·&nbsp; Другой Linux: <a href="https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-linux-x64.tar.gz">.tar.gz</a> &nbsp;·&nbsp; <a href="https://github.com/mevinuu08/AsteriskNG-VLESS/releases">Старые версии и контрольные суммы</a></sub>

<a href="https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest"><img src="https://img.shields.io/github/v/release/mevinuu08/AsteriskNG-VLESS?style=flat-square&color=356A4B&label=release" alt="Latest release"></a>
<a href="https://github.com/mevinuu08/AsteriskNG-VLESS/actions/workflows/build.yml"><img src="https://img.shields.io/github/actions/workflow/status/mevinuu08/AsteriskNG-VLESS/build.yml?branch=main&style=flat-square&label=build" alt="Build status"></a>
<a href="LICENSE"><img src="https://img.shields.io/badge/license-GPL--3.0-356A4B?style=flat-square" alt="GPL-3.0 license"></a>

<a href="README.md">English</a> · <a href="README_zh_CN.md">简体中文</a> · <b>Русский</b> · <a href="README_vi.md">Tiếng Việt</a>

</div>

<br>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/settings-dark.webp">
  <img src="docs/images/settings-light.webp" width="400" align="right" alt="Режимы работы в настройках">
</picture>

### Работает без root

Приложение использует обычный VPN Android, и менять в телефоне ничего не нужно. С root доступны ещё три режима, самый экономный из них — TPROXY.

[Чем отличаются режимы](docs/advanced_ru.md)

<br clear="both"><br>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/apps-dark.webp">
  <img src="docs/images/apps-light.webp" width="400" align="left" alt="Выбор приложений для VPN">
</picture>

### Вы выбираете приложения

Через VPN могут идти все приложения, только выбранные или все, кроме нескольких.

<br clear="both"><br>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/servers-dark.webp">
  <img src="docs/images/servers-light.webp" width="400" align="right" alt="Список серверов">
</picture>

### Сервер за пару секунд

Вставьте ссылку <code>vless://</code> или отсканируйте QR-код. Подписка добавит сразу весь список, а одно нажатие проверит все серверы.

<br clear="both"><br>

### Что ещё есть

- **Бережёт батарею.** В фоне ничего не проверяется, пока вы это не включите.
- **Всё о подключении.** Пинг, внешний адрес, скорость и трафик за месяц.
- **Не даёт мобильной сети уснуть.** Небольшой запрос по желанию не даёт некоторым сетям усыпить соединение.
- **Светлая и тёмная темы.** Как в системе.

На компьютере приложение настраивает системный прокси. Браузеры его используют, а игры и некоторые программы — нет.

## Начало работы

Нужен Android 8 или новее и 64-битный процессор ARM — такой есть почти в каждом телефоне.

1. Установите и откройте приложение.
2. Нажмите **Add a server**, вставьте ссылку `vless://` или отсканируйте QR-код.
3. Нажмите **Connect**. Когда Android спросит разрешение на VPN, выберите **ОК**.

Серверов в приложении нет: нужен свой сервер или ссылка от того, у кого он есть.

Версии для компьютера не подписаны зарегистрированным разработчиком, поэтому при первом запуске система предупредит об этом:

- **Windows:** выберите «Подробнее», затем «Выполнить в любом случае».
- **Mac:** откройте приложение один раз, затем в разделе «Системные настройки > Конфиденциальность и безопасность» выберите «Все равно открыть».

## Ещё

- [Дополнительно](docs/advanced_ru.md): режимы, файлы ресурсов, управление через broadcast
- [Сборка из исходного кода](docs/building.md) (на английском)
- [Сообщить о проблеме](https://github.com/mevinuu08/AsteriskNG-VLESS/issues)

## Команда

<a href="https://github.com/mevinuu08"><img src="https://github.com/mevinuu08.png?size=96" width="48" height="48" align="middle" alt=""></a> &nbsp;<b><a href="https://github.com/mevinuu08">mevinuu08</a></b>

<a href="https://github.com/ganidusandeepa"><img src="https://github.com/ganidusandeepa.png?size=96" width="48" height="48" align="middle" alt=""></a> &nbsp;<b><a href="https://github.com/ganidusandeepa">ganidusandeepa</a></b>

<a href="https://github.com/webbingerteam-design"><img src="https://github.com/webbingerteam-design.png?size=96" width="48" height="48" align="middle" alt=""></a> &nbsp;<b><a href="https://github.com/webbingerteam-design">webbingerteam-design</a></b>

<a href="https://github.com/claude"><img src="https://github.com/claude.png?size=96" width="48" height="48" align="middle" alt=""></a> &nbsp;<b><a href="https://github.com/claude">Claude</a></b> · ИИ-помощник

## Благодарности

Основано на [AsteriskNG](https://github.com/Asterisk4Magisk/AsteriskNG) от Asterisk4Magisk. Также используются [Xray-core](https://github.com/XTLS/Xray-core), [AndroidLibXrayLite](https://github.com/Asterisk4Magisk/AndroidLibXrayLite), [hev-socks5-tunnel](https://github.com/heiher/hev-socks5-tunnel), [libsu](https://github.com/topjohnwu/libsu), [miuix](https://github.com/compose-miuix-ui/miuix), [v2rayNG](https://github.com/2dust/v2rayNG), [v2ray-rules-dat](https://github.com/Loyalsoldier/v2ray-rules-dat), [geoip](https://github.com/v2fly/geoip), [domain-list-community](https://github.com/v2fly/domain-list-community), [Iran-v2ray-rules](https://github.com/Chocolate4U/Iran-v2ray-rules), [russia-v2ray-rules-dat](https://github.com/runetfreedom/russia-v2ray-rules-dat), [china-ip-list](https://github.com/mayaxcn/china-ip-list), [husi](https://github.com/xchacha20-poly1305/husi).

Лицензия: [GPL-3.0](LICENSE)
