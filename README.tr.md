# BetterCam

Android için, gücünü yazılımdan alan bir kamera: daha temiz ışık için kareleri birleştirir, her filtreyi canlı gösterir, tam manuel kontrol verir ve eksiksiz bir düzenleyiciyle gelir. Hesap yok, reklam yok, izleme yok.

[English](README.md) · [Gizlilik](PRIVACY.md) · [Katkı](CONTRIBUTING.md)

<p>
  <img src="docs/portrait.png" width="19%" alt="Portrait mode">
  <img src="docs/pro.png" width="19%" alt="Pro mode">
  <img src="docs/quick.png" width="19%" alt="Quick settings">
  <img src="docs/photo-editor.png" width="19%" alt="Photo editor">
  <img src="docs/video-editor.png" width="19%" alt="Video editor">
</p>

## Neler yapar

**Çekim**
- Fotoğraf, Portre, Gece, Pro, Video ve Hızlandırılmış modları
- HDR ve Gece, birden çok kareyi hizalar, hareket edeni ayıklar ve birleşik sonucu tonlar
- Deklanşöre basılı tutunca seri çekim, zamanlayıcı, ses tuşuyla çekim, QR kodları, selfie için ekran flaşı
- 4:3, 16:9, 1:1 ve 65:24; cihaz destekliyorsa JPEG, Ultra HDR ve RAW

**Pro kontroller**
- ISO, enstantane, netlik, Kelvin cinsinden beyaz dengesi ve renk tonu, pozlama telafisi
- Yalnızca ISO’yu ya da yalnızca enstantaneyi sabitle, diğerini BetterCam ölçsün
- Histogram, zebra, netlik vurgusu, yanlış renk, su terazisi, dört ızgara

**Filtreler**
- Şipşak film ve kâğıt çerçeveler dahil altı grupta 38 filtre; fotoğrafta ve videoda vizörde canlı, yoğunluğu ayarlanabilir
- Her filtrenin üstüne ton ve sıcaklık ayarı
- `.cube` LUT içe ve dışa aktarma ya da kendi düzenlemeni filtre olarak kaydetme

**Fotoğraf düzenleyici**
- Otomatik iyileştirme, ışık, renk, ayrıntı ve efektler
- RGB eğrileri, 8 renkli karıştırıcı, üç bölgeli renklendirme
- Kırpma, düzeltme, perspektif, çekimden sonra portre bulanıklığı
- Geri al ve yinele, basılı tutarak karşılaştır. Orijinal hiç değişmez

**Video düzenleyici**
- Kesme, filtreler, hız, sessize alma

**Her yerde**
- Android 8.0 ve üstü; telefon, katlanabilir, tablet ve Chromebook
- 10 dil: telefonun dilini izler ya da uygulamadan seçilir; sağdan sola düzen, TalkBack etiketleri
- Senin onayınla, bu deponun yayınlarından kendini günceller

BetterCam yalnızca kameranın desteklediğini gösterir. Örneğin manuel sensör erişimi olmayan bir telefonda ISO kadranı soluktur ve yalnızca ölçülen değeri gösterir.

## Kurulum

APK’yı Releases sayfasından indir. `universal` her cihazda çalışır; diğerleri tek işlemci türü için daha küçük paketlerdir (`arm64-v8a`, 2017’den beri çıkan telefonların neredeyse hepsine uyar).

## Derleme

JDK 21 ve Android SDK (platform 37.1) gerekir.

```
./gradlew :app:assembleDebug
```

APK’lar `app/build/outputs/apk/debug` klasöründedir. Yayın imzası için [İngilizce README’deki](README.md#release-builds) adımları izle.

### Güncelleme yayımlama

Uygulama güncellemeleri tek bir GitHub deposunun yayınlarında arar. GitHub Actions depo adını kendisi doldurur; kendi bilgisayarındaki derlemeler için `gradle.properties` içinde `bettercam.updateRepo=sahip/ad` yaz.

1. İmza anahtarını deponun Actions secrets bölümüne bir kez ekle: `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`.
2. `gradle.properties` içindeki `bettercam.version` değerini yükselt.
3. Aynı numarayla bir etiket gönder, örneğin `v1.0.1`.

Depo herkese açık olmalıdır. Anahtar kaybolursa kurulu uygulamalar bir daha güncellenemez.

## Lisans

[MIT](LICENSE). Portre algılama, ücretsiz ama açık kaynak olmayan Google ML Kit’i kullanır ([koşullar](https://developers.google.com/ml-kit/terms)). BetterCam’in Apple veya Google ile bağlantısı yoktur.
