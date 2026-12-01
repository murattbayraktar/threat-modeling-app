# Dijital Asistan ile Para Transferi – Tasarım Dokümanı

## 1. Amaç

Müşteriler mobil uygulamadaki yapay zekâ asistanına yazarak soru sorabilecek ve para transferi başlatabilecektir. Operasyon ekibi asistan ayarlarını bir yönetim panelinden değiştirecektir.

## 2. Bileşenler

- Mobil Uygulama: Müşterilerin kullandığı mobil bankacılık uygulaması, internet üzerinden erişilir.
- Giriş ve OTP Servisi: İnternete açık REST API; parola ve SMS ile gönderilen tek kullanımlık kod ile oturum açılır, JWT üretilir.
- LLM Asistan Servisi: İnternete açık REST API; müşteri mesajını işler, JWT ile kimlik doğrulama yapılır.
- Dış LLM Sağlayıcı: Üçüncü taraf sağlayıcının dil modeli hizmeti.
- Para Transferi Servisi: İç ağda çalışan servis; havale ve EFT işlemlerini yürütür.
- Limit Kontrol Servisi: İç ağda çalışan servis; günlük transfer limitini denetler.
- Kart Veritabanı: İç ağdaki veritabanı; kart numarası ve müşteri bilgisi tutulur.
- Yönetim Paneli: İç ağdaki web uygulaması; operasyon ekibi asistan talimatlarını düzenler, SSO ile giriş yapılır.
- Çekirdek Bankacılık: Transferleri işleyen çekirdek bankacılık sistemi.

## 3. Veri akışları

- Mobil Uygulama → Giriş ve OTP Servisi: Parola ve tek kullanımlık kod HTTPS ile gönderilir.
- Mobil Uygulama → LLM Asistan Servisi: Müşteri mesajı ve transfer isteği HTTPS ile JWT kullanılarak iletilir.
- LLM Asistan Servisi → Dış LLM Sağlayıcı: Müşteri mesajı ve hesap bakiyesi HTTPS ile API anahtarı kullanılarak gönderilir.
- LLM Asistan Servisi → Para Transferi Servisi: Transfer talimatı REST ile iletilir.
- Para Transferi Servisi → Limit Kontrol Servisi: Tutar ve müşteri bilgisi REST ile gönderilir.
- Para Transferi Servisi → Kart Veritabanı: Kart ve işlem kayıtları JDBC ile okunur.
- Para Transferi Servisi → Çekirdek Bankacılık: Transfer ödeme mesajı olarak servis hesabı ile gönderilir.
- Yönetim Paneli → LLM Asistan Servisi: Asistan talimatları HTTPS ile güncellenir.
