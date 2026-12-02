@echo off
rem Nhap danh sach hoc vien tu file Excel vao CSDL dang cau hinh cho backend (mac dinh localhost:5432/erhms).
rem File can cac cot: Ma hoc vien, Ho va ten, Ngay sinh, Gioi tinh, Dia chi, So dien thoai, Email, CCCD.
rem Moi hoc vien: tai khoan (mat khau 12312345), ho so, hop dong da ky, hoc phi + coc da xac nhan, xep lop, bo kit.
rem Lop moi: toi da 30 hoc vien/lop, moi lop mot giang vien moi, khai giang thu Hai tuan sau.
rem Them --erhms.import.dry-run=true de chay thu (khong ghi du lieu). Nhap lai cung file se khong lam gi.
if "%~1"=="" (
  echo Cach dung: IMPORT_HOC_VIEN.bat "duong-dan\danh-sach.xlsx" [tham so them]
  pause
  exit /b 1
)
cd /d "%~dp0G5_BE"
call mvn spring-boot:run -Dspring-boot.run.profiles=import -Dspring-boot.run.arguments="--server.port=0 --erhms.import.students-file=%~f1 %~2 %~3 %~4"
pause
