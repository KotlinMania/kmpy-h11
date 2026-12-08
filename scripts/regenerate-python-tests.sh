#!/usr/bin/env bash
set -euo pipefail
root=$(cd -- "$(dirname -- "$0")/.." && pwd)
cli=${PYTHON_KOTLIN_ANTLR:-"$root/../python-kotlin-antlr/build/local-python-proof/python-kotlin-antlr.kexe"}
source_root="$root/tmp/h11-0.16.0/h11"
test_root="$root/tmp/h11-0.16.0/h11/tests"
output_root="$root/src/common/commonTest/kotlin"
provenance_prefix="upstream-python-test: h11 v0.16.0 h11/tests/"
tests=(
    test_receivebuffer.py
)
check=false
while (($#)); do
    case $1 in
        --check) check=true; shift ;;
        *) echo 'Usage: regenerate-python-tests.sh [--check]' >&2; exit 2 ;;
    esac
done
mkdir -p "$root/build"
scratch=$(mktemp -d "$root/build/regenerate-python-tests.XXXXXXXX")
trap 'rm -rf -- "$scratch"' EXIT
"$cli" plan-tests io.github.kotlinmania.h11 "${tests[@]}" > "$scratch/layout"
selected_outputs=()
while IFS=$'\t' read -r input package output; do
    mkdir -p "$scratch/${output%/*}"
    selected_outputs+=("$input"$'\t'"$output")
done < "$scratch/layout"
(("${#selected_outputs[@]}" > 0))
"$cli" translate-tests \
    --package-prefix io.github.kotlinmania.h11 \
    --source-root "$source_root" \
    --test-root "$test_root" \
    --output-root "$scratch" \
    --provenance-prefix "$provenance_prefix" \
    "${tests[@]}"
for entry in "${selected_outputs[@]}"; do
    input=${entry%%$'\t'*}
    output=${entry#*$'\t'}
    dest="$output_root/$output"
    provenance="// $provenance_prefix$input"
    if [[ -e $dest || -L $dest ]]; then
        if [[ ! -f $dest || -L $dest ]] || [[ $(head -n 1 -- "$dest") != "$provenance" ]]; then
            echo "Refusing to replace a file without matching provenance: $dest" >&2
            exit 2
        fi
    fi
    if $check; then
        cmp "$scratch/$output" "$dest"
    else
        mkdir -p "$output_root/${output%/*}"
        mv -f -- "$scratch/$output" "$dest"
    fi
done
