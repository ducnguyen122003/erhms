const field = (key, label, maxLength, type = 'text', options = {}) => ({key, label, maxLength, type, ...options});

export const studentProfileGroups = [
 {title: 'Định danh', fields: [
  field('studentCode', 'Mã học viên', 40, 'text', {readOnly: true}),
  field('familyName', 'Họ', 120),
  field('middleName', 'Tên đệm', 120),
  field('givenName', 'Tên', 120, 'text', {required: true}),
  field('dateOfBirth', 'Ngày sinh', 40, 'date', {required: true}),
  field('gender', 'Giới tính', 40, 'select', {source: ['Nam', 'Nữ', 'Khác']}),
  field('ethnicity', 'Dân tộc', 100),
  field('religion', 'Tôn giáo', 100),
  field('nationality', 'Quốc tịch', 100),
 ]},
 {title: 'Cá nhân và liên hệ', fields: [
  field('email', 'Email đăng nhập', 190, 'email', {readOnly: true}),
  field('alternateEmail', 'Email khác', 190, 'email'),
  field('phone', 'Số điện thoại', 20, 'tel', {required: true}),
  field('homePhone', 'Điện thoại nhà', 20, 'tel'),
  field('address', 'Địa chỉ', 500, 'textarea', {required: true}),
  field('province', 'Tỉnh/Thành phố', 120),
  field('ward', 'Phường/Xã', 120),
 ]},
 {title: 'CMND/CCCD và hộ chiếu', fields: [
  field('identityNumber', 'Số CMND/CCCD', 40),
  field('identityIssuedOn', 'Ngày cấp', 40, 'date'),
  field('identityIssuePlace', 'Nơi cấp', 255),
  field('passportNumber', 'Số hộ chiếu', 40),
  field('passportExpiresOn', 'Ngày hết hạn hộ chiếu', 40, 'date'),
 ]},
 {title: 'Phụ huynh', fields: [
  field('parentName', 'Họ tên phụ huynh', 120),
  field('parentOccupation', 'Nghề nghiệp', 120),
  field('parentWorkplace', 'Nơi làm việc', 255),
  field('parentPhone', 'Điện thoại phụ huynh', 20, 'tel'),
  field('parentEmail', 'Email phụ huynh', 190, 'email'),
  field('parentAddress', 'Địa chỉ phụ huynh', 500, 'textarea'),
 ]},
 {title: 'Thông tin đào tạo', fields: [
  field('campus', 'Cơ sở', 120),
  field('major', 'Ngành / chuyên môn', 160),
  field('cohort', 'Khóa tuyển sinh', 40),
 ], summary: true},
 {title: 'Liên hệ khẩn cấp', fields: [
  field('emergencyName', 'Họ tên người liên hệ', 120),
  field('emergencyPhone', 'Điện thoại khẩn cấp', 20, 'tel'),
 ], optional: true},
];

export function studentNameParts(record) {
 const fullName = (record.fullName || record.name || '').trim();
 const {familyName = '', middleName = '', givenName = ''} = record;
 if (givenName && [familyName, middleName, givenName].filter(Boolean).join(' ') === fullName) {
  return {familyName, middleName, givenName};
 }
 const words = fullName.split(/\s+/);
 return {
  familyName: words.length > 1 ? words[0] : '',
  middleName: words.slice(1, -1).join(' '),
  givenName: words.at(-1),
 };
}
