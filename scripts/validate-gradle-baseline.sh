#!/usr/bin/env bash
set -euo pipefail

if [[ $# != 2 ]]; then
  printf 'Usage: %s DEC-0001.md gradle-wrapper.properties\n' "$0" >&2
  exit 2
fi

# Read only the operative DEC-0001 tuple. Historical checksums are evidence.
version_and_checksum="$(awk '
  /^[[:blank:]]*Gradle admission target/ {
    count++
    if (NF != 5 || $1 != "Gradle" || $2 != "admission" || $3 != "target:" ||
        $4 !~ /^[0-9]+\.[0-9]+\.[0-9]+$/ || $5 !~ /^[0-9a-f]+$/ ||
        length($5) != 64 || $0 != "Gradle admission target: " $4 " " $5) invalid = 1
    version = $4
    checksum = $5
  }
  END {
    if (count == 0) { print "DEC-0001 Gradle admission target is missing" > "/dev/stderr"; exit 1 }
    if (count > 1) { print "DEC-0001 Gradle admission target is ambiguous" > "/dev/stderr"; exit 1 }
    if (invalid) { print "DEC-0001 Gradle admission target is malformed" > "/dev/stderr"; exit 1 }
    print version, checksum
  }
' "$1")"
read -r version checksum <<< "$version_and_checksum"

# Inspect bytes before awk so a NUL or other control cannot disappear during parsing.
unexpected_bytes="$(LC_ALL=C tr -d '\011\012\015\040-\176' < "$2" | wc -c)"
if (( unexpected_bytes != 0 )); then
  printf 'Wrapper contains bytes outside canonical ASCII properties syntax\n' >&2
  exit 1
fi

# Require the canonical, unambiguous subset of the Java properties syntax
# emitted by this Wrapper. Reject duplicate keys, escapes in keys, and continuations.
awk -v version="$version" -v checksum="$checksum" '
  function reject(message) { print message > "/dev/stderr"; failed = 1; exit 1 }
  BEGIN {
    expected["distributionBase"] = "gradle_home"
    expected["distributionPath"] = "path"
    expected["distributionSha256Sum"] = "checksum"
    expected["distributionUrl"] = "url"
    expected["networkTimeout"] = "duration"
    expected["validateDistributionUrl"] = "validation"
    expected["zipStoreBase"] = "gradle_home"
    expected["zipStorePath"] = "path"
  }
  {
    sub(/\r$/, "")
    if (index($0, "\r")) reject("Wrapper contains a standalone carriage return at line " NR)
  }
  /^[[:blank:]]*([#!].*)?$/ { next }
  {
    if ($0 !~ /^[A-Za-z][A-Za-z0-9]*=[^[:space:][:cntrl:]]+$/) reject("Malformed Wrapper property at line " NR)
    split($0, parts, "=")
    key = parts[1]
    value = substr($0, length(key) + 2)
    if (!(key in expected) || key in properties) reject("Unknown or duplicate Wrapper property at line " NR)
    kind = expected[key]
    if ((kind == "gradle_home" && value !~ /^(GRADLE_USER_HOME|PROJECT)$/) ||
        (kind == "path" && value !~ /^[A-Za-z0-9_.\/-]+$/) ||
        (kind == "duration" && value !~ /^[1-9][0-9]*$/) ||
        (kind == "validation" && value != "true") ||
        (kind == "checksum" && (value !~ /^[0-9a-f]+$/ || length(value) != 64)) ||
        (kind == "url" && value !~ /^https\\:\/\/services\.gradle\.org\/distributions\/gradle-[0-9]+\.[0-9]+\.[0-9]+-bin\.zip$/))
      reject("Malformed or unsupported Wrapper value for " key)
    properties[key] = value
  }
  END {
    if (failed) exit 1
    for (key in expected)
      if (!(key in properties)) reject("Missing Wrapper property: " key)
    url = "https\\://services.gradle.org/distributions/gradle-" version "-bin.zip"
    if (properties["distributionUrl"] != url) reject("Wrapper version differs from the DEC-0001 admission target")
    if (properties["distributionSha256Sum"] != checksum) reject("Wrapper distribution checksum differs from the DEC-0001 admission target")
  }
' "$2"

printf '%s\n' "$version"
