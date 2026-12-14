import test from 'node:test'
import assert from 'node:assert/strict'
import {inspectPartition as inspect} from './preflight.mjs'
const uid='alpha', asset={id:'A',ownerUid:uid,serial:'00019',deleted:true}
const op={opKey:'asset:A',entityType:'asset',entityId:'A',action:'delete',payload:asset,baseVersion:7,retryCount:2}
function store(extra={}) {
 const values={trackora_acct_assets_v1_alpha:[asset],trackora_acct_licenses_v1_alpha:[{id:'L',ownerUid:uid}],
 trackora_sync_outbox_v2_alpha:[op],trackora_local_assets_v1:[{id:'old'}],
 trackora_guest_route_v1:{active:1,pending:[{uid,generation:0}]},'trackora_local_assets_v1:1':[{id:'new'}],...extra}
 return {getItem:k=>Object.hasOwn(values,k)?JSON.stringify(values[k]):null}
}
test('retains serial, tombstone, retry metadata and stable identity on rerun',()=>{
 const s=store(), a=inspect(s,uid)
 assert.deepEqual(a,inspect(s,uid)); assert.deepEqual(a.assets,[asset]);assert.deepEqual(a.outbox,[op]);assert.equal(a.licenses.length,1)
})
test('guest never reopens reserved generations and other accounts see no rows',()=>{
 assert.deepEqual(inspect(store(),null).assets,[{id:'new'}])
 assert.equal(inspect(store(),uid).needsOwnerRecovery,true)
 assert.deepEqual(inspect(store(),'beta'),{uid:'beta',assets:[],licenses:[],outbox:[],needsOwnerRecovery:false,needsLegacyReview:false})
})
test('fail closed for mixed ownership, invalid scope, duplicate records and corrupt route',()=>{
 for(const key of [undefined,'local','','../alpha'])assert.throws(()=>inspect(store(),key))
 for(const x of [{trackora_guest_route_v1:{}},{trackora_acct_assets_v1_alpha:[asset,asset]},
 {trackora_sync_outbox_v2_alpha:[{...op,payload:{...asset,ownerUid:'beta'}}]}])assert.throws(()=>inspect(store(x),uid))
})
test('flag legacy records without adopting them',()=>assert.equal(inspect(store({assetpulse_fleet_v1:[asset]}),null).needsLegacyReview,true))
test('reject concurrent source changes',()=>{
 const s=store();let reads=0
 assert.throws(()=>inspect({getItem:k=>k==='trackora_acct_assets_v1_alpha' && ++reads===2?'[]':s.getItem(k)},uid))
})
test('reject changes to legacy ownership markers and unclaimed data during inspection',()=>{
 for (const key of ['trackora_legacy_adopted_v1','assetpulse_fleet_v1','assetpulse_licenses_v1','trackora_sync_outbox_v1']) {
  for (const [before,after] of [[null,'new'],['old',null],['old','new']]) {
   const s=store()
   let reads=0
   const changing={getItem:k=>k===key?(++reads===1?before:after):s.getItem(k)}
   assert.throws(()=>inspect(changing,uid),/Unsafe legacy partition/,key)
   assert.equal(reads,2)
  }
 }
})
test('legacy presence checks do not parse or import opaque values',()=>{
 const s=store()
 const result=inspect({getItem:k=>k==='assetpulse_fleet_v1'?'invalid json':s.getItem(k)},uid)
 assert.equal(result.needsLegacyReview,true)
 assert.deepEqual(result.assets,[asset])
})
