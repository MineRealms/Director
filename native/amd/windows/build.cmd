@echo off
setlocal
if not defined JAVA_HOME exit /b 1
for /f "usebackq tokens=*" %%a in (`"%ProgramFiles(x86)%\Microsoft Visual Studio\Installer\vswhere.exe" -latest -products * -requires Microsoft.VisualStudio.Component.VC.Tools.x86.x64 -property installationPath`) do set "VS=%%a"
if not defined VS exit /b 2
call "%VS%\VC\Auxiliary\Build\vcvars64.bat" >nul || exit /b 3
cd /d "%~dp0"
set "OUT=..\..\..\common\src\main\resources\director\native\windows-x86_64"
set "OBJ=..\..\..\build\native"
if not exist "%OUT%" mkdir "%OUT%"
if not exist "%OBJ%" mkdir "%OBJ%"
cl /nologo /std:c++17 /EHsc /O2 /MT /LD /W4 /external:anglebrackets /external:W0 ^
    /I"%JAVA_HOME%\include" /I"%JAVA_HOME%\include\win32" /I"..\sdk\amf\public\include" ^
    amf.cpp /Fo"%OBJ%\director_amf.obj" /link d3d11.lib dxgi.lib opengl32.lib ole32.lib ^
    /OUT:"%OUT%\director_amf.dll" /IMPLIB:"%OBJ%\director_amf.lib" /Brepro
