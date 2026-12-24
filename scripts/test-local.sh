#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

: "${HYTALE_SERVER_JAR:?Informe o caminho do HytaleServer.jar}"
export HYTALE_SERVER_JAR="$(realpath "$HYTALE_SERVER_JAR")"
assets="$(realpath "${HYTALE_ASSETS:-$(dirname "$HYTALE_SERVER_JAR")/../Assets.zip}")"
port="${NOMADE_TEST_PORT:-5579}"
./gradlew jar
version="$(awk -F '"' '$2 == "Version" { print $4; exit }' src/main/resources/manifest.json)"
jar_file="nomade-$version.jar"
test_dir="$(mktemp -d /tmp/nomade-test.XXXXXX)"
printf 'Arquivos do teste em %s\n' "$test_dir"
mkdir -p "$test_dir/mods" "$test_dir/classes"
cp "build/libs/$jar_file" "$test_dir/mods/"
sed '/registry.registerSystem(new Clock());/a\        getEventRegistry().register(com.hypixel.hytale.server.core.universe.world.events.AllWorldsLoadedEvent.class, event -> LocalSmoke.run(this));' \
    src/main/java/dev/nomade/NomadePlugin.java > "$test_dir/NomadePlugin.java"
javac -encoding UTF-8 -cp "$HYTALE_SERVER_JAR:build/libs/$jar_file" -d "$test_dir/classes" \
    "$test_dir/NomadePlugin.java" scripts/LocalSmoke.java
jar uf "$test_dir/mods/$jar_file" -C "$test_dir/classes" .
cd "$test_dir"
# Keep stdin open until the checks finish and then ask this server to stop gracefully.
mkfifo console
exec 3<>console
java -Xmx4g -jar "$HYTALE_SERVER_JAR" --assets "$assets" --universe "$test_dir/universe" \
    --bind "127.0.0.1:$port" --auth-mode offline --disable-sentry <&3 > server.log 2>&1 &
server=$!
cleanup() {
    if kill -0 "$server" 2>/dev/null; then
        printf 'stop\n' >&3
        for ((i = 0; i < 15; i++)); do
            kill -0 "$server" 2>/dev/null || break
            sleep 1
        done
        kill -TERM "$server" 2>/dev/null || true
        wait "$server" 2>/dev/null || true
    fi
}
trap cleanup EXIT
for ((i = 0; i < 90; i++)); do
    if [[ -f success ]]; then
        cat success
        exit 0
    fi
    if [[ -f failure ]] || ! kill -0 "$server" 2>/dev/null; then
        cat failure 2>/dev/null || true
        tail -70 server.log >&2
        exit 1
    fi
    sleep 1
done
tail -70 server.log >&2
exit 1
