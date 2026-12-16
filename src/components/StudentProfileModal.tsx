import React, { useEffect, useId, useRef, useState } from 'react';
import {
  AlertCircle,
  CheckCircle2,
  FolderPlus,
  Pencil,
  Trash2,
  UserCog,
  Users,
  X,
} from 'lucide-react';
import { AuthApiError, AuthSessionUser } from '../services/auth/authApi';
import {
  ResearchGroup,
  StudentProfile,
  createResearchGroup,
  deleteResearchGroup,
  fetchMyGroups,
  fetchMyProfile,
  updateMyProfile,
  updateResearchGroup,
} from '../services/user/profileApi';

interface StudentProfileModalProps {
  isOpen: boolean;
  onClose: () => void;
  sessionUser: AuthSessionUser | null;
  onProfileUpdated: (user: AuthSessionUser) => void;
  onSessionExpired: () => void;
}

type ActiveTab = 'profile' | 'groups';

export const StudentProfileModal: React.FC<StudentProfileModalProps> = ({
  isOpen,
  onClose,
  sessionUser,
  onProfileUpdated,
  onSessionExpired,
}) => {
  const dialogRef = useRef<HTMLDialogElement>(null);
  const fullNameInputRef = useRef<HTMLInputElement>(null);
  const groupNameInputRef = useRef<HTMLInputElement>(null);

  const titleId = useId();
  const profileTabId = useId();
  const groupsTabId = useId();
  const profilePanelId = useId();
  const groupsPanelId = useId();

  const fullNameId = useId();
  const mssvId = useId();
  const majorId = useId();
  const facultyId = useId();
  const academicYearId = useId();
  const advisorId = useId();

  const groupNameId = useId();
  const groupMajorId = useId();
  const groupYearId = useId();
  const groupAdvisorId = useId();
  const groupDescId = useId();

  const [activeTab, setActiveTab] = useState<ActiveTab>('profile');
  const [loading, setLoading] = useState(false);
  const [savingProfile, setSavingProfile] = useState(false);
  const [savingGroup, setSavingGroup] = useState(false);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);
  const [statusMessage, setStatusMessage] = useState<string | null>(null);

  const [identityNote, setIdentityNote] = useState<string>(
    'Thông tin hồ sơ do sinh viên tự khai, không phải xác nhận tình trạng đang học hay ngành học từ HCMUE.'
  );
  const [fullName, setFullName] = useState('');
  const [mssv, setMssv] = useState('');
  const [majorName, setMajorName] = useState('');
  const [facultyName, setFacultyName] = useState('');
  const [academicYear, setAcademicYear] = useState<string>('');
  const [advisorName, setAdvisorName] = useState('');

  const [groups, setGroups] = useState<ResearchGroup[]>([]);
  const [editingGroupId, setEditingGroupId] = useState<number | null>(null);
  const [groupName, setGroupName] = useState('');
  const [groupMajorName, setGroupMajorName] = useState('');
  const [groupAcademicYear, setGroupAcademicYear] = useState<string>('');
  const [groupAdvisorName, setGroupAdvisorName] = useState('');
  const [groupDescription, setGroupDescription] = useState('');
  const [confirmDeleteId, setConfirmDeleteId] = useState<number | null>(null);

  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog) return;

    if (isOpen && !dialog.open) {
      dialog.showModal();
    } else if (!isOpen && dialog.open) {
      dialog.close();
    }
  }, [isOpen]);

  // Fallback light-dismiss for browsers without native <dialog closedby="any">
  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog || 'closedBy' in HTMLDialogElement.prototype) return;

    const isOutside = (e: PointerEvent) => {
      const rect = dialog.getBoundingClientRect();
      return (
        e.clientX < rect.left ||
        e.clientX > rect.right ||
        e.clientY < rect.top ||
        e.clientY > rect.bottom
      );
    };

    let pressedOutside = false;
    const onPointerDown = (e: PointerEvent) => {
      pressedOutside = isOutside(e);
    };
    const onPointerUp = (e: PointerEvent) => {
      if (pressedOutside && isOutside(e)) {
        dialog.close();
      }
      pressedOutside = false;
    };

    dialog.addEventListener('pointerdown', onPointerDown);
    dialog.addEventListener('pointerup', onPointerUp);
    return () => {
      dialog.removeEventListener('pointerdown', onPointerDown);
      dialog.removeEventListener('pointerup', onPointerUp);
    };
  }, []);

  const applyProfileToForm = (profile: StudentProfile) => {
    setFullName(profile.fullName || '');
    setMssv(profile.mssv || '');
    setMajorName(profile.majorName || '');
    setFacultyName(profile.facultyName || '');
    setAcademicYear(profile.academicYear ? String(profile.academicYear) : '');
    setAdvisorName(profile.advisorName || '');
    if (profile.identityNote) {
      setIdentityNote(profile.identityNote);
    }
  };

  useEffect(() => {
    if (!isOpen || !sessionUser) return;

    let cancelled = false;
    setLoading(true);
    setErrorMessage(null);
    setStatusMessage(null);

    Promise.all([fetchMyProfile(), fetchMyGroups()])
      .then(([profile, ownedGroups]) => {
        if (cancelled) return;
        applyProfileToForm(profile);
        setGroups(ownedGroups);
      })
      .catch((err) => {
        if (cancelled) return;
        if (err instanceof AuthApiError) {
          if (err.status === 401) {
            onSessionExpired();
          }
          setErrorMessage(err.message);
        } else {
          setErrorMessage('Không thể tải dữ liệu hồ sơ và nhóm nghiên cứu.');
        }
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });

    return () => {
      cancelled = true;
    };
  }, [isOpen, sessionUser?.userId]);

  const handleDialogClose = () => {
    const dialog = dialogRef.current;
    if (dialog) {
      dialog.returnValue = '';
    }
    setConfirmDeleteId(null);
    onClose();
  };

  const resetGroupForm = () => {
    setEditingGroupId(null);
    setGroupName('');
    setGroupMajorName('');
    setGroupAcademicYear('');
    setGroupAdvisorName('');
    setGroupDescription('');
  };

  const handleSaveProfile = async (e: React.FormEvent<HTMLFormElement>) => {
    e.preventDefault();
    const trimmedName = fullName.trim();
    if (trimmedName.length < 2) {
      setErrorMessage('Họ và tên tự khai phải có ít nhất 2 ký tự.');
      fullNameInputRef.current?.focus();
      return;
    }

    setSavingProfile(true);
    setErrorMessage(null);
    setStatusMessage(null);

    try {
      const parsedYear = academicYear ? Number(academicYear) : null;
      const { profile, message } = await updateMyProfile({
        fullName: trimmedName,
        mssv: mssv.trim() || undefined,
        majorName: majorName.trim() || undefined,
        facultyName: facultyName.trim() || undefined,
        academicYear: parsedYear,
        advisorName: advisorName.trim() || undefined,
      });

      applyProfileToForm(profile);
      setStatusMessage(message);

      if (sessionUser) {
        onProfileUpdated({
          ...sessionUser,
          fullName: profile.fullName,
          mssv: profile.mssv,
          academicYear: profile.academicYear,
          facultyName: profile.facultyName,
          majorName: profile.majorName,
          advisorName: profile.advisorName,
          profileSelfDeclared: profile.profileSelfDeclared,
        });
      }
    } catch (err) {
      if (err instanceof AuthApiError) {
        if (err.status === 401) {
          onSessionExpired();
        }
        setErrorMessage(err.message);
      } else {
        setErrorMessage('Không thể cập nhật hồ sơ sinh viên.');
      }
    } finally {
      setSavingProfile(false);
    }
  };

  const handleEditGroup = (group: ResearchGroup) => {
    setEditingGroupId(group.id);
    setGroupName(group.name);
    setGroupMajorName(group.majorName || '');
    setGroupAcademicYear(group.academicYear ? String(group.academicYear) : '');
    setGroupAdvisorName(group.advisorName || '');
    setGroupDescription(group.description || '');
    setConfirmDeleteId(null);
    setErrorMessage(null);
    setStatusMessage(null);
    requestAnimationFrame(() => groupNameInputRef.current?.focus());
  };

  const handleSaveGroup = async (e: React.FormEvent<HTMLFormElement>) => {
    e.preventDefault();
    const trimmedName = groupName.trim();
    if (trimmedName.length < 2) {
      setErrorMessage('Tên nhóm nghiên cứu phải có ít nhất 2 ký tự.');
      groupNameInputRef.current?.focus();
      return;
    }

    setSavingGroup(true);
    setErrorMessage(null);
    setStatusMessage(null);

    try {
      const payload = {
        name: trimmedName,
        majorName: groupMajorName.trim() || undefined,
        academicYear: groupAcademicYear ? Number(groupAcademicYear) : null,
        advisorName: groupAdvisorName.trim() || undefined,
        description: groupDescription.trim() || undefined,
      };

      if (editingGroupId !== null) {
        const { group, message } = await updateResearchGroup(editingGroupId, payload);
        setGroups((prev) => prev.map((item) => (item.id === group.id ? group : item)));
        setStatusMessage(message);
      } else {
        const { group, message } = await createResearchGroup(payload);
        setGroups((prev) => [group, ...prev]);
        setStatusMessage(message);
      }
      resetGroupForm();
    } catch (err) {
      if (err instanceof AuthApiError) {
        if (err.status === 401) {
          onSessionExpired();
        }
        setErrorMessage(err.message);
      } else {
        setErrorMessage('Không thể lưu nhóm nghiên cứu.');
      }
    } finally {
      setSavingGroup(false);
    }
  };

  const handleDeleteGroup = async (groupId: number) => {
    setSavingGroup(true);
    setErrorMessage(null);
    setStatusMessage(null);

    try {
      const { message } = await deleteResearchGroup(groupId);
      setGroups((prev) => prev.filter((item) => item.id !== groupId));
      if (editingGroupId === groupId) {
        resetGroupForm();
      }
      setConfirmDeleteId(null);
      setStatusMessage(message);
    } catch (err) {
      if (err instanceof AuthApiError) {
        if (err.status === 401) {
          onSessionExpired();
        }
        setErrorMessage(err.message);
      } else {
        setErrorMessage('Không thể xóa nhóm nghiên cứu.');
      }
    } finally {
      setSavingGroup(false);
    }
  };

  return (
    <dialog
      ref={dialogRef}
      {...({ closedby: 'any' } as Record<string, string>)}
      aria-labelledby={titleId}
      onClose={handleDialogClose}
      className="m-auto w-[min(94vw,42rem)] max-h-[90vh] overflow-y-auto rounded-2xl border border-slate-200 bg-white p-0 text-slate-900 shadow-2xl"
    >
      <div className="sticky top-0 z-10 flex items-start justify-between gap-4 border-b border-slate-200 bg-white px-6 py-4">
        <div className="flex items-center gap-2.5">
          <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-lg bg-indigo-950 text-amber-400">
            <UserCog className="h-5 w-5" aria-hidden="true" />
          </div>
          <div>
            <h1 id={titleId} className="text-lg font-bold text-slate-900 leading-tight">
              Hồ sơ tự khai &amp; Nhóm nghiên cứu
            </h1>
            <p className="text-xs text-slate-500">
              {sessionUser ? sessionUser.email : 'Chưa đăng nhập'} · Quyền sửa chỉ thuộc chủ sở hữu
            </p>
          </div>
        </div>
        <button
          type="button"
          onClick={onClose}
          aria-label="Đóng hộp thoại hồ sơ và nhóm"
          className="rounded-lg p-1.5 text-slate-400 hover:bg-slate-100 hover:text-slate-700 focus-visible:outline-2 focus-visible:outline-indigo-600"
        >
          <X className="h-5 w-5" aria-hidden="true" />
        </button>
      </div>

      <div className="px-6 pt-4">
        <div role="tablist" aria-label="Phân mục hồ sơ" className="flex gap-2 border-b border-slate-200">
          <button
            id={profileTabId}
            type="button"
            role="tab"
            aria-selected={activeTab === 'profile'}
            aria-controls={profilePanelId}
            onClick={() => {
              setActiveTab('profile');
              setErrorMessage(null);
              setStatusMessage(null);
            }}
            className={`px-3.5 py-2 text-xs font-semibold rounded-t-lg border-b-2 transition-colors ${
              activeTab === 'profile'
                ? 'border-indigo-950 text-indigo-950 bg-indigo-50/60'
                : 'border-transparent text-slate-600 hover:text-slate-900'
            }`}
          >
            Hồ sơ sinh viên tự khai
          </button>
          <button
            id={groupsTabId}
            type="button"
            role="tab"
            aria-selected={activeTab === 'groups'}
            aria-controls={groupsPanelId}
            onClick={() => {
              setActiveTab('groups');
              setErrorMessage(null);
              setStatusMessage(null);
            }}
            className={`px-3.5 py-2 text-xs font-semibold rounded-t-lg border-b-2 transition-colors flex items-center gap-1.5 ${
              activeTab === 'groups'
                ? 'border-indigo-950 text-indigo-950 bg-indigo-50/60'
                : 'border-transparent text-slate-600 hover:text-slate-900'
            }`}
          >
            <Users className="h-3.5 w-3.5" aria-hidden="true" />
            <span>Nhóm nghiên cứu ({groups.length})</span>
          </button>
        </div>
      </div>

      <div className="p-6 space-y-4">
        <div role="status" aria-live="polite" className="space-y-2">
          {errorMessage && (
            <div className="flex items-start gap-2 rounded-lg border border-red-200 bg-red-50 px-3.5 py-2.5 text-xs text-red-800">
              <AlertCircle className="h-4 w-4 shrink-0 mt-0.5 text-red-600" aria-hidden="true" />
              <span>{errorMessage}</span>
            </div>
          )}
          {statusMessage && (
            <div className="flex items-start gap-2 rounded-lg border border-emerald-200 bg-emerald-50 px-3.5 py-2.5 text-xs text-emerald-900">
              <CheckCircle2 className="h-4 w-4 shrink-0 mt-0.5 text-emerald-600" aria-hidden="true" />
              <span>{statusMessage}</span>
            </div>
          )}
        </div>

        {loading ? (
          <div className="py-8 text-center text-xs text-slate-500">Đang tải dữ liệu từ máy chủ...</div>
        ) : (
          <>
            <section
              id={profilePanelId}
              role="tabpanel"
              aria-labelledby={profileTabId}
              hidden={activeTab !== 'profile'}
            >
              <form onSubmit={handleSaveProfile} className="space-y-4">
                <div className="rounded-lg border border-amber-200 bg-amber-50 px-3.5 py-2.5 text-xs text-amber-950">
                  <strong>Lưu ý xác minh:</strong> {identityNote}
                </div>

                <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
                  <div className="sm:col-span-2">
                    <label htmlFor={fullNameId} className="block text-xs font-semibold text-slate-700 mb-1">
                      Họ và tên tự khai <span className="text-red-600" aria-hidden="true">*</span>
                    </label>
                    <input
                      ref={fullNameInputRef}
                      id={fullNameId}
                      name="fullName"
                      type="text"
                      required
                      minLength={2}
                      maxLength={120}
                      autoComplete="name"
                      value={fullName}
                      onChange={(e) => setFullName(e.target.value)}
                      className="w-full rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-indigo-600 focus:outline-none focus:ring-2 focus:ring-indigo-100"
                    />
                  </div>

                  <div>
                    <label htmlFor={mssvId} className="block text-xs font-semibold text-slate-700 mb-1">
                      Mã sinh viên (tự khai)
                    </label>
                    <input
                      id={mssvId}
                      name="mssv"
                      type="text"
                      maxLength={50}
                      autoCorrect="off"
                      autoCapitalize="none"
                      spellCheck={false}
                      placeholder="VD: 49.01.104.056"
                      value={mssv}
                      onChange={(e) => setMssv(e.target.value)}
                      className="w-full rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-indigo-600 focus:outline-none focus:ring-2 focus:ring-indigo-100"
                    />
                  </div>

                  <div>
                    <label htmlFor={academicYearId} className="block text-xs font-semibold text-slate-700 mb-1">
                      Năm học hiện tại
                    </label>
                    <select
                      id={academicYearId}
                      name="academicYear"
                      value={academicYear}
                      onChange={(e) => setAcademicYear(e.target.value)}
                      className="w-full rounded-lg border border-slate-300 px-3 py-2 text-sm bg-white focus:border-indigo-600 focus:outline-none focus:ring-2 focus:ring-indigo-100"
                    >
                      <option value="">-- Chưa chọn --</option>
                      {[1, 2, 3, 4, 5, 6].map((year) => (
                        <option key={year} value={String(year)}>
                          Năm thứ {year}
                        </option>
                      ))}
                    </select>
                  </div>

                  <div>
                    <label htmlFor={majorId} className="block text-xs font-semibold text-slate-700 mb-1">
                      Ngành học (tự khai)
                    </label>
                    <input
                      id={majorId}
                      name="majorName"
                      type="text"
                      maxLength={255}
                      placeholder="VD: Tâm lý học giáo dục"
                      value={majorName}
                      onChange={(e) => setMajorName(e.target.value)}
                      className="w-full rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-indigo-600 focus:outline-none focus:ring-2 focus:ring-indigo-100"
                    />
                  </div>

                  <div>
                    <label htmlFor={facultyId} className="block text-xs font-semibold text-slate-700 mb-1">
                      Khoa / Đơn vị
                    </label>
                    <input
                      id={facultyId}
                      name="facultyName"
                      type="text"
                      maxLength={255}
                      placeholder="VD: Khoa Khoa học Giáo dục"
                      value={facultyName}
                      onChange={(e) => setFacultyName(e.target.value)}
                      className="w-full rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-indigo-600 focus:outline-none focus:ring-2 focus:ring-indigo-100"
                    />
                  </div>

                  <div className="sm:col-span-2">
                    <label htmlFor={advisorId} className="block text-xs font-semibold text-slate-700 mb-1">
                      Giảng viên hướng dẫn (nếu có)
                    </label>
                    <input
                      id={advisorId}
                      name="advisorName"
                      type="text"
                      maxLength={255}
                      placeholder="VD: TS. Nguyễn Văn B"
                      value={advisorName}
                      onChange={(e) => setAdvisorName(e.target.value)}
                      className="w-full rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-indigo-600 focus:outline-none focus:ring-2 focus:ring-indigo-100"
                    />
                  </div>
                </div>

                <div className="flex justify-end pt-2">
                  <button
                    type="submit"
                    disabled={savingProfile}
                    className="rounded-lg bg-indigo-950 px-4 py-2 text-xs font-semibold text-white hover:bg-indigo-900 disabled:opacity-60"
                  >
                    {savingProfile ? 'Đang lưu hồ sơ...' : 'Lưu hồ sơ tự khai'}
                  </button>
                </div>
              </form>
            </section>

            <section
              id={groupsPanelId}
              role="tabpanel"
              aria-labelledby={groupsTabId}
              hidden={activeTab !== 'groups'}
              className="space-y-5"
            >
              <form
                onSubmit={handleSaveGroup}
                className="rounded-xl border border-slate-200 bg-slate-50/70 p-4 space-y-3"
              >
                <div className="flex items-center justify-between">
                  <h2 className="text-sm font-bold text-slate-900 flex items-center gap-1.5">
                    <FolderPlus className="h-4 w-4 text-indigo-800" aria-hidden="true" />
                    <span>{editingGroupId !== null ? 'Cập nhật nhóm nghiên cứu' : 'Tạo nhóm nghiên cứu mới'}</span>
                  </h2>
                  {editingGroupId !== null && (
                    <button
                      type="button"
                      onClick={resetGroupForm}
                      className="text-xs font-medium text-slate-600 hover:text-slate-900 underline"
                    >
                      Hủy chỉnh sửa
                    </button>
                  )}
                </div>

                <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
                  <div className="sm:col-span-2">
                    <label htmlFor={groupNameId} className="block text-xs font-semibold text-slate-700 mb-1">
                      Tên nhóm / Đề tài NCKH <span className="text-red-600" aria-hidden="true">*</span>
                    </label>
                    <input
                      ref={groupNameInputRef}
                      id={groupNameId}
                      name="groupName"
                      type="text"
                      required
                      minLength={2}
                      maxLength={200}
                      placeholder="VD: Nhóm NCKH Tâm lý học đường K49"
                      value={groupName}
                      onChange={(e) => setGroupName(e.target.value)}
                      className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm focus:border-indigo-600 focus:outline-none focus:ring-2 focus:ring-indigo-100"
                    />
                  </div>

                  <div>
                    <label htmlFor={groupMajorId} className="block text-xs font-semibold text-slate-700 mb-1">
                      Ngành học
                    </label>
                    <input
                      id={groupMajorId}
                      name="groupMajorName"
                      type="text"
                      maxLength={255}
                      value={groupMajorName}
                      onChange={(e) => setGroupMajorName(e.target.value)}
                      className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm focus:border-indigo-600 focus:outline-none focus:ring-2 focus:ring-indigo-100"
                    />
                  </div>

                  <div>
                    <label htmlFor={groupYearId} className="block text-xs font-semibold text-slate-700 mb-1">
                      Năm học
                    </label>
                    <select
                      id={groupYearId}
                      name="groupAcademicYear"
                      value={groupAcademicYear}
                      onChange={(e) => setGroupAcademicYear(e.target.value)}
                      className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm focus:border-indigo-600 focus:outline-none focus:ring-2 focus:ring-indigo-100"
                    >
                      <option value="">-- Không bắt buộc --</option>
                      {[1, 2, 3, 4, 5, 6].map((year) => (
                        <option key={year} value={String(year)}>
                          Năm thứ {year}
                        </option>
                      ))}
                    </select>
                  </div>

                  <div className="sm:col-span-2">
                    <label htmlFor={groupAdvisorId} className="block text-xs font-semibold text-slate-700 mb-1">
                      Giảng viên hướng dẫn
                    </label>
                    <input
                      id={groupAdvisorId}
                      name="groupAdvisorName"
                      type="text"
                      maxLength={255}
                      value={groupAdvisorName}
                      onChange={(e) => setGroupAdvisorName(e.target.value)}
                      className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm focus:border-indigo-600 focus:outline-none focus:ring-2 focus:ring-indigo-100"
                    />
                  </div>

                  <div className="sm:col-span-2">
                    <label htmlFor={groupDescId} className="block text-xs font-semibold text-slate-700 mb-1">
                      Mô tả ngắn về nhóm
                    </label>
                    <textarea
                      id={groupDescId}
                      name="groupDescription"
                      rows={2}
                      maxLength={1000}
                      value={groupDescription}
                      onChange={(e) => setGroupDescription(e.target.value)}
                      className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm focus:border-indigo-600 focus:outline-none focus:ring-2 focus:ring-indigo-100"
                    />
                  </div>
                </div>

                <div className="flex justify-end">
                  <button
                    type="submit"
                    disabled={savingGroup}
                    className="rounded-lg bg-indigo-950 px-4 py-2 text-xs font-semibold text-white hover:bg-indigo-900 disabled:opacity-60"
                  >
                    {savingGroup
                      ? 'Đang lưu...'
                      : editingGroupId !== null
                        ? 'Cập nhật nhóm'
                        : 'Tạo nhóm nghiên cứu'}
                  </button>
                </div>
              </form>

              <div className="space-y-2.5">
                <h2 className="text-xs font-bold uppercase tracking-wider text-slate-500">
                  Nhóm do bạn sở hữu ({groups.length})
                </h2>

                {groups.length === 0 ? (
                  <p className="rounded-lg border border-dashed border-slate-300 px-4 py-6 text-center text-xs text-slate-500">
                    Bạn chưa tạo nhóm nghiên cứu nào. Dùng biểu mẫu phía trên để tạo nhóm mới.
                  </p>
                ) : (
                  <ul className="space-y-2">
                    {groups.map((group) => (
                      <li
                        key={group.id}
                        className="rounded-xl border border-slate-200 bg-white px-4 py-3 flex flex-col sm:flex-row sm:items-center justify-between gap-3"
                      >
                        <div className="min-w-0">
                          <div className="text-sm font-semibold text-slate-900 truncate">{group.name}</div>
                          <div className="text-xs text-slate-600 mt-0.5 flex flex-wrap gap-x-3 gap-y-0.5">
                            {group.majorName && <span>Ngành: {group.majorName}</span>}
                            {group.academicYear && <span>Năm {group.academicYear}</span>}
                            {group.advisorName && <span>GVHD: {group.advisorName}</span>}
                          </div>
                          {group.description && (
                            <p className="text-xs text-slate-500 mt-1 line-clamp-2">{group.description}</p>
                          )}
                        </div>

                        <div className="flex items-center gap-2 shrink-0">
                          {confirmDeleteId === group.id ? (
                            <>
                              <button
                                type="button"
                                disabled={savingGroup}
                                onClick={() => handleDeleteGroup(group.id)}
                                className="rounded-md bg-red-600 px-2.5 py-1.5 text-xs font-semibold text-white hover:bg-red-700 disabled:opacity-60"
                              >
                                Xác nhận xóa
                              </button>
                              <button
                                type="button"
                                autoFocus
                                onClick={() => setConfirmDeleteId(null)}
                                className="rounded-md border border-slate-300 px-2.5 py-1.5 text-xs font-medium text-slate-700 hover:bg-slate-50"
                              >
                                Hủy
                              </button>
                            </>
                          ) : (
                            <>
                              <button
                                type="button"
                                onClick={() => handleEditGroup(group)}
                                className="inline-flex items-center gap-1 rounded-md border border-slate-300 px-2.5 py-1.5 text-xs font-medium text-slate-700 hover:bg-slate-50"
                              >
                                <Pencil className="h-3.5 w-3.5" aria-hidden="true" />
                                <span>Sửa</span>
                              </button>
                              <button
                                type="button"
                                onClick={() => setConfirmDeleteId(group.id)}
                                className="inline-flex items-center gap-1 rounded-md border border-red-200 px-2.5 py-1.5 text-xs font-medium text-red-700 hover:bg-red-50"
                              >
                                <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
                                <span>Xóa</span>
                              </button>
                            </>
                          )}
                        </div>
                      </li>
                    ))}
                  </ul>
                )}
              </div>
            </section>
          </>
        )}
      </div>
    </dialog>
  );
};
