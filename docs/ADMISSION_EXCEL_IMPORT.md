# Nhập học sinh đăng ký tư vấn từ Excel

Tại dashboard **Tư vấn & tiếp nhận hồ sơ** (`/screens/ListAdmissionApplication`), nhân viên tuyển sinh có quyền mở màn hình sẽ thấy hai nút **Tải mẫu Excel** và **Nhập từ Excel**. Dashboard **Hoàn tất thủ tục nhập học** chỉ nhận hồ sơ đã đủ giấy tờ từ luồng gửi/bổ sung PDF, không có nhập Excel. Xem [ADMISSION_DASHBOARDS.md](ADMISSION_DASHBOARDS.md).

Có thể dùng ngay [file Excel mẫu trong dự án](templates/mau-nhap-hoc-sinh.xlsx). Nút tải mẫu trên giao diện luôn tạo mẫu theo phiên bản backend đang chạy.

1. Bấm **Tải mẫu Excel** để tải `mau-nhap-hoc-sinh.xlsx`.
2. Điền dữ liệu vào sheet **Hoc sinh**, từ dòng 2. Giữ nguyên hàng tiêu đề. Sheet **Huong dan** có hướng dẫn và ví dụ; dữ liệu ví dụ không được nhập vào hệ thống.
3. Bấm **Nhập từ Excel**, chọn file đã điền và bấm **Nhập danh sách**.
4. Khi thành công, danh sách và số liệu được tải lại, bộ lọc được xóa để hiển thị các hồ sơ mới ở trạng thái **Mới tiếp nhận**.

| Cột | Quy tắc |
| --- | --- |
| Họ và tên (*) | Bắt buộc, 2–120 ký tự. |
| Số điện thoại (*) | Bắt buộc, số Việt Nam bắt đầu bằng `0`, `84` hoặc `+84`. Giữ định dạng Text để không mất số `0` đầu. |
| Email (*) | Bắt buộc, đúng định dạng, tối đa 190 ký tự. Không trùng trong file, tài khoản hoặc hồ sơ chưa kết thúc bằng Không tiếp tục đăng ký. |
| Khóa quan tâm (*) | Bắt buộc, tối đa 255 ký tự. |
| Thời gian liên hệ | Chọn Bất kỳ, Buổi sáng hoặc Buổi chiều. Để trống được hiểu là Bất kỳ. |
| Nội dung tư vấn | Không bắt buộc, tối đa 2.000 ký tự. |

Mỗi file phải là `.xlsx`, tối đa **2 MB** và **500 học sinh**. Bỏ qua các dòng trống. Không nhập công thức vào ô dữ liệu; hãy dán giá trị văn bản. Mẫu để trống phần nhập dữ liệu để tránh tạo nhầm hồ sơ ví dụ.

Toàn bộ file được kiểm tra trước khi lưu. Nếu có dòng sai, email trùng hoặc hồ sơ trùng, hệ thống trả lỗi kèm số dòng Excel và không lưu dòng nào. Email được bỏ khoảng trắng đầu/cuối và chuyển về chữ thường trước khi so sánh; kiểm tra cả hồ sơ tư vấn/tuyển sinh, học viên nhập trực tiếp bằng Excel và tài khoản hiện có, không giới hạn theo người phụ trách. Lỗi email được trả tại `fields.row.<dòng>.email`.

Khi kiểm tra email và bộ họ tên–số điện thoại–khóa quan tâm trong database, bỏ qua hồ sơ ở trạng thái **Không tiếp tục đăng ký** (`NOT_PROCEEDING`). Học viên quay lại sẽ được tạo **hồ sơ mới**, mã mới, trạng thái **Mới tiếp nhận**; hồ sơ đã dừng và lịch sử được giữ nguyên, không mở lại hay ghi đè. Hồ sơ trùng còn hoạt động, email tài khoản và các dòng trùng trong cùng file vẫn bị chặn. Hồ sơ chưa có kết quả tư vấn được xem là Mới tiếp nhận và vẫn tham gia kiểm tra trùng.

Mẫu cũ có tiêu đề cột `Email` vẫn được nhận, nhưng dữ liệu email là bắt buộc và phải đáp ứng quy tắc không trùng như mẫu mới.

Chức năng tạo hồ sơ đăng ký tư vấn, không tự tạo tài khoản đăng nhập cho học sinh.

## Nhập học viên đã chốt khóa học (đã xong bước tư vấn)

Dùng khi học viên đã được tư vấn ngoài hệ thống và đã chọn khóa học. Tại tab **Hẹn nộp hồ sơ** (`/screens/ListAdmissionApplication`, tab `appointments`), nhân viên tuyển sinh có quyền ghi nhận tư vấn (`AdmissionConsultation`) thấy hai nút **Tải mẫu Excel** và **Nhập học viên đã chốt khóa**.

1. Bấm **Tải mẫu Excel** để tải `mau-nhap-hoc-vien-da-chot-khoa.xlsx`. Luôn tải mẫu từ giao diện: sheet **Lop hoc** liệt kê các lớp đang nhận học viên tại thời điểm tải (lớp đã chốt kế hoạch, còn chỗ), kèm khóa học, ngày khai giảng, lịch học, phòng và số chỗ trống.
2. Điền sheet **Hoc vien** từ dòng 2, giữ nguyên hàng tiêu đề và 7 cột A–G. Sheet **Huong dan** có hướng dẫn và ví dụ.
3. Bấm **Nhập học viên đã chốt khóa**, chọn file và bấm **Nhập danh sách**.
4. Mỗi dòng tạo một hồ sơ ở **Hẹn nộp hồ sơ**, giao cho người nhập, như khi ghi nhận kết quả tư vấn “Hẹn nộp hồ sơ” (kênh Trực tiếp). Lịch sử tư vấn ghi rõ “Nhập từ Excel”, khóa học, ngày hẹn, lớp dự kiến và ghi chú.
5. Bước tiếp theo chỉ còn: **Giấy tờ hồ sơ** để tải đủ 6 loại giấy tờ PDF, rồi **Tạo tài khoản học viên**.

| Cột | Quy tắc |
| --- | --- |
| Họ và tên (*) | Bắt buộc, 2–120 ký tự. |
| Số điện thoại (*) | Bắt buộc, số Việt Nam bắt đầu bằng `0`, `84` hoặc `+84`; giữ định dạng Text. |
| Email (*) | Bắt buộc, đuôi `@gmail.com` (dùng để gửi tài khoản đăng nhập). Không trùng trong file, tài khoản hoặc hồ sơ đang xử lý. |
| Khóa học đăng ký (*) | Chọn 1 trong 4 khóa học cố định; nhận cả tên cũ của khóa và khác biệt hoa/thường, khoảng trắng. |
| Mã lớp dự kiến | Không bắt buộc. Mã lớp ở sheet Lop hoc, phải còn nhận học viên và thuộc đúng khóa học đăng ký. |
| Ngày hẹn nộp hồ sơ | Không bắt buộc, `dd/mm/yyyy` (hoặc ô ngày của Excel), không trước hôm nay. Để trống là hôm nay. |
| Ghi chú tư vấn | Không bắt buộc, tối đa 1.000 ký tự. |

Kiểm tra trùng giống mẫu nhập hồ sơ mới: email, và bộ họ tên–số điện thoại–khóa học (so cả khóa quan tâm và khóa học đăng ký của hồ sơ cũ). Hồ sơ **Không tiếp tục đăng ký** không tính là trùng. Học viên đã có hồ sơ đang xử lý thì mở hồ sơ đó để ghi nhận tư vấn, không nhập lại. Có lỗi thì không lưu dòng nào; lỗi trả tại `fields.row.<dòng>.<trường>` với trường `fullName`, `phone`, `email`, `enrollmentCourse`, `preferredClass`, `documentDueOn`, `notes` hoặc `file`.

Chức năng không tạo tài khoản, hợp đồng hay xếp lớp; lớp dự kiến không giữ chỗ (giống bước tư vấn).

## API và triển khai

- `GET /api/workspace/admissions/import-template`: tải file mẫu Excel có hướng dẫn.
- `POST /api/workspace/admissions/import`: gửi multipart với trường `file`; yêu cầu phiên đăng nhập, quyền màn hình, vai trò tuyển sinh và CSRF như các thao tác khác.
- Thành công trả `{ importedCount, notice }`; lỗi dữ liệu trả thông báo và `fields` theo dòng/cột.
- `GET /api/workspace/admissions/consulted/import-template` và `POST /api/workspace/admissions/consulted/import`: mẫu và nhập học viên đã chốt khóa học; cần thêm quyền ghi nhận tư vấn (`AdmissionConsultation`). Nhật ký thao tác ghi `WORKFLOW_ADMISSIONS_CONSULTED_IMPORT`.
- Danh sách trả thêm `canImport` (tab tiếp nhận) và `canImportConsulted` (tab Hẹn nộp hồ sơ) để giao diện hiển thị chức năng theo quyền.

Khởi động lại backend sau khi cập nhật để nhận API và thư viện xử lý Excel mới. Frontend đang chạy Vite sẽ cập nhật mã; bản triển khai cần build lại. Không cần migration database cho chức năng này.
