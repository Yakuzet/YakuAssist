# YakuAssist

Tamamen telefonda (çevrimdışı) çalışan, Türkçe sesli asistan. Uyandırma kelimesini duyunca komutu dinler ve ilgili uygulamaya iletir:

> "köle, televizyonu aç sonra netflixi başlat, sesi dokuza indir, lambamı da loş moda al"

Asistan cihazları kendisi kontrol etmez. Her uygulama (Lamba, magiCube, sTV-remote…) asistana bir komut girişi açar ve **neleri yapabildiğini kendisi bildirir**. Bu yüzden:

- Asistan bir şeyi değiştirdiğinde uygulamanın ekranı ve widget'ı da doğru durumu gösterir.
- Bir uygulamaya yeni mod veya komut eklendiğinde asistanı güncellemek gerekmez. Asistan güncellendiğinde de uygulamaları güncellemek gerekmez.

Sözleşme: [docs/assist-contract-v1.md](docs/assist-contract-v1.md).

## Nasıl çalışır

| Katman | Ne kullanır | Dosya |
|---|---|---|
| Uyandırma | Vosk, yalnızca uyandırma kelimesini tanıyan küçük bir dilbilgisiyle. Kelime ayarlardan değiştirilebilir. | [voice/Listener.kt](app/src/main/java/com/yaku/assist/voice/Listener.kt) |
| Konuşma tanıma | Telefonun kendi cihaz içi tanıyıcısı (Android `createOnDeviceSpeechRecognizer`, Türkçe dil paketiyle). Ses telefondan çıkmaz. Telefonda yoksa Vosk küçük Türkçe modeline düşer. | [voice/DeviceRecognizer.kt](app/src/main/java/com/yaku/assist/voice/DeviceRecognizer.kt), [voice/Listener.kt](app/src/main/java/com/yaku/assist/voice/Listener.kt) |
| Özel komutlar | Kullanıcının kendi kısayolları: "ışık tam açık" → "beyaz modu aç". Söyleniş biraz farklı olsa da ("ışığı tam açsana") eşleşir. Ayarlar → Özel komutlar. | [nlu/Shortcuts.kt](app/src/main/java/com/yaku/assist/nlu/Shortcuts.kt) |
| Yedek | Asistanın ve uygulamaların ayarları (özel komutlar, alarmlar, lamba ağı, TV bağlantısı) kendiliğinden İndirilenler/YakuAssist/YakuAssist-yedek.json dosyasına yazılır. Yeni telefonda Uygulamalar → Yedekten geri yükle. Dosyada bağlantı anahtarları vardır, paylaşmayın. | [backup/](app/src/main/java/com/yaku/assist/backup/) |
| Dil modeli | Gemma 4 E2B, Google'ın LiteRT-LM çalıştırıcısıyla telefonda. Kurallar anlayamazsa ("karartsana", "kırmızıyla mavi arasında yumuşak geçiş") cümleyi uygulamaların komutlarına çevirir, emin değilse soru sorar. Yalnızca uygulamaların bildirdiği komutları seçebilir. | [brain/](app/src/main/java/com/yaku/assist/brain/) |
| Komut anlama | Kural tabanlı: fiil + hedef + parametre. Bulanık eşleştirme, Türkçe ekler ve ünsüz yumuşaması dikkate alınır. Tek cümlede birden fazla komut olabilir. | [nlu/Parser.kt](app/src/main/java/com/yaku/assist/nlu/Parser.kt) |
| Dil ayarları | Bağlaçlar, dolgu kelimeleri, fiil eşanlamlıları, sık tanıma hataları | [assets/lexicon.json](app/src/main/assets/lexicon.json) |
| Eylemler | Uygulamalardan gelen komutlar ([ProviderSkill](app/src/main/java/com/yaku/assist/actions/ProviderSkill.kt)) ve asistanın kendi komutları ([AssistantSkill](app/src/main/java/com/yaku/assist/actions/AssistantSkill.kt)). Hepsi ortak `Action` arayüzünü uygular. | [actions/](app/src/main/java/com/yaku/assist/actions/) |
| Sesli cevap | Android'in kendi ses motoru (Samsung ya da Google), çevrimdışı Türkçe sesiyle | [voice/Speaker.kt](app/src/main/java/com/yaku/assist/voice/Speaker.kt) |
| Arka plan | Mikrofon tipinde ön plan hizmeti; bildirimde durum görünür | [service/AssistService.kt](app/src/main/java/com/yaku/assist/service/AssistService.kt) |

Ses ve komutlar telefondan çıkmaz. Uygulamanın internete bağlandığı tek yer **Uygulamalar** sekmesidir: GitHub'daki sürüm listesini okur, kurulu olmayan uygulamaları ve seçilen güncellemeleri indirir (ağ kodu yalnızca `update/` paketindedir).

## Kurulum

1. **Uygulamaların asistan destekli sürümlerini kurun:** Lamba, magiCube ve sTV-remote. Hazır APK'lar her uygulamanın kendi GitHub deposunun Releases sayfasında ([lamp-control](https://github.com/Yakuzet/lamp-control/releases), [magicube](https://github.com/Yakuzet/magicube/releases), [sTV-remote](https://github.com/Yakuzet/sTV-remote/releases)); YakuAssist kurulduktan sonra **Uygulamalar** sekmesinden de indirilebilir.
2. **YakuAssist'i derleyip kurun.** Diğer uygulamalarla aynı anahtarla (`%USERPROFILE%\.android\debug.keystore`) imzalanmalı; Gradle bunu kendiliğinden yapar.
   ```powershell
   $env:JAVA_HOME='<JDK 17+ klasörü>'; .\gradlew.bat assembleDebug
   ```
   APK: `app\build\outputs\apk\debug\app-debug.apk`. Telefon USB ile bağlıysa (`--user 0` olmadan Samsung'un Çift uygulama alanına da kurulur ve ikinci bir simge çıkar):
   ```powershell
   adb install -r --user 0 app\build\outputs\apk\debug\app-debug.apk
   ```
3. **Konuşma modeli:** Telefonun tarayıcısıyla [alphacephei.com/vosk/models](https://alphacephei.com/vosk/models) sayfasından `vosk-model-small-tr-0.3.zip` dosyasını indirin (~35 MB). YakuAssist → **Konuşma modeli** → **Model zip'ini seç** ile seçin. Modeli asistan kendisi indiremez, çünkü internet izni yok.
4. **Dil modeli (isteğe bağlı, önerilir):** [gemma-4-E2B-it.litertlm](https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm) (2,6 GB, Apache 2.0). Telefonda indirip **Dil modeli → .litertlm dosyasını seç** ile seçin, ya da bilgisayardan kopyalayın:
   ```powershell
   adb push gemma-4-E2B-it.litertlm /sdcard/Android/data/com.yaku.assist/files/models/
   ```
   Model kuruluyken konuşma tanıma sözlüğü sınırlanmaz, böylece serbest cümleler de tanınır.
5. **Türkçe ses:** Telefonun Ayarlar → Genel yönetim → Metin okuma bölümünde Samsung ya da Google motorunun Türkçe ses verisini indirin. Uygulamadaki **Sesli cevap → Dene** ile sesi duyabilirsiniz.
6. **Pil:** YakuAssist → **Pil → Kısıtlamayı kaldır.** Samsung'un pil tasarrufu aksi halde asistanı ekran kapalıyken durdurabilir.
7. **Alarm:** Asistanın kendi alarmı vardır, telefonun saat uygulamasına dokunmaz. Alarm vaktinde telefonda ne olacağı (ses, titreşim, bildirim) **Ayarlar → Alarmlar**'dan seçilir; üçü de varsayılan kapalıdır, küp kendi alarmını çalar.
8. **Başlat**'a dokunun ve mikrofon ile bildirim izinlerini verin. Bildirimde "“köle” demenizi bekliyor" yazar.

Telefon yeniden başladığında asistanı uygulamadan bir kez **Başlat** ile açmak gerekir. Android 14 ve sonrası, mikrofon kullanan hizmetin açılışta kendiliğinden başlamasına izin vermiyor.

## Yeni komut ekleme

- **Bir cihaz uygulamasına komut eklemek:** Komut o uygulamanın `describe` cevabına eklenir. Asistanda hiçbir şey değişmez.
- **Asistanın kendi komutları (alarm, saat…):** [AssistantSkill.kt](app/src/main/java/com/yaku/assist/actions/AssistantSkill.kt) gibi `Skill` arayüzünü uygulayan bir dosya yazıp `Assistant.local` listesine eklemek yeter.
- **Eşanlamlı ya da tanıma hatası eklemek:** Kod değiştirmeden, telefonda `Android/data/com.yaku.assist/files/lexicon.json` dosyası oluşturun. Bu dosya varsayılanın üstüne eklenir. Örnek:
  ```json
  { "verbSynonyms": { "aç": ["yandır"] }, "replacements": { "tivi": "televizyon" } }
  ```

## Test listesi

Uygulamadaki **Yazarak dene** kutusuyla mikrofon kullanmadan da deneyebilirsiniz. **Anla** düğmesi komutu sadece ayrıştırır, **Çalıştır** gerçekten uygular.

| # | Söyleyin | Beklenen |
|---|---|---|
| 1 | "köle" (bekleyin) "ışığı aç" | Bip sesi, lamba açılır, kısa titreşim, sesli onay |
| 2 | "köle ışığı aç" (tek nefeste) | Aynı |
| 3 | "köle lambayı kapat" | Lamba kapanır |
| 4 | "köle lambayı loş moda al" | Lamba'daki "Loş" modu |
| 5 | "köle lambayı yüzde elli yap" | Parlaklık %50 |
| 6 | "köle televizyonu aç" | TV açılır (gerekirse Wake-on-LAN) |
| 7 | "köle televizyonu aç sonra netflixi başlat sesi dokuza indir lambamı da loş moda al" | Dört komut sırayla, sonunda tek bir sesli özet |
| 8 | (#6'dan sonra 90 sn içinde) "köle sesi kıs" | TV'nin sesi azalır; hedef söylenmese de önceki komuttan anlaşılır |
| 9 | "köle küpe yedi buçukta alarm kur" | magiCube'a 07:30 alarmı |
| 10 | "köle saat kaç" | Saati söyler |
| 11 | "köle kapat" / "köle iptal" | "Tamam" der, hiçbir şey yapmaz |
| 12 | "köle bugün hava çok güzel" | "Anlayamadım" |
| 13 | Sadece "köle" deyip susmak | 6 sn sonra sessizce bekleme moduna döner |
| 14 | Ekranı kilitleyip #1 | Ekran kapalıyken de çalışır |
| 15 | Ayarlardan uyandırma kelimesini değiştirip #1 | Yeni kelimeyle uyanır; kelime modelin sözlüğünde yoksa durum satırında uyarı çıkar |

Birim testler (ayrıştırıcı, sayılar, saat, ekler):

```powershell
$env:JAVA_HOME='<JDK 17+ klasörü>'; .\gradlew.bat testDebugUnitTest
```

## Bilinen sınırlar (konsept aşaması)

- Sürekli dinleme pil tüketir. Vosk'un yalnızca uyandırma kelimesine bakan modu hafiftir ama sıfır değildir; gerçek tüketim telefonda ölçülmeli. İleride daha pil dostu bir uyandırma modeli (openWakeWord) eklenebilir.
- Uygulamalar sekmesi her uygulamanın kendi deposundaki Release'leri okur.
- whisper.cpp seçeneği henüz yok, şimdilik yalnızca Vosk var.

## Arayüz
- **Asistan:** ortadaki görsel asistanın durumunu gösterir (bekliyor, dinliyor, düşünüyor, konuşuyor, model yükleniyor). Dokununca asistanı başlatır; çalışırken dokununca uyandırma kelimesi olmadan dinler. Altında o an söylenen söz, onun altında konuşma baloncukları ve yazarak konuşma alanı vardır.
- **Uygulamalar:** asistanın ve uygulamaların kurulu sürümleri, yeni sürümler, kurulu olmayanları indirme ve yedek.
- **Ayarlar:** ad (asistan adınla hitap eder), uyandırma kelimesi, özel komutlar, uygulamaların kurulu olup olmadığı, modeller, ses, alarmlar, pil ve deneme alanı.

## Anlama sırası
1. **Kurallar** (anında): uygulamaların bildirdiği komutlar, renk adları (`nlu/Colors.kt`: "sarımsı yeşil", "kırmızı ile mavi arasında geçiş"), sık sözler (`lexicon.json` → `valueSynonyms`: "loş", "karart" → dim).
2. **Dil modeli** (kural emin değilse): yalnızca ilgili uygulamanın komutları ve cihazın o anki durumu modele verilir. Model soru sorabilir ("Ne kadar kısayım?") ve kısa sohbet edebilir. Modelin bozuk yazdığı komutlar `Tools.parseLoose` ile kurtarılır.
