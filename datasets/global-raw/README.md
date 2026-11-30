# global-raw — açık kaynak ham bilgi dosyaları

Uygulama açılışında (`tm.knowledge.auto-seed`) `sources.json` içindeki dosyalar JSONL'e çevrilir ve
(gerçek LLM tanımlıysa, `tm.knowledge.auto-enrich`) zenginleştirilir. Çıktı `{tm.data-dir}/knowledge/` altına yazılır; bu dizindeki dosyalar repoya girmez.

`sources.json` alanları: `file`, `format` (csv | jsonl | stix), `source` (kaynak adı), `idPrefix`, `reference`.

- **csv**: başlık satırı `id,title,text,mitigation,tags,reference`; `tags` `;` ile ayrılır.
- **jsonl**: `datasets/knowledge-base` ile aynı şekil.
- **stix**: MITRE ATT&CK STIX 2.x paketi (`enterprise-attack.json`); `attack-pattern` nesneleri alınır.
  Dosya büyüktür; resmi MITRE deposundan indirip bu dizine koyun ve `sources.json`'a ekleyin (lisansı kontrol edin).

Ham dosya değişince (sha256) yeniden normalize edilir, içeriği değişmeyen kayıtlar tekrar zenginleştirilmez.
