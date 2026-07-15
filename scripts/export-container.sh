#!/usr/bin/env sh
set -eu

cd "$(dirname "$0")/.."
mkdir -p dist

docker build -t timgiare-shopee:1.1.0 .
docker save timgiare-shopee:1.1.0 | gzip > dist/timgiare-shopee-1.1.0.tar.gz

echo "Da xuat dist/timgiare-shopee-1.1.0.tar.gz"
