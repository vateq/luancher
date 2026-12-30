# No game, Electron, network or real user files are used.
$ErrorActionPreference = 'Stop'
Push-Location -LiteralPath (Resolve-Path "$PSScriptRoot/..")
try {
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
    if ($jars.Count -ne 3 -or !$loader) { throw 'Required Lua 5.1 jars missing from Gradle cache' }
    $cp = @($jars.FullName) + @($loader.FullName) -join [IO.Path]::PathSeparator
    $cases = @(node tools/tests/lua/doc-cases.cjs)
    if ($LASTEXITCODE -or !$cases.Count) { throw 'Unable to load examples' }
    $temp = (New-Item -ItemType Directory -Force -Path 'tools/tests/lua/.runtime-docs').FullName
    $cases | java -Xmx64m "-Djava.io.tmpdir=$temp" "-Duser.home=$temp" "-Djava.awt.headless=true" --enable-native-access=ALL-UNNAMED -cp $cp tools/tests/lua/Docs.java $cases.Count
    if ($LASTEXITCODE) { throw 'Lua documentation tests failed' }
} finally {
    Pop-Location
}
