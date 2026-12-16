# CHIP Bildirim Uygulaması (Android)

Bu proje, Firebase Cloud Messaging (FCM) aracılığıyla arka planda gelen çağrı bildirimlerini sesli olarak ileten Android uygulamasıdır.

## GitHub Üzerinden Otomatik APK Üretme Adımları

1. GitHub hesabınızda **Private (Özel)** bir yeni depo (repository) oluşturun (örneğin: `chip-notifier`).
2. Bu `.zip` dosyasını bilgisayarınızda bir klasöre çıkarın.
3. GitHub deponuzda **Add file > Upload files** seçeneğine tıklayın ve çıkardığınız klasörün içindeki tüm dosya ve klasörleri (`.github` klasörü dahil) sürükleyip yükleyin, ardından **Commit changes** butonuna basın.
4. Deponuzun üst menüsünden **Actions** sekmesine girin.
5. **Build Android APK** iş akışının tamamlanmasını bekleyin (yaklaşık 2-3 dakika sürer).
6. Tamamlanan iş akışının içine girip en alttaki **Artifacts** bölümünden **`chip-notifier-apk`** dosyasını indirin ve içindeki `app-debug.apk` dosyasını telefonunuza kurun.

## Kurulum Sonrası Telefon Ayarları

1. Uygulamayı açıp bildirim iznini onaylayın ve kullanıcı adı / şifrenizle giriş yapın.
2. Telefonun **Ayarlar > Uygulamalar > CHIP Moda** bölümünden:
   - **Pil Tasarrufu:** `Kısıtlama yok`
   - **Otomatik Başlatma** (Xiaomi/Redmi cihazlarda): `Açık`
   olarak ayarlayın.
