import React from 'react';
import { ChevronRight, ClipboardList } from 'lucide-react';

interface ExternalFormGuidanceCardProps {
  compact?: boolean;
}

/**
 * Reusable creator checklist for configuring Google Forms / Microsoft Forms safely
 * per docs/EXTERNAL_FORM_SPIKE.md (S4-02).
 */
export const ExternalFormGuidanceCard: React.FC<ExternalFormGuidanceCardProps> = ({
  compact = false,
}) => {
  return (
    <details
      open={!compact}
      className="group rounded-xl border border-amber-300 bg-amber-50/80 text-amber-950 text-[11px]"
    >
      <summary className="cursor-pointer select-none px-3.5 py-2.5 font-semibold flex items-center gap-2 list-none [&::-webkit-details-marker]:hidden">
        <ClipboardList className="w-4 h-4 text-amber-800 shrink-0" aria-hidden="true" />
        <span className="flex-1">Hướng dẫn thiết lập biểu mẫu ngoài, đối chiếu mã lượt &amp; Attention Check</span>
        <ChevronRight className="w-4 h-4 text-amber-800 shrink-0 transition-transform group-open:rotate-90" aria-hidden="true" />
      </summary>
      <ol className="list-decimal pl-7 pr-4 pb-3 space-y-1.5 leading-relaxed">
        <li>
          <strong>Tắt thu thập email / định danh:</strong> Trên Google Forms hoặc Microsoft Forms, tắt tùy chọn thu thập email để không lộ email hoặc MSSV sinh viên.
        </li>
        <li>
          <strong>Thêm Câu 1 bắt buộc — Mã tham chiếu lượt làm (<code className="font-mono">ATT-...</code>):</strong> Dùng mã này để đối chiếu 1–1 với danh sách duyệt và phát hiện các dòng gửi trùng trên form ngoài.
        </li>
        <li>
          <strong>Chèn ít nhất 1 câu hỏi Attention Check:</strong> Ví dụ: <em>&ldquo;Để xác nhận bạn đọc kỹ câu hỏi, vui lòng chọn đáp án C.&rdquo;</em> nhằm lọc phản hồi trả lời ẩu.
        </li>
        <li>
          <strong>Đặt Mã xác nhận hoàn thành ở trang xác nhận cuối form (Confirmation Message):</strong> Chỉ hiển thị sau khi sinh viên bấm Gửi — <strong>lưu ý đây KHÔNG phải mã OTP 6 số gửi qua email khi đăng nhập</strong>.
        </li>
        <li>
          <strong>Giới hạn kỹ thuật:</strong> Nền tảng không lưu câu trả lời trên form ngoài và không có quyền thu hồi dữ liệu đã nằm trong Google/Microsoft Forms của người đăng.
        </li>
      </ol>
    </details>
  );
};
