import type { DocPassage,
  AuditEvent, Evaluation, LlmCallView, LlmMode, LlmTask, Meta, ModelVersion, ModelView, Report, RetrievedChunk,
  Review, ReviewDetail, ReviewSummary, Sample, SystemModel, ThreatCandidate, ThreatEvent, ThreatView, Mitigation,
  Decision, Stride, KnowledgeChunk, SystemSettings, SettingsResponse, SettingsTestResult, SettingChange, ModelListResponse, KnowledgeInfo, GlobalSeedStatus, BankJob, BankRecord,
  PgParsedDocument, PgParseResult, PgExtractResult,
} from './types';
import type { ImportResult, RuleKind, RuleSection, RulesData } from '../components/rules/types';

const USER_KEY = 'tm.user';

export function currentUser(): string {
  return localStorage.getItem(USER_KEY) || 'analist';
}

export function setCurrentUser(u: string) {
  localStorage.setItem(USER_KEY, u);
}

export class ApiError extends Error {
  constructor(public status: number, message: string) {
    super(message);
  }
}

async function request<T>(method: string, path: string, body?: unknown): Promise<T> {
  const headers: Record<string, string> = { 'X-User': currentUser() };
  let payload: BodyInit | undefined;
  if (body instanceof FormData) {
    payload = body;
  } else if (body !== undefined) {
    headers['Content-Type'] = 'application/json';
    payload = JSON.stringify(body);
  }
  let res: Response;
  try {
    res = await fetch(path, { method, headers, body: payload });
  } catch {
    throw new ApiError(0, 'Sunucuya ulaşılamadı. Bağlantınızı kontrol edip yeniden deneyin.');
  }
  const text = await res.text();
  if (!res.ok) {
    // Gövdesiz yanıtlarda tarayıcının İngilizce durum metni yerine Türkçe bir açıklama gösterilir
    let message = text || `Sunucu hatası (${res.status}). Biraz sonra yeniden deneyin.`;
    try {
      message = JSON.parse(text).error ?? message;
    } catch {
      /* düz metin hata */
    }
    if (res.status === 413) message = 'Yükleme boyutu sunucu sınırını aşıyor. Daha az veya daha küçük dosya ekleyin.';
    throw new ApiError(res.status, message);
  }
  return (text ? JSON.parse(text) : undefined) as T;
}

export interface ThreatUpdate {
  decision?: Decision;
  title?: string;
  description?: string;
  likelihood?: number;
  impact?: number;
  resetRisk?: boolean;
  rationale?: string;
  mitigations?: Mitigation[];
  note?: string;
}

export interface NewThreat {
  stride: Stride;
  targetId: string;
  title: string;
  description: string;
  likelihood?: number;
  impact?: number;
  mitigations?: Mitigation[];
  note?: string;
}

export const api = {
  meta: () => request<Meta>('GET', '/api/meta'),
  settings: () => request<SettingsResponse>('GET', '/api/settings'),
  saveSettings: (s: SystemSettings) => request<SettingsResponse>('PUT', '/api/settings', s),
  resetSettings: () => request<SettingsResponse>('POST', '/api/settings/reset'),
  testSettings: (target: 'llm' | 'embedding', s: SystemSettings) => request<SettingsTestResult[]>('POST', `/api/settings/test?target=${target}`, s),
  listModels: (task: string | null, s: SystemSettings) => request<ModelListResponse>('POST', `/api/settings/models${task ? `?task=${task}` : ''}`, s),
  settingsHistory: () => request<SettingChange[]>('GET', '/api/settings/history'),
  samples: () => request<Sample[]>('GET', '/api/samples'),
  sampleFile: async (name: string, file: string) => {
    const res = await fetch(`/api/samples/${name}/files/${encodeURIComponent(file)}`);
    return res.blob();
  },
  metrics: () => request<Record<string, unknown>>('GET', '/api/metrics'),
  rules: () => request<RulesData>('GET', '/api/rules'),
  createRule: (kind: RuleKind, rule: unknown) => request<RulesData>('POST', `/api/rules/${kind}`, rule),
  updateRule: (kind: RuleKind, id: string, rule: unknown) => request<RulesData>('PUT', `/api/rules/${kind}/${encodeURIComponent(id)}`, rule),
  deleteRule: (kind: RuleKind, id: string) => request<RulesData>('DELETE', `/api/rules/${kind}/${encodeURIComponent(id)}`),
  saveMethodology: (m: unknown) => request<RulesData>('PUT', '/api/rules/methodology', m),
  resetRules: (section: RuleSection) => request<RulesData>('POST', `/api/rules/${section}/reset`),
  exportRules: async () => {
    const res = await fetch('/api/rules/export', { headers: { 'X-User': currentUser() } });
    if (!res.ok) throw new ApiError(res.status, `Dosya indirilemedi (${res.status}).`);
    return res.blob();
  },
  importRules: (file: File, mode: string, apply: boolean) => {
    const form = new FormData();
    form.append('file', file);
    return request<ImportResult>('POST', `/api/rules/import?mode=${mode}&apply=${apply}`, form);
  },

  reviews: () => request<ReviewSummary[]>('GET', '/api/reviews'),
  deleteAllReviews: () => request<{ deleted: number }>('DELETE', '/api/reviews'),
  review: (id: string) => request<ReviewDetail>('GET', `/api/reviews/${id}`),
  createReview: (form: FormData) => request<Review>('POST', '/api/reviews', form),
  createFromSample: (name: string, llmMode: LlmMode, clientTexts?: Record<string, string>) =>
    request<Review>('POST', `/api/reviews/from-sample/${name}`, { llmMode, clientTexts }),
  documents: (id: string) => request<any[]>('GET', `/api/reviews/${id}/documents`),

  model: (id: string) => request<ModelView>('GET', `/api/reviews/${id}/model`),
  saveModel: (id: string, model: SystemModel) => request<ModelVersion>('PUT', `/api/reviews/${id}/model`, model),
  approveModel: (id: string) => request<ModelVersion>('POST', `/api/reviews/${id}/model/approve`),
  rejectModel: (id: string, note: string) => request<void>('POST', `/api/reviews/${id}/model/reject`, { note }),
  backToModel: (id: string) => request<ModelVersion>('POST', `/api/reviews/${id}/back-to-model`),

  candidates: (id: string) => request<ThreatCandidate[]>('GET', `/api/reviews/${id}/candidates`),
  retrieval: (id: string) => request<{ mode?: string; perCandidate?: Record<string, { id: string; score: number }[]>; chunks?: Record<string, KnowledgeChunk> }>('GET', `/api/reviews/${id}/retrieval`),
  passages: (id: string) => request<Record<string, DocPassage[]>>('GET', `/api/reviews/${id}/passages`),
  threats: (id: string) => request<ThreatView[]>('GET', `/api/reviews/${id}/threats`),
  updateThreat: (id: string, threatId: string, u: ThreatUpdate) => request<ThreatView>('PATCH', `/api/reviews/${id}/threats/${threatId}`, u),
  addThreat: (id: string, t: NewThreat) => request<ThreatView>('POST', `/api/reviews/${id}/threats`, t),
  completeReview: (id: string) => request<void>('POST', `/api/reviews/${id}/expert-review/complete`),
  reopenReview: (id: string) => request<void>('POST', `/api/reviews/${id}/expert-review/reopen`),

  retry: (id: string) => request<void>('POST', `/api/reviews/${id}/retry`),
  stop: (id: string) => request<void>('POST', `/api/reviews/${id}/stop`),
  resume: (id: string) => request<void>('POST', `/api/reviews/${id}/resume`),
  restart: (id: string) => request<void>('POST', `/api/reviews/${id}/restart`),
  setLlmMode: (id: string, mode: LlmMode) => request<Review>('PUT', `/api/reviews/${id}/llm-mode`, { mode }),

  report: (id: string) => request<Report>('GET', `/api/reviews/${id}/report`),
  evaluation: (id: string) => request<Evaluation>('GET', `/api/reviews/${id}/evaluation`),
  llmCalls: (id: string) => request<LlmCallView[]>('GET', `/api/reviews/${id}/llm-calls`),
  audit: (id: string) => request<AuditEvent[]>('GET', `/api/reviews/${id}/audit`),
  threatEvents: (id: string) => request<ThreatEvent[]>('GET', `/api/reviews/${id}/threat-events`),

  llmTasks: (reviewId: string) => request<LlmTask[]>('GET', `/api/llm-tasks?reviewId=${reviewId}`),
  submitLlmResult: (callId: string, output: string, model: string, durationMs: number) =>
    request<void>('POST', `/api/llm-tasks/${callId}/result`, { output, model, durationMs }),

  knowledgeSources: () => request<KnowledgeInfo>('GET', '/api/knowledge/sources'),
  globalSeedStatus: () => request<GlobalSeedStatus>('GET', '/api/knowledge/global/status'),
  globalSeedStart: (enrich: boolean) => request<GlobalSeedStatus>('POST', `/api/knowledge/global/seed?enrich=${enrich}`),
  knowledgeSearch: (q: string, sources: string[], tags: string[], k = 8) => {
    const p = new URLSearchParams({ q, k: String(k) });
    sources.forEach((s) => p.append('sources', s));
    tags.forEach((t) => p.append('tags', t));
    return request<RetrievedChunk[]>('GET', `/api/knowledge/search?${p}`);
  },
  bankJobs: () => request<BankJob[]>('GET', '/api/knowledge/bank/jobs'),
  bankJob: (id: string) => request<BankJob>('GET', `/api/knowledge/bank/jobs/${id}`),
  bankUpload: (form: FormData) => request<BankJob>('POST', '/api/knowledge/bank/reviews', form),
  bankApprove: (id: string, records: BankRecord[]) => request<BankJob>('POST', `/api/knowledge/bank/jobs/${id}/approve`, { records }),
  bankReject: (id: string) => request<BankJob>('POST', `/api/knowledge/bank/jobs/${id}/reject`),
  bankRevoke: (id: string) => request<BankJob>('DELETE', `/api/knowledge/bank/jobs/${id}`),
  playgroundParse: (form: FormData) => request<PgParseResult>('POST', '/api/playground/parse', form),
  playgroundExtract: (systemName: string, documents: PgParsedDocument[], sourceImages: string[] = []) =>
    request<PgExtractResult>('POST', '/api/playground/extract', { systemName, documents, sourceImages }),
  reloadKnowledge: () => request<unknown>('POST', '/api/knowledge/reload'),
};
