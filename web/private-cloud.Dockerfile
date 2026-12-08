FROM node:22.23.3-bookworm-slim AS dependencies
WORKDIR /app
ENV NEXT_TELEMETRY_DISABLED=1
COPY package.json package-lock.json ./
RUN npm ci

FROM dependencies AS builder
ARG ARVIO_PUBLIC_ORIGIN
# NEXT_PUBLIC values must be present during next build, not just at runtime.
ARG NEXT_PUBLIC_YOUTUBE_DEFAULT_INVIDIOUS_URL=""
ARG NEXT_PUBLIC_YOUTUBE_DEFAULT_SPONSORBLOCK_URL=""
ENV NODE_ENV=production \
    NEXT_TELEMETRY_DISABLED=1 \
    NEXT_PUBLIC_SELF_HOSTED=true \
    NEXT_PUBLIC_PAYWALL_ENABLED=false \
    NEXT_PUBLIC_UNRAID_DISTRIBUTION=false \
    ARVIO_STANDALONE=true \
    ARVIO_TRANSLATION_MODE=prebuilt \
    NEXT_PUBLIC_ARVIO_AUTH_PORTAL_URL=${ARVIO_PUBLIC_ORIGIN}/portal \
    NEXT_PUBLIC_ARVIO_PRIVATE_CLOUD_URL=${ARVIO_PUBLIC_ORIGIN}/api/cloud \
    NEXT_PUBLIC_YOUTUBE_DEFAULT_INVIDIOUS_URL=${NEXT_PUBLIC_YOUTUBE_DEFAULT_INVIDIOUS_URL} \
    NEXT_PUBLIC_YOUTUBE_DEFAULT_SPONSORBLOCK_URL=${NEXT_PUBLIC_YOUTUBE_DEFAULT_SPONSORBLOCK_URL}
COPY . .
RUN test -n "$ARVIO_PUBLIC_ORIGIN" \
    && npm run build

FROM node:22.23.3-bookworm-slim AS runner
WORKDIR /app
ARG ARVIO_PUBLIC_ORIGIN
ENV NODE_ENV=production \
    NEXT_TELEMETRY_DISABLED=1 \
    NEXT_PUBLIC_SELF_HOSTED=true \
    NEXT_PUBLIC_PAYWALL_ENABLED=false \
    NEXT_PUBLIC_UNRAID_DISTRIBUTION=false \
    NEXT_PUBLIC_ARVIO_AUTH_PORTAL_URL=${ARVIO_PUBLIC_ORIGIN}/portal \
    NEXT_PUBLIC_ARVIO_PRIVATE_CLOUD_URL=${ARVIO_PUBLIC_ORIGIN}/api/cloud \
    HOSTNAME=0.0.0.0 \
    PORT=3000 \
    SIMKL_SESSION_DIR=/app/.data/simkl-sessions \
    WETRAKR_SESSION_DIR=/app/.data/wetrakr-sessions
COPY --from=builder --chown=node:node /app/.next/standalone ./
COPY --from=builder --chown=node:node /app/.next/static ./.next/static
COPY --from=builder --chown=node:node /app/public ./public
COPY --from=builder --chown=node:node /app/LICENSE ./licenses/ARVIO-LICENSE
RUN mkdir -p /app/.data/simkl-sessions /app/.data/wetrakr-sessions \
    && chown -R node:node /app/.data \
    && chmod 700 /app/.data
USER node
EXPOSE 3000
HEALTHCHECK --interval=30s --timeout=5s --start-period=30s \
  CMD node -e "fetch('http://127.0.0.1:3000/version.json',{signal:AbortSignal.timeout(4000)}).then(r=>process.exit(r.ok?0:1)).catch(()=>process.exit(1))"
CMD ["node", "server.js"]
