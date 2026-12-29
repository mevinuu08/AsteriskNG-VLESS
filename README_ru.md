<div align="center">

<img src="docs/images/icon.png" width="112" alt="">

# AsteriskNG

Клиент VLESS для Android, Windows, macOS и Linux.<br>Работает на Xray, на Android — с root и без него.

<a href="https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest"><img src="https://img.shields.io/github/v/release/mevinuu08/AsteriskNG-VLESS?style=flat-square&color=356A4B&label=release" alt="Latest release"></a>
<a href="https://github.com/mevinuu08/AsteriskNG-VLESS/actions/workflows/build.yml"><img src="https://img.shields.io/github/actions/workflow/status/mevinuu08/AsteriskNG-VLESS/build.yml?branch=main&style=flat-square&label=build" alt="Build status"></a>
<a href="LICENSE"><img src="https://img.shields.io/badge/license-GPL--3.0-356A4B?style=flat-square" alt="GPL-3.0 license"></a>

<a href="README.md">English</a> · <a href="README_zh_CN.md">简体中文</a> · <b>Русский</b> · <a href="README_vi.md">Tiếng Việt</a>

<br>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/screens-dark.png">
  <img src="docs/images/screens-light.png" width="860" alt="Экраны подключения, серверов и настроек">
</picture>

</div>

## Скачать

| Устройство | Файл |
|---|---|
| Android | [AsteriskNG-android-arm64.apk](https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-android-arm64.apk) |
| Windows | [AsteriskNG-windows-x64.zip](https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-windows-x64.zip) |
| Mac с чипом Apple | [AsteriskNG-macos-arm64.zip](https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-macos-arm64.zip) |
| Mac с чипом Intel | [AsteriskNG-macos-x64.zip](https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-macos-x64.zip) |
| Ubuntu, Debian | [AsteriskNG-linux-x64.deb](https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-linux-x64.deb) |
| Ubuntu, Debian на ARM | [AsteriskNG-linux-arm64.deb](https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-linux-arm64.deb) |
| Другой Linux | [AsteriskNG-linux-x64.tar.gz](https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-linux-x64.tar.gz) |
| Другой Linux на ARM | [AsteriskNG-linux-arm64.tar.gz](https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-linux-arm64.tar.gz) |

Нужен Android 8 или новее и 64-битный процессор ARM. Старые версии и контрольные суммы — на [странице релизов](https://github.com/mevinuu08/AsteriskNG-VLESS/releases).

## Начало работы

1. Установите и откройте приложение.
2. Нажмите **Add a server**, вставьте ссылку `vless://` или отсканируйте QR-код.
3. Нажмите **Connect**. Когда Android спросит разрешение на VPN, выберите **ОК**.

Серверов в приложении нет: нужен свой сервер или ссылка от того, у кого он есть.

Версии для компьютера не подписаны зарегистрированным разработчиком, поэтому при первом запуске система предупредит об этом:

- **Windows:** выберите «Подробнее», затем «Выполнить в любом случае».
- **Mac:** откройте приложение один раз, затем в разделе «Системные настройки > Конфиденциальность и безопасность» выберите «Все равно открыть».

## Режимы работы

### VPN Service

- Работает без ROOT-прав.
- Использует Android `VpnService`.

### TPROXY (ROOT)

- Запускает локальный исполняемый файл Xray напрямую через libsu.
- Использует iptables и маршрутизацию на основе политик для прозрачного проксирования трафика.

### TUN2SOCKS (ROOT)

- Запускает локальный исполняемый файл Xray напрямую через libsu.
- Использует `hev-socks5-tunnel` для создания TUN-интерфейса и передачи трафика на вход SOCKS5 Xray.

### BPF2SOCKS (ROOT)

- Запускает локальный исполняемый файл Xray напрямую через libsu.
- Использует `bpf2socks` для перехвата трафика и его передачи на вход SOCKS5 Xray.
- Доступность зависит от поддержки eBPF ядром устройства.

### asteriskd

- Отслеживает локальные адреса IPv4/IPv6 и интерфейсы раздачи сети, затем обновляет соответствующие правила iptables или карты BPF.
- При остановке удаляет сетевые правила, принадлежащие активному ROOT-режиму.

## Модуль расширения

[AsteriskEnhance](https://github.com/Asterisk4Magisk/AsteriskEnhance) — необязательный модуль для маршрутизации системного DNS по списку приложений и изоляции кешей резолвера. Требует ROOT и Zygisk Next, поддерживает TPROXY, TUN2SOCKS и BPF2SOCKS. Включите **Application list enhancement** в настройках и следуйте подсказкам установки; после установки или обновления перезагрузите устройство.

## Файлы ресурсов

- Файлы ресурсов хранятся в приватной директории приложения `files/xray`.
- Пользовательские ресурсы можно добавлять или заменять локально, а также обновлять по заданным URL.

## Управление через broadcast

Включите **Управление через broadcast** в настройках и отправьте явный broadcast указанному ниже получателю. Префикс Action: `org.asterisk.zcc.ang.action.`.

| Действие | Суффикс Action |
| --- | --- |
| Запустить прокси | `PROXY_START` |
| Остановить прокси | `PROXY_STOP` |
| Переключить состояние прокси | `PROXY_TOGGLE` |
| Обновить все URL-подписки | `SUBSCRIPTION_UPDATE` |
| Отменить обновление подписок через broadcast | `SUBSCRIPTION_UPDATE_CANCEL` |
| Обновить все ресурсы | `RESOURCE_UPDATE` |
| Отменить обновление ресурсов | `RESOURCE_UPDATE_CANCEL` |

```sh
adb shell am broadcast -n org.asterisk.zcc.ang/features.automation.BroadcastControlReceiver -a org.asterisk.zcc.ang.action.SUBSCRIPTION_UPDATE
```

Локальные записи пропускаются; отмена сохраняет готовые результаты и настройки обновления по расписанию. Ресурсы обновляются с текущими настройками управления ресурсами; отмена также очищает общую очередь ресурсов. Повторные команды одного типа объединяются, пока задача выполняется.

Обновления выполняются в фоне без запуска прокси. Доставка broadcast не означает завершения обновления; результаты доступны в журнале приложения с тегом `BroadcastControl`.

## Сборка

Инструкция на английском: [docs/building.md](docs/building.md)

## Лицензия

[GPL-3.0](LICENSE)

## Благодарности и используемые компоненты

Основано на [AsteriskNG](https://github.com/Asterisk4Magisk/AsteriskNG) от Asterisk4Magisk.

- [@XTLS/Xray-core](https://github.com/XTLS/Xray-core)
- [@Asterisk4Magisk/AndroidLibXrayLite](https://github.com/Asterisk4Magisk/AndroidLibXrayLite)
- [@heiher/hev-socks5-tunnel](https://github.com/heiher/hev-socks5-tunnel)
- [@topjohnwu/libsu](https://github.com/topjohnwu/libsu)
- [@compose-miuix-ui/miuix](https://github.com/compose-miuix-ui/miuix)
- [@2dust/v2rayNG](https://github.com/2dust/v2rayNG)
- [@Loyalsoldier/v2ray-rules-dat](https://github.com/Loyalsoldier/v2ray-rules-dat)
- [@v2fly/geoip](https://github.com/v2fly/geoip)
- [@v2fly/domain-list-community](https://github.com/v2fly/domain-list-community)
- [@Chocolate4U/Iran-v2ray-rules](https://github.com/Chocolate4U/Iran-v2ray-rules)
- [@runetfreedom/russia-v2ray-rules-dat](https://github.com/runetfreedom/russia-v2ray-rules-dat)
- [@mayaxcn/china-ip-list](https://github.com/mayaxcn/china-ip-list)
- [@xchacha20-poly1305/husi](https://github.com/xchacha20-poly1305/husi)
