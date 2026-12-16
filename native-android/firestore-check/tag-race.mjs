// Emulator-only rules for the isolated 2.0 collection. No changes to deployed rules.
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { rules } from './rules-v2.mjs';
import { initializeTestEnvironment, assertFails } from '@firebase/rules-unit-testing';
import { doc, collection, getDocFromServer, getDocsFromServer, query, where,
  setDoc, deleteDoc, updateDoc, writeBatch, serverTimestamp } from 'firebase/firestore';

const digest = tag => createHash('sha256').update(tag.trim().toLowerCase()).digest('hex');
export async function verifyClaims(t, record) {
  assert.equal(process.env.FIRESTORE_EMULATOR_HOST, '127.0.0.1:8080');
  const env = await initializeTestEnvironment({projectId:'demo-trackora-claims',
    firestore:{host:'127.0.0.1',port:8080,rules}});
  t.after(() => env.cleanup());
  const owner = 'claimsOwner';
  const client = (uid=owner) => env.authenticatedContext(uid, {email_verified:true, firebase:{sign_in_provider:'google.com'}}).firestore();
  const asset = (db,id,uid=owner) => doc(db,'trackoraV2',uid,'assets',id);
  const claim = (db,tag,uid=owner) => doc(db,'trackoraV2',uid,'tagClaims',digest(tag));
  const create = (db,id,tag,uid=owner) => {
    const batch = writeBatch(db);
    batch.set(asset(db,id,uid), {...record(id),ownerUid:uid,tag});
    batch.set(claim(db,tag,uid), {assetId:id});
    return batch.commit();
  };
  const a = client(), b = client();
  const tag = 'IT/0043';
  const results = await Promise.allSettled([create(a,'a',tag), create(b,'b',tag.toLowerCase())]);
  const denied = results.filter(r => r.status === 'rejected');
  assert.equal(denied.length, 1, results.map(r => r.reason?.code ?? r.status).join(','));
  assert.equal(denied[0].reason.code,'permission-denied');
  const winner = results[0].status === 'fulfilled' ? 'a' : 'b';
  const fresh = client();
  const rows = await getDocsFromServer(query(collection(fresh,'trackoraV2',owner,'assets'),where('ownerUid','==',owner)));
  assert.deepEqual(rows.docs.map(d=>d.id), [winner]);
  assert.equal((await getDocFromServer(claim(fresh,tag))).data().assetId,winner);
  await assertFails(setDoc(asset(b,'bypass'),{...record('bypass'),ownerUid:owner,tag}));
  await assertFails(deleteDoc(claim(a,tag)));
  await assertFails(setDoc(claim(b,'orphan'),{assetId:'missing'}));
  await assertFails(getDocFromServer(claim(client('other'),tag)));
  await create(client('other'),'a',tag,'other');
  const renamed = 'جهاز-0007';
  const change = {tag:renamed,version:2,updatedAt:1789000000001,serverUpdatedAt:serverTimestamp()};
  await assertFails(updateDoc(asset(b,winner),change));
  const batch = writeBatch(a);
  batch.update(asset(a,winner),change);
  batch.delete(claim(a,tag));
  batch.set(claim(a,renamed),{assetId:winner});
  await batch.commit();
  assert.equal((await getDocFromServer(claim(fresh,renamed))).data().assetId,winner);
  assert.equal((await getDocFromServer(claim(fresh,tag))).exists(),false);
  await create(b,'reuse',tag);
  await assertFails(create(b,'duplicate',renamed));

  const at = 1789000000001;
  const removal = () => ({deleted:true, deletedAt:at, updatedAt:at, version:2, serverUpdatedAt:serverTimestamp()});
  function remove(db, id, tag, extra={}) {
    const batch = writeBatch(db);
    batch.update(asset(db,id), {...removal(), ...extra});
    batch.delete(claim(db,tag));
    return batch.commit();
  }
  await t.test('only an atomic owner deletion releases a tag and preserves the deleted record', async () => {
    const id = 'retire', tag = 'USB-007';
    await create(a,id,tag);
    const original = (await getDocFromServer(asset(b,id))).data();
    await assertFails(deleteDoc(asset(a,id)));
    await assertFails(updateDoc(asset(a,id),removal()));
    await assertFails(remove(client('other'),id,tag));
    for (const invalid of [{version:3}, {deletedAt:at-1}, {location:'stray edit'},
      {updatedAt:at-1,deletedAt:at-1}, {serverUpdatedAt:original.serverUpdatedAt},
      {updatedAt:at+0.5,deletedAt:at+0.5}]) {
      await assertFails(remove(a,id,tag,invalid));
    }
    assert.deepEqual((await getDocFromServer(asset(b,id))).data(), original);
    assert.equal((await getDocFromServer(claim(b,tag))).data().assetId,id);
    await remove(a,id,tag);
    const reader = client();
    const deleted = (await getDocFromServer(asset(reader,id))).data();
    assert.deepEqual(deleted,{...original,...removal(),serverUpdatedAt:deleted.serverUpdatedAt});
    assert.equal((await getDocFromServer(claim(reader,tag))).exists(),false);
    await assertFails(setDoc(claim(b,tag),{assetId:id}));
    await assertFails(setDoc(asset(b,id),{...original,version:3,updatedAt:at+1,serverUpdatedAt:serverTimestamp()}));
    await assertFails(deleteDoc(asset(b,id)));
    await create(b,'replacement',tag.toLowerCase());
    await assertFails(remove(a,id,tag));
    assert.equal((await getDocFromServer(claim(reader,tag))).data().assetId,'replacement');
    assert.deepEqual((await getDocFromServer(asset(reader,id))).data(),deleted);
  });
  await t.test('an offline edit and a deletion from the same revision cannot both commit', async () => {
    const id = 'race', tag = 'DESK-009';
    await create(a,id,tag);
    const results = await Promise.allSettled([
      updateDoc(asset(a,id),{location:'edited',version:2,updatedAt:at,serverUpdatedAt:serverTimestamp()}),
      remove(b,id,tag)
    ]);
    assert.deepEqual(results.filter(r => r.status === 'rejected').map(r => r.reason.code),['permission-denied']);
    const reader = client();
    const row = (await getDocFromServer(asset(reader,id))).data();
    const edited = results[0].status === 'fulfilled';
    assert.deepEqual([row.version,row.deleted,row.location],[2,!edited,edited ? 'edited' : record(id).location]);
    assert.equal((await getDocFromServer(claim(reader,tag))).data()?.assetId,edited ? id : undefined);
  });

  await t.test('competing offline renames preserve the losing record and its original reservation', async () => {
    const uid = 'offlineRenames';
    const original = ['ROOM-A', 'ROOM-B'];
    const target = ['IT/0044', 'it/0044'];
    const dbFor = client;
    const row = (db, uid, id) => asset(db, id, uid);
    const lock = (db, uid, tag) => claim(db, tag, uid);
    await Promise.all(original.map((tag, i) => create(client(uid), 'old' + i, tag, uid)));
    const rename = async (index, tag) => {
      const db = dbFor(uid);
      const id = 'old' + index;
      const batch = writeBatch(db);
      batch.update(row(db, uid, id), {tag, version:2, updatedAt:1789000000001,
        serverUpdatedAt:serverTimestamp()});
      batch.delete(lock(db, uid, original[index]));
      batch.set(lock(db, uid, tag), {assetId:id});
      return batch.commit();
    };
    const results = await Promise.allSettled(target.map((tag, i) => rename(i, tag)));
    assert.equal(results.filter(r => r.status === 'fulfilled').length, 1);
    const loser = results.findIndex(r => r.status === 'rejected');
    assert.equal(results[loser].reason.code, 'permission-denied');
    const winner = 1 - loser;
    const fresh = dbFor(uid);
    const recovered = async i => (await getDocFromServer(row(fresh, uid, 'old' + i))).data();
    const reservation = async tag => (await getDocFromServer(lock(fresh, uid, tag))).data()?.assetId;
    const preserved = await recovered(loser);
    assert.deepEqual([preserved.tag, preserved.version], [original[loser], 1]);
    assert.equal(await reservation(original[loser]), 'old' + loser);
    assert.equal(await reservation(original[winner]), undefined);
    assert.equal(await reservation(target[loser]), 'old' + winner);
    const committed = await recovered(winner);
    assert.deepEqual([committed.tag, committed.version], [target[winner], 2]);
    // A retry with a different tag can now commit against the untouched revision.
    await rename(loser, 'IT/0045');
    assert.equal(await reservation(original[loser]), undefined);
    assert.equal(await reservation('IT/0045'), 'old' + loser);
    assert.equal((await recovered(loser)).tag, 'IT/0045');
    assert.deepEqual(await recovered(winner), committed);
    assert.equal(await reservation(target[winner]), 'old' + winner);
  });
}
