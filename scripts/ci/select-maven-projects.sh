#!/usr/bin/env bash
set -euo pipefail

base_sha="${1:-}"
head_sha="${2:-HEAD}"
event_name="${EVENT_NAME:-}"
if [[ -z "$base_sha" || "$base_sha" =~ ^0+$ ]]; then
  base_sha="$(git rev-parse "${head_sha}^" 2>/dev/null || git hash-object -t tree /dev/null)"
fi

if [[ "$event_name" == "workflow_dispatch" ]]; then
  base_sha="$(git rev-parse "${head_sha}^" 2>/dev/null || git hash-object -t tree /dev/null)"
  full=true
  run_tests=true
  run_contracts=true
  build_reference_image=true
  modules_csv=""
  {
    echo "base_sha=$base_sha"
    echo "full=$full"
    echo "modules=$modules_csv"
    echo "run_tests=$run_tests"
    echo "run_contracts=$run_contracts"
    echo "build_reference_image=$build_reference_image"
  } >> "$GITHUB_OUTPUT"
  exit 0
fi

changed_paths="$(git diff --name-only "$base_sha" "$head_sha")"
full=false
run_tests=false
run_contracts=false
build_reference_image=false
declare -a modules=()

while IFS= read -r path; do
  [[ -z "$path" ]] && continue
  case "$path" in
    pom.xml|mvnw|mvnw.cmd|.mvn/*|.github/workflows/*|.github/scripts/*|config/checkstyle/*|scripts/ci/*|deploy/compose/*|contracts/*)
      full=true
      run_tests=true
      run_contracts=true
      ;;
    platform/*)
      # Shared modules can affect any downstream reactor member.
      full=true
      run_tests=true
      run_contracts=true
      ;;
    platform-services/gateway/*)
      modules+=(platform-services/gateway)
      run_tests=true
      run_contracts=true
      ;;
    platform-services/reference-service/*)
      modules+=(platform-services/reference-service)
      run_tests=true
      run_contracts=true
      build_reference_image=true
      ;;
    platform-services/config-server/*)
      modules+=(platform-services/config-server)
      run_tests=true
      run_contracts=true
      ;;
    platform-services/discovery-server/*)
      modules+=(platform-services/discovery-server)
      run_tests=true
      run_contracts=true
      ;;
    docs/*|*.md|.gitignore|.gitattributes)
      ;;
    *)
      # Unknown build-affecting paths default to the whole reactor.
      full=true
      run_tests=true
      run_contracts=true
      ;;
  esac
done <<< "$changed_paths"

if [[ "$full" == true ]]; then
  modules_csv=""
  build_reference_image=true
else
  modules_csv="$(printf '%s\n' "${modules[@]}" | sort -u | paste -sd, -)"
fi

{
  echo "base_sha=$base_sha"
  echo "full=$full"
  echo "modules=$modules_csv"
  echo "run_tests=$run_tests"
  echo "run_contracts=$run_contracts"
  echo "build_reference_image=$build_reference_image"
} >> "$GITHUB_OUTPUT"
