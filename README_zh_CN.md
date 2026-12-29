<div align="center">

<img src="docs/images/icon.png" width="112" alt="">

# AsteriskNG

适用于 Android、Windows、macOS 和 Linux 的 VLESS 客户端。<br>基于 Xray，在 Android 上有无 root 均可使用。

<a href="https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest"><img src="https://img.shields.io/github/v/release/mevinuu08/AsteriskNG-VLESS?style=flat-square&color=356A4B&label=release" alt="Latest release"></a>
<a href="https://github.com/mevinuu08/AsteriskNG-VLESS/actions/workflows/build.yml"><img src="https://img.shields.io/github/actions/workflow/status/mevinuu08/AsteriskNG-VLESS/build.yml?branch=main&style=flat-square&label=build" alt="Build status"></a>
<a href="LICENSE"><img src="https://img.shields.io/badge/license-GPL--3.0-356A4B?style=flat-square" alt="GPL-3.0 license"></a>

<a href="README.md">English</a> · <b>简体中文</b> · <a href="README_ru.md">Русский</a> · <a href="README_vi.md">Tiếng Việt</a>

<br>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/screens-dark.png">
  <img src="docs/images/screens-light.png" width="860" alt="连接、服务器和设置界面">
</picture>

</div>

## 下载

| 设备 | 文件 |
|---|---|
| Android | [AsteriskNG-android-arm64.apk](https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-android-arm64.apk) |
| Windows | [AsteriskNG-windows-x64.zip](https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-windows-x64.zip) |
| Mac（Apple 芯片） | [AsteriskNG-macos-arm64.zip](https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-macos-arm64.zip) |
| Mac（Intel 芯片） | [AsteriskNG-macos-x64.zip](https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-macos-x64.zip) |
| Ubuntu、Debian | [AsteriskNG-linux-x64.deb](https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-linux-x64.deb) |
| Ubuntu、Debian（ARM） | [AsteriskNG-linux-arm64.deb](https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-linux-arm64.deb) |
| 其他 Linux | [AsteriskNG-linux-x64.tar.gz](https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-linux-x64.tar.gz) |
| 其他 Linux（ARM） | [AsteriskNG-linux-arm64.tar.gz](https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-linux-arm64.tar.gz) |

Android 需要 8.0 或更高版本以及 64 位 ARM 处理器。旧版本和校验和见[发布页面](https://github.com/mevinuu08/AsteriskNG-VLESS/releases)。

## 开始使用

1. 安装并打开应用。
2. 点按 **Add a server**，粘贴 `vless://` 链接或扫描二维码。
3. 点按 **Connect**。Android 询问是否允许 VPN 时，选择**确定**。

应用不提供服务器，您需要自己的服务器或他人提供的链接。

电脑版未经注册开发者签名，首次打开时系统会发出警告：

- **Windows：** 选择“更多信息”，然后选择“仍要运行”。
- **Mac：** 先打开一次，再到“系统设置 > 隐私与安全性”中选择“仍要打开”。

## 运行模式

### VPN Service

- 无需 root 权限。
- 使用 Android `VpnService`。

### TPROXY(ROOT)

- 通过 libsu 直接运行本地 Xray 可执行文件。
- 使用 iptables 和策略路由处理透明代理流量。

### TUN2SOCKS(ROOT)

- 通过 libsu 直接运行本地 Xray 可执行文件。
- 使用 `hev-socks5-tunnel` 创建 TUN 设备并将流量送入 Xray SOCKS5 入站

### BPF2SOCKS(ROOT)

- 通过 libsu 直接运行本地 Xray 可执行文件。
- 使用 `bpf2socks` 劫持流量并送入 Xray SOCKS5 入站。
- 是否可用取决于设备内核 eBPF 支持情况。

### asteriskd

- 监听本地 IPv4/IPv6 地址和热点接口变化，并刷新相应的 iptables 规则或 BPF map。
- 服务停止时清理当前 ROOT 模式负责的网络规则。

## 增强模块

[AsteriskEnhance](https://github.com/Asterisk4Magisk/AsteriskEnhance) 是可选的增强模块，可让系统 DNS 按应用名单分流并隔离解析缓存。需要 ROOT 和 Zygisk Next，支持 TPROXY、TUN2SOCKS 和 BPF2SOCKS。可在设置中开启 **应用名单增强** 并按提示安装，安装或更新后需重启设备。

## 资源文件

- 资源文件存储在应用私有的 `files/xray` 目录。
- 自定义资源可在本地添加或替换，也可通过配置的 URL 更新。

## 广播控制

在设置中开启 **广播控制** 后，显式指定以下接收器发送广播。Action 前缀为 `org.asterisk.zcc.ang.action.`。

| 操作 | Action 后缀 |
| --- | --- |
| 启动代理 | `PROXY_START` |
| 停止代理 | `PROXY_STOP` |
| 切换代理启停 | `PROXY_TOGGLE` |
| 更新全部 URL 订阅 | `SUBSCRIPTION_UPDATE` |
| 取消广播订阅更新 | `SUBSCRIPTION_UPDATE_CANCEL` |
| 更新全部资源 | `RESOURCE_UPDATE` |
| 取消资源更新 | `RESOURCE_UPDATE_CANCEL` |

```sh
adb shell am broadcast -n org.asterisk.zcc.ang/features.automation.BroadcastControlReceiver -a org.asterisk.zcc.ang.action.SUBSCRIPTION_UPDATE
```

订阅更新跳过本地项，取消时保留已完成结果及定时更新配置。资源更新沿用资源管理中的当前配置，取消资源更新会同时清空其共享队列。同类更新执行期间，重复命令会合并。

更新在后台执行，不会启动代理。广播送达不代表更新完成，结果请查看应用日志的 `BroadcastControl` 标签。

## 开发

构建说明（英文）：[docs/building.md](docs/building.md)

## 许可

[GPL-3.0](LICENSE)

## 致谢

基于 [AsteriskNG](https://github.com/Asterisk4Magisk/AsteriskNG)（Asterisk4Magisk）。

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
