/**
 * Approval history in chronological order, oldest first.
 *
 * The backend already returns it oldest first (GET /api/requests/{id}/history), but the UI does not rely on
 * that: it sorts by time, and by id when two entries share a timestamp (ids grow with every insert), so the
 * order is the same on every load.
 */
export function sortHistory(history = []) {
  return [...history].sort((a, b) => {
    const byTime = new Date(a.actedAt).getTime() - new Date(b.actedAt).getTime();
    return byTime !== 0 ? byTime : Number(a.id) - Number(b.id);
  });
}
