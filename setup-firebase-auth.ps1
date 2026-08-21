# Firebase Authentication Setup Script (PowerShell)
# This script sets up Firebase CLI authentication using a service account

Write-Host "========================================" -ForegroundColor Cyan
Write-Host "Firebase Authentication Setup" -ForegroundColor Cyan
Write-Host "========================================" -ForegroundColor Cyan
Write-Host ""

# Clear everything
Write-Host "[1/4] Clearing existing authentication..." -ForegroundColor Yellow
firebase logout
$env:FIREBASE_TOKEN = ""
$env:GOOGLE_APPLICATION_CREDENTIALS = ""
Write-Host "Done." -ForegroundColor Green
Write-Host ""

# Instructions
Write-Host "[2/4] Service Account Setup" -ForegroundColor Yellow
Write-Host ""
Write-Host "To use a service account:" -ForegroundColor White
Write-Host "1. Go to Firebase Console -> Project Settings -> Service Accounts" -ForegroundColor Gray
Write-Host "2. Click 'Generate new private key'" -ForegroundColor Gray
Write-Host "3. Save the JSON file (e.g., to this folder)" -ForegroundColor Gray
Write-Host "4. Update the path below with your service account JSON file path" -ForegroundColor Gray
Write-Host ""

# Set up service account
Write-Host "[3/4] Setting service account path..." -ForegroundColor Yellow
# Using the service account file in the MCHLQR folder
$scriptPath = Split-Path -Parent $MyInvocation.MyCommand.Path
$serviceAccountPath = Join-Path $scriptPath "the-receipt-photobooth-firebase-adminsdk-fbsvc-d97f7baaf8.json"

# Check if file exists
if (-not (Test-Path $serviceAccountPath)) {
    Write-Host ""
    Write-Host "ERROR: Service account file not found!" -ForegroundColor Red
    Write-Host "Please update the path in this script (setup-firebase-auth.ps1)" -ForegroundColor Yellow
    Write-Host "Current path: $serviceAccountPath" -ForegroundColor Gray
    Write-Host ""
    Read-Host "Press Enter to exit"
    exit 1
}

$env:GOOGLE_APPLICATION_CREDENTIALS = $serviceAccountPath
Write-Host "Service account file found: $serviceAccountPath" -ForegroundColor Green
Write-Host ""

# Verify authentication
Write-Host "[4/4] Verifying authentication..." -ForegroundColor Yellow
firebase projects:list

if ($LASTEXITCODE -eq 0) {
    Write-Host ""
    Write-Host "========================================" -ForegroundColor Green
    Write-Host "SUCCESS! Firebase authentication is set up." -ForegroundColor Green
    Write-Host "========================================" -ForegroundColor Green
    Write-Host ""
    Write-Host "You can now run:" -ForegroundColor White
    Write-Host "  firebase init functions" -ForegroundColor Cyan
    Write-Host "  firebase deploy --only functions" -ForegroundColor Cyan
    Write-Host ""
} else {
    Write-Host ""
    Write-Host "========================================" -ForegroundColor Red
    Write-Host "ERROR: Authentication failed" -ForegroundColor Red
    Write-Host "========================================" -ForegroundColor Red
    Write-Host ""
    Write-Host "Please check:" -ForegroundColor Yellow
    Write-Host "1. Service account file path is correct" -ForegroundColor Gray
    Write-Host "2. Service account has proper permissions" -ForegroundColor Gray
    Write-Host "3. You're using the correct Firebase project" -ForegroundColor Gray
    Write-Host ""
}

Read-Host "Press Enter to exit"

