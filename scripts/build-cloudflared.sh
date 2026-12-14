#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
CF_TAG="${CLOUDFLARED_VERSION:-2026.12.0}"
SRC_DIR="${CLOUDFLARED_SRC_DIR:-/tmp/cloudflared-android-src}"
JNILIBS_DIR="${ROOT_DIR}/app/src/main/jniLibs"
OVERLAY_FILE="${ROOT_DIR}/cloudflared-android/overlay/android_compat.go"

# Default ABIs cover modern Android phones, 32-bit ARM devices, and x86_64 emulators.
TARGET_ABIS="${CLOUDFLARED_ABIS:-arm64-v8a armeabi-v7a x86_64}"

echo "Preparing cloudflared (${CF_TAG}) for ABIs: ${TARGET_ABIS}"

if [[ ! -d "${SRC_DIR}/.git" ]]; then
  rm -rf "${SRC_DIR}"
  if ! git clone --depth 1 --branch "${CF_TAG}" https://github.com/cloudflare/cloudflared.git "${SRC_DIR}" 2>/dev/null; then
    echo "Tag ${CF_TAG} not found; cloning default branch of cloudflare/cloudflared..."
    git clone --depth 1 https://github.com/cloudflare/cloudflared.git "${SRC_DIR}"
  fi
fi

cp "${OVERLAY_FILE}" "${SRC_DIR}/cmd/cloudflared/android_compat.go"
trap 'rm -f "${SRC_DIR}/cmd/cloudflared/android_compat.go"' EXIT

BUILD_TIME="$(date -u '+%Y-%m-%d-%H:%M UTC')"
VERSION_VAL="$(git -C "${SRC_DIR}" describe --tags --always 2>/dev/null || echo "${CF_TAG}")"
LDFLAGS="-s -w -X main.Version=${VERSION_VAL}-android -X \"main.BuildTime=${BUILD_TIME}\""

build_abi() {
  local abi="$1"
  local goarch=""
  local goarm=""

  case "${abi}" in
    arm64-v8a)
      goarch="arm64"
      ;;
    armeabi-v7a)
      goarch="arm"
      goarm="7"
      ;;
    x86_64)
      goarch="amd64"
      ;;
    *)
      echo "Unsupported ABI: ${abi}" >&2
      exit 1
      ;;
  esac

  local out_dir="${JNILIBS_DIR}/${abi}"
  mkdir -p "${out_dir}"
  local out_file="${out_dir}/libcloudflared.so"

  echo "Building ${abi} (GOARCH=${goarch}${goarm:+ GOARM=${goarm}})..."
  (
    cd "${SRC_DIR}"
    export CGO_ENABLED=0 GOOS=linux GOARCH="${goarch}"
    if [[ -n "${goarm}" ]]; then
      export GOARM="${goarm}"
    fi
    go build -trimpath -ldflags="${LDFLAGS}" -o "${out_file}" ./cmd/cloudflared
  )
  chmod 755 "${out_file}"
  ls -lh "${out_file}"
}

for abi in ${TARGET_ABIS}; do
  build_abi "${abi}"
done

echo "Done. Built binaries placed in ${JNILIBS_DIR}"
