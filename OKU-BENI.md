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

## 2) Tailscale (ücretsiz) — evde şart değil, dışarıda gerekli
- **Evde (aynı Wi-Fi):** Tailscale olmadan da çalışır. Ebeveyn telefonu kendini Wi-Fi'da duyurur, çocuk telefonu onu kendiliğinden bulur. Tailscale kapansa bile evde bağlantı kopmaz.
- **Dışarıda (okulda, mobil veride):** Tailscale gerekir. Bütün telefonlara Play Store'dan kur, hepsini **aynı Tailscale hesabına** bağla.
- **Family Link'li telefonda Google ile giriş "beklenmedik hata" verir.** Giriş yapmadan bağlamanın iki resmi yolu var (uygulamada "Tailscale'i Google girişi olmadan bağla" düğmesi adım adım gösterir):
  1. **Erişim kodu:** Ebeveyn telefonunda login.tailscale.com/admin/settings/keys → "Generate auth key" → kodu kopyala. Çocuk telefonunda Tailscale → sağ üst ayarlar → "Accounts" → ⋮ → "Use an auth key" → yapıştır.
  2. **Ebeveynden onay:** Çocuk telefonunda Tailscale'de "Log in" → çıkan kodu, ebeveyn telefonunda login.tailscale.com/admin/machines → "Add device" → "Client device" → "Android" → "Input code" sekmesine yaz → "Submit".
- **Tailscale kendi kendine kapanmasın:** Uygulamadaki **"Tailscale'i \"her zaman açık\" yap"** düğmesi Android'in VPN ayarını açar: Tailscale'in dişlisi → "Her zaman açık VPN" AÇ ("VPN olmadan bağlantıları engelle" KAPALI kalsın). Ayrıca uygulama Tailscale'in kapandığını fark edince en geç 1 dakikada kendisi yeniden bağlatır (Tailscale o telefonda bir kere bağlanmış olmalı).

## 3) Senin telefonun (ebeveyn)
1. Dartex Aile Ekranı'nı aç → **"BENİM telefonum (ebeveyn — izleyen)"**. Bildirim izni sorulursa **İzin ver**.
2. Ekranın üstünde büyük bir **eşleştirme kodu** çıkar (örn. `96.73.23-482913`). Bu kod senin telefonunun adresi + gizli anahtardır; **bütün çocuk telefonlarına aynı kod** girilir. Kodu yazmak istemezsen **"QR kodu göster"**, ya da **"Kodu mesajla gönder"**.
   - Tailscale kapalıysa kod Wi-Fi adresinle gösterilir (sadece evde çalışır); Tailscale açıkken kod her yerden çalışır.
   - İsteğe bağlı: "QR kodu göster" ekranında Tailscale erişim kodu (authkey) ekleyebilirsin; o zaman çocuk telefonu Tailscale'e hesaba girmeden katılmayı dener.
3. Altta **"Telefonlar"** listesi var: her çocuk telefonu adıyla görünür.
   - Yeşil = bağlı, gri = bağlı değil (ne zaman görüldüğü yazar), **kırmızı = o telefonda kod yanlış girilmiş**.
   - Bir telefona dokun → o telefonun ekranı. **"Hepsini birlikte izle"** → bağlı telefonların ekranları yan yana. Uzun bas → listeden kaldır.
4. "Arama kayıtlarını gör": hangi telefondan kimin ne zaman arandığı.
5. **Ebeveyn PIN'i (tek yerden):** ana ekrandaki "Ebeveyn PIN'i" kartında 4-8 rakamlık PIN'i bir kez belirle. Bağlı bütün çocuk telefonlarına birkaç saniyede kendiliğinden gider (her telefonu tek tek açmana gerek yok; PIN'i sonradan değiştirince de hepsine gider). "Telefonlar" listesinde her telefonun altında "PIN: bu telefona ulaştı" yazar. Çocuk telefonlarında PIN şunları korur: **uygulamaya girmek** (PIN'siz sadece "Ekran paylaşımını başlat" yapılabilir), ekran paylaşımını durdurmak, yeniden eşleştirmek, baştan kurmak ve zorunlu modu kapatmak. Uygulamadan çıkıp 1 dakikadan fazla sonra dönülürse PIN yeniden sorulur; art arda 5 yanlış denemede 5 dakika beklenir. PIN çocuk telefonuna düz yazı olarak değil, tuzlu özet olarak gider. PIN'i kaldırırsan kilitler de her yerde kalkar.

## 4) Her çocuk telefonu
1. Dartex Aile Ekranı'nı aç → **"ÇOCUĞUN telefonu (izlenecek)"**.
2. Bu telefona **farklı bir isim** ver (örn. "Ahmet'in telefonu").
3. **"QR okut"** ile senin telefonundaki QR'ı okut, ya da kodu aynen yaz → **"Bağlan"**. (Google'ın tarayıcısı o telefonda çalışmazsa uygulama kendi tarayıcısını açar.)
4. Üstteki **Durum** kartı neyin yanlış olduğunu açıkça söyler: "Tailscale bağlı değil", "Eşleştirme kodu yanlış", "Ebeveyn telefonuna ulaşılamıyor" — yanında düzeltme düğmesi çıkar. Yeşil "Ebeveyn telefonuna bağlı" görene kadar devam et.
5. **"Ekran paylaşımını başlat"** → açılan pencerede **"Tüm ekran"** → Başlat. (Telefon yeniden açılırsa bu adım tekrarlanır — Android kuralı.)
6. **"Bağlantı kopmasın"** kartındaki düğmeler (izinler, pil, otomatik başlatma, Tailscale ayarları) — bir kere yapılır. En son Son Uygulamalar ekranında hem bu uygulamayı hem Tailscale'i kilitle.

Bir telefonu sıfırdan kurmak istersen ekranın en altındaki **"Modu değiştir / baştan kur"**.

Hepsi bu. Bir çocuk telefonu açılınca sende o telefonun adıyla bildirim çıkar; dokununca o telefonun canlı ekranı gelir.

## Bilmen gerekenler
- Çocuğun telefonu, ekran paylaşımı kapalıyken bile sunucuya ~15 saniyede bir küçük bir "buradayım" sinyali gönderir; "Telefonlar" listesindeki yeşil/gri nokta bu sinyale göre güncellenir. Yani ekran paylaşımını açmasan da bağlı olup olmadığını görebilirsin — artık sadece birkaç saniye sinyal gelmedi diye "bağlı değil" görünüp hemen geri dönmez.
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
