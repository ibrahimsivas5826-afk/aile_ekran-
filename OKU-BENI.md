# Dartex Aile Ekranı

Çocuğun telefonu kilit açılınca **senin telefonuna bildirim** düşer; dokununca (ya da uygulamayı açınca) çocuğun ekranını canlı görürsün. Tamamen ücretsiz; bilgisayar, sunucu kiralama ya da Telegram gerekmez.

```
Çocuk telefonu ──Tailscale──► Ebeveyn telefonu (uygulamanın içindeki küçük sunucu)
 (kilit açıldı, ekran kareleri)      ├─ bildirim gösterir
                                     └─ canlı ekranı gösterir
```

Tek APK iki iş yapar: ilk açılışta "çocuğun telefonu" ya da "benim telefonum" seçersin.

## 1) APK'yı derle
### Yol A: Android Studio kurmadan, GitHub ile (ücretsiz)
1. github.com'da ücretsiz hesap aç → **New repository** (Private seç) → oluştur.
2. Depo sayfasında **uploading an existing file** de → bu zip'in içindeki **tüm dosya ve klasörleri** (`.github` klasörü dahil) pencereye sürükle → **Commit changes**.
3. Üstteki **Actions** sekmesinde "APK derle" kendiliğinden çalışır (2-4 dk). Yeşil tik çıkınca işe tıkla, en altta **Artifacts → aile-ekrani-apk** indir. Zip'in içinde `app-debug.apk` var.
4. Her derlemede **Releases → son-surum** altına iki dosya yüklenir: sabit adlı `app-debug.apk` (indirme linki hep aynı kalsın diye, dartextools.com ve uygulama içi güncelleme kontrolü bunu kullanır) ve sürüm numarasını adında taşıyan `Dartex-Aile-Ekrani-v<sürüm>.apk` (hangi sürümü indirdiğini dosya adından anlamak için).
5. Kırmızı çarpı çıkarsa işe tıklayıp hata satırını bana yapıştır, düzeltirim.

### Yol B: Android Studio
1. Android Studio'da **Open** → bu klasörü (`aile-ekrani`) seç. İlk açılışta Gradle/SDK indirmesini bekle.
2. **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
3. Çıkan dosya: `app/build/outputs/apk/debug/app-debug.apk`. İki telefona da yükle ("bilinmeyen kaynaklardan yükleme" izni gerekir).

## 2) Tailscale (iki telefonda, ücretsiz)
Telefonların internet üzerinden birbirini bulması için. Kişisel kullanım ücretsiz.
1. Her iki telefonda da Dartex Aile Ekranı'nı aç, en üstteki **"1) Tailscale'i Aç / Kur"**a bas — kurulu değilse Play Store'a götürür, kuruluysa doğrudan açar.
2. İkisinde de **aynı hesapla** giriş yap (Google hesabı yeterli) ve bağlan.
3. Tailscale uygulamalarında pil kısıtlamasını da kaldır (yoksa Android arka planda kapatabilir).

## 3) Senin telefonun (ebeveyn)
1. Dartex Aile Ekranı'nda **Ortak anahtar** kutusuna bir kelime yaz (harf/rakam, örn. `aile2026x`), **BENİM telefonum**'u seç, adres kutusunu **boş bırak**, **Kaydet**'e bas.
2. **İzinleri ver** (bildirim + pil).
3. **"Eşleştirme kodunu göster (QR)"**'e bas — ekranda bir QR kod çıkar.
   - İsteğe bağlı (çocuğun telefonu Tailscale'e **hiç giriş yapmadan** otomatik katılsın istiyorsan): aynı ekrandaki **"Tailscale panelini aç"** düğmesiyle `login.tailscale.com/admin/settings/keys` sayfasını aç, yeni bir erişim kodu (authkey) üret, kopyala, uygulamadaki kutuya yapıştır, **"QR'ı güncelle"**'ye bas. Bu kodu kimseyle paylaşma; artık gerekmediğinde panelden iptal edebilirsin.
   - Bu adımı atlarsan sorun değil: çocuğun telefonunda Tailscale'e girişi bir kere elle yaparsın, sonrasında otomatik bağlı kalır.
4. "Arama kayıtlarını gör" ile kimi ne zaman ne kadar aradığını listeleyebilirsin — çocuk kendi telefonundan kaydı silse bile, arama biter bitmez sana iletildiği için elinde kalır.

## Birden fazla çocuk telefonu takip etme
Aynı ebeveyn telefonuna 2-3 (ya da daha fazla) çocuk telefonu bağlayabilirsin — hepsi aynı adrese ve aynı ortak anahtara bağlanır, tek tek ayırt edilirler. Her çocuk telefonunda "Elle ayarlar" kartındaki **"Bu telefonun adı"** kutusuna o telefona özel bir isim yaz (örn. "Ahmet'in telefonu", "Zeynep'in telefonu") — bu isim boş bırakılamaz, çocuk modunda kaydetmeden önce mutlaka doldurulmalı. Senin telefonunda ana ekrandaki **"Cihazları gör"** düğmesine basınca, hangi telefonun şu an bağlı (yeşil nokta) hangisinin bağlı olmadığını (gri nokta) tek listede görürsün; bir satıra dokununca o telefonun canlı ekranı açılır. Hangi çocuğun telefonu kilit açtıysa bildirim de o telefonun adıyla gelir (örn. "Ahmet'in telefonu açıldı").

## 4) Çocuğun telefonu
1. Dartex Aile Ekranı'nı aç, en üstteki **"2) QR ile Kur (Kodu Tara)"**a bas, kamerayı senin telefonundaki QR koda doğrult. Adres ve anahtar otomatik dolar, kaydedilir; Tailscale kurulu değilse Play Store otomatik açılır; erişim kodu eklediysen hesaba girmeden ağa katılım denenir (bir dakika içinde bağlanmazsa Tailscale'i açıp aynı hesapla elle giriş yap). Birden fazla çocuk telefonu kuruyorsan, QR okuttuktan sonra "Elle ayarlar" kartından bu telefona bir isim ver (bkz. yukarıdaki "Birden fazla çocuk telefonu takip etme" bölümü).
   - QR okutamazsan (kamera yoksa vb.) adres/anahtarı elle de yazabilirsin: adrese senin telefonunda QR ekranının altında yazan `http://100.x.y.z:8080`'i, anahtara da senin yazdığın kelimeyi gir, **ÇOCUĞUN telefonu**'nu seç, Kaydet.
2. **1) İzinleri ver** (bildirim, **arama kayıtları**, **kişiler** + pil). Arama kayıtları izni verilmezse sadece o özellik çalışmaz, kilit bildirimi ve ekran paylaşımı yine çalışır.
3. **2) Ekran paylaşımını başlat** → Android'in sorduğu pencerede **"Tüm ekran"** (Entire screen) seç → Başlat.
4. **3) Telefon bağlantıyı koparmasın diye** (özellikle Xiaomi/Redmi telefonlarda "bellek temizle" veya arka plan kısıtlamaları bağlantıyı tamamen koparıyorsa): **"Pil kısıtlamasını kaldır"**, **"Otomatik başlatma ekranını aç (Xiaomi)"** ve **"Tailscale ayarlarını aç (pil/arka plan)"** düğmelerine sırayla bas. Bunu **hem çocuğun hem senin telefonunda** yap — bağlantı Tailscale üzerinden gittiği için Tailscale'in kendisi öldürülürse bağlantı tamamen kopuyor, sadece Dartex Aile Ekranı'nı korumak yetmiyor. Son olarak telefonun **Son Uygulamalar** ekranında hem Dartex Aile Ekranı'nın hem **Tailscale'in** kartına uzun basıp **kilit** simgesine dokun (bu adım telefon ayarlarından otomatik açılamıyor, elle yapılması gerekiyor, her iki telefonda da). Bu ayarlar bir kere yapılır.
5. Buna ek olarak uygulama artık kendi içinde bir **"bekçi"** çalıştırıyor: servis arka planda kapanırsa bunu 10 dakika içinde kendisi fark edip yeniden açıyor, Tailscale'e kayıtlı bir erişim kodun varsa ağa sessizce yeniden katılmayı da deniyor. Yani yukarıdaki ayarları yapsan da yapmasan da artık bir güvence katmanı var — ama en sağlamı hepsini birlikte yapmak.

Hepsi bu. Çocuk telefonu açılınca sende o telefonun adıyla bir bildirim çıkar; dokununca o telefonun canlı ekranı gelir. Senin telefonunda uygulamayı açınca da doğrudan cihaz listesi açılır.

## Bilmen gerekenler
- Çocuğun telefonu, ekran paylaşımı kapalıyken bile sunucuya ~15 saniyede bir küçük bir "buradayım" sinyali gönderir; "Cihazlar" ekranındaki yeşil/gri nokta bu sinyale göre güncellenir. Yani ekran paylaşımını açmasan da bağlı olup olmadığını görebilirsin — artık sadece birkaç saniye sinyal gelmedi diye "bağlı değil" görünüp hemen geri dönmez.
- Erişim koduyla otomatik Tailscale katılımı, Tailscale'in resmi olarak desteklemediği bir yöntemle çalışır; her zaman garanti değildir. Çalışmazsa tek yapman gereken Tailscale'i açıp çocuğun telefonunda da aynı hesapla elle giriş yapmaktır (bir kere yapılır, sonra kalıcıdır).
- Senin telefonunda uygulama ve Tailscale açık kalmalı (kalıcı bir "Dartex Aile Ekranı" bildirimi görürsün). Telefon kapalı ya da internetsizken çocuğun açılış olayları yaklaşık 2 dakika denenir, sonra düşer.
- Çocuğun telefonunda uygulama simgesi, "Dartex Aile Ekranı" bildirimi, Tailscale'in VPN anahtarı ve Android'in ekran paylaşım göstergesi görünür. Gizlenemez; çocuğa söylemen en doğrusu.
- Çocuğun telefonu yeniden başlayınca kilit bildirimi kendiliğinden döner, ama **ekran paylaşımı için o telefonda uygulamayı açıp 2. adımı tekrarlamak gerekir** (Android güvenlik kuralı).
- Ekran paylaşımı sadece sen izlerken kare gönderir.
- Telefon kilitliyken ya da ekran kapalıyken son görüntü kalır (üstte "X sn önceki görüntü" yazar). Bazı uygulamalar (banka, DRM'li video) ekran kaydında siyah görünür.
- Trafik Tailscale tarafından şifrelenir; adres `http://` olsa da güvenlidir.

## dartextools.com dağıtımı
Uygulama dartextools.com'a konulmaya hazır: her açılışta `https://dartextools.com/surumler/aile-ekran.json` adresinden sessizce kontrol yapar.
- Site/dosya henüz yoksa hiçbir şey olmaz, uygulama normal çalışır (şimdilik böyle).
- Dosya yayınlandığında ve içindeki `versionCode` telefondakinden büyükse kullanıcıya "Güncelleme var" penceresi çıkar (`apkUrl` varsa "İndir" düğmesiyle açılır).
- `"aktif": false` yazılırsa kullanıcıya `mesaj` gösterilir ve uygulama kapanır (uzaktan erişim kapatma).
- Örnek dosya içeriği:
  ```json
  {"versionCode": 10, "versionName": "1.9", "apkUrl": "https://dartextools.com/indir/aile-ekran.apk", "aktif": true, "mesaj": "Bu uygulama şu an kullanılamıyor."}
  ```
- Bu dosyayı dartextools.com'da `surumler/aile-ekran.json` yoluna koyup güncelledikçe, uygulamayı yeniden derlemene gerek kalmadan hem güncelleme uyarısı hem açma/kapama kontrolü elinde olur.

## İsteğe bağlı: bilgisayarda sunucu + Telegram bildirimi
Telefon yerine bilgisayarda çalışan sürüm de var (`sunucu/server.py`, Windows için `sunucuyu-baslat.bat`; Python gerekir). Bu durumda bildirim Telegram'dan gelir (BotFather'dan bot + chat id gerekir). İki telefondaki adres kutusuna bilgisayarın Tailscale adresini (`http://100.x.y.z:8080`) yaz, ebeveyn telefonunda da aynı adresi doldur (boş bırakırsan telefon kendi sunucusunu kullanır).
