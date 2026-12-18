#!/bin/bash
# Runs on the EC2 host (first boot and every CI deploy): fetch secrets, pull images, restart what changed.
# Usage: up.sh [image-tag]   (default: latest)
set -euo pipefail
source /etc/schedule-appointments.conf # REGION, REGISTRY, PARAM_PREFIX: written by the instance's user data
cd "$(dirname "$0")"

get_param() { aws ssm get-parameter --region "$REGION" --name "$PARAM_PREFIX/$1" --with-decryption --query Parameter.Value --output text; }
umask 077
get_param env > .env
mkdir -p secrets
get_param jwt-private-key > secrets/jwt-private-key.pem
chmod 644 secrets/jwt-private-key.pem # the folder (700) keeps it private; the container must read it

aws ecr get-login-password --region "$REGION" | docker login --username AWS --password-stdin "$REGISTRY"
export REGISTRY IMAGE_TAG="${1:-latest}"
docker compose -f compose.prod.yml --env-file .env pull --quiet
docker compose -f compose.prod.yml --env-file .env up -d --remove-orphans
docker image prune -f
