import { describe, expect, it } from 'vitest';
import { render, screen } from '@testing-library/react';
import { sortHistory } from '../utils/history.js';
import { buildWorkflow } from '../utils/workflow.js';
import HistoryList from '../components/HistoryList.jsx';

const entry = (id, action, previousStatus, resultingStatus, actedAt, who) => ({ id, action, previousStatus, resultingStatus, comments: null, actedBy: { fullName: who }, actedAt });
const submit = entry(1, 'SUBMIT', 'DRAFT', 'PENDING_MANAGER', '2026-01-01T10:00:00Z', 'Emp');
const manager = entry(2, 'APPROVE', 'PENDING_MANAGER', 'PENDING_FINANCE', '2026-01-01T11:00:00Z', 'Mgr');
const finance = entry(3, 'APPROVE', 'PENDING_FINANCE', 'APPROVED', '2026-01-01T12:00:00Z', 'Fin');

describe('history order', () => {
  it('is oldest first whatever order the server sends', () => {
    expect(sortHistory([finance, submit, manager]).map((h) => h.id)).toEqual([1, 2, 3]);
    expect(sortHistory([manager, finance, submit]).map((h) => h.id)).toEqual([1, 2, 3]);
  });

  it('breaks equal timestamps by id, the same way every time', () => {
    const t = '2026-01-01T10:00:00Z';
    const a = entry(10, 'SUBMIT', 'DRAFT', 'PENDING_MANAGER', t, 'Emp');
    const b = entry(11, 'APPROVE', 'PENDING_MANAGER', 'APPROVED', t, 'Mgr');
    expect(sortHistory([b, a]).map((h) => h.id)).toEqual([10, 11]);
    expect(sortHistory([a, b]).map((h) => h.id)).toEqual([10, 11]);
  });

  it('does not change the array it is given', () => {
    const input = [finance, submit];
    sortHistory(input);
    expect(input.map((h) => h.id)).toEqual([3, 1]);
  });

  it('is what the History list shows, top to bottom', () => {
    render(<HistoryList history={[finance, manager, submit]} />);
    const items = screen.getAllByRole('listitem').map((li) => li.textContent);
    expect(items[0]).toContain('Submitted by Emp');
    expect(items[1]).toContain('Approved by Mgr');
    expect(items[2]).toContain('Approved by Fin');
  });

  it('gives the timeline the same people regardless of the server order', () => {
    const request = { status: 'APPROVED', totalAmount: 20000 };
    const forward = buildWorkflow(request, [submit, manager, finance]);
    const shuffled = buildWorkflow(request, [finance, submit, manager]);
    expect(shuffled).toEqual(forward);
    expect(forward.steps.find((s) => s.id === 'manager').entry.actedBy.fullName).toBe('Mgr');
  });
});
