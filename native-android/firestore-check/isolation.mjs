// Local only. Mock identities test the checked-in rules, not Google login.
import { verifyClaims } from './tag-race.mjs';
import { createHash } from 'node:crypto';
import { before, after, test } from 'node:test';
import assert from 'node:assert/strict';
import { rules as v2Rules } from './rules-v2.mjs';
import { readFileSync } from 'node:fs';
// RULES_FILE tests the generated production file (1.x rules + this 2.0 policy) with the same suite.
const rules = process.env.RULES_FILE ? readFileSync(process.env.RULES_FILE, 'utf8') : v2Rules;
import { initializeTestEnvironment, assertFails } from '@firebase/rules-unit-testing';
import { doc, collection, query, where, getDocFromServer, getDocsFromServer,
  disableNetwork, enableNetwork, getDocFromCache, writeBatch,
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
    host:'127.0.0.1', port:8080, rules}});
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

test('new 2.0 account has no assets or licenses and no access outside its namespace', async () => {
  const uid = 'freshStart';
  const db = client(uid);
  for (const group of ['assets', 'licenses']) {
    const ref = collection(db, 'trackoraV2', uid, group);
    const result = await getDocsFromServer(query(ref, where('ownerUid', '==', uid)));
    assert.equal(result.metadata.fromCache, false);
    assert.equal(result.size, 0);
    await assertFails(getDocFromServer(doc(db, 'outsideV2', uid, group, 'unknown')));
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
    await assertFails(updateDoc(asset(db), {location:'Other', version:2, updatedAt:1789000000001, serverUpdatedAt:serverTimestamp()}));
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
  await assertFails(updateDoc(asset(stale), {version:2, location:'Stale', updatedAt:1789000000002, serverUpdatedAt:serverTimestamp()}));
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

test('license edits reject stale, skipped and backward versions across fresh clients', async () => {
  const uid = 'seat-owner', id = 'annual';
  const first = license(client(uid), uid, id);
  const second = license(client(uid), uid, id);
  await setDoc(first, entitlement(uid, id, 'Annual'));
  const edit = {version:2, updatedAt:1789000000010, usedSeats:1, serverUpdatedAt:serverTimestamp()};
  await updateDoc(first, edit);
  for (const change of [{usedSeats:2}, {version:4}, {version:3, updatedAt:1789000000009}]) {
    await assertFails(updateDoc(second, {...edit, ...change}));
  }
  const row = (await getDocFromServer(second)).data();
  assert.deepEqual([row.version, row.usedSeats], [2, 1]);
});

test('owner cannot purge or resurrect a removed 2.0 license with a direct write', async () => {
  const uid = 'seat-retired', id = 'inactive';
  const ref = license(client(uid), uid, id);
  await setDoc(ref, entitlement(uid, id, 'Retired'));
  const at = 1789000000005;
  const removal = {deleted:true, deletedAt:at, updatedAt:at, version:2, serverUpdatedAt:serverTimestamp()};
  await assertFails(deleteDoc(ref));
  await assertFails(updateDoc(ref, {...removal, name:'Hidden edit'}));
  await assertFails(updateDoc(ref, {...removal, deletedAt:at-1}));
  await updateDoc(ref, removal);
  const fresh = license(client(uid), uid, id);
  const tombstone = (await getDocFromServer(fresh)).data();
  const {deletedAt, ...revived} = tombstone;
  assert.equal(deletedAt, at);
  await assertFails(setDoc(fresh, {...revived, deleted:false, updatedAt:at+1, version:3,
    serverUpdatedAt:serverTimestamp()}));
  await assertFails(deleteDoc(fresh));
  assert.equal((await getDocFromServer(fresh)).data().deleted, true);
});

test('new license writes require valid seat counts, no activation material and a clean initial version', async () => {
  const uid = 'seat-limits', id = 'limits';
  const ref = license(client(uid), uid, id);
  const item = entitlement(uid, id, 'Limits');
  for (const bad of [{usedSeats:4}, {usedSeats:0.5}, {totalSeats:3.5}, {licenseKey:'invalid'},
      {version:2}, {deleted:true}, {deletedAt:1789000000000}]) {
    await assertFails(setDoc(ref, {...item, ...bad}));
  }
  await setDoc(ref, item);
  await assertFails(updateDoc(ref, {usedSeats:4, version:2, serverUpdatedAt:serverTimestamp()}));
  assert.equal((await getDocFromServer(ref)).data().version, 1);
});

test('emulator-only candidate enforces one owner-scoped claim across competing creates and renames', async t => {
  await verifyClaims(t, record);
});

function devicePair(uid) {
  const id = 'item';
  const row = {...record(id), ownerUid:uid};
  const key = createHash('sha256').update(row.tag.toLowerCase()).digest('hex');
  const item = db => doc(db, 'trackoraV2', uid, 'assets', id);
  const claim = db => doc(db, 'trackoraV2', uid, 'tagClaims', key);
  async function create(db, fields = {}) {
    const batch = writeBatch(db);
    batch.set(item(db), {...row, ...fields});
    batch.set(claim(db), {assetId:id});
    return batch.commit();
  }
  return {item, claim, create, fresh:() => client(uid)};
}

test('unsupported asset values cannot prevent a fresh 2.0 reader from restoring its collection', async () => {
  const {item, claim, create, fresh} = devicePair('reader');
  const db = fresh();
  for (const bad of [{category:'invalid'}, {manufacturer:'  '}, {model:''}, {notes:'unexpected'},
    {assignedUser:'unassigned'}, {maintenanceHistory:[{}]}, {conflictCopyOf:'other'}]) {
    await assertFails(create(db, bad));
  }
  assert.equal((await getDocFromServer(item(db))).exists(), false);
  assert.equal((await getDocFromServer(claim(db))).exists(), false);
  await create(db);
  await assertFails(updateDoc(item(db), {version:2, model:' ', updatedAt:1789000000001, serverUpdatedAt:serverTimestamp()}));
  assert.equal((await getDocFromServer(item(fresh()))).data().version, 1);
});

for (const concurrent of [false, true]) {
  test('disconnected asset edit on reconnect ' + (concurrent ? 'preserves a newer deletion' : 'reaches a clean client'),
    {timeout:30000}, async () => {
      const {item, claim, create, fresh} = devicePair(concurrent ? 'disconnectedDelete' : 'disconnectedSave');
      const a = fresh(), b = fresh();
      await create(a);
      const ref = item(b);
      const base = (await getDocFromServer(ref)).data();
      await disableNetwork(b);
      const at = base.updatedAt + 1;
      let result;
      try {
        const write = updateDoc(ref, {location:'Lab B', version:2, updatedAt:at,
          updatedByDevice:'deviceB', serverUpdatedAt:serverTimestamp()});
        result = concurrent ? assertFails(write) : write;
        const local = await getDocFromCache(ref);
        assert.equal(local.metadata.hasPendingWrites, true);
        assert.equal(local.data().location, 'Lab B');
        assert.equal((await getDocFromServer(item(a))).data().version, 1);
        if (concurrent) {
          const batch = writeBatch(a);
          batch.update(item(a), {deleted:true, deletedAt:at, updatedAt:at, version:2,
            updatedByDevice:'deviceA', serverUpdatedAt:serverTimestamp()});
          batch.delete(claim(a));
          await batch.commit();
        }
      } finally {
        await enableNetwork(b);
        await result;
      }
      for (const db of [b, fresh()]) {
        const snapshot = await getDocFromServer(item(db));
        assert.equal(snapshot.metadata.fromCache, false);
        assert.equal(snapshot.metadata.hasPendingWrites, false);
        const data = snapshot.data();
        assert.deepEqual([data.version, data.deleted, data.location, data.serialNumber],
          [2, concurrent, concurrent ? base.location : 'Lab B', base.serialNumber]);
        assert.equal((await getDocFromServer(claim(db))).exists(), !concurrent);
      }
    });
}

test('an edit must advance the restore clock even after an offline device clock rollback', async () => {
  const {item, claim, create, fresh} = devicePair('editClock');
  const writer = fresh();
  await create(writer);
  const initial = (await getDocFromServer(item(writer))).data();
  const change = updatedAt => updateDoc(item(writer), {version:2, location:'Desk B', updatedAt,
    updatedByDevice:'clientB', serverUpdatedAt:serverTimestamp()});
  for (const at of [initial.updatedAt - 1, initial.updatedAt, initial.updatedAt + 0.5]) {
    await assertFails(change(at));
    assert.deepEqual((await getDocFromServer(item(fresh()))).data(), initial);
  }
  await change(initial.updatedAt + 1);
  const reader = fresh();
  const row = (await getDocFromServer(item(reader))).data();
  assert.deepEqual([row.version, row.updatedAt, row.location], [2, initial.updatedAt + 1, 'Desk B']);
  assert.equal((await getDocFromServer(claim(reader))).data().assetId, initial.id);
});

test('an offline deletion cannot release a tag after another client has edited the asset',
  {timeout:30000}, async () => {
    const {item, claim, create, fresh} = devicePair('delayedRemoval');
    const a = fresh(), b = fresh();
    await create(a);
    const base = (await getDocFromServer(item(b))).data();
    const at = base.updatedAt + 2;
    const remove = db => {
      const batch = writeBatch(db);
      batch.update(item(db), {deleted:true, updatedAt:at, deletedAt:at, version:2,
        updatedByDevice:'clientB', serverUpdatedAt:serverTimestamp()});
      batch.delete(claim(db));
      return batch.commit();
    };
    await disableNetwork(b);
    let denied;
    try {
      denied = assertFails(remove(b));
      const pending = await getDocFromCache(item(b));
      assert.equal(pending.metadata.hasPendingWrites, true);
      assert.equal(pending.data().deleted, true);
      await updateDoc(item(a), {location:'Room A', version:2, updatedAt:base.updatedAt + 1,
        updatedByDevice:'clientA', serverUpdatedAt:serverTimestamp()});
    } finally {
      await enableNetwork(b);
      await denied;
    }
    await assertFails(remove(b));
    for (const db of [b, fresh()]) {
      const result = await getDocFromServer(item(db));
      assert.equal(result.metadata.hasPendingWrites, false);
      assert.equal(result.metadata.fromCache, false);
      const row = result.data();
      assert.deepEqual([row.version, row.deleted, row.location, row.serialNumber],
        [2, false, 'Room A', base.serialNumber]);
      assert.equal((await getDocFromServer(claim(db))).data().assetId, base.id);
    }
  });

const recordId = (table, key) => table + '-' + createHash('sha256').update(key).digest('hex');
const featureRow = (table, key, extra={}) => ({ id:recordId(table, key), ownerUid:owner, table,
  json:JSON.stringify({id:key, name:'Toner'}), deleted:false, updatedAt:1789000000000,
  updatedByDevice:'fixture43', serverUpdatedAt:serverTimestamp(), ...extra });

test('owner syncs feature records, edits them and leaves tombstones instead of deleting', async () => {
  const db = client();
  const id = recordId('consumables', 'c1');
  const ref = doc(db, 'trackoraV2', owner, 'records', id);
  await setDoc(ref, featureRow('consumables', 'c1'));
  await setDoc(ref, featureRow('consumables', 'c1', {json:JSON.stringify({id:'c1', name:'Toner 2'}), updatedAt:1789000000001}));
  await setDoc(ref, featureRow('consumables', 'c1', {json:'', deleted:true, updatedAt:1789000000002}));
  await assertFails(deleteDoc(ref));
  const fresh = await getDocsFromServer(query(collection(client(), 'trackoraV2', owner, 'records'), where('ownerUid', '==', owner)));
  assert.equal(fresh.metadata.fromCache, false);
  const row = fresh.docs.find(d => d.id === id).data();
  assert.equal(row.deleted, true);
  assert.equal(row.json, '');
});

test('feature records reject foreign owners, unknown tables, mismatched ids, bad shapes and table changes', async () => {
  const db = client();
  const ok = recordId('repair_tickets', 'r1');
  const ref = doc(db, 'trackoraV2', owner, 'records', ok);
  await assertFails(setDoc(ref, {...featureRow('repair_tickets', 'r1'), ownerUid:'someoneElse'}));
  await assertFails(setDoc(doc(db, 'trackoraV2', owner, 'records', recordId('secrets', 'x')), featureRow('secrets', 'x')));
  await assertFails(setDoc(doc(db, 'trackoraV2', owner, 'records', recordId('repair_tickets', 'other')), featureRow('repair_tickets', 'r1')));
  await assertFails(setDoc(ref, {...featureRow('repair_tickets', 'r1'), json:''}));
  await assertFails(setDoc(ref, {...featureRow('repair_tickets', 'r1'), deleted:true}));
  await assertFails(setDoc(ref, {...featureRow('repair_tickets', 'r1'), extra:1}));
  await assertFails(setDoc(ref, {...featureRow('repair_tickets', 'r1'), updatedAt:1.5}));
  await assertFails(setDoc(ref, {...featureRow('repair_tickets', 'r1'), json:'x'.repeat(262145)}));
  await setDoc(ref, featureRow('repair_tickets', 'r1'));
  await assertFails(setDoc(ref, {...featureRow('repair_tickets', 'r1'), table:'consumables'}));
  for (const other of [client('intruder43'), client(owner, false), client(owner, true, 'password'), env.unauthenticatedContext().firestore()]) {
    await assertFails(getDocFromServer(doc(other, 'trackoraV2', owner, 'records', ok)));
    await assertFails(setDoc(doc(other, 'trackoraV2', owner, 'records', ok), featureRow('repair_tickets', 'r1')));
  }
  await assertFails(getDocsFromServer(collection(db, 'trackoraV2', owner, 'records')));
});

test('2.0 devices can be created and edited in non-custody statuses but never moved into or out of custody', async () => {
  const db = client();
  for (const [id, status] of [['stat1', 'maintenance'], ['stat2', 'reserved']]) {
    await runTransaction(db, async tx => {
      const item = {...record(id), status};
      const key = createHash('sha256').update(item.tag.toLowerCase()).digest('hex');
      tx.set(doc(db, 'trackoraV2', owner, 'tagClaims', key), {assetId:id});
      tx.set(asset(db, id), item);
    });
  }
  const edit = (id, status, version) => updateDoc(asset(db, id), {status, version, updatedAt:1789000000000 + version,
    updatedByDevice:'fixture43', serverUpdatedAt:serverTimestamp()});
  await edit('stat1', 'retired', 2);
  await edit('stat1', 'available', 3);
  await assertFails(edit('stat2', 'in_use', 2));
  await assertFails(edit('stat2', 'lost', 2));
  const fresh = await getDocFromServer(asset(client(), 'stat1'));
  assert.equal(fresh.data().status, 'available');
  await assertFails(runTransaction(db, async tx => {
    const item = {...record('stat3'), status:'in_use'};
    const key = createHash('sha256').update(item.tag.toLowerCase()).digest('hex');
    tx.set(doc(db, 'trackoraV2', owner, 'tagClaims', key), {assetId:'stat3'});
    tx.set(asset(db, 'stat3'), item);
  }));
});

test('2.0 devices can be archived and restored, and archived records cannot be edited', async () => {
  const db = client();
  await runTransaction(db, async tx => {
    const item = record('arch1');
    const key = createHash('sha256').update(item.tag.toLowerCase()).digest('hex');
    tx.set(doc(db, 'trackoraV2', owner, 'tagClaims', key), {assetId:'arch1'});
    tx.set(asset(db, 'arch1'), item);
  });
  const t = v => 1789100000000 + v;
  const meta = v => ({version:v, updatedAt:t(v), updatedByDevice:'fixture43', serverUpdatedAt:serverTimestamp()});
  // archivedAt must equal updatedAt.
  await assertFails(updateDoc(asset(db, 'arch1'), {...meta(2), archived:true, archivedAt:t(1)}));
  await assertFails(updateDoc(asset(db, 'arch1'), {...meta(2), archived:'yes', archivedAt:t(2)}));
  await updateDoc(asset(db, 'arch1'), {...meta(2), archived:true, archivedAt:t(2)});
  // No edits while archived, and a restore cannot carry other edits.
  await assertFails(updateDoc(asset(db, 'arch1'), {...meta(3), location:'Elsewhere'}));
  await assertFails(updateDoc(asset(db, 'arch1'), {...meta(3), archived:false, archivedAt:0, location:'Elsewhere'}));
  await assertFails(updateDoc(asset(db, 'arch1'), {...meta(3), archived:false, archivedAt:t(3)}));
  await updateDoc(asset(db, 'arch1'), {...meta(3), archived:false, archivedAt:0});
  await updateDoc(asset(db, 'arch1'), {...meta(4), location:'Branch B'});
  const fresh = await getDocFromServer(asset(client(), 'arch1'));
  assert.equal(fresh.data().archived, false);
  assert.equal(fresh.data().location, 'Branch B');
  // Another user can never archive this record.
  await assertFails(updateDoc(asset(client('intruder'), 'arch1'), {...meta(5), archived:true, archivedAt:t(5)}));
});
