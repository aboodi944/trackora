import { useBackLayer, confirmDiscard } from '../utils/nativeAndroid';
import { scheduled, overlap, canReserve, validLoanDay, localDay, activeLoan, LoanHistory, useLocalDay, type OpenLoan } from './SignatureModal';
import React, { useState, useMemo } from 'react';
import {
  CalendarDays,
  Wrench,
  KeyRound,
  Sparkles,
  Cloud,
  Download,
  Languages,
  ChevronRight,
  ChevronDown,
  Check,
  ArrowLeft,
  Palette,
  Trash2,
  UserCheck,
  Coins,
  Search,
  X,
  AlertCircle,
  Users,
  MapPin,
  Package,
  Bell,
  Upload,
} from 'lucide-react';
import { User } from 'firebase/auth';
import { PricingTier, SoftwareLicense, SyncStatusInfo, ITAsset, Reservation, ReservationAction, CustodyRecord } from '../types/asset';
import { pendingRepair, repairEligible, repairStatus } from './AssetDetailModal';
import { formatCurrency } from '../utils/assetCalculations';
import { LicensesView } from './LicensesView';
import { PeopleView } from './PeopleView';
import { useLanguage } from '../i18n/LanguageContext';
import { LANGUAGES } from '../i18n/translations';
import { isNativeAndroid, triggerNativeHaptic } from '../utils/nativeAndroid';
import { ISO_CURRENCIES, CurrencyInfo } from '../utils/currency';


type Intake = { rows:Partial<ITAsset>[]; errors:string[]; currency:string };
function parseInventoryCSV(text:string):string[][] {
  const rows:string[][]=[]; let row:string[]=[], value='', quoted=false;
  for(let i=0;i<text.length;i++) {
    const c=text[i];
    if(c==='"') {
      if(quoted && text[i+1]==='"'){value+='"';i++;}
      else if(quoted || !value) quoted=!quoted;
      else throw Error('Invalid quotation marks');
    } else if(!quoted && c===','){row.push(value);value='';}
    else if(!quoted && (c==='\n'||c==='\r')) {
      if(c==='\r' && text[i+1]==='\n')i++;
      rows.push([...row,value]);row=[];value='';
    } else value+=c;
    if(rows.length>2001 || row.length>100)throw Error('Use up to 2,000 rows and 100 columns');
  }
  if(quoted)throw Error('Unclosed CSV field');
  if(value || row.length)rows.push([...row,value]);return rows;
}
function reviewInventory(data:string[][],existing:ITAsset[],currency:string):Intake {
  const headers=(data[0]||[]).map(s=>s.trim().toLowerCase());
  if(data.length>2001||headers.length>100)throw Error('Use up to 2,000 rows and 100 columns');
  for(const h of headers){const m=h.match(/^(?:cost|purchase cost|residual value)\s*\(([a-z]{3})\)$/);if(m && m[1].toUpperCase()!==currency)throw Error('Currency mismatch · '+currency);}
  const keys=headers.map(h=>h.replace(/\s*\([a-z]{3}\)$/,'').replace(/[ _.-]/g,''));
  const index=(...names:string[])=>{const cols=keys.map((h,i)=>names.includes(h)?i:-1).filter(i=>i>=0);if(cols.length>1)throw Error('Duplicate column · '+names[0]);return cols[0]??-1;};
  const fields={tag:index('assettag','tag','barcode','assetbarcodetag'),serialNumber:index('serialnumber','serial','sn','serialno'),manufacturer:index('manufacturer','brand','make'),model:index('model','modelname'),category:index('category','type'),status:index('status'),location:index('location','room'),department:index('department','dept'),assignedUser:index('assigneduser','assignedto'),notes:index('notes'),purchaseDate:index('purchasedate'),warrantyExpires:index('warrantyexpires','warrantyexpiry'),purchaseCost:index('cost','purchasecost','purchaseprice'),residualValue:index('residualvalue','salvagevalue'),lifespanMonths:index('lifespan','lifespanmonths')};
  for(const k of ['tag','serialNumber','manufacturer','model','category'] as const)if(fields[k]<0)throw Error('Missing column · '+k);
  const used=new Set(existing.filter(a=>!a.deleted).flatMap(a=>[a.tag,a.serialNumber]).map(s=>s.trim().toUpperCase()).filter(Boolean));
  const rows:Partial<ITAsset>[]=[],errors:string[]=[];
  data.slice(1).forEach((r,i)=>{
    if(!r.some(x=>x?.trim()))return;
    try {
      if(r.length>headers.length)throw Error('Extra columns');
      const field=(k:keyof typeof fields,max:number,required=false)=>{const v=(r[fields[k]]||'').trim();if((required&&!v)||v.length>max||v.includes('\u0000'))throw Error(k);return v;};
      const tag=field('tag',80,true),serialNumber=field('serialNumber',128,true),category=field('category',48,true);
      if(category.toLowerCase()==='all')throw Error('Reserved category');
      if(used.has(tag.toUpperCase())||used.has(serialNumber.toUpperCase()))throw Error('Duplicate tag or serial · '+tag);
      const status=(field('status',40)||'available').toLowerCase().replace(/\s+/g,'_') as ITAsset['status'];
      if(!['available','in_use','reserved','retired','maintenance','missing'].includes(status))throw Error('Status');
      const date=(k:'purchaseDate'|'warrantyExpires')=>{const v=field(k,10);if(v&&(!/^\d{4}-\d\d-\d\d$/.test(v)||!Number.isFinite(Date.parse(v))||new Date(v).toISOString().slice(0,10)!==v))throw Error(k+' · YYYY-MM-DD');return v;};
      const num=(k:'purchaseCost'|'residualValue'|'lifespanMonths',fallback=0)=>{const v=field(k,18);if(!v)return fallback;if(!/^\d+(\.\d+)?$/.test(v)||Number(v)>Number.MAX_SAFE_INTEGER)throw Error(k);return Number(v);};
      const purchaseCost=num('purchaseCost'),residualValue=num('residualValue'),lifespanMonths=num('lifespanMonths',36);
      if(residualValue>purchaseCost||!Number.isInteger(lifespanMonths)||lifespanMonths<1||lifespanMonths>600)throw Error('Value or lifespan');
      rows.push({tag,serialNumber,category:['laptop','desktop','server','network','monitor','mobile','peripheral'].includes(category.toLowerCase())?category.toLowerCase():category,status,manufacturer:field('manufacturer',120,true),model:field('model',160,true),location:field('location',200),department:field('department',80)||undefined,assignedUser:field('assignedUser',160)||undefined,notes:field('notes',4000)||undefined,purchaseDate:date('purchaseDate')||new Date().toISOString().slice(0,10),warrantyExpires:date('warrantyExpires'),purchaseCost,residualValue,lifespanMonths});
      used.add(tag.toUpperCase());used.add(serialNumber.toUpperCase());
    } catch(err){errors.push('#'+(i+2)+' · '+(err instanceof Error?err.message:'Invalid row'));}
  });
  if(!rows.length && !errors.length)throw Error('No asset rows');
  return {rows,errors,currency};
}
async function readInventory(file:File):Promise<string[][]>{
  if(file.size>5*1024*1024)throw Error('Maximum file size 5 MB');
  if(/\.csv$/i.test(file.name))return parseInventoryCSV((await file.text()).replace(/^\uFEFF/,''));
  if(!/\.xlsx$/i.test(file.name))throw Error('Choose XLSX or CSV');
  const ExcelJS=(await import('exceljs')).default;
  const workbook=new ExcelJS.Workbook();await workbook.xlsx.load(await file.arrayBuffer());
  const sheet=workbook.getWorksheet('Assets')||workbook.worksheets[0];
  if(!sheet||sheet.rowCount>2001||sheet.columnCount>100)throw Error('Use up to 2,000 rows and 100 columns');
  const data:string[][]=[];
  for(let i=1;i<=sheet.rowCount;i++){
    const row=sheet.getRow(i), values:string[]=[];
    for(let j=1;j<=row.cellCount;j++){
      const c=row.getCell(j),v=c.value;
      if(v instanceof Date)values.push(v.toISOString().slice(0,10));
      else if(v!==null && typeof v==='object')throw Error('Use plain values in '+c.address);
      else if(typeof v==='number' && /^0{2,}$/.test(c.numFmt||''))values.push(String(v).padStart(Math.min(128,c.numFmt.length),'0'));
      else values.push(String(v??''));
    }
    data.push(values);
  }
  return data;
}

type TransferEntry = { tag: string; from: string; to: string; at: string };

function LocationsPanel({ inventory, onMove, onBack, isRtl, accountId }: {
  accountId: string | null;
  inventory: ITAsset[];
  onMove: (id: string, expectedLocation: string, destination: string) => void;
  onBack: () => void;
  isRtl: boolean;
}) {
  const label = (english: string, arabic: string) => isRtl ? arabic : english;
  const [selected, setSelected] = useState('');
  const [branch, setBranch] = useState('');
  const [floor, setFloor] = useState('');
  const [room, setRoom] = useState('');
  const [notice, setNotice] = useState('');
  const historyKey = 'trackora.location-transfers.v1.' + (accountId ? 'account.' + accountId : 'guest');
  const [history, setHistory] = useState<TransferEntry[]>(() => {
    try {
      const value = JSON.parse(localStorage.getItem(historyKey) || '[]');
      return Array.isArray(value) ? value.filter(entry => entry && ['tag', 'from', 'to', 'at'].every(key => typeof entry[key] === 'string')) : [];
    } catch { return []; }
  });
  const [query, setQuery] = useState('');
  const [review, setReview] = useState<{ id: string; from: string; to: string } | null>(null);
  useBackLayer(Boolean(selected), 30, () => review ? setReview(null) : setSelected(''));
  const groups = useMemo(() => {
    const byLocation = new Map<string, ITAsset[]>();
    for (const asset of inventory) {
      if (asset.deleted) continue;
      const key = asset.location || '';
      const group = byLocation.get(key);
      if (group) group.push(asset);
      else byLocation.set(key, [asset]);
    }
    return [...byLocation].sort(([a], [b]) => a.localeCompare(b));
  }, [inventory]);
  const active = inventory.find(asset => asset.id === selected && !asset.deleted);
  const fields = [branch.trim(), floor.trim(), room.trim()];
  const target = fields.join(' / ');
  const valid = fields.every(field => field && !field.includes('/')) && target.length <= 200;
  const search = query.trim().toLowerCase();
  const unassigned = label('Unassigned', 'بلا موقع');
  const choosing = Boolean(active);
  function confirmMove() {
    if (!review) return;
    try {
      onMove(review.id, review.from, review.to);
      setReview(null);
      setSelected('');
      const entry: TransferEntry = { tag: active?.tag || review.id, from: review.from, to: review.to, at: new Date().toISOString() };
      const next = [entry, ...history];
      setHistory(next);
      try {
        localStorage.setItem(historyKey, JSON.stringify(next));
        setNotice(label('Transfer saved.', 'تم حفظ النقل.'));
      } catch {
        setNotice(label('Transfer saved. This device could not save its history entry.', 'تم حفظ النقل، وتعذر حفظه في سجل هذا الجهاز.'));
      }
    } catch (error) {
      setReview(null);
      setNotice(error instanceof Error ? error.message : label('Transfer failed.', 'تعذر النقل.'));
    }
  }
  return <section className="flex-1 overflow-y-auto p-4" dir={isRtl ? 'rtl' : 'ltr'}>
    <div className="mx-auto max-w-4xl space-y-4">
      <button type="button" onClick={onBack} className="trackora-btn-tonal min-h-12 rounded-full px-4">{label('Back', 'رجوع')}</button>
      <h1 className="text-2xl font-bold">{label('Locations', 'المواقع')}</h1>
      <label className="block">{label('Search locations or equipment', 'ابحث عن موقع أو جهاز')}
        <input className="trackora-field mt-2 block min-h-12 w-full rounded-xl px-3" value={query} onChange={event => setQuery(event.target.value)} />
      </label>
      <p role="status">{notice}</p>
      {active && <section className="trackora-card space-y-3 rounded-3xl p-4" aria-label={label('Transfer equipment', 'نقل الأجهزة')}>
        <h2 className="font-semibold">{active.tag} · {active.manufacturer} {active.model}</h2>
        <p>{label('Current location', 'الموقع الحالي')} · {active.location || unassigned}</p>
        <div className="grid gap-2 md:grid-cols-3">
          {([[label('Branch', 'الفرع'), branch, setBranch], [label('Floor', 'الطابق'), floor, setFloor], [label('Room', 'الغرفة'), room, setRoom]] as const).map(([name, value, update]) => <label key={name}>{name}<input className="trackora-field mt-1 block min-h-12 w-full rounded-xl px-3" maxLength={64} value={value} onChange={event => { update(event.target.value); setReview(null); }} /></label>)}
        </div>
        {!review && <button type="button" className="trackora-btn-primary min-h-12 rounded-full px-4 disabled:opacity-50" disabled={!valid || target === active.location} onClick={() => setReview({ id: active.id, from: active.location || '', to: target })}>{label('Review transfer', 'مراجعة النقل')}</button>}
        {review && <div className="space-y-2 border-t pt-3">
          <p>{label('From', 'من')} · {review.from || unassigned}</p><p>{label('To', 'إلى')} · {review.to}</p>
          <button type="button" className="trackora-btn-primary min-h-12 rounded-full px-4" onClick={confirmMove}>{label('Confirm transfer', 'تأكيد النقل')}</button>
        </div>}
        <button type="button" className="min-h-12 px-4" onClick={() => { setSelected(''); setReview(null); }}>{label('Cancel', 'إلغاء')}</button>
      </section>}
      <details className="trackora-card rounded-2xl p-4">
        <summary className="cursor-pointer font-semibold">{label('Transfer history on this device', 'سجل النقل على هذا الجهاز')} · {history.length}</summary>
        {history.length ? <ol className="mt-2 space-y-2">{history.map((entry, index) => <li key={entry.at + ':' + index} className="border-t py-2 text-sm">
          <p className="font-semibold">{entry.tag} · <time dateTime={entry.at}>{new Date(entry.at).toLocaleString(isRtl ? 'ar' : 'en')}</time></p>
          <p>{label('From', 'من')} · {entry.from || unassigned}</p><p>{label('To', 'إلى')} · {entry.to}</p>
        </li>)}</ol> : <p className="mt-2">{label('No transfers recorded here yet.', 'لم تُسجل أي عمليات نقل هنا بعد.')}</p>}
      </details>
      {!groups.length && <p>{label('Add an asset to start organizing equipment by location.', 'أضف جهازاً للبدء بتنظيم الأجهزة حسب الموقع.')}</p>}
      {groups.map(([location, assets]) => {
        const matches = assets.filter(asset => [location, asset.tag, asset.serialNumber, asset.model, asset.manufacturer].some(value => (value || '').toLowerCase().includes(search)));
        if (!matches.length) return null;
        return <details className="trackora-card rounded-2xl p-4" key={location} open={Boolean(search) || undefined}>
          <summary className="cursor-pointer font-semibold">{location || unassigned} · {matches.length}</summary>
          <ul className="mt-3 space-y-2">{matches.map(asset => <li key={asset.id} className="flex items-center justify-between gap-3 border-t py-2">
            <span>{asset.tag} · {asset.manufacturer} {asset.model}</span>
            <button type="button" className="trackora-btn-tonal min-h-12 shrink-0 rounded-full px-4" disabled={choosing} onClick={() => { setSelected(asset.id); setBranch(''); setFloor(''); setRoom(''); setNotice(''); }}>{label('Transfer', 'نقل')}</button>
          </li>)}</ul>
        </details>;
      })}
    </div>
  </section>;
}

type DueItem = { id: string; name: string; date: string; kind: 'warranty' | 'license' | 'pickup'; days: number };

function getDateReminders(assets: ITAsset[], licenses: SoftwareLicense[], today: Date): DueItem[] {
  const day = 86_400_000;
  const start = Date.UTC(today.getFullYear(), today.getMonth(), today.getDate());
  const candidates = [
    ...assets.filter(a=>!a.deleted && !a.conflictCopyOf).flatMap(a=>scheduled(a,localDay(today)).map(r=>({id:a.id+':'+r.id,name:a.tag+' · '+r.recipient,date:r.pickup,kind:'pickup' as const}))),
    ...assets.filter(asset => !asset.deleted && asset.status !== 'retired').map(asset => ({ id: asset.id, name: [asset.tag, asset.manufacturer, asset.model].filter(Boolean).join(' · '), date: asset.warrantyExpires, kind: 'warranty' as const })),
    ...licenses.filter(license => !license.deleted).map(license => ({ id: license.id, name: license.name, date: license.renewalDate, kind: 'license' as const })),
  ];
  const reminders: DueItem[] = [];
  for (const item of candidates) {
    if (!item.date || !/^\d{4}-\d{2}-\d{2}$/.test(item.date)) continue;
    const timestamp = Date.parse(item.date + 'T00:00:00Z');
    if (!Number.isFinite(timestamp) || new Date(timestamp).toISOString().slice(0, 10) !== item.date) continue;
    reminders.push({ ...item, days: (timestamp - start) / day });
  }
  return reminders.sort((a, b) => a.days - b.days || a.name.localeCompare(b.name));
}

function RemindersPanel({ inventory, licenses, onBack, isRtl }: {
  inventory: ITAsset[];
  licenses: SoftwareLicense[];
  onBack: () => void;
  isRtl: boolean;
}) {
  const [windowDays, setWindowDays] = useState(30);
  const [overdue, setOverdue] = useState(false);
  const label = (english: string, arabic: string) => isRtl ? arabic : english;
  const all = getDateReminders(inventory, licenses, new Date());
  const visible = all.filter(item => overdue ? item.days < 0 : item.days >= 0 && item.days <= windowDays);
  return <section className="flex-1 overflow-y-auto p-4" dir={isRtl ? 'rtl' : 'ltr'}>
    <div className="mx-auto max-w-4xl space-y-4">
      <button type="button" onClick={onBack} className="trackora-btn-tonal min-h-12 rounded-full px-4">{label('Back', 'رجوع')}</button>
      <h1 className="text-2xl font-bold">{label('Reminders', 'التذكيرات')}</h1>
      <p>{label('Pickups, warranties and license renewals.', 'الاستلام والضمانات وتجديد التراخيص.')}</p>
      <div className="flex flex-wrap gap-2">
        {[7, 30, 90].map(days => <button type="button" key={days} aria-pressed={!overdue && windowDays === days} className="trackora-option-btn min-h-12 rounded-full px-4" onClick={() => { setWindowDays(days); setOverdue(false); }}>{days} {label('days', 'أيام')}</button>)}
        <button type="button" aria-pressed={overdue} className="trackora-option-btn min-h-12 rounded-full px-4" onClick={() => setOverdue(true)}>{label('Past due', 'تجاوز الموعد')}</button>
      </div>
      {!visible.length && <p role="status">{label('No items in this date range.', 'لا توجد عناصر في هذه الفترة.')}</p>}
      <ul className="space-y-2">{visible.map(item => <li key={item.kind + ':' + item.id} className="trackora-card flex flex-wrap items-center justify-between gap-2 rounded-2xl p-4">
        <div><p className="font-semibold">{item.name}</p><p className="text-sm">{item.kind === 'pickup' ? label('Reservation pickup','استلام الحجز') : item.kind === 'warranty' ? label('Warranty expiry', 'انتهاء الضمان') : label('License renewal', 'تجديد الترخيص')}</p></div>
        <div className="text-end"><time dateTime={item.date} dir="ltr">{item.date}</time><p className="text-sm">{item.days === 0 ? label('Today', 'اليوم') : item.days < 0 ? label(Math.abs(item.days) + ' days past due', 'تجاوز الموعد بـ ' + Math.abs(item.days) + ' أيام') : label('Due in ' + item.days + ' days', 'متبقٍ ' + item.days + ' أيام')}</p></div>
      </li>)}</ul>
    </div>
  </section>;
}

type ReservationProps = {
  inventory: ITAsset[];
  syncStatus: SyncStatusInfo;
  onReserve: (original: ITAsset, action: ReservationAction) => void;
  onPickup: (asset: ITAsset, booking: Reservation) => void;
  onBack: () => void;
};

function Reservations({inventory, syncStatus, onReserve, onPickup, onBack}: ReservationProps) {
  const {isRtl, t} = useLanguage();
  const l = (en:string, ar:string) => isRtl ? ar : en;
  const today = useLocalDay();
  const [page,setPage] = useState<'agenda'|'past'|'devices'|'editor'|'cancel'>('agenda');
  const [original,setOriginal] = useState<ITAsset>();
  const [editing,setEditing] = useState<Reservation>();
  const [recipient,setRecipient] = useState('');
  const [kind,setKind] = useState<Reservation['kind']>('employee');
  const [pickup,setPickup] = useState('');
  const [due,setDue] = useState('');
  const [month,setMonth] = useState(today.slice(0,7));
  const [query,setQuery] = useState('');
  const [message,setMessage] = useState('');
  const [error,setError] = useState('');
  const [limit,setLimit] = useState(40);
  const root = React.useRef<HTMLElement>(null);
  const go = (p:typeof page) => { setPage(p); setMessage(''); setError(''); setQuery(''); setLimit(40); root.current?.scrollTo(0,0); };
  const back = () => {
    if (page==='editor' && (recipient!==(editing?.recipient||'') || pickup!==(editing?.pickup||'') || due!==(editing?.due||'')) && !confirmDiscard(isRtl)) return;
    if (page==='agenda'||page==='past') onBack();
    else go(page==='editor'&&!editing?'devices':'agenda');
  };
  useBackLayer(true, 30, back);
  const devices = inventory.filter(a=>!a.deleted && !a.conflictCopyOf);
  const rows = devices.flatMap(a=>(a.reservations||[]).filter(r=>r && typeof r.pickup==='string' && typeof r.due==='string' && typeof r.recipient==='string').map(r=>({a,r})));
  const pending = (r:Reservation) => r.state==='booked' && r.due>=today;
  const planned = rows.filter(({r})=>pending(r));
  const ready = planned.filter(({r})=>r.pickup<=today).length;
  const title = (a:ITAsset) => [a.tag,a.manufacturer,a.model].filter(Boolean).join(' · ');
  const matches = (a:ITAsset,name='') => [title(a),a.serialNumber,a.location,name].join(' ').toLowerCase().includes(query.trim().toLowerCase());
  const results = rows.filter(({a,r})=>pending(r)===(page==='agenda') && matches(a,r.recipient)).sort((x,y)=>(page==='past'?-1:1)*x.r.pickup.localeCompare(y.r.pickup));
  const options = devices.filter(a=>canReserve(a) && matches(a));
  const open = (a:ITAsset,r?:Reservation,cancel=false) => {
    setOriginal(a);setEditing(r);setRecipient(r?.recipient||'');setKind(r?.kind||'employee');
    setPickup(r?.pickup||'');setDue(r?.due||'');setMonth((r?.pickup||today).slice(0,7));go(cancel?'cancel':'editor');
  };
  const save = () => {
    if (!original) return;
    try {
      onReserve(original, editing ? page==='cancel' ? {action:'cancel',id:editing.id} : {action:'reschedule',id:editing.id,pickup,due} : {action:'create',kind,recipient,pickup,due});
      go('agenda');setMessage(page==='cancel'?l('Reservation cancelled.','تم إلغاء الحجز.'):l('Reservation saved on this device.','تم حفظ الحجز على هذا الجهاز.'));
    } catch (e) {setError(e instanceof Error ? e.message : l('Could not save.','تعذّر الحفظ.'));}
  };
  const primary='trackora-btn-primary min-h-12 px-5 rounded-full text-sm font-semibold';
  const tonal='trackora-btn-tonal min-h-12 px-4 rounded-full text-sm font-semibold';
  const pill='trackora-option-btn rounded-full px-4 min-h-12 text-sm font-medium';
  const field='trackora-field mt-1 w-full min-w-0 rounded-2xl px-3 min-h-12 block';
  const button='trackora-btn-surface rounded-full min-h-12 px-4 text-sm font-medium';
  const list=page==='agenda'||page==='past';
  const conflict=original && pickup && due && overlap(original,pickup,due,editing?.id);
  const monthStart=new Date(month+'-01T12:00:00');
  const shift=(amount:number)=>{const d=new Date(monthStart);d.setMonth(d.getMonth()+amount);if (d.getFullYear()<=9999) setMonth(localDay(d).slice(0,7));};
  const days=new Date(monthStart.getFullYear(),monthStart.getMonth()+1,0).getDate();
  const syncNote = syncStatus.phase==='signed_out' ? l('Stored on this device. Sign in to sync.','محفوظ على الجهاز. سجّل الدخول للمزامنة.') :
    syncStatus.phase==='conflict' || syncStatus.conflictCount>0 ? l('Sync conflict. Review copies before pickup.','تعارض مزامنة. راجع النسخ قبل التسليم.') :
    syncStatus.pendingCount>0 || syncStatus.phase!=='synced' ? l('Check sync before pickup. Other devices may have pending changes.','تحقق من المزامنة قبل التسليم فقد توجد تغييرات معلقة.') : '';
  return <section ref={root} className="flex-1 overflow-y-auto p-4 pb-10" dir={isRtl?'rtl':'ltr'}>
    <div className="mx-auto max-w-2xl space-y-4">
      <div className="flex items-center justify-between flex-wrap gap-2">
        <button className={button+' inline-flex items-center gap-2'} onClick={back}><ArrowLeft aria-hidden="true" className={isRtl?'size-5 rotate-180':'size-5'}/>{t('back')}</button>
        {list && <button className={primary} onClick={()=>go('devices')}>{l('New reservation','حجز جديد')}</button>}
      </div>
      <h1 className="text-2xl font-bold">{list?l('Reservations','الحجوزات'):page==='devices'?l('Select a device','اختر جهازًا'):page==='cancel'?l('Cancel reservation?', 'إلغاء الحجز؟'):editing?l('Reschedule','تعديل الموعد'):l('New reservation','حجز جديد')}</h1>
      {message && <p role="status" className="font-medium">{message}</p>}
      {list && <><div className="trackora-modal-card rounded-3xl p-4 flex gap-3 items-center">
        <CalendarDays aria-hidden="true" className="size-7 text-[var(--m3-primary)] shrink-0"/>
        <div><p className="font-semibold">{l('Pickup window open','ضمن فترة الاستلام')} · {ready}</p><p className="text-sm trackora-modal-muted">{l('Upcoming pickups appear in Reminders.','تظهر مواعيد الاستلام في التذكيرات.')}</p></div></div>
        {syncNote && <p className="text-sm trackora-modal-muted">{syncNote}</p>}
        <div className="flex flex-wrap gap-2"><button className={pill} aria-pressed={page==='agenda'} onClick={()=>go('agenda')}>{l('Upcoming','القادمة')} · {planned.length}</button><button className={pill} aria-pressed={page==='past'} onClick={()=>go('past')}>{l('History','السجل')}</button></div></>}
      {(list||page==='devices') && <label className="trackora-field flex items-center gap-2 rounded-full px-4"><Search aria-hidden="true" className="size-5 shrink-0"/><input type="search" className="bg-transparent min-h-12 min-w-0 flex-1" value={query} onChange={e=>{setQuery(e.target.value);setLimit(40);}} aria-label={l('Search equipment','بحث عن جهاز')} placeholder={list?l('Device or recipient','الجهاز أو المستلم'):l('Tag, model or location','الرقم أو الطراز أو الموقع')} /></label>}
      {page==='devices' && <ul className="space-y-2">{options.slice(0,limit).map(a=><li key={a.id}><button className="trackora-card w-full rounded-3xl p-4 text-start break-words" onClick={()=>open(a)}><bdi className="font-semibold">{title(a)}</bdi><p className="text-sm trackora-modal-muted">{a.location} · {l('Bookings','الحجوزات')} {scheduled(a,today).length}</p></button></li>)}
        {!options.length && <li role="status" className="trackora-card rounded-3xl p-5">{l('No available devices. Check your search or return assigned equipment first.','لا توجد أجهزة متاحة. تحقق من البحث أو استرجع الأجهزة المسلّمة أولًا.')}</li>}</ul>}
      {list && <ul className="space-y-3">{results.slice(0,limit).map(({a,r})=><li key={a.id+':'+r.id} className="trackora-card rounded-3xl p-4 space-y-2 break-words">
        <h2 className="font-bold"><bdi>{title(a)}</bdi></h2><p>{r.kind==='employee'?l('Employee','الموظف'):l('Department','القسم')} · <bdi>{r.recipient}</bdi></p>
        <p className="text-sm font-semibold text-[var(--m3-primary)]"><bdi dir="ltr">{r.pickup} – {r.due}</bdi></p>
        {pending(r)?<div className="flex flex-wrap gap-2 items-center">
          {!canReserve(a)?<p className="text-sm">{l('Device unavailable. Review before pickup.','الجهاز غير متاح. راجعه قبل التسليم.')}</p>:<>
          {r.pickup<=today && <button className={primary} onClick={()=>onPickup(a,r)}>{l('Signed handover','تسليم بتوقيع')}</button>}
          <button className={tonal} onClick={()=>open(a,r)}>{l('Reschedule','تعديل الموعد')}</button></>}
          <button className={button} onClick={()=>open(a,r,true)}>{l('Cancel booking','إلغاء الحجز')}</button></div>:
          <p className="text-sm">{r.state==='issued'?l('Handed over','تم التسليم'):r.state==='cancelled'?l('Cancelled','ملغى'):l('Expired','انتهى')}</p>}
      </li>)}{!results.length && <li role="status" className="trackora-card rounded-3xl p-6 text-center">{query?l('No matches.','لا توجد نتائج.'):page==='past'?l('No past bookings yet.','لا توجد حجوزات سابقة.'):l('No upcoming reservations. Choose New reservation to book a device.','لا توجد حجوزات قادمة. اختر حجزًا جديدًا لحجز جهاز.')}</li>}</ul>}
      {(list?results.length:page==='devices'?options.length:0)>limit && <button className={button} onClick={()=>setLimit(x=>x+40)}>{l('Show more','عرض المزيد')}</button>}
      {original && (page==='editor'||page==='cancel') && <div className="space-y-4">
        <div className="trackora-card p-4 rounded-3xl space-y-3 break-words">
          <h2 className="font-semibold"><bdi>{title(original)}</bdi></h2>
          {editing ? <p><bdi>{recipient}</bdi> · <bdi dir="ltr">{editing.pickup} – {editing.due}</bdi></p> : <>
            <div className="flex flex-wrap gap-2"><button className={pill} aria-pressed={kind==='employee'} onClick={()=>setKind('employee')}>{l('Employee','موظف')}</button><button className={pill} aria-pressed={kind==='department'} onClick={()=>setKind('department')}>{l('Department','قسم')}</button></div>
            <label className="block font-medium text-sm">{kind==='employee'?l('Employee name','اسم الموظف'):l('Department name','اسم القسم')}<input className={field} value={recipient} maxLength={80} onChange={e=>setRecipient(e.target.value)} /></label></>}
        </div>
        {page==='editor' && <>
          <div className="trackora-card p-3 rounded-3xl space-y-2">
            <div className="flex items-center justify-between"><button className={button} disabled={month<=today.slice(0,7)} aria-label={l('Previous month','الشهر السابق')} onClick={()=>shift(-1)}><ArrowLeft className={isRtl?'size-4 rotate-180':'size-4'}/></button>
              <h3 aria-live="polite" className="font-semibold">{monthStart.toLocaleDateString(isRtl?'ar-EG':'en',{month:'long',year:'numeric'})}</h3>
              <button className={button} aria-label={l('Next month','الشهر التالي')} onClick={()=>shift(1)}><ArrowLeft className={isRtl?'size-4':'size-4 rotate-180'}/></button></div>
            <div className="grid grid-cols-7 text-center text-xs gap-y-1">{(isRtl?['أح','إث','ث','أر','خ','ج','س']:['Sun','Mon','Tue','Wed','Thu','Fri','Sat']).map(d=><span key={d} className="trackora-modal-muted">{d}</span>)}
              {Array.from({length:monthStart.getDay()},(_,i)=><span key={'blank'+i}/>)}
              {Array.from({length:days},(_,i)=>{
                const date=month+'-'+String(i+1).padStart(2,'0');
                const busy=!!overlap(original,date,date,editing?.id);
                const marked=!!pickup && date>=pickup && date<=(due||pickup);
                return <button key={date} type="button" disabled={busy||date<today} aria-pressed={marked} aria-label={date+(busy?l(' booked',' محجوز'):'')} className={'min-h-12 rounded-full font-medium '+(busy?'line-through opacity-60':date<today?'opacity-40':marked?'trackora-btn-primary':date===today?'trackora-btn-tonal':'')}
                  onClick={()=>{setError('');if (!pickup || due || date<pickup){setPickup(date);setDue('');}else setDue(date);}}>{i+1}</button>;
              })}
            </div>
            <p className="text-xs trackora-modal-muted">{l('Choose pickup, then return. Crossed-out dates are booked. Both days are included.','اختر الاستلام ثم الإرجاع. التواريخ المشطوبة محجوزة. يشمل الحجز اليومين.')}</p>
          </div>
          <div className="grid gap-3 sm:grid-cols-2 text-sm font-medium">
            <label className="min-w-0">{l('Pickup date','تاريخ الاستلام')}<input type="date" className={field} min={today} value={pickup} onChange={e=>{setPickup(e.target.value);setError('');if(e.target.value>due)setDue('');if(validLoanDay(e.target.value,today))setMonth(e.target.value.slice(0,7));}} /></label>
            <label className="min-w-0">{l('Return date','تاريخ الإرجاع')}<input type="date" className={field} min={pickup||today} value={due} onChange={e=>{setDue(e.target.value);setError('');}} /></label>
          </div>
          {conflict && <p role="alert">{l('Already booked','محجوز مسبقًا')} <bdi dir="ltr">{conflict.pickup} – {conflict.due}</bdi></p>}
        </>}
        {error && <p role="alert" className="font-semibold">{error}</p>}
        <button disabled={page==='editor' && !!conflict} className={primary+' w-full disabled:opacity-50'} onClick={save}>{page==='cancel'?l('Confirm cancellation','تأكيد الإلغاء'):editing?l('Save new dates','حفظ الموعد الجديد'):l('Confirm reservation','تأكيد الحجز')}</button>
      </div>}
    </div>
  </section>;
}

type RepairFilter = 'active' | 'review' | 'resolved' | 'devices';

function RepairQueue({ inventory, currency, onOpen, onBack }: {
  inventory: ITAsset[];
  currency: string;
  onOpen: (asset: ITAsset) => void;
  onBack: () => void;
}) {
  const { isRtl, t } = useLanguage();
  const label = (en: string, ar: string) => isRtl ? ar : en;
  const [filter, setFilter] = useState<RepairFilter>('active');
  const [query, setQuery] = useState('');
  const [limit, setLimit] = useState(40);
  const rows = useMemo(() => {
    const devices = inventory.filter(asset => !asset.deleted);
    const tickets = devices.flatMap(asset => asset.maintenanceHistory.map(ticket => ({asset,ticket})));
    return {
      active: tickets.filter(row => row.ticket.status !== 'resolved').sort((a,b) => a.ticket.date.localeCompare(b.ticket.date)),
      review: devices.filter(asset => asset.status === 'maintenance' && !pendingRepair(asset)).map(asset => ({ asset, ticket: undefined })),
      resolved: tickets.filter(row => row.ticket.status === 'resolved').sort((a,b) => (b.ticket.resolvedDate || b.ticket.date).localeCompare(a.ticket.resolvedDate || a.ticket.date)),
      devices: devices.filter(asset => repairEligible(asset) && !pendingRepair(asset)).map(asset => ({ asset, ticket: undefined })),
    };
  }, [inventory]);
  const options: { value: RepairFilter; text: string }[] = [
    { value:'active', text:label('Active','نشطة') },
    { value:'review', text:label('Needs review','للمراجعة') },
    { value:'resolved', text:label('Resolved','مغلقة') },
  ];
  const select = (value: RepairFilter) => { setFilter(value); setQuery(''); setLimit(40); };
  useBackLayer(filter==='devices', 30, () => select('active'));
  const term = query.toLowerCase().trim();
  const matches = rows[filter].filter(({asset,ticket}) => !term ||
    [asset.tag, asset.serialNumber, asset.manufacturer, asset.model, ticket?.technician, ticket?.issue].join(' ').toLowerCase().includes(term));
  return <section className="flex-1 overflow-y-auto p-4 pb-8" dir={isRtl ? 'rtl' : 'ltr'}>
    <div className="mx-auto max-w-3xl space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <button type="button" className="trackora-btn-surface rounded-full min-h-12 px-4 flex items-center gap-2" onClick={()=>filter==='devices' ? select('active') : onBack()}>
          <ArrowLeft className={isRtl ? 'size-5 rotate-180' : 'size-5'} aria-hidden="true" />{t('back')}
        </button>
        {filter!=='devices' && <button type="button" className="trackora-btn-primary rounded-full min-h-12 px-4 text-sm font-semibold" onClick={()=>select('devices')}>{label('New ticket','تذكرة جديدة')}</button>}
      </div>
      <h1 className="text-2xl font-bold">{filter==='devices' ? label('Select a device','اختر جهازًا') : label('Repair tickets','تذاكر الصيانة')}</h1>
      {filter!=='devices' && <div className="flex flex-wrap gap-2">
        {options.map(({value,text}) => <button key={value} type="button" className="min-h-12 rounded-full px-3 trackora-option-btn text-sm" aria-pressed={value===filter} onClick={()=>select(value)}>{text} · {rows[value].length}</button>)}
      </div>}
      {filter==='review' && <p className="text-sm trackora-modal-muted">{label('Devices under maintenance without an active ticket.','أجهزة قيد الصيانة دون تذكرة نشطة.')}</p>}
      <label className="flex items-center gap-2 trackora-field min-h-12 rounded-3xl px-4">
        <Search className="size-5 shrink-0" aria-hidden="true" />
        <input type="search" className="bg-transparent min-w-0 flex-1 min-h-12 text-sm" aria-label={label('Search repairs','البحث في الصيانة')} placeholder={label('Tag, serial, issue or technician','الرقم أو المشكلة أو الفني')} value={query} onChange={event=>{setQuery(event.target.value);setLimit(40);}} />
      </label>
      {!matches.length && <p role="status" className="trackora-card rounded-3xl p-6 text-center text-sm">{term ? label('No matches.','لا توجد نتائج.') : filter==='devices' ? label('No devices available. Check in assigned equipment first.','لا توجد أجهزة متاحة. استرجع الأجهزة المسلّمة أولًا.') : filter==='active' ? label('No active repairs.','لا توجد تذاكر صيانة نشطة.') : label('No records here yet.','لا توجد سجلات هنا بعد.')}</p>}
      <ul className="space-y-2">{matches.slice(0,limit).map(({asset,ticket})=><li key={asset.id + ':' + (ticket?.id || '')}>
        <button type="button" className="trackora-card w-full text-start flex gap-3 items-center rounded-3xl p-4" onClick={()=>onOpen(asset)}>
          <span className="flex-1 min-w-0 space-y-1 break-words">
            <span className="flex items-center justify-between flex-wrap gap-2 text-sm font-semibold text-[var(--m3-primary)]"><bdi>{asset.tag}</bdi>{ticket && <span>{repairStatus(ticket.status,isRtl)}</span>}</span>
            <span className="block font-semibold">{ticket?.issue || [asset.manufacturer,asset.model].join(' ')}</span>
            {ticket ? <span className="block text-sm trackora-modal-muted">{ticket.technician || label('Unassigned','غير مسندة')} · <bdi>{formatCurrency(ticket.cost,currency)}</bdi> · <bdi>{ticket.resolvedDate || ticket.date}</bdi></span> : <span className="block text-sm trackora-modal-muted"><bdi>{asset.serialNumber}</bdi></span>}
          </span>
          <ChevronRight className={isRtl ? 'size-5 rotate-180 shrink-0' : 'size-5 shrink-0'} aria-hidden="true" />
        </button>
      </li>)}</ul>
      {matches.length>limit && <button type="button" className="trackora-btn-tonal rounded-full px-4 min-h-12" onClick={()=>setLimit(limit+40)}>{label('Show more','عرض المزيد')}</button>}
    </div>
  </section>;
}

function LoansPanel({ inventory, onLoan, onBack, isRtl }: {
  inventory: ITAsset[];
  onLoan: OpenLoan;
  onBack: () => void;
  isRtl: boolean;
}) {
  const { t } = useLanguage();
  const label = (english: string, arabic: string) => isRtl ? arabic : english;
  const [filter, setFilter] = useState<'active' | 'overdue' | 'returned'>('active');
  const todayStr = useLocalDay();
  const loanRecords = useMemo(() => {
    const list: Array<{ asset: ITAsset; custody: CustodyRecord; days: number }> = [];
    const dayMs = 86400000;
    const startMs = Date.parse(todayStr + 'T00:00:00Z');

    for (const asset of inventory) {
      if (asset.deleted) continue;
      for (const c of asset.custodyHistory) {
        if (!c.loanDetails?.isLoan || (!c.loanDetails.returnedAt && activeLoan(asset)?.id !== c.id)) continue;
        const due = c.loanDetails.returnByDate || c.assignedDate;
        const dueMs = Date.parse(due + 'T00:00:00Z');
        const days = Number.isFinite(dueMs) ? Math.round((dueMs - startMs) / dayMs) : 0;
        list.push({ asset, custody: c, days });
      }
    }
    return list.sort((a,b) => a.days - b.days);
  }, [inventory, todayStr]);

  const activeLoans = loanRecords.filter(r => !r.custody.loanDetails?.returnedAt && r.days >= 0);
  const overdueLoans = loanRecords.filter(r => !r.custody.loanDetails?.returnedAt && r.days < 0);
  const returnedLoans = loanRecords.filter(r => Boolean(r.custody.loanDetails?.returnedAt));

  const currentList = filter === 'overdue' ? overdueLoans : filter === 'returned' ? returnedLoans : activeLoans;

  return (
    <div className="flex-1 overflow-y-auto px-4 py-4 pb-6" dir={isRtl ? 'rtl' : 'ltr'}>
      <div className="mx-auto max-w-4xl space-y-4">
        <div className="flex items-center gap-2">
          <button
            type="button"
            onClick={onBack}
            className="min-h-[48px] px-3 -ms-2 rounded-full inline-flex items-center gap-2 text-sm font-semibold text-[var(--m3-primary)] hover:bg-[var(--m3-surface-container)] transition-colors"
          >
            <ArrowLeft className={`w-5 h-5 ${isRtl ? 'rotate-180' : ''}`} aria-hidden="true" />
            <span>{t('back')}</span>
          </button>
        </div>

        <h1 className="text-2xl font-bold text-[var(--m3-on-surface)]">{t('equipmentLoan')}</h1>
        <p className="text-xs text-[var(--m3-on-surface-variant)]">{label('Start a loan from a device handover or People.', 'ابدأ الإعارة من تسليم الجهاز أو من قائمة الموظفين.')}</p>

        <div className="flex gap-2 flex-wrap">
          <button
            type="button"
            aria-pressed={filter === 'active'}
            onClick={() => setFilter('active')}
            className="min-h-12 px-4 rounded-full text-xs font-semibold trackora-option-btn"
          >
            {label('Active Loans', 'الإعارات النشطة')} ({activeLoans.length})
          </button>
          <button
            type="button"
            aria-pressed={filter === 'overdue'}
            onClick={() => setFilter('overdue')}
            className="min-h-12 px-4 rounded-full text-xs font-semibold trackora-option-btn"
          >
            {label('Overdue', 'متأخرة')} ({overdueLoans.length})
          </button>
          <button
            type="button"
            aria-pressed={filter === 'returned'}
            onClick={() => setFilter('returned')}
            className="min-h-12 px-4 rounded-full text-xs font-semibold trackora-option-btn"
          >
            {label('Returned History', 'سجل الإرجاع')} ({returnedLoans.length})
          </button>
        </div>

        {currentList.length === 0 ? (
          <div className="trackora-card rounded-3xl p-8 text-center space-y-2">
            <p className="text-sm font-semibold text-[var(--m3-on-surface)]">{label('No equipment loans found in this view.', 'لا توجد إعارات أجهزة في هذا العرض.')}</p>
          </div>
        ) : (
          <div className="space-y-3">
            {currentList.map(({ asset, custody, days }) => {
              const loan = custody.loanDetails;
              if (!loan) return null;
              
              return (
                <div key={asset.id + ':' + custody.id} className="trackora-card rounded-3xl p-4 space-y-3">
                  <div className="flex flex-wrap items-start justify-between gap-3 break-words">
                    <div>
                      <div className="flex items-center gap-2">
                        <span className="font-mono text-xs font-bold text-[var(--m3-primary)]">{asset.tag}</span>
                        <span className="text-xs text-[var(--m3-on-surface-variant)]">{asset.manufacturer} {asset.model}</span>
                      </div>
                      <div className="text-sm font-semibold text-[var(--m3-on-surface)] mt-1">
                        {custody.assignedTo} ({custody.department})
                      </div>
                      <div className="text-xs text-[var(--m3-on-surface-variant)] mt-0.5">
                        {days < 0 && !loan.returnedAt && <span className="text-[var(--m3-error)]">{label('Overdue','متأخر')}</span>}
                      </div>
                    </div>

                    {!loan.returnedAt && (
                      <div className="flex items-center gap-2 shrink-0">
                        <button
                          type="button"
                          onClick={() => onLoan(asset, 'extend')}
                          className="trackora-btn-tonal min-h-12 px-3 rounded-full text-xs font-semibold"
                        >
                          {t('extendLoan')}
                        </button>
                        <button
                          type="button"
                          onClick={() => onLoan(asset, 'return')}
                          className="trackora-btn-primary min-h-12 px-3 rounded-full text-xs font-semibold"
                        >
                          {t('returnLoan')}
                        </button>
                      </div>
                    )}
                  </div>

                  <LoanHistory loan={loan} />
                </div>
              );
            })}
          </div>
        )}
      </div>
    </div>
  );
}

type StockMovement = { change: number; at: string };
type Consumable = { id: string; name: string; location: string; minimum: number; movements: StockMovement[] };

function stockQuantity(item: Consumable) {
  return item.movements.reduce((total, movement) => total + movement.change, 0);
}

function readConsumables(key: string): Consumable[] {
  const value: unknown = JSON.parse(localStorage.getItem(key) || '[]');
  if (!Array.isArray(value) || value.some(item => !item || typeof item.id !== 'string' || typeof item.name !== 'string' || typeof item.location !== 'string' || !Number.isSafeInteger(item.minimum) || item.minimum < 0 || !Array.isArray(item.movements) || item.movements.some((movement: StockMovement) => !movement || !Number.isSafeInteger(movement.change) || typeof movement.at !== 'string'))) {
    throw new Error('Stock records could not be opened.');
  }
  return value;
}

function addStockMovement(item: Consumable, change: number, at: string): Consumable {
  const nextQuantity = stockQuantity(item) + change;
  if (!Number.isSafeInteger(change) || change === 0 || !Number.isSafeInteger(nextQuantity) || nextQuantity < 0) throw new Error('Invalid stock quantity.');
  return { ...item, movements: [...item.movements, { change, at }] };
}

function ConsumablesPanel({ items, save, unavailable, onBack, isRtl }: {
  items: Consumable[];
  save: (update: (items: Consumable[]) => Consumable[]) => Promise<void>;
  unavailable: boolean;
  onBack: () => void;
  isRtl: boolean;
}) {
  const label = (english: string, arabic: string) => isRtl ? arabic : english;
  const [name, setName] = useState('');
  const [location, setLocation] = useState('');
  const [quantity, setQuantity] = useState('');
  const [minimum, setMinimum] = useState('');
  const [amount, setAmount] = useState('');
  const [selected, setSelected] = useState<string | null>(null);
  const [direction, setDirection] = useState<1 | -1>(1);
  const [notice, setNotice] = useState('');
  const [busy, setBusy] = useState(false);
  const submitting = React.useRef(false);
  const [onlyLow, setOnlyLow] = useState(false);
  useBackLayer(Boolean(selected), 30, () => {setSelected(null);setAmount('');});
  const low = items.filter(item => stockQuantity(item) < item.minimum);
  const active = items.find(item => item.id === selected);
  const fieldClass = 'trackora-field mt-1 block min-h-12 w-full rounded-xl px-3';
  async function submit(update: (items: Consumable[]) => Consumable[], after: () => void) {
    if (submitting.current || unavailable) return;
    submitting.current = true;
    setBusy(true);
    setNotice('');
    try { await save(update); after(); setNotice(label('Stock saved.', 'تم حفظ المخزون.')); }
    catch (error) { setNotice(error instanceof Error ? error.message : label('Could not save stock.', 'تعذر حفظ المخزون.')); }
    finally { submitting.current = false; setBusy(false); }
  }
  return <section className="flex-1 overflow-y-auto p-4" dir={isRtl ? 'rtl' : 'ltr'}>
    <div className="mx-auto max-w-4xl space-y-4">
      <button type="button" onClick={onBack} className="trackora-btn-tonal min-h-12 rounded-full px-4">{label('Back', 'رجوع')}</button>
      <h1 className="text-2xl font-bold">{label('Consumables', 'المواد الاستهلاكية')}</h1>
      <p className="text-sm">{label('Stock and movement history are saved on this device for this account.', 'يُحفظ المخزون وسجل حركته على هذا الجهاز لهذا الحساب.')}</p>
      {unavailable && <p role="alert">{label('Stock records could not be opened. Changes are disabled to protect existing records.', 'تعذر فتح سجلات المخزون. تم تعطيل التعديلات لحماية البيانات.')}</p>}
      <p role="status">{notice}</p>
      <button type="button" aria-pressed={onlyLow} onClick={() => setOnlyLow(!onlyLow)} className="trackora-btn-tonal min-h-12 rounded-full px-4">{label('Needs attention', 'يحتاج إلى متابعة')} · {low.length} {label('low stock', 'مخزون منخفض')}</button>
      <details className="trackora-card rounded-2xl p-4">
        <summary className="cursor-pointer font-semibold">{label('Add consumable', 'إضافة مادة استهلاكية')}</summary>
        <form className="mt-3 grid gap-3 sm:grid-cols-2" onSubmit={event => {
          event.preventDefault();
          const itemName = name.trim();
          const place = location.trim();
          const opening = Number(quantity);
          const threshold = Number(minimum);
          if (!itemName || !place || quantity === '' || minimum === '' || !Number.isSafeInteger(opening) || !Number.isSafeInteger(threshold) || opening < 0 || threshold < 0) return;
          void submit(current => {
            if (current.some(item => item.name.toLowerCase() === itemName.toLowerCase() && item.location.toLowerCase() === place.toLowerCase())) throw new Error(label('That item already exists at this location.', 'هذه المادة موجودة بالفعل في هذا الموقع.'));
            const item: Consumable = { id: crypto.randomUUID(), name: itemName, location: place, minimum: threshold, movements: [] };
            return [...current, opening ? addStockMovement(item, opening, new Date().toISOString()) : item];
          }, () => {setName('');setLocation('');setQuantity('');setMinimum('');setOnlyLow(false);});
        }}>
          <label>{label('Item name', 'اسم المادة')}<input required maxLength={100} className={fieldClass} value={name} onChange={e => setName(e.target.value)} /></label>
          <label>{label('Location', 'الموقع')}<input required maxLength={200} className={fieldClass} value={location} onChange={e => setLocation(e.target.value)} /></label>
          <label>{label('Starting quantity', 'الكمية الأولية')}<input required type="number" min="0" step="1" className={fieldClass} value={quantity} onChange={e => setQuantity(e.target.value)} /></label>
          <label>{label('Minimum stock', 'الحد الأدنى للمخزون')}<input required type="number" min="0" step="1" className={fieldClass} value={minimum} onChange={e => setMinimum(e.target.value)} /></label>
          <button type="submit" disabled={busy || unavailable} className="trackora-btn-primary min-h-12 rounded-full px-4 disabled:opacity-50">{label('Save item', 'حفظ المادة')}</button>
        </form>
      </details>
      {active && <form className="trackora-card space-y-3 rounded-2xl p-4" onSubmit={event => {
        event.preventDefault();
        const units = Number(amount);
        if (!Number.isSafeInteger(units) || units < 1) return;
        void submit(current => {
          const existing = current.find(item => item.id === active.id);
          if (!existing) throw new Error(label('Item no longer exists.', 'لم تعد المادة موجودة.'));
          if (direction === -1 && units > stockQuantity(existing)) throw new Error(label('Stock-out exceeds the current quantity.', 'الكمية المصروفة تتجاوز المخزون المتاح.'));
          const updated = addStockMovement(existing, direction * units, new Date().toISOString());
          return current.map(item => item.id === existing.id ? updated : item);
        }, () => {setSelected(null);setAmount('');});
      }}>
        <h2 className="font-semibold">{active.name} · {active.location}</h2>
        <label className="block">{direction > 0 ? label('Stock in', 'إضافة للمخزون') : label('Stock out', 'صرف من المخزون')}<input required type="number" min="1" step="1" inputMode="numeric" className={fieldClass} value={amount} onChange={e => setAmount(e.target.value)} /></label>
        <button type="submit" disabled={busy || unavailable} className="trackora-btn-primary min-h-12 rounded-full px-4 disabled:opacity-50">{label('Confirm movement', 'تأكيد الحركة')}</button>
        <button type="button" className="min-h-12 px-4" onClick={() => setSelected(null)}>{label('Cancel', 'إلغاء')}</button>
      </form>}
      <ul className="space-y-2">{(onlyLow ? low : items).map(item => {
        const count = stockQuantity(item);
        return <li key={item.id} className="trackora-card space-y-2 rounded-2xl p-4">
          <h2 className="font-semibold">{item.name} · {item.location}</h2>
          <p>{label('On hand', 'المتوفر')} {count} · {label('Minimum', 'الحد الأدنى')} {item.minimum} {count < item.minimum && <strong className="text-[var(--m3-error)]">· {label('Low stock', 'مخزون منخفض')}</strong>}</p>
          {([1, -1] as const).map(mode => <button key={mode} type="button" disabled={busy || unavailable || (mode < 0 && count === 0)} className="trackora-btn-tonal me-2 min-h-12 rounded-full px-4 disabled:opacity-50" onClick={() => {setSelected(item.id);setDirection(mode);setAmount('');}}>{mode > 0 ? label('Stock in', 'إضافة للمخزون') : label('Stock out', 'صرف من المخزون')}</button>)}
          <details><summary className="cursor-pointer py-2">{label('Movement history', 'سجل الحركة')} · {item.movements.length}</summary>
            <ol className="max-h-56 overflow-auto space-y-2">{[...item.movements].reverse().map((move, index) => <li className="border-t py-2 text-sm" key={move.at + ':' + index}><b dir="ltr">{move.change > 0 ? '+' : ''}{move.change}</b> · <time dateTime={move.at}>{new Date(move.at).toLocaleString(isRtl ? 'ar' : 'en')}</time></li>)}</ol>
          </details>
        </li>;
      })}</ul>
      {!(onlyLow ? low : items).length && <p>{onlyLow ? label('No items below minimum stock.', 'لا توجد مواد تحت الحد الأدنى.') : label('No consumables yet.', 'لا توجد مواد استهلاكية بعد.')}</p>}
    </div>
  </section>;
}

type MenuRowProps = {
  icon: React.ElementType;
  title: string;
  subtitle?: string;
  badge?: string;
  isRtl: boolean;
  expanded?: boolean;
};

const menuRowClass = 'flex min-h-[64px] w-full cursor-pointer items-center gap-3 px-4 py-3 text-start transition-colors hover:bg-[var(--m3-surface-container)] focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-[var(--m3-primary)]';

function MenuRowContent({ icon: Icon, title, subtitle, badge, isRtl, expanded }: MenuRowProps) {
  return <>
    <span className="flex size-10 shrink-0 items-center justify-center rounded-2xl bg-[var(--m3-surface-container)] text-[var(--m3-primary)]"><Icon className="size-5" aria-hidden="true" /></span>
    <span className="min-w-0 flex-1">
      <span className="block text-sm font-semibold text-[var(--m3-on-surface)]">{title}</span>
      {subtitle && <span className="block break-words text-xs text-[var(--m3-on-surface-variant)]">{subtitle}</span>}
    </span>
    {badge && <span className="max-w-24 shrink-0 rounded-full bg-[var(--m3-error-container,#fce8e6)] px-2 py-1 text-xs font-semibold text-[var(--m3-on-error-container,#871914)]">{badge}</span>}
    {expanded !== undefined ? <ChevronDown className={'size-5 shrink-0 text-[var(--m3-on-surface-variant)] transition-transform group-open:rotate-180'} aria-hidden="true" /> : <ChevronRight className={'size-5 shrink-0 text-[var(--m3-on-surface-variant)]' + (isRtl ? ' rotate-180' : '')} aria-hidden="true" />}
  </>;
}

function MenuAction({ onClick, ...props }: MenuRowProps & { onClick: () => void }) {
  return <button type="button" onClick={onClick} className={menuRowClass}><MenuRowContent {...props} /></button>;
}

function MenuGroup({ title, children }: { title: string; children: React.ReactNode }) {
  return <section className="space-y-2">
    <h2 className="px-2 text-xs font-semibold text-[var(--m3-on-surface-variant)]">{title}</h2>
    <div className="trackora-card overflow-hidden rounded-3xl divide-y divide-[var(--m3-outline-variant)]">{children}</div>
  </section>;
}

interface MoreViewProps {
  onReserve: ReservationProps['onReserve'];
  onPickup: ReservationProps['onPickup'];
  onMoveLocation: (id: string, expectedLocation: string, destination: string) => void;
  inventory:ITAsset[];
  onImportAssets:(rows:Partial<ITAsset>[])=>void;
  onTemplate:()=>Promise<boolean>;
  authUser: User | null;
  syncStatus: SyncStatusInfo;
  licenses: SoftwareLicense[];
  activeTier: PricingTier;
  dynamicColorsEnabled: boolean;
  isDynamicColorSupported: boolean;
  currencyCode?: string;
  onUpdateCurrency?: (currency: string) => void;
  onToggleDynamicColors: (enabled: boolean) => void;
  onOpenAccountSheet: () => void;
  onAddLicense: (lic: SoftwareLicense) => void;
  onOpenMonetization: () => void;
  onOpenDriveModal: () => void;
  onExportData: () => Promise<boolean>;
  onResetData: () => void;
  onUpdateAsset?: (asset: ITAsset) => void;
  onOpenRepair: (asset: ITAsset) => void;
  onLoan: OpenLoan;
  onCommitHandover: (assets: ITAsset[]) => void;
  onReplayGuide: () => void;
}

export const MoreView: React.FC<MoreViewProps> = ({
  authUser,
  syncStatus,
  licenses,
  activeTier,
  dynamicColorsEnabled,
  isDynamicColorSupported,
  currencyCode = 'USD',
  onUpdateCurrency,
  onToggleDynamicColors,
  onOpenAccountSheet,
  onAddLicense,
  onOpenMonetization,
  onOpenDriveModal,
  onExportData, inventory, onImportAssets, onTemplate, onMoveLocation,
  onResetData,
  onUpdateAsset,
  onReserve, onPickup,
  onOpenRepair,
  onLoan,
  onCommitHandover,
  onReplayGuide,
}) => {
  const { t, language, setLanguage, isRtl } = useLanguage();
  const [subView, setSubView] = useState<'menu' | 'licenses' | 'people' | 'locations' | 'reminders' | 'consumables' | 'loans' | 'reservations' | 'repairs'>('menu');
  const [languagesOpen, setLanguagesOpen] = useState(false);
  const [currencyPickerOpen, setCurrencyPickerOpen] = useState(false);
  const [currencySearch, setCurrencySearch] = useState('');
  const [pendingCurrencyToConfirm, setPendingCurrencyToConfirm] = useState<CurrencyInfo | null>(null);
  const [intake,setIntake]=useState<Intake|null>(null);
  const [feedback,setFeedback]=useState('');
  const [reading,setReading]=useState(false);
  const [statusMessage, setStatusMessage] = useState<string | null>(null);
  const [confirmingReset, setConfirmingReset] = useState(false);
  useBackLayer(subView !== 'menu', 20, () => setSubView('menu'));
  useBackLayer(Boolean(intake), 23, () => {setIntake(null);setFeedback('');});
  useBackLayer(languagesOpen, 24, () => setLanguagesOpen(false));
  useBackLayer(currencyPickerOpen, 25, () => {setCurrencyPickerOpen(false);setCurrencySearch('');});
  useBackLayer(Boolean(pendingCurrencyToConfirm), 26, () => setPendingCurrencyToConfirm(null));
  useBackLayer(confirmingReset, 27, () => setConfirmingReset(false));

  const currentCurrencyInfo = useMemo(() => {
    return ISO_CURRENCIES.find((c) => c.code === currencyCode) || {
      code: currencyCode,
      symbol: currencyCode,
      nameEn: currencyCode,
      nameAr: currencyCode,
      decimals: 2,
    };
  }, [currencyCode]);

  const filteredCurrencies = useMemo(() => {
    const q = currencySearch.trim().toLowerCase();
    if (!q) return ISO_CURRENCIES;
    return ISO_CURRENCIES.filter(
      (c) =>
        c.code.toLowerCase().includes(q) ||
        c.nameEn.toLowerCase().includes(q) ||
        c.nameAr.includes(q) ||
        c.symbol.includes(q)
    );
  }, [currencySearch]);

  const stockKey = 'trackora.stock.v1.' + (authUser?.uid ? 'account.' + authUser.uid : 'guest');
  const [stockRevision, setStockRevision] = useState(0);
  const stock = React.useMemo(() => {
    try { return { items: readConsumables(stockKey), unavailable: false }; }
    catch { return { items: [] as Consumable[], unavailable: true }; }
  }, [stockKey, stockRevision]);
  const saveStock = async (update: (items: Consumable[]) => Consumable[]) => {
    const write = () => localStorage.setItem(stockKey, JSON.stringify(update(readConsumables(stockKey))));
    if (navigator.locks) await navigator.locks.request(stockKey, write);
    else write();
    setStockRevision(value => value + 1);
  };
  const lowStockCount = stock.items.filter(item => stockQuantity(item) < item.minimum).length;
  if (subView === 'consumables') return <ConsumablesPanel key={stockKey} items={stock.items} unavailable={stock.unavailable} save={saveStock} onBack={() => setSubView('menu')} isRtl={isRtl} />;
  if (subView === 'reminders') return <RemindersPanel inventory={inventory} licenses={licenses} onBack={() => setSubView('menu')} isRtl={isRtl} />;
  if (subView === 'locations') return <LocationsPanel key={authUser?.uid ? 'account.' + authUser.uid : 'guest'} accountId={authUser?.uid || null} inventory={inventory} onMove={onMoveLocation} onBack={() => setSubView('menu')} isRtl={isRtl} />;
  if (subView === 'reservations') return <Reservations inventory={inventory} syncStatus={syncStatus} onReserve={onReserve} onPickup={onPickup} onBack={()=>setSubView('menu')} />;
  if (subView === 'repairs') return <RepairQueue inventory={inventory} currency={currencyCode} onOpen={onOpenRepair} onBack={()=>setSubView('menu')} />;
  if (subView === 'loans') return <LoansPanel inventory={inventory} onLoan={onLoan} onBack={() => setSubView('menu')} isRtl={isRtl} />;

  if (subView === 'licenses') {
    return (
      <div className="flex-1 overflow-y-auto px-4 py-4 pb-6" dir={isRtl ? 'rtl' : 'ltr'}>
        <div className="mx-auto max-w-4xl space-y-4">
          <div className="flex items-center gap-2">
            <button
              type="button"
              onClick={() => {
                void triggerNativeHaptic('tap');
                setSubView('menu');
              }}
              className="min-h-[48px] px-3 -ms-2 rounded-full inline-flex items-center gap-2 text-sm font-semibold text-[var(--m3-primary)] hover:bg-[var(--m3-surface-container)] transition-colors"
            >
              <ArrowLeft className={`w-5 h-5 ${isRtl ? 'rotate-180' : ''}`} aria-hidden="true" />
              <span>{t('back')}</span>
            </button>
          </div>

          <LicensesView
            licenses={licenses}
            currencyCode={currencyCode}
            onAddLicense={onAddLicense}
          />
        </div>
      </div>
    );
  }

  if (subView === 'people') {
    return (
      <div className="flex-1 overflow-y-auto px-4 py-4 pb-6" dir={isRtl ? 'rtl' : 'ltr'}>
        <div className="mx-auto max-w-4xl space-y-4">
          <div className="flex items-center gap-2">
            <button
              type="button"
              onClick={() => {
                void triggerNativeHaptic('tap');
                setSubView('menu');
              }}
              className="min-h-[48px] px-3 -ms-2 rounded-full inline-flex items-center gap-2 text-sm font-semibold text-[var(--m3-primary)] hover:bg-[var(--m3-surface-container)] transition-colors"
            >
              <ArrowLeft className={`w-5 h-5 ${isRtl ? 'rotate-180' : ''}`} aria-hidden="true" />
              <span>{t('back')}</span>
            </button>
          </div>

          <PeopleView
            key={authUser?.uid ? "account." + authUser.uid : "guest"}
            onLoan={onLoan}
            onCommitHandover={onCommitHandover}
            assets={inventory}
            onUpdateAsset={onUpdateAsset || (() => {})}
            authUserUid={authUser?.uid || null}
          />
        </div>
      </div>
    );
  }

  return (
    <div className="flex-1 overflow-y-auto px-4 py-4 pb-6" dir={isRtl ? 'rtl' : 'ltr'}>
      <div className="mx-auto max-w-3xl space-y-5">
        {statusMessage && (
          <div
            role="status"
            aria-live="polite"
            className="trackora-tone-cobalt rounded-2xl px-4 py-3 text-xs font-medium"
          >
            {statusMessage}
          </div>
        )}

        <MenuGroup title={isRtl ? 'العمليات' : 'Operations'}>
          <MenuAction icon={Users} title={t('navPeople')} subtitle={t('peopleDirectory')} isRtl={isRtl} onClick={() => setSubView('people')} />
          <MenuAction icon={UserCheck} title={t('equipmentLoan')} subtitle={isRtl ? 'إعارات ومتابعة إرجاع الأجهزة المؤقتة' : 'Temporary equipment loans & return tracking'} isRtl={isRtl} onClick={() => setSubView('loans')} />
          <MenuAction icon={CalendarDays} title={isRtl ? 'الحجوزات' : 'Reservations'} subtitle={isRtl ? 'التوفر ومواعيد الاستلام والتسليم' : 'Availability, pickup dates and handovers'} isRtl={isRtl} onClick={() => setSubView('reservations')} />
        <MenuAction icon={Wrench} title={isRtl ? 'تذاكر الصيانة' : 'Repair tickets'} subtitle={isRtl ? 'الأعطال والفنيون وتكاليف الإصلاح' : 'Issues, technicians and repair costs'} isRtl={isRtl} onClick={() => setSubView('repairs')} />
          <MenuAction icon={MapPin} title={isRtl ? 'المواقع والنقل' : 'Locations & transfers'} subtitle={isRtl ? 'الفروع والطوابق ونقل الأجهزة' : 'Branches, rooms and equipment moves'} isRtl={isRtl} onClick={() => setSubView('locations')} />
          <MenuAction icon={Package} title={isRtl ? 'المواد الاستهلاكية' : 'Consumables'} subtitle={isRtl ? 'الكميات وحركة المخزون' : 'Stock levels and movements'} badge={lowStockCount ? (isRtl ? lowStockCount + ' منخفض' : lowStockCount + ' low') : undefined} isRtl={isRtl} onClick={() => setSubView('consumables')} />
          <MenuAction icon={KeyRound} title={t('tabLicenses')} isRtl={isRtl} onClick={() => setSubView('licenses')} />
          <MenuAction icon={Bell} title={isRtl ? 'التذكيرات' : 'Reminders'} subtitle={isRtl ? 'الاستلام والضمانات والتراخيص' : 'Pickups, warranties and renewals'} isRtl={isRtl} onClick={() => setSubView('reminders')} />
        </MenuGroup>

        <MenuGroup title={isRtl ? 'الحساب' : 'Account'}>
          <MenuAction icon={UserCheck} title={t('accountAndSync')} subtitle={authUser ? authUser.email || authUser.displayName || t('syncStatusSynced') : t('syncStatusSignedOut')} isRtl={isRtl} onClick={onOpenAccountSheet} />
          <MenuAction icon={Sparkles} title={t('tabPlans')} subtitle={t('planPrefix') + ' · ' + activeTier} isRtl={isRtl} onClick={onOpenMonetization} />
        </MenuGroup>

        <MenuGroup title={t('dataAndBackupSection')}>
          <MenuAction icon={Cloud} title={isNativeAndroid() ? t('saveBackupToDrive') : t('googleDriveSync')} isRtl={isRtl} onClick={() => { setStatusMessage(null); onOpenDriveModal(); }} />
          
            <details className="group">
              <summary className={menuRowClass + ' list-none [&::-webkit-details-marker]:hidden'}><MenuRowContent icon={Upload} title={isRtl ? 'استيراد الأصول' : 'Import assets'} subtitle="Excel / CSV" isRtl={isRtl} expanded={false} /></summary>
              <div className="space-y-3 border-t border-[var(--m3-outline-variant)] px-4 py-4 text-sm">
                <p>{isRtl?'الحقول المطلوبة هي الرمز والرقم التسلسلي والشركة والطراز والفئة. يتم تخطي التكرار.':'Required columns · Asset Tag, Serial Number, Manufacturer, Model, Category. Use text for IDs. Only new assets are added.'}</p>
                <p className="text-xs">{isRtl?'القيم الافتراضية للتاريخ والعمر والحالة والسعر هي اليوم و٣٦ شهراً ومتاح وصفر':'Blank fields default to today for purchase date, 36 months for lifespan, available for status and zero for costs.'} · {currencyCode} · 2,000 {isRtl?'صف':'rows'} · 5 MB</p>
                <button type="button" className="trackora-btn-tonal rounded-full min-h-12 px-4" onClick={async()=>{try {if(!await onTemplate())setFeedback(t('backupExportFailed'));}catch{setFeedback(t('backupExportFailed'));}}}>{isRtl?'تنزيل القالب':'Download template'}</button>
                <label className="block font-medium">{isRtl?'اختر ملفاً':'Choose spreadsheet'}<input type="file" className="block w-full py-3 text-sm" accept=".xlsx,.csv,text/csv,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" disabled={reading} onChange={async e=>{
                  const file=e.target.files?.[0];e.target.value='';if(!file)return;
                  setReading(true);setIntake(null);setFeedback('');
                  try {setIntake(reviewInventory(await readInventory(file),inventory,currencyCode));}
                  catch(err){setFeedback(err instanceof Error?err.message:'Invalid file');}finally{setReading(false);}
                }}/></label>
                <p role="status">{reading?(isRtl?'جارٍ التحليل…':'Checking file…'):feedback}</p>
                {intake && <div className="space-y-3 rounded-2xl bg-[var(--m3-surface-container)] p-3">
                  <b>{intake.rows.length} {isRtl?'جاهز':'ready'} · {intake.errors.length} {isRtl?'مستبعد':'skipped'} · {intake.currency}</b>
                  <div className="max-h-60 overflow-auto text-xs break-words" tabIndex={0}>
                    {intake.errors.map((err,i)=><p className="py-1 text-[var(--m3-error)]" key={i}>{err}</p>)}
                    {intake.rows.map(a=><p key={a.tag} className="border-b py-2">{a.tag} · {a.serialNumber} · {a.manufacturer} {a.model} · {a.category} · {a.location} · {a.purchaseCost} {intake.currency}</p>)}
                  </div>
                  <button type="button" className="min-h-12 trackora-btn-primary px-4 rounded-full disabled:opacity-50" disabled={!intake.rows.length||currencyCode!==intake.currency} onClick={()=>{try{onImportAssets(intake.rows);setFeedback((isRtl?'تمت الإضافة · ':'Added · ')+intake.rows.length);setIntake(null);}catch(err){setFeedback(err instanceof Error?err.message:'Import failed');}}}>{isRtl?'إضافة الأصول':'Add new assets'} ({intake.rows.length})</button>
                  <button type="button" className="min-h-12 px-4" onClick={()=>{setIntake(null);setFeedback('');}}>{isRtl?'إلغاء':'Cancel'}</button>
                </div>}
              </div>
            </details>
          {!isNativeAndroid() && <MenuAction icon={Download} title={t('exportBackup')} isRtl={isRtl} onClick={async () => {
            setStatusMessage(null);
            try { setStatusMessage(await onExportData() ? t('backupExported') : t('backupExportFailed')); }
            catch { setStatusMessage(t('backupExportFailed')); }
          }} />}
        </MenuGroup>

        {/* Preferences Group */}
        <section className="space-y-2">
          <h2 className="px-2 text-xs font-semibold text-[var(--m3-on-surface-variant)]">
            {t('preferencesSection')}
          </h2>
          <div className="trackora-card rounded-3xl divide-y divide-[var(--m3-outline-variant)] overflow-hidden">
            <div>
              <button
                type="button"
                aria-expanded={languagesOpen}
                aria-controls="more-language-list"
                onClick={() => setLanguagesOpen((prev) => !prev)}
                className={menuRowClass}
              >
                <div className="w-10 h-10 rounded-2xl bg-[var(--m3-surface-container)] text-[var(--m3-primary)] flex items-center justify-center shrink-0">
                  <Languages className="w-5 h-5" aria-hidden="true" />
                </div>
                <div className="min-w-0 flex-1">
                  <div className="text-sm font-semibold text-[var(--m3-on-surface)]">
                    {t('switchLanguage')}
                  </div>
                  <div className="text-xs text-[var(--m3-on-surface-variant)]">
                    {LANGUAGES.find((option) => option.code === language)?.nativeName}
                  </div>
                </div>
                <ChevronDown
                  className={`w-5 h-5 text-[var(--m3-on-surface-subtle)] transition-transform ${
                    languagesOpen ? 'rotate-180' : ''
                  }`}
                  aria-hidden="true"
                />
              </button>

              {languagesOpen && (
                <ul
                  id="more-language-list"
                  className="px-3 pb-3 pt-1 space-y-1 bg-[var(--m3-surface-container)]/60"
                >
                  {LANGUAGES.map(({ code, nativeName, flag }) => {
                    const active = language === code;
                    return (
                      <li key={code}>
                        <button
                          type="button"
                          aria-pressed={active}
                          onClick={() => {
                            void triggerNativeHaptic('tap');
                            setLanguage(code);
                            setLanguagesOpen(false);
                          }}
                          className={`w-full min-h-[48px] px-3.5 rounded-2xl flex items-center gap-3 text-start text-sm transition-colors ${
                            active
                              ? 'bg-[var(--m3-primary-container)] text-[var(--m3-on-primary-container)] font-semibold'
                              : 'text-[var(--m3-on-surface)] hover:bg-[var(--m3-surface-container-high)]'
                          }`}
                        >
                          <span aria-hidden="true">{flag}</span>
                          <span className="flex-1" lang={code}>
                            {nativeName}
                          </span>
                          {active && <Check className="w-4 h-4 shrink-0" aria-hidden="true" />}
                        </button>
                      </li>
                    );
                  })}
                </ul>
              )}
            </div>

            {/* Workspace Currency Selection */}
            <div>
              <button
                type="button"
                aria-expanded={currencyPickerOpen}
                aria-controls="more-currency-list"
                onClick={() => {
                  void triggerNativeHaptic('tap');
                  setCurrencyPickerOpen((prev) => !prev);
                }}
                className={menuRowClass}
              >
                <div className="w-10 h-10 rounded-2xl bg-[var(--m3-surface-container)] text-[var(--m3-primary)] flex items-center justify-center shrink-0">
                  <Coins className="w-5 h-5" aria-hidden="true" />
                </div>
                <div className="min-w-0 flex-1">
                  <div className="text-sm font-semibold text-[var(--m3-on-surface)]">
                    {t('workspaceCurrency')}
                  </div>
                  <div className="text-xs text-[var(--m3-on-surface-variant)] flex items-center gap-1.5">
                    <span className="font-mono font-bold text-[var(--m3-primary)]">{currencyCode}</span>
                    <span>·</span>
                    <span>{isRtl ? currentCurrencyInfo.nameAr : currentCurrencyInfo.nameEn} ({currentCurrencyInfo.symbol})</span>
                  </div>
                </div>
                <ChevronDown
                  className={`w-5 h-5 text-[var(--m3-on-surface-subtle)] transition-transform ${
                    currencyPickerOpen ? 'rotate-180' : ''
                  }`}
                  aria-hidden="true"
                />
              </button>

              {currencyPickerOpen && (
                <div
                  id="more-currency-list"
                  className="px-3 pb-3 pt-1 space-y-2 bg-[var(--m3-surface-container)]/60"
                >
                  {/* Search Currency Input */}
                  <div className="relative">
                    <Search
                      className={`absolute top-1/2 -translate-y-1/2 ${isRtl ? 'right-3' : 'left-3'} w-4 h-4 text-[var(--m3-on-surface-variant)]`}
                      aria-hidden="true"
                    />
                    <input
                      type="text"
                      value={currencySearch}
                      onChange={(e) => setCurrencySearch(e.target.value)}
                      placeholder={t('searchCurrency')}
                      className={`w-full min-h-[40px] text-xs ${
                        isRtl ? 'pr-9 pl-8' : 'pl-9 pr-8'
                      } rounded-xl bg-[var(--m3-surface-container-high)] text-[var(--m3-on-surface)] placeholder:text-[var(--m3-on-surface-variant)] border border-transparent focus:outline-none focus:ring-1 focus:ring-[var(--m3-primary)]`}
                    />
                    {currencySearch && (
                      <button
                        type="button"
                        onClick={() => setCurrencySearch('')}
                        className={`absolute top-1/2 -translate-y-1/2 ${isRtl ? 'left-2.5' : 'right-2.5'} w-6 h-6 rounded-full flex items-center justify-center text-[var(--m3-on-surface-variant)]`}
                        aria-label={t('clearSearch')}
                      >
                        <X className="w-3.5 h-3.5" aria-hidden="true" />
                      </button>
                    )}
                  </div>

                  {/* Currencies Scrollable List */}
                  <ul className="max-h-60 overflow-y-auto space-y-1 pr-1">
                    {filteredCurrencies.map((c) => {
                      const active = c.code === currencyCode;
                      return (
                        <li key={c.code}>
                          <button
                            type="button"
                            aria-pressed={active}
                            onClick={() => {
                              void triggerNativeHaptic('tap');
                              if (active) {
                                setCurrencyPickerOpen(false);
                                return;
                              }
                              setPendingCurrencyToConfirm(c);
                            }}
                            className={`w-full min-h-[44px] px-3 rounded-xl flex items-center justify-between gap-2 text-start text-xs transition-colors ${
                              active
                                ? 'bg-[var(--m3-primary-container)] text-[var(--m3-on-primary-container)] font-semibold'
                                : 'text-[var(--m3-on-surface)] hover:bg-[var(--m3-surface-container-high)]'
                            }`}
                          >
                            <div className="flex items-center gap-2 min-w-0">
                              <span className="font-mono font-bold w-10 shrink-0">{c.code}</span>
                              <span className="text-[var(--m3-on-surface-variant)] shrink-0 w-8 text-center">{c.symbol}</span>
                              <span className="truncate">{isRtl ? c.nameAr : c.nameEn}</span>
                            </div>
                            {active && <Check className="w-4 h-4 shrink-0" aria-hidden="true" />}
                          </button>
                        </li>
                      );
                    })}
                  </ul>
                </div>
              )}
            </div>

            {/* Opt-In Android 12+ System Wallpaper Colors */}
            <button
              type="button"
              role="switch"
              aria-checked={dynamicColorsEnabled}
              disabled={!isDynamicColorSupported}
              onClick={() => {
                void triggerNativeHaptic('tap');
                onToggleDynamicColors(!dynamicColorsEnabled);
              }}
              className={menuRowClass + " justify-between disabled:opacity-75"}
            >
              <div className="flex items-center gap-3 min-w-0 flex-1">
                <div className="w-10 h-10 rounded-2xl bg-[var(--m3-surface-container)] text-[var(--m3-primary)] flex items-center justify-center shrink-0">
                  <Palette className="w-5 h-5" aria-hidden="true" />
                </div>
                <div className="min-w-0 flex-1">
                  <div className="text-sm font-semibold text-[var(--m3-on-surface)]">
                    {t('dynamicWallpaperColors')}
                  </div>
                  <div className="text-xs text-[var(--m3-on-surface-variant)] leading-snug">
                    {isDynamicColorSupported
                      ? t('dynamicWallpaperColorsDesc')
                      : t('dynamicWallpaperUnsupported')}
                  </div>
                </div>
              </div>

              <span
                aria-hidden="true"
                className={`w-12 h-7 rounded-full p-1 transition-colors flex items-center shrink-0 ${
                  dynamicColorsEnabled && isDynamicColorSupported
                    ? 'bg-[var(--m3-primary)] justify-end'
                    : 'bg-[var(--m3-surface-container-highest)] justify-start border border-[var(--m3-outline)]'
                }`}
              >
                <span className="w-5 h-5 rounded-full bg-white shadow-sm block" />
              </span>
            </button>

            {/* Replay Welcome Guide & Tour */}
            <button
              type="button"
              onClick={onReplayGuide}
              className={menuRowClass}
            >
              <div className="w-10 h-10 rounded-2xl bg-[var(--m3-primary-container)] text-[var(--m3-on-primary-container)] flex items-center justify-center shrink-0">
                <Sparkles className="w-5 h-5" aria-hidden="true" />
              </div>
              <div className="min-w-0 flex-1 text-start">
                <div className="text-sm font-semibold text-[var(--m3-on-surface)]">
                  {isRtl ? 'جولة دليل الترحيب والاستخدام' : 'Welcome Guide & Tour'}
                </div>
                <div className="text-xs text-[var(--m3-on-surface-variant)]">
                  {isRtl ? 'إعادة عرض مميزات التطبيق التفاعلية' : 'Replay interactive app features walkthrough'}
                </div>
              </div>
              <ChevronRight className={`w-5 h-5 text-[var(--m3-on-surface-variant)] ${isRtl ? 'rotate-180' : ''}`} aria-hidden="true" />
            </button>

          </div>
        </section>

        <MenuGroup title={isRtl ? 'إدارة الجهاز' : 'Device management'}>

            {!confirmingReset ? (
              <button
                type="button"
                onClick={() => setConfirmingReset(true)}
                className={menuRowClass}
              >
                <div className="w-10 h-10 rounded-2xl trackora-tone-danger flex items-center justify-center shrink-0">
                  <Trash2 className="w-5 h-5" aria-hidden="true" />
                </div>
                <div className="min-w-0 flex-1">
                  <div className="text-sm font-semibold text-[var(--m3-tone-danger-text)]">
                    {t('clearLocalData')}
                  </div>
                </div>
              </button>
            ) : (
              <div className="p-4 space-y-3 bg-[var(--m3-tone-danger-bg)]/40">
                <p className="text-xs font-medium text-[var(--m3-tone-danger-text)]">
                  {t('resetFleetConfirm')}
                </p>
                <div className="flex items-center justify-end gap-2">
                  <button
                    type="button"
                    onClick={() => setConfirmingReset(false)}
                    className="min-h-[48px] px-4 rounded-full trackora-btn-surface text-xs font-semibold"
                  >
                    {t('cancel')}
                  </button>
                  <button
                    type="button"
                    onClick={() => {
                      onResetData();
                      setConfirmingReset(false);
                      setStatusMessage(t('resetDataDone'));
                    }}
                    className="min-h-[48px] px-4 rounded-full bg-rose-600 text-white text-xs font-semibold"
                  >
                    {t('confirmDelete')}
                  </button>
                </div>
              </div>
            )}
        </MenuGroup>

        <p className="text-center text-xs text-[var(--m3-on-surface-subtle)] pb-2">
          {t('appName')} · {isRtl ? 'الإصدار' : 'Version'} 1.10.6
        </p>

        {/* Currency Change Confirmation Modal */}
        {pendingCurrencyToConfirm && (
          <div
            role="dialog"
            aria-modal="true"
            aria-labelledby="confirm-currency-change-title"
            className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-black/60 backdrop-blur-xs"
          >
            <div
              dir={isRtl ? 'rtl' : 'ltr'}
              className="w-full max-w-md rounded-3xl bg-[var(--m3-surface-container-high)] text-[var(--m3-on-surface)] p-6 space-y-4 shadow-xl border border-[var(--m3-outline-variant)]"
            >
              <div className="flex items-start gap-3">
                <div className="w-10 h-10 rounded-2xl bg-amber-500/10 text-amber-600 dark:text-amber-400 flex items-center justify-center shrink-0">
                  <AlertCircle className="w-5 h-5" aria-hidden="true" />
                </div>
                <div className="min-w-0">
                  <h3 id="confirm-currency-change-title" className="text-base font-bold">
                    {t('changeCurrencyTitle')}
                  </h3>
                  <p className="text-xs text-[var(--m3-on-surface-variant)] mt-1.5 leading-relaxed">
                    {t('changeCurrencyNotice')
                      .replace('{from}', currencyCode)
                      .replace(/\{to\}/g, pendingCurrencyToConfirm.code)}
                  </p>
                </div>
              </div>

              <div className="flex items-center justify-end gap-2 pt-2">
                <button
                  type="button"
                  onClick={() => setPendingCurrencyToConfirm(null)}
                  className="min-h-[44px] px-4 rounded-full trackora-btn-surface text-xs font-semibold"
                >
                  {t('cancel')}
                </button>
                <button
                  type="button"
                  onClick={() => {
                    const chosen = pendingCurrencyToConfirm.code;
                    setPendingCurrencyToConfirm(null);
                    setCurrencyPickerOpen(false);
                    if (onUpdateCurrency) {
                      onUpdateCurrency(chosen);
                    }
                    setStatusMessage(`${t('currencyChangedSuccess')} ${chosen}`);
                  }}
                  className="min-h-[44px] px-5 rounded-full trackora-btn-primary text-xs font-semibold"
                >
                  {t('confirmCurrencyChange')}
                </button>
              </div>
            </div>
          </div>
        )}
      </div>
    </div>
  );
};

// Equipment kits use the shared batch handover callback.







