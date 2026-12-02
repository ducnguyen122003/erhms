@echo off
rem Web quan ly qua HTTPS (chung chi tu ky) de dien thoai cung mang Wi-Fi mo duoc camera:
rem   https://<IP-cua-laptop>:8082  ->  chon "Nang cao" / "Advanced" -> "Tiep tuc" de bo qua canh bao chung chi.
cd /d "G5_FE1"

npm run dev:https

pause
