import { useEffect, useId } from 'react';
import { useBlocker } from 'react-router-dom';

/* Kaydedilmemiş düzenlemelerin ortak kaydı: sekme/satır değişimi, gezinme ve sayfa kapatma öncesi uyarılır. */

const dirtySources = new Set<string>();
const MESSAGE = 'Kaydedilmemiş değişiklikler var. Devam ederseniz kaybolacak.';

/**
 * Bileşen kaydedilmemiş değişiklik taşıdığı sürece kayıtlı kalır.
 * Dönen fonksiyon, kayıt başarılı olup hemen başka sayfaya geçilecekse korumayı kaldırır.
 */
export function useUnsaved(dirty: boolean): () => void {
  const id = useId();
  useEffect(() => {
    if (!dirty) return;
    dirtySources.add(id);
    return () => {
      dirtySources.delete(id);
    };
  }, [id, dirty]);
  return () => void dirtySources.delete(id);
}

export const hasUnsaved = (): boolean => dirtySources.size > 0;

/** Düzenlemeyi kaldıracak bir işlemden önce çağrılır; false ise işlemden vazgeçilir. */
export const confirmDiscard = (): boolean => !hasUnsaved() || window.confirm(MESSAGE);

/** Uygulama kökünde bir kez çağrılır. Menü, bağlantı ve geri düğmesi ile sayfa yenileme/kapatmayı korur. */
export function useUnsavedGuard(): void {
  const blocker = useBlocker(({ currentLocation, nextLocation }) => hasUnsaved() && currentLocation.pathname !== nextLocation.pathname);

  useEffect(() => {
    if (blocker.state !== 'blocked') return;
    if (window.confirm(MESSAGE)) blocker.proceed();
    else blocker.reset();
  }, [blocker]);

  useEffect(() => {
    const warn = (e: BeforeUnloadEvent) => {
      if (!hasUnsaved()) return;
      e.preventDefault();
      e.returnValue = '';
    };
    window.addEventListener('beforeunload', warn);
    return () => window.removeEventListener('beforeunload', warn);
  }, []);
}
