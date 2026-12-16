import { useMemo, useState } from 'react';
import { ArrowDown, ArrowUp, ChevronLeft, ChevronRight, ChevronsUpDown } from 'lucide-react';

/**
 * Sortable, client-paginated table. columns: { key, header, render(row), sortValue(row), align, className }.
 * Rows are filtered by the caller; this component sorts and pages what it is given.
 * On narrow screens each row becomes a stacked card (labels come from data-label).
 */
export default function DataTable({ columns, rows, rowKey, pageSize = 8, initialSort, caption, rowLabel = 'rows' }) {
  const [sort, setSort] = useState(initialSort ?? null);
  const [page, setPage] = useState(0);

  const sorted = useMemo(() => {
    if (!sort) return rows;
    const column = columns.find((c) => c.key === sort.key);
    if (!column?.sortValue) return rows;
    const direction = sort.dir === 'asc' ? 1 : -1;
    return [...rows].sort((a, b) => {
      const x = column.sortValue(a);
      const y = column.sortValue(b);
      if (x === y) return 0;
      if (x === null || x === undefined) return 1;
      if (y === null || y === undefined) return -1;
      return (x > y ? 1 : -1) * direction;
    });
  }, [rows, sort, columns]);

  const pages = Math.max(1, Math.ceil(sorted.length / pageSize));
  const current = Math.min(page, pages - 1);
  const visible = sorted.slice(current * pageSize, current * pageSize + pageSize);

  function toggle(column) {
    if (!column.sortValue) return;
    setPage(0);
    setSort((old) => (old?.key === column.key ? { key: column.key, dir: old.dir === 'asc' ? 'desc' : 'asc' } : { key: column.key, dir: 'asc' }));
  }

  return (
    <div className="table-card">
      <div className="table-scroll">
        <table className="table">
          {caption && <caption className="sr-only">{caption}</caption>}
          <thead>
            <tr>
              {columns.map((column) => {
                const active = sort?.key === column.key;
                const Icon = !active ? ChevronsUpDown : sort.dir === 'asc' ? ArrowUp : ArrowDown;
                return (
                  <th
                    key={column.key}
                    scope="col"
                    className={column.align === 'right' ? 'right' : ''}
                    aria-sort={active ? (sort.dir === 'asc' ? 'ascending' : 'descending') : undefined}
                  >
                    {column.sortValue ? (
                      <button type="button" className="th-sort" onClick={() => toggle(column)}>
                        {column.header}
                        <Icon size={14} aria-hidden="true" />
                      </button>
                    ) : column.header}
                  </th>
                );
              })}
            </tr>
          </thead>
          <tbody>
            {visible.map((row) => (
              <tr key={rowKey(row)}>
                {columns.map((column) => (
                  <td key={column.key} data-label={column.header} className={`${column.align === 'right' ? 'right ' : ''}${column.className ?? ''}`}>
                    {column.render(row)}
                  </td>
                ))}
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      <div className="table-foot">
        <span aria-live="polite">
          {sorted.length === 0 ? `No ${rowLabel}` : `${current * pageSize + 1}–${current * pageSize + visible.length} of ${sorted.length} ${rowLabel}`}
        </span>
        {pages > 1 && (
          <div className="pager">
            <button type="button" className="icon-btn" aria-label="Previous page" disabled={current === 0} onClick={() => setPage(current - 1)}>
              <ChevronLeft size={18} />
            </button>
            <span>Page {current + 1} of {pages}</span>
            <button type="button" className="icon-btn" aria-label="Next page" disabled={current >= pages - 1} onClick={() => setPage(current + 1)}>
              <ChevronRight size={18} />
            </button>
          </div>
        )}
      </div>
    </div>
  );
}
