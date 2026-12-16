import { describe, expect, it, vi } from 'vitest';
import { render, screen } from '@testing-library/react';
import ApprovalDialog from '../components/ApprovalDialog.jsx';
import * as budgets from '../api/budgets.js';
import { waitingLabel } from '../utils/format.js';

vi.mock('../api/approvals.js');
vi.mock('../api/budgets.js');

const request = { id: 7, title: 'Servers', status: 'PENDING_FINANCE', totalAmount: '45000.50', department: { id: 10, name: 'IT' } };
const budget = { departmentId: 10, departmentName: 'IT', availableAmount: '50000.75' };

describe('budget impact in the approval dialog', () => {
  it('shows the exact available budget before and after a final approval', async () => {
    budgets.listBudgets.mockResolvedValue([budget]);
    render(<ApprovalDialog mode="approve" request={request} onClose={() => {}} onDone={() => {}} />);
    expect(await screen.findByText('₹50,000.75')).toBeInTheDocument();
    expect(screen.getByText('₹5,000.25')).toBeInTheDocument();
  });

  it('warns when the amount exceeds the available budget and leaves the decision to the server', async () => {
    budgets.listBudgets.mockResolvedValue([{ ...budget, availableAmount: '100.00' }]);
    render(<ApprovalDialog mode="approve" request={request} onClose={() => {}} onDone={() => {}} />);
    expect(await screen.findByText(/the server will refuse/i)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Approve and commit' })).toBeEnabled();
  });

  it('does not look up the budget for a rejection or a step that commits nothing', () => {
    budgets.listBudgets.mockClear();
    render(<ApprovalDialog mode="reject" request={request} onClose={() => {}} onDone={() => {}} />);
    render(<ApprovalDialog mode="approve" request={{ ...request, status: 'PENDING_MANAGER' }} onClose={() => {}} onDone={() => {}} />);
    expect(budgets.listBudgets).not.toHaveBeenCalled();
  });
});

describe('waitingLabel', () => {
  const now = Date.parse('2026-05-10T12:00:00Z');

  it('counts whole days since submission', () => {
    expect(waitingLabel('2026-05-10T01:00:00Z', now)).toBe('submitted today');
    expect(waitingLabel('2026-05-09T11:00:00Z', now)).toBe('waiting 1 day');
    expect(waitingLabel('2026-05-01T12:00:00Z', now)).toBe('waiting 9 days');
  });
});
