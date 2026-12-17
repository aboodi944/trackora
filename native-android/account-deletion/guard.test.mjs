import test from "node:test";
import assert from "node:assert/strict";
import { buildDeletionPlan } from "./guard.mjs";

const valid = () => ({
  caseId: "DEL-2026-0001",
  requestedUid: "reviewer_uid_001",
  verification: { uid: "reviewer_uid_001" },
  namespace: "trackora2",
  approval: { status: "approved", approvedBy: "operator_001" },
  controls: { writesFrozen: true, tokensRevoked: true },
  workspaces: [{ id: "workspace_001", ownerUid: "reviewer_uid_001" }],
  retention: [{ category: "account-data", disposition: "delete" }]
});

test("accepts a fully verified synthetic case as non-executable plan", () => {
  const plan = buildDeletionPlan(valid());
  assert.equal(plan.namespace, "trackora2");
  assert.equal(plan.executable, false);
});
test("rejects a mismatched verified account", () => {
  const input = valid(); input.verification.uid = "another_uid_001";
  assert.throws(() => buildDeletionPlan(input), /does not match/);
});
test("rejects any namespace other than Trackora 2.0", () => {
  const input = valid(); input.namespace = "legacy";
  assert.throws(() => buildDeletionPlan(input), /2.0 namespace/);
});
test("rejects unapproved cases", () => {
  const input = valid(); input.approval.status = "pending";
  assert.throws(() => buildDeletionPlan(input), /approval/);
});
test("rejects cases before freeze and revocation", () => {
  const input = valid(); input.controls.tokensRevoked = false;
  assert.throws(() => buildDeletionPlan(input), /frozen and tokens revoked/);
});
test("rejects workspaces not owned by the verified account", () => {
  const input = valid(); input.workspaces[0].ownerUid = "another_uid_001";
  assert.throws(() => buildDeletionPlan(input), /ownership/);
});
