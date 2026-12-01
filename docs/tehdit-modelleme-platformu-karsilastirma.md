# "Tehdit Modelleme Platformu" incelemesi: eklenebilecek özellikler ve RAG kaynakları

**Tarih:** 01.12.2026
**İncelenen:** `threat-modelling-ceyda/threat-modelling` (http://localhost:3000)

## Özet

İki uygulama aynı akışı izliyor (model çıkarımı, onay, tehdit üretimi, uzman incelemesi). Diğer uygulama **içerik zenginliği ve çıktı tarafında** önde: 196 bilgi tabanı kaydı, 59 kural, 83 önlem, standart eşlemeleri, tehdit bazında doküman kanıtı, PDF/Excel/OTM çıktısı.

En yüksek getirili üç iş:

1. CWE, kontrol çerçeveleri (ASVS, NIST) ve mevzuat künyelerini bilgi tabanına eklemek.
2. Bankacılık iş mantığı ve yapay zekâ kurallarını eklemek (bizde 22, onlarda 59 kural).
3. Tehdit kaydına doküman kanıtını taşımak ve tam listeli Excel çıktısı vermek.

**Yöntem ve sınırlar:** Diğer uygulamanın dokümanları, bilgi tabanı, kural ve önlem katalogları, API'si ve üç ekranı (projeler, pano, bilgi tabanı) incelendi; bir tehdit kaydı okundu. Yeni analiz başlatılmadı, testleri çalıştırılmadı. README'sindeki davranış iddialarının çoğu ayrıca doğrulanmadı. Bizim taraf kod üzerinden kontrol edildi.

> **Güncelleme (01.12.2026):** CWE (46 kayıt) ve MASVS (24 kontrol) bilgi tabanına eklendi; toplam 149 kayıt. Aşağıdaki tablo ve bölüm 3.1, ekleme öncesi durumu gösterir.

## 1. Karşılaştırma

| Konu | TM Asistan (bizim) | Diğer uygulama |
|---|---|---|
| Teknoloji | Java/Spring, React | FastAPI, Next.js, PostgreSQL + pgvector |
| Bilgi tabanı | 69 JSONL kaydı + OWASP LLM Top 10 | 196 kayıt, 14 kaynak |
| Arama | BM25, embedding tanımlıysa hibrit | Tam metin + yerel embedding, RRF |
| Kurallar | 22 (JSON) | 59 (YAML), bankacılık odaklı |
| Önlemler | LLM önerisi, kaynak kimlikli | 83 maddelik katalog, ISO/NIST/ASVS eşlemeli |
| Doküman kanıtı | Sistem modeli öğelerinde | Model öğelerinde ve **her tehditte** (sayfa + alıntı) |
| Çıktı | Tarayıcıdan yazdırma, JSON | PDF, Excel, JSON, Open Threat Model |
| Pano | Metrik ekranı, rapor içinde risk matrisi | Analiz bazlı pano, tıklanabilir ısı haritası |

**Bizde olup onlarda görülmeyenler (korunmalı):** geçmiş inceleme ithalatı (banka emsali RAG), banka kontrol kataloğu yapısı, tarayıcıda LLM ve OCR, arayüzden yönetilen sistem parametreleri ve adım bazında model, kural ekranı, kurum içi Java mimarisi.

## 2. Eklenebilecek özellikler

Efor: **K** küçük, **O** orta, **B** büyük (kaba tahmin). "Yol haritası" sütunu, [Threat Designer karşılaştırmasındaki](threat-designer-karsilastirma-ve-yol-haritasi.md) madde numarasıdır.

| Öncelik | Özellik | Ne kazandırır | Efor | Yol haritası |
|---|---|---|---|---|
| P1 | **Tehditte doküman kanıtı:** hedef öğenin alıntısı tehdit kaydına, ekrana ve rapora | Analist bulguyu dokümana dönmeden doğrular | K-O | yeni |
| P1 | **Kanıtsız tehdidin "varsayım" işaretlenmesi** ve riske yansıması | Yanlış pozitif ayrışır | K | yeni |
| P1 | **Excel çıktısı ve raporda tam tehdit listesi** | Ekiplere aktarım | O | 6 |
| P1 | **Önlem kataloğu + kontrol eşlemesi:** önlemi kod seçer, LLM yalnız projeye uyarlar | Tutarlı, denetlenebilir öneri | O-B | yeni |
| P1 | **Sayısal risk kırılımı cümlesi** ("Olasılık 3 + 1 (internete açık) = 4") | Skor açıklanabilir olur; kural izimiz zaten var | K | yeni |
| P1 | **Yapay zekâ ve iş mantığı kuralları** (bölüm 4) | Kapsam | O | 14 (P3'ten yükseltilmeli) |
| P2 | **Olumsuzluk duyarlı kontrol kanıtı:** "yapılmaz", "planlanmaktadır" ifadeleri önlem var sayılmaz | Riskin yanlışlıkla düşmesini önler (kontrol kanıtıyla risk indirimi eklenirse şart) | O | yeni |
| P2 | **Pano:** ısı haritası, bileşen ve STRIDE dağılımı, ilk 5 bulgu, açık konular | Yönetim görünümü | O | 13 |
| P2 | **Yönetici özeti** (LLM taslağı, "AI üretti" etiketli, sayılardan yedek metin) | Rapor kalitesi | K-O | 6 |
| P2 | **Kayıtlı çıktı modu** (istem hash'i ile) | İnternetsiz, tekrarlanabilir demo; çağrılar zaten saklanıyor | O | yeni |
| P3 | **Open Threat Model çıktısı** | Başka araçlara aktarım; eşleme kayıplıdır | K-O | 6 |
| P3 | **Doküman parçalarında arama:** büyük dokümanda bileşen başına ilgili bölümler | Uzun dokümanda kayıp azalır | O | yeni |
| P3 | **vsdx ve Word içine gömülü şekil okuma** | Görsel modeli olmadan şema okuma | O-B | yeni |
| P3 | **LINDDUN gizlilik analizi** | KVKK bakışı | O | yeni |

**Alınmaması gerekenler:** rol seçiminin açılır listeden yapılması (kimlik doğrulama değildir; kimlik konusu zaten ertelendi) ve Python altyapısına geçiş.

## 3. RAG kaynakları

### 3.1 Diğer uygulamada hazır olanlar

Bizde **hiç olmayan** gruplar:

| Kaynak | Kayıt | Öneri |
|---|---|---|
| CWE | 43 | Al. En büyük boşluk. |
| ISO/IEC 27001:2022 Ek A | 30 | Al, ama kurum nüshasından doğrulayın (hepsi "doğrulanacak") |
| NIST SP 800-53 | 25 | Al |
| OWASP ASVS | 14 | Fikri al, kayıtları **5.0** ile yeniden yazın (onlarınki V1–V14, yani 4.x yapısı) |
| CAPEC | 8 | İsteğe bağlı |
| OWASP MASVS | 8 | Al (mobil projeler) |
| LINDDUN | 7 | Gizlilik analizi eklenirse |
| ATT&CK Mobile | 4 | Al |
| BDDK ve KVKK | 2 | Yalnız künye; madde düzeyinde içerik yok |

Ayrıca ATT&CK Enterprise 19 teknik (bizde 8). STRIDE, OWASP Top 10 ve API Top 10 iki tarafta da var.

**Kullanım koşulları**

- Depo Apache-2.0, telif Ceyda Altintas. Kayıtlar veya kurallar kopyalanırsa LICENSE/NOTICE atfı korunmalı; ayrıca sahibine haber vermek yerinde olur.
- OWASP kaynaklı özetler CC BY-SA 4.0 olarak işaretli.
- `THIRD_PARTY.md` ATT&CK'i "Apache-2.0" gösteriyor. MITRE'nin [kullanım koşulları](https://attack.mitre.org/resources/legal-and-branding/terms-of-use/) kendine özgü, ücretsiz bir lisans tanımlıyor; etiket kopyalanmadan düzeltilmeli.
- Kayıtlar 1–2 cümlelik özetler. Bizim şemaya (`id, source, title, text, mitigation, tags, reference`) dönüştürürken `mitigation` alanı ayrıca doldurulmalı. Embedding vektörleri taşınmamalı, kendi modelimizle üretilmeli.

### 3.2 İki uygulamada da eksik veya eskimiş

| Kaynak | Neden |
|---|---|
| [OWASP Top 10:2025](https://owasp.org/Top10/2025/) | İki uygulama da 2021 sürümünde. Yeni başlıklar: yazılım tedarik zinciri, istisnai durumların hatalı yönetimi |
| [OWASP ASVS 5.0](https://github.com/OWASP/ASVS) | Doğrulanabilir gereksinim düzeyinde önlem kaynağı |
| [OWASP Agentic Applications Top 10 (2026)](https://genai.owasp.org/resource/owasp-top-10-for-agentic-applications-for-2026/) | Ajan kullanan gen AI projeleri |
| MITRE ATLAS | Yapay zekâ sistemlerine özgü saldırı teknikleri |
| OWASP Cheat Sheet Series | Uygulanabilir önlem metni |
| [BDDK BSEBY](https://www.bddk.org.tr/Mevzuat/Liste/134) madde düzeyinde | Bankacılık için en değerli yerel kaynak |
| TCMB ödeme hizmetleri bilgi sistemleri düzenlemesi, PCI DSS 4.0.1 | Ödeme projeleri; güncel metin ve lisans durumu bu incelemede doğrulanmadı |
| **Kurumun kendi kontrol kataloğu ve geçmiş incelemeleri** | Bizimkiler hâlâ örnek veri; kalite etkisi en yüksek kaynak bunlar olur |

Mevzuat ve telifli standartlarda (ISO, PCI DSS) tam metin kullanımı hukuk/lisans onayı ister.

## 4. Alınabilecek kural fikirleri

Diğer uygulamanın kataloğundan, bizim 22 kuralda karşılığı olmayan veya daha genel kalan başlıklar:

| Alan | Kurallar |
|---|---|
| Ödeme | Limit sayacında yarış durumu, idempotency eksikliği, kontrol servisinde fail-open, istemciden gelen tutar/hesap |
| Kimlik | OTP deneme sınırı, SMS OTP (SIM değiştirme), uzun ömürlü token, yenileme token'ı rotasyonu, yönetici portalında MFA |
| API | Mass assignment, aşırı veri dönmesi, callback SSRF, webhook imzası, eski sürüm uçlar |
| Veri | Loglarda hassas veri, saklama süresi, yurt dışına aktarım, testte gerçek veri, uzun ömürlü imzalı URL |
| Mobil | Sertifika sabitleme, root/jailbreak, cihazda veri saklama, bildirim içeriği |
| Üçüncü taraf | Rıza iptali, tek onaylı kayıt, sağlayıcı kesintisi |
| Yapay zekâ | Prompt injection, dış LLM'e hassas veri, model dosyası bütünlüğü, otomatik kararın izlenememesi |

Bir kısmı kural motorumuzda bugün olmayan bilgileri (anahtar kelime eşleşmesi, doküman ifadesi) gerektirir; birebir taşınamaz.

## 5. Önerilen sıra

1. **Bilgi tabanı paketi (K-O):** CWE, MASVS, ATT&CK genişletmesi, NIST; ASVS 5.0 ve Top 10:2025.
2. **Kural paketi (O):** yapay zekâ, ödeme ve kimlik kuralları. Önce ve sonra değerlendirme setiyle recall ve fazla üretim ölçülmeli.
3. **Kanıt ve çıktı paketi (O):** tehditte kanıt, risk kırılımı cümlesi, Excel ve tam listeli rapor.
4. **Önlem kataloğu (O-B):** önce tasarım; banka kontrol kataloğuyla (`KAT-*`) ilişkisi netleştirilmeli.

Diğer uygulamanın değerlendirme setindeki örnek dokümanlar (6 PDF, 3'ünde beklenen bulgu listesi) bizim ölçüm setini büyütmek için de kullanılabilir. Bu dosyalar RAG'e konmamalı.
