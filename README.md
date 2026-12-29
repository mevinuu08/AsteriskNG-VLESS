<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/hero-en-dark.webp">
  <img src="docs/images/hero-en-light.webp" width="860" alt="AsteriskNG: VLESS for your phone and your computer. The app connected, on a phone and on a computer.">
</picture>

<br><br>

A VLESS client for Android, Windows, macOS and Linux.<br>It runs on Xray, and on Android it works with or without root.<br>A free alternative to NetMod and V2Ray apps like v2rayNG, for VLESS servers.

<a href="https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-android-arm64.apk"><img src="docs/images/get-android.webp" width="160" alt="Download for Android"></a>
<a href="https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-windows-x64.zip"><img src="docs/images/get-windows.webp" width="160" alt="Download for Windows"></a>
<a href="https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-macos-arm64.zip"><img src="docs/images/get-mac-arm.webp" width="160" alt="Download for Mac (Apple)"></a>
<a href="https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-macos-x64.zip"><img src="docs/images/get-mac-intel.webp" width="160" alt="Download for Mac (Intel)"></a>
<a href="https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-linux-x64.deb"><img src="docs/images/get-linux.webp" width="160" alt="Download for Linux (.deb)"></a>

<sub><a href="https://mevinuu08.github.io/AsteriskNG-VLESS/"><b>Website</b></a> &nbsp;·&nbsp; Linux on ARM: <a href="https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-linux-arm64.deb">.deb</a>, <a href="https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-linux-arm64.tar.gz">.tar.gz</a> &nbsp;·&nbsp; Other Linux: <a href="https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-linux-x64.tar.gz">.tar.gz</a> &nbsp;·&nbsp; <a href="https://github.com/mevinuu08/AsteriskNG-VLESS/releases">Older versions and checksums</a></sub>

<a href="https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest"><img src="https://img.shields.io/github/v/release/mevinuu08/AsteriskNG-VLESS?style=flat-square&color=356A4B&label=release" alt="Latest release"></a>
<a href="https://github.com/mevinuu08/AsteriskNG-VLESS/actions/workflows/build.yml"><img src="https://img.shields.io/github/actions/workflow/status/mevinuu08/AsteriskNG-VLESS/build.yml?branch=main&style=flat-square&label=build" alt="Build status"></a>
<a href="LICENSE"><img src="https://img.shields.io/badge/license-GPL--3.0-356A4B?style=flat-square" alt="GPL-3.0 license"></a>

<b>English</b> · <a href="README_zh_CN.md">简体中文</a> · <a href="README_ru.md">Русский</a> · <a href="README_vi.md">Tiếng Việt</a>

</div>

<br>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/settings-dark.webp">
  <img src="docs/images/settings-light.webp" width="400" align="right" alt="The run modes in Settings">
</picture>

### Works without root

It uses the normal Android VPN, so nothing has to be unlocked. Rooted phones get three more modes, and TPROXY uses the least battery.

[How the modes differ](docs/advanced.md)

<br clear="both"><br>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/apps-dark.webp">
  <img src="docs/images/apps-light.webp" width="400" align="left" alt="The choice of apps that use the VPN">
</picture>

### You choose the apps

Send every app through the VPN, only the ones you pick, or all but a few.

<br clear="both"><br>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/servers-dark.webp">
  <img src="docs/images/servers-light.webp" width="400" align="right" alt="The list of servers">
</picture>

### Add a server in seconds

Paste a <code>vless://</code> link or scan its QR code. A subscription adds a whole list at once, and one tap tests them all.

<br clear="both"><br>

### Also inside

- **Easy on the battery.** Nothing is checked in the background unless you turn it on.
- **See your connection.** Ping, public address, speed and data used this month.
- **Keep mobile data awake.** An optional small request stops some networks from putting the connection to sleep.
- **Light and dark.** It follows your system.

On a computer, the app sets the system proxy. Browsers follow it, but games and some other apps don't.

## Getting started

Android needs version 8 or newer and a 64-bit ARM processor, which nearly every phone has.

1. Install the app and open it.
2. Tap **Add a server**, then paste a `vless://` link or scan its QR code.
3. Tap **Connect**. On Android, choose **OK** when the phone asks to allow the VPN.

You need your own server or a link from someone who runs one. The app doesn't come with any.

The computer apps aren't signed by a registered developer, so Windows and macOS warn the first time:

- **Windows:** choose **More info**, then **Run anyway**.
- **Mac:** open it once, then go to **System Settings > Privacy & Security** and choose **Open Anyway**.

## Check your download

The Android app is built on GitHub from the code here, and every native file inside it gets a public build proof. To check one, unzip the APK and run:

```sh
gh attestation verify lib/arm64-v8a/libasterisk_keepalive.so --repo mevinuu08/AsteriskNG-VLESS
```

## More

- [Advanced use](docs/advanced.md): run modes, rule files, control from other apps
- [Building from source](docs/building.md)
- [Report a problem](https://github.com/mevinuu08/AsteriskNG-VLESS/issues)

## Team

<a href="https://github.com/mevinuu08"><img src="https://github.com/mevinuu08.png?size=96" width="48" height="48" align="middle" alt=""></a> &nbsp;<b><a href="https://github.com/mevinuu08">mevinuu08</a></b>

<a href="https://github.com/ganidusandeepa"><img src="https://github.com/ganidusandeepa.png?size=96" width="48" height="48" align="middle" alt=""></a> &nbsp;<b><a href="https://github.com/ganidusandeepa">ganidusandeepa</a></b>

<a href="https://github.com/webbingerteam-design"><img src="https://github.com/webbingerteam-design.png?size=96" width="48" height="48" align="middle" alt=""></a> &nbsp;<b><a href="https://github.com/webbingerteam-design">webbingerteam-design</a></b>

<a href="https://github.com/claude"><img src="https://github.com/claude.png?size=96" width="48" height="48" align="middle" alt=""></a> &nbsp;<b><a href="https://github.com/claude">Claude</a></b> · AI assistant

## Credits

AsteriskNG VLESS is based on [AsteriskNG](https://github.com/Asterisk4Magisk/AsteriskNG) by Asterisk4Magisk. It also uses [Xray-core](https://github.com/XTLS/Xray-core), [AndroidLibXrayLite](https://github.com/Asterisk4Magisk/AndroidLibXrayLite), [hev-socks5-tunnel](https://github.com/heiher/hev-socks5-tunnel), [libsu](https://github.com/topjohnwu/libsu), [miuix](https://github.com/compose-miuix-ui/miuix), [v2rayNG](https://github.com/2dust/v2rayNG), [v2ray-rules-dat](https://github.com/Loyalsoldier/v2ray-rules-dat), [geoip](https://github.com/v2fly/geoip), [domain-list-community](https://github.com/v2fly/domain-list-community), [Iran-v2ray-rules](https://github.com/Chocolate4U/Iran-v2ray-rules), [russia-v2ray-rules-dat](https://github.com/runetfreedom/russia-v2ray-rules-dat), [china-ip-list](https://github.com/mayaxcn/china-ip-list) and [husi](https://github.com/xchacha20-poly1305/husi).

Licensed under [GPL-3.0](LICENSE).

[Back to top](#readme)
