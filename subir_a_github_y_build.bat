@echo off
setlocal enabledelayedexpansion

:: ============================================================================
::  NEOMessage - Build + Subida Automática a GitHub
:: ============================================================================
title NEOMessage - Compilar y Subir a GitHub v3.57
color 0B

cd /d "%~dp0"
echo [INFO] Carpeta del proyecto: %cd%
echo.

:: ============================================================================
:: PASO 1: Verificar que estamos en el directorio correcto
:: ============================================================================
if not exist "app\build.gradle" (
    echo [ERROR] No se encuentra app/build.gradle
    echo        Ejecuta este archivo desde: C:\Users\JOSUE\AndroidStudioProjects\NeoMessage
    pause
    exit /b 1
)

echo [✓] Directorio correcto detectado.
echo.

:: ============================================================================
:: PASO 2: Verificar estado de Git
:: ============================================================================
echo [INFO] Verificando estado de Git...
git status --short
echo.

:: ============================================================================
:: PASO 3: Compilar APK
:: ============================================================================
echo [1/4] Compilando APK v3.57...
call gradlew.bat assembleDebug
if %errorlevel% neq 0 (
    echo [ERROR] Falló la compilación del APK.
    pause
    exit /b 1
)
echo [✓] APK compilado exitosamente.
echo.

:: ============================================================================
:: PASO 4: Agregar cambios a Git
:: ============================================================================
echo [2/4] Agregando archivos a Git...
git add app\src\main\java\com\josuedev\neomessage\MainActivity.kt
git add app\src\main\java\com\josuedev\neomessage\NeoForegroundService.kt
git add app\build.gradle
if exist "build_apk_neomessage.bat" git add build_apk_neomessage.bat
if exist "subir_a_github_y_build.bat" git add subir_a_github_y_build.bat
echo [✓] Archivos agregados.
echo.

:: ============================================================================
:: PASO 5: Hacer commit
:: ============================================================================
echo [3/4] Haciendo commit...
git commit -m "Fix: persistencia de mensajes en SQLite LOCAL antes de limpiar Firebase inbox - v3.57"
if %errorlevel% neq 0 (
    echo [ADVERTENCIA] No hay cambios para commit o falló el commit.
    echo        Continuando con el push...
)
echo [✓] Commit listo.
echo.

:: ============================================================================
:: PASO 6: Subir a GitHub (PUSH)
:: ============================================================================
echo [4/4] Subiendo cambios a GitHub...
git push origin main

if %errorlevel% equ 0 (
    echo [✓] ¡Cambios subidos a GitHub correctamente!
) else (
    echo [ERROR] Falló el push a GitHub.
    echo        Posibles causas:
    echo        1. No tienes credenciales de GitHub configuradas en tu PC.
    echo        2. No tienes conexión a internet.
    echo        3. La rama no se llama "main" (puede ser "master").
    echo.
    echo        Intenta ejecutar manualmente: git push origin main
    pause
    exit /b 1
)
echo.

:: ============================================================================
:: PASO 5: Copiar APK al Escritorio
:: ============================================================================
echo Copiando APK al Escritorio...
copy /y "app\build\outputs\apk\debug\app-debug.apk" "%USERPROFILE%\Desktop\NEOMessage-v3.57-fixed.apk" >nul

echo.
echo ======================================================
echo      ✅ TODO LISTO
echo ======================================================
echo  [✓] Código modificado y subido a GitHub.
echo  [✓] APK compilado y copiado al Escritorio.
echo  [✓] Tu celular ya debería aceptar la instalación v3.57.
echo ======================================================
echo.
pause