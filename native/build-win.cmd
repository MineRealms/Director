@echo off
setlocal
if not defined JAVA_HOME exit /b 1
for /f "usebackq tokens=*" %%a in (`"%ProgramFiles(x86)%\Microsoft Visual Studio\Installer\vswhere.exe" -latest -products * -requires Microsoft.VisualStudio.Component.VC.Tools.x86.x64 -property installationPath`) do set "VS=%%a"
if not defined VS exit /b 2
call "%VS%\VC\Auxiliary\Build\vcvars64.bat" >nul || exit /b 3
cd /d "%~dp0"
set "OUT=..\common\src\main\resources\director\native\windows-x86_64"
if not exist "%OUT%" mkdir "%OUT%"
if not exist ..\build\native mkdir ..\build\native
cl /nologo /std:c++17 /EHsc /O2 /MT /LD /I"%JAVA_HOME%\include" /I"%JAVA_HOME%\include\win32" encode.cpp /Fo..\build\native\encode.obj /link /OUT:"%OUT%\director_nv.dll" /IMPLIB:..\build\native\encode.lib /Brepro
