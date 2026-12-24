# Nova IPTV Android uygulaması

Nova sitesini tam ekran, cihaza uygun bir uygulama olarak açar. Arayüz ve hesap işleri sunucudaki siteden gelir;
site güncellenince uygulama da güncellenmiş olur (APK'yı yeniden kurmana gerek kalmaz).

**Desteklenen cihazlar:** Android 5.0 (API 21) ve üstü: telefon, tablet, Android TV / Google TV kutuları.
Android 4.x desteklenmez: o sürümlerin içindeki tarayıcı motoru HLS/DASH yayınlarını oynatamaz.
Cihazdaki *Android System WebView* (ya da Chrome) Play Store'dan güncel tutulmalı.

**Uygulamanın eklediği şeyler:** tam ekran video + otomatik yatay, ekran kapanmaz, geri tuşu (sayfa geri → çıkmak için iki kez bas),
pencere içinde pencere (PiP, Android 8+), sayfa yüklenirken ince ilerleme çubuğu, internet geri gelince otomatik yenileme, ayarlar (yatay kilit / PiP / ekran açık kalsın: profil menüsü → *Uygulama ayarları*), yeni cihaz türü seçimi (telefon/TV, ilk açılışta sorulur), QR kamera tarama, çökme kaydı (çökerse sonraki açılışta hata metni gösterilir), sürüm bildirimi, arka planda ses (bildirimden durdurulur; Android 13+ ilk açılışta bildirim izni ister), uzaktan kumanda tuşları (kanal +/−, oynat/duraklat), Android TV ana ekranında simge,
http:// ve https:// sunucular, dosya seçici (M3U yükleme), bağlantı koparsa "Tekrar dene" ekranı, sunucu adresini sonradan değiştirme
(profil menüsü → *Sunucuyu değiştir*).

**1.7.0:** WebView (Chrome 85 altı) eskiyse açılışta bir kez uyarır ve Play Store güncelleme sayfasını açar; `NovaApp.webView()` köprüsü; site tarafında Tarayıcı/cihaz testi sayfası (`/tani.html`).

**1.6.0:** QR tarama ekranı yenilendi: dikey, sitede seçili temanın renkleri, yuvarlak çerçeve + tarama çizgisi, fener ve "kodu elle gireceğim" düğmesi.

**1.5.1:** QR kamera ekranı artık dikey (telefonu yatay tutmak gerekmez).

**1.5.0:** düşük RAM'li cihazı (≤ 3 GB ya da Android'in "düşük RAM" işareti) tanıyıp siteyi *Hafif mod*da açar; geri tuşu önce sitedeki açık pencereyi / tam ekranı kapatır, sonra sayfa geri / çıkış.

## APK'yı üretmek

### Yöntem 1 — GitHub (bilgisayar gerekmez, telefondan da olur)
1. github.com'da (ücretsiz) yeni bir **private** depo oluştur.
2. Bu klasörün **içindekileri** (`.github` klasörü dahil) depoya yükle (web arayüzünde *Add file → Upload files*; gizli `.github` klasörünü de seçtiğinden emin ol).
3. Depoda **Actions** sekmesi → **APK derle** → **Run workflow**. 3-5 dakika sürer.
4. Bitince çalışmanın sayfasındaki **Artifacts** bölümünden `Nova-IPTV-apk` dosyasını indir (zip içinde `Nova-IPTV.apk`).

### Yöntem 2 — Android Studio
Klasörü *Open* ile aç, **Build → Build Bundle(s) / APK(s) → Build APK(s)**. Çıktı: `app/build/outputs/apk/release/app-release.apk`.
Komut satırı: `./gradlew assembleRelease` (JDK 17 + Android SDK 34 gerekir).

## Sunucuya koymak (siteden indirme)
APK'yı Nova sunucunun **`data/app/`** klasörüne yükle (Pterodactyl dosya yöneticisi; klasör yoksa oluştur). En yenisi kullanılır. Dosya adına sürümü yazarsan (örn. `Nova-IPTV-1.1.0.apk`) uygulamayı kullananlara "yeni sürüm var" bildirimi gider. Sonra sitede profil menüsünde ve giriş sayfasında **Android uygulamasını indir** bağlantısı görünür.
Kullanıcılar telefonda indirirken Android "bilinmeyen kaynaklardan yükle" iznini isteyebilir; bu normaldir.

## Ayarlar
- Uygulama ilk açılışta sunucu adresini sorar. Kutuya hazır gelen adres `gradle.properties` içindeki `NOVA_DEFAULT_URL` değeridir; kendi adresini yazıp yeniden derleyebilirsin.
- Sürüm numarası: `app/build.gradle` içinde `versionName` / `versionCode`. Güncelleme yayınlarken `versionCode` değerini artır.

## İmza anahtarı hakkında
`keystore/nova-release.jks` (parola `novaiptv2026`, anahtar adı `nova`) bu projeyle birlikte gelir; böylece her derlemede aynı imza kullanılır ve yeni APK eskisinin üstüne kurulabilir.
Uygulamayı Play Store'a koymayacaksan sorun değil. Depoyu herkese açık yapma; Play Store'a çıkacaksan kendi anahtarını üretip `app/build.gradle` içindeki bilgileri değiştir.

## Bilinen sınırlar
- Yönetim panelindeki yedek / CSV indirmeleri uygulama içinde çalışmayabilir; yönetim işlerini tarayıcıdan yap.
- Arka planda ses/video devam etmez (ana ekrana çıkınca duraklar); video tam ekrandayken ana ekrana çıkarsan PiP'e geçer.
