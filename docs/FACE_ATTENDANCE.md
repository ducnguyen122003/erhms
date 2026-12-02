# Điểm danh bằng nhận diện khuôn mặt

Bổ sung bốn màn hình vào web quản lý (cổng 8082):

| Mã | Màn hình | Vai trò | Dùng để |
| --- | --- | --- | --- |
| FE-11A | **Đăng ký khuôn mặt** (`/screens/FaceEnrollment`) | Tuyển sinh | Camera tự chụp lần lượt **5 góc** (thẳng, trái, phải, ngẩng, cúi) kiểu Face ID; không có camera thì tải một ảnh chân dung nhìn thẳng |
| FE-11B | **Điểm danh khuôn mặt** (`/screens/FaceAttendance`) | Giảng viên | Bật camera laptop, học viên nhìn vào là được ghi nhận, có tiếng “bíp” |
| FE-11C | **Thống kê chuyên cần** (`/screens/AttendanceReport`) | Giảng viên, Quản lý học viên | Tổng hợp điểm danh theo học viên/buổi, đánh dấu học viên vắng nhiều và email nhắc đã gửi, xuất Excel |
| FE-11D | **Điểm danh bằng mã** (`/screens/StudentCheckIn`) | Học viên | Nhập mã 6 ký tự của buổi học do giảng viên đưa, rồi quét khuôn mặt chính mình để tự điểm danh |

Màn **Điểm danh theo buổi học** có thêm nút **Điểm danh bằng khuôn mặt**, thẻ **Mã điểm danh hôm nay** và cột **Ghi nhận** (quét tại lớp/tự điểm danh kèm giờ, hoặc thủ công).

## Đăng ký khuôn mặt 5 góc (kiểu Face ID)

Tuyển sinh mở **Đăng ký khuôn mặt** → chọn học viên → **Bắt đầu chụp 5 góc**. Học viên đứng trước camera và làm theo hướng dẫn trên màn hình; không ai phải bấm chụp:

1. **Nhìn thẳng** → 2. **Quay trái** → 3. **Quay phải** → 4. **Ngẩng lên** → 5. **Cúi xuống**.
2. Màn hình tối phần ngoài **khung oval**, hiện câu hướng dẫn ở trên (ví dụ “2/5 · Từ từ quay mặt sang trái”), mũi tên nhấp nháy chỉ hướng cần quay và gợi ý ở dưới (“Quay thêm sang trái”, “Bạn đang quay sang phải, hãy quay sang trái”, “Lại gần camera hơn”…). Hình xem trước được lật như gương, nên quay trái là thấy mặt quay theo mũi tên.
3. Khi tư thế đúng, oval chuyển xanh và **vòng giữ yên** chạy quanh oval; giữ yên khoảng 0,65 giây là góc đó **tự chụp** (có tiếng chụp ảnh), rồi chuyển sang góc tiếp theo. Cột bên phải hiện ảnh từng góc đã chụp.
4. Chụp đủ 5 góc: camera tắt, hiện màn **Đã chụp đủ 5 góc** cùng độ tương đồng thấp nhất giữa các góc và ảnh nhìn thẳng. Có thể **Chụp lại** riêng một góc (chụp lại góc nhìn thẳng thì làm lại từ đầu, vì các góc khác được đo so với nó) hoặc **Chụp lại từ đầu**, rồi bấm **Lưu đăng ký**.

Mỗi góc chỉ được chụp khi đạt tất cả điều kiện sau:

| Kiểm tra | Điều kiện |
| --- | --- |
| Một người | Chỉ một khuôn mặt **gần camera** (khuôn mặt nhỏ phía xa như người đi ngang không tính) |
| Vị trí, khoảng cách | Mặt nằm giữa oval, rộng 24–72% khung hình |
| Ánh sáng, độ nét | Độ sáng vùng mặt 55–225; độ tin cậy nhận diện ≥ 0,65 với góc nhìn thẳng, ≥ 0,4 với các góc nghiêng |
| Tư thế | Nhìn thẳng: lệch ≤ ~10°, đầu không nghiêng quá 14°. Quay trái/phải: ≥ ~16° so với lúc nhìn thẳng (quá ~50° thì được nhắc quay ít lại). Ngẩng/cúi: ≥ ~7° so với lúc nhìn thẳng của **chính người đó**, mặt vẫn hướng thẳng |
| Giữ yên | Khuôn mặt không di chuyển giữa các khung hình trong 0,65 giây |
| Cùng một người | Vector của góc mới cách ảnh nhìn thẳng ≤ 0,6; nếu không, hệ thống báo “Khuôn mặt khác ảnh nhìn thẳng” và không chụp |

Nếu một góc mãi không chụp được vì thiếu sáng hoặc camera kém nét, sau 12 giây hiện nút **Chụp thủ công góc này** (vẫn bắt buộc có đúng một khuôn mặt ở giữa oval); màn xem lại ghi chú góc chụp thủ công. Ảnh lưu là đúng khung hình đã được kiểm tra, cắt quanh khuôn mặt đó (không lấy nhầm khuôn mặt khác to hơn trong cùng khung hình).

**Tải ảnh lên** (khi không có camera): chỉ nhận **một ảnh chân dung nhìn thẳng**, rõ mặt, mặt đủ lớn; ảnh quay nghiêng bị từ chối.

**Máy chủ kiểm tra lại toàn bộ:** lượt chụp camera phải có đủ 5 góc khác nhau, cùng một nguồn, mỗi góc cách ảnh nhìn thẳng ≤ 0,6 (“Các góc chụp không cùng một khuôn mặt…”); ảnh tải lên phải là đúng một ảnh góc nhìn thẳng. Không góc nào được khớp với học viên khác trong ngưỡng so khớp, và mỗi tài khoản chỉ đăng ký **một lần**. Ảnh đại diện của học viên là ảnh nhìn thẳng. Khi điểm danh, khuôn mặt được so với **cả 5 góc** của học viên và lấy góc gần nhất, nên học viên hơi nghiêng đầu vẫn được nhận ra.

## Mã điểm danh hằng ngày (học viên tự điểm danh)

- Mỗi buổi học có **một mã 6 ký tự ngẫu nhiên, chỉ có hiệu lực trong ngày diễn ra buổi học**. Mã tự tạo khi giảng viên mở **Điểm danh theo buổi học** hoặc **Điểm danh khuôn mặt** của buổi hôm nay, và hiển thị trên thẻ **Mã điểm danh hôm nay**. Mã dùng chữ in hoa và số, bỏ các ký tự dễ nhầm (0/O, 1/I/L).
- Giảng viên đọc mã cho lớp hoặc bấm **Chiếu mã** để hiển thị toàn màn hình qua máy chiếu. Nếu mã bị lộ ra ngoài lớp, bấm **Đổi mã**; mã cũ hết hiệu lực ngay.
- Học viên đăng nhập tài khoản của mình → **Điểm danh bằng mã** → nhập mã → **Quét khuôn mặt**. Máy chủ chỉ ghi nhận khi khuôn mặt **khớp nhất với chính học viên đó** trong lớp và nằm trong ngưỡng so khớp; có mã nhưng đưa mặt người khác lên sẽ bị từ chối. Thành công thì kêu “bíp” và ghi **Có mặt** (hoặc **Đi muộn** nếu quét sau giờ bắt đầu 15 phút), phương thức `SELF`.
- Giảng viên có thể ghi nhận, điều chỉnh và chốt điểm danh trong ngày bắt đầu buổi học theo giờ Việt Nam. Buổi khác ngày hiển thị ở chế độ xem.
- Học viên tự điểm danh từ **30 phút trước giờ học đến khi buổi học kết thúc**, trong ngày bắt đầu buổi học và khi buổi chưa chốt.
- Chống dò mã: mỗi học viên được nhập sai mã tối đa **5 lần / 10 phút** và quét không khớp tối đa **8 lần / 10 phút**; vượt quá phải chờ. Mọi lượt sai/thành công được lưu trong `self_check_in_attempts`.
- Thẻ mã của giảng viên tự cập nhật mỗi 5 giây số học viên đã điểm danh; khi có người vừa tự điểm danh, bấm **Tải lại danh sách** để xem trạng thái mới trước khi chốt.

**Dùng điện thoại của học viên:** trình duyệt chỉ cho mở camera trên `localhost` hoặc HTTPS. Trên laptop chạy `FE1_HTTPS_RUN.bat` (hoặc `npm.cmd --prefix .\G5_FE1 run dev:https`), cho điện thoại vào cùng Wi-Fi và mở địa chỉ `https://<IP-của-laptop>:8082` mà Vite in ra (dòng *Network*). Chứng chỉ là tự ký nên điện thoại sẽ cảnh báo: chọn **Nâng cao → Tiếp tục**. Nếu điện thoại không vào được, mở cổng 8082 trên Windows Firewall. Khi demo không có điện thoại, có thể mở cửa sổ ẩn danh trên laptop và đăng nhập tài khoản học viên.

## Kịch bản demo (5 thành viên nhóm)

1. Khởi động lại backend để Flyway áp dụng các cập nhật, gồm **V49** chuyển quyền đăng ký khuôn mặt sang Tuyển sinh và **V53** lưu góc chụp của từng mẫu. Chạy lại frontend (`npm.cmd --prefix .\G5_FE1 ci` rồi `npm.cmd --prefix .\G5_FE1 run dev`, hoặc `run dev:https` nếu học viên dùng điện thoại).
2. (Tùy chọn) Mở `scripts/face-attendance-demo.sql`, đổi tên 5 thành viên ở mảng `members`, rồi chạy trên database của backend (pgAdmin/IntelliJ). Script tạo giảng viên `gv.demo@erhms.local`, học viên `sv1…sv5.demo@erhms.local` (mật khẩu `Demo@123456`), lớp `DEMO-FACE` có 5 buổi: 4 buổi đã qua kèm điểm danh mẫu và **buổi 5 là buổi cuối, bắt đầu đúng lúc chạy script**.
3. Đăng nhập Tuyển sinh → **Đăng ký khuôn mặt** → chọn từng thành viên → **Bắt đầu chụp 5 góc** → bạn đó làm theo hướng dẫn trên màn hình (nhìn thẳng, quay trái, quay phải, ngẩng, cúi; mỗi góc tự chụp khi giữ yên) → kiểm tra 5 ảnh → **Lưu đăng ký**.
4. Đăng nhập giảng viên → **Điểm danh khuôn mặt** → chọn buổi hôm nay → **Bắt đầu quét**. Từng bạn nhìn thẳng vào camera: nhận diện thành công thì kêu “bíp”, khung hình viền xanh, hiện tên và trạng thái **Có mặt** / **Đi muộn**; dữ liệu lưu ngay vào database. Người đã điểm danh quét lại chỉ hiện “Đã điểm danh lúc …”, không bíp. Người lạ kêu tiếng báo lỗi.
   *Hoặc* để học viên tự điểm danh: giảng viên mở buổi hôm nay, đọc/chiếu **Mã điểm danh hôm nay**; từng bạn đăng nhập tài khoản học viên (`svN.demo@erhms.local`) → **Điểm danh bằng mã** → nhập mã → **Quét khuôn mặt** → “bíp”.
5. Bấm **Xem & chốt điểm danh** → chọn trạng thái cho người chưa quét → **Lưu & hoàn tất**.
6. **Thống kê chuyên cần** → chọn lớp → xem tỷ lệ chuyên cần từng học viên, kết quả đủ/không đủ điều kiện → **Xuất Excel**.

Nếu đến giờ demo mà buổi 5 đã quá giờ (bị tính đi muộn), chạy câu `UPDATE` ở cuối script để dời buổi 5 về thời điểm hiện tại, hoặc chọn **Không tính đi muộn** trên màn quét.

Camera chỉ hoạt động khi mở web bằng `http://localhost:8082` (hoặc HTTPS). Lần đầu mở màn khuôn mặt, trình duyệt tải mô hình nhận diện khoảng 7 MB và hỏi quyền camera: chọn **Cho phép**.

## Cách hoạt động

**Trình duyệt** dùng [face-api.js](https://github.com/vladmandic/face-api) (`@vladmandic/face-api` 1.7.15, chạy trên TensorFlow.js): TinyFaceDetector tìm khuôn mặt, 68 điểm mốc để căn chỉnh, FaceRecognitionNet tạo **vector đặc trưng 128 chiều**. File mô hình nằm sẵn trong gói npm; plugin trong `G5_FE1/vite.config.js` phục vụ chúng tại `/face-models` khi chạy dev và chép vào `dist/face-models` khi build, nên không cần commit file nhị phân. Máy có WebGL thì chạy bằng GPU (vài chục ms mỗi lượt); không có WebGL thì chạy CPU (1–3 giây) và màn hình hiển thị cảnh báo. Khi tải mô hình, mỗi mạng được chạy thử một lần trên ảnh trống để WebGL biên dịch sẵn, nên lần quét hoặc lần chụp đầu tiên không bị khựng vài giây.

**Tư thế đầu** được ước lượng từ 68 điểm mốc (`G5_FE1/src/screens/face/facePose.js`, hàm thuần có kiểm thử): độ quay ngang theo vị trí mũi giữa hai đuôi mắt, độ ngẩng/cúi theo vị trí mũi giữa đường mắt và miệng (so với lúc nhìn thẳng của chính người đó), độ nghiêng theo đường nối hai mắt; độ nghiêng được trừ ra trước để đầu nghiêng không bị hiểu nhầm là quay.

**Máy chủ** giữ toàn bộ việc so khớp, phạm vi dữ liệu và ghi điểm danh:

- Mẫu khuôn mặt lưu trong `face_samples`: vector 128 số (512 byte) và ảnh cắt khuôn mặt JPEG nhỏ để xem lại. Trình duyệt không bao giờ nhận vector của học viên khác.
- Mỗi tài khoản chỉ đăng ký **một lần**: 5 góc chụp bằng camera hoặc 1 ảnh chân dung tải lên. Máy chủ từ chối mọi lượt đăng ký tiếp theo, từ chối bộ ảnh mà các góc không cùng một người, và từ chối khuôn mặt khớp với tài khoản khác trong ngưỡng so khớp. Mẫu đã lưu trước V49/V53 tiếp tục dùng để điểm danh.
- Khi điểm danh: chỉ so với học viên **đang học** của lớp có buổi đó. Học viên gần nhất phải có khoảng cách Euclid ≤ `FACE_MATCH_THRESHOLD` (mặc định 0,5) **và** cách người đứng thứ hai ít nhất `FACE_AMBIGUITY_MARGIN` (0,04); nếu không, hệ thống từ chối thay vì đoán sai người.
- Quét sau giờ bắt đầu + số phút cho phép (mặc định 15, chọn trên màn quét) ghi **Đi muộn**, ngược lại **Có mặt**. Học viên đã có/đi muộn không bị ghi đè; học viên đã bị đánh vắng trước đó được cập nhật khi đến muộn.
- Mỗi lần ghi nhận cập nhật `training_attendance` (`status`, `checked_in_at`, `check_in_method='FACE'`, `face_distance`) và tăng `version` của buổi học, nên form điểm danh thủ công mở từ trước phải tải lại thay vì ghi đè. Giảng viên sửa tay trạng thái của học viên thì `check_in_method` chuyển thành `MANUAL`.
- Buổi đã chốt điểm danh không nhận thêm lượt quét (HTTP 409).

**Màn quét** (của giảng viên và của học viên tự điểm danh) chọn khuôn mặt lớn nhất (gần camera nhất), yêu cầu khuôn mặt đủ rõ, đủ gần và **nhìn gần thẳng vào camera** (quay ngang ≤ ~27°, nghiêng ≤ 18°; nếu không thì nhắc “Nhìn thẳng vào camera”), chờ hai khung hình liên tiếp ổn định rồi gửi **trung bình vector của hai khung hình** (ổn định hơn từng khung riêng lẻ). Màn tự điểm danh của học viên chỉ nhận khi trước camera có đúng một người ở gần. Khuôn mặt vừa xử lý được ghi nhớ vài giây để không gửi lặp, giống máy quét mã vạch bỏ qua mã đang được giữ trước đầu đọc. Ngay khi máy chủ trả kết quả, khung quanh khuôn mặt trên camera đổi màu (xanh: đã điểm danh, vàng: mơ hồ, đỏ: không nhận ra) và hiện **tên · trạng thái** của học viên phía trên khuôn mặt. Âm thanh tạo bằng Web Audio (không cần file âm thanh); có nút tắt âm và chế độ toàn màn hình.

**Thống kê:** tỷ lệ chuyên cần = (có mặt + đi muộn) / tổng số buổi của lớp. Chuyên cần **không còn là điều kiện hoàn thành khóa học** (đã bỏ quy tắc 80%). Học viên vắng từ 3 buổi trở lên có tình trạng *Vắng nhiều*; cột *Email nhắc* cho biết số email nhắc đi học đã gửi (dấu * nghĩa là có email đang chờ gửi hoặc gửi lỗi).

**Email nhắc đi học:** mỗi khi giảng viên **chốt điểm danh** một buổi, hệ thống đếm số buổi *Vắng* (không tính vắng có phép) của từng học viên trong lớp. Khi chạm mốc 3, 4 và 5 buổi, học viên nhận một email nhắc (liệt kê các buổi đã vắng và buổi học tiếp theo) và một thông báo trong hệ thống; mỗi mốc chỉ nhắc một lần. Đổi mốc bằng biến môi trường `ATTENDANCE_REMINDER_ABSENCES` (ví dụ `3` hoặc `3,5`). Email được gửi nền 30 giây/lần và tự thử lại sau 5 phút nếu lỗi; cần cấu hình SMTP (`SMTP_USER`, `SMTP_PASSWORD`, …) thì email mới đi được. File Excel gồm hai sheet: *Hoc vien* và *Buoi hoc*.

## Phân quyền và phạm vi

| Vai trò | Đăng ký khuôn mặt | Điểm danh khuôn mặt / mã điểm danh | Thống kê |
| --- | --- | --- | --- |
| Tuyển sinh | Tài khoản học viên | — | — |
| Admin | — | — | — |
| Giảng viên | — | Buổi của lớp được phân công; xem, đổi, chiếu mã | Lớp được phân công |
| Quản lý học viên | — | — (chỉ xem điểm danh) | Lớp/học viên thuộc phạm vi |
| Học viên | — (không tự đăng ký để tránh điểm danh hộ) | Tự điểm danh bằng mã + khuôn mặt của chính mình | — |

V49 giới hạn quyền đăng ký khuôn mặt trong `role_function` cho Tuyển sinh. Giảng viên tiếp tục điểm danh cho lớp được phân công.

## API

| Thao tác | Endpoint |
| --- | --- |
| Danh sách học viên + số mẫu (`q`, `status=REGISTERED\|MISSING`, `classId`, `page`) | `GET /api/workspace/face/students` |
| Chi tiết mẫu của học viên | `GET /api/workspace/face/students/{studentId}` |
| Đăng ký (một lần) `{"samples":[{"pose":"FRONT\|LEFT\|RIGHT\|UP\|DOWN","descriptor":[128 số],"photo":"data:image/jpeg;base64,…","source":"CAMERA","score":0.93}, …]}`: đủ 5 góc từ `CAMERA`, hoặc đúng 1 mẫu `UPLOAD` (góc `FRONT`) | `POST /api/workspace/face/students/{studentId}/samples` |
| Ảnh cắt khuôn mặt | `GET /api/workspace/face/samples/{sampleId}/photo` |
| Buổi học trong ngày (`date=YYYY-MM-DD`) | `GET /api/workspace/face/sessions` |
| Thông tin buổi + danh sách học viên | `GET /api/workspace/face/sessions/{sessionId}` |
| Điểm danh `{"descriptor":[128 số],"lateAfterMinutes":15}` (`null` = không tính muộn) | `POST /api/workspace/face/sessions/{sessionId}/check-in` |
| Danh sách lớp / thống kê một lớp / xuất Excel | `GET /api/workspace/attendance-report[/{classId}[/export]]` |
| Giảng viên: mã hôm nay + số đã điểm danh (không tạo mới) | `GET /api/workspace/face/sessions/{sessionId}/code` |
| Giảng viên: hiện mã (tạo nếu chưa có) / đổi mã | `POST /api/workspace/face/sessions/{sessionId}/code[/regenerate]` |
| Học viên: buổi học hôm nay, đã đăng ký khuôn mặt chưa | `GET /api/workspace/self-check-in` |
| Học viên: kiểm tra mã `{"code":"K7M2QX"}` | `POST /api/workspace/self-check-in/code` |
| Học viên: điểm danh `{"code":"K7M2QX","descriptor":[128 số]}` | `POST /api/workspace/self-check-in` |

Kết quả điểm danh của giảng viên có `outcome`: `CHECKED_IN` (ghi nhận mới), `ALREADY` (đã điểm danh), `UNKNOWN` (không khớp ai trong lớp), `AMBIGUOUS` (giống nhiều người, từ chối). Kết quả của học viên: `OK` (mã đúng), `CHECKED_IN`, `ALREADY`, `WRONG_CODE`, `FACE_MISMATCH`, `NO_FACE`, `NOT_YET`, `ENDED`; vượt giới hạn thử trả HTTP 429. Các thao tác POST cần CSRF token như các API khác và được ghi nhật ký hệ thống.

## Dữ liệu (migration V40, V41, V49, V53)

- Bảng `face_samples(id, user_id, descriptor BYTEA, photo BYTEA, source, pose, detection_score, created_by, created_at)`. V53 thêm cột `pose` (`FRONT`, `LEFT`, `RIGHT`, `UP`, `DOWN`); mẫu tải lên trước đó được gán `FRONT`, mẫu camera cũ để trống và hiển thị là “Ảnh chân dung”.
- `training_attendance` thêm `checked_in_at`, `check_in_method` (`FACE` quét tại lớp / `SELF` học viên tự điểm danh / `MANUAL`), `face_distance`. Bản ghi cũ giữ nguyên với giá trị `NULL`.
- `session_check_in_codes(session_id, code, valid_on, created_by, created_at)`: mã của từng buổi, duy nhất trong ngày.
- `self_check_in_attempts(student_id, session_id, outcome, face_distance, created_at)`: lượt nhập sai mã, quét không khớp và điểm danh thành công.
- `m_function`/`role_function` thêm `FaceEnrollment`, `FaceAttendance`, `AttendanceReport`, `StudentCheckIn`; tăng `permission_revision`.
- Không tạo sẵn khuôn mặt hay dữ liệu điểm danh. Tài khoản có mẫu khuôn mặt hoặc lịch sử tự điểm danh không xóa được (giữ lịch sử như các dữ liệu nghiệp vụ khác).

Cấu hình trong `application.yml` (`app.face.*`) hoặc biến môi trường `FACE_MATCH_THRESHOLD` (0,3–0,7; nhỏ hơn là chặt hơn) và `FACE_AMBIGUITY_MARGIN`.

## Lưu ý khi sử dụng

- Đăng ký ở nơi đủ sáng, không ngược sáng; học viên bỏ khẩu trang, kính râm, mũ che mặt. Chỉ để học viên cần đăng ký đứng gần camera. Kiểm tra 5 ảnh đúng học viên trước khi lưu.
- Hệ thống **không chống giả mạo bằng ảnh** (không kiểm tra người thật/liveness): giảng viên cần quan sát màn quét. Với tự điểm danh bằng mã, học viên vắng mặt vẫn có thể được bạn gửi mã rồi giơ ảnh **của chính mình** trước camera. Có thể giảm rủi ro bằng cách đổi mã sát giờ và đối chiếu số người tự điểm danh với sĩ số thực tế trước khi chốt. Muốn dùng thực tế thì nên bổ sung kiểm tra chớp mắt.
- Ảnh trả về với `Cache-Control: private, no-store`. Tuyển sinh xem mẫu đã đăng ký, giảng viên xem ảnh của học viên thuộc lớp được phân công trên màn điểm danh.

## Kiểm tra

- `FaceAttendanceIntegrationTest`: phạm vi đăng ký theo vai trò, từ chối mẫu khác người hoặc trùng người khác, ảnh/vector không hợp lệ, xem/xóa ảnh; đăng ký camera phải đủ 5 góc khác nhau của cùng một người, cùng một nguồn, lưu và trả về theo thứ tự góc, ảnh đại diện là ảnh nhìn thẳng, không đăng ký lại được; điểm danh có mặt/đi muộn/không tính muộn, quét lặp, người lạ, trường hợp mơ hồ, buổi đã chốt, sai lớp/sai vai trò, sửa tay chuyển sang `MANUAL`; thống kê học viên vắng nhiều, xuất Excel.
- `SelfCheckInIntegrationTest`: mã mỗi buổi chỉ trong ngày, đổi mã, phân quyền giảng viên; học viên nhập mã (chữ thường, có dấu cách vẫn nhận), quét mặt chính mình thành công, mặt người khác bị từ chối, học viên ngoài lớp/không có mẫu, ngoài giờ học, đi muộn, giới hạn nhập sai mã và quét không khớp. `SelfCheckInRulesTest`: khung giờ mở điểm danh, bảng ký tự và chuẩn hóa mã.
- `FreshDatabaseMigrationTest`, `AdminWorkspaceIntegrationTest`, `ScreenWorkflowIntegrationTest` cập nhật theo V40, V41 và bốn màn mới.
- Frontend: `tests/faceAttendance.test.js` (khoảng cách vector, chọn khuôn mặt, bộ nhớ lượt quét gần đây, âm báo/thông báo, chuẩn hóa mã, phân quyền màn hình), `tests/facePose.test.js` (tư thế đầu trên mô hình khuôn mặt 3D quay theo từng góc: nhìn thẳng, quay trái/phải, ngẩng/cúi so với người đó, đầu nghiêng không bị hiểu là quay; điều kiện khung hình; chỉ tính người ở gần; giữ đúng khuôn mặt khi phân tích lại khung hình; trung bình vector) và `tests/screenAccess.test.js`.
- Đã chạy thử trên trình duyệt với camera giả phát lần lượt 5 góc: đăng ký tự chụp đủ 5 góc và lưu, giảng viên quét nhận đúng học viên (khung xanh kèm tên), học viên tự điểm danh bằng mã trên màn hình điện thoại.
