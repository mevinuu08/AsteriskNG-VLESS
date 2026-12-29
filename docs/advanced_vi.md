# Sử dụng nâng cao

[Quay lại README](../README_vi.md)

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
