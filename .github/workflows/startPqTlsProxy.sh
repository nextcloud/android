#!/bin/sh

# SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
# SPDX-License-Identifier: AGPL-3.0-or-later

# Starts the post-quantum-only TLS proxy (pqTlsProxy.conf) on port 443, in front of the given server container.
# Usage: startPqTlsProxy.sh <server container> <certificate directory>

set -e

SERVER_CONTAINER="$1"
CERT_DIR="$2"
PROXY_CONTAINER=pq-tls-proxy
PROXY_IMAGE=nginx:1.30-alpine
EMULATOR_HOST_IP=10.0.2.2
READY_ATTEMPTS=30

mkdir -p "$CERT_DIR"
openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -nodes -days 2 \
    -subj "/CN=$EMULATOR_HOST_IP" -addext "subjectAltName=IP:$EMULATOR_HOST_IP" \
    -keyout "$CERT_DIR/proxy.key" -out "$CERT_DIR/proxy.crt"

NETWORK=$(docker inspect "$SERVER_CONTAINER" \
    --format '{{range $name, $settings := .NetworkSettings.Networks}}{{$name}}{{end}}')

docker run -d --name "$PROXY_CONTAINER" --network "$NETWORK" -p 443:443 \
    -v "$CERT_DIR:/etc/nginx/certs:ro" \
    -v "$(dirname "$(realpath "$0")")/pqTlsProxy.conf:/etc/nginx/conf.d/default.conf:ro" \
    "$PROXY_IMAGE"

attempt=0
until curl --silent --insecure --output /dev/null --curves X25519MLKEM768 https://localhost/; do
    attempt=$((attempt + 1))
    if [ "$attempt" -ge "$READY_ATTEMPTS" ]; then
        echo "Proxy did not accept a X25519MLKEM768 handshake"
        docker logs "$PROXY_CONTAINER"
        exit 1
    fi
    sleep 1
done

if curl --silent --insecure --output /dev/null --curves X25519 https://localhost/; then
    echo "Proxy accepted a handshake without X25519MLKEM768"
    exit 1
fi
