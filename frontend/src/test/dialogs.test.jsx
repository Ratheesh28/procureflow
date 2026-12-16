import { describe, expect, it, vi } from 'vitest';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import ApprovalDialog from '../components/ApprovalDialog.jsx';
import AllocationDialog from '../components/AllocationDialog.jsx';
import * as approvals from '../api/approvals.js';
import * as budgets from '../api/budgets.js';

vi.mock('../api/approvals.js');
vi.mock('../api/budgets.js');

const small = { id: 4, title: 'Chairs', status: 'PENDING_MANAGER', totalAmount: 10000 };
const large = { id: 5, title: 'Servers', status: 'PENDING_MANAGER', totalAmount: 10000.01 };

describe('ApprovalDialog', () => {
  it('explains that approval at or below 10,000 is final, and above it forwards to Finance', () => {
    const { unmount } = render(<ApprovalDialog mode="approve" request={small} onClose={() => {}} onDone={() => {}} />);
    expect(screen.getByText(/your approval is final/i)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Approve and commit' })).toBeInTheDocument();
    unmount();
    render(<ApprovalDialog mode="approve" request={large} onClose={() => {}} onDone={() => {}} />);
    expect(screen.getByText(/forwards this request to Finance/i)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Approve and forward' })).toBeInTheDocument();
  });

  it('sends expectedStatus and comments, and reports success only after the backend answers', async () => {
    const user = userEvent.setup();
    let finish;
    approvals.approveRequest.mockReturnValue(new Promise((resolve) => { finish = resolve; }));
    const onDone = vi.fn();
    render(<ApprovalDialog mode="approve" request={small} onClose={() => {}} onDone={onDone} />);
    await user.type(screen.getByLabelText(/comments/i), 'ok');
    await user.click(screen.getByRole('button', { name: 'Approve and commit' }));
    expect(approvals.approveRequest).toHaveBeenCalledWith(4, 'PENDING_MANAGER', 'ok');
    expect(onDone).not.toHaveBeenCalled(); // still waiting for the server
    finish({ id: 4, status: 'APPROVED' });
    await waitFor(() => expect(onDone).toHaveBeenCalledTimes(1));
  });

  it('blocks duplicate clicks while the request is in flight', async () => {
    const user = userEvent.setup();
    approvals.approveRequest.mockReturnValue(new Promise(() => {}));
    render(<ApprovalDialog mode="approve" request={small} onClose={() => {}} onDone={() => {}} />);
    const button = screen.getByRole('button', { name: 'Approve and commit' });
    await user.dblClick(button);
    await user.click(button);
    expect(approvals.approveRequest).toHaveBeenCalledTimes(1);
  });

  it('requires a reason to reject and does not call the API without one', async () => {
    const user = userEvent.setup();
    approvals.rejectRequest.mockClear();
    render(<ApprovalDialog mode="reject" request={small} onClose={() => {}} onDone={() => {}} />);
    await user.click(screen.getByRole('button', { name: 'Reject request' }));
    expect(screen.getByText(/reason is required/i)).toBeInTheDocument();
    expect(approvals.rejectRequest).not.toHaveBeenCalled();
    await user.type(screen.getByLabelText(/reason for rejection/i), '   ');
    await user.click(screen.getByRole('button', { name: 'Reject request' }));
    expect(approvals.rejectRequest).not.toHaveBeenCalled();
  });

  it('sends the rejection reason with the stage the person saw', async () => {
    const user = userEvent.setup();
    approvals.rejectRequest.mockResolvedValue({ id: 5, status: 'REJECTED' });
    const onDone = vi.fn();
    render(<ApprovalDialog mode="reject" request={{ ...large, status: 'PENDING_FINANCE' }} onClose={() => {}} onDone={onDone} />);
    await user.type(screen.getByLabelText(/reason for rejection/i), 'Not justified');
    await user.click(screen.getByRole('button', { name: 'Reject request' }));
    expect(approvals.rejectRequest).toHaveBeenCalledWith(5, 'PENDING_FINANCE', 'Not justified');
    await waitFor(() => expect(onDone).toHaveBeenCalled());
  });

  it.each([
    [409, 'The request is no longer at the stage you expected'],
    [409, 'Insufficient departmental budget'],
    [403, 'You cannot approve or reject your own request'],
  ])('shows a failed decision (%i) as an error, never as success', async (status, message) => {
    const user = userEvent.setup();
    approvals.approveRequest.mockRejectedValue(Object.assign(new Error(message), { status }));
    const onDone = vi.fn();
    render(<ApprovalDialog mode="approve" request={small} onClose={() => {}} onDone={onDone} />);
    await user.click(screen.getByRole('button', { name: 'Approve and commit' }));
    expect(await screen.findByRole('alert')).toHaveTextContent(message);
    expect(onDone).not.toHaveBeenCalled();
    expect(screen.getByRole('button', { name: 'Approve and commit' })).toBeEnabled(); // the person may decide to try again
  });
});

describe('AllocationDialog', () => {
  const budget = { departmentId: 10, departmentName: 'IT', allocatedAmount: 100000, committedAmount: 40000, availableAmount: 60000 };

  it('shows the difference and projected available budget for the proposed amount', async () => {
    const user = userEvent.setup();
    render(<AllocationDialog budget={budget} onClose={() => {}} onSaved={() => {}} />);
    const input = screen.getByLabelText(/new allocation/i);
    await user.clear(input);
    await user.type(input, '150000');
    expect(screen.getByText('+₹50,000.00')).toBeInTheDocument();
    expect(screen.getByText('₹1,10,000.00')).toBeInTheDocument();
  });

  it('refuses an allocation below the committed amount without calling the API', async () => {
    const user = userEvent.setup();
    budgets.updateAllocation.mockClear();
    render(<AllocationDialog budget={budget} onClose={() => {}} onSaved={() => {}} />);
    const input = screen.getByLabelText(/new allocation/i);
    await user.clear(input);
    await user.type(input, '39999.99');
    await user.type(screen.getByLabelText(/reason/i), 'cut');
    await user.click(screen.getByRole('button', { name: 'Confirm change' }));
    expect(screen.getByText(/cannot be below the committed amount/i)).toBeInTheDocument();
    expect(budgets.updateAllocation).not.toHaveBeenCalled();
  });

  it('requires a reason and sends the amount as an exact number', async () => {
    const user = userEvent.setup();
    budgets.updateAllocation.mockResolvedValue({ ...budget, allocatedAmount: 120000.5 });
    const onSaved = vi.fn();
    render(<AllocationDialog budget={budget} onClose={() => {}} onSaved={onSaved} />);
    const input = screen.getByLabelText(/new allocation/i);
    await user.clear(input);
    await user.type(input, '120000.50');
    await user.click(screen.getByRole('button', { name: 'Confirm change' }));
    expect(screen.getByText(/give a reason/i)).toBeInTheDocument();
    expect(budgets.updateAllocation).not.toHaveBeenCalled();
    await user.type(screen.getByLabelText(/^reason/i), 'Quarterly top-up');
    await user.click(screen.getByRole('button', { name: 'Confirm change' }));
    expect(budgets.updateAllocation).toHaveBeenCalledWith(10, 120000.5, 'Quarterly top-up');
    await waitFor(() => expect(onSaved).toHaveBeenCalled());
  });
});
