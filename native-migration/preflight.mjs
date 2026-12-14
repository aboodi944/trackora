// Read-only v1.10.7 partition inventory. Caller must supply the verified Firebase
// UID, or null for guest. Never transport these records outside the app sandbox.
// A successful read is NOT authorization to retire the legacy store.
export function inspectPartition(storage, uid) {
  const valid = s => typeof s === 'string' && /^[A-Za-z0-9_-]{1,128}$/.test(s)
  const requireValid = ok => { if (!ok) throw Error('Unsafe legacy partition. Preserve source and review.') }
  const guest = uid === null
  requireValid(guest || (valid(uid) && uid !== 'local'))
  const raw = new Map()
  function capture(key) {
    const value = storage.getItem(key)
    raw.set(key, value)
    return value
  }
  function read(key, fallback) {
    const value = capture(key)
    return value === null ? fallback : JSON.parse(value)
  }
  const route = read('trackora_guest_route_v1', {active:0, pending:[]})
  requireValid(Number.isSafeInteger(route?.active) && route.active >= 0 && Array.isArray(route.pending))
  requireValid(route.active > 0 || raw.get('trackora_guest_route_v1') === null)
  const generations = new Set()
  for (const p of route.pending) {
    requireValid(valid(p?.uid) && Number.isSafeInteger(p.generation) && p.generation >= 0 &&
      p.generation < route.active && !generations.has(p.generation))
    generations.add(p.generation)
  }
  const suffix = route.active ? ':' + route.active : ''
  function records(kind) {
    const queue = kind === 'outbox'
    const key = queue ? 'trackora_sync_outbox_v2_' + (guest ? 'local' + suffix : uid)
      : guest ? 'trackora_local_' + kind + '_v1' + suffix : 'trackora_acct_' + kind + '_v1_' + uid
    const list = read(key, [])
    requireValid(Array.isArray(list))
    const ids = new Set()
    for (const row of list) {
      const data = queue ? row?.payload : row
      requireValid(valid(data?.id) && (guest ? data.ownerUid == null : data.ownerUid === uid))
      if (queue) requireValid(row.entityId === data.id && ['asset','license'].includes(row.entityType) &&
        ['delete','upsert'].includes(row.action) && typeof row.opKey === 'string' && row.opKey.length > 0)
      const id = queue ? row.opKey : row.id
      requireValid(!ids.has(id))
      ids.add(id)
    }
    return list
  }
  const result = {uid,assets:records('assets'), licenses:records('licenses'), outbox:records('outbox'),
    needsOwnerRecovery:!guest && route.pending.some(p=>p.uid===uid),
    needsLegacyReview:capture('trackora_legacy_adopted_v1')===null &&
      ['assetpulse_fleet_v1','assetpulse_licenses_v1','trackora_sync_outbox_v1'].some(k=>capture(k)!==null)}
  for (const [key,value] of raw) requireValid(storage.getItem(key) === value)
  return result
}
