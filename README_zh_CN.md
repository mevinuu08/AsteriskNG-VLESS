<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/hero-zh-dark.webp">
  <img src="docs/images/hero-zh-light.webp" width="860" alt="AsteriskNG：手机和电脑都能用的 VLESS 客户端。图中为手机和电脑上的已连接界面。">
</picture>

<br><br>

适用于 Android、Windows、macOS 和 Linux 的 VLESS 客户端。<br>基于 Xray，在 Android 上有无 root 均可使用。<br>如果你使用 VLESS 服务器，它可以免费替代 NetMod 和 v2rayNG 等 V2Ray 应用。

<a href="https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-android-arm64.apk"><img src="docs/images/get-android.webp" width="160" alt="下载 Android"></a>
<a href="https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-windows-x64.zip"><img src="docs/images/get-windows.webp" width="160" alt="下载 Windows"></a>
<a href="https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-macos-arm64.zip"><img src="docs/images/get-mac-arm-zh.webp" width="160" alt="下载 Mac (Apple)"></a>
<a href="https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-macos-x64.zip"><img src="docs/images/get-mac-intel-zh.webp" width="160" alt="下载 Mac (Intel)"></a>
<a href="https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-linux-x64.deb"><img src="docs/images/get-linux.webp" width="160" alt="下载 Linux (.deb)"></a>

<sub><a href="https://mevinuu08.github.io/AsteriskNG-VLESS/zh/"><b>网站</b></a> &nbsp;·&nbsp; Linux（ARM）: <a href="https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-linux-arm64.deb">.deb</a>, <a href="https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-linux-arm64.tar.gz">.tar.gz</a> &nbsp;·&nbsp; 其他 Linux: <a href="https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-linux-x64.tar.gz">.tar.gz</a> &nbsp;·&nbsp; <a href="https://github.com/mevinuu08/AsteriskNG-VLESS/releases">旧版本和校验和</a></sub>

<a href="https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest"><img src="https://img.shields.io/github/v/release/mevinuu08/AsteriskNG-VLESS?style=flat-square&color=356A4B&label=release" alt="Latest release"></a>
<a href="https://github.com/mevinuu08/AsteriskNG-VLESS/actions/workflows/build.yml"><img src="https://img.shields.io/github/actions/workflow/status/mevinuu08/AsteriskNG-VLESS/build.yml?branch=main&style=flat-square&label=build" alt="Build status"></a>
<a href="LICENSE"><img src="https://img.shields.io/badge/license-GPL--3.0-356A4B?style=flat-square" alt="GPL-3.0 license"></a>

<a href="README.md">English</a> · <b>简体中文</b> · <a href="README_ru.md">Русский</a> · <a href="README_vi.md">Tiếng Việt</a>

</div>

<br>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/settings-dark.webp">
  <img src="docs/images/settings-light.webp" width="400" align="right" alt="设置中的运行模式">
</picture>

### 无需 root

使用 Android 自带的 VPN 功能，无需改动手机。已 root 的手机还可以选择另外三种模式，其中 TPROXY 最省电。

[各模式的区别](docs/advanced_zh_CN.md)

<br clear="both"><br>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/apps-dark.webp">
  <img src="docs/images/apps-light.webp" width="400" align="left" alt="选择使用 VPN 的应用">
</picture>

### 自己选择应用

可以让所有应用使用 VPN，也可以只选几个，或排除几个。

<br clear="both"><br>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/servers-dark.webp">
  <img src="docs/images/servers-light.webp" width="400" align="right" alt="服务器列表">
</picture>

### 几秒添加服务器

粘贴 <code>vless://</code> 链接或扫描二维码。订阅可以一次添加整个列表，点一下就能测试全部服务器。

<br clear="both"><br>

### 其他功能

- **省电。** 除非您开启，否则不会在后台做任何检测。
- **连接状态一目了然。** 延迟、公网地址、速度和本月流量。
- **保持移动数据活跃。** 可选的小请求可防止部分网络让连接休眠。
- **浅色与深色。** 跟随系统设置。

在电脑上，应用会设置系统代理。浏览器会使用它，但游戏和部分应用不会。

## 开始使用

Android 需要 8.0 或更高版本以及 64 位 ARM 处理器，绝大多数手机都符合。

1. 安装并打开应用。
2. 点按 **Add a server**，粘贴 `vless://` 链接或扫描二维码。
3. 点按 **Connect**。Android 询问是否允许 VPN 时，选择**确定**。

应用不提供服务器，您需要自己的服务器或他人提供的链接。

电脑版未经注册开发者签名，首次打开时系统会发出警告：

- **Windows：** 选择“更多信息”，然后选择“仍要运行”。
- **Mac：** 先打开一次，再到“系统设置 > 隐私与安全性”中选择“仍要打开”。

## 更多

- [高级用法](docs/advanced_zh_CN.md)：运行模式、资源文件、广播控制
- [从源码构建](docs/building.md)（英文）
- [报告问题](https://github.com/mevinuu08/AsteriskNG-VLESS/issues)

## 团队

<a href="https://github.com/mevinuu08"><img src="https://github.com/mevinuu08.png?size=96" width="48" height="48" align="middle" alt=""></a> &nbsp;<b><a href="https://github.com/mevinuu08">mevinuu08</a></b>

<a href="https://github.com/ganidusandeepa"><img src="https://github.com/ganidusandeepa.png?size=96" width="48" height="48" align="middle" alt=""></a> &nbsp;<b><a href="https://github.com/ganidusandeepa">ganidusandeepa</a></b>

<a href="https://github.com/webbingerteam-design"><img src="https://github.com/webbingerteam-design.png?size=96" width="48" height="48" align="middle" alt=""></a> &nbsp;<b><a href="https://github.com/webbingerteam-design">webbingerteam-design</a></b>

<a href="https://github.com/claude"><img src="https://github.com/claude.png?size=96" width="48" height="48" align="middle" alt=""></a> &nbsp;<b><a href="https://github.com/claude">Claude</a></b> · AI 助手

## 致谢

基于 Asterisk4Magisk 的 [AsteriskNG](https://github.com/Asterisk4Magisk/AsteriskNG)，并使用了 [Xray-core](https://github.com/XTLS/Xray-core), [AndroidLibXrayLite](https://github.com/Asterisk4Magisk/AndroidLibXrayLite), [hev-socks5-tunnel](https://github.com/heiher/hev-socks5-tunnel), [libsu](https://github.com/topjohnwu/libsu), [miuix](https://github.com/compose-miuix-ui/miuix), [v2rayNG](https://github.com/2dust/v2rayNG), [v2ray-rules-dat](https://github.com/Loyalsoldier/v2ray-rules-dat), [geoip](https://github.com/v2fly/geoip), [domain-list-community](https://github.com/v2fly/domain-list-community), [Iran-v2ray-rules](https://github.com/Chocolate4U/Iran-v2ray-rules), [russia-v2ray-rules-dat](https://github.com/runetfreedom/russia-v2ray-rules-dat), [china-ip-list](https://github.com/mayaxcn/china-ip-list), [husi](https://github.com/xchacha20-poly1305/husi)。

许可证：[GPL-3.0](LICENSE)
