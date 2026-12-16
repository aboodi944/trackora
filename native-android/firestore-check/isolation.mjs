// Local only. Mock identities test the checked-in rules, not Google login.
import { candidate, verifyClaims } from './tag-race.mjs';
import { createHash } from 'node:crypto';
import { before, after, test } from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { initializeTestEnvironment, assertFails } from '@firebase/rules-unit-testing';
import { doc, collection, query, where, getDocFromServer, getDocsFromServer,
  setDoc, updateDoc, deleteDoc, serverTimestamp, runTransaction } from 'firebase/firestore';

assert.equal(process.env.FIRESTORE_EMULATOR_HOST, '127.0.0.1:8080');
let env;
const owner = 'owner43';
const asset = (db, id='first') => doc(db, 'trackoraV2', owner, 'assets', id);
const inventory = db => collection(db, 'trackoraV2', owner, 'assets');
const recover = db => getDocsFromServer(query(inventory(db), where('ownerUid', '==', owner)));
const client = (uid=owner, verified=true, provider='google.com') => env.authenticatedContext(uid, {
  email_verified:verified, firebase:{sign_in_provider:provider}
}).firestore();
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
    host:'127.0.0.1', port:8080, rules:candidate(await readFile('firestore.rules','utf8'))}});
  await env.clearFirestore();
  const db = client();
  await runTransaction(db, async tx => {
    const item = record('first');
    const key = createHash('sha256').update(item.tag.toLowerCase()).digest('hex');
    tx.set(doc(db, 'trackoraV2', owner, 'tagClaims', key), {assetId:item.id});
    tx.set(asset(db), item);
  });
});
after(async () => { if (env) await env.cleanup(); });

test('a new 2.0 workspace starts empty even when the same account holds older assets and licenses', async () => {
  const uid = 'freshStart';
  await env.withSecurityRulesDisabled(async context => {
    const db = context.firestore();
    for (const group of ['assets', 'licenses']) {
      await setDoc(doc(db, 'users', uid, group, 'old'), {ownerUid:uid, id:'old'});
    }
  });
  const db = client(uid);
  for (const group of ['assets', 'licenses']) {
    const ref = collection(db, 'trackoraV2', uid, group);
    const result = await getDocsFromServer(query(ref, where('ownerUid', '==', uid)));
    assert.equal(result.metadata.fromCache, false);
    assert.equal(result.size, 0);
    await assertFails(getDocFromServer(doc(db, 'users', uid, group, 'old')));
  }
});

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
  ['verified password identity', () => client(owner, true, 'password')],
  ['anonymous provider', () => client(owner, true, 'anonymous')],
  ['signed out', () => env.unauthenticatedContext().firestore()]
]) {
  test(name + ' cannot read, query, create, edit or remove owner inventory', async () => {
    const db = makeClient();
    await assertFails(getDocFromServer(asset(db)));
    await assertFails(recover(db));
    const key = createHash('sha256').update('tr-first').digest('hex');
    await assertFails(getDocFromServer(doc(db, 'trackoraV2', owner, 'tagClaims', key)));
    await assertFails(setDoc(asset(db,'new'), record('new')));
    await assertFails(updateDoc(asset(db), {location:'Other', version:2, serverUpdatedAt:serverTimestamp()}));
    await assertFails(deleteDoc(asset(db)));
    await assertFails(getDocFromServer(doc(db,'trackoraV2',owner,'licenses','license1')));
  });
}
test('reserved local identity cannot read its own cloud partitions', async () => {
  const db = client('local');
  for (const partition of ['assets', 'tagClaims', 'licenses']) {
    await assertFails(getDocFromServer(doc(db, 'trackoraV2', 'local', partition, 'first')));
  }
});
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
  // Firestore may reject a stale transaction at rules evaluation before an SDK retry.
  const results = await Promise.allSettled([edit(a,'Office'), edit(b,'Lab')]);
  const winners = results.filter(r => r.status === 'fulfilled' && r.value).map(r => r.value);
  for (const r of results) if (r.status === 'rejected') assert.equal(r.reason.code, 'permission-denied');
  assert.equal(winners.length,1);
  assert.equal(await edit(client(), 'Stale'), null);
  const stale = client();
  await assertFails(updateDoc(asset(stale), {version:2, location:'Stale', serverUpdatedAt:serverTimestamp()}));
  const row = (await getDocFromServer(asset(client()))).data();
  assert.deepEqual([row.version,row.location,row.serialNumber],[2,winners[0],'000043']);
});

// Only the demo project and synthetic users above. Do not seed an activation code.
const licenses = (db, uid) => collection(db, 'trackoraV2', uid, 'licenses');
const license = (db, uid, id) => doc(licenses(db, uid), id);
const readLicenses = (db, uid) => getDocsFromServer(query(licenses(db, uid), where('ownerUid', '==', uid)));
function entitlement(uid, id, name) {
  return { id, ownerUid:uid, name, vendor:'Fixture', category:'Design',
    totalSeats:3, usedSeats:0, annualCost:0, renewalDate:'2027-01-01',
    licenseKey:'', assignedUsers:[], version:1, updatedAt:1789000000000,
    updatedByDevice:'fixture43', deleted:false, serverCreatedAt:serverTimestamp(),
    serverUpdatedAt:serverTimestamp() };
}
test('fresh clients recover only their own license even when IDs match', async () => {
  const id = 'same-id';
  for (const [uid, name] of [['alpha','تصميم'], ['beta','Design']]) {
    await setDoc(license(client(uid), uid, id), entitlement(uid, id, name));
  }
  for (const [uid, name] of [['alpha','تصميم'], ['beta','Design']]) {
    const db = client(uid);
    const result = await readLicenses(db, uid);
    assert.equal(result.metadata.fromCache, false);
    assert.equal(result.metadata.hasPendingWrites, false);
    assert.equal(result.size, 1);
    const row = result.docs[0].data();
    assert.deepEqual([row.ownerUid, row.id, row.name, row.totalSeats], [uid, id, name, 3]);
    await assertFails(getDocsFromServer(licenses(db, uid)));
  }
});
test('foreign, unverified and signed-out clients cannot access the license partition', async () => {
  const uid = 'isolated', id = 'private-seat';
  await setDoc(license(client(uid), uid, id), entitlement(uid, id, 'Test'));
  for (const db of [client('other'), client(uid, false), env.unauthenticatedContext().firestore()]) {
    const ref = license(db, uid, id);
    await assertFails(readLicenses(db, uid));
    await assertFails(getDocFromServer(ref));
    await assertFails(setDoc(license(db, uid, 'new'), entitlement(uid, 'new', 'New')));
    await assertFails(updateDoc(ref, {usedSeats:1, version:2, serverUpdatedAt:serverTimestamp()}));
    await assertFails(deleteDoc(ref));
  }
  const original = (await getDocFromServer(license(client(uid), uid, id))).data();
  assert.deepEqual([original.version, original.usedSeats], [1, 0]);
});
test('stale seat changes cannot revive a deleted license in a version-checked transaction', async () => {
  const uid = 'seats', id = 'removed';
  const ref = license(client(uid), uid, id);
  await setDoc(ref, entitlement(uid, id, 'Expired'));
  const offline = client(uid);
  const stale = license(offline, uid, id);
  const base = (await getDocFromServer(stale)).data().version;
  await updateDoc(ref, {version:2, deleted:true, deletedAt:1789000000001, updatedAt:1789000000001,
    updatedByDevice:'second', serverUpdatedAt:serverTimestamp()});
  const applied = await runTransaction(offline, async tx => {
    const row = (await tx.get(stale)).data();
    if (row.deleted || row.version !== base) return false;
    tx.update(stale, {usedSeats:1, version:base+1, serverUpdatedAt:serverTimestamp()});
    return true;
  });
  assert.equal(applied, false);
  const rows = await readLicenses(client(uid), uid);
  assert.equal(rows.size, 1);
  const row = rows.docs[0].data();
  assert.deepEqual([row.deleted, row.version, row.usedSeats], [true, 2, 0]);
});

test('emulator-only candidate enforces one owner-scoped claim across competing creates and renames', async t => {
  await verifyClaims(t, record);
});
