// Local only. Mock identities test the checked-in rules, not Google login.
import { before, after, test } from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { initializeTestEnvironment, assertFails } from '@firebase/rules-unit-testing';
import { doc, collection, query, where, getDocFromServer, getDocsFromServer,
  setDoc, updateDoc, deleteDoc, serverTimestamp, runTransaction } from 'firebase/firestore';

assert.equal(process.env.FIRESTORE_EMULATOR_HOST, '127.0.0.1:8080');
let env;
const owner = 'owner43';
const asset = (db, id='first') => doc(db, 'users', owner, 'assets', id);
const inventory = db => collection(db, 'users', owner, 'assets');
const recover = db => getDocsFromServer(query(inventory(db), where('ownerUid', '==', owner)));
const client = (uid=owner, verified=true) => env.authenticatedContext(uid, {email_verified: verified}).firestore();
function record(id) {
  return { id, ownerUid:owner, tag:'TR-' + id, serialNumber:'000043', manufacturer:'Fixture',
    model:'Laptop', location:'مختبر', category:'laptop', status:'available',
    purchaseDate:'2026-01-01', purchaseCost:0, residualValue:0, lifespanMonths:36, warrantyExpires:'',
    maintenanceHistory:[], custodyHistory:[], version:1, updatedAt:1789000000000,
    updatedByDevice:'fixture43', deleted:false, serverCreatedAt:serverTimestamp(),
    serverUpdatedAt:serverTimestamp() };
}
before(async () => {
  env = await initializeTestEnvironment({projectId:'demo-trackora-ci', firestore:{
    host:'127.0.0.1', port:8080, rules:await readFile('firestore.rules','utf8')}});
  await env.clearFirestore();
  await setDoc(asset(client()), record('first'));
});
after(async () => { if (env) await env.cleanup(); });

test('a fresh owner client recovers the committed record from the server', async () => {
  const result = await recover(client());
  assert.equal(result.metadata.fromCache, false);
  assert.equal(result.metadata.hasPendingWrites, false);
  assert.equal(result.size, 1);
  const row = result.docs[0].data();
  assert.deepEqual([row.ownerUid,row.serialNumber,row.location], [owner,'000043','مختبر']);
  assert.ok(row.serverCreatedAt.toMillis() > 0);
});
for (const [name, makeClient] of [
  ['other account', () => client('other')],
  ['unverified owner', () => client(owner,false)],
  ['signed out', () => env.unauthenticatedContext().firestore()]
]) {
  test(name + ' cannot read, query, create, edit or remove owner inventory', async () => {
    const db = makeClient();
    await assertFails(getDocFromServer(asset(db)));
    await assertFails(recover(db));
    await assertFails(setDoc(asset(db,'new'), record('new')));
    await assertFails(updateDoc(asset(db), {location:'Other', version:2, serverUpdatedAt:serverTimestamp()}));
    await assertFails(deleteDoc(asset(db)));
    await assertFails(getDocFromServer(doc(db,'users',owner,'licenses','license1')));
  });
}
test('owner cannot fetch an unfiltered collection or submit an inconsistent record', async () => {
  const db = client();
  await assertFails(getDocsFromServer(inventory(db)));
  for (const bad of [{ownerUid:'other'}, {id:'other'}, {unexpected:true}, {serverCreatedAt:0}]) {
    await assertFails(setDoc(asset(db,'second'), {...record('second'), ...bad}));
  }
});
test('concurrent version-checked edits commit once and the other client sees the winner', async () => {
  const a = client(), b = client();
  const edit = (db, location) => runTransaction(db, async tx => {
    const ref = asset(db);
    const snapshot = await tx.get(ref);
    if (snapshot.data().version !== 1) return null;
    tx.update(ref,{location,version:2,updatedAt:1789000000001,updatedByDevice:location,serverUpdatedAt:serverTimestamp()});
    return location;
  });
  const winners = (await Promise.all([edit(a,'Office'), edit(b,'Lab')])).filter(Boolean);
  assert.equal(winners.length,1);
  const row = (await getDocFromServer(asset(client()))).data();
  assert.deepEqual([row.version,row.location,row.serialNumber],[2,winners[0],'000043']);
});
