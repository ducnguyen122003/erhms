# Kế hoạch lớp học theo năm

Học vụ (vai trò MANAGER) vào **Lớp học & giảng viên → Tạo lớp học** và chọn một trong bốn khóa cố định. Biểu mẫu gồm năm kế hoạch, giảng viên, sĩ số, phòng học, ngày khai giảng và ngày kết thúc. Các thứ học trong tuần cùng giờ bắt đầu/kết thúc tạo thành lịch cố định của lớp. Hệ thống sinh tất cả buổi học trong khoảng ngày đã chọn và kiểm tra trùng lớp, phòng, giảng viên trước khi lưu.

Danh sách cố định gồm Sửa chữa máy tính Laptop chuyên nghiệp (mã LT, 4 tháng, 14.200.000 đ), Sửa chữa máy tính PC & máy in (mã PC, 4 tháng, 13.000.000 đ), Sửa chữa Điện tử (mã DT, 6 tháng, 11.480.000 đ) và Sửa chữa Điện lạnh & Inverter (mã DL, 6 tháng, 21.900.000 đ). Tên, thời lượng và học phí gốc lấy từ cấu hình hệ thống. Học phí thỏa thuận được quản lý trong từng hợp đồng.

Các mục quản trị ngành nghề, danh mục khóa học và danh sách lớp của admin được thay bằng chức năng cấu hình lịch học theo khóa. Giảng viên được chọn từ tài khoản giảng viên đang hoạt động. Mọi QLHV được cấp quyền xem kế hoạch lớp của bốn khóa, kể cả kế hoạch đã gắn QLHV trước đây. Hợp đồng thuộc QLHV lập hồ sơ và quyền xem thông tin học viên được kiểm tra riêng.

Năm kế hoạch là năm khai giảng; lớp có thể học tiếp sang năm sau, tối đa 366 ngày. Mỗi năm có kế hoạch riêng, không tự tạo lớp cho các năm tiếp theo. Danh sách lớp hỗ trợ lọc theo năm.

Sau khi tạo, ngày khai giảng, ngày kết thúc, khóa đào tạo, phòng, các thứ học và giờ học được cố định. Admin có thể điều chỉnh giảng viên, sĩ số, trạng thái kèm lý do; việc đổi giảng viên vẫn kiểm tra xung đột. Kế hoạch chưa có hợp đồng giữ chỗ hoặc học viên có thể hủy để lập lại. Lịch cũ chưa thuộc kế hoạch cố định chỉ được admin duy trì, QLHV xem lịch và quản lý học viên.

QLHV chọn lớp khi lập hợp đồng. Lớp phải thuộc đúng khóa, có lịch đã chốt, còn hoạt động và còn chỗ. Ngày bắt đầu, ngày kết thúc và ngày khai giảng trong bản PDF lấy từ lớp.

Mỗi hợp đồng chưa hủy, kể cả bản nháp, giữ một chỗ trong lớp. Học viên đã vào lớp không bị tính chỗ hai lần nếu hợp đồng đã giữ chỗ; học viên cũ chưa có hợp đồng liên kết lớp vẫn được tính vào sĩ số. Đổi lớp trong hợp đồng bản nháp kiểm tra lại chỗ trống. Hợp đồng đã gửi ký không được đổi lớp qua chức năng sửa bản nháp.

Khi kế toán xác nhận đủ học phí, hệ thống dùng chỗ đã giữ để tự xếp học viên vào lớp trên hợp đồng. Giảng viên được phân công thấy học viên trong danh sách điểm danh và sổ điểm. Bản cập nhật V33 cũng tự xếp cho học viên đã được xác nhận đủ học phí từ trước nếu hợp đồng có lớp hợp lệ và học viên có thể vào lớp. Bill chờ đối chiếu, học phí còn thiếu và tiền cọc không kích hoạt xếp lớp. QLHV xử lý hợp đồng cũ chưa liên kết lớp hoặc hồ sơ có điều kiện xếp lớp cần kiểm tra.

Migration V29 thêm kế hoạch năm và liên kết lớp trên hợp đồng. V30 bổ sung bốn khóa cố định và màn **Cấu hình lịch học theo khóa** của Admin. V47 chuyển quyền `AddClass` sang Học vụ. V60 cố định mã, thời lượng, học phí của bốn khóa và tạo lại khóa nào bị thiếu trong CSDL.

## Theo dõi lớp học (QLHV)

QLHV có mục menu **Theo dõi lớp học** riêng, tách khỏi **Lớp học & giảng viên** (nơi tạo và điều chỉnh lớp). Màn danh sách chỉ để xem, không có nút tạo lớp. Mở một lớp sẽ vào **Thông tin lớp & học viên**: thông tin lớp, tổng quan sĩ số, số buổi đã chốt điểm danh, tỷ lệ có mặt và điểm tổng kết trung bình, cùng bảng từng học viên gồm số buổi có mặt trên số buổi đã chốt (muộn, vắng, có phép), điểm kiểm tra lần 1, lần 2, cuối kỳ và tổng kết (30/30/40, Đạt khi tổng kết từ 5 và cuối kỳ trên 4). Chỉ hiện điểm đã công bố; học viên có mặt dưới 80% số buổi đã chốt được tô đỏ. Nút **Chi tiết** mở hồ sơ, bảng điểm và lịch điểm danh từng buổi của học viên trong lớp. Danh sách học viên ở **Chi tiết lớp học** chỉ còn mã, tên và trạng thái, kèm nút **Theo dõi điểm danh & điểm** chuyển sang màn theo dõi. Migration V61 thêm hai chức năng `ListClassProgress`, `ClassProgressDetail` và cấp cho QLHV.
