// Emulator-only candidate for a coordinated migration. Never deploy over build 43.
// Existing accounts need a collision audit, claim backfill and compatible writers first.
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { initializeTestEnvironment, assertFails } from '@firebase/rules-unit-testing';
import { doc, collection, getDocFromServer, getDocsFromServer, query, where,
  setDoc, deleteDoc, updateDoc, writeBatch, runTransaction, serverTimestamp } from 'firebase/firestore';

const digest = tag => createHash('sha256').update(tag.trim().toLowerCase()).digest('hex');
const locks = `
      function tagKey(tag) {
        return hashing.sha256(tag.trim().lower()).toHexString().lower();
      }
      function claimPath(uid, tag) {
        return /databases/$(database)/documents/users/$(uid)/tagClaims/$(tagKey(tag));
      }
      function claimed(uid, id, tag) {
        return tag.trim().size() > 0 && tag == tag.trim()
          && getAfter(claimPath(uid, tag)).data.assetId == id;
      }
      function bound(uid, id, key) {
        let asset = getAfter(/databases/$(database)/documents/users/$(uid)/assets/$(id)).data;
        return asset.ownerUid == uid && asset.id == id && tagKey(asset.tag) == key;
      }
      match /tagClaims/{key} {
        allow get: if isOwner(userId);
        allow create: if isOwner(userId) && incoming().keys().hasOnly(['assetId'])
          && isValidId(incoming().assetId) && bound(userId, incoming().assetId, key);
        allow delete: if isOwner(userId) && !bound(userId, existing().assetId, key);
        allow update, list: if false;
      }
`;
function candidate(base) {
  const start = base.indexOf('match /assets/{assetId} {');
  const end = base.indexOf('match /licenses/{licenseId} {', start);
  assert.ok(start > 0 && end > start);
  let assets = base.slice(start, end);
  const amend = (before, after) => {
    assert.equal(assets.split(before).length, 2);
    assets = assets.replace(before, after);
  };
  const guard = ' && claimed(userId, assetId, incoming().tag)';
  const create = 'allow create: if isOwner(userId)';
  const edit = 'allow update: if isOwner(userId)';
  amend(create, create + guard + ' && incoming().deleted == false');
  amend(edit, edit + guard + `
          && existing().deleted == false && incoming().version == existing().version + 1
          && (tagKey(existing().tag) == tagKey(incoming().tag)
            || (!incoming().deleted && get(claimPath(userId, existing().tag)).data.assetId == assetId
              && !existsAfter(claimPath(userId, existing().tag))))`);
  amend('allow delete: if isOwner(userId) && isValidId(assetId);', 'allow delete: if false;');
  return base.slice(0, start) + locks + assets + base.slice(end);
}

export async function verifyClaims(t, record) {
  assert.equal(process.env.FIRESTORE_EMULATOR_HOST, '127.0.0.1:8080');
  const rules = candidate(await readFile('firestore.rules', 'utf8'));
  const env = await initializeTestEnvironment({projectId:'demo-trackora-claims',
    firestore:{host:'127.0.0.1',port:8080,rules}});
  t.after(() => env.cleanup());
  const owner = 'claimsOwner';
  const client = (uid=owner) => env.authenticatedContext(uid, {email_verified:true}).firestore();
  const asset = (db,id,uid=owner) => doc(db,'users',uid,'assets',id);
  const claim = (db,tag,uid=owner) => doc(db,'users',uid,'tagClaims',digest(tag));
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
  const rows = await getDocsFromServer(query(collection(fresh,'users',owner,'assets'),where('ownerUid','==',owner)));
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
}

// Tiny frozen fixtures only. Real rollout requires coordinating all build 43 writers.
export async function verifyExisting(t, record) {
  assert.equal(process.env.FIRESTORE_EMULATOR_HOST, '127.0.0.1:8080');
  const rules = candidate(await readFile('firestore.rules', 'utf8'));
  const env = await initializeTestEnvironment({projectId:'demo-trackora-existing',
    firestore:{host:'127.0.0.1',port:8080,rules}});
  t.after(() => env.cleanup());
  const dbFor = uid => env.authenticatedContext(uid, {email_verified:true}).firestore();
  const row = (db,uid,id) => doc(db,'users',uid,'assets',id);
  const lock = (db,uid,tag) => doc(db,'users',uid,'tagClaims',digest(tag));
  const seed = async (uid,tags) => env.withSecurityRulesDisabled(async ctx => {
    const db = ctx.firestore();
    const batch = writeBatch(db);
    tags.forEach((tag,i) => {
      const id = 'old' + i;
      batch.set(row(db,uid,id), {...record(id),ownerUid:uid,tag});
    });
    await batch.commit();
  });
  async function audit(uid) {
    const db = dbFor(uid);
    const snapshot = await getDocsFromServer(query(collection(db,'users',uid,'assets'), where('ownerUid','==',uid)));
    const seen = new Set();
    for (const entry of snapshot.docs) {
      const item = entry.data();
      if (entry.id !== item.id || item.ownerUid !== uid || item.deleted !== false ||
          !item.tag.trim() || item.tag !== item.tag.trim() || seen.has(digest(item.tag))) return 'review';
      seen.add(digest(item.tag));
    }
    return runTransaction(db,async tx => {
      const missing = [];
      for (const previous of snapshot.docs) {
        const actual = await tx.get(previous.ref);
        if (!actual.exists() || actual.data().version !== previous.data().version ||
            actual.data().tag !== previous.data().tag || actual.data().deleted !== false) return 'review';
        const ref = lock(db,uid,actual.data().tag);
        const current = await tx.get(ref);
        if (!current.exists()) missing.push([ref,actual.id]);
        else if (current.data().assetId !== actual.id) return 'review';
      }
      for (const [ref,assetId] of missing) tx.set(ref,{assetId});
      return missing.length;
    });
  }
  await t.test('duplicate tags block all claims without altering old records',async () => {
    const uid = 'conflict', db = dbFor(uid);
    const tags = ['safe','IT/0043','it/0043'];
    await seed(uid,tags);
    assert.equal(await audit(uid),'review');
    for (const [i,tag] of tags.entries()) {
      assert.equal((await getDocFromServer(lock(db,uid,tag))).exists(),false);
      assert.equal((await getDocFromServer(row(db,uid,'old'+i))).data().tag,tag);
    }
  });
  await t.test('existing assets reserve once and allow only a matching owner revision',async () => {
    const uid = 'upgrade', db = dbFor(uid);
    await seed(uid,['IT/0043','جهاز-0007']);
    await assertFails(setDoc(lock(dbFor('other'),uid,'IT/0043'),{assetId:'old0'}));
    assert.equal(await audit(uid),2);
    assert.equal(await audit(uid),0);
    const ref = row(db,uid,'old0');
    const edit = {location:'Room A', version:2, updatedAt:1789000000001, serverUpdatedAt:serverTimestamp()};
    await updateDoc(ref,edit);
    await assertFails(updateDoc(ref,{...edit,location:'stale'}));
    const recovered = (await getDocFromServer(row(dbFor(uid),uid,'old0'))).data();
    assert.deepEqual([recovered.version,recovered.location,recovered.serialNumber],[2,'Room A','000043']);
    assert.equal((await getDocFromServer(lock(db,uid,'جهاز-0007'))).data().assetId,'old1');
  });
  await t.test('competing offline renames preserve the losing record and its original reservation', async () => {
    const uid = 'offlineRenames';
    const original = ['ROOM-A', 'ROOM-B'];
    const target = ['IT/0044', 'it/0044'];
    await seed(uid, original);
    assert.equal(await audit(uid), 2);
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
    assert.equal(await audit(uid), 0);
  });
}
