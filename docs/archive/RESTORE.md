# Khôi phục UTEExpress sau khi báo cáo

Branch `codex/archive-project-20261201` giữ source Render/PAY03 tại `00f631cd7c0c2507186719b78d5bb18ef534f3d6`, accepted develop tại `5ab101784c3e844754807f6afc7a9c879159fc35`, bộ operator demo trước đây chỉ nằm local và9 ảnh gốc. Đây là mốc lưu trữ, không phải production release acceptance. Không tự merge vào main/develop hoặc deploy Render.

## Nội dung được giữ trên GitHub

- Source Java/Thymeleaf/CSS/JS, Maven Wrapper/POM và Flyway migrations gốc.
- Dockerfile, cấu hình Render demo và VNPAY Sandbox, mặc định VNPAY tắt nếu chưa cấu hình.
- Báo cáo Word phần HP, diagrams, screenshots, source index, test/evidence tại `../report/hp/` và `../testing/`.
- `src/test/java/renderseed/`: candle seed, hai shop owners, mở rộng3shop/9products/9images, thêm shipper và test liên quan. Các operator chỉ nằm test classpath, không đóng gói vào production JAR.
- [9 demo assets](demo-assets/), [preservation manifest](preservation-manifest.json), [verification](verification.json).
- Các branch Draft của owner khác vẫn được giữ riêng; archive không giả định PR69/71/73 đã hoàn tất.

SQL dump nguyên dữ liệu account/address/order, BCrypt/OTP hashes, credentials, `.env`, `local-secrets.clixml`, raw logs và fileprivate không thuộc public Git. Muốn giữ nguyên dữ liệu lịch sử cần private SQL+uploads, ngoài repository hoặc Drive riêng. Source/seed tái tạo dataset hư cấu, không khôi phục đơn hàng người dùng đã thao tác trên Render.

## 1 Lấy source và môi trường

```powershell
git clone --branch codex/archive-project-20261201 https://github.com/hphuc032/Logistic-UTEExpress.git UTEExpress-archive
cd UTEExpress-archive
$env:JAVA_HOME='C:\Program Files\Java\jdk-21'
$env:PATH="$env:JAVA_HOME\bin;$env:PATH"
.\mvnw.cmd clean test
.\mvnw.cmd package
```

Dùng Java21, PostgreSQL17.x và Docker Desktop nếu chạy Testcontainers/Mailpit. Maven3.9.11 tự tải qua Wrapper. Bootstrap hiện dùng CDN nên cần mạng. Không copy target hoặc Maven cache để thay source. Những đường dẫn máy cũ trong evidence chỉ là provenance lịch sử.

## 2 Database riêng và private inputs

Tạo một **database local mới, rỗng** bằng pgAdmin/psql, ví dụ `uteexpress_archive`, với tài khoản riêng có quyền tạo schema/Flyway trong database đó. Không dùng Render hoặc database dự án khác. Script khởi tạo dưới đây chỉ nhận host localhost/127.0.0.1.

Trong một PowerShell mới, dot-source để nhập password được che ký tự và tạo các key ngẫu nhiên:

```powershell
. .\scripts\demo\Initialize-ArchiveDemoEnvironment.ps1
docker run -d --name uteexpress-archive-mailpit --label uteexpress.archive=true -p 127.0.0.1:8025:8025 -p 127.0.0.1:1025:1025 axllent/mailpit
java -Duser.timezone=UTC -jar target/uteexpress-0.1.0-SNAPSHOT.jar --spring.profiles.active=local
```

Nếu Mailpit đã có, dùng instance đó thay vì tạo trùng tên/cổng. Chờ app boot/Flyway/Hibernate validate rồi Ctrl+C để dừng đúng JVM vừa chạy. Không dùng profile test, ddl-auto=create/update hoặc sửa migration để né lỗi. Database phải migrate bằng app trước; operator chỉ validate migrations và từ chối pending migrations.

Script không lưu password hoặc key ra file. Bảy mật khẩu khác nhau do bạn chọn cần được giữ trong password manager; đóng shell khi xong. Các confirmation variables chỉ cho phép operator demo chủ ý chạy, không biến public registration thành ADMIN/ACTIVE. Không mở transcript/print ENV hoặc chụp password.

## 3 Tái tạo dữ liệu hư cấu

Trong cùng shell private đã chuẩn bị, sau khi build/package và migrate:

```powershell
.\scripts\demo\Invoke-ArchivedDemoTool.ps1 -Tool CandleDemoSeed -Run
.\scripts\demo\Invoke-ArchivedDemoTool.ps1 -Tool DemoShopOwnerAccounts -Run
.\scripts\demo\Invoke-ArchivedDemoTool.ps1 -Tool DemoCatalogExpansion -Run
java -Duser.timezone=UTC -jar target/uteexpress-0.1.0-SNAPSHOT.jar --spring.profiles.active=local
```

Không truyền `-Run` chỉ kiểm tra hướng dẫn, không kết nối. Launcher chỉ copy bốn operator classes và nested types vào loader path, không thêm test fixtures/controllers vào application.

Kết quả mong muốn: `annhien_buyer`, `annhien_vendor`, `annhien_admin`, `annhien_manager`, `annhien_shipper`, `annhien_laptop`, `annhien_fashion`;3shop APPROVED,9products và9ảnh trong `UPLOAD_DIR`. Không có mật khẩu mặc định. Năm account đầu chỉ được nội bộ activate/cấp role trong tool opt-in; đây là demo, không public auth endpoint. Hai owner laptop/fashion trước tiên là USER; approval shop cấp VENDOR theo service hiện có.

Operator giữ provenance/rerun guards, không tự ghi đè stock/password/role/status đã sửa; collision dừng để người vận hành xem xét. Không tạo shipping rates, commission, address hoặc Order để giả luồng checkout đã sẵn sàng. Các cấu hình đó do Admin/UI theo contract hiện có. Ảnh laptop/quần áo là minh họa AI, nến là ảnh HP cung cấp; không suy ra thông số bán hàng thật.

`DemoShipperAccount` được lưu để phục hồi công cụ cũ; nếu cần account thứ hai, dùng mật khẩu SHIPPER mới khác mật khẩu admin, đồng thời đặt `DEMO_SHIPPER_ENABLED=true`, `DEMO_SHIPPER_CONFIRMATION=RENDER_EXTRA_SHIPPER_V1`, rồi chạy launcher với Tool đó. Không chạy tự động trong startup.

## 4 Khôi phục nguyên dữ liệu từ backup riêng

Backup SQL cũ tại máy HP được export30/10/2026 và đã verify restore lúc đó; nó không phải snapshot mới nhất Render, khi export orders/payments còn0. SQL chứa dữ liệu account/hash nên không upload public. Đọc README_Restore kèm backup, restore vào DB **mới/rỗng**, rồi dùng migrations đúng source. Cần PostgreSQL có extension btree_gist. Giữ checksum/migration history; không chỉnh SQL để che mismatch.

Ảnh upload là file riêng: SQL chỉ có storage keys. Phải giữ nguyên cây uploads và tên file tương ứng, đặt UPLOAD_DIR đúng. Chín asset gốc chỉ giúp tạo demo mới; không tự thay thế media của DB đã restore. Nếu mất live Render/uploads hoặc credential, archive không thể bịa lại trạng thái cuối. Kiểm thử cần chạy lại sau restore; không lấy receipt lịch sử làm PASS mới.

## 5 VNPAY và email

VNPAY giữ đúng [PAY03 guide](../PAY-03-vnpay-sandbox.md), secrets đặt riêng. Return URL không tự cập nhật PAID; IPN hợp lệ phải tới đúng app/database. Local test thật cần callback HTTPS public của cùng môi trường. Archive không mang merchant secret hoặc xác nhận giao dịch tiền thật.

Mailpit là hộp thư test ở localhost:8025, không gửi ra Gmail. SMTP thật cấu hình riêng; public SMTP/production gates không được đóng bởi việc archive này.
