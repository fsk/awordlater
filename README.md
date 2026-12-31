# awordlater · ilk geliştirme sürümü

Java 21, Spring Boot 3.5.15, Spring Data JPA, Spring Security, PostgreSQL 17 ve Flyway. Tek servis. Yerel geliştirme için proje kökünde bir defa parola üretin ve Compose'u başlatın.

```sh
test -f .env || echo "DB_PASSWORD=$(openssl rand -hex 24)" > .env
docker compose up --build
```

Boş bir veritabanında Flyway `V1`–`V21` dosyalarını sırayla uygular ve nihai ilişkisel şemayı oluşturur. Hibernate şemayı yalnızca doğrular. `GET /v1/me.premium` etkin üyelik çözümlemesinden türetilir. Kayıt ve giriş `POST /v2/register` ile `POST /v2/login` üzerinden cihaz bağlar.

Servis başladıktan sonra ayrı terminalde `python3 smoke.py` çalıştırın. Test iki yeni hesap ve örnek kelimeler bırakır. Sadece test ortamında kullanın. Harici PostgreSQL ile çalışırken DB_URL, DB_USER ve DB_PASSWORD vererek `./mvnw spring-boot:run` kullanabilirsiniz. Otomatik doğrulama için `./mvnw clean verify` Testcontainers ile PostgreSQL 17 ayağa kaldırır. Birleşik JaCoCo raporu `target/site/jacoco-merged/` altındadır. CI ve kalite kapıları `docs/quality/` içindedir. Ayrıntılar `docs/architecture.md` içindedir.

Önceki Flyway geçmişini (`V1__legacy_schema` … `V4__relational_finalize`) uygulamış yerel geliştirme veritabanları bu yeni geçmişle devam edemez. Böyle bir veritabanını açıkça sıfırlayın; ardından uygulamayı boş şema üzerinde yeniden başlatın. Bu depo mevcut veritabanını veya Docker volume'unu kendiliğinden silmez.

## HTTP sözleşmesi

Kök adres http://127.0.0.1:8080. JSON kullanılır. Kayıt ve giriş dışında Authorization başlığında Bearer ve bir boşluk ardından token verin. Token 30 gün geçerli. Cihaz kimlik bilgisi Keychain veya Android Keystore korumalı depoda saklanır. `POST /v1/register` ve `POST /v1/login` cihazsız oturum üretmez; 400 döner.

| Metot ve yol | Gövde veya sonuç |
|---|---|
| POST /v2/register | email, password, zone, installationId, displayName, platform. token, deviceId ve deviceCredential döner |
| POST /v2/login | email, password, installationId, deviceCredential, displayName, platform |
| POST /v2/login/replace | selectionToken ve deviceId. Limit dolunca mevcut cihazı değiştirir |
| GET /v1/me/devices | Cihaz listesi. Sır, özet veya başka hesabın cihazı dönmez |
| POST /v2/words | word, sourceLanguage, targetLanguage, meanings |
| POST /logout | Mevcut oturumu kapatır |
| GET /me | Hesabın yerel tarihi, saat dilimi, premium durumu ve günlük kullanım |
| POST /words | {"word":"Eventually","meanings":["sonunda","nihayetinde"],"synonyms":["ultimately"],"language":"İngilizce"} |
| GET /words | id ve content içeren liste. Mobil çalışma destesi bu listeyi kullanır |
| PUT /words/{id} | POST ile aynı gövde, tam güncelleme |
| DELETE /words/{id} | Silme günlük hakkı iade etmez |
| PUT /plans/{uuid} | {"start":"2030-01-01T08:00:00Z","minutes":600,"count":10} |

Örnek tarihi önümüzdeki 24 saat içinde bir zamanla değiştirin. Her plan için istemci yeni UUID üretir. Ağ hatasında aynı UUID ve gövdeyle tekrar deneyin. Yanıt at ve wordId çiftlerinden oluşur. Mobil istemci sözlükten eşleştirir ve yerel bildirimi kurar. Plan tek seferliktir. Günlük 10 ekleme ve 10 bildirim hakkı hesap saat dilimine göre işlem görür. Plan oluşturulunca hak ayrılır, teslimat beklenmez. Premium günlük kotayı kaldırır. İstek başına süre en çok 1440 dakika, adet dakika sayısını aşamaz. Aralık zaman dilimlerine bölünür ve her birinden rastgele bir an seçilir. Ayrıntılı sözleşme `docs/api-contract.md` içindedir.

400 geçersiz veri, 401 oturum yok, 404 kayıt bulunamadı, 409 çakışma veya boş sözlük, 429 günlük limit.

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
