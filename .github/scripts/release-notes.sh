#!/usr/bin/env bash
set -euo pipefail

version="${1:?usage: release-notes.sh <version>}"

awk -v heading="## [$version]" '
    index($0, "## [") == 1 { printing = index($0, heading) == 1; next }
    /^\[[^]]+\]: / { printing = 0 }
    printing { lines[++count] = $0; if (NF) { last = count; if (!first) first = count } }
    END {
        if (!first) exit 1
        for (i = first; i <= last; i++) print lines[i]
    }
' CHANGELOG.md || { echo "CHANGELOG.md has no section for $version" >&2; exit 1; }
