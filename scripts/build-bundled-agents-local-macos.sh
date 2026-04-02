#!/usr/bin/env bash
set -euo pipefail

CLAUDE_VERSION="${CLAUDE_VERSION:-0.24.2}"
CODEX_VERSION="${CODEX_VERSION:-0.10.0}"
WORK_ROOT="${WORK_ROOT:-.work}"
OUTPUT_ROOT="${OUTPUT_ROOT:-build-out}"
BUNDLED_AGENTS_DIR="${BUNDLED_AGENTS_DIR:-bundled-agents}"
ARCH_OVERRIDE="${ARCH_OVERRIDE:-}"
PRINT_ONLY=0

while [[ $# -gt 0 ]]; do
  case "$1" in
    --claude-version)
      CLAUDE_VERSION="$2"
      shift 2
      ;;
    --codex-version)
      CODEX_VERSION="$2"
      shift 2
      ;;
    --arch)
      ARCH_OVERRIDE="$2"
      shift 2
      ;;
    --print-only)
      PRINT_ONLY=1
      shift
      ;;
    *)
      echo "Unknown argument: $1" >&2
      exit 1
      ;;
  esac
done

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
WORK_ROOT="$(cd "$REPO_ROOT" && mkdir -p "$WORK_ROOT" && cd "$WORK_ROOT" && pwd)"
OUTPUT_ROOT="$(cd "$REPO_ROOT" && mkdir -p "$OUTPUT_ROOT" && cd "$OUTPUT_ROOT" && pwd)"
BUNDLED_AGENTS_DIR="$(cd "$REPO_ROOT" && mkdir -p "$BUNDLED_AGENTS_DIR" && cd "$BUNDLED_AGENTS_DIR" && pwd)"
METADATA_DIR="$OUTPUT_ROOT/metadata"
PACKAGE_SCRIPT="$REPO_ROOT/scripts/package-bundled-agent.ps1"
MANIFEST_SCRIPT="$REPO_ROOT/scripts/write-bundled-manifest.ps1"

mkdir -p "$METADATA_DIR"

require_cmd() {
  if ! command -v "$1" >/dev/null 2>&1; then
    echo "Required command not found: $1. $2" >&2
    exit 1
  fi
}

detect_arch() {
  if [[ -n "$ARCH_OVERRIDE" ]]; then
    echo "$ARCH_OVERRIDE"
    return
  fi

  local raw
  raw="$(uname -m)"
  case "$raw" in
    x86_64)
      echo "x64"
      ;;
    arm64|aarch64)
      echo "aarch64"
      ;;
    *)
      echo "Unsupported macOS architecture: $raw" >&2
      exit 1
      ;;
  esac
}

pkg_target_for_arch() {
  case "$1" in
    x64)
      echo "node22-macos-x64"
      ;;
    aarch64)
      echo "node22-macos-arm64"
      ;;
    *)
      echo "Unsupported packaging arch: $1" >&2
      exit 1
      ;;
  esac
}

print_next_steps() {
  local arch="$1"
  echo
  echo "macOS $arch artifacts are ready."
  echo "Metadata files:"
  echo "  $METADATA_DIR/claude-macos-$arch.json"
  echo "  $METADATA_DIR/codex-macos-$arch.json"
  echo
  echo "If you also build the other macOS arch and Windows on one machine, regenerate the manifest with:"
  echo "  pwsh \"$MANIFEST_SCRIPT\" -MetadataDir \"$METADATA_DIR\" -ManifestPath \"$BUNDLED_AGENTS_DIR/manifest.json\""
  echo
  echo "Then build the production plugin from repo root:"
  echo "  ./gradlew buildPlugin -PproductionBuild=true"
}

ARCH="$(detect_arch)"
PKG_TARGET="$(pkg_target_for_arch "$ARCH")"

if [[ "$PRINT_ONLY" -eq 1 ]]; then
  print_next_steps "$ARCH"
  exit 0
fi

require_cmd git "Install Git."
require_cmd node "Install Node.js 22+."
require_cmd npm "Install npm."
require_cmd cargo "Install Rust toolchain."
require_cmd pwsh "Install PowerShell 7 for packaging and manifest generation."

CLAUDE_REPO="$WORK_ROOT/claude-agent-acp-macos-$ARCH"
CODEX_REPO="$WORK_ROOT/codex-acp-macos-$ARCH"
CLAUDE_TAG="v$CLAUDE_VERSION"
CODEX_TAG="v$CODEX_VERSION"
CLAUDE_BINARY="$OUTPUT_ROOT/claude-acp"
CODEX_BINARY="$OUTPUT_ROOT/codex-acp"

if [[ ! -d "$CLAUDE_REPO" ]]; then
  echo "==> Cloning Claude ACP $CLAUDE_TAG"
  git clone --depth 1 --branch "$CLAUDE_TAG" https://github.com/agentclientprotocol/claude-agent-acp.git "$CLAUDE_REPO"
fi

if [[ ! -d "$CODEX_REPO" ]]; then
  echo "==> Cloning Codex ACP $CODEX_TAG"
  git clone --depth 1 --branch "$CODEX_TAG" https://github.com/zed-industries/codex-acp.git "$CODEX_REPO"
fi

echo "==> Building Claude ACP standalone binary for macOS $ARCH"
(
  cd "$CLAUDE_REPO"
  npm ci
  npm run build
  npm install --no-save @yao-pkg/pkg
  ./node_modules/.bin/pkg package.json --targets "$PKG_TARGET" --output "$CLAUDE_BINARY"
)

echo "==> Building Codex ACP standalone binary for macOS $ARCH"
(
  cd "$CODEX_REPO"
  cargo build --release --locked
  cp target/release/codex-acp "$CODEX_BINARY"
)

echo "==> Packaging Claude ACP macOS archive"
pwsh "$PACKAGE_SCRIPT" \
  -AgentId "claude-acp" \
  -Version "$CLAUDE_VERSION" \
  -Os "macos" \
  -Arch "$ARCH" \
  -SourceBinary "$CLAUDE_BINARY" \
  -OutputDir "$BUNDLED_AGENTS_DIR" > "$METADATA_DIR/claude-macos-$ARCH.json"

echo "==> Packaging Codex ACP macOS archive"
pwsh "$PACKAGE_SCRIPT" \
  -AgentId "codex-acp" \
  -Version "$CODEX_VERSION" \
  -Os "macos" \
  -Arch "$ARCH" \
  -SourceBinary "$CODEX_BINARY" \
  -OutputDir "$BUNDLED_AGENTS_DIR" > "$METADATA_DIR/codex-macos-$ARCH.json"

print_next_steps "$ARCH"
