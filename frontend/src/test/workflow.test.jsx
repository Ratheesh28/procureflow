import { describe, expect, it } from 'vitest';
import { render, screen } from '@testing-library/react';
import { buildWorkflow, describeApproval } from '../utils/workflow.js';
import WorkflowTimeline from '../components/WorkflowTimeline.jsx';

const submit = { id: 1, action: 'SUBMIT', previousStatus: 'DRAFT', resultingStatus: 'PENDING_MANAGER', actedBy: { fullName: 'Emp' }, actedAt: '2026-01-01T10:00:00Z' };

describe('approval threshold', () => {
  it('manager approval is final up to and including 10,000.00', () => {
    expect(describeApproval('PENDING_MANAGER', 10000).final).toBe(true);
    expect(describeApproval('PENDING_MANAGER', 10000.01).final).toBe(false);
    expect(describeApproval('PENDING_FINANCE', 999999).final).toBe(true);
  });
  it('shows no Finance step for small requests and one for large ones', () => {
    expect(buildWorkflow({ status: 'PENDING_MANAGER', totalAmount: 5000 }, [submit]).steps.map((s) => s.id)).not.toContain('finance');
    expect(buildWorkflow({ status: 'PENDING_MANAGER', totalAmount: 10000.01 }, [submit]).steps.map((s) => s.id)).toContain('finance');
  });
  it('marks the current stage and upcoming ones from the real status', () => {
    const { steps } = buildWorkflow({ status: 'PENDING_FINANCE', totalAmount: 20000 }, [submit, { ...submit, id: 2, action: 'APPROVE', previousStatus: 'PENDING_MANAGER', resultingStatus: 'PENDING_FINANCE', actedAt: '2026-01-02T10:00:00Z' }]);
    const state = Object.fromEntries(steps.map((s) => [s.id, s.state]));
    expect(state).toMatchObject({ submitted: 'done', manager: 'done', finance: 'current', decision: 'upcoming' });
  });
  it('shows where a rejection happened and its reason, without inventing anything', () => {
    const history = [submit, { id: 2, action: 'REJECT', previousStatus: 'PENDING_MANAGER', resultingStatus: 'REJECTED', comments: 'Over budget plan', actedBy: { fullName: 'Mgr' }, actedAt: '2026-01-02T10:00:00Z' }];
    render(<WorkflowTimeline request={{ status: 'REJECTED', totalAmount: 500 }} history={history} />);
    expect(screen.getByText('Over budget plan')).toBeInTheDocument();
    expect(screen.getByText(/Rejected by Mgr/)).toBeInTheDocument();
    expect(screen.getByText('Rejected here')).toBeInTheDocument();
  });
});
