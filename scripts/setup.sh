#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/.."
mount=''
start=false
profiles=()
while [[ $# -gt 0 ]]; do
  case "$1" in
    --mount) mount="${2:?Use --mount with an existing mount point}"; shift ;;
    --web) profiles+=(--profile web) ;;
    --jellyfin) profiles+=(--profile jellyfin) ;;
    --up) start=true ;;
    --help)
      echo 'Usage: bash scripts/setup.sh [--mount /mnt/media] [--web] [--jellyfin] [--up]'
      exit 0 ;;
    *) echo "Unknown option: $1" >&2; exit 2 ;;
  esac
  shift
done

if [[ -n "$mount" ]]; then
  mount="$(realpath -m -- "$mount")"
  if ! mountpoint -q -- "$mount"; then
    echo "Mount $mount before preparing the media directories." >&2
    exit 1
  fi
fi

docker_cli=(docker)
if ! docker info >/dev/null 2>&1; then
  docker_cli=(sudo docker)
  "${docker_cli[@]}" info >/dev/null
fi
compose=("${docker_cli[@]}" compose "${profiles[@]}")

if [[ ! -e .env ]]; then
  password="$(python3 -c 'import secrets; print(secrets.token_hex(24))')"
  host_uid="$(id -u)"
  host_gid="$(id -g)"
  if [[ "$host_uid" == 0 ]]; then
    host_uid=1000
    host_gid=1000
  fi
  (umask 077; set -o noclobber; sed -e "s/^TRANSMISSION_RPC_PASSWORD=.*/TRANSMISSION_RPC_PASSWORD=$password/" \
      -e "s/^PUID=.*/PUID=$host_uid/" -e "s/^PGID=.*/PGID=$host_gid/" .env.example > .env)
fi

# Read only the resolved storage paths and container identity from Compose.
layout="$("${compose[@]}" config --format json | python3 -c '
import json, sys
services = json.load(sys.stdin)["services"]
app = services["media-importer"]
mounts = {v["target"]: v["source"] for v in app["volumes"]}
if app["environment"]["TRANSMISSION_RPC_PASSWORD"] == "change-me":
    sys.exit("Set TRANSMISSION_RPC_PASSWORD in .env before starting.")
print(mounts["/media"])
print(app["build"]["args"]["APP_UID"] + ":" + app["build"]["args"]["APP_GID"])
print(mounts["/data"])
print(next(v["source"] for v in services["transmission"]["volumes"] if v["target"] == "/config"))
for v in services.get("jellyfin", {}).get("volumes", []):
    if v["target"] in ("/config", "/cache"):
        print(v["source"])
for service in ("web", "jellyfin"):
    for port in services.get(service, {}).get("ports", []):
        ip = port.get("host_ip", "127.0.0.1")
        published = port["published"]
        print(f"{service}: http://{ip}:{published}")
')"
mapfile -t settings <<< "$layout"
media="$(realpath -m -- "${settings[0]}")"
owner="${settings[1]}"
if [[ "$media" == / ]]; then
  echo "Set MEDIA_ROOT to a media directory below the filesystem root." >&2
  exit 1
fi
if [[ -n "$mount" && "$media" != "$mount/"* ]]; then
  echo "MEDIA_ROOT resolves to $media. Set it to a directory on $mount in .env." >&2
  exit 1
fi
[[ "$owner" =~ ^[0-9]+:[0-9]+$ ]] || { echo "PUID and PGID must be numeric." >&2; exit 1; }

managed_dirs=("$media" "$media"/{downloads,downloads/incomplete,downloads/completed,movies,shows}
  "${settings[2]}" "${settings[3]}")
mkdir -p -- "${managed_dirs[@]}"
for directory in "${managed_dirs[@]}"; do
  if [[ "$(stat -c '%u:%g' -- "$directory")" != "$owner" ]]; then
    sudo chown "$owner" -- "$directory"
  fi
  if [[ "$(stat -c '%A' -- "$directory")" != drwx* ]]; then
    sudo chmod u+rwx -- "$directory"
  fi
done
for item in "${settings[@]:4}"; do
  case "$item" in
    'web: '*|'jellyfin: '*) printf '%s\n' "$item" ;;
    *) mkdir -p -- "$item" ;;
  esac
done
printf 'Media root: %s\n' "$media"
df -h -- "$media"

if [[ "$start" == true ]]; then
  "${compose[@]}" build
  if [[ -n "$mount" ]] && ! mountpoint -q -- "$mount"; then
    echo "The media drive was disconnected during the build." >&2
    exit 1
  fi
  "${compose[@]}" run --rm --no-deps --entrypoint sh media-importer /app/check-storage.sh
  "${compose[@]}" up -d --wait --wait-timeout 240
fi
