<div align="center">

<img src="docs/images/icon.png" width="112" alt="">

# AsteriskNG

A VLESS client for Android, Windows, macOS and Linux.<br>It runs on Xray, and on Android it works with or without root.

<a href="https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest"><img src="https://img.shields.io/github/v/release/mevinuu08/AsteriskNG-VLESS?style=flat-square&color=356A4B&label=release" alt="Latest release"></a>
<a href="https://github.com/mevinuu08/AsteriskNG-VLESS/actions/workflows/build.yml"><img src="https://img.shields.io/github/actions/workflow/status/mevinuu08/AsteriskNG-VLESS/build.yml?branch=main&style=flat-square&label=build" alt="Build status"></a>
<a href="LICENSE"><img src="https://img.shields.io/badge/license-GPL--3.0-356A4B?style=flat-square" alt="GPL-3.0 license"></a>

<b>English</b> · <a href="README_zh_CN.md">简体中文</a> · <a href="README_ru.md">Русский</a> · <a href="README_vi.md">Tiếng Việt</a>

<br>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/screens-dark.png">
  <img src="docs/images/screens-light.png" width="860" alt="The Connect, Servers and Settings screens">
</picture>

</div>

## Download

| Your device | File |
|---|---|
| Android | [AsteriskNG-android-arm64.apk](https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-android-arm64.apk) |
| Windows | [AsteriskNG-windows-x64.zip](https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-windows-x64.zip) |
| Mac, Apple chip | [AsteriskNG-macos-arm64.zip](https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-macos-arm64.zip) |
| Mac, Intel chip | [AsteriskNG-macos-x64.zip](https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-macos-x64.zip) |
| Ubuntu, Debian | [AsteriskNG-linux-x64.deb](https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-linux-x64.deb) |
| Ubuntu, Debian on ARM | [AsteriskNG-linux-arm64.deb](https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-linux-arm64.deb) |
| Other Linux | [AsteriskNG-linux-x64.tar.gz](https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-linux-x64.tar.gz) |
| Other Linux on ARM | [AsteriskNG-linux-arm64.tar.gz](https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-linux-arm64.tar.gz) |

Android needs version 8 or newer and a 64-bit ARM processor, which nearly every phone has. Older versions and checksums are on the [releases page](https://github.com/mevinuu08/AsteriskNG-VLESS/releases).

## Getting started

1. Install the app and open it.
2. Tap **Add a server**, then paste a `vless://` link or scan its QR code.
3. Tap **Connect**. On Android, choose **OK** when the phone asks to allow the VPN.

You need your own server or a link from someone who runs one. The app doesn't come with any.

The computer apps aren't signed by a registered developer, so Windows and macOS warn the first time:

- **Windows:** choose **More info**, then **Run anyway**.
- **Mac:** open it once, then go to **System Settings > Privacy & Security** and choose **Open Anyway**.

## What it does

- **Works without root.** Rooted phones can also use TPROXY, TUN2SOCKS or BPF2SOCKS. [How they differ](docs/advanced.md#run-modes)
- **Choose which apps use the VPN.** All of them, only some, or all but some.
- **Go easy on the battery.** It checks nothing in the background unless you turn that on, and can pause while a rooted phone is idle.
- **See how you're connected.** Ping, public address, speed and data used this month.
- **Keep servers up to date.** Add a subscription and refresh it when you like.
- **Keep mobile data awake.** An optional small request stops some networks from putting the connection to sleep.

On a computer, the app sets the system proxy. Browsers follow it, but games and some other apps don't.

## Check your download

The Android app is built on GitHub from the code here, and every native file inside it gets a public build proof. To check one, unzip the APK and run:

```sh
gh attestation verify lib/arm64-v8a/libasterisk_keepalive.so --repo mevinuu08/AsteriskNG-VLESS
```

## More

- [Advanced use](docs/advanced.md): run modes, rule files, control from other apps
- [Building from source](docs/building.md)
- [Report a problem](https://github.com/mevinuu08/AsteriskNG-VLESS/issues)

## Credits

AsteriskNG VLESS is based on [AsteriskNG](https://github.com/Asterisk4Magisk/AsteriskNG) by Asterisk4Magisk. It also uses [Xray-core](https://github.com/XTLS/Xray-core), [AndroidLibXrayLite](https://github.com/Asterisk4Magisk/AndroidLibXrayLite), [hev-socks5-tunnel](https://github.com/heiher/hev-socks5-tunnel), [libsu](https://github.com/topjohnwu/libsu), [miuix](https://github.com/compose-miuix-ui/miuix), [v2rayNG](https://github.com/2dust/v2rayNG), [v2ray-rules-dat](https://github.com/Loyalsoldier/v2ray-rules-dat), [geoip](https://github.com/v2fly/geoip), [domain-list-community](https://github.com/v2fly/domain-list-community), [Iran-v2ray-rules](https://github.com/Chocolate4U/Iran-v2ray-rules), [russia-v2ray-rules-dat](https://github.com/runetfreedom/russia-v2ray-rules-dat), [china-ip-list](https://github.com/mayaxcn/china-ip-list) and [husi](https://github.com/xchacha20-poly1305/husi).

Licensed under [GPL-3.0](LICENSE).
