export const STATUS_META = {
  DRAFT: { label: 'Draft', tone: 'slate' },
  PENDING_MANAGER: { label: 'Pending Manager', tone: 'amber' },
  PENDING_FINANCE: { label: 'Pending Finance', tone: 'indigo' },
  APPROVED: { label: 'Approved', tone: 'green' },
  REJECTED: { label: 'Rejected', tone: 'red' },
};

export const STATUS_ORDER = ['DRAFT', 'PENDING_MANAGER', 'PENDING_FINANCE', 'APPROVED', 'REJECTED'];

export function statusLabel(status) {
  return STATUS_META[status]?.label ?? status;
}

export const isPending = (status) => status === 'PENDING_MANAGER' || status === 'PENDING_FINANCE';
