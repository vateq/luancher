@echo off
rem Builds the mod and the launcher, then replaces Luancher.exe in this folder with the new build and starts it.
rem   update-exe.bat            build + replace + start
rem   update-exe.bat nobuild    only replace + start (uses the last build in launcher-app\dist)
rem   update-exe.bat nostart    build + replace, do not start
setlocal
cd /d "%~dp0"
set "ROOT=%CD%"
set "NEW=%ROOT%\launcher-app\dist\Luancher.exe"
set "OLD=%ROOT%\Luancher.exe"
set "BUILD=1"
set "START=1"
if /i "%~1"=="nobuild" set "BUILD=0"
if /i "%~2"=="nobuild" set "BUILD=0"
if /i "%~1"=="nostart" set "START=0"
if /i "%~2"=="nostart" set "START=0"

if "%BUILD%"=="0" goto replace

echo [1/3] Building the mod...
cd /d "%ROOT%\lua-mod"
call "%ROOT%\tools\gradle-9.9.0\bin\gradle.bat" build -q
if errorlevel 1 goto buildfailed
set "MODVER="
for /f "tokens=2 delims==" %%v in ('findstr /b "mod_version=" gradle.properties') do set "MODVER=%%v"
if not defined MODVER goto buildfailed
copy /y "build\libs\luancher-lua-%MODVER%.jar" "%ROOT%\launcher-app\resources\mods\" >nul
if errorlevel 1 goto buildfailed

echo [2/3] Building the launcher (takes a minute)...
cd /d "%ROOT%\launcher-app"
call npm run dist
if errorlevel 1 goto buildfailed
cd /d "%ROOT%"

:replace
echo [3/3] Replacing Luancher.exe...
if not exist "%NEW%" goto nobuildfile

rem Close the running launcher (all its processes), forcefully if it does not close by itself.
tasklist /fi "imagename eq Luancher.exe" 2>nul | find /i "Luancher.exe" >nul
if errorlevel 1 goto copyexe
echo Closing Luancher...
taskkill /im Luancher.exe /t >nul 2>&1
ping -n 4 127.0.0.1 >nul
taskkill /im Luancher.exe /t /f >nul 2>&1
ping -n 3 127.0.0.1 >nul

:copyexe
if exist "%OLD%" copy /y "%OLD%" "%ROOT%\Luancher.old.exe" >nul 2>&1
set /a tries=0
:copyloop
copy /y "%NEW%" "%OLD%" >nul 2>&1
if not errorlevel 1 goto copied
set /a tries+=1
if %tries% geq 15 goto copyfailed
ping -n 2 127.0.0.1 >nul
goto copyloop

:copied
echo Done: Luancher.exe is the new build (the previous one is Luancher.old.exe).
if "%START%"=="0" goto end
start "" "%OLD%"
goto end

:buildfailed
cd /d "%ROOT%"
echo.
echo BUILD FAILED, see the messages above. Luancher.exe was not changed.
pause
exit /b 1

:nobuildfile
echo No build found: %NEW%
pause
exit /b 1

:copyfailed
echo Could not replace Luancher.exe, the file is still in use. Close Luancher and run this again.
pause
exit /b 1

:end
ping -n 3 127.0.0.1 >nul
exit /b 0
