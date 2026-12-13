import { useBackLayer, confirmDiscard } from '../utils/nativeAndroid';
import { activeLoan, LoanHistory, LoanSignature, localDay, validLoanDay, type OpenLoan } from './SignatureModal';
import React, { useState, useMemo } from 'react';
import {
  Users,
  UserPlus,
  Search,
  Laptop,
  Mail,
  Building2,
  ShieldCheck,
  RotateCcw,
  Printer,
  Check,
  X,
  Plus,
  AlertCircle,
} from 'lucide-react';
import { ITAsset, Department, CustodyRecord } from '../types/asset';
import { EmployeeProfile } from '../types/employee';
import { useLanguage } from '../i18n/LanguageContext';
import { triggerNativeHaptic } from '../utils/nativeAndroid';
import { CustodyDocumentModal } from './CustodyDocumentModal';

type EquipmentKit = { id: string; name: string; categories: string[] };

function selectEquipmentForKit(kit: EquipmentKit, available: ITAsset[]) {
  const chosen: string[] = [];
  const unavailable: string[] = [];
  for (const category of kit.categories) {
    const asset = available.find(item => item.category.toLowerCase() === category.toLowerCase() && !chosen.includes(item.id));
    if (asset) chosen.push(asset.id);
    else unavailable.push(category);
  }
  return { chosen, unavailable };
}

interface PeopleViewProps {
  onLoan: OpenLoan;
  onCommitHandover: (assets: ITAsset[]) => void;
  assets: ITAsset[];
  onUpdateAsset: (updated: ITAsset) => void;
  authUserUid: string | null;
}

const DEPARTMENT_CHOICES: Department[] = [
  'Engineering',
  'Product & Design',
  'Sales & Marketing',
  'Finance & Legal',
  'IT & Infrastructure',
  'Executive',
  'Operations',
];

export const PeopleView: React.FC<PeopleViewProps> = ({
  assets,
  onUpdateAsset,
  onLoan,
  onCommitHandover,
  authUserUid,
}) => {
  const { t, isRtl } = useLanguage();
  const label = (english: string, arabic: string) => isRtl ? arabic : english;
  const kitKey = 'trackora.equipment-kits.v1.' + (authUserUid ? 'account.' + authUserUid : 'guest');
  const [kits, setKits] = useState<EquipmentKit[]>(() => {
    try {
      const value = JSON.parse(localStorage.getItem(kitKey) || '[]');
      return Array.isArray(value) ? value.filter(item => item && typeof item.name === 'string' && typeof item.id === 'string' && Array.isArray(item.categories) && item.categories.every((category: unknown) => typeof category === 'string')) : [];
    } catch { return []; }
  });
  const [kitName, setKitName] = useState('');
  const [kitMessage, setKitMessage] = useState('');
  const [handoverError, setHandoverError] = useState('');
  const [activeKit, setActiveKit] = useState(false);
  const [searchQuery, setSearchQuery] = useState('');
  const [isAddModalOpen, setIsAddModalOpen] = useState(false);
  const [selectedEmployeeEmail, setSelectedEmployeeEmail] = useState<string | null>(null);

  // Handover modal state
  const [isHandoverOpen, setIsHandoverOpen] = useState(false);
  const [selectedAssetIds, setSelectedAssetIds] = useState<string[]>([]);
  const [handoverCondition, setHandoverCondition] = useState<'Brand New' | 'Excellent' | 'Good' | 'Fair'>('Excellent');
  const [handoverNotes, setHandoverNotes] = useState('');
  const [temporary, setTemporary] = useState(false);
  const [due, setDue] = useState('');
  const [signatureDataUrl, setSignatureDataUrl] = useState('');
  const selectedVersions = React.useRef(new Map<string, number>());

  // Return modal state
  const [isReturnOpen, setIsReturnOpen] = useState(false);
  const [assetsToReturnIds, setAssetsToReturnIds] = useState<string[]>([]);

  // Custody Document modal state
  const [isCustodyDocOpen, setIsCustodyDocOpen] = useState(false);
  const [activeCustodyDocRecord, setActiveCustodyDocRecord] = useState<CustodyRecord | null>(null);

  // New employee form state
  const [newName, setNewName] = useState('');
  const [newEmail, setNewEmail] = useState('');
  const [newEmployeeId, setNewEmployeeId] = useState('');
  const [newDept, setNewDept] = useState<Department>('Engineering');
  const [newNotes, setNewNotes] = useState('');
  const [formError, setFormError] = useState<string | null>(null);
  useBackLayer(!!selectedEmployeeEmail, 30, () => setSelectedEmployeeEmail(null));
  useBackLayer(isAddModalOpen, 31, () => setIsAddModalOpen(false));
  useBackLayer(isHandoverOpen, 32, () => {
    if (!(selectedAssetIds.length || signatureDataUrl || handoverNotes) || confirmDiscard(isRtl)) setIsHandoverOpen(false);
  });
  useBackLayer(isReturnOpen, 33, () => setIsReturnOpen(false));
  useBackLayer(isCustodyDocOpen, 34, () => setIsCustodyDocOpen(false));

  const storageKey = `trackora_acct_employees_v1_${authUserUid || 'local'}`;

  const [customEmployees, setCustomEmployees] = useState<EmployeeProfile[]>(() => {
    try {
      const raw = localStorage.getItem(storageKey);
      if (raw) {
        const parsed = JSON.parse(raw);
        if (Array.isArray(parsed)) return parsed;
      }
    } catch {
      // ignore
    }
    return [];
  });

  const saveCustomEmployees = (profiles: EmployeeProfile[]) => {
    setCustomEmployees(profiles);
    try {
      localStorage.setItem(storageKey, JSON.stringify(profiles));
    } catch {
      // ignore
    }
  };

  // Derive all unique employee profiles from assets (legacy assignedUser / assignedEmail) + customEmployees without merging on display name alone
  const employees = useMemo(() => {
    const map = new Map<string, { profile: EmployeeProfile; assignedAssets: ITAsset[]; returnHistory: { asset: ITAsset; record: CustodyRecord }[] }>();

    // 1. First add custom employee profiles
    for (const p of customEmployees) {
      const key = (p.workEmail || p.name).trim().toLowerCase();
      map.set(key, {
        profile: p,
        assignedAssets: [],
        returnHistory: [],
      });
    }

    // 2. Scan assets for assignedUser / assignedEmail and custody records
    for (const asset of assets) {
      if (asset.deleted) continue;
      const email = (asset.assignedEmail || '').trim().toLowerCase();
      const name = (asset.assignedUser || '').trim();
      if (!name && !email) continue;

      const key = email || name.toLowerCase();
      let entry = map.get(key);
      if (!entry) {
        const profile: EmployeeProfile = {
          id: key,
          name: name || email,
          workEmail: email,
          department: asset.department || 'Engineering',
          createdAt: new Date().toISOString().slice(0, 10),
        };
        entry = { profile, assignedAssets: [], returnHistory: [] };
        map.set(key, entry);
      }

      if (asset.status === 'in_use') {
        entry.assignedAssets.push(asset);
      }

    }
    // A returned device may now have a different custodian or none at all.
    for (const asset of assets) {
      if (asset.deleted) continue;
      for (const record of asset.custodyHistory || []) {
        if (!record.returnedDate) continue;
        const key = (record.employeeEmail || record.assignedTo || '').trim().toLowerCase();
        if (!key) continue;
        if (!map.has(key)) map.set(key, {
          profile: { id: key, name: record.assignedTo || key, workEmail: record.employeeEmail || '',
            department: record.department, createdAt: record.assignedDate },
          assignedAssets: [], returnHistory: [],
        });
        map.get(key)?.returnHistory.push({ asset, record });
      }
    }
    return Array.from(map.values());
  }, [assets, customEmployees]);

  const filteredEmployees = useMemo(() => {
    const q = searchQuery.trim().toLowerCase();
    if (!q) return employees;
    return employees.filter(
      ({ profile, assignedAssets }) =>
        profile.name.toLowerCase().includes(q) ||
        profile.workEmail.toLowerCase().includes(q) ||
        (profile.employeeId && profile.employeeId.toLowerCase().includes(q)) ||
        profile.department.toLowerCase().includes(q) ||
        assignedAssets.some((a) => a.tag.toLowerCase().includes(q) || a.serialNumber.toLowerCase().includes(q))
    );
  }, [employees, searchQuery]);

  const selectedEmployeeData = useMemo(() => {
    if (!selectedEmployeeEmail) return null;
    return employees.find(
      (e) => (e.profile.workEmail || e.profile.name).trim().toLowerCase() === selectedEmployeeEmail.toLowerCase()
    ) || null;
  }, [employees, selectedEmployeeEmail]);

  const availableAssets = useMemo(() => {
    return assets.filter((a) => !a.deleted && a.status === 'available' && !a.assignedUser && !a.assignedEmail);
  }, [assets]);

  const saveSelectionAsKit = () => {
    const name = kitName.trim();
    const selected = selectedAssetIds.map(id => availableAssets.find(asset => asset.id === id));
    if (!name || !selected.length || selected.some(asset => !asset)) return;
    if (kits.some(kit => kit.name.toLowerCase() === name.toLowerCase())) {
      setKitMessage(label('A kit with this name already exists.', 'توجد مجموعة بهذا الاسم.'));
      return;
    }
    const next = [...kits, { id: crypto.randomUUID(), name, categories: selected.map(asset => asset!.category) }];
    try {
      localStorage.setItem(kitKey, JSON.stringify(next));
      setKits(next);
      setKitName('');
      setKitMessage(label('Kit saved on this device.', 'تم حفظ المجموعة على هذا الجهاز.'));
    } catch { setKitMessage(label('Could not save this kit.', 'تعذر حفظ المجموعة.')); }
  };
  const applyEquipmentKit = (kit: EquipmentKit) => {
    const { chosen, unavailable } = selectEquipmentForKit(kit, availableAssets);
    setHandoverError('');
    setActiveKit(true);
    if (unavailable.length) {
      setKitMessage(label('Kit unavailable. Missing categories: ', 'المجموعة غير متاحة. الفئات الناقصة: ') + unavailable.join(', '));
      setSelectedAssetIds([]);
      return;
    }
    selectedVersions.current = new Map(availableAssets.filter(asset=>chosen.includes(asset.id)).map(asset=>[asset.id,asset.version || 1]));
    setSelectedAssetIds(chosen);
    setKitMessage(label('Review the devices selected for this kit before signing.', 'راجع الأجهزة المحددة للمجموعة قبل التوقيع.'));
  };

  const handleCreateEmployee = (e: React.FormEvent) => {
    e.preventDefault();
    if (!newName.trim()) {
      setFormError(t('enterEmployeeName'));
      return;
    }
    const profile: EmployeeProfile = {
      id: (newEmail || newName).trim().toLowerCase(),
      employeeId: newEmployeeId.trim() || undefined,
      name: newName.trim(),
      workEmail: newEmail.trim(),
      department: newDept,
      notes: newNotes.trim() || undefined,
      createdAt: new Date().toISOString().slice(0, 10),
    };

    const updated = [...customEmployees.filter((p) => (p.workEmail || p.name).trim().toLowerCase() !== profile.id), profile];
    saveCustomEmployees(updated);
    setNewName('');
    setNewEmail('');
    setNewEmployeeId('');
    setNewNotes('');
    setFormError(null);
    setIsAddModalOpen(false);
    void triggerNativeHaptic('success');
  };

  const handleExecuteHandover = () => {
    if (!selectedEmployeeData || !selectedAssetIds.length) return;
    const { profile } = selectedEmployeeData;
    const now = localDay();
    if (temporary && !validLoanDay(due)) {
      setHandoverError(label('Choose today or a later return date.', 'اختر اليوم أو تاريخًا لاحقًا للإرجاع.')); return;
    }
    const sig = signatureDataUrl;

    const expected = selectedAssetIds.map(id => availableAssets.find(asset => asset.id === id));
    if (expected.some(asset => !asset || selectedVersions.current.get(asset.id) !== (asset.version || 1))) {
      setHandoverError(label('A selected device is unavailable. Review the selection.', 'أحد الأجهزة المحددة غير متاح. راجع الاختيار.'));
      return;
    }
    if ((activeKit || temporary) && !signatureDataUrl) {
      setHandoverError(t('signaturePrompt'));
      return;
    }
    const updates: ITAsset[] = [];
    for (const asset of expected as ITAsset[]) {

      const newRecord: CustodyRecord = {
        id: 'cust_' + Math.random().toString(36).substring(2, 9),
        assignedTo: profile.name,
        employeeEmail: profile.workEmail,
        department: profile.department,
        assignedDate: now,
        signatureDataUrl: sig,
        ...(temporary ? {loanDetails: {isLoan:true, returnByDate:due}} : {}),
        conditionAtHandover: handoverCondition,
        notes: handoverNotes.trim() || undefined,
      };

      const updatedAsset: ITAsset = {
        ...asset,
        status: 'in_use',
        assignedUser: profile.name,
        assignedEmail: profile.workEmail,
        department: profile.department,
        custodyHistory: [newRecord, ...(asset.custodyHistory || [])],
        version: (asset.version || 1) + 1,
        updatedAt: Date.now(),
      };
      updates.push(updatedAsset);
    }
    try { onCommitHandover(updates); }
    catch (error) {
      setHandoverError(error instanceof Error ? error.message : label('Handover failed.', 'تعذر التسليم.'));
      return;
    }
    setIsHandoverOpen(false);
    setSelectedAssetIds([]);
    setHandoverNotes('');
    setSignatureDataUrl('');
    void triggerNativeHaptic('success');
  };

  const handleExecuteReturn = () => {
    if (!selectedEmployeeData || !assetsToReturnIds.length) return;
    const now = new Date().toISOString().slice(0, 10);

    for (const assetId of assetsToReturnIds) {
      const asset = assets.find((a) => a.id === assetId);
      if (!asset || activeLoan(asset) || !selectedEmployeeData.assignedAssets.some(item=>item.id===asset.id)) continue;

      // Update active custody record with returnedDate
      const updatedHistory = (asset.custodyHistory || []).map((rec, idx) => {
        if (idx === 0 && !rec.returnedDate) {
          return { ...rec, returnedDate: now };
        }
        return rec;
      });

      const updatedAsset: ITAsset = {
        ...asset,
        status: 'available',
        assignedUser: undefined,
        assignedEmail: undefined,
        custodyHistory: updatedHistory,
        version: (asset.version || 1) + 1,
        updatedAt: Date.now(),
      };
      onUpdateAsset(updatedAsset);
    }

    setIsReturnOpen(false);
    setAssetsToReturnIds([]);
    void triggerNativeHaptic('success');
  };

  return (
    <div className="flex-1 overflow-y-auto px-4 py-4 pb-6 space-y-5" dir={isRtl ? 'rtl' : 'ltr'}>
      <div className="mx-auto max-w-4xl space-y-5">
        {/* Header & Add Button */}
        <div className="flex items-center justify-between gap-3 flex-wrap">
          <div>
            <h1 className="text-lg font-bold text-[var(--m3-on-surface)] flex items-center gap-2">
              <Users className="w-5 h-5 text-[var(--m3-primary)]" aria-hidden="true" />
              <span>{t('navPeople')}</span>
            </h1>
            <p className="text-xs text-[var(--m3-on-surface-variant)] mt-0.5">
              {t('peopleDirectory')}
            </p>
          </div>

          <button
            type="button"
            onClick={() => {
              void triggerNativeHaptic('tap');
              setIsAddModalOpen(true);
            }}
            className="min-h-[44px] px-4 rounded-full trackora-btn-primary text-xs font-semibold flex items-center gap-1.5"
          >
            <UserPlus className="w-4 h-4" aria-hidden="true" />
            <span>{t('addEmployee')}</span>
          </button>
        </div>

        {/* Search Bar */}
        <div className="relative">
          <Search
            className={`absolute top-1/2 -translate-y-1/2 ${isRtl ? 'right-3.5' : 'left-3.5'} w-4 h-4 text-[var(--m3-on-surface-variant)]`}
            aria-hidden="true"
          />
          <input
            type="text"
            value={searchQuery}
            onChange={(e) => setSearchQuery(e.target.value)}
            placeholder={t('searchPlaceholder')}
            className={`w-full min-h-[48px] text-xs ${
              isRtl ? 'pr-10 pl-9' : 'pl-10 pr-9'
            } rounded-2xl trackora-card text-[var(--m3-on-surface)] placeholder:text-[var(--m3-on-surface-variant)] border border-[var(--m3-outline-variant)] focus:outline-none focus:ring-1 focus:ring-[var(--m3-primary)]`}
          />
          {searchQuery && (
            <button
              type="button"
              onClick={() => setSearchQuery('')}
              className={`absolute top-1/2 -translate-y-1/2 ${isRtl ? 'left-3' : 'right-3'} w-6 h-6 rounded-full flex items-center justify-center text-[var(--m3-on-surface-variant)]`}
            >
              <X className="w-3.5 h-3.5" aria-hidden="true" />
            </button>
          )}
        </div>

        {/* Employee Cards List */}
        <div className="grid grid-cols-1 md:grid-cols-2 gap-3">
          {filteredEmployees.map(({ profile, assignedAssets, returnHistory }) => {
            const key = (profile.workEmail || profile.name).trim().toLowerCase();
            return (
              <div
                key={key}
                onClick={() => {
                  void triggerNativeHaptic('tap');
                  setSelectedEmployeeEmail(key);
                }}
                className="trackora-card rounded-3xl p-4 cursor-pointer hover:border-[var(--m3-primary)] transition-all space-y-3"
              >
                <div className="flex items-start justify-between gap-3">
                  <div className="flex items-center gap-3 min-w-0">
                    <div className="w-10 h-10 rounded-2xl bg-[var(--m3-primary-container)] text-[var(--m3-on-primary-container)] flex items-center justify-center shrink-0 font-bold text-sm">
                      {profile.name.charAt(0).toUpperCase()}
                    </div>
                    <div className="min-w-0">
                      <div className="text-sm font-semibold text-[var(--m3-on-surface)] truncate">
                        {profile.name}
                      </div>
                      <div className="text-xs text-[var(--m3-on-surface-variant)] truncate" dir="ltr">
                        {profile.workEmail || profile.department}
                      </div>
                    </div>
                  </div>
                  <span className="inline-flex items-center px-2.5 py-1 rounded-full text-[11px] font-medium bg-[var(--m3-surface-container)] text-[var(--m3-primary)]">
                    {assignedAssets.length} {t('assignedEquipment').toLowerCase()}
                  </span>
                </div>

                <div className="flex items-center justify-between text-xs text-[var(--m3-on-surface-variant)] pt-2 border-t border-[var(--m3-outline-variant)]">
                  <span>{profile.department}</span>
                  {profile.employeeId && <span className="font-mono">ID: {profile.employeeId}</span>}
                </div>
              </div>
            );
          })}
        </div>

        {!filteredEmployees.length && (
          <div className="text-center py-12 space-y-3 trackora-card rounded-3xl p-8">
            <Users className="w-10 h-10 mx-auto text-[var(--m3-on-surface-subtle)]" aria-hidden="true" />
            <h3 className="text-sm font-bold text-[var(--m3-on-surface)]">{t('noEmployeesTitle')}</h3>
            <p className="text-xs text-[var(--m3-on-surface-variant)] max-w-sm mx-auto">
              {t('noEmployeesSubtitle')}
            </p>
          </div>
        )}
      </div>

      {/* Employee Detail / Workflow Modal */}
      {selectedEmployeeData && (
        <div
          role="dialog"
          aria-modal="true"
          className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-black/60 backdrop-blur-xs"
        >
          <div
            dir={isRtl ? 'rtl' : 'ltr'}
            className="w-full max-w-2xl max-h-[90dvh] rounded-3xl bg-[var(--m3-surface-container-high)] text-[var(--m3-on-surface)] flex flex-col shadow-2xl border border-[var(--m3-outline-variant)] overflow-hidden"
          >
            {/* Modal Header */}
            <div className="h-14 px-6 border-b border-[var(--m3-outline-variant)] flex items-center justify-between shrink-0 bg-[var(--m3-surface-container)]">
              <div className="flex items-center gap-3 min-w-0">
                <div className="w-9 h-9 rounded-2xl bg-[var(--m3-primary)] text-white flex items-center justify-center font-bold">
                  {selectedEmployeeData.profile.name.charAt(0)}
                </div>
                <div className="min-w-0">
                  <h3 className="text-sm font-bold truncate">{selectedEmployeeData.profile.name}</h3>
                  <p className="text-[11px] text-[var(--m3-on-surface-variant)] truncate">{selectedEmployeeData.profile.department}</p>
                </div>
              </div>
              <button
                type="button"
                onClick={() => setSelectedEmployeeEmail(null)}
                className="w-10 h-10 rounded-full flex items-center justify-center hover:bg-[var(--m3-surface-container-highest)] text-[var(--m3-on-surface-variant)]"
              >
                <X className="w-5 h-5" aria-hidden="true" />
              </button>
            </div>

            {/* Modal Body */}
            <div className="p-6 overflow-y-auto space-y-6 text-xs flex-1">
              {/* Quick Actions (Onboard / Handover & Offboard Return) */}
              <div className="flex items-center gap-2 flex-wrap">
                <button
                  type="button"
                  onClick={() => {
                    void triggerNativeHaptic('tap');
                    setSelectedAssetIds([]);
                    setHandoverError('');
                    setKitMessage('');
                    setActiveKit(false);
                    setSignatureDataUrl('');
                    setTemporary(false);
                    setDue('');
                    selectedVersions.current.clear();
                    setIsHandoverOpen(true);
                  }}
                  className="min-h-[44px] px-4 rounded-full trackora-btn-primary text-xs font-semibold flex items-center gap-1.5"
                >
                  <Plus className="w-4 h-4" aria-hidden="true" />
                  <span>{t('onboardEquipment')}</span>
                </button>

                {selectedEmployeeData.assignedAssets.length > 0 && (
                  <button
                    type="button"
                    onClick={() => {
                      void triggerNativeHaptic('tap');
                      setAssetsToReturnIds(selectedEmployeeData.assignedAssets.filter(a => !activeLoan(a)).map(a => a.id));
                      setIsReturnOpen(true);
                    }}
                    className="min-h-[44px] px-4 rounded-full trackora-btn-surface text-xs font-semibold flex items-center gap-1.5"
                  >
                    <RotateCcw className="w-4 h-4" aria-hidden="true" />
                    <span>{t('offboardReturn')}</span>
                  </button>
                )}
              </div>

              {/* Assigned Equipment List */}
              <div className="space-y-3">
                <h4 className="font-bold text-xs uppercase tracking-wider text-[var(--m3-primary)]">
                  {t('assignedEquipment')} ({selectedEmployeeData.assignedAssets.length})
                </h4>
                <div className="space-y-2">
                  {selectedEmployeeData.assignedAssets.map((asset) => (
                    <div key={asset.id} className="rounded-2xl border border-[var(--m3-outline-variant)] p-3.5 flex flex-wrap items-center justify-between gap-3 bg-[var(--m3-surface)]">
                      <div className="flex items-center gap-3 min-w-0">
                        <div className="w-8 h-8 rounded-xl bg-[var(--m3-primary-container)] text-[var(--m3-on-primary-container)] flex items-center justify-center shrink-0">
                          <Laptop className="w-4 h-4" aria-hidden="true" />
                        </div>
                        <div className="min-w-0">
                          <div className="font-mono text-xs font-bold text-[var(--m3-primary)]">
                            {asset.tag} {asset.serialNumber ? `· SN: ${asset.serialNumber}` : ''}
                          </div>
                          <div className="text-xs font-medium truncate mt-0.5">
                            {asset.manufacturer} {asset.model}
                          </div>
                        </div>
                      </div>
                      {activeLoan(asset) && <button type="button" className="trackora-btn-tonal min-h-12 px-3 rounded-full" onClick={()=>onLoan(asset,'return')}>{label('Return loan','إرجاع الإعارة')}</button>}
                      <button
                        type="button"
                        onClick={() => {
                          void triggerNativeHaptic('tap');
                          const rec = (asset.custodyHistory || []).find((r) => !r.returnedDate);
                          setActiveCustodyDocRecord(rec || null);
                          setIsCustodyDocOpen(true);
                        }}
                        className="min-h-[36px] px-3 rounded-xl trackora-btn-surface text-[11px] font-semibold shrink-0 flex items-center gap-1"
                      >
                        <Printer className="w-3.5 h-3.5" aria-hidden="true" />
                        <span>{t('printableCustodyDoc')}</span>
                      </button>
                    </div>
                  ))}
                  {!selectedEmployeeData.assignedAssets.length && (
                    <p className="text-xs text-[var(--m3-on-surface-variant)] py-2 text-center">
                      {t('noCustodyHistory')}
                    </p>
                  )}
                </div>
              </div>

              {/* Return History */}
              {selectedEmployeeData.returnHistory.length > 0 && (
                <div className="space-y-3 pt-4 border-t border-[var(--m3-outline-variant)]">
                  <h4 className="font-bold text-xs uppercase tracking-wider text-[var(--m3-on-surface-variant)]">
                    {t('returnHistory')} ({selectedEmployeeData.returnHistory.length})
                  </h4>
                  <div className="space-y-2">
                    {selectedEmployeeData.returnHistory.map(({ asset, record }, idx) => (
                      <div key={idx} className="rounded-2xl bg-[var(--m3-surface-container)] p-3 flex items-center justify-between gap-3 text-xs">
                        <div>
                          <span className="font-mono font-bold text-[var(--m3-primary)]">{asset.tag}</span>
                          <span className="text-[var(--m3-on-surface-variant)] ml-2">{asset.manufacturer} {asset.model}</span>
                        </div>
                        <div className="text-[11px] text-[var(--m3-on-surface-variant)] font-mono">
                          {record.loanDetails?.isLoan ? <LoanHistory loan={record.loanDetails} /> : record.returnedDate}
                        </div>
                      </div>
                    ))}
                  </div>
                </div>
              )}
            </div>
          </div>
        </div>
      )}

      {/* Add Employee Modal */}
      {isAddModalOpen && (
        <div role="dialog" aria-modal="true" className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-black/60 backdrop-blur-xs">
          <form onSubmit={handleCreateEmployee} dir={isRtl ? 'rtl' : 'ltr'} className="w-full max-w-md rounded-3xl bg-[var(--m3-surface-container-high)] text-[var(--m3-on-surface)] p-6 space-y-4 shadow-xl border border-[var(--m3-outline-variant)]">
            <h3 className="text-base font-bold">{t('addEmployee')}</h3>

            {formError && (
              <div role="alert" className="trackora-form-error rounded-2xl px-4 py-3 text-xs font-medium">
                {formError}
              </div>
            )}

            <div className="space-y-3">
              <div>
                <label className="block text-xs font-semibold mb-1">{t('assigneeName')} *</label>
                <input
                  type="text"
                  value={newName}
                  onChange={(e) => setNewName(e.target.value)}
                  placeholder={t('assigneePlaceholder')}
                  className="w-full min-h-[44px] px-3.5 rounded-xl trackora-field text-xs"
                />
              </div>

              <div>
                <label className="block text-xs font-semibold mb-1">{t('corporateEmail')}</label>
                <input
                  type="email"
                  dir="ltr"
                  value={newEmail}
                  onChange={(e) => setNewEmail(e.target.value)}
                  placeholder={t('emailPlaceholder')}
                  className="w-full min-h-[44px] px-3.5 rounded-xl trackora-field text-xs"
                />
              </div>

              <div>
                <label className="block text-xs font-semibold mb-1">{t('employeeId')}</label>
                <input
                  type="text"
                  value={newEmployeeId}
                  onChange={(e) => setNewEmployeeId(e.target.value)}
                  placeholder="EMP-001"
                  className="w-full min-h-[44px] px-3.5 rounded-xl trackora-field text-xs font-mono"
                />
              </div>

              <div>
                <label className="block text-xs font-semibold mb-1">{t('department')}</label>
                <select
                  value={newDept}
                  onChange={(e) => setNewDept(e.target.value as Department)}
                  className="w-full min-h-[44px] px-3.5 rounded-xl trackora-field text-xs"
                >
                  {DEPARTMENT_CHOICES.map((d) => (
                    <option key={d} value={d}>{d}</option>
                  ))}
                </select>
              </div>
            </div>

            <div className="flex items-center justify-end gap-2 pt-2">
              <button
                type="button"
                onClick={() => setIsAddModalOpen(false)}
                className="min-h-[40px] px-4 rounded-full trackora-btn-surface text-xs font-semibold"
              >
                {t('cancel')}
              </button>
              <button
                type="submit"
                className="min-h-[40px] px-5 rounded-full trackora-btn-primary text-xs font-semibold"
              >
                {t('save')}
              </button>
            </div>
          </form>
        </div>
      )}

      {/* Handover / Onboard Multiple Assets Modal */}
      {isHandoverOpen && selectedEmployeeData && (
        <div role="dialog" aria-modal="true" className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-black/60 backdrop-blur-xs">
          <div dir={isRtl ? 'rtl' : 'ltr'} className="w-full max-w-xl max-h-[90dvh] rounded-3xl bg-[var(--m3-surface-container-high)] text-[var(--m3-on-surface)] flex flex-col p-6 space-y-4 shadow-xl border border-[var(--m3-outline-variant)] overflow-hidden">
            <h3 className="text-base font-bold">{t('onboardEquipment')} - {selectedEmployeeData.profile.name}</h3>

            <div className="space-y-3 overflow-y-auto flex-1 text-xs">
              <div>
                <details className="trackora-card mb-3 rounded-2xl p-3">
                  <summary className="cursor-pointer font-semibold">{label('Equipment kits', 'مجموعات الأجهزة')}</summary>
                  <p className="my-2 text-xs">{label('Kits reuse the categories in your current selection and are stored on this device.', 'تستخدم المجموعات فئات الأجهزة المحددة وتُحفظ على هذا الجهاز.')}</p>
                  <div className="space-y-2">{kits.map(kit => <button key={kit.id} type="button" className="trackora-btn-tonal block min-h-12 w-full rounded-xl px-3 text-start" onClick={() => applyEquipmentKit(kit)}>{kit.name} · {kit.categories.join(' + ')}</button>)}</div>
                  <label className="mt-3 block">{label('New kit name', 'اسم المجموعة الجديدة')}<input className="trackora-field mt-1 block min-h-12 w-full rounded-xl px-3" maxLength={80} value={kitName} onChange={event => setKitName(event.target.value)} /></label>
                  <button type="button" className="trackora-btn-tonal mt-2 min-h-12 rounded-full px-4 disabled:opacity-50" disabled={!kitName.trim() || !selectedAssetIds.length} onClick={saveSelectionAsKit}>{label('Save selected devices as kit', 'حفظ الأجهزة المحددة كمجموعة')}</button>
                </details>
                <p role="status">{kitMessage}</p>

                <label className="block font-semibold mb-1.5">{t('selectAssetsToAssign')} ({availableAssets.length} available)</label>
                <div className="max-h-48 overflow-y-auto space-y-1.5 border border-[var(--m3-outline-variant)] rounded-2xl p-2 bg-[var(--m3-surface)]">
                  {availableAssets.map((asset) => {
                    const checked = selectedAssetIds.includes(asset.id);
                    return (
                      <label key={asset.id} className="flex items-center gap-2.5 p-2 rounded-xl hover:bg-[var(--m3-surface-container)] cursor-pointer">
                        <input
                          type="checkbox"
                          checked={checked}
                          onChange={(e) => {
                            if (e.target.checked) {
                          selectedVersions.current.set(asset.id, asset.version || 1);
                          setSelectedAssetIds([...selectedAssetIds, asset.id]);
                        }
                            else setSelectedAssetIds(selectedAssetIds.filter((id) => id !== asset.id));
                          }}
                          className="w-4 h-4 rounded text-[var(--m3-primary)]"
                        />
                        <span className="font-mono font-bold text-[var(--m3-primary)]">{asset.tag}</span>
                        <span className="truncate">{asset.manufacturer} {asset.model}</span>
                      </label>
                    );
                  })}
                </div>
              </div>

              <div>
                <label className="block font-semibold mb-1">{t('condition')}</label>
                <select
                  value={handoverCondition}
                  onChange={(e) => setHandoverCondition(e.target.value as any)}
                  className="w-full min-h-[40px] px-3 rounded-xl trackora-field text-xs"
                >
                  <option value="Brand New">{t('condBrandNew')}</option>
                  <option value="Excellent">{t('condExcellent')}</option>
                  <option value="Good">{t('condGood')}</option>
                  <option value="Fair">{t('condFair')}</option>
                </select>
              </div>

              <div>
                <label className="block font-semibold mb-1">{t('handoverNotes')}</label>
                <input
                  type="text"
                  value={handoverNotes}
                  onChange={(e) => setHandoverNotes(e.target.value)}
                  placeholder={t('handoverNotesPlaceholder')}
                  className="w-full min-h-[40px] px-3 rounded-xl trackora-field text-xs"
                />
              </div>

              <label className="flex min-h-12 items-center gap-3 text-sm font-semibold">
                <input type="checkbox" checked={temporary} onChange={event=>setTemporary(event.target.checked)} />
                {label('Temporary loan','إعارة مؤقتة')}
              </label>
              {temporary && <label className="block text-sm">{label('Return by','موعد الإرجاع')}
                <input type="date" min={localDay()} value={due} onChange={event=>setDue(event.target.value)} className="trackora-field block w-full min-h-12 rounded-2xl px-3" />
              </label>}
              <LoanSignature label={t('signaturePrompt')} clear={t('clearSignature')} onChange={setSignatureDataUrl} />
              {handoverError && <p role="alert" className="text-sm text-[var(--m3-error)]">{handoverError}</p>}
            </div>

            <div className="flex items-center justify-end gap-2 pt-2">
              <button
                type="button"
                onClick={() => setIsHandoverOpen(false)}
                className="min-h-[40px] px-4 rounded-full trackora-btn-surface text-xs font-semibold"
              >
                {t('cancel')}
              </button>
              <button
                type="button"
                disabled={!selectedAssetIds.length}
                onClick={handleExecuteHandover}
                className="min-h-[40px] px-5 rounded-full trackora-btn-primary text-xs font-semibold disabled:opacity-50"
              >
                {t('confirmHandover')}
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Offboard Return Modal */}
      {isReturnOpen && selectedEmployeeData && (
        <div role="dialog" aria-modal="true" className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-black/60 backdrop-blur-xs">
          <div dir={isRtl ? 'rtl' : 'ltr'} className="w-full max-w-md rounded-3xl bg-[var(--m3-surface-container-high)] text-[var(--m3-on-surface)] p-6 space-y-4 shadow-xl border border-[var(--m3-outline-variant)]">
            <h3 className="text-base font-bold">{t('offboardReturn')} - {selectedEmployeeData.profile.name}</h3>
            <p className="text-xs text-[var(--m3-on-surface-variant)]">{t('selectAssetsToReturn')}</p>

            <div className="space-y-2 max-h-60 overflow-y-auto">
              {selectedEmployeeData.assignedAssets.map((asset) => {
                if (activeLoan(asset)) return <button key={asset.id} type="button" className="trackora-btn-tonal min-h-12 rounded-2xl w-full px-3" onClick={()=>{setIsReturnOpen(false); onLoan(asset,'return');}}>
                  {asset.tag} · {label('Sign return','توقيع الإرجاع')}
                </button>;
                const checked = assetsToReturnIds.includes(asset.id);
                return (
                  <label key={asset.id} className="flex items-center gap-2.5 p-2.5 rounded-2xl bg-[var(--m3-surface)] cursor-pointer">
                    <input
                      type="checkbox"
                      checked={checked}
                      onChange={(e) => {
                        if (e.target.checked) setAssetsToReturnIds([...assetsToReturnIds, asset.id]);
                        else setAssetsToReturnIds(assetsToReturnIds.filter((id) => id !== asset.id));
                      }}
                      className="w-4 h-4 rounded text-[var(--m3-primary)]"
                    />
                    <span className="font-mono text-xs font-bold text-[var(--m3-primary)]">{asset.tag}</span>
                    <span className="text-xs truncate">{asset.manufacturer} {asset.model}</span>
                  </label>
                );
              })}
            </div>

            <div className="flex items-center justify-end gap-2 pt-2">
              <button
                type="button"
                onClick={() => setIsReturnOpen(false)}
                className="min-h-[40px] px-4 rounded-full trackora-btn-surface text-xs font-semibold"
              >
                {t('cancel')}
              </button>
              <button
                type="button"
                disabled={!assetsToReturnIds.length}
                onClick={handleExecuteReturn}
                className="min-h-[40px] px-5 rounded-full trackora-btn-primary text-xs font-semibold disabled:opacity-50"
              >
                {t('returnToStock')}
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Custody Document Modal */}
      {isCustodyDocOpen && selectedEmployeeData && (
        <CustodyDocumentModal
          isOpen={isCustodyDocOpen}
          onClose={() => setIsCustodyDocOpen(false)}
          employeeName={selectedEmployeeData.profile.name}
          employeeEmail={selectedEmployeeData.profile.workEmail}
          department={selectedEmployeeData.profile.department}
          assets={selectedEmployeeData.assignedAssets}
          custodyRecord={activeCustodyDocRecord}
        />
      )}
    </div>
  );
};
