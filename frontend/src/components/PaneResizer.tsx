import { useState, type KeyboardEvent, type PointerEvent } from 'react';

export const PANE_MIN = 280;
const PANE_DEFAULT = 340;
/** Sağdaki panele her zaman kalan en az genişlik (ayraç dahil); styles.css içindeki değerle aynı olmalı. */
const REST_MIN = 444;
const KEY_STEP = 32;

/** Panel genişliği; kullanıcı tercihi tarayıcıda saklanır. */
export function usePaneWidth(storageKey: string): [number, (w: number) => void, () => void] {
  const [width, setWidth] = useState(() => {
    try {
      const stored = Number(localStorage.getItem(storageKey));
      return stored >= PANE_MIN ? stored : PANE_DEFAULT;
    } catch {
      return PANE_DEFAULT;
    }
  });
  function set(w: number) {
    setWidth(w);
    try {
      localStorage.setItem(storageKey, String(w));
    } catch {
      // depolama kapalıysa tercih yalnızca bu oturumda geçerli olur
    }
  }
  return [width, set, () => set(PANE_DEFAULT)];
}

/** İki panel arasındaki ayraç: sürükleme, ok tuşları / Home / End ve çift tıklamayla varsayılana dönüş. */
export default function PaneResizer({ width, onResize, onReset, label }: {
  width: number; onResize: (w: number) => void; onReset: () => void; label: string;
}) {
  const [dragging, setDragging] = useState(false);
  const [max, setMax] = useState(960);

  /** Soldaki panelin o anki gerçek genişliği ve ekranın izin verdiği üst sınır. */
  function measure(el: HTMLElement) {
    const limit = Math.max(PANE_MIN, (el.parentElement?.clientWidth ?? 1400) - REST_MIN);
    setMax(limit);
    return { current: (el.previousElementSibling as HTMLElement).offsetWidth, limit };
  }
  const clamp = (w: number, limit: number) => Math.round(Math.min(limit, Math.max(PANE_MIN, w)));

  function onPointerDown(e: PointerEvent<HTMLDivElement>) {
    if (e.button !== 0) return;
    e.preventDefault();
    e.currentTarget.setPointerCapture(e.pointerId);
    measure(e.currentTarget);
    setDragging(true);
  }
  function onPointerMove(e: PointerEvent<HTMLDivElement>) {
    if (!dragging) return;
    const left = (e.currentTarget.previousElementSibling as HTMLElement).getBoundingClientRect().left;
    onResize(clamp(e.clientX - left - e.currentTarget.offsetWidth / 2, measure(e.currentTarget).limit));
  }
  function onKeyDown(e: KeyboardEvent<HTMLDivElement>) {
    const { current, limit } = measure(e.currentTarget);
    const to = { ArrowLeft: current - KEY_STEP, ArrowRight: current + KEY_STEP, Home: PANE_MIN, End: limit }[e.key];
    if (to === undefined) return;
    e.preventDefault();
    onResize(clamp(to, limit));
  }

  return (
    <div
      className={'pane-resizer' + (dragging ? ' dragging' : '')}
      role="separator" aria-orientation="vertical" aria-label={label} tabIndex={0}
      aria-valuemin={PANE_MIN} aria-valuemax={max} aria-valuenow={Math.min(width, max)}
      title="Sürükleyerek genişletin; çift tıklama varsayılana döndürür"
      onPointerDown={onPointerDown} onPointerMove={onPointerMove}
      onPointerUp={() => setDragging(false)} onPointerCancel={() => setDragging(false)}
      onDoubleClick={onReset} onKeyDown={onKeyDown} onFocus={(e) => measure(e.currentTarget)}
    />
  );
}
