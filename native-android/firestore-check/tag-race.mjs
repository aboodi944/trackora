// Emulator-only candidate for a coordinated migration. Never deploy over build 43.
// Existing accounts need a collision audit, claim backfill and compatible writers first.
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { initializeTestEnvironment, assertFails } from '@firebase/rules-unit-testing';
import { doc, collection, getDocFromServer, getDocsFromServer, query, where,
  setDoc, deleteDoc, updateDoc, writeBatch, serverTimestamp } from 'firebase/firestore';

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
