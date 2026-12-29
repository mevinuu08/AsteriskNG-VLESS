<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/hero-vi-dark.webp">
  <img src="docs/images/hero-vi-light.webp" width="860" alt="AsteriskNG: VLESS cho điện thoại và máy tính. Ứng dụng đã kết nối trên điện thoại và máy tính.">
</picture>

<br><br>

Ứng dụng VLESS cho Android, Windows, macOS và Linux.<br>Chạy trên Xray, dùng được trên Android có hoặc không có root.<br>Lựa chọn miễn phí thay cho NetMod và các ứng dụng V2Ray như v2rayNG, dành cho máy chủ VLESS.

<a href="https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-android-arm64.apk"><img src="docs/images/get-android.webp" width="160" alt="Tải cho Android"></a>
<a href="https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-windows-x64.zip"><img src="docs/images/get-windows.webp" width="160" alt="Tải cho Windows"></a>
<a href="https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-macos-arm64.zip"><img src="docs/images/get-mac-arm-vi.webp" width="160" alt="Tải cho Mac (Apple)"></a>
<a href="https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-macos-x64.zip"><img src="docs/images/get-mac-intel-vi.webp" width="160" alt="Tải cho Mac (Intel)"></a>
<a href="https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-linux-x64.deb"><img src="docs/images/get-linux.webp" width="160" alt="Tải cho Linux (.deb)"></a>

<sub><a href="https://mevinuu08.github.io/AsteriskNG-VLESS/vi/"><b>Trang web</b></a> &nbsp;·&nbsp; Linux trên ARM: <a href="https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-linux-arm64.deb">.deb</a>, <a href="https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-linux-arm64.tar.gz">.tar.gz</a> &nbsp;·&nbsp; Linux khác: <a href="https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-linux-x64.tar.gz">.tar.gz</a> &nbsp;·&nbsp; <a href="https://github.com/mevinuu08/AsteriskNG-VLESS/releases">Phiên bản cũ và mã kiểm tra</a></sub>

<a href="https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest"><img src="https://img.shields.io/github/v/release/mevinuu08/AsteriskNG-VLESS?style=flat-square&color=356A4B&label=release" alt="Latest release"></a>
<a href="https://github.com/mevinuu08/AsteriskNG-VLESS/actions/workflows/build.yml"><img src="https://img.shields.io/github/actions/workflow/status/mevinuu08/AsteriskNG-VLESS/build.yml?branch=main&style=flat-square&label=build" alt="Build status"></a>
<a href="LICENSE"><img src="https://img.shields.io/badge/license-GPL--3.0-356A4B?style=flat-square" alt="GPL-3.0 license"></a>

<a href="README.md">English</a> · <a href="README_zh_CN.md">简体中文</a> · <a href="README_ru.md">Русский</a> · <b>Tiếng Việt</b>

</div>

<br>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/settings-dark.webp">
  <img src="docs/images/settings-light.webp" width="400" align="right" alt="Các chế độ trong phần cài đặt">
</picture>

### Không cần root

Ứng dụng dùng VPN có sẵn của Android nên không cần can thiệp vào máy. Máy đã root có thêm ba chế độ, trong đó TPROXY ít tốn pin nhất.

[Các chế độ khác nhau thế nào](docs/advanced_vi.md)

<br clear="both"><br>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/apps-dark.webp">
  <img src="docs/images/apps-light.webp" width="400" align="left" alt="Chọn ứng dụng dùng VPN">
</picture>

### Bạn chọn ứng dụng

Cho mọi ứng dụng đi qua VPN, chỉ những ứng dụng bạn chọn, hoặc tất cả trừ một vài ứng dụng.

<br clear="both"><br>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/servers-dark.webp">
  <img src="docs/images/servers-light.webp" width="400" align="right" alt="Danh sách máy chủ">
</picture>

### Thêm máy chủ trong vài giây

Dán liên kết <code>vless://</code> hoặc quét mã QR. Gói đăng ký thêm cả danh sách cùng lúc, và một lần chạm sẽ kiểm tra tất cả.

<br clear="both"><br>

### Còn có

- **Ít tốn pin.** Không kiểm tra gì trong nền trừ khi bạn bật.
- **Xem kết nối của bạn.** Ping, địa chỉ công khai, tốc độ và dữ liệu đã dùng trong tháng.
- **Giữ dữ liệu di động hoạt động.** Một yêu cầu nhỏ tùy chọn giúp một số mạng không ngắt kết nối khi rảnh.
- **Sáng và tối.** Theo hệ thống của bạn.

Trên máy tính, ứng dụng đặt proxy hệ thống. Trình duyệt dùng proxy này, nhưng trò chơi và một số ứng dụng khác thì không.

## Bắt đầu

Cần Android 8 trở lên và bộ xử lý ARM 64-bit, hầu hết điện thoại đều có.

1. Cài đặt và mở ứng dụng.
2. Chạm **Add a server**, dán liên kết `vless://` hoặc quét mã QR.
3. Chạm **Connect**. Khi Android hỏi về VPN, chọn **OK**.

Ứng dụng không kèm máy chủ. Bạn cần máy chủ riêng hoặc liên kết từ người có máy chủ.

Bản cho máy tính chưa được ký bởi nhà phát triển đã đăng ký, nên hệ thống sẽ cảnh báo ở lần mở đầu tiên:

- **Windows:** chọn “More info”, rồi chọn “Run anyway”.
- **Mac:** mở ứng dụng một lần, rồi vào “System Settings > Privacy & Security” và chọn “Open Anyway”.

## Thêm

- [Sử dụng nâng cao](docs/advanced_vi.md): chế độ hoạt động, tệp tài nguyên, điều khiển qua broadcast
- [Build từ mã nguồn](docs/building.md) (tiếng Anh)
- [Báo lỗi](https://github.com/mevinuu08/AsteriskNG-VLESS/issues)

## Nhóm phát triển

<a href="https://github.com/mevinuu08"><img src="https://github.com/mevinuu08.png?size=96" width="48" height="48" align="middle" alt=""></a> &nbsp;<b><a href="https://github.com/mevinuu08">mevinuu08</a></b>

<a href="https://github.com/ganidusandeepa"><img src="https://github.com/ganidusandeepa.png?size=96" width="48" height="48" align="middle" alt=""></a> &nbsp;<b><a href="https://github.com/ganidusandeepa">ganidusandeepa</a></b>

<a href="https://github.com/webbingerteam-design"><img src="https://github.com/webbingerteam-design.png?size=96" width="48" height="48" align="middle" alt=""></a> &nbsp;<b><a href="https://github.com/webbingerteam-design">webbingerteam-design</a></b>

<a href="https://github.com/claude"><img src="https://github.com/claude.png?size=96" width="48" height="48" align="middle" alt=""></a> &nbsp;<b><a href="https://github.com/claude">Claude</a></b> · trợ lý AI

## Ghi nhận đóng góp

Dựa trên [AsteriskNG](https://github.com/Asterisk4Magisk/AsteriskNG) của Asterisk4Magisk. Ứng dụng cũng dùng [Xray-core](https://github.com/XTLS/Xray-core), [AndroidLibXrayLite](https://github.com/Asterisk4Magisk/AndroidLibXrayLite), [hev-socks5-tunnel](https://github.com/heiher/hev-socks5-tunnel), [libsu](https://github.com/topjohnwu/libsu), [miuix](https://github.com/compose-miuix-ui/miuix), [v2rayNG](https://github.com/2dust/v2rayNG), [v2ray-rules-dat](https://github.com/Loyalsoldier/v2ray-rules-dat), [geoip](https://github.com/v2fly/geoip), [domain-list-community](https://github.com/v2fly/domain-list-community), [Iran-v2ray-rules](https://github.com/Chocolate4U/Iran-v2ray-rules), [russia-v2ray-rules-dat](https://github.com/runetfreedom/russia-v2ray-rules-dat), [china-ip-list](https://github.com/mayaxcn/china-ip-list), [husi](https://github.com/xchacha20-poly1305/husi).

Giấy phép: [GPL-3.0](LICENSE)
