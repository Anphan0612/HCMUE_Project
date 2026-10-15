export type PageType = 
  | 'home'
  | 'activities'
  | 'surveys'
  | 'documents'
  | 'commendations'
  | 'library'
  | 'news'
  | 'contact';

export interface ResearchActivity {
  id: string;
  title: string;
  date: string;
  category: 'Hội thảo' | 'Bảo vệ đề tài' | 'Workshop' | 'Tập huấn' | 'Lễ trao giải';
  summary: string;
  location: string;
  participants: string;
  image: string;
  photos: string[];
  tags: string[];
}

export interface SurveyQuestion {
  id: string;
  title: string;
  type: 'single' | 'multiple' | 'text' | 'scale';
  options?: string[];
  required?: boolean;
}

export interface ResearchSurvey {
  id: string;
  title: string;
  teamName: string;
  facultyAdvisor: string;
  studentLeader: string;
  email: string;
  targetAudience: string;
  description: string;
  currentResponses: number;
  targetResponses: number;
  deadline: string;
  category: string;
  isClosed?: boolean;
  questions: SurveyQuestion[];
}

export interface AcademicDocument {
  id: string;
  code: string;
  title: string;
  issuedDate: string;
  issuer: 'Cấp Khoa' | 'Cấp Trường' | 'Bộ GD&ĐT';
  category: 'Thông báo' | 'Quy chế & Thể lệ' | 'Biểu mẫu nộp' | 'Hướng dẫn kỹ thuật';
  fileType: 'pdf' | 'docx' | 'xlsx';
  fileSize: string;
  downloadCount: number;
  excerpt: string;
  fullContent: string;
}

export interface CommendationAward {
  id: string;
  year: string;
  awardLevel: 'Giải Nhất' | 'Giải Nhì' | 'Giải Ba' | 'Giải Khuyến khích';
  competition: 'Cấp Khoa' | 'Cấp Trường' | 'Giải Sinh viên NCKH Euréka' | 'Giải Bộ GD&ĐT';
  projectTitle: string;
  authors: string[];
  advisor: string;
  classCohort: string;
  certificateImage: string;
  abstract: string;
  score: string;
}

export interface ResearchThesis {
  id: string;
  code: string;
  title: string;
  year: string;
  authors: string[];
  advisor: string;
  category: 'Công nghệ giáo dục' | 'Tâm lý học đường' | 'Phương pháp dạy học' | 'Quản lý giáo dục' | 'Đo lường & Đánh giá';
  score: number;
  award?: string;
  abstract: string;
  keywords: string[];
  pages: number;
  fileSize: string;
  downloads: number;
  views: number;
}

export interface NewsItem {
  id: string;
  title: string;
  publishedDate: string;
  category: 'Lịch thi & Cuộc thi' | 'Thông báo kết quả' | 'Tập huấn NCKH' | 'Hội thảo quốc tế';
  excerpt: string;
  content: string;
  thumbnail?: string;
  deadline?: string;
  isPinned?: boolean;
}

export interface ContactInquiry {
  id: string;
  senderName: string;
  studentId: string;
  email: string;
  phone: string;
  inquiryType: string;
  message: string;
  date: string;
}
