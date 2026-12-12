# YakuAssist uygulama sözleşmesi, v1

Bu sözleşme YakuAssist asistanıyla uygulamalar (Lamba, magiCube, sTV-remote ve ileride eklenecekler) arasındaki tek bağlantıdır.

**Amaç:** Asistan güncellendiğinde uygulamaların güncellenmesi gerekmesin. Komutları, eş anlamlıları ve parametreleri (lamba modları, TV uygulamaları gibi) **uygulamanın kendisi** bildirir. Asistan bunları çalışırken okur, kendi koduna gömmez. Durumu hep uygulama değiştirdiği için uygulamanın ekranı da widget'ı da doğru kalır.

## 1. Uygulama tarafında yapılacaklar (manifest)

```xml
<permission
    android:name="com.yaku.assist.permission.CONTROL"
    android:protectionLevel="signature" />

<provider
    android:name=".assist.AssistProvider"
    android:authorities="${applicationId}.yakuassist"
    android:exported="true"
    android:permission="com.yaku.assist.permission.CONTROL">
    <intent-filter>
        <action android:name="com.yaku.assist.PROVIDER" />
    </intent-filter>
</provider>
```

- `signature` izni: sadece aynı anahtarla imzalanmış uygulamalar (yani asistan) komut gönderebilir. Bütün uygulamalar ve asistan **aynı imza anahtarıyla** derlenmelidir. Konsept aşamasında bu anahtar `%USERPROFILE%\.android\debug.keystore`. Her uygulama, kendi derleme aracının (Gradle veya Briefcase) bu anahtarı kullandığını doğrulamalıdır.
- Asistan uygulamaları `queryIntentContentProviders(Intent("com.yaku.assist.PROVIDER"))` ile bulur. Manifestinde bunun için `<queries>` içinde aynı action yer alır.

## 2. Yöntemler: `ContentProvider.call(method, arg, extras)`

Bütün değerler `Bundle` içinde gider ve gelir. JSON alanları UTF-8 düz metin olarak taşınır.

### `describe`
Dönen değer: `v` (Int, 1) ve `json` (String, aşağıdaki yetenek listesi).
Liste her çağrıda yeniden üretilir. Kullanıcı Lamba'ya yeni bir mod eklerse asistan bunu bir sonraki `describe` çağrısında görür.

### `execute`
Gönderilen değerler: `command` (String, yetenek listesindeki `id`) ve `params` (String, JSON nesnesi; boş olabilir).
Dönen değerler:
- `ok` (Boolean)
- `speech` (String, isteğe bağlı): asistanın sesli okuyacağı kısa Türkçe cevap, örneğin "Lamba akşam moduna alındı".
- `error` (String, isteğe bağlı): kullanıcıya okunabilecek kısa Türkçe hata, örneğin "Televizyona ulaşılamadı".

Kurallar:
- İş, çağrının içinde **eşzamanlı** yapılır ve en geç **25 saniyede** döner. Asistan çağrıyı kendi arka plan iş parçacığından yapar. Çağrı sürerken uygulamanın işlemi canlı tutulur, bu yüzden uygulamanın ön plan hizmeti başlatması gerekmez.
- Uygulama durumu, kendi ekranından veya widget'ından yapılmış gibi günceller: kayıtlar, widget ve bildirim aynı yoldan geçer.
- Bilinmeyen `command` gelirse `ok=false` ve `error` döner, uygulama çökmez.

### `state` (isteğe bağlı)
Dönen değer: `json`, mevcut durum (örneğin `{"lamp":{"on":true,"mode":"Akşam"}}`). Asistan "ışık açık mı?" gibi sorular için kullanır.

## 3. Yetenek listesi (`describe` → `json`)

```json
{
  "v": 1,
  "app": "Lamba",
  "targets": [
    { "id": "lamp", "names": ["lamba", "ışık", "ampul", "lambam", "ışığı"] }
  ],
  "commands": [
    { "id": "lamp.on",  "target": "lamp", "verbs": ["aç", "yak"],      "examples": ["ışığı aç"] },
    { "id": "lamp.off", "target": "lamp", "verbs": ["kapat", "söndür"], "examples": ["lambayı kapat"] },
    { "id": "lamp.mode", "target": "lamp", "verbs": ["al", "geç", "yap"],
      "params": [
        { "name": "mode", "type": "enum", "required": true,
          "values": [ { "id": "a1b2c3d4", "names": ["akşam"] }, { "id": "e5f6", "names": ["loş"] } ] }
      ],
      "examples": ["lambayı loş moda al"] }
  ]
}
```

| Alan | Anlamı |
|---|---|
| `targets[].names` | Hedefin söylenişleri. Eklerden arındırma ve bulanık eşleştirme asistanın işidir, ama yaygın ekli halleri de yazmak eşleşmeyi iyileştirir. |
| `commands[].verbs` | Fiil kökleri / emir kipleri. |
| `params[].type` | `enum` (sabit `values`), `int` (`min` ve `max` ile), `time` (`"HH:MM"`), `days` (`[0..6]`, 0 = Pazartesi), `text`. |
| `enum.values[].names` | Kullanıcının söyleyeceği adlar. Lamba modlarında kullanıcının verdiği mod adı. |
| `examples` | Test ve yardım için örnek cümleler. |

`params` JSON'unda değerler şöyle gider: `enum` için `values[].id`, `int` için sayı, `time` için `"07:30"`, `days` için dizi.

## 3a. Yapay zekâ için eklemeler (v1, ekleyerek)

Asistan anlayamadığı cümleleri telefondaki bir dil modeline çözdürür ("karartsana" → `dim` modu, "kırmızıyla mavi arasında yumuşak geçiş" → geçiş komutu). Model komutları yalnızca bu listeden seçer, yani **yapılabilecek her şey uygulamada hazır olmalı**; model sadece doğru komutu ve parametreleri seçer. Bunun için şu alanlar eklenir. Hepsi isteğe bağlıdır ve eski asistanlar bunları yok sayar:

| Alan | Anlamı |
|---|---|
| `commands[].description` | Komutun ne yaptığı, tek kısa Türkçe cümle. Örnek: "Lambayı belirli bir renge ve parlaklığa ayarlar." |
| `params[].description` | Parametrenin anlamı. Örnek: "Geçişin bir tur süresi, saniye." |
| `enum.values[].description` | Seçeneğin ne olduğu; adı Türkçe değilse ya da belirsizse özellikle yazılır. Örnek: `dim` için "kısık, loş beyaz ışık", `redish` için "kırmızımsı sıcak ışık". |
| `params[].type: "color"` | Renk, `"#RRGGBB"` olarak gider. Renk adını ("sarımsı yeşil") koda çevirmek asistanın işidir. |
| `params[].type: "number"` | Ondalıklı sayı (`min`, `max` ile). |
| `params[].list: true` | Parametre birden fazla değer alır, JSON dizisi olarak gider. Örnek: geçişteki renkler `["#FF0000", "#0000FF"]`. |
| `params[].default` | Söylenmezse kullanılan değer. |

Uygulama tanımadığı ya da aralık dışı bir değer alırsa `ok=false` ve anlaşılır bir `error` döner ("Lamba bu kadar hızlı geçiş yapamıyor"); asistan bunu okur.

## 4. Sürüm kuralları
- Değişiklikler hep **ekleyerek** yapılır. Asistan bilmediği alanları, uygulama bilmediği parametreleri yok sayar.
- Geriye uyumsuz bir değişiklik gerekirse `v` 2 olur. Asistan v1'i desteklemeye devam eder.
- Asistanın ayrıştırıcısı, sesli yanıtı veya uyandırma kelimesi değişti diye uygulamalar güncellenmez.

## 5. Gizlilik
- Ses verisi asistandan çıkmaz. Uygulamalara sadece komut kimliği ve parametreler gider.
- Token, anahtar veya IP adresi sözleşme üzerinden **asla** dönmez. Bunları her uygulama kendisi saklar.
