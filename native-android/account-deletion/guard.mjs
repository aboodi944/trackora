const CASE_ID = /^[A-Z0-9][A-Z0-9-]{5,63}$/;
const UID = /^[A-Za-z0-9:_-]{6,128}$/;

function requiredText(value, label, pattern) {
  if (typeof value !== "string" || !pattern.test(value)) throw new Error(`Invalid ${label}`);
  return value;
}

/**
 * Validates an operator-supplied case and returns a deletion plan. This guard never connects to a
 * backend and never deletes data. A separately reviewed live adapter is required for execution.
 */
export function buildDeletionPlan(input) {
  const caseId = requiredText(input?.caseId, "case ID", CASE_ID);
  const requestedUid = requiredText(input?.requestedUid, "requested UID", UID);
  const verifiedUid = requiredText(input?.verification?.uid, "verified UID", UID);
  if (requestedUid !== verifiedUid) throw new Error("Verified account does not match request");
  if (input?.namespace !== "trackora2") throw new Error("Only the Trackora 2.0 namespace is allowed");
  if (input?.approval?.status !== "approved" || !input.approval.approvedBy) {
    throw new Error("Case-specific approval is required");
  }
  if (!input?.controls?.writesFrozen || !input?.controls?.tokensRevoked) {
    throw new Error("Writes must be frozen and tokens revoked before execution");
  }
  const workspaces = input?.workspaces;
  if (!Array.isArray(workspaces) || workspaces.length === 0) throw new Error("No verified workspaces");
  for (const workspace of workspaces) {
    requiredText(workspace?.id, "workspace ID", UID);
    if (workspace.ownerUid !== verifiedUid) throw new Error("Workspace ownership mismatch");
  }
  const retention = input?.retention;
  if (!Array.isArray(retention) || retention.length === 0 || retention.some((r) => !r?.category || !r?.disposition)) {
    throw new Error("Every retention category needs a disposition");
  }
  return Object.freeze({
    caseId,
    uid: verifiedUid,
    namespace: "trackora2",
    workspaceIds: Object.freeze(workspaces.map((w) => w.id)),
    retention: Object.freeze(retention.map((r) => Object.freeze({ category: r.category, disposition: r.disposition }))),
    executable: false,
    reason: "Validated plan only; a reviewed live adapter and final case check are still required"
  });
}
