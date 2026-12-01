import { useState } from 'react';
import type { StepView } from '../api/types';
import { STEP_STATUS_LABEL } from '../lib/labels';

const ACTOR_LABEL: Record<string, string> = { SYSTEM: 'Sistem', LLM: 'LLM', ANALYST: 'Analist' };
const COLLAPSED_KEY = 'tm-progress-collapsed';
/** Bu yükseklik ve altında açık kart, tehdit listesini ilk ekranın dışına itiyor. */
const SHORT_SCREEN = 900;

function initialCollapsed(): boolean {
  try {
    const stored = localStorage.getItem(COLLAPSED_KEY);
    if (stored !== null) return stored === '1';
  } catch {
    // depolama kapalıysa ekran yüksekliğine göre karar verilir
  }
  return window.innerHeight <= SHORT_SCREEN;
}

/** Yükleme sonrası akışın hangi adımda olduğunu gösteren ilerleme çubuğu. */
export default function PipelineProgress({ steps }: { steps: StepView[] }) {
  const [collapsed, setCollapsed] = useState(initialCollapsed);
  const done = steps.filter((s) => s.status === 'DONE').length;
  const current = steps.find((s) => s.status !== 'DONE');
  const pct = Math.round((done / Math.max(steps.length, 1)) * 100);
  const failed = current?.status === 'FAILED';
  const summary = current ? `${current.label} · ${STEP_STATUS_LABEL[current.status]}` : 'Tüm adımlar tamamlandı';

  function toggle() {
    setCollapsed(!collapsed);
    try {
      localStorage.setItem(COLLAPSED_KEY, collapsed ? '0' : '1');
    } catch {
      // tercih yalnızca bu oturumda geçerli olur
    }
  }

  return (
    <div className={'card progress-card stack' + (collapsed ? ' collapsed' : '')} aria-label="Akış durumu">
      <div className="row between">
        <div className="row">
          <h2 style={{ margin: 0 }}>Akış durumu</h2>
          {collapsed && <span className="small" title={current?.message ?? undefined}>{summary}</span>}
        </div>
        <div className="row">
          <span className="muted small">
            {done}/{steps.length} adım · %{pct}
          </span>
          <button type="button" className="btn small link" aria-expanded={!collapsed} onClick={toggle}>
            {collapsed ? 'Ayrıntıyı göster' : 'Daralt'}
          </button>
        </div>
      </div>
      <div className="progress" role="list">
        {steps.map((s) => (
          <div
            key={s.stage}
            role="listitem"
            className={`pstep ${s.status}${current?.stage === s.stage ? ' current' : ''}`}
            title={`${s.label}: ${STEP_STATUS_LABEL[s.status]}${s.message ? ' – ' + s.message : ''}`}
          >
            <div className="pbar" />
            <span className="pactor">{ACTOR_LABEL[s.actor]}</span>
            <span className="plabel">{s.label}</span>
          </div>
        ))}
      </div>
      {!collapsed && (
        <div className="plegend" aria-hidden="true">
          <span><i style={{ background: 'var(--graphite)' }} />Tamamlandı</span>
          <span><i style={{ background: 'var(--brand)' }} />Çalışıyor / analist bekliyor</span>
          <span><i style={{ background: 'repeating-linear-gradient(135deg, #8a929b 0 4px, #b9bec5 4px 8px)' }} />LLM bekleniyor</span>
          <span><i style={{ background: '#e3e5e8' }} />Sırada</span>
        </div>
      )}
      {/* Hata mesajı daraltılmış görünümde de tam gösterilir */}
      {(!collapsed || failed) && (current ? (
        <div className={`notice ${failed ? 'error' : current.status === 'WAITING_USER' ? 'warn' : 'info'}`}>
          <strong>{current.label}</strong> · {STEP_STATUS_LABEL[current.status]}
          {current.message ? ` – ${current.message}` : ''}
        </div>
      ) : (
        <div className="notice ok">Tüm adımlar tamamlandı.</div>
      ))}
    </div>
  );
}
