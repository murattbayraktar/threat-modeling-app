/* İnceleme dokümanları için ekleme anında yapılan denetimler. */

// Sunucudaki ayrıştırıcıların ve görsel/OCR akışının kabul ettiği uzantılar
const SUPPORTED = /\.(docx|pdf|md|markdown|txt|text|drawio|dio|drawio\.xml|png|jpe?g|gif|bmp|webp|tiff?)$/i;
export const ACCEPT = '.docx,.pdf,.md,.markdown,.txt,.text,.drawio,.dio,.xml,.png,.jpg,.jpeg,.gif,.bmp,.webp,.tif,.tiff';

// backend application.yml → spring.servlet.multipart ile aynı tutulmalı
export const MAX_FILE_MB = 25;
export const MAX_TOTAL_MB = 100;
const MB = 1024 * 1024;

export interface AcceptedFile {
  file: File;
  /** Yeniden adlandırılmadan önceki ad; aynı dosyanın ikinci kez eklenmesini yakalamak için */
  originalName: string;
}

/** "a.pdf" listede varsa "a (2).pdf" döner. Sunucu çıkarılan metni dosya adıyla eşlediği için adlar tekil olmalı. */
function uniqueName(name: string, taken: Set<string>): string {
  const [, stem, ext = ''] = /^(.*?)(\.drawio\.xml|\.[^.]*)?$/i.exec(name)!;
  let candidate = name;
  for (let n = 2; taken.has(candidate); n++) candidate = `${stem} (${n})${ext}`;
  return candidate;
}

export function checkFiles(current: AcceptedFile[], incoming: File[]): { accepted: AcceptedFile[]; messages: string[] } {
  const all = [...current];
  const accepted: AcceptedFile[] = [];
  const messages: string[] = [];
  let total = current.reduce((sum, f) => sum + f.file.size, 0);
  for (const source of incoming) {
    const { name, size, lastModified, type } = source;
    if (!SUPPORTED.test(name) && type !== 'text/plain') messages.push(`${name}: desteklenmeyen dosya türü, eklenmedi.`);
    else if (size === 0) messages.push(`${name}: dosya boş, eklenmedi.`);
    else if (size > MAX_FILE_MB * MB) messages.push(`${name}: ${MAX_FILE_MB} MB sınırını aşıyor, eklenmedi.`);
    else if (all.some((f) => f.originalName === name && f.file.size === size && f.file.lastModified === lastModified)) messages.push(`${name}: zaten listede, tekrar eklenmedi.`);
    else if (total + size > MAX_TOTAL_MB * MB) messages.push(`${name}: toplam ${MAX_TOTAL_MB} MB sınırı aşılacağı için eklenmedi.`);
    else {
      const renamed = uniqueName(name, new Set(all.map((f) => f.file.name)));
      if (renamed !== name) messages.push(`${name}: aynı adlı başka bir dosya var, "${renamed}" olarak eklendi.`);
      const entry = { file: renamed === name ? source : new File([source], renamed, { type, lastModified }), originalName: name };
      all.push(entry);
      accepted.push(entry);
      total += size;
    }
  }
  return { accepted, messages };
}
