import { useId } from 'react';

/** Label + control + error/hint wiring. `as` can be 'input' or 'textarea'. */
export default function Field({ label, error, hint, as: Tag = 'input', className = '', right, ...rest }) {
  const id = useId();
  const describedBy = [error ? `${id}-err` : null, hint ? `${id}-hint` : null].filter(Boolean).join(' ') || undefined;
  return (
    <div className={`field${error ? ' has-error' : ''}${className ? ` ${className}` : ''}`}>
      {label && <label htmlFor={id}>{label}</label>}
      <div className="field-control">
        <Tag id={id} aria-invalid={error ? 'true' : undefined} aria-describedby={describedBy} {...rest} />
        {right}
      </div>
      {hint && !error && <p id={`${id}-hint`} className="field-hint">{hint}</p>}
      {error && <p id={`${id}-err`} className="field-error" role="alert">{error}</p>}
    </div>
  );
}
