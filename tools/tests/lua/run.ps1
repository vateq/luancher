# No game, Electron, network or real user files are used.
$ErrorActionPreference = 'Stop'
Push-Location -LiteralPath (Resolve-Path "$PSScriptRoot/../../..")
try {
    $classes = 'lua-mod/build/classes/java/main'
    if (Test-Path '..\build.ps1') {
        powershell -NoProfile -ExecutionPolicy Bypass -File ..\build.ps1 -I ..\tools\tests\lua\reads.gradle frameServiceChecks
        if ($LASTEXITCODE) { throw 'Coordinated client read checks failed' }
    } else {
        Write-Warning 'No coordinated build script available. Skipping native read checks and using existing classes.'
    }
    $gradle = if ($env:GRADLE_USER_HOME) { $env:GRADLE_USER_HOME } else { "$HOME/.gradle" }
    $cache = Join-Path $gradle 'caches/modules-2/files-2.1'
    $version = ((Get-Content 'lua-mod/gradle.properties' | Select-String '^luajava_version=').Line -split '=')[1]
    $jars = foreach ($module in 'luajava', 'lua51', 'lua51-platform') {
        $suffix = if ($module -eq 'lua51-platform') { '-natives-desktop' } else { '' }
        Get-ChildItem "$cache/party.iroiro.luajava/$module/$version/*/$module-$version$suffix.jar"
    }
    $loader = Get-ChildItem "$cache/com.badlogicgames.gdx/gdx-jnigen-loader/*/*/gdx-jnigen-loader-*.jar" |
        Where-Object { $_.Name -match '^gdx-jnigen-loader-[\d.]+\.jar$' } |
        Sort-Object -Property Name -Descending | Select-Object -First 1
    if ($jars.Count -ne 3 -or !$loader -or !(Test-Path "$classes/dev/luancher/mod/PyTranspiler.class")) {
        throw 'Run the coordinated compileJava task first to populate the Gradle cache and build PyTranspiler.'
    }
    $cp = @($jars.FullName) + @($loader.FullName, $classes) -join [IO.Path]::PathSeparator
    $temp = (New-Item -ItemType Directory -Force -Path 'lua-mod/build/tmp/lua-offline').FullName
    $javascript = @(Get-ChildItem 'launcher-app/ui/translate' -File -Include '*.js','*.cjs' -Recurse) + @(Get-Item 'tools/tests/lua/convert.cjs','tools/tests/lua/generate.cjs')
    foreach ($file in $javascript) {
        node --check $file.FullName
        if ($LASTEXITCODE) { throw "Syntax error in $($file.Name)" }
    }
    node launcher-app/ui/translate/roundtrip.test.cjs
    if ($LASTEXITCODE) { throw 'Editor round-trip tests failed' }
    node tools/tests/lua/convert.cjs
    if ($LASTEXITCODE) { throw 'Editor translation failed' }
    java -Xmx64m "-Djava.io.tmpdir=$temp" "-Duser.home=$temp" "-Djava.awt.headless=true" --enable-native-access=ALL-UNNAMED -cp $cp tools/tests/lua/Offline.java
    if ($LASTEXITCODE) { throw 'Offline Lua tests failed' }
    java -Xmx64m "-Djava.io.tmpdir=$temp" "-Duser.home=$temp" "-Djava.awt.headless=true" --enable-native-access=ALL-UNNAMED -cp $cp tools/tests/lua/Translations.java
    if ($LASTEXITCODE) { throw 'Translation behavior changed' }
    node tools/tests/lua/generate.cjs
    if ($LASTEXITCODE) { throw 'Seeded program generation failed' }
    java -Xmx64m "-Djava.io.tmpdir=$temp" "-Duser.home=$temp" "-Djava.awt.headless=true" --enable-native-access=ALL-UNNAMED -cp $cp tools/tests/lua/Generated.java
    if ($LASTEXITCODE) { throw 'Seeded translation comparison failed' }
    python -B -X utf8 tools/tests/lua/docs.py
    if ($LASTEXITCODE) { throw 'Offline documentation checks failed' }
} finally {
    Pop-Location
}
