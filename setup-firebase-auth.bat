@echo off
REM Firebase Authentication Setup Script
REM This script sets up Firebase CLI authentication using a service account

echo ========================================
echo Firebase Authentication Setup
echo ========================================
echo.

REM Clear everything
echo [1/4] Clearing existing authentication...
firebase logout
set FIREBASE_TOKEN=
set GOOGLE_APPLICATION_CREDENTIALS=
echo Done.
echo.

REM Instructions
echo [2/4] Service Account Setup
echo.
echo To use a service account:
echo 1. Go to Firebase Console -^> Project Settings -^> Service Accounts
echo 2. Click "Generate new private key"
echo 3. Save the JSON file (e.g., to this folder)
echo 4. Update the path below with your service account JSON file path
echo.
echo Example:
echo   set GOOGLE_APPLICATION_CREDENTIALS=C:\path\to\your-service-account-key.json
echo.

REM Set up service account
echo [3/4] Setting service account path...
REM Using the service account file in the MCHLQR folder
set GOOGLE_APPLICATION_CREDENTIALS=%~dp0the-receipt-photobooth-firebase-adminsdk-fbsvc-d97f7baaf8.json

REM Check if file exists
if not exist "%GOOGLE_APPLICATION_CREDENTIALS%" (
    echo.
    echo ERROR: Service account file not found!
    echo Please update the path in this script (setup-firebase-auth.bat)
    echo Current path: %GOOGLE_APPLICATION_CREDENTIALS%
    echo.
    pause
    exit /b 1
)

echo Service account file found: %GOOGLE_APPLICATION_CREDENTIALS%
echo.

REM Verify authentication
echo [4/4] Verifying authentication...
firebase projects:list
if %ERRORLEVEL% EQU 0 (
    echo.
    echo ========================================
    echo SUCCESS! Firebase authentication is set up.
    echo ========================================
    echo.
    echo You can now run:
    echo   firebase init functions
    echo   firebase deploy --only functions
    echo.
) else (
    echo.
    echo ========================================
    echo ERROR: Authentication failed
    echo ========================================
    echo.
    echo Please check:
    echo 1. Service account file path is correct
    echo 2. Service account has proper permissions
    echo 3. You're using the correct Firebase project
    echo.
)

pause

