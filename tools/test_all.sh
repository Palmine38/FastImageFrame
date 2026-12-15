#!/bin/bash
cd "$(dirname "$0")/.."
mkdir -p test-results
versions=("$@")
if [ ${#versions[@]} -eq 0 ]; then
    versions=($(ls versions))
fi
status=0
for name in "${versions[@]}"; do
    dir="versions/$name"
    java_home="$JAVA_HOME"
    if grep -q "^java_version=25" "$dir/gradle.properties" && [ -n "$JAVA25_HOME" ]; then
        java_home="$JAVA25_HOME"
    fi
    extra=()
    jar="$IFC_JARS_DIR/imageframeclient-$name.jar"
    if [ -n "$IFC_JARS_DIR" ] && [ -f "$jar" ]; then
        extra=("-Pimageframeclient_jar=$jar")
    fi
    [ -n "$EXTRA_MODS_DIR" ] && extra+=("-Pextra_mods_dir=$EXTRA_MODS_DIR")
    [ -n "$SHARED_SRC_DIR" ] && extra+=("-Pshared_src_dir=$SHARED_SRC_DIR")
    [ -n "$GRAPHICS_BACKEND" ] && extra+=("-Pgraphics_backend=$GRAPHICS_BACKEND")
    [ -n "$GRADLE_ARGS" ] && extra+=($GRADLE_ARGS)
    echo "== $name ${extra[*]}"
    rm -rf "$dir/build/run/clientGameTest"
    log="test-results/$name.log"
    (cd "$dir" && JAVA_HOME="$java_home" timeout 2700 ./gradlew runClientGameTest --no-daemon "${extra[@]}" > "../../$log" 2>&1) &
    run=$!
    marker="$(cygpath -w "$(pwd)/$dir")\\"
    started=$(date +%s)
    while kill -0 $run 2>/dev/null; do
        sleep 10
        [ -f "$log" ] || continue
        age=$(( $(date +%s) - $(stat -c %Y "$log") ))
        reason=""
        if grep -qE "AssertionError|Minecraft has crashed|Unreported exception thrown|ReportedException" "$log" && [ $age -gt 40 ]; then
            reason="error logged, game still open ${age}s later"
        elif grep -q "===== RESULTS" "$log" && [ $age -gt 60 ]; then
            reason="results logged, game still open ${age}s later"
        elif [ $(( $(date +%s) - started )) -gt 120 ] && [ $age -gt 420 ]; then
            reason="log silent for ${age}s"
        fi
        if [ -n "$reason" ]; then
            echo "   watchdog: $reason, closing this test game only"
            MARKER="$marker" powershell -NoProfile -Command "Get-CimInstance Win32_Process -Filter \"Name='java.exe' or Name='javaw.exe'\" | Where-Object { \$_.CommandLine -match 'fabric.client.gametest' -and \$_.CommandLine.Contains(\$env:MARKER) -and \$_.CommandLine -notmatch 'showcase' } | ForEach-Object { Stop-Process -Id \$_.ProcessId -Force -ErrorAction SilentlyContinue }" > /dev/null 2>&1
            sleep 30
        fi
    done
    if wait $run; then
        echo "   passed"
    elif grep -q "===== RESULTS" "$log" && ! grep -q "AssertionError" "$log"; then
        echo "   passed (game killed while closing the world)"
    else
        echo "   FAILED (see $log)"
        status=1
    fi
    grep -E "\[(FIF|FH)\]" "$log" | sed -E 's/.*\[(FIF|FH)\] /   /'
    mkdir -p "test-results/$name"
    cp "$dir"/build/run/clientGameTest/screenshots/*.png "test-results/$name/" 2>/dev/null
done
exit $status
