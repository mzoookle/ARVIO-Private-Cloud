FROM node:22-alpine@sha256:83d923b3c7447fd998cbada9d918d67f64efc7375a104f4ce681f0e8cd496400 AS base

FROM base AS dependencies
WORKDIR /app
COPY private-cloud/runtime/package.json private-cloud/runtime/package-lock.json ./
RUN npm ci --omit=dev --ignore-scripts --no-audit --no-fund
COPY scripts/cloud-notices.mjs ./scripts/
RUN node scripts/cloud-notices.mjs /licenses

FROM base
LABEL org.opencontainers.image.source="https://github.com/mzoookle/ARVIO-Private-Cloud" \
      org.opencontainers.image.title="arvio-cloud" \
      org.opencontainers.image.licenses="Apache-2.0"
ENV NODE_ENV=production \
    ARVIO_PRIVATE_CLOUD=true \
    HOST=0.0.0.0 \
    PORT=3000
WORKDIR /app
COPY --from=dependencies /app/node_modules ./node_modules
COPY --from=dependencies /licenses/ /app/licenses/
COPY licenses/LICENSE licenses/NOTICE /app/licenses/
COPY private-cloud/runtime/package.json private-cloud/runtime/package-lock.json ./
COPY netlify/functions ./netlify/functions
COPY private-cloud ./private-cloud
RUN node private-cloud/check-routes.js
EXPOSE 3000
USER node
HEALTHCHECK --interval=15s --timeout=5s --start-period=65s --retries=5 \
  CMD ["node", "-e", "fetch('http://127.0.0.1:'+process.env.PORT+'/health').then(r=>process.exit(r.ok?0:1)).catch(()=>process.exit(1))"]
CMD ["sh", "-ec", "node private-cloud/migrate.js && exec node private-cloud/server.js"]
