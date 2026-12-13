export type AssetStatus = 
  | 'in_use' 
  | 'available' 
  | 'maintenance' 
  | 'reserved' 
  | 'retired' 
  | 'missing';

export type AssetCategory = 
  | 'laptop' 
  | 'desktop' 
  | 'server' 
  | 'network' 
  | 'monitor' 
  | 'mobile' 
  | 'peripheral' | (string & {});

export type Department = 
  | 'Engineering' 
  | 'Product & Design' 
  | 'Sales & Marketing' 
  | 'Finance & Legal' 
  | 'IT & Infrastructure' 
  | 'Executive' 
  | 'Operations' | (string & {});

export interface MaintenanceLog {
  id: string;
  date: string;
  issue: string;
  technician: string;
  cost: number;
  status: 'open' | 'in_progress' | 'resolved';
  notes?: string;
  resolvedDate?: string;
  activity?: RepairEvent[];
}

export interface RepairEvent {
  date: string;
  technician: string;
  cost: number;
  status: MaintenanceLog['status'];
  note: string;
}

export interface RepairInput {
  ticketId?: string;
  issue: string;
  technician: string;
  cost: string;
  status: MaintenanceLog['status'];
  note: string;
  release: boolean;
}

export interface LoanExtension {
  extendedAt: string;
  oldDate: string;
  newDate: string;
  reason: string;
}

export interface LoanDetails {
  isLoan: boolean;
  returnByDate: string; // YYYY-MM-DD
  extensions?: LoanExtension[];
  returnSignatureDataUrl?: string;
  returnCondition?: 'Brand New' | 'Excellent' | 'Good' | 'Fair' | 'Damaged';
  returnNotes?: string;
  returnedAt?: string;
}

export interface CustodyRecord {
  id: string;
  assignedTo: string;
  employeeEmail: string;
  department: Department;
  assignedDate: string;
  returnedDate?: string;
  signatureDataUrl?: string; // Digital signature
  conditionAtHandover: 'Brand New' | 'Excellent' | 'Good' | 'Fair';
  notes?: string;
  loanDetails?: LoanDetails;
}

export interface SyncMetadata {
  ownerUid?: string;
  version?: number;
  updatedAt?: number;
  updatedByDevice?: string;
  deleted?: boolean;
  deletedAt?: number | null;
  conflictCopyOf?: string;
  conflictDetectedAt?: number;
}

export type SyncPhase =
  | 'signed_out'
  | 'idle'
  | 'syncing'
  | 'synced'
  | 'offline'
  | 'retrying'
  | 'conflict'
  | 'error';

export interface SyncStatusInfo {
  phase: SyncPhase;
  pendingCount: number;
  conflictCount: number;
  lastSyncedAt: number | null;
  errorMessage: string | null;
  nextRetryAt?: number | null;
}

export interface Reservation {
  id: string;
  kind: 'employee' | 'department';
  recipient: string;
  pickup: string;
  due: string;
  state: 'booked' | 'cancelled' | 'issued';
  custodyId?: string;
}

export type ReservationAction =
  | { action: 'create'; kind: Reservation['kind']; recipient: string; pickup: string; due: string }
  | { action: 'reschedule'; id: string; pickup: string; due: string }
  | { action: 'cancel'; id: string };

export interface ITAsset extends SyncMetadata {
  reservations?: Reservation[];
  id: string;
  tag: string;
  serialNumber: string;
  model: string;
  manufacturer: string;
  category: AssetCategory;
  status: AssetStatus;
  location: string;
  assignedUser?: string;
  assignedEmail?: string;
  department?: Department;
  purchaseDate: string; // YYYY-MM-DD
  purchaseCost: number;
  residualValue: number; // salvage value
  lifespanMonths: number;
  warrantyExpires: string; // YYYY-MM-DD
  processor?: string;
  ram?: string;
  storage?: string;
  operatingSystem?: string;
  macAddress?: string;
  ipAddress?: string;
  notes?: string;
  lastAuditedDate?: string;
  maintenanceHistory: MaintenanceLog[];
  custodyHistory: CustodyRecord[];
}

export interface SoftwareLicense extends SyncMetadata {
  id: string;
  name: string;
  vendor: string;
  category: 'Productivity' | 'Security' | 'DevOps' | 'Design' | 'Infrastructure';
  totalSeats: number;
  usedSeats: number;
  annualCost: number;
  renewalDate: string;
  licenseKey: string;
  assignedUsers: string[];
}

export interface AuditSession {
  id: string;
  startedAt: string;
  completedAt?: string;
  location: string;
  scannedTagIds: string[];
  totalExpected: number;
  verifiedCount: number;
  missingCount: number;
  status: 'active' | 'completed';
}

export type PricingTier = 'starter' | 'pro' | 'enterprise';
