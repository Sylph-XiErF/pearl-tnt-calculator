@echo off
setlocal
rem  Build a portable single-file exe: static CRT + renderer jar / vanilla pack embedded.
rem  Needs Rust (x86_64-pc-windows-gnu) and a windres.exe on PATH (MinGW-w64 bin).
rem  Set PEARL_LITE=1 to build the lite variant (no layout preview, does not probe java).
set "HERE=%~dp0"
set "HERE=%HERE:~0,-1%"
cd /d "%HERE%"
if errorlevel 1 exit /b 1

rem optional local toolchain, if you keep one at tools\mingw64
if exist "%HERE%\tools\mingw64\bin" set "PATH=%HERE%\tools\mingw64\bin;%PATH%"
set "PATH=%USERPROFILE%\.cargo\bin;%PATH%"

if not exist "%HERE%\target\tmp" mkdir "%HERE%\target\tmp"
set "TMP=%HERE%\target\tmp"
set "TEMP=%HERE%\target\tmp"
set "RUSTFLAGS=-C target-feature=+crt-static"

if defined PEARL_LITE (echo   building: lite) else (echo   building: full)
cargo build --release --offline
if errorlevel 1 exit /b 1
echo.
echo   exe: %HERE%\target\release\pearl-tnt-calculator.exe
endlocal
