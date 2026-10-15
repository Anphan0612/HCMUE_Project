import React, { useState } from 'react';
import { 
  PhoneCall, 
  Mail, 
  MapPin, 
  Clock, 
  Send, 
  CheckCircle2, 
  HelpCircle, 
  ChevronDown, 
  ChevronUp, 
  UserCheck, 
  Building2, 
  GraduationCap
} from 'lucide-react';
import { FACULTY_INFO } from '../data/initialData';

export const ContactPage: React.FC = () => {
  const [senderName, setSenderName] = useState('');
  const [studentId, setStudentId] = useState('');
  const [email, setEmail] = useState('');
  const [phone, setPhone] = useState('');
  const [inquiryType, setInquiryType] = useState('Đăng ký đề tài');
  const [message, setMessage] = useState('');
  const [isSubmitted, setIsSubmitted] = useState(false);
  const [ticketId, setTicketId] = useState('');

  // FAQ accordion state
  const [expandedFaq, setExpandedFaq] = useState<number | null>(0);

  const faqs = [
    {
      q: 'Sinh viên từ năm mấy thì được đăng ký làm Nghiên cứu Khoa học?',
      a: 'Sinh viên hệ chính quy từ năm thứ nhất (kỳ 2) đến năm thứ tư đều có quyền đăng ký đề tài NCKH. Khoa đặc biệt khuyến khích sinh viên năm 2 và năm 3 tham gia vì đã được trang bị các môn cơ sở ngành như Giáo dục học đại cương và Tâm lý học lứa tuổi.',
    },
    {
      q: 'Một nhóm NCKH sinh viên được tối đa bao nhiêu thành viên?',
      a: 'Theo quy chế hiện hành của Nhà trường và Khoa, mỗi nhóm nghiên cứu có từ 02 đến tối đa 05 sinh viên, trong đó 01 sinh viên giữ vai trò Chủ nhiệm đề tài. Sinh viên có thể phối hợp liên ngành giữa các bộ môn trong Khoa.',
    },
    {
      q: 'Làm thế nào để tìm được Giảng viên hướng dẫn (GVHD) phù hợp với ý tưởng của nhóm?',
      a: 'Nhóm sinh viên có thể xem danh sách 4 Bộ môn chuyên ngành của Khoa, chuẩn bị bản tóm tắt ý tưởng 1 trang (Mục tiêu, Đối tượng, Phương pháp dự kiến) rồi liên hệ trực tiếp với thầy cô bộ môn qua email hoặc gửi yêu cầu kết nối qua Form tư vấn trực tuyến trên cổng này.',
    },
    {
      q: 'Đề tài sinh viên NCKH được hỗ trợ kinh phí như thế nào?',
      a: 'Mỗi đề tài được Hội đồng Khoa học phê duyệt thuyết minh cấp Trường được hỗ trợ kinh phí 5.000.000 VNĐ. Nếu đạt Giải Nhất cấp Trường, nhóm nhận thêm 10.000.000 VNĐ và được đài thọ kinh phí hoàn thiện dự thi Giải thưởng Euréka hoặc Giải Bộ GD&ĐT.',
    },
    {
      q: 'Sinh viên tham gia NCKH được cộng bao nhiêu điểm rèn luyện?',
      a: 'Tham gia đề tài được nghiệm thu: cộng 10 - 15 điểm rèn luyện (Mục NCKH). Đạt giải cấp Khoa/Trường/Bộ: cộng tối đa 20 điểm rèn luyện và được ưu tiên xét học bổng khuyến khích học tập, danh hiệu Sinh viên 5 Tốt.',
    },
  ];

  const handleSubmitInquiry = (e: React.FormEvent) => {
    e.preventDefault();
    if (!senderName.trim() || !message.trim()) return;

    const generatedTicket = `KHGD-TICKET-${Math.floor(10000 + Math.random() * 90000)}`;
    setTicketId(generatedTicket);
    setIsSubmitted(true);
  };

  return (
    <div className="max-w-7xl mx-auto px-4 sm:px-6 lg:px-8 py-10 space-y-12">
      {/* Header Banner */}
      <div className="bg-white rounded-2xl border border-slate-200 p-8 shadow-xs flex flex-col md:flex-row items-start md:items-center justify-between gap-6">
        <div className="space-y-2">
          <div className="inline-flex items-center gap-2 text-xs font-semibold text-teal-800 uppercase tracking-wide">
            <PhoneCall className="w-4 h-4" />
            <span>KÊNH HỖ TRỢ VÀ GIẢI ĐÁP HỌC THUẬT</span>
          </div>
          <h1 className="text-2xl sm:text-3xl font-bold text-slate-900 font-academic">
            Trang 8: Thông Tin Liên Hệ & Tư Vấn NCKH
          </h1>
          <p className="text-sm text-slate-600 max-w-2xl leading-relaxed">
            Văn phòng Khoa Khoa học Giáo dục và Tổ NCKH luôn đồng hành cùng sinh viên. Quý thầy cô và các bạn sinh viên có thể liên hệ trực tiếp hoặc gửi câu hỏi trực tuyến dưới đây.
          </p>
        </div>
      </div>

      {/* Grid: Contact Information & Online Inquiry Form */}
      <div className="grid grid-cols-1 lg:grid-cols-12 gap-8">
        {/* Left Column: Faculty Office Info (5 cols) */}
        <div className="lg:col-span-5 space-y-6">
          <div className="bg-white rounded-2xl border border-slate-200 p-6 shadow-xs space-y-5">
            <h2 className="text-base font-bold text-slate-900 flex items-center gap-2 border-b border-slate-100 pb-3">
              <Building2 className="w-5 h-5 text-indigo-900" />
              <span>Văn Phòng Khoa Khoa Học Giáo Dục</span>
            </h2>

            <div className="space-y-4 text-xs text-slate-600">
              <div className="flex items-start gap-3">
                <MapPin className="w-4 h-4 text-teal-700 shrink-0 mt-0.5" />
                <div>
                  <span className="font-semibold text-slate-900">Địa chỉ văn phòng:</span>
                  <p className="mt-0.5">{FACULTY_INFO.address}</p>
                  <p className="text-slate-500 mt-0.5">Phòng trực tiếp: P.304 & P.305, Tầng 3 Nhà A4</p>
                </div>
              </div>

              <div className="flex items-start gap-3">
                <Clock className="w-4 h-4 text-teal-700 shrink-0 mt-0.5" />
                <div>
                  <span className="font-semibold text-slate-900">Thời gian làm việc & tiếp SV:</span>
                  <p className="mt-0.5">Thứ Hai - Thứ Sáu: 08:00 - 11:30 | 13:30 - 17:00</p>
                  <p className="text-slate-500 mt-0.5">(Thứ Bảy & Chủ Nhật nghỉ theo quy định trường)</p>
                </div>
              </div>

              <div className="flex items-start gap-3">
                <PhoneCall className="w-4 h-4 text-teal-700 shrink-0 mt-0.5" />
                <div>
                  <span className="font-semibold text-slate-900">Điện thoại liên hệ:</span>
                  <p className="mt-0.5">Văn phòng Khoa: (024) 3754.7892</p>
                  <p className="text-amber-800 font-medium mt-0.5">Hotline trợ lý NCKH: 0988.245.890</p>
                </div>
              </div>

              <div className="flex items-start gap-3">
                <Mail className="w-4 h-4 text-teal-700 shrink-0 mt-0.5" />
                <div>
                  <span className="font-semibold text-slate-900">Hòm thư điện tử:</span>
                  <p className="mt-0.5 font-mono text-indigo-950 font-medium">{FACULTY_INFO.email}</p>
                </div>
              </div>
            </div>
          </div>

          {/* Officers Card */}
          <div className="bg-slate-50 rounded-2xl border border-slate-200 p-6 space-y-4 text-xs">
            <h3 className="font-bold text-slate-900 flex items-center gap-2">
              <GraduationCap className="w-4 h-4 text-amber-600" />
              <span>Cán Bộ Phụ Trách Nghiên Cứu Khoa Học</span>
            </h3>

            <div className="space-y-3">
              <div className="p-3 bg-white rounded-lg border border-slate-200">
                <div className="font-semibold text-slate-900">TS. Nguyễn Thị Bích Loan</div>
                <div className="text-slate-500">Phó Trưởng khoa phụ trách NCKH & Hợp tác quốc tế</div>
                <div className="text-[11px] text-indigo-950 mt-1">Email: loan.ntb@edu-univ.vn</div>
              </div>

              <div className="p-3 bg-white rounded-lg border border-slate-200">
                <div className="font-semibold text-slate-900">ThS. Phạm Văn Huy</div>
                <div className="text-slate-500">Trợ lý Nghiên cứu Khoa học Sinh viên</div>
                <div className="text-[11px] text-indigo-950 mt-1">Phòng trực: P.304 Nhà A4 · ĐT: 0988.245.890</div>
              </div>
            </div>
          </div>
        </div>

        {/* Right Column: Online Inquiry Form (7 cols) */}
        <div className="lg:col-span-7">
          <div className="bg-white rounded-2xl border border-slate-200 p-8 shadow-xs">
            <div className="space-y-2 mb-6">
              <h2 className="text-lg font-bold text-slate-900 font-academic">
                Gửi Thắc Mắc & Đăng Ký Tư Vấn NCKH Trực Tuyến
              </h2>
              <p className="text-xs text-slate-600 leading-relaxed">
                Sinh viên có thể gửi câu hỏi về thủ tục đăng ký đề tài, tìm giảng viên hướng dẫn hoặc vướng mắc trong quá trình thực hiện khảo sát. Trợ lý NCKH sẽ phản hồi qua email trong vòng 24 giờ làm việc.
              </p>
            </div>

            {isSubmitted ? (
              <div className="py-10 text-center space-y-4">
                <CheckCircle2 className="w-16 h-16 text-emerald-600 mx-auto animate-bounce" />
                <h3 className="text-xl font-bold text-slate-900 font-academic">
                  Gửi yêu cầu hỗ trợ thành công!
                </h3>
                <p className="text-xs text-slate-600 max-w-md mx-auto leading-relaxed">
                  Cảm ơn sinh viên <span className="font-semibold text-slate-900">{senderName}</span>. Yêu cầu tư vấn của bạn đã được chuyển đến Trợ lý NCKH Khoa KHGD.
                </p>

                <div className="p-4 bg-stone-50 border border-slate-200 rounded-xl max-w-sm mx-auto text-xs space-y-1">
                  <div className="text-slate-500">Mã phiếu tiếp nhận (Tracking Ticket):</div>
                  <div className="text-base font-mono font-bold text-indigo-950 tracking-wider">
                    {ticketId}
                  </div>
                  <div className="text-[11px] text-slate-500">
                    Phản hồi sẽ được gửi đến email: <span className="font-medium text-slate-800">{email}</span>
                  </div>
                </div>

                <div className="pt-4">
                  <button
                    onClick={() => {
                      setIsSubmitted(false);
                      setMessage('');
                    }}
                    className="px-5 py-2.5 bg-indigo-950 hover:bg-indigo-900 text-white rounded-lg text-xs font-semibold transition-colors"
                  >
                    Gửi thêm câu hỏi khác
                  </button>
                </div>
              </div>
            ) : (
              <form onSubmit={handleSubmitInquiry} className="space-y-4 text-xs">
                <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
                  <div>
                    <label className="block font-medium text-slate-700 mb-1">
                      Họ và tên sinh viên *
                    </label>
                    <input
                      type="text"
                      required
                      value={senderName}
                      onChange={(e) => setSenderName(e.target.value)}
                      placeholder="Nguyễn Văn An"
                      className="w-full px-3 py-2 border border-slate-300 rounded-lg text-slate-900 focus:outline-none focus:ring-1 focus:ring-indigo-900"
                    />
                  </div>

                  <div>
                    <label className="block font-medium text-slate-700 mb-1">
                      Mã số sinh viên (MSSV) *
                    </label>
                    <input
                      type="text"
                      required
                      value={studentId}
                      onChange={(e) => setStudentId(e.target.value)}
                      placeholder="725101001"
                      className="w-full px-3 py-2 border border-slate-300 rounded-lg text-slate-900 focus:outline-none focus:ring-1 focus:ring-indigo-900"
                    />
                  </div>
                </div>

                <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
                  <div>
                    <label className="block font-medium text-slate-700 mb-1">
                      Email sinh viên (@edu-univ.vn) *
                    </label>
                    <input
                      type="email"
                      required
                      value={email}
                      onChange={(e) => setEmail(e.target.value)}
                      placeholder="an.nv@edu-univ.vn"
                      className="w-full px-3 py-2 border border-slate-300 rounded-lg text-slate-900 focus:outline-none focus:ring-1 focus:ring-indigo-900"
                    />
                  </div>

                  <div>
                    <label className="block font-medium text-slate-700 mb-1">
                      Số điện thoại liên hệ *
                    </label>
                    <input
                      type="tel"
                      required
                      value={phone}
                      onChange={(e) => setPhone(e.target.value)}
                      placeholder="0912 345 678"
                      className="w-full px-3 py-2 border border-slate-300 rounded-lg text-slate-900 focus:outline-none focus:ring-1 focus:ring-indigo-900"
                    />
                  </div>
                </div>

                <div>
                  <label className="block font-medium text-slate-700 mb-1">
                    Chủ đề / Vấn đề cần hỗ trợ *
                  </label>
                  <select
                    value={inquiryType}
                    onChange={(e) => setInquiryType(e.target.value)}
                    className="w-full px-3 py-2 border border-slate-300 rounded-lg text-slate-900 focus:outline-none"
                  >
                    <option value="Đăng ký đề tài">Thắc mắc về Đăng ký đề tài & Thuyết minh Mẫu 01</option>
                    <option value="Tìm GVHD">Cần kết nối & Giới thiệu Giảng viên hướng dẫn</option>
                    <option value="Kinh phí & Thủ tục">Quy trình giải ngân kinh phí hỗ trợ đề tài</option>
                    <option value="Bảo vệ & Nghiệm thu">Hồ sơ nghiệm thu & Hội đồng bảo vệ cấp Khoa</option>
                    <option value="Ý kiến khác">Ý kiến và đề xuất khác</option>
                  </select>
                </div>

                <div>
                  <label className="block font-medium text-slate-700 mb-1">
                    Nội dung chi tiết câu hỏi *
                  </label>
                  <textarea
                    required
                    rows={4}
                    value={message}
                    onChange={(e) => setMessage(e.target.value)}
                    placeholder="Mô tả cụ thể vấn đề hoặc ý tưởng đề tài mà bạn và nhóm đang gặp vướng mắc..."
                    className="w-full px-3 py-2 border border-slate-300 rounded-lg text-slate-900 focus:outline-none focus:ring-1 focus:ring-indigo-900"
                  />
                </div>

                <div className="pt-2 flex items-center justify-end">
                  <button
                    type="submit"
                    className="px-6 py-2.5 bg-indigo-950 hover:bg-indigo-900 text-white font-semibold rounded-lg shadow-xs transition-colors flex items-center gap-2"
                  >
                    <Send className="w-4 h-4" />
                    <span>Gửi Phiếu Thắc Mắc Đến Ban NCKH</span>
                  </button>
                </div>
              </form>
            )}
          </div>
        </div>
      </div>

      {/* Frequently Asked Questions (FAQ) Section */}
      <div className="bg-white rounded-2xl border border-slate-200 p-8 shadow-xs space-y-6">
        <div className="space-y-1">
          <div className="flex items-center gap-2 text-indigo-900 font-semibold text-xs uppercase tracking-wide">
            <HelpCircle className="w-4 h-4" />
            <span>HỎI ĐÁP HỌC THUẬT PHỔ BIẾN</span>
          </div>
          <h2 className="text-xl font-bold text-slate-900 font-academic">
            Câu Hỏi Thường Gặp Về Nghiên Cứu Khoa Học Sinh Viên
          </h2>
          <p className="text-xs text-slate-600">
            Tổng hợp những giải đáp hữu ích cho các bạn sinh viên chuẩn bị bắt đầu đề tài nghiên cứu đầu tiên.
          </p>
        </div>

        <div className="space-y-3 pt-2">
          {faqs.map((faq, idx) => {
            const isExpanded = expandedFaq === idx;
            return (
              <div
                key={idx}
                className="border border-slate-200 rounded-xl overflow-hidden transition-all"
              >
                <button
                  onClick={() => setExpandedFaq(isExpanded ? null : idx)}
                  className="w-full text-left p-4 bg-slate-50/70 hover:bg-slate-100/70 transition-colors flex items-center justify-between gap-4 font-semibold text-xs sm:text-sm text-slate-900"
                >
                  <span>{faq.q}</span>
                  {isExpanded ? (
                    <ChevronUp className="w-4 h-4 text-slate-500 shrink-0" />
                  ) : (
                    <ChevronDown className="w-4 h-4 text-slate-500 shrink-0" />
                  )}
                </button>
                {isExpanded && (
                  <div className="p-4 bg-white text-xs sm:text-sm text-slate-600 leading-relaxed border-t border-slate-200">
                    {faq.a}
                  </div>
                )}
              </div>
            );
          })}
        </div>
      </div>
    </div>
  );
};
