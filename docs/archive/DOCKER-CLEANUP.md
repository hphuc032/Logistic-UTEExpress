# Dọn Docker sau khi lưu UTEExpress

Audit01/12/2026 thấy56containers đều mang tên dự án IELTS và69volumes; không còn container mang tên UTEExpress.13volumes chưa gắn container không có ownership đủ rõ. Vì vậy **không reset toàn Docker, không `docker system prune --volumes`, không xóa VHDX đang dùng** để dọn riêng UTEExpress.

## Phần UTEExpress có thể dọn

1. Giữ source/archive trên GitHub, private SQL+matching uploads cần thiết trên Drive riêng hoặc ổ khác. Backup cũ30/10 chưa chứa orders/payments; chưa có latest Render snapshot trong archive này.
2. Kiểm tra lại container theo tên trước khi thao tác:

   ```powershell
   docker ps -a --filter name=uteexpress --format '{{.Names}} | {{.Image}} | {{.Status}}'
   ```

3. Nếu không có kết quả, không cần remove container UTEExpress. Nếu còn tên, chỉ inspect mounts/backup đúng DB đó trước khi xóa. `docker rm` container không kèm `-v` tránh xóa volume tự động, nhưng vẫn mất writable-layer data nếu DB không mount volume.
4. Không xóa các volume chỉ vì đang unused. Chúng có thể là PostgreSQL dự án khác đã xóa container. Không có danh sách volume UTEExpress đủ chắc trong audit này để đưa lệnh delete.
5. Images PostgreSQL/Mailpit có thể tải lại nhưng dùng chung nhiều project; không cần xóa chúng để kết thúc UTEExpress. Build cache có thể dựng lại, song không phải dữ liệu riêng UTEExpress. Muốn dọn toàn cache cần quyết định riêng.

## Hai file Docker disk

- Cấu hình hiện dùng: `D:\DockerData\DockerDesktopWSL\DockerDesktopWSL\disk\docker_data.vhdx`, khoảng15.57GiB lúc audit; chứa dữ liệu IELTS hiện có.
- Bản cũ: `D:\DockerData\DockerDesktopWSL\disk\docker_data.vhdx`, khoảng19.20GiB, sửa cuối29/10. Nội dung offline chưa được xác minh; có thể còn DB/media cần giữ. **Chưa đủ điều kiện kết luận xóa an toàn.**

Không đổi setting/mount đè bản hiện tại chỉ để xem bản cũ. Nếu muốn xóa bản cũ, trước hết giữ một backup ngoài vị trí này hoặc xác minh nội dung bằng quy trình read-only riêng, xác nhận không cần dữ liệu, rồi Quit Docker/WSL và chỉ xóa đúng file cũ. Không xóa cả `DockerData`, không xóa `D:\WSL\Ubuntu`.

## File local ngoài Docker

`.work`,target và các worktree phụ thuộc Git là chuyện riêng. Không xóa `.work` hàng loạt: hiện có private SQL/uploads, evidence và file runtime chưa công bố. Không gỡ JDK/Maven/Git/Node/Python chỉ vì kết thúc project vì chúng dùng chung. Chưa thực hiện deletion nào trong archival task này.
