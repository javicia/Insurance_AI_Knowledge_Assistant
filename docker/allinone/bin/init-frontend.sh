#!/bin/bash
# Generates env.js and the CSP header from environment variables, before nginx starts.
#
# The multi-container frontend did this from its own nginx entrypoint hook. The all-in-one image
# initially shipped both files as static copies with localhost:8000 and localhost:8180 baked in,
# which silently removes the one thing they exist for: the bundle is built once and repointed at
# runtime. A static CSP also makes the image unusable on any other port - which is exactly how it
# has to be validated, side by side with the live deployment on different ports.
#
# The trailing slash on the issuer is mandatory and was a real incident: a CSP source expression
# whose path does not end in "/" matches that ONE exact URL (CSP Level 3 path-part match). The
# issuer is a base URL and every call the app makes sits underneath it, so listing it verbatim
# allowed none of them: OIDC discovery was blocked, login could never start, and nginx, the
# container health check and every curl-based probe stayed green - none of them execute
# JavaScript or enforce CSP.
set -euo pipefail

: "${PUBLIC_API_BASE_URL:=}"
: "${PUBLIC_OIDC_ISSUER:=http://localhost:8180/realms/insurance-ai}"
: "${PUBLIC_OIDC_CLIENT_ID:=insurance-ai-frontend}"
: "${PUBLIC_ORIGIN:=http://localhost:8000}"

cat > /usr/share/nginx/html/env.js <<EOF
window.__env = {
  PUBLIC_API_BASE_URL: '${PUBLIC_API_BASE_URL}',
  PUBLIC_OIDC_ISSUER: '${PUBLIC_OIDC_ISSUER}',
  PUBLIC_OIDC_CLIENT_ID: '${PUBLIC_OIDC_CLIENT_ID}'
};
EOF

connect_src="'self' ${PUBLIC_ORIGIN}"
if [ -n "${PUBLIC_API_BASE_URL}" ]; then
  connect_src="${connect_src} ${PUBLIC_API_BASE_URL}"
fi
case "${PUBLIC_OIDC_ISSUER}" in
  */) connect_src="${connect_src} ${PUBLIC_OIDC_ISSUER}" ;;
  *)  connect_src="${connect_src} ${PUBLIC_OIDC_ISSUER}/" ;;
esac

cat > /etc/nginx/conf.d/csp-header.conf <<EOF
add_header Content-Security-Policy "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline' https://fonts.googleapis.com; font-src 'self' https://fonts.gstatic.com; img-src 'self' data:; connect-src ${connect_src}; frame-ancestors 'none'; base-uri 'self'; form-action 'self'" always;
EOF

# nginx is about to start with these files. A syntax error here would otherwise surface as a dead
# edge with no explanation.
nginx -t

echo "[init] env.js y CSP generados (issuer=${PUBLIC_OIDC_ISSUER} origin=${PUBLIC_ORIGIN})"
