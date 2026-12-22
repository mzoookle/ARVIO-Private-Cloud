FROM nginx:stable-alpine@sha256:83cc137be6094da4a311e2882a048eb15d463ff06250f4c05dd611d27468bdce
LABEL org.opencontainers.image.source="https://github.com/mzoookle/ARVIO-Private-Cloud" \
      org.opencontainers.image.title="arvio-portal" \
      org.opencontainers.image.licenses="Apache-2.0"
COPY licenses/LICENSE licenses/NOTICE /app/licenses/
COPY index.html admin.html delete-account.html oidc-callback.html account-security.html tv-pair.html /usr/share/nginx/html/
COPY assets/ /usr/share/nginx/html/assets/
COPY discord/ /usr/share/nginx/html/discord/
COPY nginx.conf /etc/nginx/nginx.conf
COPY nginx-portal.conf /etc/nginx/conf.d/default.conf
COPY portal-entrypoint.sh /usr/local/bin/portal-entrypoint.sh
RUN chmod 0755 /usr/local/bin/portal-entrypoint.sh
EXPOSE 8080
USER nginx
HEALTHCHECK --interval=15s --timeout=5s --retries=5 \
  CMD ["wget", "-q", "-O", "/dev/null", "http://127.0.0.1:8080/health"]
ENTRYPOINT ["/usr/local/bin/portal-entrypoint.sh"]
