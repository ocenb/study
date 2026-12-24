#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
APM_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"

if [[ -n "${JAVA_HOME:-}" && -x "$JAVA_HOME/bin/javac" ]]; then
  JAVAC="$JAVA_HOME/bin/javac"
  JAVA="$JAVA_HOME/bin/java"
elif [[ -x "$APM_DIR/target/jmeter-tools/jdk/bin/javac" ]]; then
  JAVAC="$APM_DIR/target/jmeter-tools/jdk/bin/javac"
  JAVA="$APM_DIR/target/jmeter-tools/jdk/bin/java"
else
  JAVAC="javac"
  JAVA="java"
fi

BUILD_DIR="$APM_DIR/target/file-io-classes"
WORK_DIR="$APM_DIR/target/file-io-work"
EVIDENCE_DIR="$SCRIPT_DIR/evidence"

rm -rf "$BUILD_DIR" "$WORK_DIR"
mkdir -p "$BUILD_DIR" "$WORK_DIR" "$EVIDENCE_DIR"

"$JAVAC" -d "$BUILD_DIR" \
  "$SCRIPT_DIR/CurrencyQuote.java" \
  "$SCRIPT_DIR/FileIoStorage.java" \
  "$SCRIPT_DIR/RandomAccessFileStorage.java" \
  "$SCRIPT_DIR/FileChannelStorage.java" \
  "$SCRIPT_DIR/MappedFileStorage.java" \
  "$SCRIPT_DIR/FileIoBenchmark.java"

"$JAVA" -version 2> "$EVIDENCE_DIR/java-version.txt"

"$JAVA" -Xms128m -Xmx256m -cp "$BUILD_DIR" FileIoBenchmark \
  --mode verify \
  --dir "$WORK_DIR" \
  --evidence "$EVIDENCE_DIR"

BENCH_JSONL="$EVIDENCE_DIR/benchmark-results.jsonl"
: > "$BENCH_JSONL"

for count in 10000 50000 100000; do
  for method in raf channel mmap; do
    echo "Running bench: method=$method count=$count ..."
    "$JAVA" -Xms128m -Xmx256m -cp "$BUILD_DIR" FileIoBenchmark \
      --mode bench \
      --method "$method" \
      --count "$count" \
      --warmup 3 \
      --runs 7 \
      --dir "$WORK_DIR" | tee -a "$BENCH_JSONL"
  done
done

RAM_JSONL="$EVIDENCE_DIR/ram-probe.jsonl"
: > "$RAM_JSONL"
for method in raf channel mmap; do
  echo "Running 64 MiB RAM probe: method=$method ..."
  "$JAVA" -Xms128m -Xmx256m -cp "$BUILD_DIR" FileIoBenchmark \
    --mode ram-probe \
    --method "$method" \
    --count 1000000 \
    --dir "$WORK_DIR" | tee -a "$RAM_JSONL"
done

echo "Done. Evidence saved to $EVIDENCE_DIR"
