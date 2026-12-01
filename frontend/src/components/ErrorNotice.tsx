import { useEffect, useRef } from 'react';

/** Kullanıcı işleminden doğan hata: ekran okuyucuya duyurulur ve görünür alana kaydırılır. */
export default function ErrorNotice({ message }: { message: string | null }) {
  const ref = useRef<HTMLDivElement>(null);
  useEffect(() => {
    if (message) ref.current?.scrollIntoView({ block: 'nearest' });
  }, [message]);
  if (!message) return null;
  return <div ref={ref} className="notice error" role="alert">{message}</div>;
}
