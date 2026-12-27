# AI Chat Archiver

AI Chat Archiver, ChatGPT, Gemini, Claude, Grok, DeepSeek, Perplexity, Poe ve Qwen paylaşım bağlantılarını Android 10 (API 29) ve üzeri cihazlarda Markdown olarak arşivler. Kotlin, Jetpack Compose, Material 3 ve MVVM kullanır.

## Telefona kurulum

1. [GitHub Releases](https://github.com/VolkiTheDreamer/ai-chat-archiver/releases/latest) sayfasından imzalı APK’yı indirin. GitHub Actions derlemeleri ayrıca **Actions → Android** altında **ai-chat-archiver-debug** artifact’ı olarak bulunur. Yerel derlemede eşdeğer APK, `app/build/outputs/apk/debug/app-debug.apk` konumunda oluşur.
2. APK’yı telefonda açın. GitHub Actions artifact’ını indirdiyseniz önce ZIP arşivinden `app-debug.apk` dosyasını çıkarın. Android isterse, APK’yı açtığınız uygulama için **Bilinmeyen uygulamaları yükle** iznini verin.
3. USB hata ayıklaması etkin bir cihazda alternatif olarak `adb install -r app/build/outputs/apk/debug/app-debug.apk` çalıştırın.

Gradle debug APK’yı derleme ortamının debug anahtarıyla imzalar. Farklı ortamlarda üretilen APK’lar farklı anahtarlar kullanabilir. Yerinde güncelleme için önceki sürümle aynı imza gerekir.

1.7.2 sürümünün Releases APK’sı 1.7.0 ve 1.7.1 üzerine kurulur. Daha önce dışa aktardığınız dosyalara yeni desteklenen içeriği eklemek için sohbeti yeniden içe aktarın ve kaydedin veya GitHub’a tekrar yükleyin. 1.6.0 farklı imza kullandığı için yan yana kurulu kalabilir. Paylaşım menüsünde **AI Chat Archiver 1.7** uygulamasını seçin. GitHub deposu, erişim anahtarı, yasak kelimeler ve kayıt konumları her kurulum için ayrı tutulur.

## Kullanım

1. Desteklenen bir sağlayıcıda sohbetin herkese açık paylaşım bağlantısını oluşturun. Gemini’de kişisel `/app/…` adresi yerine sohbetin **Paylaş** menüsünü kullanın. Android paylaşım menüsünden **AI Chat Archiver** uygulamasını seçin veya bağlantıyı uygulamaya yapıştırıp **Sohbeti içe aktar** düğmesine dokunun.
2. **Markdown önizlemesi** içeriği biçimli gösterir. **Kaynak** düğmesi Markdown metnini açar. Eksik içerik uyarısı görürseniz kaydetmeden önce mesajları kontrol edin.
3. **Markdown dosyasını kaydet** düğmesiyle Android dosya seçicisinde cihazda bir klasör seçin. Örneğin **İndirilenler** klasörünü seçin. Android dosya erişim iznini koruduğu sürece aynı bağlantıyı tekrar kaydetmek mevcut dosyayı günceller.
4. GitHub için varsayılan dalı bulunan bir public veya private depo kullanın. Fine-grained personal access token oluşturup yalnızca bu depoyu seçin ve **Repository permissions → Contents → Read and write** izni verin.
5. **GitHub ayarları** ekranına `sahip/depo` ile anahtarı girip kaydedin. Sonraki açılışta depo alanı doldurulur ve kayıtlı anahtar maskeli görünür. **Anahtarı değiştir** ile yeni bir anahtar girebilirsiniz. **GitHub’a yükle** düğmesini kullanıp hedefi onaylayın. Public depolardaki arşivler herkes tarafından görülebilir.

### Görseller ve kontrol listeleri

- Uygulama, ChatGPT paylaşımında mesaj metninden ayrı sunulan görselleri ve gruplu kontrol listelerini de okur. Bölüm başlıkları ve kutucuklar Markdown’a aktarılır. ChatGPT’ye özgü kart tasarımı ve ilerleme sayacı aktarılmaz.
- Bazı ChatGPT kartlarının metninde yalnızca başlık, `/` ve kopyalama düğmesi görünür. Uygulama desteklenen kartların bölüm ve madde dizilerini doğrudan paylaşım verisinden okur, sayfadaki kodu çalıştırmaz. Paylaşım verisinde bulunmayan veya çalıştırma sırasında üretilen görevler aktarılamayabilir.
- Paylaşımın sunduğu görseller mesajın içinde gösterilir. Uygulama gömülü görselleri ve sağlayıcının izin verilen HTTPS adreslerindeki JPEG, PNG, GIF ve WebP dosyalarını alır. Görsel başına 8 MB, sohbet başına en fazla 32 görsel adresi ve toplam 12 MB sınırı vardır. İçe aktarma ayarındaki boyut sınırı daha düşükse toplam için o değer kullanılır. Eksik ekler ve indirilemeyen görseller için önizlemede uyarı çıkar.
- Telefona kaydederken görsel verileri tek Markdown dosyasına `data:` bağlantılarıyla gömülür. Bunları gösterebilen bir Markdown okuyucu kullanın. **Kaynak** görünümü GitHub için hazırlanan göreli yolları gösterir.
- GitHub’a yüklemeyi onayladığınızda uygulama Markdown ve görselleri tek commit ile kaydeder. Görseller `conversations/images/` altında içeriklerine göre adlandırılır. Aynı görsel tekrar kullanıldığında dosya yolu da aynı olur. Yasak kelime taraması görsellerin içindeki yazıları kapsamaz.
- İşaretli ve boş kontrol listesi maddeleri Markdown’da `- [x]` ve `- [ ]` biçiminde saklanır. Önizleme, paylaşım anındaki durumu salt okunur kutucuklarla gösterir.

### Claude tarayıcı doğrulaması istediğinde

1. Uygulamada **Claude kaynağını aç** düğmesine dokunun. Gerekiyorsa tarayıcıda doğrulamayı tamamlayın. Açılan JSON, o paylaşımın başlığını, mesajlarını ve özgün Markdown metnini içerir.
2. JSON metninin tamamını seçip kopyalayın. Uygulamaya dönüp **Kaynağı panodan al** düğmesine dokunun. Tarayıcı dosyayı indirdiyse **İndirilen JSON dosyasını seç** ile açın. Uygulama paylaşım kimliğini kontrol eder ve kullanıcı ile asistan mesajlarını önizlemeye getirir. Bu arşiv otomatik içe aktarımla aynı dosya adını kullanır.
3. Yalnızca bir bölümü arşivlemek için **Sayfadan seçili metni aktar → Tarayıcıda aç** yolunu kullanın. Bölümü kopyalayıp uygulamada **Biçimli yapıştır** düğmesine dokunun. Tarayıcı HTML verdiğinde başlıklar, kod blokları, listeler, tablolar ve bağlantılar Markdown’a dönüştürülür. Yalnızca düz metin varsa kaybolan biçimler için tam sohbet kaynağını kullanabilirsiniz. Seçili metin arşivleri `-tarayici` ekiyle ayrı kaydedilir.

Pano yalnızca ilgili düğmeye dokunduğunuzda okunur. Kaynak dosyası ve pano içeriği telefonda işlenir.

**İçe aktarma ayarları** ekranında sağlayıcı yanıtı boyut sınırını (1–128 MB, varsayılan 32 MB) ve okuma zaman aşımını (5–600 saniye, varsayılan 60 saniye) değiştirebilirsiniz. Zaman aşımı, veri gelmeden beklenecek süreyi belirler. Kaydedilen değerler sonraki içe aktarmalarda kullanılır.

**İçe aktarma ayarları → Yasak kelimeler** alanına `gizli, parola; proje adı` gibi bir liste girip **Kaydet** düğmesine dokunun. Liste cihazdaki SharedPreferences alanında saklanır. Uygulama, açık sohbeti ve sonraki içe aktarmaları kontrol eder. Başlık, bağlantılar ve kod blokları dahil Markdown dosyasının tamamında büyük/küçük harfe bakmadan arama yapar. Bir ifadenin sözcük içinde geçmesi de eşleşme sayılır. Bulunan ifadeler önizleme ekranında ve GitHub yükleme onayında gösterilir. Kaydetmeye veya yüklemeye devam edebilirsiniz. Uyarıları kapatmak için listeyi temizleyip kaydedin.

Yeni dosyalar sohbet başlığını kullanır. GitHub dosyalarının adında, aynı başlıklı sohbetleri ayırt eden kısa bir ek bulunur. Aynı bağlantı tekrar yüklendiğinde uygulama mevcut dosyanın SHA değerini alıp dosyayı deponun varsayılan dalında günceller. Eski sürümlerde kimlikle adlandırılan mevcut dosyalar kendi adlarıyla güncellenir.

## Veri akışı ve desteklenen içerik

Uygulama paylaşım içeriğini doğrudan ilgili sağlayıcıdan HTTPS üzerinden alır. Sohbeti sağlayıcının paylaşım sayfasından veya herkese açık paylaşım uç noktasından okur. Microsoft Copilot ve diğer listelenmeyen sağlayıcıların paylaşım biçimleri henüz desteklenmez. Ayrıştırma ve önizleme telefonda çalışır. Önizleme ağ ve JavaScript erişimi kapalı olarak oluşturulur. Arşiv, kullanıcı yüklemeyi onayladığında GitHub API’ye gönderilir. Yerel dosya hedefini Android dosya seçicisinden kullanıcı belirler. Uygulama telemetri veya harici arka uç kullanmaz.

GitHub anahtarı Android Keystore’da oluşturulan AES-256 anahtarıyla GCM modunda şifrelenir. Şifreli değer uygulamanın özel depolama alanında saklanır. **GitHub ayarları → Kayıtlı anahtarı sil** anahtarı cihazdan kaldırır.

Dışa aktarılan içerik paylaşım sayfasının sunduğu verilerle sınırlıdır. Özel, süresi dolmuş veya giriş gerektiren bağlantılar açılamaz. Sağlayıcı bir görseli gizlerse veya yalnızca ek kimliği sunarsa uygulama bunu eksik ek olarak işaretler. Sağlayıcıların paylaşım sayfası biçimi değişirse bazı bağlantıların ayrıştırılması için uygulama güncellemesi gerekebilir.

## Geliştirme

JDK 17, Android SDK Platform 35 ve Build Tools 35.0.0 kurun. `ANDROID_HOME` değişkenini SDK dizinine ayarlayın veya projeyi Android Studio ile açın.

```sh
./gradlew testDebugUnitTest assembleDebug
"$ANDROID_HOME/build-tools/35.0.0/apksigner" verify --verbose app/build/outputs/apk/debug/app-debug.apk
```

Windows’ta `gradlew.bat` kullanın. GitHub Actions iş akışı her push, pull request ve manuel çalıştırmada birim testleri çalıştırır, debug APK’yı derler, imzasını doğrular ve artifact olarak yükler.

1.7.x Releases APK’sındaki ayrı paket kimliğiyle derlemek için `./gradlew -PparallelInstall assembleDebug` komutunu kullanın.
