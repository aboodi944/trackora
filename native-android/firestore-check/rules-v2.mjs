// Firestore Emulator Suite only. This standalone policy must never replace rules
// for a shared database. There are no other collections in this test environment.
export const rules = String.raw`rules_version = '2';
service cloud.firestore {
  match /databases/{database}/documents {
    function isValidId(id) {
      return id is string && id.matches('^[a-zA-Z0-9_-]{1,128}$');
    }
    function incoming() { return request.resource.data; }
    function existing() { return resource.data; }
    function isOwner(uid) {
      return request.auth != null && uid != 'local' && request.auth.uid == uid
        && isValidId(uid) && request.auth.token.email_verified == true
        && request.auth.token.firebase.sign_in_provider == 'google.com';
    }
    function validRow(data, uid, id) {
      return isValidId(id) && data.id == id && data.ownerUid == uid
        && isValidId(data.updatedByDevice) && data.version is int && data.version >= 1
        && data.updatedAt is int && data.updatedAt >= 0 && data.deleted is bool
        && data.serverCreatedAt is timestamp && data.serverUpdatedAt == request.time;
    }
    function nonblank(value, limit) {
      return value is string && value.trim().size() > 0 && value.size() <= limit;
    }
    function isValidAssetRecord(data, uid, id) {
      return validRow(data, uid, id)
        && data.keys().hasOnly(['id','ownerUid','tag','serialNumber','model','manufacturer',
          'category','status','location','purchaseDate','purchaseCost','residualValue',
          'lifespanMonths','warrantyExpires','maintenanceHistory','custodyHistory','version',
          'updatedAt','updatedByDevice','deleted','deletedAt','serverCreatedAt','serverUpdatedAt',
          'archived','archivedAt'])
        && nonblank(data.tag, 80) && nonblank(data.model, 160) && nonblank(data.manufacturer, 120)
        // Archiving is reversible: an archived record carries archivedAt == updatedAt and no edits
        // happen while archived; a restored record clears archivedAt to 0.
        && (!('archived' in data) || data.archived is bool)
        && (data.get('archived', false) == true
          ? (data.archivedAt is int && data.archivedAt == data.updatedAt)
          : (!('archivedAt' in data) || data.archivedAt == 0))
        && data.serialNumber is string && data.serialNumber.size() <= 128
        && data.location is string && data.location.size() <= 200
        && data.category in ['laptop','desktop','server','network','monitor','mobile','peripheral','other']
        && data.status in ['available','maintenance','reserved','retired','missing']
        && data.maintenanceHistory == [] && data.custodyHistory == []
        && data.purchaseDate is string && data.purchaseDate.size() <= 32
        && data.purchaseCost is number && data.purchaseCost >= 0
        && data.residualValue is number && data.residualValue >= 0
        && data.lifespanMonths is int && data.lifespanMonths >= 1 && data.lifespanMonths <= 600
        && data.warrantyExpires is string && data.warrantyExpires.size() <= 32;
    }
    function isValidLicenseRecord(data, uid, id) {
      return validRow(data, uid, id)
        && data.keys().hasOnly(['id','ownerUid','name','vendor','category','totalSeats','usedSeats',
          'annualCost','renewalDate','licenseKey','assignedUsers','version','updatedAt',
          'updatedByDevice','deleted','deletedAt','serverCreatedAt','serverUpdatedAt'])
        && nonblank(data.name, 160) && data.vendor is string && data.vendor.size() <= 160
        && data.category in ['Productivity','Security','DevOps','Design','Infrastructure']
        && data.totalSeats >= 0 && data.usedSeats >= 0
        && data.annualCost is number && data.annualCost >= 0
        && data.renewalDate is string && data.renewalDate.size() <= 32
        && data.assignedUsers == [];
    }
    match /trackoraV2/{userId} {
      function tagKey(tag) {
        return hashing.sha256(tag.trim().lower()).toHexString().lower();
      }
      function claimPath(uid, tag) {
        return /databases/$(database)/documents/trackoraV2/$(uid)/tagClaims/$(tagKey(tag));
      }
      function claimed(uid, id, tag) {
        return tag.trim().size() > 0 && tag == tag.trim()
          && getAfter(claimPath(uid, tag)).data.assetId == id;
      }
      function bound(uid, id, key) {
        let asset = getAfter(/databases/$(database)/documents/trackoraV2/$(uid)/assets/$(id)).data;
        return asset.ownerUid == uid && asset.id == id && !asset.deleted && tagKey(asset.tag) == key;
      }
      match /tagClaims/{key} {
        allow get: if isOwner(userId);
        allow create: if isOwner(userId) && incoming().keys().hasOnly(['assetId'])
          && isValidId(incoming().assetId) && bound(userId, incoming().assetId, key);
        allow delete: if isOwner(userId) && !bound(userId, existing().assetId, key);
        allow update, list: if false;
      }
      match /assets/{assetId} {
        function validWrite(data) {
          return isOwner(userId) && isValidAssetRecord(data, userId, assetId)
            && data.deleted == false && !('deletedAt' in data)
            && data.version is int && data.version <= 9007199254740991
            && data.updatedAt is int && data.updatedAt <= 9007199254740991
            && data.serverUpdatedAt == request.time && claimed(userId, assetId, data.tag);
        }
        function validEdit(old, data) {
          return old.ownerUid == userId && old.id == assetId && old.deleted == false
            // A clean Room restore advances only when both version and time increase.
            && data.version == old.version + 1 && data.updatedAt > old.updatedAt
            // Status moves only between non-custody states; handovers travel as custody records.
            && data.diff(old).affectedKeys().hasOnly(['tag', 'serialNumber', 'manufacturer',
                'model', 'location', 'category', 'status', 'version', 'updatedAt', 'updatedByDevice', 'serverUpdatedAt',
                'archived', 'archivedAt'])
            && old.status != 'in_use'
            // An archived record only changes by being restored, with nothing else edited.
            && (old.get('archived', false) == false
              || (data.get('archived', false) == false
                && data.diff(old).affectedKeys().hasOnly(['archived', 'archivedAt', 'version', 'updatedAt',
                  'updatedByDevice', 'serverUpdatedAt'])))
            && (tagKey(old.tag) == tagKey(data.tag)
              || (get(claimPath(userId, old.tag)).data.assetId == assetId
                && !existsAfter(claimPath(userId, old.tag))));
        }
        // A deletion retains the record and its history. Only its own tag can be released.
        function validRemoval(old, data) {
          return isOwner(userId) && old.ownerUid == userId && old.id == assetId
            && !old.deleted && old.status == 'available' && old.custodyHistory.size() == 0
            && data.deleted == true && data.version is int && data.version == old.version + 1
            && data.version <= 9007199254740991 && data.updatedAt is int
            && data.updatedAt > old.updatedAt && data.updatedAt <= 9007199254740991
            && data.deletedAt is int && data.deletedAt == data.updatedAt
            && data.serverUpdatedAt == request.time
            && data.diff(old).affectedKeys().hasOnly(['deleted','deletedAt','updatedAt',
                'updatedByDevice','serverUpdatedAt','version'])
            && get(claimPath(userId, old.tag)).data.assetId == assetId
            && !existsAfter(claimPath(userId, old.tag))
            && isValidAssetRecord(data, userId, assetId);
        }
        allow get: if isOwner(userId) && isValidId(assetId);
        allow list: if isOwner(userId) && resource.data.ownerUid == request.auth.uid;
        allow create: if validWrite(incoming()) && incoming().version == 1
          && incoming().custodyHistory.size() == 0
          && incoming().serverCreatedAt == request.time;
        allow update: if incoming().deleted == true
          ? validRemoval(existing(), incoming())
          : validEdit(existing(), incoming()) && validWrite(incoming());
        allow delete: if false;
      }

      // Feature records (repairs, licenses' seats, reservations, loans, stock, purchase details,
      // specifications, ...). One document per local row, keyed by table and a hash of its key.
      // Rows are opaque JSON; a removal is a tombstone and documents are never deleted.
      match /records/{recordId} {
        function validRecord(data) {
          return isOwner(userId) && isValidId(recordId)
            && data.keys().hasOnly(['id','ownerUid','table','json','deleted','updatedAt','updatedByDevice','serverUpdatedAt'])
            && data.keys().hasAll(['id','ownerUid','table','json','deleted','updatedAt','updatedByDevice','serverUpdatedAt'])
            && data.id == recordId && data.ownerUid == userId
            && data.table in ['repair_tickets','repair_events','software_licenses','license_seats',
              'asset_reservations','custody_loans','consumables','stock_movements','asset_financials',
              'asset_specs','locations','asset_transfer_events','people','custody_events',
              'active_custody','company_branding']
            && recordId.matches(data.table + '-[a-f0-9]{64}')
            && data.json is string && data.json.size() <= 262144
            && data.deleted is bool && (data.deleted == false || data.json == '')
            && (data.deleted == true || data.json.size() > 1)
            && data.updatedAt is int && data.updatedAt >= 0 && data.updatedAt <= 9007199254740991
            && isValidId(data.updatedByDevice)
            && data.serverUpdatedAt == request.time;
        }
        allow get: if isOwner(userId) && isValidId(recordId);
        allow list: if isOwner(userId) && resource.data.ownerUid == request.auth.uid;
        allow create: if validRecord(incoming());
        allow update: if validRecord(incoming()) && existing().ownerUid == userId
          && existing().table == incoming().table;
        allow delete: if false;
      }

      match /licenses/{licenseId} {
        function validLicense(data) {
          return isOwner(userId) && isValidLicenseRecord(data, userId, licenseId)
            && data.version is int && data.version <= 9007199254740991
            && data.updatedAt is int && data.updatedAt <= 9007199254740991
            && data.usedSeats is int && data.totalSeats is int && data.usedSeats <= data.totalSeats
            && data.serverUpdatedAt == request.time && data.licenseKey == '';
        }
        function validChange(old, data) {
          return old.ownerUid == userId && old.id == licenseId && old.deleted == false
            && data.version == old.version + 1 && data.updatedAt >= old.updatedAt
            && data.serverCreatedAt == old.serverCreatedAt
            && ((!data.deleted && !('deletedAt' in data))
              || (data.deleted && data.deletedAt is int && data.deletedAt == data.updatedAt
                && data.diff(old).affectedKeys().hasOnly(['deleted','deletedAt','updatedAt',
                    'updatedByDevice','serverUpdatedAt','version'])));
        }
        allow get: if isOwner(userId) && isValidId(licenseId);
        allow list: if isOwner(userId) && resource.data.ownerUid == request.auth.uid;
        allow create: if validLicense(incoming()) && incoming().version == 1
          && incoming().serverCreatedAt == request.time
          && !incoming().deleted && !('deletedAt' in incoming());
        allow update: if validLicense(incoming()) && validChange(existing(), incoming());
        allow delete: if false;
      }
    }
  }
}`;
