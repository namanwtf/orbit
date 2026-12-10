#!/usr/bin/env bash
# Writes a region's binary search index (packages/search-core/FORMAT.md) from its
# search file, with the app's own search code (search-core), so the phone opens
# the index in place instead of parsing the file and building it:
#
#   build-search-binary.sh <region>-search.json[.gz] <region>-search-v2.bin
#
# The writer (search-core's PackIndex, one jar with the Kotlin standard library)
# is built with search-core's Gradle wrapper when missing or older than its
# sources. Needs Java 17+ (also needed for Planetiler). SEARCH_BINARY_HEAP sets
# the JVM heap (default 4g; Amsterdam's 57 MB file needs about 300 MB).
set -euo pipefail

[[ $# == 2 ]] || { echo "usage: $0 <search.json[.gz]> <out-search-v2.bin>" >&2; exit 2; }
here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
core="$(cd "$here/../../packages/search-core" && pwd)"
jar="$core/build/libs/pack-index.jar"

if [[ ! -s "$jar" ]] || [[ -n "$(find "$core/src/main" "$core/build.gradle.kts" -newer "$jar" -print -quit)" ]]; then
  echo "build-search-binary: building $(basename "$jar")" >&2
  (cd "$core" && ./gradlew -q --no-daemon packIndexJar)
fi
exec java -Xmx"${SEARCH_BINARY_HEAP:-4g}" -jar "$jar" "$1" "$2"
