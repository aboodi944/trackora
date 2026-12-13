import { Department } from './asset';

export interface EmployeeProfile {
  id: string; // normalized email or unique ID
  employeeId?: string; // optional company employee ID
  name: string;
  workEmail: string;
  department: Department;
  notes?: string;
  createdAt: string;
}

export interface EmployeeWithAssignedAssets {
  profile: EmployeeProfile;
  assignedAssets: any[];
  returnHistory: any[];
}
