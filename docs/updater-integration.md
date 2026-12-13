# Güncelleyici entegrasyonu (`com.yaku.assist.update`)

Güncelleyicinin kodu yalnızca `app/src/main/java/com/yaku/assist/update/` altında:

| Dosya | İçerik |
|---|---|
| `Releases.kt` | Takip edilen uygulamaların listesi (`UpdateApps.all`), GitHub Releases okuma, sürüm karşılaştırma |
| `Installer.kt` | İndirme, imza doğrulama, `PackageInstaller` oturumu, `InstallResultReceiver` |
| `Updater.kt` | Dışarıya açık arayüz: `check`, `update`, `checkAndInstallAll` |
| `UpdatesScreen.kt` | `@Composable fun UpdatesScreen(modifier)`: ayarlardan açılacak ekran |

Kaynak, her uygulamanın kendi herkese açık GitHub deposudur (Yakuzet/lamp-control, magicube, sTV-remote, YakuAssist). Yayınlama PC'den
Yayınlama betiği (`apk-releases/release.ps1`) ile yapılır. Etiket biçimi `v<sürüm>`; sürümde bir `.apk` dosyası bulunur.

## ⚠️ Önce karar gerekiyor: INTERNET izni
Manifestte şu an bilerek INTERNET izni yok ("ses verisi ve komutlar cihazdan çıkamaz").
Güncelleyici GitHub'a bağlanmak zorunda, bu yüzden izni eklemek gerekiyor. Android'de bu izin uygulamanın tamamına verilir.
Ekledikten sonra şu söz artık manifest düzeyinde değil, yalnızca kod düzeyinde geçerli olur:
"ses hiçbir yere gönderilmez; tek ağ trafiği `api.github.com` ve GitHub'ın APK indirme adresleridir".

İzin eklenmezse modül çökmez. `check` bir `SecurityException` alır, ekran ve sesli komut
"uygulamanın internet izni yok" der.

## AndroidManifest.xml'e eklenecekler

```xml
<!-- Güncelleyici -->
<uses-permission android:name="android.permission.INTERNET" />
<uses-permission android:name="android.permission.REQUEST_INSTALL_PACKAGES" />
<!-- Android 12+: asistanın kurduğu uygulamaları onaysız güncelleyebilmek için (API 33+ hedefte gerekli) -->
<uses-permission android:name="android.permission.UPDATE_PACKAGES_WITHOUT_USER_ACTION" />
```

`<queries>` içine eklenecekler. Android 11+'da diğer uygulamaların sürümünü ve yükleyicisini görebilmek için gerekir:

```xml
<package android:name="com.lamba.app" />
<package android:name="com.magicube.app" />
<package android:name="io.github.stvremote.stv_remote" />
```

`<application>` içine eklenecek:

```xml
<receiver
    android:name=".update.InstallResultReceiver"
    android:exported="false" />
```

FileProvider gerekmiyor: APK `PackageInstaller` oturumuna doğrudan yazılıyor ve `cacheDir/updates/` altında geçici olarak duruyor.

## build.gradle.kts
Ek bağımlılık gerekmiyor. Kullanılanlar zaten var: Compose material3, coroutines, Android'in kendi `org.json` ve `HttpURLConnection` sınıfları.
`release` derlemesi debug keystore ile imzalanmalı. Şu an öyle, çünkü güncelleyici yalnızca asistanla aynı anahtarla imzalı APK'ları kurar.

## Kullanım
- **Ayar ekranı:** `UpdatesScreen()` çağrılır. İzin kartını, uygulama listesini, tek tek veya hepsini güncellemeyi ve indirme ilerlemesini kendisi gösterir.
- **Sesli komut** ("uygulamaları güncelle"): `checkAndInstallAll(context)` çağrılır ve dönen cümle seslendirilir. Örnek dönüşler:
  - "Tüm uygulamalar güncel."
  - "Lamba 1.2.1 ve magiCube 1.5.0 kuruldu."
  - "sTV-remote onayını bekliyor."
  - "Güncellemeleri kontrol edemedim: internete bağlanılamadı."
  - Asistanın kendisi de güncellenecekse cümle "…asistan 0.2 sürümüne güncelleniyor, birazdan yeniden başlayacağım." diye biter ve kurulum 6 saniye sonra başlar.
  - Sesli komut yalnızca kurulu uygulamaları günceller, yeni uygulama kurmaz.
- Yeni bir uygulama takip etmek için `UpdateApps.all` listesine bir satır, `<queries>`'e bir `<package>` ve `apps.json`'a bir giriş ekle.

## Onay davranışı (Android kuralları)
- Asistanın ilk kez yüklediği ya da ilk kez güncellediği her uygulamada Android **bir kere** onay ister. Bunun iki nedeni var: uygulamayı daha önce My Files veya Obtainium kurmuş olabilir, ayrıca kullanıcı "Bilinmeyen uygulamaları yükle" iznini bir kez vermelidir.
- Bundan sonra asistan o uygulamanın kayıtlı yükleyicisi olur. Android 12+'da `setRequireUserAction(USER_ACTION_NOT_REQUIRED)` sayesinde güncellemeler **onaysız** kurulur. Asistanın kendi güncellemesi de onaysızdır.
- Onay ekranı, asistan ön plandaysa doğrudan açılır. Arka plandan, örneğin sesli komutla, Android aktivite başlatmayı engelleyebilir. O durumda sonuç "onayını bekliyor" olur ve 5 dakika sonra beklemeyi bırakır.
- Bir uygulamayı Obtainium ve asistan aynı anda yönetmemeli. Hangisi son kurduysa sessiz güncelleme yalnızca onun için çalışır; diğerinde her seferinde onay çıkar. Ekran bunu "Yükleyici: …" satırı ve bir uyarıyla gösteriyor.

## Doğrulama durumu
- Kod ayrı bir kopyada `:app:compileDebugKotlin` ile derlendi.
- Manifest girdileri eklenmeden ve gerçek bir sürüm yayınlanmadan cihazda denenmedi.
