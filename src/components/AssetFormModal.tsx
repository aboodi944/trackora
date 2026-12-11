import React, { useState } from 'react';
import { createPortal } from 'react-dom';
import { X } from 'lucide-react';
import type { ITAsset, AssetCategory, AssetStatus } from '../types/asset';
import { useLanguage } from '../i18n/LanguageContext';

interface AssetFormModalProps {
  isOpen: boolean;
  onClose: () => void;
  onSave: (assetData: Partial<ITAsset>) => void;
  initialAsset?: ITAsset | null;
  initialTag?: string | null;
}

const categories = [["laptop","Laptop"],["desktop","Workstation"],["server","Server"],["network","Network Switch"],["monitor","Display / Monitor"],["mobile","Mobile / Tablet"],["peripheral","Peripheral"]];
const statuses = [["available","Available in Stock"],["in_use","In Use / Assigned"],["maintenance","Under Repair"],["reserved","Reserved Staging"],["retired","Disposed / Retired"]];
const control = 'select-text [-webkit-user-select:text] placeholder:text-slate-400 [@media(prefers-color-scheme:light)]:placeholder:text-slate-500 w-full min-w-0 rounded-xl border border-[var(--m3-outline-variant)] bg-[var(--m3-surface-container)] px-4 py-3 text-base text-slate-100 [@media(prefers-color-scheme:light)]:text-slate-900 outline-none focus:ring-2 focus:ring-blue-500';

function Field({ label, children }: { label: string; children: React.ReactNode }) {
  return <label className="grid gap-1.5 text-sm font-medium">{label}{children}</label>;
}

function ChoiceField({ label, name, options, initialValue }: {
  label: string;
  name: string;
  options: string[][];
  initialValue: string;
}) {
  const [value, setValue] = useState(initialValue);
  return (
    <details className="rounded-xl border border-[var(--m3-outline-variant)] p-4">
      <summary className="cursor-pointer text-sm font-medium">
        {label} · {options.find(([option]) => option === value)?.[1]}
      </summary>
      <fieldset aria-label={label} className="mt-2 grid">
        {options.map(([option, description]) => (
          <label key={option} className="flex min-h-12 items-center gap-3">
            <input type="radio" name={name} value={option} checked={value === option}
              onChange={() => setValue(option)} className="size-5 accent-blue-600" />
            {description}
          </label>
        ))}
      </fieldset>
    </details>
  );
}

export function AssetFormModal({ isOpen, ...props }: AssetFormModalProps) {
  if (!isOpen) return null;
  return createPortal(
    <AssetForm key={props.initialAsset?.id ?? props.initialTag ?? 'new'} {...props} />,
    document.body,
  );
}

function AssetForm({ onClose, onSave, initialAsset: asset, initialTag }: Omit<AssetFormModalProps, 'isOpen'>) {
  const { t, isRtl } = useLanguage();
  const [tag] = useState(() => asset?.tag ?? (initialTag || `AST-${Math.floor(10000 + Math.random() * 90000)}`));
  const [error, setError] = useState('');
  const title = asset ? 'Edit Hardware Profile' : t('addAsset');

  function submit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    const read = (name: string) => String(form.get(name) ?? '').trim();
    const tag = read('tag').toUpperCase();
    const serialNumber = read('serialNumber').toUpperCase();
    const manufacturer = read('manufacturer');
    const model = read('model');
    if (!tag || !serialNumber || !manufacturer || !model) {
      setError('Enter an asset tag, serial number, manufacturer, and model.');
      return;
    }
    const purchaseDate = asset?.purchaseDate ?? new Date().toISOString().slice(0, 10);
    onSave({
      tag, serialNumber, manufacturer, model, purchaseDate,
      category: read('category') as AssetCategory,
      status: read('status') as AssetStatus,
      location: read('location'),
      purchaseCost: Number(read('purchaseCost')),
      residualValue: Number(read('residualValue')),
      lifespanMonths: Number(read('lifespanMonths')) || 36,
      warrantyExpires: read('warrantyExpires') || purchaseDate,
      processor: read('processor'),
      ram: read('ram'),
      storage: read('storage'),
      operatingSystem: read('operatingSystem'),
      notes: read('notes'),
      assignedUser: asset?.assignedUser,
      department: asset?.department,
    });
    onClose();
  }

  return (
    <section role="dialog" aria-modal="true" aria-labelledby="asset-form-title" dir={isRtl ? 'rtl' : 'ltr'}
      className="fixed inset-0 z-[100] overflow-y-auto overscroll-contain select-text bg-[var(--m3-surface)] text-slate-100 [@media(prefers-color-scheme:light)]:text-slate-900">
      <header className="border-b border-[var(--m3-outline-variant)] bg-[var(--m3-surface-container)] pt-[env(safe-area-inset-top)]">
        <div className="mx-auto flex min-h-16 max-w-xl items-center justify-between gap-4 px-5">
          <h2 id="asset-form-title" className="text-xl font-semibold">{title}</h2>
          <button type="button" onClick={onClose} aria-label={t('close')} className="grid size-12 place-items-center rounded-full"><X /></button>
        </div>
      </header>
      <form onSubmit={submit} className="mx-auto grid max-w-xl gap-4 px-5 pt-5 pb-[max(24px,env(safe-area-inset-bottom))]">
        <Field label="Manufacturer *"><input className={control} name="manufacturer" defaultValue={asset?.manufacturer} placeholder="e.g. Dell" required /></Field>
        <Field label="Model name *"><input className={control} name="model" defaultValue={asset?.model} placeholder="e.g. Latitude 5450" required /></Field>
        <Field label="Asset barcode tag *"><input className={control} name="tag" dir="ltr" defaultValue={tag} autoCapitalize="characters" spellCheck={false} required /></Field>
        <Field label="Manufacturer serial number *"><input className={control} name="serialNumber" dir="ltr" defaultValue={asset?.serialNumber} autoCapitalize="characters" spellCheck={false} required /></Field>
        <ChoiceField label="Category" name="category" options={categories} initialValue={asset?.category ?? 'laptop'} />
        <ChoiceField label="Status" name="status" options={statuses} initialValue={asset?.status ?? 'available'} />
        <Field label="Location"><input className={control} name="location" defaultValue={asset?.location} /></Field>
        <details className="rounded-xl border border-[var(--m3-outline-variant)] p-4">
          <summary className="cursor-pointer font-medium">Purchase and warranty</summary>
          <div className="mt-4 grid gap-4">
            <Field label="Purchase price ($)"><input className={control} name="purchaseCost" type="number" min="0" step="any" defaultValue={asset?.purchaseCost} /></Field>
            <Field label="Salvage value ($)"><input className={control} name="residualValue" type="number" min="0" step="any" defaultValue={asset?.residualValue} /></Field>
            <Field label="Lifespan (months)"><input className={control} name="lifespanMonths" type="number" min="1" defaultValue={asset?.lifespanMonths ?? 36} /></Field>
            <Field label="Warranty expires"><input className={control} name="warrantyExpires" type="text" dir="ltr" placeholder="YYYY-MM-DD" pattern="[0-9]{4}-[0-9]{2}-[0-9]{2}" defaultValue={asset?.warrantyExpires?.slice(0, 10)} /></Field>
          </div>
        </details>
        <details className="rounded-xl border border-[var(--m3-outline-variant)] p-4">
          <summary className="cursor-pointer font-medium">Hardware specifications</summary>
          <div className="mt-4 grid gap-4">
            <Field label="Processor"><input className={control} name="processor" defaultValue={asset?.processor} /></Field>
            <Field label="RAM"><input className={control} name="ram" defaultValue={asset?.ram} /></Field>
            <Field label="Storage"><input className={control} name="storage" defaultValue={asset?.storage} /></Field>
            <Field label="Operating system"><input className={control} name="operatingSystem" defaultValue={asset?.operatingSystem} /></Field>
          </div>
        </details>
        <Field label="Notes"><textarea className={control} name="notes" rows={3} defaultValue={asset?.notes} /></Field>
        {error && <p role="alert" className="text-sm text-red-500">{error}</p>}
        <button type="submit" className="min-h-12 rounded-full bg-blue-700 px-5 font-semibold text-white">
          {asset ? 'Save changes' : 'Register asset'}
        </button>
      </form>
    </section>
  );
}
