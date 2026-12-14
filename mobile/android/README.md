# Gantilo Android kabuğu (ince WebView + push + widget)

Bu uygulama ağır bir native uygulama değildir: tek aktiviteli bir WebView kabuğu
mevcut `https://gantilo.com` web uygulamasını açar. Üzerine eklenenler sadece:

- FCM cihaz token'ını sunucuya kaydeder (`POST /api/devices`)
- Push bildirimi alınca sistem bildirimi gösterir, tıklanınca WebView'ı ilgili sayfada açar
- Ana ekran widget'ına okunmamış sayısı + son bildirim özetini yazar
- Çıkışta (web JS köprüsüyle) cihaz kaydını siler

Oturum cookie'si WebView'da kalıcı tutulur; uygulamayı kapatıp açmak girişi düşürmez.

## Kurulum — Android Studio'suz (GitHub Actions, önerilen)

Local'e hiçbir şey kurmadan APK'yı GitHub bulutu derler:

1. Firebase'de Android uygulaması oluştur (`com.gantilo.app`), `google-services.json` indir.
2. Repoya push et. GitHub'da **Settings > Secrets and variables > Actions** altında
   `GOOGLE_SERVICES_JSON_B64` secret'ı ekle. Değeri PowerShell ile üret:
   `[Convert]::ToBase64String([IO.File]::ReadAllBytes('google-services.json'))`
   (Secret tanımlamazsan da derleme çalışır; o APK'da push kapalı olur.)
3. **Actions** sekmesinde "Android APK (debug)" workflow'unu **Run workflow** ile başlat
   (veya `mobile/android` altına push yap, otomatik tetiklenir).
4. Bitince run sayfasındaki **gantilo-debug-apk** artifact'ını indir, APK'yı telefonuna
   kur (bilinmeyen kaynaklara izin isteyebilir). Debug APK, debug sertifikasıyla imzalıdır.

İlk derleme Gradle/indirme yüzünden ~10-15 dk sürebilir; sonrakiler cache ile daha hızlı.

## Kurulum — Android Studio ile

1. **Android Studio kur** (bu repoya SDK dahil değildir; `mobile/android` klasörünü
   Android Studio'da "Open" ile aç. Gradle Wrapper otomatik iner; istenirse
   *File > Sync* ile wrapper oluştur.)
2. **Firebase projesi oluştur** (https://console.firebase.google.com):
   - Proje adı: `gantilo` (önerilen)
   - *Add app > Android*, paket adı: `com.gantilo.app`
   - `google-services.json` dosyasını indirip `app/google-services.json` yoluna koy.
     Dosya yoksa uygulama yine derlenir ve WebView olarak çalışır; push devre dışı kalır.
3. **Sunucu tarafı**: Firebase *Project settings > Service accounts > Generate new
   private key* ile JSON'u indir, sunucuda repo dışına koy ve env'i tanımla:
   ```
   FIREBASE_SERVICE_ACCOUNT_JSON=/var/secrets/gantilo-firebase.json
   ```
   Anahtarı **asla repoya commit etme** (bkz. `.gitignore`).
4. Çalıştır:
   - Emulator: `Run` (debug sürüm `http://10.0.2.2:5000/`'e gider; önce `node server/index.js` başlat)
   - Gerçek cihaz: USB ile bağla ve `Run` (debug yine 10.0.2.2 kullanır — gerçek cihazda
     telefonun LAN IP'si gerekebilir; release sürüm doğrudan `https://gantilo.com` kullanır)
5. Android 13+ cihazlarda ilk açılışta bildirim izni sorulur; kabul et.
6. Test: Web'de başka bir kullanıcıyla kendine görev ata → telefonuna push düşmeli,
   ana ekran widget'ı güncellenmeli, bildirime tıklayınca görev sayfası açılmalı.

## Hızlı geliştirme döngüsü (tünel ile, APK rendersız)

Web kodunu değiştirip her seferinde APK derlemek yerine **debug APK**'yı
tünel adresine çevirebilirsin:

1. Ana repoda `.\scripts\dev-tunnel.ps1` çalıştır (gerekirse sunucuyu da başlatır,
   cloudflared quick tunnel açar, adresi basar). Aynı Wi-Fi'daysan `-LanOnly` yeter.
2. Telefonda uygulama kurulu olsun; uygulamaya **uzun bas** → tünel adresini yapıştır → Tamam.
   (Alternatif, sadece debug build: `adb shell am start -W -n com.gantilo.app/.MainActivity --es debug_url <adres>`)
3. Artık web kod değişikliği = uygulamaya geri dönmek (özel adres aktifken açışta sayfa yenilenir).
   Oturum adrese özgü olduğu için yeni tünel adresinde bir kez giriş yapman gerekir.
   İşin bitince uzun bas → **Sıfırla**: uygulama varsayılan adresine döner.

Uzun-bas ile adres değiştirme her build'de çalışır (fiziksel etkileşim gerektirir;
başka uygulamalar bu pencereyi açamaz), adb intent override sadece debug build'dedir.
Native (Kotlin) değişiklikleri yine APK derlemesi ister. Tünel kapanırsa özel adrese
ulaşılamaz; bilgisayarı kapatmadan önce **scriptin gösterdiği adresi sıfırlamayı** unutma.

## Bilinen sınırlar

- **Google ile giriş** WebView içinde tamamlanamaz (Google gömülü tarayıcıyı engeller):
  kabuk, farklı host'lu istekleri sistem tarayıcısına devreder. OAuth dönüşünün
  cookie senkronu ayrıca test edilmelidir; ilk sürümde e-posta+şifre girişi esastır.
- Widget verisi push özetinden gelir; uzun süre bildirim gelmezse eski özeti gösterir.
- Apple (iOS/watchOS) bu kabuğa dahil değildir; aynı backend `ios` platformunu da
  kabul eder, APNs kolu Apple fazında eklenecektir.

## Backend uçları (bu kabuğun kullandığı)

- `POST /api/devices` — `{token, platform}` (oturum cookie + `X-Ganti-Request`)
- `DELETE /api/devices` — `{token}` çıkışta cihaz kaydını siler
