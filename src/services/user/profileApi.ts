import { parseJsonEnvelope, requestWithCsrf } from '../auth/authApi';

export interface StudentProfile {
  userId: number;
  email: string;
  fullName: string;
  mssv: string | null;
  majorName: string | null;
  facultyName: string | null;
  academicYear: number | null;
  advisorName: string | null;
  profileSelfDeclared: boolean;
  identityNote: string;
  updatedAt: string;
}

export interface UpdateStudentProfileInput {
  fullName: string;
  mssv?: string;
  majorName?: string;
  facultyName?: string;
  academicYear?: number | null;
  advisorName?: string;
}

export interface ResearchGroup {
  id: number;
  ownerUserId: number;
  isOwner: boolean;
  name: string;
  majorName: string | null;
  academicYear: number | null;
  advisorName: string | null;
  description: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface UpsertResearchGroupInput {
  name: string;
  majorName?: string;
  academicYear?: number | null;
  advisorName?: string;
  description?: string;
}

export async function fetchMyProfile(): Promise<StudentProfile> {
  const response = await fetch('/api/users/me/profile', {
    method: 'GET',
    credentials: 'same-origin',
  });
  const envelope = await parseJsonEnvelope<StudentProfile>(response);
  return envelope.data as StudentProfile;
}

export async function updateMyProfile(
  input: UpdateStudentProfileInput
): Promise<{ profile: StudentProfile; message: string }> {
  const envelope = await requestWithCsrf<StudentProfile>('PUT', '/api/users/me/profile', input);
  return {
    profile: envelope.data as StudentProfile,
    message: envelope.message,
  };
}

export async function fetchMyGroups(): Promise<ResearchGroup[]> {
  const response = await fetch('/api/groups', {
    method: 'GET',
    credentials: 'same-origin',
  });
  const envelope = await parseJsonEnvelope<ResearchGroup[]>(response);
  return (envelope.data as ResearchGroup[]) || [];
}

export async function createResearchGroup(
  input: UpsertResearchGroupInput
): Promise<{ group: ResearchGroup; message: string }> {
  const envelope = await requestWithCsrf<ResearchGroup>('POST', '/api/groups', input);
  return {
    group: envelope.data as ResearchGroup,
    message: envelope.message,
  };
}

export async function updateResearchGroup(
  groupId: number,
  input: UpsertResearchGroupInput
): Promise<{ group: ResearchGroup; message: string }> {
  const envelope = await requestWithCsrf<ResearchGroup>('PUT', `/api/groups/${groupId}`, input);
  return {
    group: envelope.data as ResearchGroup,
    message: envelope.message,
  };
}

export async function deleteResearchGroup(groupId: number): Promise<{ message: string }> {
  const envelope = await requestWithCsrf<{ deleted: boolean; id: number }>(
    'DELETE',
    `/api/groups/${groupId}`
  );
  return { message: envelope.message };
}
