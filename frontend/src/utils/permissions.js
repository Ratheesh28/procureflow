/** Which decision buttons to offer. Only a convenience: the backend decides what is allowed. */
export function canDecide(user, request) {
  if (request.requester.id === user.id) return false;
  if (request.status === 'PENDING_MANAGER') return user.role === 'MANAGER' && request.department.id === user.department?.id;
  if (request.status === 'PENDING_FINANCE') return user.role === 'FINANCE';
  return false;
}
