FROM node:24.14.0-alpine AS builder
WORKDIR /workspace
COPY package.json package-lock.json ./
RUN npm ci
COPY index.html tsconfig.json vite.config.ts ./
COPY src ./src
RUN npm run build

FROM nginxinc/nginx-unprivileged:1.28.2-alpine
ENV PUBLIC_SCHEME=http \
    NGINX_ENVSUBST_FILTER=^PUBLIC_SCHEME$
COPY deploy/nginx.conf /etc/nginx/templates/default.conf.template
COPY --from=builder /workspace/dist /usr/share/nginx/html
EXPOSE 8080
HEALTHCHECK --interval=10s --timeout=3s --start-period=5s --retries=3 CMD wget -q --spider http://127.0.0.1:8080/healthz || exit 1
