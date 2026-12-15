// Included only in the pinned v43 emulator build before React reads guest storage.
import { saveLocalUnownedWorkspace, loadLocalUnownedWorkspace, normalizeAssetForSync } from './services/syncEngine';
if (location.origin !== 'https://localhost' || localStorage.getItem('trackora_local_assets_v1') !== null) {
    throw new Error('Expected fresh emulator storage');
}
const fixture43 = [
    {id:'previous43',tag:'TR-043',serialNumber:'000043',location:'Lab'},
    {id:'previous43b',tag:'جهاز-٤٣',serialNumber:'000044',location:'مختبر'}
].map(item => normalizeAssetForSync({
    ...item, category:'desktop', status:'available', manufacturer:'Test', model:'Desktop',
    purchaseDate:'2026-01-01', lifespanMonths:36, purchaseCost:0, residualValue:0,
    warrantyExpires:'', maintenanceHistory:[], custodyHistory:[], version:1, deleted:false,
    updatedAt:1789000000000, updatedByDevice:'upgrade43'
} as any,'upgrade43'));
if (!saveLocalUnownedWorkspace(fixture43,[]) || loadLocalUnownedWorkspace('upgrade43').assets.length !== 2) {
    throw new Error('Legacy save failed');
}
const marker43 = document.createElement('div');
marker43.textContent = 'TRACKORA43READY';
marker43.setAttribute('style','position:fixed;top:60px;left:30px;z-index:2147483647;background:white;color:black');
document.body.appendChild(marker43);
