import React, { useState } from 'react';
import { 
  Award, 
  Trophy, 
  Medal, 
  Sparkles, 
  Calendar, 
  User, 
  GraduationCap, 
  Eye, 
  X,
  Star
} from 'lucide-react';
import { CommendationAward } from '../types';
import { ASSET_IMAGES } from '../data/initialData';

interface CommendationsPageProps {
  awards: CommendationAward[];
}

export const CommendationsPage: React.FC<CommendationsPageProps> = ({ awards }) => {
  const [selectedYear, setSelectedYear] = useState<string>('all');
  const [selectedLevel, setSelectedLevel] = useState<string>('all');
  const [activePhotoModal, setActivePhotoModal] = useState<CommendationAward | null>(null);

  const years = [
    { id: 'all', label: 'Tất cả năm học' },
    { id: '2025 - 2026', label: 'Năm học 2025 - 2026' },
    { id: '2024 - 2025', label: 'Năm học 2024 - 2025' },
  ];

  const levels = [
    { id: 'all', label: 'Tất cả giải thưởng' },
    { id: 'Giải Nhất', label: 'Giải Nhất' },
    { id: 'Giải Nhì', label: 'Giải Nhì' },
    { id: 'Giải Ba', label: 'Giải Ba' },
  ];

  const filteredAwards = awards.filter((a) => {
    const matchesYear = selectedYear === 'all' || a.year === selectedYear;
    const matchesLevel = selectedLevel === 'all' || a.awardLevel === selectedLevel;
    return matchesYear && matchesLevel;
  });

  const getAwardColor = (level: string) => {
    switch (level) {
      case 'Giải Nhất':
        return {
          border: 'border-amber-300',
          badgeBg: 'bg-amber-100 text-amber-900',
          iconColor: 'text-amber-500',
          tag: 'Huy Chương Vàng / Giải Nhất',
        };
      case 'Giải Nhì':
        return {
          border: 'border-slate-300',
          badgeBg: 'bg-slate-100 text-slate-800',
          iconColor: 'text-slate-400',
          tag: 'Huy Chương Bạc / Giải Nhì',
        };
      case 'Giải Ba':
        return {
          border: 'border-amber-700/30',
          badgeBg: 'bg-amber-50 text-amber-900',
          iconColor: 'text-amber-700',
          tag: 'Huy Chương Đồng / Giải Ba',
        };
      default:
        return {
          border: 'border-slate-200',
          badgeBg: 'bg-slate-100 text-slate-700',
          iconColor: 'text-slate-500',
          tag: 'Khen Thưởng',
        };
    }
  };

  return (
    <div className="max-w-7xl mx-auto px-4 sm:px-6 lg:px-8 py-10 space-y-10">
      {/* Header Banner */}
      <div className="bg-gradient-to-r from-amber-950 via-slate-900 to-indigo-950 text-white rounded-2xl p-8 lg:p-10 shadow-lg border border-amber-900/40 relative overflow-hidden">
        <div className="relative z-10 space-y-3 max-w-3xl">
          <div className="inline-flex items-center gap-2 px-3 py-1 bg-amber-500/20 text-amber-300 text-xs font-semibold rounded-md backdrop-blur-xs">
            <Trophy className="w-4 h-4" />
            <span>BẢNG VÀNG DANH DỰ NGHIÊN CỨU KHOA HỌC</span>
          </div>

          <h1 className="text-2xl sm:text-4xl font-bold font-academic leading-tight">
            Trang 5: Tuyên Dương & Tôn Vinh Thành Tích
          </h1>

          <p className="text-sm text-slate-300 leading-relaxed font-light">
            Vinh danh những công trình nghiên cứu xuất sắc của sinh viên Khoa Khoa học Giáo dục đạt Giải Nhất, Nhì, Ba tại các cuộc thi NCKH cấp Trường, Giải thưởng Euréka và Giải thưởng Sinh viên NCKH của Bộ Giáo dục & Đào tạo.
          </p>

          <div className="pt-2 flex items-center gap-6 text-xs text-amber-200">
            <div className="flex items-center gap-2">
              <Sparkles className="w-4 h-4 text-amber-400" />
              <span>3 Giải Nhất cấp Trường 2025-2026</span>
            </div>
            <span>·</span>
            <div className="flex items-center gap-2">
              <Star className="w-4 h-4 text-amber-400" />
              <span>Giải Nhất Giải thưởng Euréka</span>
            </div>
          </div>
        </div>
      </div>

      {/* Filter Tabs */}
      <div className="grid grid-cols-1 md:grid-cols-2 gap-3">
        {/* Year filter */}
        <div className="flex items-center gap-1 p-1 bg-slate-100 rounded-lg overflow-x-auto">
          {years.map((y) => (
            <button
              key={y.id}
              onClick={() => setSelectedYear(y.id)}
              className={`px-3 py-1.5 text-xs font-medium rounded-md whitespace-nowrap transition-colors ${
                selectedYear === y.id
                  ? 'bg-white text-slate-900 shadow-xs font-semibold'
                  : 'text-slate-600 hover:text-slate-900'
              }`}
            >
              {y.label}
            </button>
          ))}
        </div>

        {/* Level filter */}
        <div className="flex items-center gap-1 p-1 bg-slate-100 rounded-lg overflow-x-auto">
          {levels.map((lvl) => (
            <button
              key={lvl.id}
              onClick={() => setSelectedLevel(lvl.id)}
              className={`px-3 py-1.5 text-xs font-medium rounded-md whitespace-nowrap transition-colors ${
                selectedLevel === lvl.id
                  ? 'bg-white text-slate-900 shadow-xs font-semibold'
                  : 'text-slate-600 hover:text-slate-900'
              }`}
            >
              {lvl.label}
            </button>
          ))}
        </div>
      </div>

      {/* Awards Grid */}
      <div className="grid grid-cols-1 lg:grid-cols-2 gap-8">
        {filteredAwards.map((award) => {
          const style = getAwardColor(award.awardLevel);

          return (
            <div
              key={award.id}
              className={`bg-white rounded-2xl border ${style.border} overflow-hidden shadow-xs hover:shadow-md transition-all flex flex-col justify-between`}
            >
              <div>
                {/* Photo of ceremony / Certificate */}
                <div 
                  className="relative h-56 bg-slate-100 overflow-hidden cursor-pointer group"
                  onClick={() => setActivePhotoModal(award)}
                >
                  <img
                    src={award.certificateImage || ASSET_IMAGES.awards}
                    alt={award.projectTitle}
                    className="w-full h-full object-cover group-hover:scale-105 transition-transform duration-500"
                    referrerPolicy="no-referrer"
                  />
                  <div className="absolute inset-0 bg-black/30 opacity-0 group-hover:opacity-100 transition-opacity flex items-center justify-center">
                    <span className="px-3 py-1.5 bg-black/70 text-white rounded-md text-xs font-medium flex items-center gap-1.5 backdrop-blur-xs">
                      <Eye className="w-3.5 h-3.5" />
                      <span>Xem ảnh lễ trao giải</span>
                    </span>
                  </div>

                  {/* Ribbon tag */}
                  <div className="absolute top-3 left-3 flex items-center gap-1.5 bg-slate-900/85 text-amber-300 text-xs px-3 py-1 rounded-md backdrop-blur-xs font-semibold">
                    <Trophy className={`w-3.5 h-3.5 ${style.iconColor}`} />
                    <span>{award.awardLevel} · {award.competition}</span>
                  </div>

                  <div className="absolute top-3 right-3 bg-white/90 text-slate-800 text-xs px-2.5 py-0.5 rounded font-mono font-medium backdrop-blur-xs">
                    Điểm số: {award.score}
                  </div>
                </div>

                {/* Content */}
                <div className="p-6 space-y-4">
                  {/* Clean unboxed metadata with typographic separators */}
                  <div className="flex items-center gap-2 text-xs text-slate-500 font-medium">
                    <span className="text-amber-700 font-semibold">{award.awardLevel}</span>
                    <span aria-hidden="true">·</span>
                    <span>{award.competition}</span>
                    <span aria-hidden="true">·</span>
                    <span>Năm học {award.year}</span>
                  </div>

                  <h3 className="text-base font-bold text-slate-900 leading-snug">
                    {award.projectTitle}
                  </h3>

                  <p className="text-xs text-slate-600 leading-relaxed line-clamp-3">
                    {award.abstract}
                  </p>

                  {/* Team details */}
                  <div className="bg-slate-50 rounded-xl p-4 space-y-1.5 text-xs text-slate-700">
                    <div className="flex items-start gap-2">
                      <User className="w-3.5 h-3.5 text-slate-400 shrink-0 mt-0.5" />
                      <div>
                        <span className="font-semibold text-slate-900">Sinh viên thực hiện:</span>{' '}
                        {award.authors.join(', ')} ({award.classCohort})
                      </div>
                    </div>
                    <div className="flex items-center gap-2">
                      <GraduationCap className="w-3.5 h-3.5 text-slate-400 shrink-0" />
                      <div>
                        <span className="font-semibold text-slate-900">Giảng viên hướng dẫn:</span>{' '}
                        {award.advisor}
                      </div>
                    </div>
                  </div>
                </div>
              </div>

              {/* Bottom Card Footer */}
              <div className="px-6 py-4 bg-stone-50 border-t border-slate-100 flex items-center justify-between text-xs text-slate-500">
                <span>Khoa Khoa học Giáo dục vinh danh</span>
                <button
                  onClick={() => setActivePhotoModal(award)}
                  className="font-semibold text-amber-700 hover:text-amber-800 flex items-center gap-1"
                >
                  <span>Xem chi tiết khen thưởng</span>
                </button>
              </div>
            </div>
          );
        })}
      </div>

      {/* Certificate / Award Ceremony Lightbox Modal */}
      {activePhotoModal && (
        <div className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-black/80 backdrop-blur-xs animate-in fade-in">
          <div className="bg-slate-950 text-white rounded-2xl max-w-4xl w-full overflow-hidden shadow-2xl border border-slate-800">
            <div className="flex items-center justify-between p-4 border-b border-slate-800">
              <div className="truncate pr-4">
                <span className="text-xs text-amber-400 font-semibold">
                  {activePhotoModal.awardLevel} · {activePhotoModal.competition} (Năm học {activePhotoModal.year})
                </span>
                <h3 className="text-sm font-semibold truncate text-slate-200">
                  {activePhotoModal.projectTitle}
                </h3>
              </div>
              <button
                onClick={() => setActivePhotoModal(null)}
                className="p-1 rounded-lg text-slate-400 hover:text-white hover:bg-slate-800"
              >
                <X className="w-5 h-5" />
              </button>
            </div>

            <div className="max-h-[65vh] bg-black flex items-center justify-center overflow-hidden">
              <img
                src={activePhotoModal.certificateImage || ASSET_IMAGES.awards}
                alt={activePhotoModal.projectTitle}
                className="max-h-[60vh] w-auto max-w-full object-contain"
                referrerPolicy="no-referrer"
              />
            </div>

            <div className="p-5 bg-slate-900 border-t border-slate-800 text-xs text-slate-300 space-y-2">
              <div className="grid grid-cols-1 sm:grid-cols-2 gap-2 text-slate-300">
                <div>
                  <span className="text-slate-400">Tác giả:</span> {activePhotoModal.authors.join(', ')}
                </div>
                <div>
                  <span className="text-slate-400">GVHD:</span> {activePhotoModal.advisor}
                </div>
              </div>
              <p className="text-slate-400 text-xs leading-relaxed">
                {activePhotoModal.abstract}
              </p>
            </div>
          </div>
        </div>
      )}
    </div>
  );
};
