#!/usr/bin/env bash
# Copies the OpenAPI document vintem payments serves (committed in vintem as docs/openapi/payments.json,
# kept equal to the served one by vintem's OpenApiDriftTest) into openapi/upstream/.
#
#   scripts/sync-upstream.sh                          # origin/main of ../vintem
#   scripts/sync-upstream.sh <ref> [vintem-checkout]  # e.g. origin/some-branch, a sha
#
# Reads from a local vintem clone (fetch it first). Then run `npm run check:upstream` and fix
# what it reports.
set -euo pipefail

here="$(cd "$(dirname "$0")/.." && pwd)"
ref=${1:-origin/main}
vintem=${2:-"$here/../vintem"}
dir="$here/openapi/upstream"

trap 'rm -f "$dir/payments.json.tmp"' EXIT

sha=$(git -C "$vintem" rev-parse --verify "$ref^{commit}")
git -C "$vintem" show "$sha:docs/openapi/payments.json" >"$dir/payments.json.tmp"
node -e 'JSON.parse(require("fs").readFileSync(process.argv[1], "utf8"))' "$dir/payments.json.tmp"
mv "$dir/payments.json.tmp" "$dir/payments.json"
echo "heitorschleder/vintem@$sha docs/openapi/payments.json ($ref)" >"$dir/SOURCE"
echo "openapi/upstream/payments.json <- vintem@${sha:0:7} ($ref)"
