# Threat Designer incelemesi ve TM Asistan geliştirme öncelikleri

**Tarih:** 30.11.2026
**İncelenen referans:** [awslabs/threat-designer](https://github.com/awslabs/threat-designer), commit `bc067d7`

## Özet

Analiz disiplini TM Asistan'da daha güçlü, analistin çalışma deneyimi referansta daha olgun. Mevcut akışı değiştirmeye gerek yok. Öncelik, analistin emeğini kaybettiren ve karar güvenilirliğini zayıflatan noktaları kapatmak.

**Yöntem ve sınırlar:** İki uygulama da çalıştırılmadı. Referans; kodu, kullanım kılavuzları ve repodaki ekran görüntüleri üzerinden, TM Asistan ise kodu üzerinden değerlendirildi. Efor tahminleri kabadır.

## 1. Referans uygulama

### İşlevler

Threat Designer, mimari diyagram görselinden (isteğe bağlı açıklama ve varsayımlarla) varlıkları, veri akışlarını, güven sınırlarını ve STRIDE veya MAESTRO tehditlerini bir LLM ajanıyla üretir. Ajan, kapsam boşluğu analizi yapmadan çalışmayı bitiremez.

Öne çıkan özellikler:

- Yönlendirme talimatıyla yeniden üretim (yıldızlanan tehditler korunur)
- Mimari değiştiğinde fark tabanlı yeni sürüm
- Tehdit bazında saldırı ağacı
- Sohbet asistanı (Sentry)
- Kuruma ait doküman alanları (Spaces)
- Paylaşım, rol ve düzenleme kilidi
- PDF, DOCX, XLSX, Markdown ve JSON dışa aktarım

### UI-UX

| Güçlü yanlar | Zayıf yanlar |
|---|---|
| 6 adımlı giriş sihirbazı ve son kontrol ekranı | İlerleme göstergesi sade, ancak kılavuza göre tipik işlem süresi 30 dakika |
| Küçük diyagramlı, risk sayılı katalog kartları | Elle kaydetme; sayfadan çıkınca kaydedilmemiş değişiklik kayboluyor |
| Tek ekranda okunan tehdit kartları ve filtreleme | Başlık yolunda kayıt adı yerine UUID görünüyor |
| Liste ile yan yana asistan ve saldırı ağacı paneli | Kabul/red akışı yok, yalnızca yıldızlama |
| Grafiklerden oluşan "Insights" görünümü | Tehditte olasılık var, olasılık × etki skoru yok |

### TM Asistan'ın güçlü olduğu ve korunması gereken noktalar

- Model onay kapısı
- Dokümandan kanıt alıntıları
- Deterministik kural motoru
- İzi görülebilen risk skoru
- Uzman kararları ve denetim izi
- Tüm bileşenlerin banka içinde çalışması

## 2. Geliştirme listesi

Efor: **K** küçük, **O** orta, **B** büyük. Maddeler yüksek öncelikten düşüğe sıralıdır.

| # | Öncelik | Madde | Efor |
|---|---|---|---|
| 1 | P0 | Kaydedilmemiş düzenlemelerin korunması | K |
| 2 | P0 | Toplu kabulde "uygulanmaz" tehditler | K |
| 3 | P0 | Modele dönüşte kararların korunması | O-B |
| 4 | Ertelendi | Kimlik, yetki ve eşzamanlılık | B |
| 5 | P1 | Tehdit inceleme ekranı | O |
| 6 | P1 | Rapor ve dışa aktarım | O |
| 7 | P1 | Girişte proje bağlamı | K-O |
| 8 | P1 | İnceleme yaşam döngüsü | K / B |
| 9 | P2 | Kapsam boşluğu turu | O |
| 10 | P2 | Talimatla yeniden üretim | O |
| 11 | P2 | Zengin tehdit yapısı | O |
| 12 | P2 | İlerleme ve gezinme | K |
| 13 | P2 | Etkileşimli özet | O |
| 14 | P3 | AI/LLM sistemleri için kurallar | O |
| 15 | P3 | Saldırı ağacı | B |
| 16 | P3 | İnceleme asistanı | B |
| 17 | P3 | Küçük iyileştirmeler | K |

### P0: Emek kaybı ve karar güvenilirliği

#### 1. Kaydedilmemiş düzenlemelerin korunması (K)

- **Sorun:** Model ekranında sekme değiştirmek veya tehdit listesinde başka satıra geçmek, yazılan düzenlemeleri uyarısız siliyor.
- **Öneri:** Ayrılmadan önce uyarı gösterilmeli. Karar vermeden "Kaydet" seçeneği eklenmeli.
- **İlgili dosyalar:** [ReviewDetail.tsx](../frontend/src/pages/ReviewDetail.tsx), [ModelEditor.tsx](../frontend/src/components/ModelEditor.tsx), [ThreatReview.tsx](../frontend/src/components/ThreatReview.tsx)

#### 2. Toplu kabulde "uygulanmaz" tehditler (K)

- **Sorun:** "Filtredeki bekleyenleri kabul et" işlemi, AI'ın uygulanmaz bulduğu tehditleri de kabul ediyor.
- **Öneri:** Bu tehditler toplu kabulden hariç tutulmalı veya onay penceresinde ayrıca sorulmalı.
- **İlgili dosya:** [ThreatReview.tsx](../frontend/src/components/ThreatReview.tsx) (`bulkAccept`)

#### 3. Modele dönüşte kararların korunması (O-B)

- **Sorun:** "Modele dön" işlemi tüm tehditleri ve uzman kararlarını siliyor.
- **Öneri:** Hedefi ve kuralı değişmeyen tehditlerin kararları yeni sürüme taşınmalı.
- **İlgili dosyalar:** [ReviewService.java](../backend/src/main/java/com/bank/tm/core/service/ReviewService.java) (`backToModel`), [PipelineOrchestrator.java](../backend/src/main/java/com/bank/tm/core/pipeline/PipelineOrchestrator.java) (`resetFrom`)

#### 4. Kimlik, yetki ve eşzamanlılık (B) — Ertelendi

- **Karar (30.11.2026):** Bu madde şimdilik kapsam dışı. Uygulama kurumsal bir bankada devreye alınırken o kurumun yetkilendirme akışına uyulması gerekebilir; roller de henüz net değil. Devreye alma planlanırken yeniden ele alınacak.
- **Sorun:** Kullanıcı adı sol menüde elle yazılıyor, bu nedenle denetim izindeki kişi bilgisi güvenilir değil. İki analist aynı tehdidi düzenlerse son yazan kazanıyor.
- **Öneri:** SSO, rol bazlı yetki ve kayıtlarda sürüm kontrolü. Canlı kullanım öncesi şart.
- **İlgili dosyalar:** [CurrentUser.java](../backend/src/main/java/com/bank/tm/app/web/CurrentUser.java), [App.tsx](../frontend/src/App.tsx)

### P1: Analistin günlük işi

#### 5. Tehdit inceleme ekranı (O)

- Detay paneli kaydırırken sabit kalmalı.
- Karardan sonra sıradaki bekleyen tehdide geçilmeli.
- Karar için klavye kısayolları eklenmeli.
- "AI: uygulanmaz" ve hedef bileşen filtreleri eklenmeli.
- Tehdidin AI varsayımları gösterilmeli (veri tutuluyor, ekranda görünmüyor).

#### 6. Rapor ve dışa aktarım (O)

- **Sorun:** Çıktı seçenekleri tarayıcıdan yazdırma ve JSON ile sınırlı. Rapordaki tehdit tablosu yalnızca kritik ve yüksek riskleri gösteriyor.
- **Öneri:** DOCX ve XLSX dışa aktarım eklenmeli. Rapora tam tehdit listesi girmeli.
- **İlgili dosyalar:** [ReportView.tsx](../frontend/src/components/ReportView.tsx), [ReportBuilder.java](../backend/src/main/java/com/bank/tm/core/service/ReportBuilder.java)

#### 7. Girişte proje bağlamı (K-O)

- "Proje açıklaması" ile "mevcut kontroller ve varsayımlar" alanları eklenmeli.
- Model ekranındaki varsayımlar düzenlenebilmeli (şu an salt okunur).
- Beklenen etki: daha az yanlış pozitif. Bu henüz ölçülmedi.

#### 8. İnceleme yaşam döngüsü

- Silme veya arşivleme ve çalışan işlemi iptal etme (K).
- Mevcut incelemeye yeni doküman ekleyip fark tabanlı yeni sürüm üretme (B).

### P2: Analiz kalitesi ve gezinme

#### 9. Kapsam boşluğu turu (O)

Bileşen × STRIDE kapsam matrisi çıkarılmalı ve boşluklar için ikinci bir LLM turu çalıştırılmalı. Şu an kural dışı ek öneri, istemde en fazla 2 ile sınırlı.

#### 10. Talimatla yeniden üretim (O)

Analist "içeriden tehditlere odaklan" gibi bir yönlendirmeyle yeniden üretim isteyebilmeli. Verilmiş kararlar korunmalı. Madde 3 ile aynı taşıma mantığını kullanır.

#### 11. Zengin tehdit yapısı (O)

Tehdit aktörü, ön koşullar ve etkilenen varlıklar ayrı alanlar olmalı. Değişiklik [threat-generation.output.schema.json](../contracts/llm/threat-generation.output.schema.json) kontratını ve istemi etkiler.

#### 12. İlerleme ve gezinme (K)

- 12 adımlı büyük kart, 5 fazlı ince bir şeride ve "sıradaki işlem" düğmesine dönüşmeli.
- Seçili sekme URL'ye yazılmalı.

#### 13. Etkileşimli özet (O)

Risk, STRIDE ve bileşen grafiklerine veya diyagram öğesine tıklandığında tehdit listesi filtrelenmeli.

### P3: Sonraki faz

#### 14. AI/LLM sistemleri için kurallar (O)

[threat-rules.json](../datasets/rules/threat-rules.json) içinde LLM'e özgü kural bulunamadı. Bankada gen AI projeleri inceleniyorsa bu madde P1'e alınmalı.

#### 15. Saldırı ağacı (B)

Yalnızca kritik tehditler için, istek üzerine üretilmeli.

#### 16. İnceleme asistanı (B)

İlk sürüm salt okunur olmalı. Sonraki sürümde değişiklikler yalnızca analist onayıyla uygulanmalı.

#### 17. Küçük iyileştirmeler (K)

Karanlık tema, uygulama içi kılavuz, inceleme listesinde sıralama.

## 3. Referanstan alınmaması gerekenler

- Onay kapısı olmayan uçtan uca ajan akışı
- Girdi olarak yalnızca diyagram görseli
- Yalnızca olasılığa dayalı risk değerlendirmesi
- AWS'ye bağlı altyapı (banka içinde çalışma şartıyla uyuşmaz)

## 4. Önerilen başlangıç

1. **İlk paket:** madde 1, madde 2 ve madde 5'ten panel sabitleme ile varsayımların gösterimi. Küçük işlerdir ve arayüzde kalır.
2. **Ardından:** madde 3 için tasarım.
