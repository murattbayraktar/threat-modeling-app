# Bilgi adımı (RAG) ekranı: Ceyda'nın uygulaması ile karşılaştırma ve iyileştirme önerileri

**Tarih:** 20.12.2026
**Konu:** Akış çubuğundaki "Bilgi" adımının ekranı. Sol listedeki gruplama mantığı ve getirilen kaynakların gösterimi.
**İncelenen:** `threat-modelling-ceyda/threat-modelling` (Next.js + FastAPI), 3. adım "İlgili bilgi toplandı"
**Karşılaştırılan:** bu repo, `CandidatesPanel.tsx` ve `Stages.java` içindeki `Retrieval` aşaması
**Durum:** Öneri 1-4 `feature/uximpv1` dalında uygulandı (20.12.2026, `CandidatesPanel.tsx`). Öneri 6'nın yalnızca gösterim kısmı `feature/uximpv2` dalında uygulandı (21.12.2026): `GET /api/reviews/{id}/passages`, `DocumentSearch.java`; sonuç LLM'e verilmiyor. Öneri 5 ve 6'nın prompta verilen kısmı henüz yapılmadı.
**Bağlam:** Aynı gün, 9 kutulu tıklanabilir adım çubuğu (`StepRail`) `main`'e alındı (merge `87148f5`). Bu inceleme o çubuktaki "Bilgi" kutusunun açtığı ekranla ilgili. Çalışma dalı: `feature/uximpv1`.
**İlgili belgeler:** `tehdit-modelleme-platformu-karsilastirma.md` (01.12.2026, genel özellik karşılaştırması)

## Soru
Diğer uygulamada Bilgi panelinin solundaki menü bileşenlere göre gruplanmış gibi görünüyor. Buradaki mantık bizimkinden nasıl farklı ve neler iyileştirilebilir?

## Diğer uygulama nasıl çalışıyor
Bilgi adımı **model öğesi** (bileşen veya veri akışı) bazında çalışıyor (`backend/app/pipeline/step3_knowledge.py`).

- Her bileşen ve her akış için bir sorgu kuruluyor.
  - Bileşen: ad, tür, teknoloji, açıklama, "internete açık", kimlik doğrulama yöntemi.
  - Akış: kaynak, hedef, protokol, veri sınıfları, açıklama; şifrelenmemişse "şifrelenmemiş trafik", kimlik doğrulaması yoksa "kimlik doğrulaması olmayan çağrı" ifadesi.
  - Sorgu en fazla 600 karakter.
- Öğe başına en fazla 6 bilgi tabanı kaynağı (`PER_ELEMENT`) getiriliyor. Arama hibrit: tam metin + vektör, RRF ile birleştirilir.
- Aynı sorgu doküman metnine de soruluyor; öğe başına en fazla 3 **doküman bölümü** (`PASSAGES_PER_ELEMENT`, `document_search`) getiriliyor.
- Kontrol niteliğindeki kaynaklar (ISO 27001, NIST 800-53, ASVS, TR mevzuat) tehdit üretim bağlamından ayrı tutuluyor; model "çözüm dili" kullanmasın diye.
- Ekran (`retrieval-panel.tsx`):
  - Sol: öğe adları ve her birinin kaynak sayısı (rozet).
  - Sağ: seçili öğenin sorgusu; kaynaklar (kimlik, başlık, kaynak türü, "Doğrulanacak" rozeti, skor, hangi motor buldu); "Dokümandan getirilen bölümler".
  - Alt not: toplam N farklı kaynak kimliği getirildi; tehdit üretiminde LLM'e yalnızca bu kimlikler verilir, başka kimlik yazarsa doğrulamada reddedilir.

## Bizim uygulama nasıl çalışıyor
Bilgi adımı **kural adayı** bazında çalışıyor (`backend/.../core/pipeline/Stages.java`, `Retrieval`; ekran `frontend/src/components/CandidatesPanel.tsx`).

- Sorgu: kuraldaki sabit `ragQuery` + aday başlığı. Bileşenin kendi özellikleri sorguya girmiyor.
- Bileşen türü ve STRIDE yalnızca etiket filtresi olarak kullanılıyor (akışta kaynak ve hedef bileşen türleri de).
- Sonuç: aday başına 6 kaynak, kaynak türü başına en fazla 2 (`retrievalPerCandidate`, `retrievalMaxPerSource`; Sistem parametreleri → Akış ayarları).
- Ekran: solda aday tehditlerin düz tablosu (Kural, STRIDE, Hedef, Aday başlık, Kaynak sayısı); sağda seçili adayın açıklaması, RAG sorgusu ve getirilen kaynaklar (kimlik, skor, başlık, kaynak türü, önlem).
- Doküman bölümü getirilmiyor.

## Farklar
| | Ceyda | Bizim |
|---|---|---|
| Gruplama birimi | Bileşen / akış | Kural adayı |
| Liste | Öğe sayısı kadar satır (görüntüde 11) | Aday sayısı kadar, bileşenlere dağılmış karışık tablo |
| Sorgu | Öğenin gerçek özelliklerinden | Kuralın sabit metni, projeye özgü değil |
| Doküman bağlamı | Getirilir ve gösterilir | Yok |
| Kaynak ayrımı | Kontrol kaynakları tehdit bağlamından ayrılır | Ayrım yok |
| "Doğrulanacak" rozeti | Var | Yok |
| Eşleşme türü | Anahtar kelime / anlamsal etiketi | Yalnızca sayısal skor (lexical ve vector skorları API'de var, ekranda yok) |
| Özet | "N farklı kaynak; LLM yalnızca bunları görür" | Yalnızca arama modu |

**Bizim yaklaşımın güçlü yanı:** kuralın STRIDE ve hedef bilgisiyle kaynaklar daha isabetli süzülüyor; izlenebilirlik aday düzeyinde.
**Ceyda'nın güçlü yanı:** okunabilirlik. "Transfer Servisi için ne bilgi getirildi?" sorusu tek bakışta cevaplanıyor.

## Önerilen iyileştirmeler
Küçükten büyüğe. 1-4 yalnızca arayüz, düşük riskli.

1. **Sol listeyi bileşene göre grupla.** Adayları `targetId`'ye göre grupla; başlıkta bileşen veya akış adı, aday sayısı ve toplam kaynak sayısı. Gruba tıklayınca altında o bileşenin adayları açılsın, adaya tıklayınca sağda mevcut kaynak paneli görünsün. Backend değişmez.
2. **Sağ panelde öğe özeti.** Seçili bileşenin türü, teknolojisi, internete açık mı, kimlik doğrulaması. Veri modelde zaten var.
3. **Skorun yanına eşleşme türü.** "Anahtar kelime / Anlamsal" etiketi; `lexical` ve `vector` skorları API'de hazır.
4. **Üstte özet satırı.** "X farklı kaynak getirildi; tehdit üretimi yalnızca bunları kullanır." Retrieval çıktısındaki benzersiz kimliklerden hesaplanır.
5. **Sorguyu zenginleştir** (backend). Kural sorgusuna bileşen teknolojisi, "internete açık", akışta "şifrelenmemiş" / "kimlik doğrulaması yok" ifadelerini ekle. Getirilen kaynakları değiştirir; mevcut örnek projelerde önce/sonra karşılaştırması gerekir.
6. **Dokümandan bölüm getirme** (backend, en büyük iş). Doküman bölümlerinde arama yapıp öğe başına birkaç parça göstermek; tehdit üretim promptuna da verilirse tehditler projeye daha özgü olur. Prompt ve şema değişikliği gerektirir.

## Karar / sonraki adım
- 5 ve 6 akışın çıktısını değiştirdiği için 1-4'ten ayrı ele alınacak.
- Önerilen sıra: önce 1-4 (tek dalda, yalnızca arayüz), sonra 5, en son 6.
- 1-4 yapıldı: aday listesi bileşen/akış bazında gruplanıyor (74 aday, 31 öğe), sağda öğe özeti, eşleşme türü etiketi ve üstte "N farklı kaynak" özeti var.
- Sıradaki karar: 5 (sorgu zenginleştirme) için önce/sonra karşılaştırması.
