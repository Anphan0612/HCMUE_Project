# Môi trường Docker và CI — E01 / S1-04

## 1. Trạng thái và giới hạn

**Hạ tầng local đã kiểm chứng; S1-04 vẫn Partial.** Không deploy staging/production trong thay đổi này. Các blocker quyền truy cập, OTP, danh tính và tiền trong [kiểm kê](REPOSITORY_AUDIT.md) vẫn còn; chỉ dùng dữ liệu giả và số dư mô phỏng. Không public stack hiện tại lên Internet, kể cả gọi là staging.

Baseline: [ADR-001](ADR_001_TECHNICAL_BASELINE.md). FE còn fixtures, chưa tích hợp API nghiệp vụ; proxy `/api` không đồng nghĩa các màn hình đã kết nối backend. Vercel hiện hữu không được thay đổi/deploy, không tự có proxy Docker này.

## 2. Cấu trúc và phân tách

| Môi trường | Compose project | DB/user | Network/volume | Cổng host |
|---|---|---|---|---|
| Dev | `hcmue-dev` | `hcmue_dev` | Prefix theo project | Web 3000, BE 8080, Mailpit 8025; chỉ `127.0.0.1` |
| Staging (template) | `hcmue-staging` | `hcmue_staging` | Prefix riêng | Web 3100 chỉ loopback, cần ingress HTTPS có kiểm soát truy cập |
| Test | `hcmue-test` hoặc `-p hcmue-e01-ci` | `hcmue_ci`, credential giả cố định | DB tmpfs, không dữ liệu bền; cache Maven riêng | Không publish |
| Smoke tự động | `hcmue-smoke-<random>` | DB/user test phát sinh | Volume riêng, xóa trong `finally` | Cổng loopback ngẫu nhiên |
| Prod | Chưa cung cấp stack triển khai | Phải riêng | Phải riêng | Chưa được phép khởi chạy |

`COMPOSE_PROJECT_NAME`, DB name/user/password, JWT secret và image tag bắt buộc. Template đặt tên khác nhau; không đổi chúng về cùng một project, không dùng `-p` chung giữa môi trường. PostgreSQL không publish cổng, ở network `database` internal. Không có `container_name` hoặc tên volume toàn cục. Project khác trên cùng Docker daemon chỉ là cách ly vận hành, không là security boundary chống người có quyền Docker.

Cả dev/staging dùng PostgreSQL 16.13, Flyway và Hibernate validate; H2 chỉ ở test dependency. Không sửa V1 đã phát hành hay tự baseline DB cũ. DB có dữ liệu cần backup và kiểm tra migration history trước khi đổi cấu hình. **V1 còn whitelist mẫu**, không dùng làm bằng chứng SV thật hoặc seed production được phê duyệt.

## 3. Chạy dev

Yêu cầu: Docker Desktop/Engine + Compose v2 hỗ trợ `--wait`; Node 24 cho script kiểm tra. Java/Maven trên host không bắt buộc. Lần build đầu tải image/npm/Maven qua mạng.

1. Sao chép `.env.example` thành `.env.dev` (file local được ignore).
2. Tạo **hai giá trị khác nhau** bằng lệnh sau, chạy riêng cho `DB_PASSWORD` và `JWT_SECRET`, rồi điền file local:

   ```sh
   node -e "console.log(require('node:crypto').randomBytes(32).toString('hex'))"
   ```

3. Khởi động:

   ```sh
   docker compose --env-file .env.dev -f docker-compose.yml -f docker-compose.dev.yml up -d --build --wait
   docker compose --env-file .env.dev -f docker-compose.yml -f docker-compose.dev.yml ps
   ```

Web: `http://localhost:3000`; backend/dev Swagger: `http://localhost:8080/swagger-ui.html`; Mailpit: `http://localhost:8025`. Mailpit chỉ là hộp thư test cục bộ, **không** chứng minh OTP tới hộp thư trường thật. Từ S1-05, `MailService` đã bỏ log OTP, hoạt động theo cơ chế **fail-closed** (`503 MAIL_DELIVERY_FAILED` khi lỗi SMTP) và hỗ trợ `APP_MAIL_ALLOWLIST_ENABLED=true` + `APP_MAIL_ALLOWLIST` (mặc định bật ở `staging`) để chỉ gửi thử nghiệm tới đúng địa chỉ `@student.hcmue.edu.vn` có chủ hộp thư đồng ý.

Muốn chạy FE bằng Vite: khởi động `postgres server mailpit` thay vì cả stack, rồi `npm ci` và `npm run dev`. Proxy dev đã có `/api` tới localhost:8080. Chạy Java trên host phải export biến môi trường vào tiến trình Java; Spring không tự đọc file `.env.dev` như Compose.

### Dừng và reset — chỉ dev

Giữ dữ liệu:

```sh
docker compose --env-file .env.dev -f docker-compose.yml -f docker-compose.dev.yml down
```

**Xóa dữ liệu dev không thể hoàn tác:** kiểm tra `.env.dev` đặt `COMPOSE_PROJECT_NAME=hcmue-dev`, không có `-p` override, rồi mới chạy:

```sh
docker compose --env-file .env.dev -f docker-compose.yml -f docker-compose.dev.yml down --volumes
```

Không đổi lệnh reset sang file staging/prod. Không dùng `docker system prune --volumes`. Đổi `POSTGRES_*` không đổi user/password của volume đã được khởi tạo: cần migration credential có kiểm soát hoặc reset **dev** nếu dữ liệu có thể bỏ.

## 4. Staging (M0 — Cloudflare Tunnel + Zero Trust Access) và thiết kế production

`deploy/staging.env.example` là template, không chứa secret. Copy sang `.env.staging` (ignored), điền secret độc lập (`DB_PASSWORD`, `JWT_SECRET`), host SMTP thật + `APP_MAIL_ALLOWLIST` (chỉ địa chỉ `@student.hcmue.edu.vn` có chủ hộp thư đồng ý), `CORS_ALLOWED_ORIGINS=https://<staging-host>` và `IMAGE_TAG` bằng **commit SHA đã được review**. Dùng base + `docker-compose.staging.yml`, **không** kèm override dev và không dùng tag `dev-local`/`latest`.

`docker-compose.staging.yml` đặt mặc định fail-closed tường minh (`APP_MAIL_ALLOWLIST_ENABLED=true`, `APP_AUTH_COOKIE_SECURE=true`, `PUBLIC_SCHEME=https`, cổng `127.0.0.1:3100`), ngăn base `docker-compose.yml` vô tình tắt allowlist khi `.env.staging` bỏ sót biến.

### Quy trình dựng M0 staging trên host hiện tại

1. Build image gắn đúng commit SHA:

   ```sh
   docker build -t hcmue-server:<commit-sha> ./server
   docker build -t hcmue-web:<commit-sha> .
   ```

2. Khởi chạy stack cô lập `hcmue-staging`:

   ```sh
   docker compose --env-file .env.staging -f docker-compose.yml -f docker-compose.staging.yml up -d --no-build --wait
   ```

3. Cấu hình **Cloudflare Tunnel + Zero Trust Access** (xem mẫu `deploy/cloudflare/staging-tunnel-config.example.yml`, copy ra ngoài repo như `~/.cloudflared/hcmue-staging.yml`):
   - Tạo Self-Hosted Access application cho hostname staging, chỉ cho phép email người thử đồng ý.
   - Ingress trỏ duy nhất tới `http://127.0.0.1:3100`. Không mở cổng 3100 hay PostgreSQL ra ngoài.
   - Xác nhận request HTTPS chưa xác thực bị chặn (`302`/`303`/`401`/`403`).

4. Chạy kiểm chứng tự động (chỉ đọc, không lộ secret):

   ```sh
   node scripts/verify-staging.mjs --url=https://<staging-host> --check-docker-isolation
   ```

   *(Tùy chọn: đặt biến môi trường `CF_ACCESS_CLIENT_ID` và `CF_ACCESS_CLIENT_SECRET` để kiểm thử thêm suite ứng dụng xuyên qua HTTPS Access; không truyền secret qua CLI args.)*

5. Checklist nghiệm thu OTP thật (`S1-05`) trên staging HTTPS:
   - Đăng nhập bằng **đúng 1 địa chỉ `@student.hcmue.edu.vn` có chủ hộp thư đồng ý** nằm trong `APP_MAIL_ALLOWLIST`.
   - Nhận email OTP thật qua SMTP, xác minh thành công, kiểm tra cookie `HCMUE_SESSION` có `HttpOnly; Secure; SameSite=Lax`, và `GET /api/auth/me` trả `200`.
   - Kiểm tra 1 địa chỉ `@student.hcmue.edu.vn` giả định/không nằm trong allowlist (hoặc cấu hình allowlist loại trừ) trả `403 RECIPIENT_NOT_ALLOWLISTED`, và domain ngoài (`@example.invalid`) trả `400`.
   - Kiểm tra log container `server` **không chứa plaintext OTP**; lưu biên bản đã làm sạch (che email/OTP/secret) trước khi đóng `S1-04` và `S1-05`.

### Lưu ý giới hạn M0 so với production (`S6-07`)

- Chạy `hcmue-staging` + `cloudflared` trên cùng host máy cá nhân là chấp nhận được cho **M0 staging riêng tư** (có cách ly Compose project/network/volume/DB/secret khỏi `hcmue-dev`).
- CI hiện build/load/test image (gồm cả `--smoke` và `--staging-smoke`), **không push registry hoặc deploy tự động**.
- Prod (`S6-07`) vẫn bắt buộc host/project/DB/user/secret tách riêng, tách quyền migration và app theo least privilege, secret manager, TLS, admin MFA, giám sát, hạn mức, backup ngoài host/restore drill, owner và Go/No-Go. Không có hướng dẫn reset prod. Gate B tiền thật vẫn đóng.

## 5. Kiểm thử tái lập

Kiểm tra cấu hình tĩnh, không khởi động service, không cần secret thật:

```sh
node scripts/check-environments.mjs
```

Script tạo credential test trong memory, kiểm project/network/volume/user/secret khác nhau, fail-closed staging defaults (`APP_MAIL_ALLOWLIST_ENABLED=true`, `APP_AUTH_COOKIE_SECURE=true`, `PUBLIC_SCHEME=https`, cổng `3100`), DB không publish, cổng loopback và cấu hình thiếu secret phải fail. Không in resolved Compose config chứa secret.

Unit + integration PostgreSQL (Java 21 chạy trong container):

```sh
docker compose -p hcmue-e01-ci -f docker-compose.test.yml up --abort-on-container-exit --exit-code-from tests
docker compose -p hcmue-e01-ci -f docker-compose.test.yml down
```

DB tmpfs mất khi container dừng; chỉ cache Maven giữ lại. Kết quả ở `server/target/surefire-reports` và `server/target/failsafe-reports` (ignored). Nếu host có Java 21/Maven và DB test riêng, dùng `mvn --batch-mode --no-transfer-progress verify -Ppostgres-it` trong `server`, cung cấp `DB_HOST/DB_PORT/DB_NAME/DB_USER/DB_PASSWORD/JWT_SECRET` qua environment. Không chạy IT vào DB dev/staging/prod.

Build và smoke stack cô lập (`dev` và `staging`), không sửa `.env` của người dùng:

```sh
docker build -t hcmue-server:e01-local ./server
docker build -t hcmue-web:e01-local .
node scripts/check-environments.mjs --smoke --image-tag=e01-local
node scripts/check-environments.mjs --staging-smoke --image-tag=e01-local
```

Smoke tạo project riêng với secret ngẫu nhiên/cổng ngẫu nhiên (`hcmue-smoke-*` cho dev, `hcmue-staging-smoke-*` cho staging), kiểm PostgreSQL migration/readiness, nginx `/api`, cookie `XSRF-TOKEN` (`Secure; SameSite=Lax` trên staging), CSRF (`403 CSRF_TOKEN_INVALID`), chặn domain ngoài (`400` với `smoke-test@example.invalid`), fail-closed env (`SPRING_PROFILES_ACTIVE=staging`, `APP_MAIL_ALLOWLIST_ENABLED=true`, `APP_AUTH_COOKIE_SECURE=true`), management paths không lộ (`404`); tự xóa đúng volume smoke sau khi chạy. Không gửi email thật hoặc thử thanh toán. Khi tiến trình bị kill cứng, xem project `hcmue-smoke-*` / `hcmue-staging-smoke-*` còn sót và chỉ dọn đúng project test đó.

## 6. Evidence local ngày 2026-11-08

| Kiểm tra | Kết quả |
|---|---|
| `npm run build` | PASS; cảnh báo chunk JS >500 kB còn nguyên |
| `npm run lint` (typecheck) | PASS sau khi gỡ hai option MSAL không còn hợp lệ (`navigateToLoginRequestUrl`, `storeAuthStateInCookie`) khỏi `src/services/auth/msalConfig.ts`; baseline trước đó FAIL TS2353. Chưa kiểm thử đăng nhập Microsoft thực tế |
| Maven `verify -Ppostgres-it` qua Compose | PASS: 8 unit + 5 integration, 0 failures/errors |
| Flyway / Hibernate / readiness | PASS trên PostgreSQL 16.13 thật; V1 + 7 bảng, `ddl-auto=validate`, probes UP, `/actuator/env` 403 |
| Spike transaction | PASS rollback và conditional update 2 request; xem [báo cáo](POSTGRES_TRANSACTION_SPIKE.md) |
| Image FE/BE | Cả hai build PASS, runtime non-root; smoke các service healthy |
| Check config + smoke | PASS isolation/secret guard, `/healthz` 200, `/api/auth/me` 401, `/api/surveys` 200, management/docs qua web 404 |
| GitHub Actions / staging / mailbox / backup | Chưa chạy remote/chưa triển khai/chưa nghiệm thu |

Các lệnh CI FE (`npm ci`, lint, build) đều đạt local, nhưng workflow chưa chạy trên GitHub nên chưa được tuyên bố CI xanh. Không dùng test hạ tầng để kết luận bảo mật auth/tiền đã đạt.
