#!/bin/sh
# Runs a command in the build container, with this repository as /work:
#   docker/run.sh ./gradlew :app:assembleFdroidDebug
# MEMORY and CPUS change the limits, for example MEMORY=4g CPUS=0-3 docker/run.sh ...
# CPUS is a list of cores: the C++ build starts as many compilers as it sees cores, plus one or two.
set -eu
root=$(cd "$(dirname "$0")/.." && pwd)
image=asrinput-build

if [ "${1:-}" = "--build-image" ]; then
    exec docker build --build-arg UID="$(id -u)" --build-arg GID="$(id -g)" -t "$image" "$root/docker"
fi

tty=""
[ -t 0 ] && [ -t 1 ] && tty="-t"
memory=${MEMORY:-3g}
# If memory runs out, the kernel ends the build and not the other programs of this computer.
exec docker run --rm -i $tty --init \
    --memory "$memory" --memory-swap "$memory" --cpuset-cpus "${CPUS:-0,1}" --oom-score-adj 1000 \
    -v "$root:/work" \
    -v asrinput-gradle:/home/builder/.gradle \
    -v asrinput-cargo:/opt/rust/cargo/registry \
    -e CMAKE_BUILD_PARALLEL_LEVEL="${JOBS:-1}" \
    -e CARGO_BUILD_JOBS="${JOBS:-1}" \
    -e GRADLE_OPTS="-Dorg.gradle.daemon=false -Dorg.gradle.workers.max=${JOBS:-1} -Dorg.gradle.jvmargs=-Xmx${HEAP:-1280m} -Dkotlin.compiler.execution.strategy=in-process" \
    "$image" "$@"
