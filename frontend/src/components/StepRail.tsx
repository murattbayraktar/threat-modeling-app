import type { StepStatus, StepView } from '../api/types';
import { boxStates } from '../lib/phases';
import { STEP_STATUS_LABEL } from '../lib/labels';

function Marker({ no, status }: { no: number; status: StepStatus }) {
  const glyph = status === 'DONE' ? '✓' : status === 'FAILED' ? '!' : status === 'WAITING_USER' ? '👤' : status === 'RUNNING' || status === 'WAITING_LLM' ? '' : String(no);
  return <span className={`rail-mark ${status}`} aria-hidden="true">{glyph}</span>;
}

/** Dokuz kutulu adım çubuğu. Başlamış her kutuya tıklanıp ayrıntısı görülebilir; akış ilerlese de seçim korunur. */
export default function StepRail({ steps, selected, onSelect }: { steps: StepView[]; selected: number; onSelect: (no: number) => void }) {
  const states = boxStates(steps);
  const approvalAfter = 2;
  return (
    <nav className="rail" aria-label="Akış adımları">
      {states.map(({ def, status, step }) => {
        const reachable = status !== 'PENDING';
        const pausedHere = def.no === approvalAfter && step?.stage === 'MODEL_REVIEW' && status === 'WAITING_USER';
        return (
          <button
            key={def.no}
            type="button"
            className={`rail-step ${status}`}
            disabled={!reachable}
            aria-current={selected === def.no ? 'step' : undefined}
            title={`${def.label}: ${STEP_STATUS_LABEL[status]}${step?.message ? ' – ' + step.message : ''}`}
            onClick={() => onSelect(def.no)}
          >
            <span className="rail-mark-wrap">
              <Marker no={def.no} status={status} />
              {pausedHere && <span className="rail-pause" aria-label="Onay bekliyor">❚❚</span>}
            </span>
            <span className="rail-label">{def.label}</span>
            {(status === 'RUNNING' || status === 'WAITING_LLM') && step && <span className="rail-sub">{step.label}</span>}
          </button>
        );
      })}
    </nav>
  );
}
