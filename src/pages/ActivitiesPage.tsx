import React, { useState } from 'react';
import { 
  Camera, 
  Upload, 
  Calendar, 
  MapPin, 
  Users, 
  Download, 
  X, 
  Plus, 
  CheckCircle,
  Eye
} from 'lucide-react';
import { ResearchActivity } from '../types';
import { ASSET_IMAGES } from '../data/initialData';

interface ActivitiesPageProps {
  activities: ResearchActivity[];
  onAddActivity: (activity: ResearchActivity) => void;
}

export const ActivitiesPage: React.FC<ActivitiesPageProps> = ({
  activities,
  onAddActivity,
}) => {
  const [selectedCategory, setSelectedCategory] = useState<string>('all');
  const [activePhotoModal, setActivePhotoModal] = useState<{
    imageUrl: string;
    title: string;
    date: string;
    location: string;
    summary: string;
  } | null>(null);

  // Upload/Add activity modal state
  const [isUploadModalOpen, setIsUploadModalOpen] = useState(false);
  const [uploadTitle, setUploadTitle] = useState('');
  const [uploadCategory, setUploadCategory] = useState<'Bảo vệ đề tài' | 'Hội thảo' | 'Workshop' | 'Lễ trao giải'>('Bảo vệ đề tài');
  const [uploadDate, setUploadDate] = useState('11/05/2026');
  const [uploadLocation, setUploadLocation] = useState('Phòng Hội thảo 302 - Nhà A4');
  const [uploadParticipants, setUploadParticipants] = useState('Nhóm NCKH & Hội đồng Khoa học');
  const [uploadSummary, setUploadSummary] = useState('');
  const [uploadImageUrl, setUploadImageUrl] = useState('');
  const [showUploadSuccess, setShowUploadSuccess] = useState(false);

  const categories = [
    { id: 'all', label: 'Tất cả hoạt động' },
    { id: 'Bảo vệ đề tài', label: 'Bảo vệ đề tài NCKH' },
    { id: 'Hội thảo', label: 'Hội thảo khoa học' },
    { id: 'Lễ trao giải', label: 'Giải thưởng & Vinh danh' },
    { id: 'Workshop', label: 'Workshop & Tập huấn' },
  ];

  const filteredActivities = activities.filter((act) => {
    if (selectedCategory === 'all') return true;
    return act.category === selectedCategory;
  });

  const handleImageFileChange = (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (file) {
      const reader = new FileReader();
      reader.onloadend = () => {
        setUploadImageUrl(reader.result as string);
      };
      reader.readAsDataURL(file);
    }
  };

  const handleSubmitNewActivity = (e: React.FormEvent) => {
    e.preventDefault();
    if (!uploadTitle.trim() || !uploadSummary.trim()) return;

    const newAct: ResearchActivity = {
      id: `act-${Date.now()}`,
      title: uploadTitle,
      category: uploadCategory,
      date: uploadDate,
      location: uploadLocation,
      participants: uploadParticipants,
      summary: uploadSummary,
      image: uploadImageUrl || ASSET_IMAGES.defense,
      photos: [uploadImageUrl || ASSET_IMAGES.defense],
      tags: [uploadCategory, 'Hoạt động SV'],
    };

    onAddActivity(newAct);
    setShowUploadSuccess(true);
    setTimeout(() => {
      setShowUploadSuccess(false);
      setIsUploadModalOpen(false);
      // Reset form
      setUploadTitle('');
      setUploadSummary('');
      setUploadImageUrl('');
    }, 1200);
  };

  const handleDownloadPhoto = (url: string, filename: string) => {
    const link = document.createElement('a');
    link.href = url;
    link.download = `${filename || 'hoat-dong-nckh'}.jpg`;
    document.body.appendChild(link);
    link.click();
    document.body.removeChild(link);
  };

  return (
    <div className="max-w-7xl mx-auto px-4 sm:px-6 lg:px-8 py-10 space-y-10">
      {/* Header Banner */}
      <div className="bg-white rounded-2xl border border-slate-200 p-8 shadow-xs flex flex-col md:flex-row items-start md:items-center justify-between gap-6">
        <div className="space-y-2">
          <div className="inline-flex items-center gap-2 text-xs font-semibold text-emerald-800 uppercase tracking-wide">
            <Camera className="w-4 h-4" />
            <span>KHO TƯ LIỆU HÌNH ẢNH HỌC THUẬT</span>
          </div>
          <h1 className="text-2xl sm:text-3xl font-bold text-slate-900 font-academic">
            Trang 2: Hoạt Động NCKH & Khoảnh Khắc Nghiên Cứu
          </h1>
          <p className="text-sm text-slate-600 max-w-2xl leading-relaxed">
            Ghi lại những dấu ấn học thuật của thầy và trò Khoa Khoa học Giáo dục: các buổi bảo vệ đề tài nghiêm túc, những tấm bằng khen danh dự và các hội thảo khoa học sôi nổi.
          </p>
        </div>

        <button
          onClick={() => setIsUploadModalOpen(true)}
          className="px-4 py-2.5 bg-emerald-800 hover:bg-emerald-900 text-white text-xs font-semibold rounded-lg shadow-xs transition-all flex items-center gap-2 shrink-0"
        >
          <Upload className="w-4 h-4" />
          <span>Tải Lên Hình Ảnh / Hoạt Động</span>
        </button>
      </div>

      {/* Filter Tabs (Zero-pill compliant segmented control) */}
      <div className="flex items-center gap-1.5 p-1 bg-slate-100/90 rounded-xl max-w-full overflow-x-auto">
        {categories.map((cat) => {
          const isActive = selectedCategory === cat.id;
          return (
            <button
              key={cat.id}
              onClick={() => setSelectedCategory(cat.id)}
              className={`px-4 py-2 text-xs font-medium rounded-lg transition-all whitespace-nowrap shrink-0 ${
                isActive
                  ? 'bg-white text-slate-900 shadow-xs font-semibold'
                  : 'text-slate-600 hover:text-slate-900 hover:bg-white/50'
              }`}
            >
              {cat.label}
            </button>
          );
        })}
      </div>

      {/* Activities Grid */}
      <div className="grid grid-cols-1 md:grid-cols-2 gap-8">
        {filteredActivities.map((act) => (
          <div
            key={act.id}
            className="bg-white rounded-2xl border border-slate-200 overflow-hidden shadow-xs hover:shadow-md transition-all flex flex-col justify-between"
          >
            <div>
              {/* Main Photo with click to view */}
              <div 
                className="relative h-64 bg-slate-100 overflow-hidden cursor-pointer group"
                onClick={() =>
                  setActivePhotoModal({
                    imageUrl: act.image,
                    title: act.title,
                    date: act.date,
                    location: act.location,
                    summary: act.summary,
                  })
                }
              >
                <img
                  src={act.image}
                  alt={act.title}
                  className="w-full h-full object-cover group-hover:scale-105 transition-transform duration-500"
                  referrerPolicy="no-referrer"
                />
                <div className="absolute inset-0 bg-black/25 opacity-0 group-hover:opacity-100 transition-opacity flex items-center justify-center">
                  <span className="px-3 py-1.5 bg-black/60 text-white rounded-md text-xs font-medium flex items-center gap-1.5 backdrop-blur-xs">
                    <Eye className="w-3.5 h-3.5" />
                    <span>Xem ảnh phóng to</span>
                  </span>
                </div>
                <div className="absolute top-3 left-3 bg-slate-900/80 text-white text-xs px-2.5 py-1 rounded backdrop-blur-xs font-medium">
                  {act.category}
                </div>
              </div>

              {/* Sub-gallery thumbnails if present */}
              {act.photos && act.photos.length > 1 && (
                <div className="flex gap-2 p-3 bg-slate-50 border-b border-slate-100 overflow-x-auto">
                  {act.photos.map((photo, pIdx) => (
                    <button
                      key={pIdx}
                      onClick={() =>
                        setActivePhotoModal({
                          imageUrl: photo,
                          title: `${act.title} (Khoảnh khắc ${pIdx + 1})`,
                          date: act.date,
                          location: act.location,
                          summary: act.summary,
                        })
                      }
                      className="w-16 h-12 rounded overflow-hidden shrink-0 border border-slate-200 hover:border-indigo-600 transition-colors"
                    >
                      <img
                        src={photo}
                        alt="Thumbnail"
                        className="w-full h-full object-cover"
                        referrerPolicy="no-referrer"
                      />
                    </button>
                  ))}
                </div>
              )}

              {/* Content Description */}
              <div className="p-6 space-y-3">
                <div className="text-xs text-slate-500 flex flex-wrap items-center gap-3">
                  <span className="flex items-center gap-1 text-slate-700 font-medium">
                    <Calendar className="w-3.5 h-3.5 text-slate-400" />
                    <span>{act.date}</span>
                  </span>
                  <span>·</span>
                  <span className="flex items-center gap-1">
                    <MapPin className="w-3.5 h-3.5 text-slate-400" />
                    <span>{act.location}</span>
                  </span>
                </div>

                <h3 className="text-lg font-bold text-slate-900 leading-snug">
                  {act.title}
                </h3>

                <p className="text-xs text-slate-600 leading-relaxed">
                  {act.summary}
                </p>

                <div className="pt-2 text-xs text-slate-500 flex items-center gap-1.5">
                  <Users className="w-3.5 h-3.5 text-slate-400 shrink-0" />
                  <span>{act.participants}</span>
                </div>
              </div>
            </div>

            {/* Bottom Actions */}
            <div className="p-6 pt-0 border-t border-slate-100 flex items-center justify-between text-xs">
              <div className="flex items-center gap-1.5 text-slate-500">
                {act.tags?.map((t, idx) => (
                  <span key={idx}>
                    #{t} {idx < act.tags.length - 1 ? '·' : ''}
                  </span>
                ))}
              </div>

              <button
                onClick={() => handleDownloadPhoto(act.image, act.title)}
                className="px-3 py-1.5 bg-slate-100 hover:bg-slate-200 text-slate-700 rounded-md font-medium flex items-center gap-1.5 transition-colors"
                title="Tải ảnh về máy"
              >
                <Download className="w-3.5 h-3.5" />
                <span>Tải ảnh</span>
              </button>
            </div>
          </div>
        ))}
      </div>

      {/* Photo Lightbox Modal */}
      {activePhotoModal && (
        <div className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-black/80 backdrop-blur-xs animate-in fade-in">
          <div className="bg-slate-950 text-white rounded-2xl max-w-4xl w-full overflow-hidden shadow-2xl border border-slate-800">
            <div className="flex items-center justify-between p-4 border-b border-slate-800">
              <h3 className="text-sm font-semibold truncate pr-4 text-slate-200">
                {activePhotoModal.title}
              </h3>
              <button
                onClick={() => setActivePhotoModal(null)}
                className="p-1 rounded-lg text-slate-400 hover:text-white hover:bg-slate-800 transition-colors"
              >
                <X className="w-5 h-5" />
              </button>
            </div>

            <div className="max-h-[70vh] bg-black flex items-center justify-center overflow-hidden">
              <img
                src={activePhotoModal.imageUrl}
                alt={activePhotoModal.title}
                className="max-h-[65vh] w-auto max-w-full object-contain"
                referrerPolicy="no-referrer"
              />
            </div>

            <div className="p-4 bg-slate-900 border-t border-slate-800 flex flex-col sm:flex-row items-start sm:items-center justify-between gap-3 text-xs text-slate-400">
              <div className="space-y-1">
                <div className="flex items-center gap-3 text-slate-300">
                  <span>{activePhotoModal.date}</span>
                  <span>·</span>
                  <span>{activePhotoModal.location}</span>
                </div>
                <p className="text-slate-400 text-xs line-clamp-1">{activePhotoModal.summary}</p>
              </div>

              <button
                onClick={() => handleDownloadPhoto(activePhotoModal.imageUrl, activePhotoModal.title)}
                className="px-4 py-2 bg-indigo-600 hover:bg-indigo-500 text-white rounded-lg font-medium flex items-center gap-1.5 shrink-0 transition-colors"
              >
                <Download className="w-4 h-4" />
                <span>Lưu hình ảnh chất lượng cao</span>
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Upload New Activity Modal */}
      {isUploadModalOpen && (
        <div className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-slate-900/60 backdrop-blur-xs animate-in fade-in">
          <div className="bg-white rounded-2xl max-w-lg w-full overflow-hidden shadow-2xl border border-slate-200">
            <div className="flex items-center justify-between px-6 py-4 border-b border-slate-200">
              <div className="flex items-center gap-2 text-slate-900 font-bold text-base">
                <Upload className="w-5 h-5 text-emerald-700" />
                <span>Tải Lên Hoạt Động / Hình Ảnh NCKH Mới</span>
              </div>
              <button
                onClick={() => setIsUploadModalOpen(false)}
                className="p-1 rounded-md text-slate-400 hover:text-slate-700 hover:bg-slate-100"
              >
                <X className="w-5 h-5" />
              </button>
            </div>

            {showUploadSuccess ? (
              <div className="p-8 text-center space-y-3">
                <CheckCircle className="w-12 h-12 text-emerald-600 mx-auto animate-bounce" />
                <h4 className="text-base font-bold text-slate-900">Tải lên thành công!</h4>
                <p className="text-xs text-slate-600">
                  Hoạt động NCKH đã được bổ sung vào thư viện ảnh tư liệu của Khoa KHGD.
                </p>
              </div>
            ) : (
              <form onSubmit={handleSubmitNewActivity} className="p-6 space-y-4 text-xs">
                <div>
                  <label className="block font-medium text-slate-700 mb-1">
                    Tiêu đề hoạt động / sự kiện *
                  </label>
                  <input
                    type="text"
                    required
                    value={uploadTitle}
                    onChange={(e) => setUploadTitle(e.target.value)}
                    placeholder="VD: Nhóm sinh viên K72 bảo vệ thành công đề tài đo lường năng lực số"
                    className="w-full px-3 py-2 border border-slate-300 rounded-lg text-slate-900 focus:outline-none focus:ring-1 focus:ring-emerald-700"
                  />
                </div>

                <div className="grid grid-cols-2 gap-3">
                  <div>
                    <label className="block font-medium text-slate-700 mb-1">
                      Phân loại hoạt động
                    </label>
                    <select
                      value={uploadCategory}
                      onChange={(e) => setUploadCategory(e.target.value as any)}
                      className="w-full px-3 py-2 border border-slate-300 rounded-lg text-slate-900 focus:outline-none"
                    >
                      <option value="Bảo vệ đề tài">Bảo vệ đề tài NCKH</option>
                      <option value="Hội thảo">Hội thảo khoa học</option>
                      <option value="Lễ trao giải">Lễ trao giải</option>
                      <option value="Workshop">Workshop tập huấn</option>
                    </select>
                  </div>

                  <div>
                    <label className="block font-medium text-slate-700 mb-1">
                      Ngày diễn ra
                    </label>
                    <input
                      type="text"
                      value={uploadDate}
                      onChange={(e) => setUploadDate(e.target.value)}
                      className="w-full px-3 py-2 border border-slate-300 rounded-lg text-slate-900 focus:outline-none"
                    />
                  </div>
                </div>

                <div className="grid grid-cols-2 gap-3">
                  <div>
                    <label className="block font-medium text-slate-700 mb-1">
                      Địa điểm
                    </label>
                    <input
                      type="text"
                      value={uploadLocation}
                      onChange={(e) => setUploadLocation(e.target.value)}
                      placeholder="Phòng 302 Nhà A4"
                      className="w-full px-3 py-2 border border-slate-300 rounded-lg text-slate-900 focus:outline-none"
                    />
                  </div>

                  <div>
                    <label className="block font-medium text-slate-700 mb-1">
                      Thành phần tham dự
                    </label>
                    <input
                      type="text"
                      value={uploadParticipants}
                      onChange={(e) => setUploadParticipants(e.target.value)}
                      placeholder="Nhóm nghiên cứu, GVHD"
                      className="w-full px-3 py-2 border border-slate-300 rounded-lg text-slate-900 focus:outline-none"
                    />
                  </div>
                </div>

                <div>
                  <label className="block font-medium text-slate-700 mb-1">
                    Tóm tắt nội dung hoạt động *
                  </label>
                  <textarea
                    required
                    rows={3}
                    value={uploadSummary}
                    onChange={(e) => setUploadSummary(e.target.value)}
                    placeholder="Mô tả tóm tắt kết quả buổi bảo vệ, không khí buổi trao giải..."
                    className="w-full px-3 py-2 border border-slate-300 rounded-lg text-slate-900 focus:outline-none"
                  />
                </div>

                <div>
                  <label className="block font-medium text-slate-700 mb-1">
                    Chọn tệp hình ảnh thực tế từ thiết bị
                  </label>
                  <input
                    type="file"
                    accept="image/*"
                    onChange={handleImageFileChange}
                    className="w-full text-slate-500 file:mr-3 file:py-1.5 file:px-3 file:rounded-md file:border-0 file:text-xs file:font-semibold file:bg-emerald-50 file:text-emerald-800 hover:file:bg-emerald-100"
                  />
                  {uploadImageUrl && (
                    <div className="mt-2 h-24 rounded-lg overflow-hidden border border-slate-200">
                      <img
                        src={uploadImageUrl}
                        alt="Preview"
                        className="w-full h-full object-cover"
                      />
                    </div>
                  )}
                </div>

                <div className="pt-2 flex items-center justify-end gap-3 border-t border-slate-100">
                  <button
                    type="button"
                    onClick={() => setIsUploadModalOpen(false)}
                    className="px-4 py-2 text-slate-600 hover:bg-slate-100 rounded-lg transition-colors"
                  >
                    Hủy bỏ
                  </button>
                  <button
                    type="submit"
                    className="px-4 py-2 bg-emerald-800 hover:bg-emerald-900 text-white font-medium rounded-lg shadow-xs transition-colors"
                  >
                    Đăng Tải Lên Thư Viện
                  </button>
                </div>
              </form>
            )}
          </div>
        </div>
      )}
    </div>
  );
};
