<div align="center">

<img src="docs/images/icon.png" width="112" alt="">

# AsteriskNG

Ứng dụng VLESS cho Android, Windows, macOS và Linux.<br>Chạy trên Xray, dùng được trên Android có hoặc không có root.

<a href="https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest"><img src="https://img.shields.io/github/v/release/mevinuu08/AsteriskNG-VLESS?style=flat-square&color=356A4B&label=release" alt="Latest release"></a>
<a href="https://github.com/mevinuu08/AsteriskNG-VLESS/actions/workflows/build.yml"><img src="https://img.shields.io/github/actions/workflow/status/mevinuu08/AsteriskNG-VLESS/build.yml?branch=main&style=flat-square&label=build" alt="Build status"></a>
<a href="LICENSE"><img src="https://img.shields.io/badge/license-GPL--3.0-356A4B?style=flat-square" alt="GPL-3.0 license"></a>

<a href="README.md">English</a> · <a href="README_zh_CN.md">简体中文</a> · <a href="README_ru.md">Русский</a> · <b>Tiếng Việt</b>

<br>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/screens-dark.png">
  <img src="docs/images/screens-light.png" width="860" alt="Màn hình kết nối, máy chủ và cài đặt">
</picture>

</div>

## Tải xuống

| Thiết bị | Tệp |
|---|---|
| Android | [AsteriskNG-android-arm64.apk](https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-android-arm64.apk) |
| Windows | [AsteriskNG-windows-x64.zip](https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-windows-x64.zip) |
| Mac chip Apple | [AsteriskNG-macos-arm64.zip](https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-macos-arm64.zip) |
| Mac chip Intel | [AsteriskNG-macos-x64.zip](https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-macos-x64.zip) |
| Ubuntu, Debian | [AsteriskNG-linux-x64.deb](https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-linux-x64.deb) |
| Ubuntu, Debian trên ARM | [AsteriskNG-linux-arm64.deb](https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-linux-arm64.deb) |
| Linux khác | [AsteriskNG-linux-x64.tar.gz](https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-linux-x64.tar.gz) |
| Linux khác trên ARM | [AsteriskNG-linux-arm64.tar.gz](https://github.com/mevinuu08/AsteriskNG-VLESS/releases/latest/download/AsteriskNG-linux-arm64.tar.gz) |

Cần Android 8 trở lên và bộ xử lý ARM 64-bit. Các phiên bản cũ và mã kiểm tra có tại [trang phát hành](https://github.com/mevinuu08/AsteriskNG-VLESS/releases).

## Bắt đầu

1. Cài đặt và mở ứng dụng.
2. Chạm **Add a server**, dán liên kết `vless://` hoặc quét mã QR.
3. Chạm **Connect**. Khi Android hỏi về VPN, chọn **OK**.

Ứng dụng không kèm máy chủ. Bạn cần máy chủ riêng hoặc liên kết từ người có máy chủ.

Bản cho máy tính chưa được ký bởi nhà phát triển đã đăng ký, nên hệ thống sẽ cảnh báo ở lần mở đầu tiên:

- **Windows:** chọn “More info”, rồi chọn “Run anyway”.
- **Mac:** mở ứng dụng một lần, rồi vào “System Settings > Privacy & Security” và chọn “Open Anyway”.

## Chế độ hoạt động

### VPN Service

- Hoạt động không cần quyền root.
- Sử dụng `VpnService` của Android.

### TPROXY(ROOT)

- Chạy trực tiếp tệp thực thi Xray cục bộ bằng libsu.
- Sử dụng iptables và định tuyến theo chính sách để xử lý lưu lượng proxy trong suốt.

### TUN2SOCKS(ROOT)

- Chạy trực tiếp tệp thực thi Xray cục bộ bằng libsu.
- Sử dụng `hev-socks5-tunnel` để tạo thiết bị TUN và chuyển lưu lượng đến inbound SOCKS5 của Xray.

### BPF2SOCKS(ROOT)

- Chạy trực tiếp tệp thực thi Xray cục bộ bằng libsu.
- Sử dụng `bpf2socks` để chặn bắt lưu lượng và chuyển đến inbound SOCKS5 của Xray.
- Khả năng sử dụng phụ thuộc vào hỗ trợ eBPF của nhân hệ điều hành trên thiết bị.

### asteriskd

- Theo dõi địa chỉ IPv4/IPv6 cục bộ và các giao diện chia sẻ kết nối, sau đó cập nhật các quy tắc iptables hoặc bản đồ BPF tương ứng.
- Dọn dẹp các quy tắc mạng thuộc chế độ ROOT đang hoạt động khi dịch vụ dừng.

## Mô-đun tăng cường

[AsteriskEnhance](https://github.com/Asterisk4Magisk/AsteriskEnhance) là mô-đun tùy chọn giúp định tuyến DNS hệ thống theo danh sách ứng dụng và tách biệt bộ nhớ đệm của trình phân giải. Mô-đun yêu cầu ROOT và Zygisk Next, hỗ trợ TPROXY, TUN2SOCKS và BPF2SOCKS. Bật **Application list enhancement** trong cài đặt và làm theo hướng dẫn cài đặt; khởi động lại thiết bị sau khi cài đặt hoặc cập nhật.

## Tệp tài nguyên

- Các tệp tài nguyên được lưu trong thư mục riêng của ứng dụng `files/xray`.
- Có thể thêm hoặc thay thế tài nguyên tùy chỉnh bằng tệp cục bộ, hoặc cập nhật từ các URL đã cấu hình.

## Điều khiển qua broadcast

Bật **Điều khiển qua broadcast** trong cài đặt, sau đó gửi broadcast chỉ định rõ bộ nhận như bên dưới. Tiền tố Action là `org.asterisk.zcc.ang.action.`.

| Thao tác | Hậu tố Action |
| --- | --- |
| Khởi động proxy | `PROXY_START` |
| Dừng proxy | `PROXY_STOP` |
| Bật/tắt proxy | `PROXY_TOGGLE` |
| Cập nhật tất cả đăng ký URL | `SUBSCRIPTION_UPDATE` |
| Hủy cập nhật đăng ký qua broadcast | `SUBSCRIPTION_UPDATE_CANCEL` |
| Cập nhật tất cả tài nguyên | `RESOURCE_UPDATE` |
| Hủy cập nhật tài nguyên | `RESOURCE_UPDATE_CANCEL` |

```sh
adb shell am broadcast -n org.asterisk.zcc.ang/features.automation.BroadcastControlReceiver -a org.asterisk.zcc.ang.action.SUBSCRIPTION_UPDATE
```

Cập nhật đăng ký bỏ qua mục cục bộ; khi hủy, kết quả đã hoàn thành và cài đặt cập nhật theo lịch được giữ nguyên. Tài nguyên được cập nhật theo cấu hình hiện tại trong Quản lý tài nguyên; thao tác hủy cũng xóa hàng đợi tài nguyên dùng chung. Các lệnh cập nhật cùng loại được gộp khi tác vụ đang chạy.

Cập nhật chạy trong nền mà không khởi động proxy. Broadcast đã được gửi đến không có nghĩa là cập nhật đã hoàn tất; xem kết quả trong nhật ký ứng dụng với thẻ `BroadcastControl`.

## Phát triển

Hướng dẫn build (tiếng Anh): [docs/building.md](docs/building.md)

## Giấy phép

[GPL-3.0](LICENSE)

## Ghi nhận đóng góp

Dựa trên [AsteriskNG](https://github.com/Asterisk4Magisk/AsteriskNG) của Asterisk4Magisk.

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
