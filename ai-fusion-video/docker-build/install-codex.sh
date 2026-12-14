#!/bin/sh
# 源码构建与预打包 JAR 镜像使用同一组官方发布包及校验值。
set -eu

version=0.177.4
arch="$(uname -m)"
case "$arch" in
  x86_64)
    sha256=ce7f935d57c42f85e579062da33705e99bd1f88dd174d2abd866db077e63d22c
    ;;
  aarch64)
    sha256=191243322a421a9d6004051abae7258438566b726ac748d91a10c6aaf01bfeff
    ;;
  *)
    echo "Unsupported Codex architecture: $arch" >&2
    exit 1
    ;;
esac

binary="codex-$arch-unknown-linux-musl"
install -d -m 0700 "$CODEX_HOME"
work="$(mktemp -d "$CODEX_HOME/install.XXXXXX")"
trap 'rm -rf "$work"' EXIT
cd "$work"
curl --fail --silent --show-error --location --retry 3 --connect-timeout 20 --max-time 1800 \
  "https://github.com/openai/codex/releases/download/rust-v$version/$binary.tar.gz" -o codex.tar.gz
echo "$sha256  codex.tar.gz" | sha256sum -c -
tar -xzf codex.tar.gz "$binary"
install -m 0755 "$binary" /usr/local/bin/codex
test "$(CODEX_HOME="$work" /usr/local/bin/codex --version)" = "codex-cli $version"
