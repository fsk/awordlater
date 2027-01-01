# awordlater · ilk geliştirme sürümü

Java 21, Spring Boot 3.5.15, Spring Data JPA, Spring Security, PostgreSQL 17 ve Flyway. Tek servis. Yerel geliştirme için proje kökünde bir defa parola üretin ve Compose'u başlatın.

```sh
test -f .env || echo "DB_PASSWORD=$(openssl rand -hex 24)" > .env
docker compose up --build
```

Boş bir veritabanında Flyway `V1`–`V29` dosyalarını sırayla uygular ve nihai ilişkisel şemayı oluşturur. Hibernate şemayı yalnızca doğrular. `GET /v1/me.premium` etkin üyelik çözümlemesinden türetilir. Desteklenen uygulama API'si yalnızca `/v1` altındadır. Kayıt ve giriş cihaz bilgisi ister.

Servis başladıktan sonra ayrı terminalde `python3 smoke.py` çalıştırın. Test iki yeni hesap ve örnek kelimeler bırakır. Sadece test ortamında kullanın. Harici PostgreSQL ile çalışırken DB_URL, DB_USER ve DB_PASSWORD vererek `./mvnw spring-boot:run` kullanabilirsiniz. Otomatik doğrulama için `./mvnw clean verify` Testcontainers ile PostgreSQL 17 ayağa kaldırır. Birleşik JaCoCo raporu `target/site/jacoco-merged/` altındadır. CI ve kalite kapıları `docs/quality/` içindedir. Ayrıntılar `docs/architecture.md` içindedir.

Önceki Flyway geçmişini (`V1__legacy_schema` … `V4__relational_finalize`) uygulamış yerel geliştirme veritabanları bu yeni geçmişle devam edemez. Böyle bir veritabanını açıkça sıfırlayın; ardından uygulamayı boş şema üzerinde yeniden başlatın. Bu depo mevcut veritabanını veya Docker volume'unu kendiliğinden silmez.

## HTTP sözleşmesi

Kök adres http://127.0.0.1:8080. JSON kullanılır. Kayıt ve giriş dışında Authorization başlığında Bearer ve bir boşluk ardından token verin. Token 30 gün geçerli. Cihaz kimlik bilgisi Keychain veya Android Keystore korumalı depoda saklanır. Cihazsız kayıt veya giriş desteklenmez.

| Metot ve yol | Gövde veya sonuç |
|---|---|
| POST /v1/register | email, password, zone, installationId, displayName, platform. token, deviceId ve deviceCredential döner |
| POST /v1/login | email, password, installationId, deviceCredential, displayName, platform |
| POST /v1/login/replace | selectionToken ve deviceId. Limit dolunca mevcut cihazı değiştirir |
| GET /v1/me/devices | Cihaz listesi. Sır, özet veya başka hesabın cihazı dönmez |
| POST /v1/words | word, sourceLanguage, targetLanguage, meanings; isteğe bağlı entryType ve partOfSpeech |
| POST /v1/ai/dictionary/complete | Premium AI sözlük tamamlama. Kişisel kelime oluşturmaz |
| GET /v1/me/ai-usage | Günlük AI üretim kotası |
| POST /v1/ai/dictionary/{id}/reports | Yayınlanmış sözlük sürümü için içerik bildirimi |
| POST /v1/logout | Mevcut oturumu kapatır |
| GET /v1/me | Hesabın yerel tarihi, saat dilimi, premium durumu ve günlük kullanım |
| GET /v1/words | Sayfalanmış kelime listesi. İsteğe bağlı `learned=true|false` |
| POST /v1/learning/flashcards/next | Kart seçer. `requestId` ve `mode` ister |
| POST /v1/learning/flashcards/{interactionId}/assessment | `REMEMBERED` veya `NOT_REMEMBERED` |
| GET /v1/learning/progress | Öğrenme özeti |
| GET /v1/learning/history | Sayfalanmış öğrenme geçmişi |
| PUT /v1/words/{id}/learned | `{"learned": true|false}` |
| PUT /v1/words/{id} | Güncelleme. Var olan anlam id'leri korunabilir |
| DELETE /v1/words/{id} | Geri dönüşüm kutusuna taşır. Kota iade edilmez |
| PUT /v1/plans/{uuid} | {"start":"2030-01-01T08:00:00Z","minutes":600,"count":10} |

Örnek tarihi önümüzdeki 24 saat içinde bir zamanla değiştirin. Her plan için istemci yeni UUID üretir. Ağ hatasında aynı UUID ve gövdeyle tekrar deneyin. Yanıt at ve wordId çiftlerinden oluşur. Mobil istemci sözlükten eşleştirir ve yerel bildirimi kurar. Plan tek seferliktir. Günlük 10 ekleme ve 10 bildirim hakkı hesap saat dilimine göre işlem görür. Plan oluşturulunca hak ayrılır, teslimat beklenmez. Premium günlük kotayı kaldırır. İstek başına süre en çok 1440 dakika, adet dakika sayısını aşamaz. Aralık zaman dilimlerine bölünür ve her birinden rastgele bir an seçilir. Ayrıntılı sözleşme `docs/api-contract.md` içindedir.

400 geçersiz veri, 401 oturum yok, 404 kayıt bulunamadı, 409 çakışma veya boş sözlük, 429 günlük limit. `/v2` yolları yoktur.

## Mobil

native/ios/StudyView.swift ve native/android/StudyScreen.kt bağımsız ekran bileşenleridir. SwiftUI ve Compose Material 3 projelerinde GET /words yanıtını Entry listesine dönüştürüp StudyView(entries: liste) veya StudyScreen(liste) çağırın. Henüz uygulama projesi, ağ bağlantısı, yerel depolama ve bildirim kurulumu yok.

## Yayın öncesi

Yerel API'yi doğrudan internete açmayın. TLS, giriş denemesi sınırları, e-posta doğrulama, şifre yenileme, sosyal giriş, mağaza ve reklam doğrulaması, zamanlanmış plan yönetimi, eski plan ve oturum temizliği henüz eklenmedi. Premium varsayılan olarak kapalı. Üretim veritabanında ayrı kısıtlı yetkili kullanıcı kullanın.

## Documentation

Product specifications and the implementation roadmap are written in English.

| Area | Location |
|---|---|
| Product index | [docs/product/README.md](docs/product/README.md) |
| Current architecture | [docs/architecture.md](docs/architecture.md) |
| Current API contract | [docs/api-contract.md](docs/api-contract.md) |
| Target design | [docs/design/target-architecture.md](docs/design/target-architecture.md) |
| Subscription design | [docs/design/subscription/README.md](docs/design/subscription/README.md) |
| Gap analysis | [docs/design/current-state-gap-analysis.md](docs/design/current-state-gap-analysis.md) |
| Roadmap | [docs/roadmap/README.md](docs/roadmap/README.md) |
| ADRs | [docs/adr/README.md](docs/adr/README.md) |
| Quality gates | [docs/quality/quality-gates.md](docs/quality/quality-gates.md) |

Approved future behavior is not implemented until the corresponding roadmap phase lands. Historical refactoring and review records remain under `docs/`.
