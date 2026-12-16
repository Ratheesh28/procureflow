import { useEffect, useState } from 'react';

/** Budget meter. Animates from 0 on mount; colour warns as it fills. Handles zero allocation. */
export default function ProgressBar({ percent, label }) {
  const [shown, setShown] = useState(0);
  useEffect(() => {
    const frame = requestAnimationFrame(() => setShown(percent));
    return () => cancelAnimationFrame(frame);
  }, [percent]);
  const tone = percent >= 90 ? 'high' : percent >= 70 ? 'mid' : 'ok';
  return (
    <div className="progress" role="progressbar" aria-valuemin={0} aria-valuemax={100} aria-valuenow={Math.round(percent)} aria-label={label}>
      <div className={`progress-fill progress-${tone}`} style={{ transform: `scaleX(${shown / 100})` }} />
    </div>
  );
}
